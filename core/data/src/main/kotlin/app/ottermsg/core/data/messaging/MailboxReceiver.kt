package app.ottermsg.core.data.messaging

import app.ottermsg.core.database.tx
import app.ottermsg.core.crypto.RecordCodec
import app.ottermsg.core.data.Clock
import app.ottermsg.core.data.account.AccountRepository
import app.ottermsg.core.data.avatar.AvatarRepository
import app.ottermsg.core.data.bs
import app.ottermsg.core.data.calls.CallInbox
import app.ottermsg.core.data.directory.DirectorySync
import app.ottermsg.core.data.location.LiveLocationApplier
import app.ottermsg.core.data.location.LocationCodec
import app.ottermsg.core.data.media.FileShareCheck
import app.ottermsg.core.data.media.IncomingAttachments
import app.ottermsg.core.data.media.IncomingPhotos
import app.ottermsg.core.data.pins.PinRepository
import app.ottermsg.core.data.push.MessageAlerts
import app.ottermsg.core.data.signal.SignalService
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.entity.ContactEntity
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.entity.SeenEnvelopeEntity
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import app.ottermsg.core.network.NodeApi
import app.ottermsg.proto.v1.Ack
import app.ottermsg.proto.v1.Content
import app.ottermsg.proto.v1.Envelope
import app.ottermsg.proto.v1.ReceiptMessage
import app.ottermsg.proto.v1.Record
import app.ottermsg.proto.v1.RecordBody
import app.ottermsg.proto.v1.RecordType
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.signal.libsignal.protocol.DuplicateMessageException
import java.util.logging.Logger
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.days

