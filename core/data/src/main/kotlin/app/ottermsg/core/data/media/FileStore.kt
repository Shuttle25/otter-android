package app.ottermsg.core.data.media

import android.net.Uri

enum class SendFileResult { Ok, Empty, TooLarge, NoSpace, Unreadable, NotAllowed }

/** D147: what the conversation and media screens need for files (a fake in UI tests). */
interface FileSender {
    /** Seals [uri] into parts and queues the message; returns the local id on Ok. */
    suspend fun sendFile(conversationId: Long, uri: Uri, caption: String): Pair<SendFileResult, Long?>
    /** Sends the photo at [file] in original quality as a file (`original_photo`); the caller owns [file]. */
    suspend fun sendOriginalPhoto(conversationId: Long, file: java.io.File, caption: String): Pair<SendFileResult, Long?>
}

/** Free bytes on the data partition (fake in tests). */
fun interface FreeSpace { fun bytes(): Long }
