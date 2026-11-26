package app.ottermsg.feature.location

import app.ottermsg.core.network.NodeApi
import app.ottermsg.core.network.OldNodeException
import app.ottermsg.core.network.TileBusyException
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.GZIPOutputStream

/**
 * TileBridge (D141, D144): the map's only way out. Calls go through a real OkHttpClient built like MapInit's, so a
 * request that slipped past the bridge would fail on the client's no-DNS rule instead of reaching any host.
 */
class TileBridgeTest {
    private val asked = CopyOnWriteArrayList<Triple<Int, Int, Int>>()

    /** A NodeApi whose only working method is tile(); everything else throws. */
    private fun node(answer: (Int, Int, Int) -> ByteArray?): NodeApi {
        val none = Proxy.newProxyInstance(NodeApi::class.java.classLoader, arrayOf(NodeApi::class.java)) { _, m, _ ->
            throw UnsupportedOperationException(m.name)
        } as NodeApi
        return object : NodeApi by none {
            override suspend fun tile(z: Int, x: Int, y: Int): ByteArray? { asked += Triple(z, x, y); return answer(z, x, y) }
        }
    }

    private fun get(api: NodeApi?, url: String): Response =
        MapInit.client { api }.newCall(Request.Builder().url(url).build()).execute()

    private fun tile(z: Int, x: Int, y: Int) = "https://${TileBridge.HOST}/$z/$x/$y.pbf"

    @Test fun clientAsksAtMostFourAtOnce() {
        val d = MapInit.client { null }.dispatcher
        assertEquals(4, d.maxRequests)
        assertEquals(4, d.maxRequestsPerHost)
    }

    @Test fun answersFromTilesGet() {
        val bytes = byteArrayOf(0x1a, 0x02, 0x03)
        get(node { _, _, _ -> bytes }, tile(14, 9904, 5122)).use { r ->
            assertEquals(200, r.code)
            assertArrayEquals(bytes, r.body.bytes())
            assertEquals("application/x-protobuf", r.header("Content-Type"))
            // MapLibre's own cache keeps a piece for 30 days (an application interceptor bypasses OkHttp's cache)
            assertEquals("max-age=2592000", r.header("Cache-Control"))
        }
        assertEquals(listOf(Triple(14, 9904, 5122)), asked)
    }

    /** The bubble's snapshot tells «the node has no map here» (only misses) from a picture by these counters. */
    @Test fun countsServedAndMissedPieces() {
        val served = TileBridge.stats.served.get(); val missed = TileBridge.stats.missed.get()
        get(node { _, _, _ -> byteArrayOf(1) }, tile(1, 0, 0)).close()
        get(node { _, _, _ -> null }, tile(1, 1, 0)).close()
        get(node { _, _, _ -> throw java.io.IOException("offline") }, tile(1, 1, 1)).close()
        get(node { _, _, _ -> byteArrayOf(1) }, "https://${TileBridge.HOST}/glyphs/Noto%20Sans%20Regular/0-255.pbf").close() // not a piece
        assertEquals(served + 1, TileBridge.stats.served.get())
        assertEquals(missed + 2, TileBridge.stats.missed.get())
    }

    @Test fun missingPieceIs404() {
        get(node { _, _, _ -> null }, tile(3, 4, 2)).use { r -> assertEquals(404, r.code); assertEquals("no-store", r.header("Cache-Control")) }
    }

    @Test fun oldNodeIs404() {
        get(node { _, _, _ -> throw OldNodeException() }, tile(3, 4, 2)).use { assertEquals(404, it.code) }
    }

    @Test fun pieceOver1MiBIsRefused() {
        get(node { _, _, _ -> ByteArray(MapInit.MAX_TILE_BYTES + 1) }, tile(3, 4, 2)).use { r ->
            assertEquals(404, r.code); assertEquals(0, r.body.bytes().size)
        }
        get(node { _, _, _ -> ByteArray(MapInit.MAX_TILE_BYTES) }, tile(3, 4, 2)).use { assertEquals(200, it.code) }
    }

    @Test fun busyOfflineOrFailingIs503() {
        get(node { _, _, _ -> throw TileBusyException() }, tile(3, 4, 2)).use { assertEquals(503, it.code) }
        get(node { _, _, _ -> throw IOException("link down") }, tile(3, 4, 2)).use { assertEquals(503, it.code) }
        get(null, tile(3, 4, 2)).use { assertEquals(503, it.code) }
    }

    @Test fun cancelledCallNeverAsksTheNode() {
        val call = MapInit.client { node { _, _, _ -> byteArrayOf(1) } }.newCall(Request.Builder().url(tile(3, 4, 2)).build())
        call.cancel()
        // the bridge answers 503 without the node; OkHttp then reports the cancelled call as "Canceled"
        assertEquals("Canceled", runCatching { call.execute().close() }.exceptionOrNull()?.message)
        assertEquals(emptyList<Triple<Int, Int, Int>>(), asked)
    }

    @Test fun cancellationFromTheNodeIs503() {
        get(node { _, _, _ -> throw kotlinx.coroutines.CancellationException("gone") }, tile(3, 4, 2)).use { assertEquals(503, it.code) }
    }

