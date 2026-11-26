package app.ottermsg.core.data.location

/** D140 live-update cadence: moved >= 30 m and >= 30 s since the last send, or a 5-min heartbeat. */
object UpdatePolicy {
    const val MIN_INTERVAL_MS = 30_000L
    const val MIN_MOVE_M = 30.0
    const val HEARTBEAT_MS = 300_000L
    /** Envelope expiry of an update: created + 300 s. */
    const val UPDATE_TTL_MS = 300_000L
    /** Expiry of the stop of an open-ended share: now + 7 days. */
    const val OPEN_STOP_TTL_MS = 7 * 86_400_000L
    const val STALE_MS = 900_000L // open-ended share without updates → «Нет обновлений»

    /** [last] is the fix sent at [lastSentMs] (null: nothing sent yet). */
    fun shouldSend(last: Fix?, lastSentMs: Long, fix: Fix, now: Long): Boolean = when {
        last == null -> true
        now - lastSentMs < MIN_INTERVAL_MS -> false
        LocationCodec.distanceM(last, fix) >= MIN_MOVE_M -> true
        else -> now - lastSentMs >= HEARTBEAT_MS
    }
}
