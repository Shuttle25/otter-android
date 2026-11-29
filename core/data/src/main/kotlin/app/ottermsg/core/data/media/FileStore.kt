package app.ottermsg.core.data.media

import android.net.Uri
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.entity.AttachmentEntity
import app.ottermsg.core.database.entity.MessageEntity
import app.ottermsg.core.database.model.AttachmentState
import app.ottermsg.core.database.model.MessageKind
import app.ottermsg.proto.v1.FileShare

/** NeedsChoice (D147): an original photo whose format can't be cleaned; the UI asks «Сжать» / «Отправить как есть». */
enum class SendFileResult { Ok, Empty, TooLarge, NoSpace, Unreadable, NotAllowed, NeedsChoice }

/** D147: what the conversation and media screens need for files (a fake in UI tests). */
interface FileSender {
    /** Seals [uri] into parts and queues the message; returns the local id on Ok. */
    suspend fun sendFile(conversationId: Long, uri: Uri, caption: String): Pair<SendFileResult, Long?>
    /**
     * Sends the photo at [file] in original quality as a file (`original_photo`), without location and camera details
     * (D147). An Otter-owned [file] (app cache/files) is cleaned in place, any other is copied first and left untouched.
     * A format that can't be cleaned returns NeedsChoice unless [asIs].
     */
    suspend fun sendOriginalPhoto(conversationId: Long, file: java.io.File, caption: String, asIs: Boolean = false): Pair<SendFileResult, Long?>

    companion object {
        /** Default for screens and tests without files: nothing is sent. */
        val NONE: FileSender = object : FileSender {
            override suspend fun sendFile(conversationId: Long, uri: Uri, caption: String) = SendFileResult.NotAllowed to null
            override suspend fun sendOriginalPhoto(conversationId: Long, file: java.io.File, caption: String, asIs: Boolean) =
                SendFileResult.NotAllowed to null
        }
    }
}

/** Free bytes on the data partition (fake in tests). */
fun interface FreeSpace { fun bytes(): Long }

/** NoSpace: «Недостаточно места на телефоне», nothing queued; NotAvailable: nothing left to fetch. */
enum class DownloadResult { Ok, NoSpace, NotAvailable }

enum class FileState { REMOTE, MOVING, READY, FAILED, GONE, NOT_IN_BACKUP, INVALID }

/** One file message as the bubble and the media screens show it (all parts combined). */
data class FileUi(val name: String, val size: Long, val kind: FileKind, val risky: Boolean, val state: FileState,
                  val progress: Float, val outgoing: Boolean, val original: Boolean, val thumb: ByteArray?,
                  val quota: Boolean = false, val caption: String = "")

/** D147: download, cancel, open, save (a fake in UI tests). */
interface FileStore {
    fun observeFile(localId: Long): kotlinx.coroutines.flow.Flow<FileUi?>
    /** D149: every file message of chat [conversationId] by local id, from one parts query (the shared media lists). */
    fun observeFiles(conversationId: Long): kotlinx.coroutines.flow.Flow<Map<Long, FileUi>> = kotlinx.coroutines.flow.flowOf(emptyMap())
    /** Every REMOTE/FAILED part → QUEUED, if the phone has room for them plus [FileLimits.FREE_SPACE_MARGIN]. */
    suspend fun downloadFile(localId: Long): DownloadResult
    /** Incoming: back to «Скачать» (partial ciphertext deleted); outgoing PENDING: deleted like «Удалить». */
    suspend fun cancel(localId: Long)
    /** content:// URI for ACTION_VIEW / ACTION_SEND (read grant added by the caller), or null when not readable. */
    suspend fun contentUri(localId: Long): Uri?
    fun downloadsNeedPermission(): Boolean
    suspend fun saveToDownloads(localId: Long): Boolean

    companion object {
        /** Default for screens and tests without files: no file is known. */
        val NONE: FileStore = object : FileStore {
            override fun observeFile(localId: Long) = kotlinx.coroutines.flow.flowOf<FileUi?>(null)
            override suspend fun downloadFile(localId: Long) = DownloadResult.NotAvailable
            override suspend fun cancel(localId: Long) {}
            override suspend fun contentUri(localId: Long): Uri? = null
            override fun downloadsNeedPermission() = false
            override suspend fun saveToDownloads(localId: Long) = false
        }
    }
}

/** D147: plaintext of stored files, decrypted on demand (FileContentProvider, Downloads); never written to app storage. */
object FileReaders {
    fun authority(packageName: String) = "$packageName.filecontent"

    /** `content://<pkg>.filecontent/<localId>/<name>`. */
    fun uri(packageName: String, localId: Long, name: String): Uri =
        Uri.Builder().scheme("content").authority(authority(packageName)).appendPath(localId.toString()).appendPath(name).build()

    /** The share of a FILE message with its name sanitized again, or null. */
    fun share(m: MessageEntity?): FileShare? {
        if (m?.kind != MessageKind.FILE) return null
        val s = m.systemData?.let { runCatching { FileShare.parseFrom(it) }.getOrNull() } ?: return null
        return s.toBuilder().setName(FileNames.sanitize(s.name)).build()
    }

    /** The caption to show: the body, or the share's caption when the body is the fallback line an older app stored. */
    fun caption(m: MessageEntity): String {
        val s = m.systemData?.let { runCatching { FileShare.parseFrom(it) }.getOrNull() } ?: return m.body
        return caption(m, s)
    }

    internal fun caption(m: MessageEntity, s: FileShare): String =
        if (m.body == FileNames.fallbackText(s.name, s.size, s.caption)) s.caption else m.body

    /** Every part's ciphertext is complete on the phone: downloaded, or an own original (on disk from the start). */
    fun readable(outgoing: Boolean, parts: List<AttachmentEntity>): Boolean = parts.isNotEmpty() && parts.all {
        it.file != null && if (outgoing) it.state == AttachmentState.UPLOADING || it.state == AttachmentState.UPLOADED
            else it.state == AttachmentState.DOWNLOADED
    }

    /** A reader over message [localId]'s parts, or null when it is not a readable file. The caller closes it. */
    suspend fun open(db: OtterDatabase, files: MediaFiles, localId: Long, slice: Long = FileLimits.SLICE): MultiPartReader? {
        val m = db.messageDao().get(localId) ?: return null
        val share = share(m) ?: return null
        val parts = db.attachmentDao().parts(localId)
        if (!readable(m.outgoing, parts)) return null
        return runCatching {
            MultiPartReader(parts.map { MultiPartReader.Src(files.file(it.file!!), it.key, it.blobKey) }, share.size, slice)
        }.getOrNull()
    }
}
