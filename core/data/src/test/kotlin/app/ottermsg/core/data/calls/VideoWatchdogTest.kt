package app.ottermsg.core.data.calls

import app.ottermsg.core.data.calls.VideoWatchdog.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoWatchdogTest {
    /** Feeds one sample per second from [fromMs] (inclusive) for [seconds]; returns the non-NONE actions with their time. */
    private fun VideoWatchdog.run(fromMs: Long, seconds: Int, kbps: (Long) -> Long?): List<Pair<Long, Action>> =
        (0 until seconds).mapNotNull { i -> val t = fromMs + i * 1_000L; sample(kbps(t), t).takeIf { it != Action.NONE }?.let { t to it } }

    @Test fun pausesAfterTenSecondsBelow150() {
        val w = VideoWatchdog()
        assertEquals(emptyList<Any>(), w.run(0, 10) { 100 })        // t = 0 … 9 s
        assertEquals(Action.PAUSE, w.sample(100, 10_000))
        assertTrue(w.paused)
    }

    @Test fun oneGoodOrUnknownSampleRestartsTheCount() {
        val w = VideoWatchdog()
        w.run(0, 9) { 100 }
        assertEquals(Action.NONE, w.sample(150, 9_000))
        assertEquals(emptyList<Any>(), w.run(10_000, 9) { 100 })
        assertEquals(Action.NONE, w.sample(null, 19_000))
        assertEquals(emptyList<Any>(), w.run(20_000, 10) { 100 })
        assertEquals(Action.PAUSE, w.sample(100, 30_000))
    }

    @Test fun burstAfter15sResumesAfter15sAbove400() {
        val w = VideoWatchdog()
        w.run(0, 10) { 100 }; assertEquals(Action.PAUSE, w.sample(100, 10_000))
        assertEquals(emptyList<Any>(), w.run(11_000, 14) { 900 })  // nothing measurable while paused
        assertEquals(Action.PROBE_START, w.sample(900, 25_000))
        assertEquals(emptyList<Any>(), w.run(26_000, 15) { 900 })  // the burst's first sample only starts it
        assertEquals(Action.RESUME, w.sample(900, 41_000))
        assertFalse(w.paused)
    }

    @Test fun aFailedBurstStopsAfterFiveSecondsAndBacksOff() {
        val w = VideoWatchdog()
        w.run(0, 10) { 100 }; w.sample(100, 10_000)
        val acts = w.run(11_000, 400) { 200 }.map { it.second to it.first }
        val starts = acts.filter { it.first == Action.PROBE_START }.map { it.second }
        val stops = acts.filter { it.first == Action.PROBE_STOP }.map { it.second }
        assertEquals(listOf(25_000L, 60_000L, 125_000L, 250_000L, 375_000L), starts.take(5))
        assertEquals(starts.take(5).map { it + 5_000 }, stops.take(5))
        assertTrue(Action.RESUME !in acts.map { it.first })
    }

    @Test fun noFlapping() {
        val w = VideoWatchdog()
        assertEquals(emptyList<Any>(), w.run(0, 120) { t -> if ((t / 1000) % 2 == 0L) 140 else 160 })
        w.run(120_000, 10) { 100 }; assertEquals(Action.PAUSE, w.sample(100, 130_000))
        val acts = w.run(131_000, 300) { t -> if ((t / 1000) % 2 == 0L) 390 else 410 }
        assertTrue("must never resume on a link that keeps dipping under 400: $acts", acts.none { it.second == Action.RESUME })
    }

    @Test fun restartPausedWaitsAFullDelay() {
        val w = VideoWatchdog()
        w.restartPaused(1_000)
        assertTrue(w.paused)
        assertEquals(Action.NONE, w.sample(900, 15_000))
        assertEquals(Action.PROBE_START, w.sample(900, 16_000))
        w.reset()
        assertFalse(w.paused)
    }
}
