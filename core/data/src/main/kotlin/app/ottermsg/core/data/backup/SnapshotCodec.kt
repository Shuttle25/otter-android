package app.ottermsg.core.data.backup

import app.ottermsg.core.database.tx
import app.ottermsg.core.data.account.LocalAccount
import app.ottermsg.core.data.avatar.AvatarRules
import app.ottermsg.core.data.bs
import app.ottermsg.core.data.media.FileNames
import app.ottermsg.core.data.media.FileShareCheck
import app.ottermsg.core.data.media.IncomingAttachments
import app.ottermsg.core.data.pins.PinRules
import app.ottermsg.core.data.settings.Settings
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.entity.AttachmentEntity
import app.ottermsg.core.database.entity.AvatarEntity
import app.ottermsg.core.database.entity.ContactEntity
import app.ottermsg.core.database.entity.ConversationEntity
import app.ottermsg.core.database.entity.ConversationType
import app.ottermsg.core.database.entity.GroupEntity
import app.ottermsg.core.database.entity.GroupMemberEntity
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.entity.MessageRecipientEntity
import app.ottermsg.core.database.entity.PinEntity
import app.ottermsg.core.database.model.AttachmentState
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import app.ottermsg.proto.v1.BackupAttachment
import app.ottermsg.proto.v1.BackupAvatar
import app.ottermsg.proto.v1.BackupContact
import app.ottermsg.proto.v1.BackupConversation
import app.ottermsg.proto.v1.BackupGroup
import app.ottermsg.proto.v1.BackupGroupMember
import app.ottermsg.proto.v1.BackupMessage
import app.ottermsg.proto.v1.BackupPin
import app.ottermsg.proto.v1.BackupRecipient
import app.ottermsg.proto.v1.BackupSnapshot
import app.ottermsg.proto.v1.FileShare
import app.ottermsg.proto.v1.Location
import com.google.protobuf.InvalidProtocolBufferException
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * DB ↔ BackupSnapshot (D55). Signal state, outbox, seen envelopes, pending group items, endpoint stats and live location
 * shares (D140), files and their part keys (D147), pending pins (D161) and `avatar_sent` (D162) are never included.
 */
object SnapshotCodec {
    const val FORMAT = 1

