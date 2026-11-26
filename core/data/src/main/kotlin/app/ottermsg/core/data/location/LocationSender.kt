package app.ottermsg.core.data.location

import androidx.room.withTransaction
import app.ottermsg.core.data.Clock
import app.ottermsg.core.data.account.AccountRepository
import app.ottermsg.core.data.bs
import app.ottermsg.core.data.messaging.MessageRepository
import app.ottermsg.core.data.messaging.Outbox
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.entity.LiveLocationEntity
import app.ottermsg.core.database.entity.OutboxEntity
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.proto.v1.Content
import app.ottermsg.proto.v1.GroupContext
import app.ottermsg.proto.v1.Location
import app.ottermsg.proto.v1.LocationUpdate
import javax.inject.Inject
import javax.inject.Singleton

/** Sends queued items now (the app: WakeScheduler.wakeNow(), D142 — no persistent connection). */
fun interface SendTrigger { fun now() }

/**
 * Builds and queues every location content (D140) for 1:1 chats and groups. A pin or a live start is a LOCATION message
 * (DataMessage.location, urgent, receipts, fallback text). Live updates and the stop are Content.location_update outbox
 * items only: never urgent, no message row, no receipts; an update expires created + 300 s, the stop at the live end
 * (open-ended: now + 7 days). Every enqueue is followed by [SendTrigger.now].
 */
@Singleton
class LocationSender @Inject constructor(
    private val db: OtterDatabase, private val outbox: Outbox, private val messages: MessageRepository,
    private val accounts: AccountRepository, private val clock: Clock, private val trigger: SendTrigger,
) {
    private val shares = db.liveLocationDao()

    /** A one-time pin; returns the message's local id (null: read-only group). */
    suspend fun sendPin(cid: Long, fix: Fix): Long? = start(cid, fix, 0)?.first

    /** Starts a live share for [periodS] (one of [LocationCodec.PERIODS_S]); returns the share id (the message_id). */
    suspend fun startLive(cid: Long, fix: Fix, periodS: Int): ByteArray? {
        require(periodS in LocationCodec.PERIODS_S) { "unknown live period $periodS" }
        return start(cid, fix, periodS)?.second
    }

    /** Queues one update of our live share; false when the share is not ours, stopped or over. */
    suspend fun sendUpdate(shareId: ByteArray, fix: Fix): Boolean = update(shareId, fix, stopped = false)

    /** Stops our live share: always marks our row stopped, and queues `stopped` unless it is already over (then false). */
    suspend fun stop(shareId: ByteArray): Boolean = update(shareId, null, stopped = true)

    private suspend fun start(cid: Long, fix: Fix, periodS: Int): Pair<Long, ByteArray>? {
        val me = accounts.require()
        val loc = Location.newBuilder().setLatE7(fix.latE7).setLonE7(fix.lonE7).setAccuracyM(fix.accuracyM)
            .setLivePeriodS(periodS).build()
        val queued = messages.queueData(cid, LocationCodec.fallbackText(fix.latE7, fix.lonE7), MessageKind.LOCATION,
            location = loc, systemData = loc.toByteArray(), clearDraft = false) { messageId, now ->
            if (periodS != 0) shares.upsert(LiveLocationEntity(messageId = messageId, conversationId = cid, senderId = me.userId,
                outgoing = true, latE7 = fix.latE7, lonE7 = fix.lonE7, accuracyM = fix.accuracyM, headingDeg = fix.headingDeg,
                speedCms = fix.speedCms, fixMs = fix.fixMs, liveUntilMs = LocationCodec.liveUntil(now, periodS), updatedMs = now))
        } ?: return null
        trigger.now()
        return queued
    }

    private suspend fun update(shareId: ByteArray, fix: Fix?, stopped: Boolean): Boolean {
        val queued = db.withTransaction {
            val row = shares.get(shareId) ?: return@withTransaction false
            if (!row.outgoing || row.stopped) return@withTransaction false
            val now = clock.now()
            // marked stopped even when nothing is sent below (share already over, conversation gone, left the group)
            if (stopped) shares.markStopped(shareId)
            // past its end the receivers already show it as over and the record would be dropped unsent
            if (row.liveUntilMs <= now) return@withTransaction false
            val conv = db.conversationDao().get(row.conversationId) ?: return@withTransaction false
            val gid = conv.groupId
            if (gid != null && db.groupDao().get(gid)?.iAmMember != true) return@withTransaction false
            val f = fix ?: Fix(row.latE7, row.lonE7, row.accuracyM, row.headingDeg, row.speedCms, row.fixMs)
            val u = LocationUpdate.newBuilder().setMessageId(bs(shareId)).setLatE7(f.latE7).setLonE7(f.lonE7)
                .setAccuracyM(f.accuracyM).setHeadingDeg(f.headingDeg).setSpeedCms(f.speedCms).setFixMs(f.fixMs).setStopped(stopped)
                .apply { if (gid != null) setGroup(GroupContext.newBuilder().setGroupId(bs(gid))) }
            val content = Content.newBuilder().setLocationUpdate(u).setSentMs(now).build().toByteArray()
            val expires = when {
                !stopped -> now + UpdatePolicy.UPDATE_TTL_MS
                row.liveUntilMs == Long.MAX_VALUE -> now + UpdatePolicy.OPEN_STOP_TTL_MS
                else -> row.liveUntilMs
            }
            db.outboxDao().insert(OutboxEntity(recipientUserId = if (gid != null) ByteArray(0) else checkNotNull(conv.peerUserId),
                groupId = gid, contentBytes = content, messageLocalId = null, urgent = false, createdMs = now, expiresMs = expires))
            if (fix != null) shares.upsert(row.copy(latE7 = f.latE7, lonE7 = f.lonE7, accuracyM = f.accuracyM, headingDeg = f.headingDeg,
                speedCms = f.speedCms, fixMs = f.fixMs, updatedMs = now))
            true
        }
        if (queued) { outbox.kick(); trigger.now() }
        return queued
    }
}
