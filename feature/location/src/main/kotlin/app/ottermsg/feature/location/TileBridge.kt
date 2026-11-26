package app.ottermsg.feature.location

import app.ottermsg.core.network.NodeApi
import app.ottermsg.core.network.OldNodeException
import app.ottermsg.core.network.TileBusyException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/**
 * The map's only way out (D141, D144): MapLibre's HTTP client has this as its application interceptor and answers
 * every request here, so nothing leaves the phone except through Otter's own node. `https://tiles.otter.invalid/z/x/y.pbf`
 * → `tiles.get` (200 with the piece; 404 none, old node or a piece over 1 MiB; 503 busy, offline or failed); any other
 * host → 403; a bad path → 400. A 200 carries `max-age` so MapLibre's own cache keeps the piece (OkHttp's cache sits
 * behind application interceptors and never sees these answers). Tile coordinates are never logged (they say where).
 */
class TileBridge(private val api: () -> NodeApi?) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        if (req.url.host != HOST) return reply(req, 403)
        val p = req.url.pathSegments // [z, x, "y.pbf"]
        val z = p.getOrNull(0)?.toIntOrNull(); val x = p.getOrNull(1)?.toIntOrNull()
        val y = p.getOrNull(2)?.takeIf { it.endsWith(".pbf") }?.removeSuffix(".pbf")?.toIntOrNull()
        if (p.size != 3 || z == null || x == null || y == null || z !in 0..MAX_ZOOM || x !in 0 until (1 shl z) || y !in 0 until (1 shl z))
            return reply(req, 400)
        val node = api() ?: return reply(req, 503)
        return try {
            val bytes = runBlocking { node.tile(z, x, y) }
            when {
                bytes == null || bytes.size > MapInit.MAX_TILE_BYTES -> reply(req, 404)
                else -> reply(req, 200, bytes)
            }
        } catch (e: OldNodeException) { reply(req, 404) // a node before 0.13.0: no map
        } catch (e: TileBusyException) { reply(req, 503)
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) { reply(req, 503) } // offline, RPC failure: MapLibre retries later
    }

    private fun reply(req: Request, code: Int, body: ByteArray? = null) = Response.Builder().request(req)
        .protocol(Protocol.HTTP_1_1).code(code).message("otter")
        .header("Cache-Control", if (code == 200) "max-age=$KEEP_S" else "no-store")
        .apply { if (code == 200) header("Content-Type", PBF.toString()) }
        .body((body ?: ByteArray(0)).toResponseBody(PBF)).build()

    companion object {
        const val HOST = "tiles.otter.invalid"
        const val MAX_ZOOM = 14 // D141: tiles.get serves z ≤ 14 (the style's source maxzoom)
        private const val KEEP_S = 30 * 24 * 3600
        private val PBF = "application/x-protobuf".toMediaType()
    }
}
