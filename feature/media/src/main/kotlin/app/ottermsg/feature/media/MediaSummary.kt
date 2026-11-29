package app.ottermsg.feature.media

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import app.ottermsg.core.data.media.FileStore
import app.ottermsg.core.data.media.MediaItem
import app.ottermsg.core.data.media.PhotoStore
import app.ottermsg.core.data.media.SharedCounts
import app.ottermsg.core.data.media.SharedMediaSource
import app.ottermsg.core.ui.components.MediaPreview
import app.ottermsg.core.ui.components.MediaSummaryCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/** D149: what the attachments card shows (contact profile, group info): the counts and the newest previews. */
class MediaSummary @Inject constructor(
    private val media: SharedMediaSource, private val photos: PhotoStore, private val files: FileStore,
) {
    fun counts(cid: Long): Flow<SharedCounts> = media.observeCounts(cid)

    /** The [n] newest previews: compressed photos from [PhotoStore.thumb], originals and files from [FileStore.observeFile]; decoded off Main. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun previews(cid: Long, n: Int = PREVIEWS): Flow<List<MediaPreview>> = media.observeRecent(cid, n).flatMapLatest { items ->
        if (items.isEmpty()) return@flatMapLatest flowOf(emptyList())
        combine(items.map { item ->
            if (item is MediaItem && item.kind == MediaItem.Kind.PHOTO) {
                flow { emit(MediaPreview(item.localId, photos.thumb(item.localId)?.asImageBitmap())) }
            } else {
                files.observeFile(item.localId).map { f -> MediaPreview(item.localId, f?.thumb?.let(::decodeThumb), file = item !is MediaItem) }
            }
        }) { it.toList() }
    }.flowOn(Dispatchers.Default)

    companion object { const val PREVIEWS = 4 }
}

/** A small JPEG thumbnail, or null when it does not decode. Call off the main thread. */
internal fun decodeThumb(b: ByteArray): ImageBitmap? =
    runCatching { BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() }.getOrNull()

/** «Медиа, файлы и ссылки · N» with the previews (D149). */
@Composable
fun ChatMediaCard(count: Int, previews: List<MediaPreview>, onClick: () -> Unit, modifier: Modifier = Modifier) =
    MediaSummaryCard(stringResource(R.string.profile_media_all), count, previews, onClick, modifier)
