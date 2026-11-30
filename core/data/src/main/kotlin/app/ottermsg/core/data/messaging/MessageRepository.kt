package app.ottermsg.core.data.messaging

import app.ottermsg.core.database.tx
import app.ottermsg.core.data.Clock
import app.ottermsg.core.data.avatar.AvatarSender
import app.ottermsg.core.crypto.BlobCipher
import app.ottermsg.core.data.account.AccountRepository
import app.ottermsg.core.data.media.BlobMetaBuilder
import app.ottermsg.core.data.media.ExifStripper
import app.ottermsg.core.data.media.FileLimits
import app.ottermsg.core.data.media.FileNames
import app.ottermsg.core.data.media.FileSealer
import app.ottermsg.core.data.media.PhotoEdit
import app.ottermsg.core.data.media.PickedFile
import app.ottermsg.core.data.media.PickedFileSender
import app.ottermsg.core.data.media.FreeSpace
import app.ottermsg.core.data.media.SendFileResult
import app.ottermsg.core.data.media.MediaFiles
import app.ottermsg.core.data.media.MediaTransfers
import app.ottermsg.core.data.media.PhotoPrep
import app.ottermsg.core.data.push.MessageAlerts
import app.ottermsg.core.data.settings.Settings
import app.ottermsg.core.database.entity.AttachmentEntity
import app.ottermsg.core.database.model.AttachmentState
import app.ottermsg.proto.v1.Record
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import app.ottermsg.core.data.bs
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.dao.RecipientStatus
import app.ottermsg.core.database.entity.ContactEntity
import app.ottermsg.core.database.entity.ConversationEntity
import app.ottermsg.core.database.entity.GroupEntity
import app.ottermsg.core.database.entity.GroupMemberEntity
import app.ottermsg.core.database.entity.LiveLocationEntity
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.entity.MessageRecipientEntity
import app.ottermsg.core.database.entity.OutboxEntity
import app.ottermsg.core.database.model.ConversationSummary
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import app.ottermsg.proto.v1.Content
import app.ottermsg.proto.v1.DataMessage
import app.ottermsg.proto.v1.FileShare
import app.ottermsg.proto.v1.GroupContext
import app.ottermsg.proto.v1.Location
import app.ottermsg.proto.v1.ReceiptMessage
import com.google.protobuf.InvalidProtocolBufferException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/** What a conversation screen needs (seam for ViewModel tests). */
interface ConversationStore {
    fun observeMessages(conversationId: Long): Flow<List<MessageEntity>>
    fun observeConversation(conversationId: Long): Flow<ConversationEntity?>
    suspend fun sendText(conversationId: Long, text: String): Long?
    /**
     * Prepares, encrypts and queues one photo with a caption (D47/D48). Deletes [source] afterwards. Returns null when
     * the image can't be read (or the group is read-only).
     */
    /** D159: [edit] (crop, turns, mirror) is applied to the full-resolution file before compressing. */
    suspend fun sendPhoto(conversationId: Long, source: java.io.File, caption: String, edit: PhotoEdit? = null): Long? = null
    suspend fun retry(localId: Long): Boolean
    suspend fun deleteLocal(localId: Long)
    suspend fun setDraft(conversationId: Long, draft: String)
    /** D146: mute or unmute this chat's message notifications on this phone; muting clears a shown one. */
    suspend fun setMuted(conversationId: Long, muted: Boolean) {}
    suspend fun markConversationRead(conversationId: Long)
    /** Group conversations: the group and its members (null for direct chats). */
    fun observeGroup(conversationId: Long): Flow<GroupView?> = flowOf(null)
    /** Every account ever accepted, removed and re-keyed ones too (the authors' names of old messages). */
    fun observeContacts(): Flow<List<ContactEntity>> = flowOf(emptyList())
    /** Hex user ids of removed members (D104). */
    fun observeRevokedIds(): Flow<Set<String>> = flowOf(emptySet())
    /**
     * Hex user ids revoked for a re-key (D111 step 1) still waiting for the REKEY (at most GroupRevocations.REKEY_WAIT_MS)
     * or whose REKEY waits for the new account's entry: their chats are paused, not «removed».
     */
    fun observeRekeyingIds(): Flow<Set<String>> = flowOf(emptySet())
    suspend fun myId(): ByteArray = ByteArray(0)
    /** Message info (D23): the frozen recipients of an outgoing group message with their receipt times. */
    fun observeRecipients(localId: Long): Flow<List<RecipientStatus>> = flowOf(emptyList())
    fun observeMessage(localId: Long): Flow<MessageEntity?> = flowOf(null)
    /** Live location shares of the conversation (D140), ended ones too: bubbles' live lines and the sharing strip. */
    fun observeLiveLocations(conversationId: Long): Flow<List<LiveLocationEntity>> = flowOf(emptyList())
}

