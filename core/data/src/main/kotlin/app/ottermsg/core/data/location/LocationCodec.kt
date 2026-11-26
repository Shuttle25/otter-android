package app.ottermsg.core.data.location

import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** One position fix (D140): degrees x 1e7, accuracy in metres, heading 0..359, speed in cm/s, fix time (our clock). */
data class Fix(val latE7: Int, val lonE7: Int, val accuracyM: Int, val headingDeg: Int = 0, val speedCms: Int = 0, val fixMs: Long)

object LocationCodec {
    const val UNTIL_STOPPED: Int = -1 // uint32 4294967295 on the wire (protobuf-java uses Int)
    val PERIODS_S = listOf(900, 1800, 3600, 28800, UNTIL_STOPPED)
    fun toE7(deg: Double): Int = Math.round(deg * 1e7).toInt()
    fun deg(e7: Int): Double = e7 / 1e7

    /** D140: what an app before 0.13 shows instead of the map (the geo: URI opens any map app). */
    fun fallbackText(latE7: Int, lonE7: Int): String {
        val lat = "%.5f".format(Locale.ROOT, deg(latE7)); val lon = "%.5f".format(Locale.ROOT, deg(lonE7))
        return "📍 Местоположение: $lat, $lon\ngeo:$lat,$lon"
    }

    /** End of a live share started at [startMs]; Long.MAX_VALUE until stopped. */
    fun liveUntil(startMs: Long, periodS: Int): Long =
        if (periodS == UNTIL_STOPPED) Long.MAX_VALUE else startMs + periodS * 1000L

    /** Great-circle distance in metres (haversine). */
    fun distanceM(a: Fix, b: Fix): Double {
        val r = 6_371_000.0
        val p1 = Math.toRadians(deg(a.latE7)); val p2 = Math.toRadians(deg(b.latE7))
        val dp = p2 - p1; val dl = Math.toRadians(deg(b.lonE7) - deg(a.lonE7))
        val h = sin(dp / 2).pow(2) + cos(p1) * cos(p2) * sin(dl / 2).pow(2)
        return 2 * r * asin(sqrt(h))
    }
}
