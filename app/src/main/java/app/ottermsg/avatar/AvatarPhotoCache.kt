package app.ottermsg.avatar

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.ottermsg.core.data.avatar.AvatarRepository
import app.ottermsg.core.data.di.ApplicationScope
import app.ottermsg.core.database.entity.AvatarEntity
import app.ottermsg.core.ui.components.AvatarPhotos
import app.ottermsg.core.ui.components.toHexKey
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * D162: every stored profile photo decoded once (per version) at ≤ [EDGE] px, for [app.ottermsg.core.ui.components.OtterAvatar]
 * through `LocalAvatarPhotos` and for the incoming-call notification. Decoding runs on [decodeOn]; the map is snapshot
 * state written on [applyOn] (the main thread), so avatars recompose when a photo arrives, changes or is removed.
 * A photo that fails to decode gets no entry (initials).
 */
@Singleton
class AvatarPhotoCache internal constructor(
    source: Flow<List<AvatarEntity>>, scope: CoroutineScope, private val decodeOn: CoroutineDispatcher,
    private val applyOn: CoroutineDispatcher,
) : AvatarPhotos {
    @Inject constructor(repo: AvatarRepository, @ApplicationScope scope: CoroutineScope) :
        this(repo.observePhotos(), scope, Dispatchers.Default, Dispatchers.Main)

    private val photos = mutableStateMapOf<String, ImageBitmap>()
    /** Version decoded per user (touched only by the collector). */
    private val versions = HashMap<String, Long>()

    init { scope.launch { source.collect { update(it) } } }

    override fun small(userId: ByteArray): ImageBitmap? = photos[userId.toHexKey()]

    /** The decoded photo as an Android bitmap (notifications), or null. */
    fun bitmap(userId: ByteArray): Bitmap? = small(userId)?.asAndroidBitmap()

    private suspend fun update(rows: List<AvatarEntity>) {
        val live = rows.filter { it.jpeg != null }.associateBy { it.userId.toHexKey() }
        val changed = live.filter { (k, r) -> versions[k] != r.version }
        val decoded = if (changed.isEmpty()) emptyMap()
            else withContext(decodeOn) { changed.mapValues { (_, r) -> decode(r.jpeg!!)?.asImageBitmap() } }
        withContext(applyOn) {
            (versions.keys - live.keys).forEach { versions.remove(it); photos.remove(it) }
            decoded.forEach { (k, b) ->
                versions[k] = changed.getValue(k).version
                if (b != null) photos[k] = b else photos.remove(k)
            }
        }
    }

    companion object {
        const val EDGE = 256

        /** Sub-sampled so the long edge stays ≥ [EDGE], then scaled down to [EDGE] (never up); null if not a picture. */
        fun decode(jpeg: ByteArray): Bitmap? = runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            var s = 1
            while (max(bounds.outWidth, bounds.outHeight) / (s * 2) >= EDGE) s *= 2
            val raw = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = s })
                ?: return@runCatching null
            val long = max(raw.width, raw.height)
            if (long <= EDGE) raw
            else Bitmap.createScaledBitmap(raw, (raw.width * EDGE.toFloat() / long).roundToInt().coerceAtLeast(1),
                (raw.height * EDGE.toFloat() / long).roundToInt().coerceAtLeast(1), true)
        }.getOrNull()
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class AvatarPhotosModule {
    @Binds abstract fun bind(cache: AvatarPhotoCache): AvatarPhotos
}
