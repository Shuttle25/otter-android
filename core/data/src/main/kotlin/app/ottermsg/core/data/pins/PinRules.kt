package app.ottermsg.core.data.pins

import app.ottermsg.core.database.entity.PinEntity

/** D161: pure rules for pins. */
object PinRules {
    /** At most this many visible pins per chat; older ones are unpinned. */
    const val MAX_VISIBLE = 10
    /** At most this many pending pins (message not arrived yet) per chat. */
    const val MAX_PENDING = 50
    /** A pending pin is dropped after this long. */
    const val PENDING_TTL_MS = 7L * 24 * 3600 * 1000
    /** A sender clock at most this far in the future is believed. */
    const val FUTURE_MS = 5L * 60 * 1000
    /** Characters of the message shown in the strip and the system line. */
    const val SNIPPET = 40

    /** Newest first, ties by message id bytes (unsigned) — the DAO's ORDER BY, so every phone caps the same pins. */
    val ORDER: Comparator<PinEntity> =
        compareByDescending<PinEntity> { it.pinnedMs }.thenComparator { a, b -> compareBytes(a.messageId, b.messageId) }

    /** Last writer wins: an event applies only when strictly newer than the stored row. */
    fun accept(stored: PinEntity?, eventMs: Long): Boolean = stored == null || eventMs > stored.updatedMs

    /** The event time: the sender's sent_ms, never more than [FUTURE_MS] ahead of [now]; [now] when missing. */
    fun clamp(sentMs: Long, now: Long): Long = if (sentMs <= 0) now else minOf(sentMs, now + FUTURE_MS)

    /** The pins beyond the newest [MAX_VISIBLE]; [visibleInOrder] must be in [ORDER]. */
    fun overCap(visibleInOrder: List<PinEntity>): List<PinEntity> = visibleInOrder.drop(MAX_VISIBLE)

    /** memcmp order, like SQLite's BLOB comparison. */
    private fun compareBytes(a: ByteArray, b: ByteArray): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val c = (a[i].toInt() and 0xff) - (b[i].toInt() and 0xff)
            if (c != 0) return c
        }
        return a.size - b.size
    }
}
