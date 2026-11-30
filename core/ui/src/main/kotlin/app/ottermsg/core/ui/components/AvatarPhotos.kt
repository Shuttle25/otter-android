package app.ottermsg.core.ui.components

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap

/**
 * D162: decoded profile photos (≤ 256 px) by user id; provided at the app roots, read by [OtterAvatar]. An
 * implementation backed by snapshot state makes the avatars recompose when a photo arrives, changes or goes.
 */
interface AvatarPhotos { fun small(userId: ByteArray): ImageBitmap? }

object NoAvatarPhotos : AvatarPhotos { override fun small(userId: ByteArray): ImageBitmap? = null }

val LocalAvatarPhotos = staticCompositionLocalOf<AvatarPhotos> { NoAvatarPhotos }

/** The key an [AvatarPhotos] implementation uses for a user id: lowercase hex. */
fun ByteArray.toHexKey(): String = joinToString("") { "%02x".format(it) }
