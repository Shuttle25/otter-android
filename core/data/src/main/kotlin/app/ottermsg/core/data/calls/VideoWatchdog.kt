package app.ottermsg.core.data.calls

/**
 * Weak-link pause (D126), pure. One [sample] per second while the camera is on and the call screen is visible.
 * While paused nothing measures the link (WebRTC's estimate stays near the audio rate when only audio flows), so
 * short test bursts of video are sent: resume needs 15 s ≥ 400 kbit/s inside a burst.
 */
class VideoWatchdog {
    enum class Action { NONE, PAUSE, PROBE_START, PROBE_STOP, RESUME }

    private sealed interface S
    private data class Sending(val belowSinceMs: Long?) : S
    private data class Paused(val nextBurstMs: Long, val step: Int) : S
    private data class Probing(val startMs: Long, val aboveSinceMs: Long?, val step: Int) : S

    private var s: S = Sending(null)
    /** True from PAUSE until RESUME (also during a burst). */
    val paused: Boolean get() = s !is Sending

    fun reset() { s = Sending(null) }

    /** The pause continues after a gap (screen hidden): the next burst comes a full first delay later. */
    fun restartPaused(nowMs: Long) { s = Paused(nowMs + BURST_DELAYS_MS[0], 0) }

    fun sample(kbps: Long?, nowMs: Long): Action = when (val c = s) {
        is Sending ->
            if (kbps == null || kbps >= PAUSE_BELOW_KBPS) { s = Sending(null); Action.NONE }
            else {
                val since = c.belowSinceMs ?: nowMs
                if (nowMs - since >= PAUSE_AFTER_MS) { s = Paused(nowMs + BURST_DELAYS_MS[0], 0); Action.PAUSE }
                else { s = Sending(since); Action.NONE }
            }
        is Paused ->
            if (nowMs >= c.nextBurstMs) { s = Probing(nowMs, null, c.step); Action.PROBE_START } else Action.NONE
        is Probing ->
            if (kbps != null && kbps >= RESUME_ABOVE_KBPS) {
                val since = c.aboveSinceMs ?: nowMs
                if (nowMs - since >= RESUME_AFTER_MS) { s = Sending(null); Action.RESUME }
                else { s = c.copy(aboveSinceMs = since); Action.NONE }
            } else if (c.aboveSinceMs != null || nowMs - c.startMs >= BURST_GRACE_MS) {
                val step = (c.step + 1).coerceAtMost(BURST_DELAYS_MS.lastIndex)
                s = Paused(nowMs + BURST_DELAYS_MS[step], step)
                Action.PROBE_STOP
            } else Action.NONE
    }

    companion object {
        const val PAUSE_BELOW_KBPS = 150L
        const val PAUSE_AFTER_MS = 10_000L
        const val RESUME_ABOVE_KBPS = 400L
        const val RESUME_AFTER_MS = 15_000L
        /** A burst that has not reached 400 kbit/s after this long ends (audio must not suffer for long). */
        const val BURST_GRACE_MS = 5_000L
        /** Pause → first burst, then after each failed burst. */
        val BURST_DELAYS_MS = longArrayOf(15_000, 30_000, 60_000, 120_000)
    }
}