    suspend fun export(db: OtterDatabase, me: LocalAccount, settings: Settings, nowMs: Long): BackupSnapshot {
        val b = BackupSnapshot.newBuilder().setFormat(FORMAT).setCreatedMs(nowMs).setSeed(bs(me.seed)).setUsername(me.username)
            .setDisplayName(me.displayName).setRegisteredMs(me.createdMs).setEntryVersion(settings.entryVersion())
            .setPhotoAutoDownload(settings.photoAutoDownload()).setPhotoSaveToGallery(settings.photoSaveToGallery())
        db.contactDao().all().forEach { c ->
            b.addContacts(BackupContact.newBuilder().setUserId(bs(c.userId)).setUsername(c.username).setDisplayName(c.displayName)
                .setAccountPub(bs(c.accountPub)).setIdentityPub(bs(c.identityPub)).setVerified(c.verified)
                .setIdentityChanged(c.identityChanged).setRevoked(c.revoked).setEntryVersion(c.entryVersion))
        }
        // The news chat is not backed up: a restored phone fetches news again with news.list (D67).
        val exported = HashSet<Long>()
        db.conversationDao().all().filter { it.type != ConversationType.NEWS }.forEach { c ->
            exported += c.id
            val cb = BackupConversation.newBuilder().setId(c.id).setTitle(c.title).setLastActivityMs(c.lastActivityMs)
                .setUnread(c.unread).setDraft(c.draft).setType(c.type).setMuted(c.muted)
            c.peerUserId?.let { cb.setPeerUserId(bs(it)) }
            c.groupId?.let { cb.setGroupId(bs(it)) }
            b.addConversations(cb)
        }
        b.setNewsMuted(db.conversationDao().news()?.muted == true) // the news chat itself is not backed up (D67)
        // News and call lines (D80) are not backed up.
        db.messageDao().all().filter { it.kind != MessageKind.NEWS && it.kind != MessageKind.CALL }.forEach { m ->
            // D147: a file's body is the fallback text, so an older app restoring this snapshot still shows it (import uses the caption)
            val share = if (m.kind == MessageKind.FILE) m.systemData?.let(::parsedShare) else null
            val mb = BackupMessage.newBuilder().setMessageId(bs(m.messageId)).setConversationId(m.conversationId)
                .setSenderId(bs(m.senderId)).setOutgoing(m.outgoing).setSentMs(m.sentMs).setReceivedMs(m.receivedMs)
                .setBody(share?.let { FileNames.fallbackText(FileNames.sanitize(it.name), it.size, it.caption) } ?: m.body)
                .setStatus(m.status).setKind(m.kind).setReadReceiptSent(m.readReceiptSent)
            when {
                share != null -> mb.setSystemData(bs(IncomingAttachments.stored(share))) // no parts, no unknown fields
                m.kind == MessageKind.FILE -> {} // bytes that don't parse are not exported
                else -> m.systemData?.let { mb.setSystemData(bs(if (m.kind == MessageKind.LOCATION) plainPin(it) else it)) }
            }
            // D147: file parts (keys included) are never backed up; the restored file shows «Файл не входит в резервную копию»
            if (m.kind != MessageKind.FILE) db.attachmentDao().forMessage(m.localId)?.let { a ->
                val ab = BackupAttachment.newBuilder().setBlobKey(bs(a.blobKey)).setKey(bs(a.key)).setDigest(bs(a.digest))
                    .setSize(a.size).setMime(a.mime).setWidth(a.width).setHeight(a.height)
                a.thumb?.let { ab.setThumb(bs(it)) }
                mb.setAttachment(ab)
            }
            db.messageRecipientDao().forMessage(m.localId).forEach { r ->
                mb.addRecipients(BackupRecipient.newBuilder().setUserId(bs(r.userId)).setDeliveredMs(r.deliveredMs ?: 0).setReadMs(r.readMs ?: 0))
            }
            b.addMessages(mb)
        }
        // D161: pins (unpin tombstones too) of the backed-up chats; a pending pin waits for a message that never arrived
        db.pinDao().everything().filter { !it.pending && it.conversationId in exported }.forEach { p ->
            b.addPins(BackupPin.newBuilder().setConversationId(p.conversationId).setMessageId(bs(p.messageId)).setAuthor(bs(p.author))
                .setShared(p.shared).setHidden(p.hidden).setPinnedBy(bs(p.pinnedBy)).setPinnedMs(p.pinnedMs).setUpdatedMs(p.updatedMs)
                .setActive(p.active))
        }
        db.groupDao().all().forEach { g ->
            val gb = BackupGroup.newBuilder().setGroupId(bs(g.groupId)).setName(g.name).setFamily(g.family).setVersion(g.version)
                .setStateSigned(bs(g.stateSigned)).setIAmMember(g.iAmMember).setCreatedBy(bs(g.createdBy))
            g.prevState?.let { gb.setPrevState(bs(it)) }
            db.groupDao().members(g.groupId).forEach { gb.addMembers(BackupGroupMember.newBuilder().setUserId(bs(it.userId)).setAdmin(it.admin)) }
            b.addGroups(gb)
        }
        // D162: profile photos, mine included, and removal tombstones (empty jpeg: the proto has no removed flag), so a
        // stale older photo can't come back after a restore. avatar_sent is left out: my next message to each target re-sends mine.
        db.avatarDao().everything().forEach { a ->
            b.addAvatars(BackupAvatar.newBuilder().setUserId(bs(a.userId)).setVersion(a.version).apply { a.jpeg?.let { setJpeg(bs(it)) } })
        }
        return b.build()
    }

