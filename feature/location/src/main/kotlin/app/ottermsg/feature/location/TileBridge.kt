package app.ottermsg.feature.location

import app.ottermsg.core.network.NodeApi
import app.ottermsg.core.network.OldNodeException
import app.ottermsg.core.network.TileBusyException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPInputStream
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/**
 * The map's only way out (D141, D144): MapLibre's HTTP client has this as its application interceptor and answers
 * every request here, so nothing leaves the phone except through Otter's own node.
 * - `https://tiles.otter.invalid/z/x/y.pbf` → `tiles.get`: 200 with the piece, unzipped (nodes keep pieces as the upstream
 *   sent them, usually gzip, and MapLibre parses only plain ones); 404 none, old node, a piece over 1 MiB, or a gzip piece
 *   that is broken or over [MAX_UNZIPPED] unzipped;
 *   503 busy, offline, failed or the call already cancelled (then the node is not asked).
 * - `https://tiles.otter.invalid/glyphs/{font}/{range}.pbf` → the bundled glyph range ([glyphs]), never the node. A
 *   range we do not bundle is an empty 200 with `no-store` (a later app version may bundle it): MapLibre 11 treats a
 *   failed range as an error and leaves the whole tile (markers included) blank, while an empty range just has no glyphs.
 * - any other host → 403; a bad path → 400.
 * Any other 200 carries `max-age` so MapLibre's own cache keeps it (OkHttp's cache sits behind application interceptors and never
 * sees these answers). Tile coordinates are never logged (they say where the user looks).
 */
class TileBridge(private val api: () -> NodeApi?, private val glyphs: (font: String, range: String) -> ByteArray?) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        if (req.url.host != HOST) return reply(req, 403)
        val p = req.url.pathSegments // [z, x, "y.pbf"] or ["glyphs", font, "range.pbf"]
        if (p.firstOrNull() == "glyphs") return glyph(req, p)
        val z = p.getOrNull(0)?.toIntOrNull(); val x = p.getOrNull(1)?.toIntOrNull()
        val y = p.getOrNull(2)?.takeIf { it.endsWith(".pbf") }?.removeSuffix(".pbf")?.toIntOrNull()
        if (p.size != 3 || z == null || x == null || y == null || z !in 0..MAX_ZOOM || x !in 0 until (1 shl z) || y !in 0 until (1 shl z))
            return reply(req, 400)
        if (chain.call().isCanceled()) return reply(req, 503) // the map no longer wants it: don't spend the node's quota
        val node = api() ?: return reply(req, 503)
        val r = try {
            val bytes = runBlocking { node.tile(z, x, y) }
            when {
                bytes == null || bytes.size > MapInit.MAX_TILE_BYTES -> reply(req, 404)
                else -> plain(bytes)?.let { reply(req, 200, it) } ?: reply(req, 404)
            }
        } catch (e: OldNodeException) { reply(req, 404) // a node before 0.13.0: no map
        } catch (e: TileBusyException) { reply(req, 503)
        } catch (e: CancellationException) { reply(req, 503) // never thrown into OkHttp's dispatcher thread
        } catch (e: Exception) { reply(req, 503) } // offline, RPC failure: MapLibre retries later
        (if (r.code == 200) stats.served else stats.missed).incrementAndGet()
        return r
    }

    /** [b] itself, or unzipped when it is gzip; null for broken gzip or more than [MAX_UNZIPPED] bytes unzipped. */
    private fun plain(b: ByteArray): ByteArray? {
        if (b.size < 2 || b[0] != 0x1f.toByte() || b[1] != 0x8b.toByte()) return b
        return try {
            GZIPInputStream(b.inputStream()).use { z ->
                val out = ByteArrayOutputStream(b.size * 4)
                val buf = ByteArray(64 shl 10)
                while (true) {
                    val n = z.read(buf)
                    if (n < 0) break
                    if (out.size() + n > MAX_UNZIPPED) return null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        } catch (e: IOException) { null }
    }

    /** Pieces handed to MapLibre and pieces it did not get (the bubble's snapshot tells «no map here» from a picture). */
    class Stats { val served = AtomicLong(); val missed = AtomicLong() }

    private fun glyph(req: Request, p: List<String>): Response {
        val font = p.getOrNull(1)
        val range = p.getOrNull(2)?.takeIf { it.endsWith(".pbf") }?.removeSuffix(".pbf")
        if (p.size != 3 || font !in GLYPH_FONTS || range == null || !validRange(range)) return reply(req, 400)
        val bytes = glyphs(font!!, range) ?: return reply(req, 200, ByteArray(0), keep = false)
        return reply(req, 200, bytes)
    }

    private fun reply(req: Request, code: Int, body: ByteArray? = null, keep: Boolean = code == 200) = Response.Builder().request(req)
        .protocol(Protocol.HTTP_1_1).code(code).message("otter")
        .header("Cache-Control", if (keep) "max-age=$KEEP_S" else "no-store")
        .apply { if (code == 200) header("Content-Type", PBF.toString()) }
        .body((body ?: ByteArray(0)).toResponseBody(PBF)).build()

    companion object {
        const val HOST = "tiles.otter.invalid"
        val stats = Stats()
        const val MAX_UNZIPPED = 8 shl 20 // the node's limit for a gzip piece (D141)
        const val MAX_ZOOM = 14 // D141: tiles.get serves z ≤ 14 (the style's source maxzoom)
        /** The fonts the bundled style uses (and the map's marker names). */
        val GLYPH_FONTS = setOf("Noto Sans Regular", "Noto Sans Bold", "Noto Sans Italic")
        private val RANGE = Regex("""(\d{1,5})-(\d{1,5})""")
        private const val KEEP_S = 30 * 24 * 3600
        private val PBF = "application/x-protobuf".toMediaType()

        /** MapLibre asks for 256-glyph blocks: 0-255, 256-511 … 65280-65535. */
        internal fun validRange(r: String): Boolean {
            val m = RANGE.matchEntire(r) ?: return false
            val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toInt()
            return a % 256 == 0 && b == a + 255 && b <= 65535
        }
    }
}
