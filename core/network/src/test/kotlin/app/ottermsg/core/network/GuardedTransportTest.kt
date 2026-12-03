package app.ottermsg.core.network

import app.ottermsg.proto.v1.Event
import app.ottermsg.proto.v1.Frame
import app.ottermsg.proto.v1.Hello
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okhttp3.TlsVersion
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.internal.platform.Platform
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.Security
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/**
 * D164: every phone connection runs through the frame guard, so a hostile node announcing a 2 GiB frame is dropped
 * before OkHttp buffers it, and the failure reaches the existing limit handling. Runs twice: in `test` with the JDK's
 * TLS, and in `conscryptTest` (own JVM, `-Dotter.conscrypt=true`) with Conscrypt installed first as the desktop does.
 */
class GuardedTransportTest {
    companion object {
        private val conscrypt = System.getProperty("otter.conscrypt") == "true"
        private const val HUGE = 2L shl 30
        private val HUGE_MESSAGE = "frame: $HUGE bytes > ${ReceiveLimits.MAX_FRAME}"

        @BeforeClass @JvmStatic fun installProvider() {
            if (!conscrypt) return
            // mirror of otter-desktop DesktopTls.install()
            check(org.conscrypt.Conscrypt.isAvailable()) { "native library not loaded" }
            Security.removeProvider("Conscrypt")
            Security.insertProviderAt(org.conscrypt.Conscrypt.newProvider(), 1)
        }
    }

    private val held = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
    private val heldTarget = HeldCertificate.Builder().addSubjectAlternativeName("f1.test").build()
    private val closeables = mutableListOf<Closeable>()
    @After fun tearDown() = closeables.asReversed().forEach { runCatching { it.close() } }

    /** Server TLS from the first provider (JDK: SunJSSE; desktop mode: Conscrypt, as SunJSSE cannot run then). */
    private fun serverTls(h: HeldCertificate): SSLContext =
        SSLContext.getInstance("TLS").apply { init(arrayOf(HandshakeCertificates.Builder().heldCertificate(h).build().keyManager), null, null) }

    /** The node announces a 2 GiB binary frame right after [before], then a little payload, and waits. */
    private fun hugeHeader(before: (OutputStream) -> Unit = {}): (OutputStream) -> Unit = { out ->
        before(out)
        out.write(Ws.header(true, 2, HUGE)); out.write(ByteArray(1000)); out.flush()
    }

    private fun node(tls: SSLContext? = null, script: (OutputStream) -> Unit) = HostileNode(tls, script).also { closeables += it }

    private fun wsCandidate(n: HostileNode, path: String = "/") = Candidate(ByteArray(16), "hostile", "ws://localhost:${n.port}$path", "localhost", emptyList(), 0)
    private fun wssCandidate(n: HostileNode, pins: List<ByteArray>) = Candidate(ByteArray(16), "hostile", "wss://localhost:${n.port}/", "localhost", pins, 0)

    /** Connects and reads the first message; the connection must fail with the guard's [OversizeFrame]. */
    private fun assertGuarded(transport: OkHttpTransport, c: Candidate) {
        val e = runCatching { runBlocking { withTimeout(5_000) { transport.connect(c).incoming.receive() } } }.exceptionOrNull()
        assertEquals("$e", HUGE_MESSAGE, e.oversize()?.message)
    }

    private fun usedHeap(): Long {
        repeat(3) { System.gc(); Thread.sleep(50) }
        return Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
    }

