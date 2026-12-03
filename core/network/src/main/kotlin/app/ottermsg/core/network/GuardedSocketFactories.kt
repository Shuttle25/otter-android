package app.ottermsg.core.network

import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketOption
import java.nio.channels.SocketChannel
import java.util.function.BiFunction
import javax.net.SocketFactory
import javax.net.ssl.HandshakeCompletedListener
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * D164: socket factories whose sockets behave exactly like the delegate's, except that `getInputStream()` is wrapped in a
 * [FrameGuardInputStream]. Every phone connection to a node (pinned or not, `ws://`, both tunnel layers) is built from
 * them, so a node cannot make OkHttp buffer a WebSocket frame over [ReceiveLimits.MAX_FRAME]. The guard always reads
 * plaintext: on TLS it wraps the SSLSocket's (decrypted) stream, and the raw socket under TLS is unwrapped first.
 */
class GuardedSocketFactory(private val delegate: SocketFactory = SocketFactory.getDefault()) : SocketFactory() {
    private fun wrap(s: Socket): Socket = GuardedSocket(s)
    override fun createSocket(): Socket = wrap(delegate.createSocket())
    override fun createSocket(host: String?, port: Int): Socket = wrap(delegate.createSocket(host, port))
    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
        wrap(delegate.createSocket(host, port, localHost, localPort))
    override fun createSocket(host: InetAddress?, port: Int): Socket = wrap(delegate.createSocket(host, port))
    override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
        wrap(delegate.createSocket(address, port, localAddress, localPort))
}

class GuardedSslSocketFactory(private val delegate: SSLSocketFactory) : SSLSocketFactory() {
    private fun wrap(s: Socket): Socket = if (s is SSLSocket) GuardedSslSocket(s) else GuardedSocket(s)
    override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
    override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites
    /**
     * OkHttp layers TLS over the raw socket from its [SocketFactory]. A [GuardedSocket] is unwrapped first: Conscrypt
     * then gets the real socket (and its file descriptor on Android), and the raw guard never sees ciphertext.
     */
    override fun createSocket(s: Socket?, host: String?, port: Int, autoClose: Boolean): Socket =
        wrap(delegate.createSocket((s as? GuardedSocket)?.inner ?: s, host, port, autoClose))
    override fun createSocket(): Socket = wrap(delegate.createSocket())
    override fun createSocket(host: String?, port: Int): Socket = wrap(delegate.createSocket(host, port))
    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
        wrap(delegate.createSocket(host, port, localHost, localPort))
    override fun createSocket(host: InetAddress?, port: Int): Socket = wrap(delegate.createSocket(host, port))
    override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
        wrap(delegate.createSocket(address, port, localAddress, localPort))
}

