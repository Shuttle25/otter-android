package app.ottermsg.core.data.media

import android.net.Uri

/** D147: what the conversation and media screens need for files (a fake in UI tests). */
interface FileSender {
    /** Seals [uri] into parts and queues the message; returns the local id on Ok. */
    suspend fun sendFile(conversationId: Long, uri: Uri, caption: String): Pair<SendFileResult, Long?>
    /**
     * Sends the photo at [file] in original quality as a file (`original_photo`), without location and camera details
     * (D147). An Otter-owned [file] (app cache/files) is cleaned in place, any other is copied first and left untouched.
     * A format that can't be cleaned returns NeedsChoice unless [asIs]; an [edit] (D159) is rendered first (no question).
     */
    suspend fun sendOriginalPhoto(conversationId: Long, file: java.io.File, caption: String, asIs: Boolean = false, edit: PhotoEdit? = null): Pair<SendFileResult, Long?>

    companion object {
        /** Default for screens and tests without files: nothing is sent. */
        val NONE: FileSender = object : FileSender {
            override suspend fun sendFile(conversationId: Long, uri: Uri, caption: String) = SendFileResult.NotAllowed to null
            override suspend fun sendOriginalPhoto(conversationId: Long, file: java.io.File, caption: String, asIs: Boolean, edit: PhotoEdit?) =
                SendFileResult.NotAllowed to null
        }
    }
}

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

/** `content://<pkg>.filecontent/<localId>/<name>`. (Moved verbatim from FileReaders in DSK1.) */
fun FileReaders.uri(packageName: String, localId: Long, name: String): Uri =
    Uri.Builder().scheme("content").authority(authority(packageName)).appendPath(localId.toString()).appendPath(name).build()