    /**
     * A node announces 2 GiB and then really streams 64 MiB. Without the guard OkHttp keeps reading it into one buffer
     * (it waits for the whole frame); with it the connection fails on the header. Heap is measured (after GC) once the
     * node has stopped sending, while the phone would still hold whatever it buffered.
     */
    @Test fun testHugeHeaderFailsBeforePayload() = runBlocking {
        val sent = AtomicLong()
        val nodeDone = CompletableFuture<Unit>()
        val n = node { out ->
            try {
                out.write(Ws.header(true, 2, HUGE))
                val chunk = ByteArray(65536)
                while (sent.get() < 64L shl 20) { out.write(chunk); sent.addAndGet(chunk.size.toLong()) }
                out.flush()
            } finally { nodeDone.complete(Unit) }
        }
        val transport = OkHttpTransport()
        val before = usedHeap()
        // The header may come in the same read as the 101 (then connect itself fails) or after it.
        var conn: Connection? = null
        val result = async(Dispatchers.IO) { runCatching { transport.connect(wsCandidate(n)).also { conn = it }.incoming.receive() }.exceptionOrNull() }
        runCatching { nodeDone.get(15, TimeUnit.SECONDS) }
        delay(300) // the phone reads what is still in flight
        val growth = usedHeap() - before
        val e = withTimeoutOrNull(5_000) { result.await() }
        conn?.close()
        println("GUARD heap growth=${growth / 1024} KiB, node sent ${sent.get() / 1024} KiB before the phone hung up, failure=$e")
        assertEquals("$e", HUGE_MESSAGE, e.oversize()?.message)
        assertTrue("heap grew by $growth bytes", growth < 8L shl 20)
    }

    @Test fun testEveryPathGuarded_plainWs() = assertGuarded(OkHttpTransport(), wsCandidate(node(script = hugeHeader())))

    @Test fun testEveryPathGuarded_pinnedWss() =
        assertGuarded(OkHttpTransport(), wssCandidate(node(serverTls(held), hugeHeader()), listOf(spkiPin(held.certificate))))

    /** Unpinned WSS (a CDN endpoint): the base client, its "system" trust being the test CA here. */
    @Test fun testEveryPathGuarded_unpinnedWss() {
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(held.certificate).build().trustManager
        assertGuarded(OkHttpTransport(OkHttpTransport.defaultClient(trust)), wssCandidate(node(serverTls(held), hugeHeader()), emptyList()))
    }

    /** D114: the relay itself (outer WebSocket) announces the huge frame. */
    @Test fun testEveryPathGuarded_tunnelOuter() {
        val relay = node(script = hugeHeader())
        val c = Candidate(ByteArray(16) { 1 }, "f1 via ru", "wss://f1.test:443/x", "f1.test", listOf(spkiPin(heldTarget.certificate)), 0,
            via = wsCandidate(relay, "/x/tunnel?to=01"))
        assertGuarded(OkHttpTransport(), c)
    }

