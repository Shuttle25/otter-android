package app.ottermsg.core.data.pins

import app.ottermsg.core.data.Clock
import app.ottermsg.core.data.account.AccountRepository
import app.ottermsg.core.data.bs
import app.ottermsg.core.data.location.SendTrigger
import app.ottermsg.core.data.messaging.Outbox
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.entity.ConversationType
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.entity.OutboxEntity
import app.ottermsg.core.database.entity.PinEntity
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import app.ottermsg.core.database.tx
import app.ottermsg.proto.v1.Content
import app.ottermsg.proto.v1.GroupContext
import app.ottermsg.proto.v1.PinMessage
import kotlinx.coroutines.flow.Flow
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pinned messages (D161): pins only on this phone or for everyone in the chat (a [PinMessage] sent like a live-location
 * update: 1:1 Signal envelope or group sender key, not urgent, no receipts), incoming pins with every check, pending pins
 * for messages that have not arrived yet, and the 10-cap. A shared pin/unpin adds a silent [MessageKind.SYSTEM_PIN] line:
 * no unread count, no `touch`, no notification, never the chat-list preview.
 */
@Singleton
class PinRepository @Inject constructor(
    private val db: OtterDatabase, private val accounts: AccountRepository, private val outbox: Outbox,
    private val clock: Clock, private val trigger: SendTrigger,
) : PinStore {
    private val pins = db.pinDao()
    private val rng = SecureRandom()

    /** The visible pins of chat [cid]: active, not hidden, not pending; newest first ([PinRules.ORDER]). At most 10. */
    override fun observe(cid: Long): Flow<List<PinEntity>> = pins.observeVisible(cid)

    /** The stored pin row of a message (any state), e.g. to choose the unpin dialog: `shared` pins ask, local ones do not. */
    suspend fun pinOf(localId: Long): PinEntity? {
        val m = db.messageDao().get(localId) ?: return null
        return pins.get(m.conversationId, m.messageId)
    }

    /**
     * Pins message [localId]; [shared] = for everyone (sends a PinMessage and adds my «Вы закрепили» line). Ignored as
     * shared in the news chat and in a group I am no longer a member of (pinned on this phone only). False when the
     * message is gone or cannot be pinned (system, call, undecryptable lines).
     */
    override suspend fun pin(localId: Long, shared: Boolean): Boolean = change(localId, pinned = true, everyone = shared)

    /**
     * Unpins message [localId]. A local pin is unpinned at once ([everyone] does not matter). A shared pin with
     * [everyone] = false is only hidden on this phone (others keep it); with true it is unpinned for everyone (sent, plus
     * my «Вы открепили» line). False when the message is not visibly pinned.
     */
    override suspend fun unpin(localId: Long, everyone: Boolean): Boolean = change(localId, pinned = false, everyone = everyone)

    private suspend fun change(localId: Long, pinned: Boolean, everyone: Boolean): Boolean {
        val me = accounts.require().userId
        val result = db.tx {
            val m = db.messageDao().get(localId) ?: return@tx Change.NONE
            if (m.kind !in PINNABLE) return@tx Change.NONE
            val conv = db.conversationDao().get(m.conversationId) ?: return@tx Change.NONE
            val gid = conv.groupId
            val stored = pins.get(conv.id, m.messageId)
            // strictly after the stored event (it may carry a sender clock up to 5 min ahead), so others accept ours
            val now = maxOf(clock.now(), (stored?.updatedMs ?: 0L) + 1)
            val canShare = everyone && conv.type != ConversationType.NEWS && m.kind != MessageKind.NEWS &&
                (if (gid != null) db.groupDao().get(gid)?.iAmMember == true else conv.peerUserId != null)
            val share: Boolean
            if (pinned) {
                share = canShare
                // pinning "only for me" a shared pin I hid keeps it shared (it is the others' pin too)
                val keepShared = stored != null && stored.shared && stored.active && !stored.pending
                pins.upsert(PinEntity(conv.id, m.messageId, m.senderId, shared = share || keepShared, hidden = false,
                    active = true, pinnedBy = me, pinnedMs = now, updatedMs = now))
            } else {
                if (stored == null || !stored.active || stored.hidden || stored.pending) return@tx Change.NONE
                share = canShare && stored.shared
                when {
                    stored.shared && !share -> pins.upsert(stored.copy(hidden = true)) // only on this phone; no clock change
                    else -> pins.upsert(stored.copy(active = false, updatedMs = now))
                }
            }
            applyCap(conv.id)
            if (!share) return@tx Change.LOCAL
            val p = PinMessage.newBuilder().setMessageId(bs(m.messageId)).setAuthor(bs(m.senderId)).setPinned(pinned)
                .apply { if (gid != null) setGroup(GroupContext.newBuilder().setGroupId(bs(gid))) }.build()
            val content = Content.newBuilder().setPin(p).setSentMs(now).build().toByteArray()
            db.outboxDao().insert(OutboxEntity(recipientUserId = if (gid != null) ByteArray(0) else checkNotNull(conv.peerUserId),
                groupId = gid, contentBytes = content, messageLocalId = null, urgent = false, createdMs = now))
            insertLine(conv.id, me, p, now, outgoing = true)
            Change.SENT
        }
        if (result == Change.SENT) { outbox.kick(); trigger.now() }
        return result != Change.NONE
    }

    private enum class Change { NONE, LOCAL, SENT }

    /**
     * An incoming shared pin/unpin from [sender]; [groupId] = the group the envelope came through (null: a 1:1 Signal
     * envelope). Anything that fails a check is ignored silently: a group pin from a non-member or while I am not a member
     * (never parked), a 1:1 pin without an existing chat (never creates one), a target in another chat or by another
     * author, an author other than me or the sender in 1:1, an event not newer than the stored one (replay).
     */
    suspend fun onIncoming(sender: ByteArray, groupId: ByteArray?, p: PinMessage, sentMs: Long) {
        val me = accounts.require().userId
        db.tx {
            val at = PinRules.clamp(sentMs, clock.now())
            val gid = if (p.hasGroup()) p.group.groupId.toByteArray() else null
            if (!sameOrBothNull(gid, groupId)) return@tx
            if (sender.contentEquals(me)) return@tx
            val conv = if (gid != null) {
                val g = db.groupDao().get(gid) ?: return@tx
                if (!g.iAmMember || db.groupDao().isMember(gid, me) == 0 || db.groupDao().isMember(gid, sender) == 0) return@tx
                db.conversationDao().byGroup(gid) ?: return@tx
            } else {
                db.conversationDao().byPeer(sender)?.takeIf { it.type == ConversationType.DIRECT } ?: return@tx // never creates a chat
            }
            val mid = p.messageId.toByteArray()
            val author = p.author.toByteArray()
            if (mid.size != MESSAGE_ID_SIZE || author.isEmpty()) return@tx
            if (gid == null && !(author.contentEquals(me) || author.contentEquals(sender))) return@tx
            val target = db.messageDao().byMessageId(mid)
            if (target != null && (target.conversationId != conv.id || !target.senderId.contentEquals(author) || target.kind !in PINNABLE)) return@tx
            val row = pins.get(conv.id, mid)
            // a pending row's author is only a claim: a verified target, or a newer claim, replaces a wrong one
            val stored = when {
                row == null || row.author.contentEquals(author) -> row
                row.pending -> null
                else -> return@tx
            }
            if (!PinRules.accept(stored, at)) return@tx
            if (target == null) {
                if (row == null && pins.pendingCount(conv.id) >= PinRules.MAX_PENDING) return@tx
                pins.upsert(PinEntity(conv.id, mid, author, shared = true, hidden = false, active = p.pinned, pinnedBy = sender,
                    pinnedMs = at, updatedMs = at, pending = true))
                return@tx
            }
            pins.upsert(PinEntity(conv.id, mid, author, shared = true,
                hidden = if (p.pinned) false else stored?.hidden ?: false, // a new shared pin clears my "only for me" hide
                active = p.pinned,
                pinnedBy = if (p.pinned) sender else stored?.pinnedBy ?: sender,
                pinnedMs = if (p.pinned) at else stored?.pinnedMs ?: at, updatedMs = at))
            applyCap(conv.id)
            insertLine(conv.id, sender, p, at, outgoing = false)
        }
    }

    /**
     * A message was stored (called by the receivers inside their transaction): a pending pin for it becomes real when it
     * belongs to chat [cid] and [author]; a pin (not an unpin) then adds its silent line.
     */
    suspend fun onMessageStored(cid: Long, messageId: ByteArray, author: ByteArray) {
        val ready = pins.pendingFor(messageId).filter { it.conversationId == cid && it.author.contentEquals(author) }
        if (ready.isEmpty()) return
        val gid = db.conversationDao().get(cid)?.groupId
        for (p in ready) {
            pins.upsert(p.copy(pending = false))
            if (p.active) {
                val msg = PinMessage.newBuilder().setMessageId(bs(p.messageId)).setAuthor(bs(p.author)).setPinned(true)
                    .apply { if (gid != null) setGroup(GroupContext.newBuilder().setGroupId(bs(gid))) }.build()
                insertLine(cid, p.pinnedBy, msg, p.pinnedMs, outgoing = false)
            }
        }
        applyCap(cid)
    }

    /** Deletes pending pins older than [PinRules.PENDING_TTL_MS] (the message never came). */
    suspend fun dropOldPending() { pins.dropOldPending(clock.now() - PinRules.PENDING_TTL_MS) }

    /** Visible pins beyond the newest 10 are unpinned here (every phone computes the same order). */
    private suspend fun applyCap(cid: Long) {
        PinRules.overCap(pins.visible(cid)).forEach { pins.upsert(it.copy(active = false)) }
    }

    /** The silent line: no unread, no touch, no alert, no receipts (D161). */
    private suspend fun insertLine(cid: Long, actor: ByteArray, p: PinMessage, at: Long, outgoing: Boolean) {
        db.messageDao().insert(MessageEntity(messageId = ByteArray(MESSAGE_ID_SIZE).also(rng::nextBytes), conversationId = cid,
            senderId = actor, outgoing = outgoing, sentMs = at, receivedMs = clock.now(), body = "", status = MessageStatus.READ,
            kind = MessageKind.SYSTEM_PIN, readReceiptSent = true, systemData = p.toByteArray()))
    }

    private fun sameOrBothNull(a: ByteArray?, b: ByteArray?) = if (a == null) b == null else b != null && a.contentEquals(b)

    companion object {
        /** Kinds that can be pinned: real messages (news items only locally, in the news chat). */
        val PINNABLE = setOf(MessageKind.TEXT, MessageKind.PHOTO, MessageKind.FILE, MessageKind.LOCATION, MessageKind.NEWS)
        private const val MESSAGE_ID_SIZE = 16
    }
}
