package app.ottermsg.core.data.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** D140 cadence: moved >= 30 m and >= 30 s since the last send, or a 5-min heartbeat. */
class UpdatePolicyTest {
    private val a = Fix(557_558_000, 376_173_000, 10, fixMs = 0)
    private val far = a.copy(latE7 = a.latE7 + 5_000) // ~55 m north

    @Test fun firstFixAlwaysSends() = assertTrue(UpdatePolicy.shouldSend(null, 0, a, 0))
    @Test fun notBefore30s() = assertFalse(UpdatePolicy.shouldSend(a, 0, far, 29_999))
    @Test fun movedAfter30s() = assertTrue(UpdatePolicy.shouldSend(a, 0, far, 30_000))
    @Test fun standingStillHeartbeat() {
        assertFalse(UpdatePolicy.shouldSend(a, 0, a, 299_999))
        assertTrue(UpdatePolicy.shouldSend(a, 0, a, 300_000))
    }
    @Test fun smallMoveWaitsForHeartbeat() {
        val near = a.copy(latE7 = a.latE7 + 2_000) // ~22 m
        assertFalse(UpdatePolicy.shouldSend(a, 0, near, 60_000))
    }

    @Test fun codecHelpers() {
        assertEquals(557_558_000, LocationCodec.toE7(55.7558))
        assertEquals(55.6, LocationCodec.distanceM(a, far), 1.0)
        assertEquals("📍 Местоположение: 55.75580, 37.61730\ngeo:55.75580,37.61730", LocationCodec.fallbackText(a.latE7, a.lonE7))
        assertEquals("📍 Местоположение: -33.85678, 151.21530\ngeo:-33.85678,151.21530",
            LocationCodec.fallbackText(-338_567_800, 1_512_153_000))
        assertEquals(Long.MAX_VALUE, LocationCodec.liveUntil(5, LocationCodec.UNTIL_STOPPED))
        assertEquals(900_005L, LocationCodec.liveUntil(5, 900))
    }
}