    /**
     * Writes [s] into the database (restore). Normally the database is empty; after a words-only restore it may already
     * hold contacts, chats and newer group states, which are kept (rows are merged, never replaced by older ones).
     * The account row is written by RestoreManager.
     */
    suspend fun import(s: BackupSnapshot, db: OtterDatabase, settings: Settings, check: FileShareCheck) = db.tx {
        s.contactsList.forEach { c ->
            db.contactDao().upsert(ContactEntity(c.userId.toByteArray(), c.username, c.displayName, c.accountPub.toByteArray(),
                c.identityPub.toByteArray(), c.verified, c.identityChanged, c.revoked, c.entryVersion))
        }
        val ids = HashMap<Long, Long>()
        s.conversationsList.filter { it.type != ConversationType.NEWS }.forEach { c ->
            val peer = c.peerUserId.toByteArray().takeIf { it.isNotEmpty() }
            val group = c.groupId.toByteArray().takeIf { it.isNotEmpty() }
            val id = db.conversationDao().insert(ConversationEntity(peerUserId = peer, title = c.title, lastActivityMs = c.lastActivityMs,
                unread = c.unread, draft = c.draft, groupId = group, type = c.type, muted = c.muted))
            ids[c.id] = if (id > 0) id else (peer?.let { db.conversationDao().byPeer(it) } ?: group?.let { db.conversationDao().byGroup(it) })?.id ?: -1
            if (c.muted) ids[c.id]?.takeIf { it > 0 }?.let { db.conversationDao().setMuted(it, true) } // an existing chat: insert was ignored
        }
        s.messagesList.forEach { m ->
            val cid = ids[m.conversationId]?.takeIf { it > 0 } ?: return@forEach
            if (m.kind == MessageKind.NEWS || m.kind == MessageKind.CALL) return@forEach
            // an unsent message can't be sent from the backup (no outbox): it shows as failed, «Повторить» re-sends it
            val status = if (m.outgoing && m.status == MessageStatus.PENDING) MessageStatus.FAILED else m.status
            val data = m.systemData.toByteArray().takeIf { it.isNotEmpty() }
            // D147: a file share is checked like a received one; one that fails shows «Не удалось прочитать файл»
            val file = if (m.kind == MessageKind.FILE) IncomingAttachments.restored(data, check) else null
            val local = db.messageDao().insert(MessageEntity(messageId = m.messageId.toByteArray(), conversationId = cid,
                senderId = m.senderId.toByteArray(), outgoing = m.outgoing, sentMs = m.sentMs, receivedMs = m.receivedMs,
                body = IncomingAttachments.fileBody(file) ?: m.body, status = status, kind = m.kind, readReceiptSent = m.readReceiptSent,
                systemData = if (file != null) IncomingAttachments.fileData(file) else data))
            if (local <= 0) return@forEach
            if (file is FileShareCheck.Result.Valid) {
                val f = file.share
                db.attachmentDao().insert(AttachmentEntity(messageLocalId = local, partIndex = 0, blobKey = ByteArray(32), key = ByteArray(32),
                    digest = ByteArray(32), size = 0, mime = check.mimes.forName(f.name), width = f.width, height = f.height,
                    thumb = f.thumbnail.toByteArray().takeIf { it.isNotEmpty() }, file = null, state = AttachmentState.NOT_IN_BACKUP))
            } else if (m.kind != MessageKind.FILE && m.hasAttachment()) {
                val a = m.attachment
                db.attachmentDao().insert(AttachmentEntity(messageLocalId = local, blobKey = a.blobKey.toByteArray(), key = a.key.toByteArray(),
                    digest = a.digest.toByteArray(), size = a.size, mime = a.mime, width = a.width, height = a.height,
                    thumb = a.thumb.toByteArray().takeIf { it.isNotEmpty() }, file = null, state = AttachmentState.NOT_IN_BACKUP))
            }
            if (m.recipientsCount > 0) db.messageRecipientDao().insertAll(m.recipientsList.map {
                MessageRecipientEntity(local, it.userId.toByteArray(), it.deliveredMs.takeIf { v -> v > 0 }, it.readMs.takeIf { v -> v > 0 })
            })
        }
        s.groupsList.forEach { g ->
            val have = db.groupDao().get(g.groupId.toByteArray())
            if (have != null && have.version >= g.version) return@forEach
            db.groupDao().upsert(GroupEntity(g.groupId.toByteArray(), g.name, g.family, g.version, g.stateSigned.toByteArray(),
                g.prevState.toByteArray().takeIf { it.isNotEmpty() }, g.iAmMember, g.createdBy.toByteArray()))
            db.groupDao().replaceMembers(g.groupId.toByteArray(), g.membersList.map { GroupMemberEntity(g.groupId.toByteArray(), it.userId.toByteArray(), it.admin) })
        }
        importPins(s, db, ids)
        importAvatars(s, db)
        if (s.newsMuted) db.conversationDao().setMuted(db.conversationDao().getOrCreateNews(0), true) // 0: news sort by their own time
        settings.setPhotoAutoDownload(s.photoAutoDownload)
        settings.setPhotoSaveToGallery(s.photoSaveToGallery)
        settings.setEntryVersion(maxOf(settings.entryVersion(), s.entryVersion))
    }

