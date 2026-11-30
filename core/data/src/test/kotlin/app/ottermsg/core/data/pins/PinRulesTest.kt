package app.ottermsg.core.data.pins

import app.ottermsg.core.database.entity.PinEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinRulesTest {
    private fun pin(ms: Long, id: Int) = PinEntity(1, byteArrayOf(id.toByte()), byteArrayOf(9), shared = true,
        pinnedBy = byteArrayOf(9), pinnedMs = ms, updatedMs = ms)

    @Test fun newerWins() {
        assertTrue(PinRules.accept(null, 5)); assertTrue(PinRules.accept(pin(4, 1), 5))
        assertFalse(PinRules.accept(pin(5, 1), 5)); assertFalse(PinRules.accept(pin(6, 1), 5))
    }

    @Test fun clamp() {
        assertEquals(1_000L, PinRules.clamp(1_000, 2_000))
        assertEquals(2_000L + PinRules.FUTURE_MS, PinRules.clamp(Long.MAX_VALUE, 2_000))
        assertEquals(2_000L, PinRules.clamp(0, 2_000))
        assertEquals(2_000L, PinRules.clamp(-5, 2_000))
    }

    @Test fun capKeepsNewestTen() {
        val v = (1..12).map { pin(it.toLong(), it) }.sortedWith(PinRules.ORDER)
        assertEquals(listOf(2L, 1L), PinRules.overCap(v).map { it.pinnedMs })
        assertTrue(PinRules.overCap(v.take(10)).isEmpty())
    }

    @Test fun orderTiesByUnsignedMessageIdBytesLikeSqlite() {
        // SQLite orders BLOBs with memcmp (unsigned); 0x81 must come after 0x05, and a prefix before the longer id.
        val v = listOf(pin(30, 0x81), pin(10, 1), pin(30, 5),
            PinEntity(1, byteArrayOf(5, 0), byteArrayOf(9), shared = true, pinnedBy = byteArrayOf(9), pinnedMs = 30, updatedMs = 30))
            .sortedWith(PinRules.ORDER)
        assertEquals(listOf(listOf(5), listOf(5, 0), listOf(0x81), listOf(1)), v.map { p -> p.messageId.map { it.toInt() and 0xff } })
    }

    @Test fun pendingLimits() {
        assertEquals(10, PinRules.MAX_VISIBLE)
        assertEquals(50, PinRules.MAX_PENDING)
        assertEquals(7L * 24 * 3600 * 1000, PinRules.PENDING_TTL_MS)
    }
}
