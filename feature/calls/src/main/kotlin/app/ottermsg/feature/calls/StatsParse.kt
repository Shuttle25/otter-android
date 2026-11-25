package app.ottermsg.feature.calls

import app.ottermsg.core.data.calls.MediaStats
import org.webrtc.RTCStats

/** Byte counters of the previous [parseMediaStats] call: bit rates are deltas over the elapsed time. */
data class StatsSample(val atMs: Long, val sentBytes: Long, val receivedBytes: Long)

/** One `getStats` report → [MediaStats] (D126). uint64 members arrive as BigInteger, uint32 as Long: read as Number. */
fun parseMediaStats(stats: Map<String, RTCStats>, prev: StatsSample?, nowMs: Long): Pair<MediaStats, StatsSample> {
    fun RTCStats.num(k: String): Long? = (members[k] as? Number)?.toLong()
    val selected = stats.values.firstOrNull { it.type == "transport" }?.members?.get("selectedCandidatePairId") as? String
    val pair = selected?.let { stats[it] }
        ?: stats.values.firstOrNull { it.type == "candidate-pair" && it.members["nominated"] == true && it.members["state"] == "succeeded" }
    val available = (pair?.members?.get("availableOutgoingBitrate") as? Number)?.toDouble()?.let { (it / 1000).toLong() }
    val out = stats.values.filter { it.type == "outbound-rtp" && it.members["kind"] == "video" }
    val inb = stats.values.filter { it.type == "inbound-rtp" && it.members["kind"] == "video" }
    val sent = out.sumOf { it.num("bytesSent") ?: 0L }
    val received = inb.sumOf { it.num("bytesReceived") ?: 0L }
    val dt = prev?.let { nowMs - it.atMs }?.takeIf { it > 0 }
    fun kbps(now: Long, before: Long?): Long = if (dt == null || before == null) 0 else (now - before).coerceAtLeast(0) * 8 / dt
    val o = out.firstOrNull()
    val i = inb.firstOrNull()
    return MediaStats(available, kbps(sent, prev?.sentBytes), kbps(received, prev?.receivedBytes),
        o?.num("frameWidth")?.toInt() ?: 0, o?.num("frameHeight")?.toInt() ?: 0,
        i?.num("frameWidth")?.toInt() ?: 0, i?.num("frameHeight")?.toInt() ?: 0) to StatsSample(nowMs, sent, received)
}
