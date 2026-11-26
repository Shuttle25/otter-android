package app.ottermsg.feature.location

import android.content.Context
import android.content.res.AssetManager
import app.ottermsg.core.network.NodeApi
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.log.Logger
import org.maplibre.android.log.LoggerDefinition
import org.maplibre.android.module.http.HttpRequestUtil
import java.io.IOException
import java.net.Proxy
import java.net.UnknownHostException

/**
 * MapLibre set-up (D144), done once before the first map: no API key, no logging at all (native messages such as
 * "Failed to load tile z/x/y" say where the user looks), and an HTTP client that only [TileBridge] answers. Its DNS
 * refuses every name, so even a request the bridge passed on could not leave the phone. MapLibre 11 has no telemetry.
 */
object MapInit {
    const val MAX_TILE_BYTES = 1 shl 20 // D141: a piece is at most 1 MiB; a bigger answer is never handed to MapLibre

    @Volatile private var api: () -> NodeApi? = { null }
    private var done = false

    /** The app passes its online node (`OnlineApi.current()`); null = offline. */
    fun configure(api: () -> NodeApi?) { this.api = api }

    /** False while offline: the bubble shows the coordinates card at once instead of waiting for a picture. */
    fun online(): Boolean = api() != null

    @Synchronized fun ensure(ctx: Context) {
        if (done) return
        quietLogs()
        MapLibre.getInstance(ctx.applicationContext)
        HttpRequestUtil.setLogEnabled(false)
        HttpRequestUtil.setPrintRequestUrlOnFailure(false)
        HttpRequestUtil.setOkHttpClient(client(assetGlyphs(ctx.applicationContext.assets)) { api() })
        done = true
    }

    /** MapLibre's Java and native messages all go through its Logger: drop every one of them. */
    internal fun quietLogs() {
        Logger.setLoggerDefinition(Silent)
        Logger.setVerbosity(Logger.NONE)
    }

    /** A bundled glyph range from `assets/map/glyphs/{font}/{range}.pbf`; null when we don't bundle it. */
    internal fun assetGlyphs(assets: AssetManager): (String, String) -> ByteArray? = { font, range ->
        try { assets.open("map/glyphs/$font/$range.pbf").use { it.readBytes() } } catch (e: IOException) { null }
    }

    /** D141: a node serves at most 4 tile requests of a session at once: never ask more in parallel. */
    const val MAX_PARALLEL = 4

    internal fun client(glyphs: (String, String) -> ByteArray? = { _, _ -> null }, api: () -> NodeApi?): OkHttpClient =
        OkHttpClient.Builder()
            .dispatcher(Dispatcher().apply { maxRequests = MAX_PARALLEL; maxRequestsPerHost = MAX_PARALLEL })
            .addInterceptor(TileBridge(api, glyphs))
            .proxy(Proxy.NO_PROXY)
            .dns(Dns { host -> throw UnknownHostException("map: no network ($host)") })
            .build()

    private object Silent : LoggerDefinition {
        override fun v(tag: String?, msg: String?) = Unit
        override fun v(tag: String?, msg: String?, tr: Throwable?) = Unit
        override fun d(tag: String?, msg: String?) = Unit
        override fun d(tag: String?, msg: String?, tr: Throwable?) = Unit
        override fun i(tag: String?, msg: String?) = Unit
        override fun i(tag: String?, msg: String?, tr: Throwable?) = Unit
        override fun w(tag: String?, msg: String?) = Unit
        override fun w(tag: String?, msg: String?, tr: Throwable?) = Unit
        override fun e(tag: String?, msg: String?) = Unit
        override fun e(tag: String?, msg: String?, tr: Throwable?) = Unit
    }
}