    private fun glyph(api: NodeApi?, path: String, bundled: (String, String) -> ByteArray?): Response =
        MapInit.client(bundled) { api }.newCall(Request.Builder().url("https://${TileBridge.HOST}/glyphs/$path").build()).execute()

    @Test fun glyphsComeFromTheBundleNeverTheNode() {
        val api = node { _, _, _ -> byteArrayOf(1) }
        val seen = mutableListOf<Pair<String, String>>()
        val bundle = { f: String, r: String -> seen += f to r; if (r == "0-255") byteArrayOf(7, 8) else null }
        glyph(api, "Noto%20Sans%20Regular/0-255.pbf", bundle).use { r ->
            assertEquals(200, r.code); assertArrayEquals(byteArrayOf(7, 8), r.body.bytes())
            assertEquals("max-age=2592000", r.header("Cache-Control"))
        }
        // not bundled: an empty range (an error would leave the whole tile blank in MapLibre 11)
        // and never cached: a later app version that bundles the range must not be shadowed by a 30-day empty answer
        glyph(api, "Noto%20Sans%20Bold/19968-20223.pbf", bundle).use { r ->
            assertEquals(200, r.code); assertEquals(0, r.body.bytes().size); assertEquals("no-store", r.header("Cache-Control"))
        }
        assertEquals(listOf("Noto Sans Regular" to "0-255", "Noto Sans Bold" to "19968-20223"), seen)
        for (bad in listOf("Arial/0-255.pbf", "Noto%20Sans%20Regular,Arial/0-255.pbf", "Noto%20Sans%20Regular/0-256.pbf",
                "Noto%20Sans%20Regular/1-256.pbf", "Noto%20Sans%20Regular/65536-65791.pbf", "Noto%20Sans%20Regular/0-255.png",
                "Noto%20Sans%20Regular/..%2F..%2Fstyle.json", "Noto%20Sans%20Regular", "Noto%20Sans%20Regular/0-255.pbf/x")) {
            glyph(api, bad, bundle).use { assertEquals(bad, 400, it.code) }
        }
        assertEquals(2, seen.size)
        assertEquals(emptyList<Triple<Int, Int, Int>>(), asked)
    }

    @Test fun anyOtherHostIs403AndNeverAsksTheNode() {
        val api = node { _, _, _ -> byteArrayOf(1) }
        for (url in listOf("https://tiles.openfreemap.org/planet/3/4/2.pbf", "http://${TileBridge.HOST}.example.org/3/4/2.pbf",
                "https://example.org/", "http://127.0.0.1/3/4/2.pbf")) {
            get(api, url).use { assertEquals(url, 403, it.code) }
        }
        assertEquals(emptyList<Triple<Int, Int, Int>>(), asked)
    }

    @Test fun badPathIs400() {
        val api = node { _, _, _ -> byteArrayOf(1) }
        for (p in listOf("/", "/3/4", "/a/4/2.pbf", "/3/4/2.png", "/3/4/2.pbf/x", "/15/0/0.pbf", "/3/8/0.pbf", "/3/-1/0.pbf")) {
            get(api, "https://${TileBridge.HOST}$p").use { assertEquals(p, 400, it.code) }
        }
        assertEquals(emptyList<Triple<Int, Int, Int>>(), asked)
    }

    private fun gzip(b: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    /** Upstreams send gzip pieces and nodes keep them as received (D141); MapLibre only parses plain ones. */
    @Test fun gzipPieceIsHandedOverUnzipped() {
        val plain = byteArrayOf(0x1a, 0x02, 0x03)
        get(node { _, _, _ -> gzip(plain) }, tile(14, 9904, 5122)).use { r ->
            assertEquals(200, r.code); assertArrayEquals(plain, r.body.bytes())
        }
    }

    @Test fun brokenOrHugeGzipPieceIs404() {
        val full = gzip(ByteArray(4096).also { java.util.Random(1).nextBytes(it) })
        val broken = full.copyOf(full.size / 2) // cut off mid-stream
        get(node { _, _, _ -> broken }, tile(3, 4, 2)).use { assertEquals(404, it.code) }
        val bomb = gzip(ByteArray(TileBridge.MAX_UNZIPPED + 1)) // small on the wire, over the node's 8 MiB limit unzipped
        get(node { _, _, _ -> bomb }, tile(3, 4, 2)).use { assertEquals(404, it.code) }
        get(node { _, _, _ -> gzip(ByteArray(TileBridge.MAX_UNZIPPED)) }, tile(3, 4, 2)).use { assertEquals(200, it.code) }
    }

    @Test fun clientHasNoWayOut() {
        // the client's own DNS refuses every name: a request the bridge did not answer cannot leave the phone
        val c = MapInit.client { null }
        assertNull(runCatching { c.dns.lookup("example.org") }.getOrNull())
        assertEquals(listOf(TileBridge::class.java), c.interceptors.map { it.javaClass })
        assertEquals(emptyList<Any>(), c.networkInterceptors)
    }
}