/** A plain socket that forwards everything to [inner]; only the input stream is wrapped (`ws://`). */
class GuardedSocket internal constructor(val inner: Socket) : Socket() {
    private val input: InputStream by lazy { FrameGuardInputStream(inner.getInputStream()) }
    override fun getInputStream(): InputStream = input
    override fun getOutputStream(): OutputStream = inner.getOutputStream()
    override fun connect(endpoint: SocketAddress?) = inner.connect(endpoint)
    override fun connect(endpoint: SocketAddress?, timeout: Int) = inner.connect(endpoint, timeout)
    override fun bind(bindpoint: SocketAddress?) = inner.bind(bindpoint)
    override fun getInetAddress(): InetAddress? = inner.inetAddress
    override fun getLocalAddress(): InetAddress = inner.localAddress
    override fun getPort(): Int = inner.port
    override fun getLocalPort(): Int = inner.localPort
    override fun getRemoteSocketAddress(): SocketAddress? = inner.remoteSocketAddress
    override fun getLocalSocketAddress(): SocketAddress? = inner.localSocketAddress
    override fun getChannel(): SocketChannel? = null // a channel would bypass the wrapped stream
    override fun setTcpNoDelay(on: Boolean) { inner.tcpNoDelay = on }
    override fun getTcpNoDelay(): Boolean = inner.tcpNoDelay
    override fun setSoLinger(on: Boolean, linger: Int) = inner.setSoLinger(on, linger)
    override fun getSoLinger(): Int = inner.soLinger
    override fun sendUrgentData(data: Int) = inner.sendUrgentData(data)
    override fun setOOBInline(on: Boolean) { inner.oobInline = on }
    override fun getOOBInline(): Boolean = inner.oobInline
    override fun setSoTimeout(timeout: Int) { inner.soTimeout = timeout }
    override fun getSoTimeout(): Int = inner.soTimeout
    override fun setSendBufferSize(size: Int) { inner.sendBufferSize = size }
    override fun getSendBufferSize(): Int = inner.sendBufferSize
    override fun setReceiveBufferSize(size: Int) { inner.receiveBufferSize = size }
    override fun getReceiveBufferSize(): Int = inner.receiveBufferSize
    override fun setKeepAlive(on: Boolean) { inner.keepAlive = on }
    override fun getKeepAlive(): Boolean = inner.keepAlive
    override fun setTrafficClass(tc: Int) { inner.trafficClass = tc }
    override fun getTrafficClass(): Int = inner.trafficClass
    override fun setReuseAddress(on: Boolean) { inner.reuseAddress = on }
    override fun getReuseAddress(): Boolean = inner.reuseAddress
    override fun close() = inner.close()
    override fun shutdownInput() = inner.shutdownInput()
    override fun shutdownOutput() = inner.shutdownOutput()
    override fun toString(): String = "Guarded($inner)"
    override fun isConnected(): Boolean = inner.isConnected
    override fun isBound(): Boolean = inner.isBound
    override fun isClosed(): Boolean = inner.isClosed
    override fun isInputShutdown(): Boolean = inner.isInputShutdown
    override fun isOutputShutdown(): Boolean = inner.isOutputShutdown
    override fun setPerformancePreferences(connectionTime: Int, latency: Int, bandwidth: Int) =
        inner.setPerformancePreferences(connectionTime, latency, bandwidth)
    override fun <T : Any?> setOption(name: SocketOption<T>?, value: T): Socket { inner.setOption(name, value); return this }
    override fun <T : Any?> getOption(name: SocketOption<T>?): T = inner.getOption(name)
    override fun supportedOptions(): MutableSet<SocketOption<*>> = inner.supportedOptions()
}

/**
 * An SSLSocket that forwards every method to the provider's real socket [inner] (never a subclass of a Conscrypt
 * class); only the decrypted input stream is wrapped. OkHttp's platform code that looks for Conscrypt's own class does
 * not recognise this socket, so it offers no ALPN on Android: WebSockets are HTTP/1.1 only (D164 trial: TLS 1.3, SNI and
 * session resumption still work on API 30/34 and desktop Conscrypt).
 */
class GuardedSslSocket internal constructor(val inner: SSLSocket) : SSLSocket() {
    /**
     * An HTTP/2 connection (only a plain HTTPS call that offered h2 can get one; OkHttp's WebSocket client offers HTTP/1.1
     * only) is left unguarded: it never carries a WebSocket. The decision is made once, when the stream is first
     * requested — OkHttp does that after the handshake, when the negotiated protocol is known. Asked any earlier, the
     * protocol is not "h2" yet (or the call fails, e.g. before API 29), so the stream is guarded: it fails closed.
     */
    private val input: InputStream by lazy {
        val raw = inner.inputStream
        if (runCatching { inner.applicationProtocol }.getOrNull() == "h2") raw else FrameGuardInputStream(raw)
    }
    override fun getInputStream(): InputStream = input
    override fun getOutputStream(): OutputStream = inner.outputStream

    // SSLSocket
    override fun getSupportedCipherSuites(): Array<String> = inner.supportedCipherSuites
    override fun getEnabledCipherSuites(): Array<String> = inner.enabledCipherSuites
    override fun setEnabledCipherSuites(suites: Array<out String>?) { inner.enabledCipherSuites = suites }
    override fun getSupportedProtocols(): Array<String> = inner.supportedProtocols
    override fun getEnabledProtocols(): Array<String> = inner.enabledProtocols
    override fun setEnabledProtocols(protocols: Array<out String>?) { inner.enabledProtocols = protocols }
    override fun getSession(): SSLSession = inner.session
    override fun getHandshakeSession(): SSLSession? = inner.handshakeSession
    override fun addHandshakeCompletedListener(listener: HandshakeCompletedListener?) = inner.addHandshakeCompletedListener(listener)
    override fun removeHandshakeCompletedListener(listener: HandshakeCompletedListener?) = inner.removeHandshakeCompletedListener(listener)
    override fun startHandshake() = inner.startHandshake()
    override fun setUseClientMode(mode: Boolean) { inner.useClientMode = mode }
    override fun getUseClientMode(): Boolean = inner.useClientMode
    override fun setNeedClientAuth(need: Boolean) { inner.needClientAuth = need }
    override fun getNeedClientAuth(): Boolean = inner.needClientAuth
    override fun setWantClientAuth(want: Boolean) { inner.wantClientAuth = want }
    override fun getWantClientAuth(): Boolean = inner.wantClientAuth
    override fun setEnableSessionCreation(flag: Boolean) { inner.enableSessionCreation = flag }
    override fun getEnableSessionCreation(): Boolean = inner.enableSessionCreation
    override fun getSSLParameters(): SSLParameters = inner.sslParameters
    override fun setSSLParameters(params: SSLParameters?) { inner.sslParameters = params }
    override fun getApplicationProtocol(): String? = inner.applicationProtocol
    override fun getHandshakeApplicationProtocol(): String? = inner.handshakeApplicationProtocol
    override fun setHandshakeApplicationProtocolSelector(selector: BiFunction<SSLSocket, MutableList<String>, String>?) {
        inner.handshakeApplicationProtocolSelector = selector
    }
    override fun getHandshakeApplicationProtocolSelector(): BiFunction<SSLSocket, MutableList<String>, String>? =
        inner.handshakeApplicationProtocolSelector

