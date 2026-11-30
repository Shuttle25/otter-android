package app.ottermsg.core.data.avatar

import app.ottermsg.core.data.Clock
import app.ottermsg.core.data.account.AccountRepository
import app.ottermsg.core.data.bs
import app.ottermsg.core.data.location.SendTrigger
import app.ottermsg.core.data.messaging.Outbox
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.entity.AvatarEntity
import app.ottermsg.core.database.entity.AvatarSentEntity
import app.ottermsg.core.database.entity.ConversationEntity
import app.ottermsg.core.database.entity.ConversationType
import app.ottermsg.core.database.entity.OutboxEntity
import app.ottermsg.core.database.tx
import app.ottermsg.proto.v1.Content
import app.ottermsg.proto.v1.GroupContext
import app.ottermsg.proto.v1.ProfileUpdate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * D162: who gets my profile photo, and when. Eagerly to every 1:1 peer and every group I am in after a change
 * ([fanOut]); lazily right before the next DataMessage to a target that has an older version ([catchUpInTx]). A
 * [ProfileUpdate] goes like a live-location update: 1:1 Signal envelope or group sender key, not urgent, no receipt,
 * expiring after [AvatarRules.RECORD_TTL_MS]. `avatar_sent` remembers the version queued per target. A 1:1 peer
 * gets it only once it has the chat (see [peerAccepts]); until then the target stays unmarked.
 */
@Singleton
class AvatarSender @Inject constructor(
    private val db: OtterDatabase, private val accounts: AccountRepository, private val outbox: Outbox,
    private val clock: Clock, private val trigger: SendTrigger,
) {
    /** After a change of my photo: every 1:1 peer (not revoked, not the news chat) and every group I am a member of. */
    suspend fun fanOut() {
        val queued = db.tx {
            val me = accounts.require().userId
            val mine = db.avatarDao().get(me) ?: return@tx false
            val now = clock.now()
            var any = false
            for (conv in db.conversationDao().all()) {
                if (conv.type == ConversationType.NEWS) continue
                any = queueTo(conv, mine, now) || any
            }
            any
        }
        if (queued) { outbox.kick(); trigger.now() }
    }

    /**
     * Inside the caller's transaction, right before it inserts a DataMessage outbox item for [conv]: queues my photo first
     * (a lower outbox id, so it is sent first) if this target has an older version. Nothing when I have no photo row.
     * The caller kicks the outbox after its commit.
     */
    suspend fun catchUpInTx(conv: ConversationEntity) {
        if (conv.type == ConversationType.NEWS) return
        val mine = db.avatarDao().get(accounts.require().userId) ?: return
        queueTo(conv, mine, clock.now())
    }

    private suspend fun queueTo(conv: ConversationEntity, mine: AvatarEntity, now: Long): Boolean {
        val (target, isGroup) = targetOf(conv) ?: return false
        if (isGroup && db.groupDao().get(target)?.iAmMember != true) return false
        if (!isGroup && db.contactDao().get(target)?.revoked != false) return false
        if ((db.avatarDao().sentVersion(target, isGroup) ?: Long.MIN_VALUE) >= mine.version) return false
        if (!isGroup && !peerAccepts(conv.id, target)) return false // not marked: a later message catches up
        val jpeg = mine.jpeg
        val u = ProfileUpdate.newBuilder().setVersion(mine.version)
            .apply { if (jpeg == null) setRemoved(true) else setAvatarJpeg(bs(jpeg)) }
            .apply { if (isGroup) setGroup(GroupContext.newBuilder().setGroupId(bs(target))) }
        val content = Content.newBuilder().setProfile(u).setSentMs(now).build().toByteArray()
        db.outboxDao().insert(OutboxEntity(recipientUserId = if (isGroup) ByteArray(0) else target, groupId = if (isGroup) target else null,
            contentBytes = content, messageLocalId = null, urgent = false, createdMs = now, expiresMs = now + AvatarRules.RECORD_TTL_MS))
        db.avatarDao().markSent(AvatarSentEntity(target, isGroup, mine.version))
        return true
    }

    /**
     * The receiver drops a 1:1 photo unless it has a chat with me or shares a group with me ([AvatarRepository.onIncoming]),
     * and a photo never creates a chat: before my first message there reached a node, it would be lost.
     */
    private suspend fun peerAccepts(cid: Long, peer: ByteArray): Boolean {
        if (db.messageDao().peerHasChat(cid)) return true
        val groups = db.groupDao()
        return groups.groupsWithMember(peer).any { g -> groups.get(g)?.iAmMember == true }
    }

    private fun targetOf(conv: ConversationEntity): Pair<ByteArray, Boolean>? =
        conv.groupId?.let { it to true } ?: conv.peerUserId?.let { it to false }
}
