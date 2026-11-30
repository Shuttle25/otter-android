package app.ottermsg.core.data.media

/** D159: pure crop maths for the photo editor; sizes are the FULL-resolution photo as shown (after turns). */
object CropGeometry {
    enum class Handle(val l: Boolean = false, val t: Boolean = false, val r: Boolean = false, val b: Boolean = false) {
        MOVE, LEFT(l = true), TOP(t = true), RIGHT(r = true), BOTTOM(b = true),
        TOP_LEFT(l = true, t = true), TOP_RIGHT(r = true, t = true), BOTTOM_LEFT(l = true, b = true), BOTTOM_RIGHT(r = true, b = true);
        val corner: Boolean get() = (l || r) && (t || b)
    }

    const val MIN_FRACTION = 0.05f
    const val MIN_PX = 64f

    /** Size of an oriented w×h photo after [rotation] counter-clockwise quarter turns. */
    fun displaySize(w: Int, h: Int, rotation: Int): Pair<Int, Int> = if (rotation % 2 == 0) w to h else h to w

    /** The largest centred rectangle with width/height = [ratio] (in pixels) inside a w×h photo; null = whole photo. */
    fun forRatio(ratio: Float?, w: Int, h: Int): NRect {
        if (ratio == null) return NRect.FULL
        var cw = w.toFloat(); var ch = cw / ratio
        if (ch > h) { ch = h.toFloat(); cw = ch * ratio }
        val l = (w - cw) / 2f / w; val t = (h - ch) / 2f / h
        return NRect(l, t, l + cw / w, t + ch / h)
    }

    /** Moves [handle] by dx, dy pixels of the w×h photo; keeps [ratio] (width/height in pixels) when not null. */
    fun drag(c: NRect, handle: Handle, dx: Float, dy: Float, ratio: Float?, w: Int, h: Int): NRect {
        val W = w.toFloat(); val H = h.toFloat()
        val minW = maxOf(MIN_FRACTION * W, MIN_PX).coerceAtMost(W)
        val minH = maxOf(MIN_FRACTION * H, MIN_PX).coerceAtMost(H)
        var l = c.left * W; var t = c.top * H; var r = c.right * W; var b = c.bottom * H
        if (handle == Handle.MOVE) {
            val ox = dx.coerceIn(-l, W - r); val oy = dy.coerceIn(-t, H - b)
            l += ox; r += ox; t += oy; b += oy
        } else if (ratio == null) {
            if (handle.l) l = (l + dx).coerceIn(0f, r - minW)
            if (handle.r) r = (r + dx).coerceIn(l + minW, W)
            if (handle.t) t = (t + dy).coerceIn(0f, b - minH)
            if (handle.b) b = (b + dy).coerceIn(t + minH, H)
        } else {
            val loW = maxOf(minW, minH * ratio)
            when {
                handle.corner -> {
                    val ax = if (handle.l) r else l; val ay = if (handle.t) b else t
                    val byX = (r - l) + if (handle.l) -dx else dx
                    val byY = ((b - t) + if (handle.t) -dy else dy) * ratio
                    val maxW = minOf(if (handle.l) ax else W - ax, (if (handle.t) ay else H - ay) * ratio)
                    val nw = clamp(if (kotlin.math.abs(dx) >= kotlin.math.abs(dy * ratio)) byX else byY, loW, maxW)
                    val nh = nw / ratio
                    if (handle.l) { l = ax - nw; r = ax } else { l = ax; r = ax + nw }
                    if (handle.t) { t = ay - nh; b = ay } else { t = ay; b = ay + nh }
                }
                handle.l || handle.r -> {
                    val cy = (t + b) / 2f
                    val maxW = minOf(if (handle.l) r else W - l, 2f * minOf(cy, H - cy) * ratio)
                    val nw = clamp((r - l) + if (handle.l) -dx else dx, loW, maxW)
                    if (handle.l) l = r - nw else r = l + nw
                    t = cy - nw / ratio / 2f; b = cy + nw / ratio / 2f
                }
                else -> {
                    val cx = (l + r) / 2f
                    val loH = loW / ratio
                    val maxH = minOf(if (handle.t) b else H - t, 2f * minOf(cx, W - cx) / ratio)
                    val nh = clamp((b - t) + if (handle.t) -dy else dy, loH, maxH)
                    if (handle.t) t = b - nh else b = t + nh
                    l = cx - nh * ratio / 2f; r = cx + nh * ratio / 2f
                }
            }
        }
        return NRect(l / W, t / H, r / W, b / H)
    }

    /** One counter-clockwise quarter turn of what the user sees; the crop turns with the picture. */
    fun rotateCcw(e: PhotoEdit): PhotoEdit {
        val c = e.crop
        // rotating the shown picture CCW = one more CCW turn before the mirror, or one fewer after it
        val rot = if (e.flipH) (e.rotation + 3) % 4 else (e.rotation + 1) % 4
        return e.copy(rotation = rot, crop = NRect(c.top, 1f - c.right, c.bottom, 1f - c.left))
    }

    /** Mirror left↔right of what the user sees; the crop mirrors with it. */
    fun flip(e: PhotoEdit): PhotoEdit =
        e.copy(flipH = !e.flipH, crop = NRect(1f - e.crop.right, e.crop.top, 1f - e.crop.left, e.crop.bottom))

    /** The crop in 0..1 coordinates of the un-turned file, for [quarterTurns] CCW turns followed by [flipH]. */
    fun toSource(crop: NRect, quarterTurns: Int, flipH: Boolean): NRect {
        var r = if (flipH) NRect(1f - crop.right, crop.top, 1f - crop.left, crop.bottom) else crop
        repeat(((quarterTurns % 4) + 4) % 4) { r = NRect(1f - r.bottom, r.left, 1f - r.top, r.right) }
        return r
    }

    /** CCW quarter turns that ExifInterface.rotationDegrees (clockwise) means. */
    fun exifTurns(rotationDegrees: Int): Int = ((360 - rotationDegrees) / 90) % 4

    private fun clamp(v: Float, lo: Float, hi: Float): Float = if (lo > hi) hi else v.coerceIn(lo, hi)
}