    /** D114: the relay is honest; the node behind it announces the huge frame inside the tunnelled TLS. */
    @Test fun testEveryPathGuarded_tunnelInner() {
        val target = node(serverTls(heldTarget), hugeHeader())
        val ru = MockWebServer().also { closeables += it }
        ru.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            lateinit var sock: Socket
            override fun onOpen(webSocket: WebSocket, response: Response) {
                sock = Socket("localhost", target.port)
                thread(isDaemon = true) {
                    val buf = ByteArray(16384)
                    try { while (true) { val k = sock.getInputStream().read(buf); if (k < 0) break; webSocket.send(buf.toByteString(0, k)) } } catch (_: Exception) {}
                    webSocket.close(1000, null)
                }
            }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                try { sock.getOutputStream().write(bytes.toByteArray()); sock.getOutputStream().flush() } catch (_: Exception) {}
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { sock.close() }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { runCatching { sock.close() } }
        }).build())
        ru.start()
        val c = Candidate(ByteArray(16) { 1 }, "f1 via ru", "wss://f1.test:${target.port}/x", "f1.test", listOf(spkiPin(heldTarget.certificate)), 0,
            via = Candidate(ByteArray(16) { 2 }, "ru", ru.url("/x").toString().replace("http", "ws") + "/tunnel?to=01", ru.hostName, emptyList(), 0))
        assertGuarded(OkHttpTransport(), c)
    }

    /**
     * D164 fix round 1: after a failed upgrade the next WebSocket gets a fresh connection, on every node client. The
     * node answers each connection's first request with a non-101 answer: a plain 503 with a body (OkHttp 5.2.1 would
     * pool that connection and reuse it), or a 204 carrying a body that hides a fake head. A request on a reused
     * connection would get 101 + a 2 GiB frame, which the guard no longer watches there.
     */
    @Test fun failedUpgradeNeverReusesTheConnection() {
        val fake200 = "HTTP/1.1 200 OK\r\nContent-Length: 99999999999\r\n\r\n"
        for (first in listOf("HTTP/1.1 503 Busy\r\nContent-Length: 4\r\n\r\nbusy",
            "HTTP/1.1 204 No Content\r\nContent-Length: ${fake200.length}\r\n\r\n$fake200")) failedUpgradeNeverReuses(first.toByteArray())
    }

    private fun failedUpgradeNeverReuses(first: ByteArray) {
        val reused = Ws.upgrade() + Ws.header(true, 2, HUGE)
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(held.certificate).build().trustManager
        val plain = KeepAliveNode(null, first, reused).also { closeables += it }
        val tls = KeepAliveNode(serverTls(held), first, reused).also { closeables += it }
        val ways = listOf(
            "ws:// (base)" to Pair(OkHttpTransport(), wsCandidate0(plain.port)),
            "unpinned wss (base)" to Pair(OkHttpTransport(OkHttpTransport.defaultClient(trust)), wssCandidate0(tls.port, emptyList())),
            "pinned wss (clientFor)" to Pair(OkHttpTransport(), wssCandidate0(tls.port, listOf(spkiPin(held.certificate)))),
            "custom base client" to Pair(OkHttpTransport(okhttp3.OkHttpClient.Builder().socketFactory(GuardedSocketFactory()).build()), wsCandidate0(plain.port)),
            "tunnel outer (clientFor(via))" to Pair(OkHttpTransport(), Candidate(ByteArray(16) { 1 }, "f1 via ru", "wss://f1.test:443/x", "f1.test",
                listOf(spkiPin(heldTarget.certificate)), 0, via = wsCandidate0(plain.port))),
        )
        for ((name, way) in ways) {
            val (transport, c) = way
            val before = plain.connections.get() + tls.connections.get()
            repeat(3) { i ->
                val e = runCatching { runBlocking { withTimeout(5_000) { transport.connect(c).incoming.receive() } } }.exceptionOrNull()
                assertTrue("${String(first).lineSequence().first()} / $name #$i: $e", e != null && e !is kotlinx.coroutines.TimeoutCancellationException && e.oversize()?.message != HUGE_MESSAGE)
            }
            assertEquals("${String(first).lineSequence().first()} / $name: a fresh connection each time", 3, plain.connections.get() + tls.connections.get() - before)
            assertEquals("$name: no connection reused", 0, plain.reusedRequests.get() + tls.reusedRequests.get())
        }
    }

    private fun wsCandidate0(port: Int) = Candidate(ByteArray(16), "n", "ws://localhost:$port/", "localhost", emptyList(), 0)
    private fun wssCandidate0(port: Int, pins: List<ByteArray>) = Candidate(ByteArray(16), "n", "wss://localhost:$port/", "localhost", pins, 0)

    private fun helloFrame(): ByteArray = Frame.newBuilder().setEvent(Event.newBuilder().setType("hello")
        .setBody(Hello.newBuilder().setProtocolVersion(1).setNodeId(com.google.protobuf.ByteString.copyFrom(ByteArray(16) { 1 }))
            .setNonce(com.google.protobuf.ByteString.copyFrom(ByteArray(32) { 2 })).build().toByteString())).build().toByteArray()

    /** The guard's failure reaches the existing limit handling: an endpoint failure and «Журнал подключений» `limit: frame`. */
    private fun assertLogged(script: (OutputStream) -> Unit) = runBlocking {
        val n = node(script = script)
        val c = wsCandidate(n)
        val stats = InMemoryEndpointStats()
        val log = RecordingNetLog()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val cm = ConnectionManager(NodeSelector(OkHttpTransport(), stats, System::currentTimeMillis, netLog = log), { listOf(c) }, stats, scope,
            {}, netLog = log)
        try {
            cm.start()
            val entry = withTimeoutOrNull(10_000) {
                while (true) { log.entries.toList().firstOrNull { it.detail.startsWith("limit:") }?.let { return@withTimeoutOrNull it }; delay(20) }
                @Suppress("UNREACHABLE_CODE") null
            }
            println("GUARD netlog=${log.entries.toList()}")
            assertEquals("limit: $HUGE_MESSAGE", entry?.detail)
            assertEquals(FailureClass.RESET, entry!!.result)
            assertTrue("endpoint failure counted", (stats.get(c.key)?.failures ?: 0) >= 1)
        } finally { cm.stop(); scope.cancel() }
    }

    /** Online first (hello, then a pause), so the session's own handling in [ConnectionManager] sees the failure. */
    @Test fun testOversizeReachesNetLog_afterHello() = assertLogged(hugeHeader { out -> out.write(Ws.binary(helloFrame())); out.flush(); Thread.sleep(500) })

    /** The node announces the huge frame before hello: the race ([NodeSelector]) logs the same limit. */

    @Test fun testOversizeReachesNetLog_beforeHello() = assertLogged(hugeHeader())

    // --- the trial's TLS checks (D164 step 1), kept as regression tests with the real guard in place ---

    @Test fun platformIsAsExpected() {
        val name = Platform.get()::class.java.simpleName
        println("GUARD platform=$name provider1=${Security.getProviders()[0].name} conscrypt=$conscrypt")
        if (conscrypt) assertEquals("ConscryptPlatform", name)
    }

    /**
     * The trial's check with the real guard: an HTTPS call over the guarded factory (pinned TLS 1.3) gets its response
     * body through the guard's HTTP framing, and a second connection resumes the session (a resumed TLS 1.3 handshake
     * sends no certificate, so the certificate check count stays at 1).
     */
    @Test fun pinnedTls13HttpPassesAndResumes() {
        val server = MockWebServer().also { closeables += it }
        server.useHttps(serverTls(held).socketFactory)
        server.start()
        val pinned = PinnedTrustManager(listOf(spkiPin(held.certificate)))
        val checks = AtomicInteger()
        val tm = object : X509TrustManager by pinned {
            override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) {
                checks.incrementAndGet(); pinned.checkServerTrusted(chain, authType)
            }
        }
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), null) }
        val base = OkHttpTransport.defaultClient().newBuilder().sslSocketFactory(GuardedSslSocketFactory(ctx.socketFactory), tm).build()
        val sockets = mutableListOf<Socket>()
        val client = base.newBuilder().addNetworkInterceptor(Interceptor { ch -> sockets += ch.connection()!!.socket(); ch.proceed(ch.request()) }).build()
        repeat(2) { i ->
            server.enqueue(MockResponse.Builder().code(200).body("ok".repeat(1000)).build())
            client.newCall(Request.Builder().url(server.url("/")).build()).execute().use { r ->
                val body = r.body.string()
                println("GUARD https #${i + 1}: code=${r.code} tls=${r.handshake?.tlsVersion} protocol=${r.protocol} socket=${sockets.last().javaClass.simpleName} certChecks=${checks.get()} ctxProvider=${ctx.provider.name}")
                assertEquals("ok".repeat(1000), body)
                assertEquals(TlsVersion.TLS_1_3, r.handshake!!.tlsVersion)
                assertTrue(sockets.last() is GuardedSslSocket)
            }
            client.connectionPool.evictAll() // the next call needs a new TCP + TLS connection
        }
        assertTrue("a new connection", sockets[0] !== sockets[1])
        assertEquals("second connection resumed the session", 1, checks.get())
    }

    /** A frame of exactly the limit, and normal frames after it, pass the guard on pinned WSS. */
    @Test fun exactlyMaxPassesOverPinnedWss() = runBlocking {
        val n = node(serverTls(held)) { out ->
            out.write(Ws.binary(ByteArray(ReceiveLimits.MAX_FRAME) { 7 })); out.write(Ws.header(true, 9, 0)); out.write(Ws.binary("hello".toByteArray())); out.flush()
        }
        val conn = OkHttpTransport().connect(wssCandidate(n, listOf(spkiPin(held.certificate))))
        val big = withTimeout(10_000) { conn.incoming.receive() }
        assertEquals(ReceiveLimits.MAX_FRAME, big.size)
        assertEquals("hello", String(withTimeout(5_000) { conn.incoming.receive() }))
        conn.close()
    }

    @Test fun wrongPinStillFails() {
        val n = node(serverTls(held)) { out -> out.write(Ws.binary("hello".toByteArray())); out.flush() }
        assertThrows(SSLHandshakeException::class.java) { runBlocking { OkHttpTransport().connect(wssCandidate(n, listOf(ByteArray(32)))) } }
    }

    /** A raw WebSocket "node": answers the upgrade, then runs [afterUpgrade] and reads until the phone goes away. */
    class HostileNode(private val tls: SSLContext?, private val afterUpgrade: (OutputStream) -> Unit) : Closeable {
        private val server = ServerSocket(0, 50, InetAddress.getByName("localhost"))
        val port: Int get() = server.localPort

        init {
            thread(isDaemon = true, name = "hostile-node") {
                while (true) {
                    val s = try { server.accept() } catch (_: IOException) { break }
                    thread(isDaemon = true) { runCatching { serve(s) } }
                }
            }
        }

        private fun serve(raw: Socket) {
            val s = tls?.let { (it.socketFactory.createSocket(raw, raw.inetAddress.hostAddress, raw.port, true) as SSLSocket).apply { useClientMode = false } } ?: raw
            s.use {
                val input = s.getInputStream()
                val out = s.getOutputStream()
                val head = readHead(input)
                val key = Regex("(?im)^Sec-WebSocket-Key:\\s*(\\S+)").find(head)!!.groupValues[1]
                val accept = Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()))
                out.write("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n".toByteArray())
                out.flush()
                try {
                    afterUpgrade(out)
                    val buf = ByteArray(4096)
                    while (input.read(buf) >= 0) { /* the phone's frames are ignored */ }
                } catch (_: IOException) {}
            }
        }

        private fun readHead(input: InputStream): String {
            val sb = StringBuilder()
            while (!sb.endsWith("\r\n\r\n")) { val b = input.read(); if (b < 0) throw IOException("eof"); sb.append(b.toChar()) }
            return sb.toString()
        }

        override fun close() = server.close()
    }
}