    /**
     * D161: pins go to the restored chat ids (the messages' mapping); a pin of a chat that is not in the snapshot, without
     * a 16-byte message id or without an author is dropped. A row already on the phone (words-only restore) is replaced
     * only by a newer one, and the 10-cap is applied, so a damaged snapshot can't overfill the strip.
     */
    private suspend fun importPins(s: BackupSnapshot, db: OtterDatabase, ids: Map<Long, Long>) {
        val pins = db.pinDao()
        val touched = HashSet<Long>()
        s.pinsList.forEach { p ->
            val cid = ids[p.conversationId]?.takeIf { it > 0 } ?: return@forEach
            val mid = p.messageId.toByteArray()
            val author = p.author.toByteArray()
            if (mid.size != MESSAGE_ID_SIZE || author.isEmpty()) return@forEach
            if (!PinRules.accept(pins.get(cid, mid), p.updatedMs)) return@forEach
            pins.upsert(PinEntity(cid, mid, author, shared = p.shared, hidden = p.hidden, active = p.active,
                pinnedBy = p.pinnedBy.toByteArray(), pinnedMs = p.pinnedMs, updatedMs = p.updatedMs))
            touched += cid
        }
        touched.forEach { cid -> PinRules.overCap(pins.visible(cid)).forEach { pins.upsert(it.copy(active = false)) } }
    }

    private const val MESSAGE_ID_SIZE = 16

    /**
     * D162: a photo needs a 16-byte user id, a version > 0 (a uint64 above Long.MAX_VALUE reads as negative) and either an
     * empty jpeg (a removal tombstone) or one passing [AvatarRules.valid]; anything else is dropped. A row already on the
     * phone (words-only restore, or an earlier entry of the same snapshot) is replaced only by a strictly newer version.
     * The local change time is not backed up: the restored row takes its version (the owner's change time).
     */
    private suspend fun importAvatars(s: BackupSnapshot, db: OtterDatabase) {
        val avatars = db.avatarDao()
        s.avatarsList.forEach { a ->
            val user = a.userId.toByteArray()
            val v = a.version
            if (user.size != USER_ID_SIZE || v <= 0) return@forEach
            val jpeg = a.jpeg.toByteArray().takeIf { it.isNotEmpty() }
            if (jpeg != null && !AvatarRules.valid(jpeg)) return@forEach
            val have = avatars.get(user)
            if (have != null && have.version >= v) return@forEach
            avatars.upsert(AvatarEntity(user, v, jpeg, v))
        }
    }

    private const val USER_ID_SIZE = 16

    /**
     * A live share start is backed up as a plain pin (live_period_s = 0, D140): live_locations is never exported, so a
     * restored phone shows the last start position only. Bytes that don't parse are kept as they are.
     */
    private fun plainPin(data: ByteArray): ByteArray {
        val loc = try { Location.parseFrom(data) } catch (_: InvalidProtocolBufferException) { return data }
        return if (loc.livePeriodS == 0) data else loc.toBuilder().setLivePeriodS(0).build().toByteArray()
    }

    private fun parsedShare(data: ByteArray): FileShare? = try { FileShare.parseFrom(data) } catch (_: InvalidProtocolBufferException) { null }

    fun gzip(s: BackupSnapshot): ByteArray = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { s.writeTo(it) } }.toByteArray()
    fun gunzip(input: InputStream): BackupSnapshot = GZIPInputStream(input).use { BackupSnapshot.parseFrom(it) }
}
