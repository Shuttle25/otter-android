package app.ottermsg.feature.settings

import app.ottermsg.core.network.ConnectionState
import app.ottermsg.core.network.NodeApi
import java.lang.reflect.Proxy

/** An Online state whose NodeApi is never called (Settings only reads the label and the url). */
internal fun onlineState(url: String = "wss://n1.example.org/ws", label: String = "n1"): ConnectionState.Online {
    val api = Proxy.newProxyInstance(NodeApi::class.java.classLoader, arrayOf(NodeApi::class.java)) { _, m, _ ->
        throw UnsupportedOperationException(m.name)
    } as NodeApi
    return ConnectionState.Online(api, url, label)
}