/** An HTTP/1.1 server that keeps connections open: the first request on each gets [first], any later one [reused]. */
class KeepAliveNode(private val tls: SSLContext?, private val first: ByteArray, private val reused: ByteArray) : Closeable {
    private val server = ServerSocket(0, 50, InetAddress.getByName("localhost"))
    val port: Int get() = server.localPort
    val connections = AtomicInteger()
    val reusedRequests = AtomicInteger()

    init {
        thread(isDaemon = true, name = "keep-alive-node") {
            while (true) {
                val s = try { server.accept() } catch (_: IOException) { break }
                connections.incrementAndGet()
                thread(isDaemon = true) { runCatching { serve(s) } }
            }
        }
    }

    private fun serve(raw: Socket) {
        val s = tls?.let { (it.socketFactory.createSocket(raw, raw.inetAddress.hostAddress, raw.port, true) as SSLSocket).apply { useClientMode = false } } ?: raw
        s.use {
            val input = s.getInputStream()
            val out = s.getOutputStream()
            var n = 0
            while (true) {
                val sb = StringBuilder()
                while (!sb.endsWith("\r\n\r\n")) { val b = input.read(); if (b < 0) return; sb.append(b.toChar()) }
                if (n++ == 0) out.write(first) else { reusedRequests.incrementAndGet(); out.write(reused) }
                out.flush()
            }
        }
    }

    override fun close() = server.close()
}

/** An unmasked, final binary frame (what a node sends). */
fun Ws.binary(payload: ByteArray): ByteArray = header(true, 2, payload.size.toLong()) + payload
