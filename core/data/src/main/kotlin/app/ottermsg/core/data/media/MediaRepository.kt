package app.ottermsg.core.data.media

import android.graphics.Bitmap
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.entity.AttachmentEntity
import app.ottermsg.core.database.model.AttachmentState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton
import android.content.Context
import androidx.room.withTransaction
import app.ottermsg.core.crypto.BlobCipher
import app.ottermsg.core.data.messaging.ConversationStore
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import app.ottermsg.proto.v1.FileShare
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn

/** What the conversation and viewer screens need from photos (a fake in UI tests). */
interface PhotoStore {
    fun observe(conversationId: Long): Flow<Map<Long, AttachmentEntity>>
    fun observeOne(localId: Long): Flow<AttachmentEntity?>
    /** REMOTE/FAILED → download now. */
    suspend fun download(localId: Long)
    suspend fun load(localId: Long, maxPx: Int): Bitmap?
    suspend fun thumb(localId: Long): Bitmap?
    /** The photo is on the phone but cannot be decoded safely (C21): «Фото повреждено». */
    suspend fun corrupt(localId: Long): Boolean = false
    fun galleryNeedsPermission(): Boolean
    suspend fun saveToGallery(localId: Long): Boolean
    /** Copies a picked image into cacheDir/pick at once (the URI grant may not survive process death). */
    suspend fun importPicked(uri: Uri): File?
    /** A fresh file in cacheDir/camera for TakePicture (shared through the FileProvider). */
    fun newCameraFile(): File
    fun discard(file: File)
}

@Singleton
class MediaRepository @Inject constructor(
    private val db: OtterDatabase, private val loader: PhotoLoader, private val gallery: GallerySaver, private val media: MediaTransfers,
    private val files: MediaFiles, @ApplicationContext private val context: Context, private val downloads: DownloadsSaver,
    private val messages: ConversationStore, private val fileCheck: FileShareCheck, private val freeSpace: FreeSpace,
) : PhotoStore, FileStore {
    private val dao = db.attachmentDao()

    override fun observeFile(localId: Long): Flow<FileUi?> =
        combine(db.messageDao().observeOne(localId), dao.observeParts(localId)) { m, parts -> m?.let { fileUi(it, parts) } }

    override fun observeFiles(conversationId: Long): Flow<Map<Long, FileUi>> = combine(
        db.messageDao().observeMediaAndFiles(conversationId).map { ms -> ms.filter { it.kind == MessageKind.FILE } },
        dao.observeFileParts(conversationId).map { ps -> ps.groupBy { it.messageLocalId } },
    ) { ms, parts -> buildMap { for (m in ms) fileUi(m, parts[m.localId].orEmpty())?.let { put(m.localId, it) } } }
        .flowOn(Dispatchers.Default)

    override suspend fun downloadFile(localId: Long): DownloadResult {
        fun wanted(p: AttachmentEntity) = p.state == AttachmentState.REMOTE || p.state == AttachmentState.FAILED
        val need = dao.parts(localId).filter(::wanted).sumOf { it.size }
        if (need == 0L) return DownloadResult.NotAvailable
        if (withContext(Dispatchers.IO) { freeSpace.bytes() } < need + FileLimits.FREE_SPACE_MARGIN) return DownloadResult.NoSpace
        val queued = db.withTransaction {
            dao.parts(localId).filter(::wanted)
                .onEach { dao.update(it.copy(state = AttachmentState.QUEUED, attempts = 0, nextAttemptMs = 0)) }.isNotEmpty()
        }
        if (!queued) return DownloadResult.NotAvailable
        media.kick()
        return DownloadResult.Ok
    }

    override suspend fun cancel(localId: Long) {
        val m = db.messageDao().get(localId)?.takeIf { it.kind == MessageKind.FILE } ?: return
        if (m.outgoing) {
            if (m.status == MessageStatus.PENDING) messages.deleteLocal(localId)
            return
        }
        val names = db.withTransaction {
            dao.parts(localId).filter { it.state == AttachmentState.QUEUED }.mapNotNull { p ->
                dao.update(p.copy(state = AttachmentState.REMOTE, doneChunks = 0, attempts = 0, nextAttemptMs = 0))
                p.file
            }
        }
        withContext(Dispatchers.IO) { names.forEach { files.part(it).delete() } }
    }

    override suspend fun contentUri(localId: Long): Uri? {
        val m = db.messageDao().get(localId) ?: return null
        val share = FileReaders.share(m) ?: return null
        if (!FileReaders.readable(m.outgoing, dao.parts(localId))) return null
        return FileReaders.uri(context.packageName, localId, share.name)
    }

    override fun downloadsNeedPermission(): Boolean = downloads.needsPermission()

    override suspend fun saveToDownloads(localId: Long): Boolean = withContext(Dispatchers.IO) {
        val share = FileReaders.share(db.messageDao().get(localId)) ?: return@withContext false
        val reader = FileReaders.open(db, files, localId, fileCheck.slice) ?: return@withContext false
        reader.use { downloads.save(share.name, FileNames.mimeFor(share.name), it) }
    }

    override fun observe(conversationId: Long): Flow<Map<Long, AttachmentEntity>> =
        dao.observeConversation(conversationId).map { list -> list.associateBy { it.messageLocalId } }

    override fun observeOne(localId: Long): Flow<AttachmentEntity?> = dao.observeMessage(localId)

    override suspend fun download(localId: Long) {
        val a = dao.forMessage(localId) ?: return
        if (a.state == AttachmentState.REMOTE || a.state == AttachmentState.FAILED) {
            dao.update(a.copy(state = AttachmentState.QUEUED, attempts = 0, nextAttemptMs = 0))
            media.kick()
        }
    }

    override suspend fun load(localId: Long, maxPx: Int): Bitmap? = loader.load(localId, maxPx)
    override suspend fun thumb(localId: Long): Bitmap? = loader.thumb(dao.forMessage(localId)?.thumb)
    override suspend fun corrupt(localId: Long): Boolean = loader.isCorrupt(localId)
    override fun galleryNeedsPermission(): Boolean = gallery.needsPermission()
    override suspend fun saveToGallery(localId: Long): Boolean = gallery.save(localId)

    override suspend fun importPicked(uri: Uri): File? = withContext(Dispatchers.IO) {
        val out = File(files.tempDir("pick"), UUID.randomUUID().toString() + ".img")
        runCatching {
            files.resolver.openInputStream(uri)?.use { input -> out.outputStream().use { input.copyTo(it) } } ?: return@runCatching null
            out
        }.getOrNull()?.takeIf { it.length() > 0 }
    }

    override fun newCameraFile(): File = File(files.tempDir("camera"), UUID.randomUUID().toString() + ".jpg")
    override fun discard(file: File) { file.delete() }
}

