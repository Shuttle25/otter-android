package app.ottermsg.feature.location

import android.content.Context
import app.ottermsg.core.network.NodeApi
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil
import java.net.Proxy
import java.net.UnknownHostException

/**
 * MapLibre set-up (D144), done once before the first map: no API key, no logging of request URLs (tile coordinates say
 * where the user looks), and an HTTP client that only [TileBridge] answers. Its DNS refuses every name, so even a
 * request the bridge passed on could not leave the phone. MapLibre 11 has no telemetry.
 */
object MapInit {
    const val MAX_TILE_BYTES = 1 shl 20 // D141: a piece is at most 1 MiB; a bigger answer is never handed to MapLibre

    @Volatile private var api: () -> NodeApi? = { null }
    private var done = false

    /** The app passes its online node (`OnlineApi.current()`); null = offline. */
    fun configure(api: () -> NodeApi?) { this.api = api }

    @Synchronized fun ensure(ctx: Context) {
        if (done) return
        MapLibre.getInstance(ctx.applicationContext)
        HttpRequestUtil.setLogEnabled(false)
        HttpRequestUtil.setPrintRequestUrlOnFailure(false)
        HttpRequestUtil.setOkHttpClient(client { api() })
        done = true
    }

    internal fun client(api: () -> NodeApi?): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(TileBridge(api))
        .proxy(Proxy.NO_PROXY)
        .dns(Dns { host -> throw UnknownHostException("map: no network ($host)") })
        .build()
}