/** Turns delivered ENVELOPE records into messages/receipts, then acknowledges them in one ACK record. */
@Singleton
class MailboxReceiver @Inject constructor(
    private val db: OtterDatabase, private val accounts: AccountRepository, private val signal: SignalService,
    private val directory: DirectorySync, private val outbox: Outbox, private val clock: Clock,
    private val groups: GroupReceiver, private val photos: IncomingPhotos, private val resets: SessionResets,
    private val alerts: MessageAlerts = MessageAlerts.NONE,
    private val calls: CallInbox = CallInbox.NONE,
    private val live: LiveLocationApplier? = null,
    private val pins: PinRepository? = null,
    private val avatars: AvatarRepository? = null,
) {
    private val seen = db.seenEnvelopeDao()
    private val contacts = db.contactDao()
    private val conversations = db.conversationDao()
    private val messages = db.messageDao()
    private val mutex = Mutex()

    suspend fun handle(api: NodeApi, records: List<Record>) = mutex.withLock {
        val me = accounts.require()
        val ctx = accounts.sigContext() // D109: v2 for this network, v1 only before the cut-over
        groups.expirePending()
        pins?.dropOldPending() // D161: a pinned message that never came
        val acks = mutableListOf<ByteArray>()
        var directoryFetched = false
        for (rec in records) {
            val body = runCatching { RecordBody.parseFrom(rec.body) }.getOrNull() ?: continue
            if (body.type != RecordType.ENVELOPE) continue
            val key = body.author.toByteArray() + body.id.toByteArray()
            // Only verified, processed envelopes are ever in `seen` (C15): a hit is a redelivery we already handled.
            if (seen.exists(key)) { acks += key; continue }
            // a link-only contact (C23) is not trusted to sign envelopes
            var sender = contacts.get(body.author.toByteArray())?.takeIf { it.entryVersion > 0 }
            if (sender == null && !directoryFetched) {
                directoryFetched = true
                // M9.5 (D137): the sender by id with its invite ancestry, not the whole visible set
                val unknown = records.mapNotNull { r -> runCatching { RecordBody.parseFrom(r.body) }.getOrNull()
                    ?.takeIf { it.type == RecordType.ENVELOPE }?.author?.toByteArray() }
                    .filter { contacts.get(it)?.takeIf { c -> c.entryVersion > 0 } == null }
                runCatching { directory.fetch(api, unknown) }.onFailure { if (it is CancellationException) throw it }
                sender = contacts.get(body.author.toByteArray())?.takeIf { it.entryVersion > 0 }
            }
            if (sender == null) continue // keep it on the node; retry on a later delivery
            if (!RecordCodec.verify(rec, sender.accountPub, ctx)) {
                // A forged copy (or one signed for another network, or v1 after the cut-over): not seen, not acked.
                // An ACK would tombstone the real envelope on every node.
                log.warning("envelope ${key.toHex()} fails its signature: ignored")
                continue
            }
            if (sender.revoked) { acks += key; continue } // D104: a removed member's envelopes are dropped
            val env = runCatching { Envelope.parseFrom(body.payload) }.getOrNull()
            val mine = env?.recipientsList?.firstOrNull { it.user.toByteArray().contentEquals(me.userId) && it.device == 1 }
            if (env == null || mine == null) { markSeen(key); acks += key; continue }
            if (env.kind == Envelope.Kind.SENDER_KEY) {
                groups.onEnvelope(sender.userId, key, rec, body, env) // shown, parked or dropped: the node copy is not needed
                markSeen(key); acks += key
                continue
            }
            var duplicate = false
            val plain = try {
                signal.withSessions { _, s -> s.decrypt(s.address(sender.userId), env.kind, mine.content.toByteArray()) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: DuplicateMessageException) {
                duplicate = true; null // decrypted before, the commit was cut (process death): nothing new to show
            } catch (e: Exception) {
                null
            }
            if (duplicate) { markSeen(key); acks += key; continue }
            val content = plain?.let { runCatching { Content.parseFrom(it) }.getOrNull() }
            // Group control content touches libsignal state and may sync the directory; call content drives the call
            // layer (D78): outside any DB transaction, marked seen right after. Call content never creates a chat.
            when (content?.bodyCase) {
                Content.BodyCase.CALL -> {
                    calls.onCallMessage(sender.userId, sender.displayName, content.call, body.createdMs)
                    markSeen(key); acks += key; continue
                }
                // D140: a live update moves at most an existing share; never a chat, a message, a notification or a receipt
                Content.BodyCase.LOCATION_UPDATE -> {
                    if (!content.locationUpdate.hasGroup()) live?.apply(sender.userId, null, content.locationUpdate)
                    markSeen(key); acks += key; continue
                }
                // D161: a pin moves only a pin row and adds a silent line; never a chat, a notification or a receipt
                Content.BodyCase.PIN -> {
                    if (!content.pin.hasGroup()) pins?.onIncoming(sender.userId, null, content.pin, content.sentMs)
                    markSeen(key); acks += key; continue
                }
                // D162: a profile photo changes only the sender's avatars row; never a chat, a message, an alert or a receipt
                Content.BodyCase.PROFILE -> {
                    if (!content.profile.hasGroup()) avatars?.onIncoming(sender.userId, null, content.profile)
                    markSeen(key); acks += key; continue
                }
                Content.BodyCase.RECEIPT -> if (calls.isCallReceipt(content.receipt)) {
                    calls.onCallReceipt(sender.userId, content.receipt); markSeen(key); acks += key; continue
                }
                Content.BodyCase.GROUP_UPDATE -> {
                    groups.onGroupUpdate(sender.userId, content.groupUpdate.state, api); markSeen(key); acks += key; continue
                }
                Content.BodyCase.SENDER_KEY -> { groups.onSenderKey(sender.userId, content.senderKey); markSeen(key); acks += key; continue }
                Content.BodyCase.SESSION_RESET -> { resets.onReceived(sender.userId); markSeen(key); acks += key; continue }
                else -> {}
            }
            val shown = db.tx {
                seen.insert(SeenEnvelopeEntity(key, clock.now() + SEEN_TTL_MS)) // C15: seen commits with the message
                // A receipt never creates a chat (group members we never wrote to send receipts too).
                val cid = if (content?.bodyCase == Content.BodyCase.RECEIPT) conversations.byPeer(sender.userId)?.id ?: -1L
                    else conversations.getOrCreateDirect(sender.userId, sender.displayName, clock.now())
                if (content == null) {
                    messages.insert(MessageEntity(messageId = key.copyOf(16), conversationId = cid, senderId = sender.userId, outgoing = false,
                        sentMs = body.createdMs, receivedMs = clock.now(), body = "", status = MessageStatus.DELIVERED,
                        kind = MessageKind.SYSTEM_UNDECRYPTABLE))
                    conversations.touch(cid, clock.now())
                    null
                } else {
                    cid.takeIf { handleContent(cid, sender, content) }
                }
            }
            if (shown != null) alerts.onIncoming(shown) // after the commit: the notifier reads the stored messages
            if (content == null) resets.onUndecryptable(sender.userId) // throttled (D53)
            acks += key
        }
        if (acks.isNotEmpty()) {
            val ack = Ack.newBuilder().addAllEnvelopeIds(acks.map(::bs)).setDeviceId(1).build()
            api.ack(me.sign(RecordCodec.body(RecordType.ACK, me.userId, ack.toByteArray(), createdMs = clock.now())))
        }
        outbox.kick()
        photos.kick()
    }

    private suspend fun markSeen(key: ByteArray) { seen.insert(SeenEnvelopeEntity(key, clock.now() + SEEN_TTL_MS)) }
    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

    /** Stores [content]; true when it added a visible incoming message (text or photo). */
    private suspend fun handleContent(cid: Long, sender: ContactEntity, content: Content): Boolean {
        when (content.bodyCase) {
            Content.BodyCase.DATA -> {
                val d = content.data
                val sent = if (content.sentMs > 0) content.sentMs else clock.now()
                val file = photos.fileOf(d)
                val photo = if (file == null) IncomingAttachments.photoOrNull(d) else null
                val loc = if (photo == null && file == null) LiveLocationApplier.locationOf(d) else null
                val received = clock.now()
                val id = messages.insert(MessageEntity(messageId = d.messageId.toByteArray(), conversationId = cid, senderId = sender.userId,
                    outgoing = false, sentMs = sent, receivedMs = received,
                    body = IncomingAttachments.fileBody(file) ?: loc?.let { LocationCodec.fallbackText(it.latE7, it.lonE7) } ?: d.text, status = MessageStatus.DELIVERED,
                    kind = when { file != null -> MessageKind.FILE; photo != null -> MessageKind.PHOTO; loc != null -> MessageKind.LOCATION; else -> MessageKind.TEXT },
                    systemData = IncomingAttachments.fileData(file) ?: loc?.toByteArray()))
                if (id != -1L) {
                    if (photo != null) photos.store(id, photo)
                    if (file is FileShareCheck.Result.Valid) photos.storeFile(id, file.share)
                    if (loc != null) live?.onStart(cid, sender.userId, d.messageId.toByteArray(), loc, sent, received)
                    pins?.onMessageStored(cid, d.messageId.toByteArray(), sender.userId) // D161: a pin that came first
                    conversations.incrementUnread(cid)
                    conversations.touch(cid, sent)
                    val receipt = Content.newBuilder().setReceipt(ReceiptMessage.newBuilder()
                        .setType(ReceiptMessage.Type.DELIVERED).addMessageIds(d.messageId)).setSentMs(clock.now()).build()
                    outbox.enqueue(sender.userId, receipt, messageLocalId = null, urgent = false)
                }
                return id != -1L
            }
            Content.BodyCase.RECEIPT -> {
                val status = if (content.receipt.type == ReceiptMessage.Type.READ) MessageStatus.READ else MessageStatus.DELIVERED
                content.receipt.messageIdsList.forEach { id ->
                    if (groups.onGroupReceipt(sender.userId, id.toByteArray(), content.receipt.type)) return@forEach
                    messages.advanceStatusIn(cid, id.toByteArray(), status)
                    // delivered or read: no 24 h resend needed any more
                    messages.byMessageId(id.toByteArray())?.takeIf { it.outgoing && it.conversationId == cid }
                        ?.let { db.outboxDao().deleteForMessage(it.localId) }
                }
            }
            else -> {}
        }
        return false
    }

    companion object {
        val SEEN_TTL_MS = 30.days.inWholeMilliseconds
        private val log: Logger = Logger.getLogger("MailboxReceiver")
    }
}
