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
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList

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

    @Test fun clientHasNoWayOut() {
        // the client's own DNS refuses every name: a request the bridge did not answer cannot leave the phone
        val c = MapInit.client { null }
        assertNull(runCatching { c.dns.lookup("example.org") }.getOrNull())
        assertEquals(listOf(TileBridge::class.java), c.interceptors.map { it.javaClass })
        assertEquals(emptyList<Any>(), c.networkInterceptors)
    }
}