/**
 * D147: the combined state of a file's parts. Any FAILED → FAILED, any GONE → GONE, all done → READY, nothing moving
 * (e.g. a cancelled download with some parts finished) → REMOTE, else MOVING with Σ done chunks / Σ chunks. A share
 * without rows (a 0.14 app restored a 0.15 backup, then was upgraded) is NOT_IN_BACKUP; [FileUi.quota] when the node
 * refused an upload with STATUS_QUOTA. [FileUi.caption] is the body, or the share's caption when the body is the
 * fallback line an older app stored.
 */
internal fun fileUi(m: MessageEntity, parts: List<AttachmentEntity>): FileUi? {
    if (m.kind != MessageKind.FILE) return null
    val share = m.systemData?.let { runCatching { FileShare.parseFrom(it) }.getOrNull() }
    val name = share?.let { FileNames.sanitize(it.name) } ?: ""
    fun done(p: AttachmentEntity) = p.state == AttachmentState.DOWNLOADED || p.state == AttachmentState.UPLOADED
    val state = when {
        share == null -> FileState.INVALID
        parts.isEmpty() || parts.any { it.state == AttachmentState.NOT_IN_BACKUP } -> FileState.NOT_IN_BACKUP
        parts.any { it.state == AttachmentState.FAILED || AttachmentState.uploadFailed(it.state) } -> FileState.FAILED
        parts.any { it.state == AttachmentState.GONE } -> FileState.GONE
        parts.all(::done) -> FileState.READY
        parts.none { it.state == AttachmentState.QUEUED || it.state == AttachmentState.UPLOADING } -> FileState.REMOTE
        else -> FileState.MOVING
    }
    fun chunks(p: AttachmentEntity) = (p.size + BlobCipher.CHUNK - 1) / BlobCipher.CHUNK
    val total = parts.sumOf(::chunks)
    val moved = parts.sumOf { if (done(it)) chunks(it) else it.doneChunks.toLong().coerceIn(0, chunks(it)) }
    val progress = when {
        state == FileState.READY -> 1f
        total <= 0 -> 0f
        else -> (moved.toDouble() / total).toFloat()
    }
    val caption = if (share != null) FileReaders.caption(m, share) else m.body
    return FileUi(name, share?.size ?: 0, FileNames.kind(name), FileNames.risky(name), state, progress, m.outgoing,
        share?.originalPhoto ?: false, parts.firstOrNull()?.thumb ?: share?.thumbnail?.takeIf { !it.isEmpty }?.toByteArray(),
        quota = state == FileState.FAILED && parts.any { it.state == AttachmentState.UPLOAD_QUOTA }, caption = caption)
}
