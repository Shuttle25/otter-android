package app.ottermsg.core.data.avatar

/**
 * D162: reads a JPEG's frame size from its header without decoding. Accepts baseline, extended and progressive frames
 * (SOF0..SOF2) found within the first 64 KiB. Null when it isn't a well-formed JPEG header.
 */
object JpegHeader {
    private const val SCAN_LIMIT = 64 * 1024

    /** (width, height), or null. */
    fun size(b: ByteArray): Pair<Int, Int>? {
        if (b.size < 4 || u(b, 0) != 0xFF || u(b, 1) != 0xD8) return null
        var i = 2
        while (i + 4 <= minOf(b.size, SCAN_LIMIT)) {
            if (u(b, i) != 0xFF) return null
            val marker = u(b, i + 1)
            if (marker == 0xFF) { i++; continue }                                              // fill byte
            if (marker == 0xD8 || marker in 0xD0..0xD7 || marker == 0x01) { i += 2; continue } // no length
            if (marker == 0xD9 || marker == 0xDA) return null                                  // EOI / SOS before any SOF
            val len = (u(b, i + 2) shl 8) or u(b, i + 3)
            if (len < 2 || i + 2 + len > b.size) return null
            if (marker in 0xC0..0xC2) {
                if (len < 7) return null
                val h = (u(b, i + 5) shl 8) or u(b, i + 6)
                val w = (u(b, i + 7) shl 8) or u(b, i + 8)
                return if (w > 0 && h > 0) w to h else null
            }
            i += 2 + len
        }
        return null
    }

    private fun u(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
}

/** D162: limits for profile photos, mine and received. */
object AvatarRules {
    const val EDGE = 640
    const val MIN_EDGE = 64
    const val MAX_BYTES = 96 * 1024
    const val QUALITIES = "85,75,65"
    const val FUTURE_MS = 24L * 3600 * 1000
    const val RECORD_TTL_MS = 30L * 24 * 3600 * 1000

    /** At most [MAX_BYTES], a JPEG header, both sides [MIN_EDGE]..[EDGE]. */
    fun valid(jpeg: ByteArray): Boolean {
        if (jpeg.isEmpty() || jpeg.size > MAX_BYTES) return false
        val (w, h) = JpegHeader.size(jpeg) ?: return false
        return w in MIN_EDGE..EDGE && h in MIN_EDGE..EDGE
    }
}
