package app.ottermsg.core.data.media

/** D159: a rectangle in 0..1 coordinates of the photo as the editor shows it (after orientation, turns and mirror). */
data class NRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    companion object { val FULL = NRect(0f, 0f, 1f, 1f) }
}

/**
 * D159: what the photo editor changed. [rotation] = counter-clockwise quarter turns (0..3) of the oriented photo,
 * then [flipH] mirrors it left↔right, then [crop] (in the coordinates of that result) cuts it.
 */
data class PhotoEdit(val rotation: Int = 0, val flipH: Boolean = false, val crop: NRect = NRect.FULL) {
    val isIdentity: Boolean get() = rotation % 4 == 0 && !flipH && crop == NRect.FULL

    /** For SavedStateHandle / rememberSaveable (no Parcelable in the shared module). */
    fun encode(): String = "$rotation,${if (flipH) 1 else 0},${crop.left},${crop.top},${crop.right},${crop.bottom}"

    companion object {
        fun decode(s: String?): PhotoEdit? = runCatching {
            val p = s!!.split(',')
            require(p.size == 6)
            val r = p[0].toInt(); require(r in 0..3)
            val c = NRect(p[2].toFloat(), p[3].toFloat(), p[4].toFloat(), p[5].toFloat())
            require(c.left >= 0f && c.top >= 0f && c.right <= 1f && c.bottom <= 1f && c.left < c.right && c.top < c.bottom)
            PhotoEdit(r, p[1] == "1", c)
        }.getOrNull()
    }
}
