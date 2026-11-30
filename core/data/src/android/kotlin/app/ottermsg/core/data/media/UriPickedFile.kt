package app.ottermsg.core.data.media

import android.content.ContentResolver
import android.net.Uri

/** DSK1: a picked content Uri ([nameAndSize] is MessageRepository.queryNameAndSize moved verbatim). */
class UriPickedFile(private val resolver: ContentResolver, private val uri: Uri) : PickedFile {
    /** Display name and declared size from the provider; the size is -1 when unknown. */
    override fun nameAndSize(): Pair<String, Long> {
        val cols = arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE)
        runCatching {
            resolver.query(uri, cols, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val n = c.getColumnIndex(cols[0]).takeIf { it >= 0 && !c.isNull(it) }?.let(c::getString)
                    val sz = c.getColumnIndex(cols[1]).takeIf { it >= 0 && !c.isNull(it) }?.let(c::getLong) ?: -1L
                    return (n ?: uri.lastPathSegment.orEmpty()) to sz
                }
            }
        }
        return uri.lastPathSegment.orEmpty() to -1L
    }

    override fun open() = resolver.openInputStream(uri)
}

/** DSK1: the phone's [FileSender] (Uri from the picker) over the engine's [PickedFileSender]. */
class UriFileSender(private val sender: PickedFileSender, private val resolver: ContentResolver) : FileSender {
    override suspend fun sendFile(conversationId: Long, uri: Uri, caption: String) =
        sender.sendFile(conversationId, UriPickedFile(resolver, uri), caption)
    override suspend fun sendOriginalPhoto(conversationId: Long, file: java.io.File, caption: String, asIs: Boolean, edit: PhotoEdit?) =
        sender.sendOriginalPhoto(conversationId, file, caption, asIs, edit)
}
