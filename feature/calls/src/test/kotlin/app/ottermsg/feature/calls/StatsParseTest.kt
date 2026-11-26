package app.ottermsg.feature.calls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.webrtc.RTCStats
import java.math.BigInteger

class StatsParseTest {
    private fun s(type: String, id: String, vararg m: Pair<String, Any>) = id to RTCStats(0L, type, id, mapOf(*m))

    private fun report(sent: Long, received: Long) = mapOf(
        s("transport", "T1", "selectedCandidatePairId" to "CP2"),
        s("candidate-pair", "CP1", "nominated" to true, "state" to "succeeded", "availableOutgoingBitrate" to 99_000.0),
        s("candidate-pair", "CP2", "nominated" to true, "state" to "succeeded", "availableOutgoingBitrate" to 1_234_567.0),
        s("outbound-rtp", "O1", "kind" to "video", "bytesSent" to BigInteger.valueOf(sent), "frameWidth" to 1280L, "frameHeight" to 720L),
        s("outbound-rtp", "O2", "kind" to "audio", "bytesSent" to BigInteger.valueOf(999_999)),
        s("inbound-rtp", "I1", "kind" to "video", "bytesReceived" to BigInteger.valueOf(received), "frameWidth" to 640L, "frameHeight" to 360L),
    )

    @Test fun firstSampleHasNoRatesThenDeltasInKbps() {
        val (first, sample) = parseMediaStats(report(10_000, 5_000), prev = null, nowMs = 1_000)
        assertEquals(1_234L, first.availableOutgoingKbps)
        assertEquals(0L, first.sentVideoKbps)
        assertEquals(1280 to 720, first.sentWidth to first.sentHeight)
        assertEquals(640 to 360, first.receivedWidth to first.receivedHeight)
        val (second, _) = parseMediaStats(report(10_000 + 125_000, 5_000 + 62_500), sample, nowMs = 2_000)
        assertEquals(1_000L, second.sentVideoKbps)     // 125 000 B in 1 s = 1000 kbit/s
        assertEquals(500L, second.receivedVideoKbps)
    }

    @Test fun nominatedPairWhenNoTransportAndNullWithoutPair() {
        val noTransport = report(0, 0).filterKeys { it != "T1" && it != "CP2" }
        assertEquals(99L, parseMediaStats(noTransport, null, 0).first.availableOutgoingKbps)
        assertNull(parseMediaStats(emptyMap(), null, 0).first.availableOutgoingKbps)
    }
}