    // Socket
    override fun connect(endpoint: SocketAddress?) = inner.connect(endpoint)
    override fun connect(endpoint: SocketAddress?, timeout: Int) = inner.connect(endpoint, timeout)
    override fun bind(bindpoint: SocketAddress?) = inner.bind(bindpoint)
    override fun getInetAddress(): InetAddress? = inner.inetAddress
    override fun getLocalAddress(): InetAddress = inner.localAddress
    override fun getPort(): Int = inner.port
    override fun getLocalPort(): Int = inner.localPort
    override fun getRemoteSocketAddress(): SocketAddress? = inner.remoteSocketAddress
    override fun getLocalSocketAddress(): SocketAddress? = inner.localSocketAddress
    override fun getChannel(): SocketChannel? = null
    override fun setTcpNoDelay(on: Boolean) { inner.tcpNoDelay = on }
    override fun getTcpNoDelay(): Boolean = inner.tcpNoDelay
    override fun setSoLinger(on: Boolean, linger: Int) = inner.setSoLinger(on, linger)
    override fun getSoLinger(): Int = inner.soLinger
    override fun sendUrgentData(data: Int) = inner.sendUrgentData(data)
    override fun setOOBInline(on: Boolean) { inner.oobInline = on }
    override fun getOOBInline(): Boolean = inner.oobInline
    override fun setSoTimeout(timeout: Int) { inner.soTimeout = timeout }
    override fun getSoTimeout(): Int = inner.soTimeout
    override fun setSendBufferSize(size: Int) { inner.sendBufferSize = size }
    override fun getSendBufferSize(): Int = inner.sendBufferSize
    override fun setReceiveBufferSize(size: Int) { inner.receiveBufferSize = size }
    override fun getReceiveBufferSize(): Int = inner.receiveBufferSize
    override fun setKeepAlive(on: Boolean) { inner.keepAlive = on }
    override fun getKeepAlive(): Boolean = inner.keepAlive
    override fun setTrafficClass(tc: Int) { inner.trafficClass = tc }
    override fun getTrafficClass(): Int = inner.trafficClass
    override fun setReuseAddress(on: Boolean) { inner.reuseAddress = on }
    override fun getReuseAddress(): Boolean = inner.reuseAddress
    override fun close() = inner.close()
    override fun shutdownInput() = inner.shutdownInput()
    override fun shutdownOutput() = inner.shutdownOutput()
    override fun toString(): String = "Guarded($inner)"
    override fun isConnected(): Boolean = inner.isConnected
    override fun isBound(): Boolean = inner.isBound
    override fun isClosed(): Boolean = inner.isClosed
    override fun isInputShutdown(): Boolean = inner.isInputShutdown
    override fun isOutputShutdown(): Boolean = inner.isOutputShutdown
    override fun setPerformancePreferences(connectionTime: Int, latency: Int, bandwidth: Int) =
        inner.setPerformancePreferences(connectionTime, latency, bandwidth)
    override fun <T : Any?> setOption(name: SocketOption<T>?, value: T): Socket { inner.setOption(name, value); return this }
    override fun <T : Any?> getOption(name: SocketOption<T>?): T = inner.getOption(name)
    override fun supportedOptions(): MutableSet<SocketOption<*>> = inner.supportedOptions()
}
