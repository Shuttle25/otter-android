package app.ottermsg.core.data.location

import app.ottermsg.core.data.Clock
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.entity.LiveLocationEntity
import app.ottermsg.proto.v1.DataMessage
import app.ottermsg.proto.v1.Location
import app.ottermsg.proto.v1.LocationUpdate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Receiving side of live shares (D140). A live start makes an incoming share row whose end is counted from
 * min(sent_ms, received_ms) by our clock, so a sender cannot extend it by dating its message. An update moves the share
 * only if it comes from the share's author (verified envelope sender; in groups the caller has checked membership),
 * through the share's own conversation, while the share is live by our clock and not stopped, and with a newer fix.
 * Anything else is dropped: callers mark the envelope seen and ack it either way, and never create a chat or message.
 */
@Singleton
class LiveLocationApplier @Inject constructor(private val db: OtterDatabase, private val clock: Clock) {
    private val shares = db.liveLocationDao()

    /** Returns true if the update changed the share. [groupId] is the update's group (null: a 1:1 envelope). */
    suspend fun apply(sender: ByteArray, groupId: ByteArray?, u: LocationUpdate): Boolean {
        val share = shares.get(u.messageId.toByteArray()) ?: return false // unknown share: the next update comes within 5 min
        if (share.outgoing || !share.senderId.contentEquals(sender)) return false
        if (!sameConversation(share.conversationId, sender, groupId)) return false
        if (u.stopped) {
            if (!share.stopped) shares.markStopped(share.messageId) // the author's stop counts even after the live end
            return !share.stopped
        }
        val now = clock.now()
        if (share.stopped || now >= share.liveUntilMs || u.fixMs <= share.fixMs) return false
        if (!validCoordinates(u.latE7, u.lonE7)) return false
        shares.upsert(share.copy(latE7 = u.latE7, lonE7 = u.lonE7, accuracyM = u.accuracyM.coerceAtLeast(0),
            headingDeg = u.headingDeg.takeIf { it in 0..359 } ?: 0, speedCms = u.speedCms.coerceAtLeast(0),
            fixMs = u.fixMs, updatedMs = now))
        return true
    }

    /** A 1:1 update only moves a share of the direct chat with [sender]; a group update only one of that group. */
    private suspend fun sameConversation(cid: Long, sender: ByteArray, groupId: ByteArray?): Boolean {
        val conv = db.conversationDao().get(cid) ?: return false
        return if (groupId != null) conv.groupId?.contentEquals(groupId) == true
            else conv.groupId == null && conv.peerUserId?.contentEquals(sender) == true
    }

    /**
     * A newly stored incoming LOCATION message [messageId] in [cid]: a live start (period != 0) adds the share row.
     * Call it only when the message row was inserted (a redelivered start must not reset a stopped or moved share).
     */
    suspend fun onStart(cid: Long, sender: ByteArray, messageId: ByteArray, loc: Location, sentMs: Long, receivedMs: Long) {
        if (loc.livePeriodS !in LocationCodec.PERIODS_S || !validCoordinates(loc.latE7, loc.lonE7)) return
        val start = minOf(sentMs, receivedMs)
        shares.upsert(LiveLocationEntity(messageId = messageId, conversationId = cid, senderId = sender, outgoing = false,
            latE7 = loc.latE7, lonE7 = loc.lonE7, accuracyM = loc.accuracyM.coerceAtLeast(0), fixMs = start,
            liveUntilMs = LocationCodec.liveUntil(start, loc.livePeriodS), updatedMs = receivedMs))
    }

    companion object {
        const val MAX_LAT_E7 = 900_000_000
        const val MAX_LON_E7 = 1_800_000_000

        /**
         * The location of an incoming DataMessage, or null (none, or coordinates out of range: then shown as plain text).
         * A live period outside [LocationCodec.PERIODS_S] makes it a pin (period 0): no live share.
         */
        fun locationOf(d: DataMessage): Location? {
            if (!d.hasLocation()) return null
            val loc = d.location.takeIf { validCoordinates(it.latE7, it.lonE7) } ?: return null
            return if (loc.livePeriodS == 0 || loc.livePeriodS in LocationCodec.PERIODS_S) loc else loc.toBuilder().setLivePeriodS(0).build()
        }

        fun validCoordinates(latE7: Int, lonE7: Int): Boolean = latE7 in -MAX_LAT_E7..MAX_LAT_E7 && lonE7 in -MAX_LON_E7..MAX_LON_E7
    }
}
