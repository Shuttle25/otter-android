package app.ottermsg.core.data.media

import app.ottermsg.core.crypto.BlobCipher
import app.ottermsg.core.data.messaging.ConversationStore
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.entity.AttachmentEntity
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.model.AttachmentState
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.core.database.model.MessageStatus
import app.ottermsg.core.database.tx
import app.ottermsg.proto.v1.FileShare
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * D147/D149: file download, cancel and state for the screens, shared by the phone and desktop (DSK1: moved verbatim
 * from MediaRepository, which delegates to it). The phone builds its one instance inside MediaRepository (so its
 * constructor and tests stay unchanged); the @Inject constructor is for the desktop's Dagger graph. It keeps no state.
 */
@Singleton
class FileTransfers @Inject constructor(
    private val db: OtterDatabase, private val media: MediaTransfers, private val files: MediaFiles,
    private val messages: ConversationStore, private val fileCheck: FileShareCheck, private val freeSpace: FreeSpace,
) {
    private val dao = db.attachmentDao()

    fun observeFile(localId: Long): Flow<FileUi?> =
        combine(db.messageDao().observeOne(localId), dao.observeParts(localId)) { m, parts -> m?.let { fileUi(it, parts) } }

    fun observeFiles(conversationId: Long): Flow<Map<Long, FileUi>> = combine(
        db.messageDao().observeMediaAndFiles(conversationId).map { ms -> ms.filter { it.kind == MessageKind.FILE } },
        dao.observeFileParts(conversationId).map { ps -> ps.groupBy { it.messageLocalId } },
    ) { ms, parts -> buildMap { for (m in ms) fileUi(m, parts[m.localId].orEmpty())?.let { put(m.localId, it) } } }
        .flowOn(Dispatchers.Default)

    suspend fun downloadFile(localId: Long): DownloadResult {
        fun wanted(p: AttachmentEntity) = p.state == AttachmentState.REMOTE || p.state == AttachmentState.FAILED
        val need = dao.parts(localId).filter(::wanted).sumOf { it.size }
        if (need == 0L) return DownloadResult.NotAvailable
        if (withContext(Dispatchers.IO) { freeSpace.bytes() } < need + FileLimits.FREE_SPACE_MARGIN) return DownloadResult.NoSpace
        val queued = db.tx {
            dao.parts(localId).filter(::wanted)
                .onEach { dao.update(it.copy(state = AttachmentState.QUEUED, attempts = 0, nextAttemptMs = 0)) }.isNotEmpty()
        }
        if (!queued) return DownloadResult.NotAvailable
        media.kick()
        return DownloadResult.Ok
    }

    suspend fun cancel(localId: Long) {
        val m = db.messageDao().get(localId)?.takeIf { it.kind == MessageKind.FILE } ?: return
        if (m.outgoing) {
            if (m.status == MessageStatus.PENDING) messages.deleteLocal(localId)
            return
        }
        val names = db.tx {
            dao.parts(localId).filter { it.state == AttachmentState.QUEUED }.mapNotNull { p ->
                dao.update(p.copy(state = AttachmentState.REMOTE, doneChunks = 0, attempts = 0, nextAttemptMs = 0))
                p.file
            }
        }
        withContext(Dispatchers.IO) { names.forEach { files.part(it).delete() } }
    }

    /** «Сохранить в Загрузки»: the share and an open reader of file [localId], or null. The caller closes the reader. */
    suspend fun openForSave(localId: Long): Pair<FileShare, MultiPartReader>? {
        val share = FileReaders.share(db.messageDao().get(localId)) ?: return null
        val reader = FileReaders.open(db, files, localId, fileCheck.slice) ?: return null
        return share to reader
    }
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