class GroupView(val group: GroupEntity, val members: List<GroupMemberEntity>)

@Singleton
class MessageRepository @Inject constructor(
    private val db: OtterDatabase, private val accounts: AccountRepository, private val outbox: Outbox, private val clock: Clock,
    private val files: MediaFiles, private val prep: PhotoPrep, private val media: MediaTransfers,
    private val alerts: MessageAlerts = MessageAlerts.NONE,
    private val settings: Settings = Settings(db.settingsDao()),
    private val sealer: FileSealer = FileSealer(),
    private val freeSpace: FreeSpace = FreeSpace { Long.MAX_VALUE },
    /** DSK1 seams (phone: AndroidExifStripper, AndroidMimeTypes). */
    private val stripper: ExifStripper,
    private val mimes: app.ottermsg.core.data.media.MimeTypes,
    /** D162: my profile photo goes ahead of the next DataMessage to a target with an older version. */
    private val avatars: AvatarSender? = null,
) : ConversationStore, PickedFileSender {
    private val conversations = db.conversationDao()
    private val messages = db.messageDao()
    private val contacts = db.contactDao()
    private val rng = SecureRandom()

    fun observeSummaries(): Flow<List<ConversationSummary>> = conversations.observeSummaries()
    override fun observeMessages(conversationId: Long): Flow<List<MessageEntity>> = messages.observe(conversationId)
    override fun observeConversation(conversationId: Long): Flow<ConversationEntity?> = conversations.observe(conversationId)

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeGroup(conversationId: Long): Flow<GroupView?> = conversations.observe(conversationId).flatMapLatest { c ->
        val gid = c?.groupId ?: return@flatMapLatest flowOf(null)
        combine(db.groupDao().observe(gid), db.groupDao().observeMembers(gid)) { g, ms -> g?.let { GroupView(it, ms) } }
    }
    override fun observeContacts(): Flow<List<ContactEntity>> = contacts.observeAllKnown()
    override fun observeRekeyingIds(): Flow<Set<String>> =
        combine(settings.observeRekeyWaiting(), db.rekeyDao().observeOldIds()) { waiting, rekeyed ->
            waiting + rekeyed.map { id -> id.joinToString("") { "%02x".format(it) } }
        }
    override fun observeRevokedIds(): Flow<Set<String>> =
        contacts.observeRevokedIds().map { l -> l.map { id -> id.joinToString("") { "%02x".format(it) } }.toSet() }
    override suspend fun myId(): ByteArray = accounts.require().userId
    override fun observeRecipients(localId: Long): Flow<List<RecipientStatus>> = db.messageRecipientDao().observeRecipients(localId)
    override fun observeMessage(localId: Long): Flow<MessageEntity?> = messages.observeOne(localId)
    override fun observeLiveLocations(conversationId: Long): Flow<List<LiveLocationEntity>> = db.liveLocationDao().observeAll(conversationId)

    /** True when a direct conversation with [userId] exists (the person card says «Открыть чат»). */
    suspend fun hasConversationWith(userId: ByteArray): Boolean = conversations.byPeer(userId) != null

    /** The direct conversation with a family member (created on first use). */
    suspend fun conversationWith(userId: ByteArray): Long {
        val title = contacts.get(userId)?.displayName ?: ""
        return conversations.getOrCreateDirect(userId, title, clock.now())
    }

    /** Stores the message and its outbox item atomically; returns the local id, or null for blank text. */
    override suspend fun sendText(conversationId: Long, text: String): Long? {
        val body = text.trim()
        if (body.isEmpty()) return null
        return queueData(conversationId, body)?.first
    }

    /**
     * The one path for an outgoing DataMessage without a blob (text, location pin or live start, D140): stores the message
     * ([kind], [systemData]) and its urgent outbox item atomically, with [inTx] run in the same transaction; [clearDraft] only for a sent text. Groups freeze
     * the recipient set (D23). Returns (local id, message_id), or null for a group we are no longer a member of.
     */
    internal suspend fun queueData(conversationId: Long, body: String, kind: Int = MessageKind.TEXT, location: Location? = null,
                                   systemData: ByteArray? = null, clearDraft: Boolean = true,
                                   inTx: suspend (messageId: ByteArray, now: Long) -> Unit = { _, _ -> }): Pair<Long, ByteArray>? {
        val me = accounts.require()
        val now = clock.now()
        val messageId = ByteArray(16).also(rng::nextBytes)
        val localId = db.tx {
            val conv = checkNotNull(conversations.get(conversationId)) { "no conversation $conversationId" }
            val gid = conv.groupId
            val recipients = if (gid != null) {
                val g = db.groupDao().get(gid)
                if (g == null || !g.iAmMember) return@tx null // read-only: no longer a member
                db.groupDao().members(gid).map { it.userId }.filterNot { it.contentEquals(me.userId) }
            } else null
            val localId = messages.insert(MessageEntity(messageId = messageId, conversationId = conversationId, senderId = me.userId,
                outgoing = true, sentMs = now, receivedMs = now, body = body, status = MessageStatus.PENDING, kind = kind,
                systemData = systemData))
            val content = dataContent(messageId, body, now, gid, location = location).toByteArray()
            avatars?.catchUpInTx(conv) // D162: queued first, so sent first (the outbox goes by id)
            if (gid != null) {
                // D23: the recipient set is frozen now (current members except me); one outbox item, one envelope.
                db.messageRecipientDao().insertAll(recipients.orEmpty().map { MessageRecipientEntity(localId, it) })
                db.outboxDao().insert(OutboxEntity(recipientUserId = ByteArray(0), groupId = gid,
                    contentBytes = content, messageLocalId = localId, urgent = true, createdMs = now))
            } else {
                db.outboxDao().insert(OutboxEntity(recipientUserId = checkNotNull(conv.peerUserId),
                    contentBytes = content, messageLocalId = localId, urgent = true, createdMs = now))
            }
            inTx(messageId, now)
            if (clearDraft) conversations.setDraft(conversationId, "") // a location send keeps the typed draft
            conversations.touch(conversationId, now)
            localId
        } ?: return null
        outbox.kick()
        return localId to messageId
    }

    override suspend fun sendPhoto(conversationId: Long, source: File, caption: String, edit: PhotoEdit?): Long? {
        val me = accounts.require()
        val conv = conversations.get(conversationId) ?: return null
        val gid = conv.groupId
        val readers = if (gid != null) {
            val g = db.groupDao().get(gid)
            if (g == null || !g.iAmMember) return null
            db.groupDao().members(gid).map { it.userId }.filterNot { it.contentEquals(me.userId) }
        } else listOf(checkNotNull(conv.peerUserId))
        if (readers.isEmpty()) return null
        val now = clock.now()
        val name = files.newName()
        val prepared = withContext(Dispatchers.IO) {
            val p = try { prep.prepare(source, PhotoPrep.MAX_EDGE, edit, PhotoPrep.QUALITY) } catch (e: PhotoPrep.Unreadable) { return@withContext null }
            val id = ByteArray(16).also(rng::nextBytes)
            val blobKey = BlobMetaBuilder.blobKey(me.userId, id)
            val key = BlobCipher.newKey()
            val sealed = BlobCipher.encrypt(p.jpeg.inputStream(), files.file(name), key, blobKey)
            val meta = BlobMetaBuilder.build(id, me, sealed, readers, now)
            AttachmentEntity(messageLocalId = 0, blobKey = blobKey, key = key, digest = sealed.sha256, size = sealed.size,
                mime = "image/jpeg", width = p.width, height = p.height, thumb = p.thumb, file = name,
                state = AttachmentState.UPLOADING, metaRecord = meta.toByteArray())
        } ?: return null
        val localId = queuePhoto(conversationId, gid, readers, prepared, caption, now)
        withContext(Dispatchers.IO) { source.delete() }
        media.kick()
        return localId
    }

    /** Stores a photo message whose ciphertext and signed BLOB_META are ready ([prepared]); the upload starts on the next pass. */
    internal suspend fun queuePhoto(conversationId: Long, gid: ByteArray?, readers: List<ByteArray>, prepared: AttachmentEntity,
                                    caption: String, now: Long): Long {
        val me = accounts.require()
        val body = caption.trim()
        val messageId = ByteArray(16).also(rng::nextBytes)
        val localId = db.tx {
            val localId = messages.insert(MessageEntity(messageId = messageId, conversationId = conversationId, senderId = me.userId,
                outgoing = true, sentMs = now, receivedMs = now, body = body, status = MessageStatus.PENDING, kind = MessageKind.PHOTO))
            val a = prepared.copy(messageLocalId = localId)
            db.attachmentDao().insert(a)
            val content = dataContent(messageId, body, now, gid, a).toByteArray()
            conversations.get(conversationId)?.let { avatars?.catchUpInTx(it) } // D162: ahead of the message
            if (gid != null) {
                db.messageRecipientDao().insertAll(readers.map { MessageRecipientEntity(localId, it) })
                db.outboxDao().insert(OutboxEntity(recipientUserId = ByteArray(0), groupId = gid, contentBytes = content,
                    messageLocalId = localId, urgent = true, createdMs = now, held = true))
            } else {
                db.outboxDao().insert(OutboxEntity(recipientUserId = readers[0], contentBytes = content,
                    messageLocalId = localId, urgent = true, createdMs = now, held = true))
            }
            conversations.setDraft(conversationId, "")
            conversations.touch(conversationId, now)
            localId
        }
        media.kick()
        return localId
    }

    override suspend fun sendFile(conversationId: Long, file: PickedFile, caption: String): Pair<SendFileResult, Long?> {
        val (name, declared) = withContext(Dispatchers.IO) { file.nameAndSize() }
        if (declared > FileLimits.MAX_FILE) return SendFileResult.TooLarge to null
        if (declared > 0 && withContext(Dispatchers.IO) { freeSpace.bytes() } < declared + FileLimits.FREE_SPACE_MARGIN)
            return SendFileResult.NoSpace to null
        val input = withContext(Dispatchers.IO) { runCatching { file.open() }.getOrNull() }
            ?: return SendFileResult.Unreadable to null
        return closing(input) { sendStream(conversationId, it, FileNames.sanitize(name), caption, thumb = null, w = 0, h = 0, original = false) }
    }

    /** Runs [block] and closes [input] on the IO dispatcher, also when cancelled. */
    private suspend fun <T> closing(input: java.io.InputStream, block: suspend (java.io.InputStream) -> T): T =
        try { block(input) } finally { withContext(NonCancellable + Dispatchers.IO) { runCatching { input.close() } } }

    /**
     * D147: the photo at [file] as an original-quality file without location or camera details, named
     * IMG_<local date>_<time>.<type from the header> (gallery copies are "<uuid>.img"). An Otter-owned file is cleaned
     * in place (needs 2× its size free: temp + parts); any other is copied into cacheDir/strip first (3×) and the copy
     * deleted after sealing. A type that can't be cleaned, or a file that doesn't parse, returns NeedsChoice unless
     * [asIs] (then it goes unchanged).
     */
    override suspend fun sendOriginalPhoto(conversationId: Long, file: File, caption: String, asIs: Boolean, edit: PhotoEdit?): Pair<SendFileResult, Long?> {
        if (edit != null && !edit.isIdentity) {
            val rendered = File(files.tempDir("edit"), files.newName())
            try {
                val p = withContext(Dispatchers.IO) {
                    try { prep.prepare(file, PhotoPrep.ORIGINAL_EDIT_EDGE, edit, PhotoPrep.ORIGINAL_EDIT_QUALITY) }
                    catch (e: PhotoPrep.Unreadable) { null }
                } ?: return SendFileResult.Unreadable to null
                withContext(Dispatchers.IO) { rendered.writeBytes(p.jpeg) }
                // already re-encoded without metadata (D159): no stripping, no «Сжать / как есть» question
                return sendOriginalPhoto(conversationId, rendered, caption, asIs = true, edit = null)
            } finally { withContext(NonCancellable + Dispatchers.IO) { rendered.delete() } }
        }
        val length = withContext(Dispatchers.IO) { file.length() }
        if (length > FileLimits.MAX_FILE) return SendFileResult.TooLarge to null
        val mime = withContext(Dispatchers.IO) { stripper.mimeOf(file) } ?: return SendFileResult.Unreadable to null
        if (!asIs && !ExifStripper.cleanable(mime)) return SendFileResult.NeedsChoice to null
        val copy = !asIs && !withContext(Dispatchers.IO) { files.owns(file) }
        val need = length * (if (asIs) 1 else if (copy) 3 else 2) + FileLimits.FREE_SPACE_MARGIN
        if (withContext(Dispatchers.IO) { freeSpace.bytes() < need }) return SendFileResult.NoSpace to null
        val work = if (copy) File(files.tempDir("strip"), files.newName()) else file
        try {
            val cleaned: Any = withContext(Dispatchers.IO) {
                try {
                    if (copy) file.copyTo(work, overwrite = true)
                    if (asIs) ExifStripper.Result.Stripped else stripper.strip(work, mime)
                } catch (e: java.io.IOException) {
                    if (e.message.orEmpty().contains("ENOSPC") || freeSpace.bytes() < FileLimits.FREE_SPACE_MARGIN) SendFileResult.NoSpace
                    else SendFileResult.Unreadable
                } catch (e: SecurityException) { SendFileResult.Unreadable }
            }
            when (cleaned) {
                is SendFileResult -> return cleaned to null
                ExifStripper.Result.Unsupported -> return SendFileResult.NeedsChoice to null
            }
            val t = withContext(Dispatchers.IO) { try { prep.thumb(work) } catch (e: PhotoPrep.Unreadable) { null } }
                ?: return SendFileResult.Unreadable to null
            val input = withContext(Dispatchers.IO) { runCatching { work.inputStream() }.getOrNull() }
                ?: return SendFileResult.Unreadable to null
            return closing(input) { sendStream(conversationId, it, originalName(mime), caption, t.thumb, t.width, t.height, original = true) }
        } finally {
            if (copy) withContext(NonCancellable + Dispatchers.IO) { work.delete() }
        }
    }

    private fun originalName(mime: String): String {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date(clock.now()))
        val ext = when (mime) {
            "image/jpeg" -> "jpg"; "image/png" -> "png"; "image/webp" -> "webp"; "image/heic" -> "heic"; "image/heif" -> "heif"
            "image/gif" -> "gif"; "image/bmp" -> "bmp"; "image/x-adobe-dng" -> "dng"; "image/avif" -> "avif"
            else -> "img"
        }
        return "IMG_$stamp.$ext"
    }

    /**
     * D147: seals [input] into parts (each with its own 7-day BLOB_META) and queues one FILE message. A cancel or error
     * before the message is stored deletes every part file written so far.
     */
    internal suspend fun sendStream(conversationId: Long, input: java.io.InputStream, name: String, caption: String,
                                   thumb: ByteArray?, w: Int, h: Int, original: Boolean): Pair<SendFileResult, Long?> {
        val me = accounts.require()
        val conv = conversations.get(conversationId) ?: return SendFileResult.NotAllowed to null
        val gid = conv.groupId
        val readers = if (gid != null) {
            val g = db.groupDao().get(gid)
            if (g == null || !g.iAmMember) return SendFileResult.NotAllowed to null
            db.groupDao().members(gid).map { it.userId }.filterNot { it.contentEquals(me.userId) }
        } else listOf(checkNotNull(conv.peerUserId))
        if (readers.isEmpty()) return SendFileResult.NotAllowed to null
        val now = clock.now()
        val job = currentCoroutineContext()[Job]
        var produced: FileSealer.Result.Ok? = null
        try {
            val sealed = withContext(Dispatchers.IO) {
                try {
                    // a cancel stops a long seal at the next part (FileSealer deletes what it wrote)
                    sealer.seal(input, { job?.ensureActive(); files.file(files.newName()) }, { ByteArray(16).also(rng::nextBytes) },
                        { BlobMetaBuilder.blobKey(me.userId, it) }).also { if (it is FileSealer.Result.Ok) produced = it }
                } catch (e: java.io.IOException) {
                    // a full disk shows up as a write error
                    if (freeSpace.bytes() < FileLimits.FREE_SPACE_MARGIN) SendFileResult.NoSpace else SendFileResult.Unreadable
                } catch (e: SecurityException) { SendFileResult.Unreadable }
            }
            val ok = when (sealed) {
                is SendFileResult -> return sealed to null
                FileSealer.Result.Empty -> return SendFileResult.Empty to null
                FileSealer.Result.TooLarge -> return SendFileResult.TooLarge to null
                is FileSealer.Result.Ok -> sealed
                else -> error("unexpected $sealed")
            }
            val mime = mimes.forName(name)
            // D147: hashes from the seal (the parts aren't read again); signing stays off the caller's thread too
            val parts = withContext(Dispatchers.IO) {
                ok.parts.mapIndexed { i, p ->
                    val meta = BlobMetaBuilder.build(p.blobId, me, p.sealed, readers, now, FileLimits.PART_TTL_MS)
                    AttachmentEntity(messageLocalId = 0, partIndex = i, blobKey = p.blobKey, key = p.key, digest = p.sealed.sha256,
                        size = p.sealed.size, mime = mime, width = 0, height = 0, thumb = null, file = p.file.name,
                        state = AttachmentState.UPLOADING, metaRecord = meta.toByteArray())
                }
            }
            val share = FileShare.newBuilder().setName(name).setMime(mime).setSize(ok.size).setWidth(w).setHeight(h)
                .setCaption(caption.trim()).setOriginalPhoto(original).apply { if (thumb != null) setThumbnail(bs(thumb)) }.build()
            val localId = queueFile(conversationId, gid, readers, share, parts, now)
            produced = null // stored: the files belong to the message now
            return SendFileResult.Ok to localId
        } catch (e: Throwable) {
            produced?.let { o -> withContext(NonCancellable + Dispatchers.IO) { o.parts.forEach { it.file.delete() } } }
            throw e
        }
    }

    /** Like [queuePhoto] for a FILE: the message keeps [share] without parts; the held envelope carries all [parts]. */
    private suspend fun queueFile(conversationId: Long, gid: ByteArray?, readers: List<ByteArray>, share: FileShare,
                                  parts: List<AttachmentEntity>, now: Long): Long {
        val me = accounts.require()
        val messageId = ByteArray(16).also(rng::nextBytes)
        val localId = db.tx {
            val localId = messages.insert(MessageEntity(messageId = messageId, conversationId = conversationId, senderId = me.userId,
                outgoing = true, sentMs = now, receivedMs = now, body = share.caption, status = MessageStatus.PENDING,
                kind = MessageKind.FILE, systemData = share.toByteArray()))
            val stored = parts.map { it.copy(messageLocalId = localId) }
            stored.forEach { db.attachmentDao().insert(it) }
            val content = fileContent(messageId, now, gid, share, stored).toByteArray()
            conversations.get(conversationId)?.let { avatars?.catchUpInTx(it) } // D162: ahead of the message
            if (gid != null) {
                db.messageRecipientDao().insertAll(readers.map { MessageRecipientEntity(localId, it) })
                db.outboxDao().insert(OutboxEntity(recipientUserId = ByteArray(0), groupId = gid, contentBytes = content,
                    messageLocalId = localId, urgent = true, createdMs = now, held = true))
            } else {
                db.outboxDao().insert(OutboxEntity(recipientUserId = readers[0], contentBytes = content,
                    messageLocalId = localId, urgent = true, createdMs = now, held = true))
            }
            conversations.setDraft(conversationId, "")
            conversations.touch(conversationId, now)
            localId
        }
        media.kick()
        return localId
    }

    /** The DataMessage of a file: the fallback text for older apps and [share] with every part in order. */
    private fun fileContent(messageId: ByteArray, sentMs: Long, gid: ByteArray?, share: FileShare, parts: List<AttachmentEntity>): Content =
        dataContent(messageId, FileNames.fallbackText(share.name, share.size, share.caption), sentMs, gid,
            file = share.toBuilder().clearParts().addAllParts(parts.sortedBy { it.partIndex }.map(BlobMetaBuilder::attachment)).build())

    /** Test seam: queue an already encrypted file (LiveBlobTest's 20 MiB blob). */
    internal suspend fun sendEncryptedFile(conversationId: Long, file: File, key: ByteArray, id: ByteArray, sha256: ByteArray): Long {
        val me = accounts.require()
        val peer = checkNotNull(conversations.get(conversationId)?.peerUserId)
        val now = clock.now()
        val meta = BlobMetaBuilder.build(id, me, file, listOf(peer), now)
        val a = AttachmentEntity(messageLocalId = 0, blobKey = BlobMetaBuilder.blobKey(me.userId, id), key = key, digest = sha256,
            size = file.length(), mime = "image/jpeg", width = 1, height = 1, thumb = null, file = file.name,
            state = AttachmentState.UPLOADING, metaRecord = meta.toByteArray())
        return queuePhoto(conversationId, null, listOf(peer), a, "", now)
    }

    /** Re-queues a FAILED outgoing message with the same message_id (a photo whose upload failed is re-published). */
    override suspend fun retry(localId: Long): Boolean {
        val now = clock.now()
        val me = accounts.require()
        var upload = false
        val ok = db.tx {
            val m = messages.get(localId) ?: return@tx false
            if (!m.outgoing || m.status != MessageStatus.FAILED || m.kind !in RETRYABLE) return@tx false
            var att: AttachmentEntity? = null
            var held = false
            var file: FileShare? = null
            if (m.kind == MessageKind.FILE) {
                val share = try { FileShare.parseFrom(m.systemData ?: return@tx false) }
                    catch (_: InvalidProtocolBufferException) { return@tx false }
                val parts = db.attachmentDao().parts(localId)
                // a restored file (D55) has no parts to send
                if (parts.isEmpty() || parts.any { it.state == AttachmentState.NOT_IN_BACKUP }) return@tx false
                // D147: every failed part is re-signed with its own id (the blob key is its ciphertext's aad)
                val fresh = parts.map { a ->
                    if (!AttachmentState.uploadFailed(a.state)) return@map a
                    val meta = BlobMetaBuilder.resign(Record.parseFrom(checkNotNull(a.metaRecord)), me, now, FileLimits.PART_TTL_MS)
                    a.copy(state = AttachmentState.UPLOADING, metaRecord = meta.toByteArray(), attempts = 0, nextAttemptMs = 0, doneChunks = 0)
                        .also { db.attachmentDao().update(it); upload = true }
                }
                // parts still moving (e.g. a cancelled send) hold the envelope too
                held = fresh.any { it.state != AttachmentState.UPLOADED }
                file = share.toBuilder().clearParts().addAllParts(fresh.map(BlobMetaBuilder::attachment)).build()
            }
            if (m.kind == MessageKind.PHOTO) {
                val a = db.attachmentDao().forMessage(localId) ?: return@tx false
                if (a.state == AttachmentState.NOT_IN_BACKUP) return@tx false // restored (D55): nothing to send
                if (AttachmentState.uploadFailed(a.state)) {
                    // same record id: the blob key is the ciphertext's aad (D48)
                    val meta = BlobMetaBuilder.resign(Record.parseFrom(checkNotNull(a.metaRecord)), me, now)
                    att = a.copy(state = AttachmentState.UPLOADING, metaRecord = meta.toByteArray(), attempts = 0, nextAttemptMs = 0, doneChunks = 0)
                    db.attachmentDao().update(att)
                    upload = true
                } else att = a
                held = att.state != AttachmentState.UPLOADED
            }
            // a location message re-sends its original Location (D140)
            // (unreadable bytes, e.g. a damaged restored row, fail quietly instead of crashing «Повторить»)
            val loc = if (m.kind == MessageKind.LOCATION) {
                try { Location.parseFrom(m.systemData ?: return@tx false) }
                catch (_: InvalidProtocolBufferException) { return@tx false }
            } else null
            val conv = conversations.get(m.conversationId) ?: return@tx false
            val gid = conv.groupId
            val text = if (file != null) FileNames.fallbackText(file.name, file.size, file.caption) else m.body
            if (gid != null && db.groupDao().get(gid)?.iAmMember != true) return@tx false
            avatars?.catchUpInTx(conv) // D162: ahead of the message
            if (gid != null) {
                db.outboxDao().insert(OutboxEntity(recipientUserId = ByteArray(0), groupId = gid,
                    contentBytes = dataContent(m.messageId, text, m.sentMs, gid, att, loc, file).toByteArray(), messageLocalId = localId,
                    urgent = true, createdMs = now, held = held))
            } else {
                db.outboxDao().insert(OutboxEntity(recipientUserId = checkNotNull(conv.peerUserId),
                    contentBytes = dataContent(m.messageId, text, m.sentMs, null, att, loc, file).toByteArray(), messageLocalId = localId,
                    urgent = true, createdMs = now, held = held))
            }
            messages.resetFailed(localId)
            true
        }
        if (ok) { outbox.kick(); if (upload) media.kick() }
        return ok
    }

    override suspend fun deleteLocal(localId: Long) {
        val parts = db.tx {
            val parts = db.attachmentDao().parts(localId)
            db.attachmentDao().deleteForMessage(localId)
            // a photo or file still uploading would leave its held envelope behind forever
            if (parts.any { it.state == AttachmentState.UPLOADING || AttachmentState.uploadFailed(it.state) })
                db.outboxDao().deleteForMessage(localId)
            db.outboxDao().deleteHeldForMessage(localId) // a held envelope is never sent without its message
            messages.delete(localId)
            parts
        }
        // D147: every part of a file
        withContext(Dispatchers.IO) { parts.mapNotNull { it.file }.forEach { name -> files.file(name).delete(); files.part(name).delete() } }
    }
    override suspend fun setDraft(conversationId: Long, draft: String) { conversations.setDraft(conversationId, draft) }
    override suspend fun setMuted(conversationId: Long, muted: Boolean) {
        conversations.setMuted(conversationId, muted)
        if (muted) alerts.onRead(conversationId) // the shade must not keep a muted chat's notification
    }

    /** Clears unread and queues one READ receipt for incoming messages not yet reported as read. */
    override suspend fun markConversationRead(conversationId: Long) {
        alerts.onRead(conversationId)
        val queued = db.tx {
            conversations.clearUnread(conversationId)
            val conv = conversations.get(conversationId) ?: return@tx false
            val pending = messages.unreadReceiptsPending(conversationId)
            if (pending.isEmpty()) return@tx false
            // One READ receipt per author (in a group: one per sender), always 1:1 to that author.
            for ((_, ms) in pending.groupBy { it.senderId.toList() }) {
                val receipt = Content.newBuilder().setReceipt(ReceiptMessage.newBuilder().setType(ReceiptMessage.Type.READ)
                    .addAllMessageIds(ms.map { bs(it.messageId) })).setSentMs(clock.now()).build()
                db.outboxDao().insert(OutboxEntity(recipientUserId = if (conv.groupId != null) ms[0].senderId else checkNotNull(conv.peerUserId),
                    contentBytes = receipt.toByteArray(), messageLocalId = null, urgent = false, createdMs = clock.now()))
            }
            messages.markReadReceiptSent(pending.map { it.localId })
            true
        }
        if (queued) outbox.kick()
    }

    private fun dataContent(messageId: ByteArray, text: String, sentMs: Long, groupId: ByteArray? = null,
                            attachment: AttachmentEntity? = null, location: Location? = null, file: FileShare? = null): Content =
        Content.newBuilder().setData(DataMessage.newBuilder().setMessageId(bs(messageId)).setText(text)
            .apply { if (groupId != null) setGroup(GroupContext.newBuilder().setGroupId(bs(groupId))) }
            .apply { if (attachment != null) addAttachments(BlobMetaBuilder.attachment(attachment)) }
            .apply { if (location != null) setLocation(location) }
            .apply { if (file != null) setFile(file) }).setSentMs(sentMs).build()
}

/** Kinds «Повторить» can re-send: what the user sent (D140 adds LOCATION, D147 FILE). */
private val RETRYABLE = setOf(MessageKind.TEXT, MessageKind.PHOTO, MessageKind.LOCATION, MessageKind.FILE)
