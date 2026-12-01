package app.ottermsg.core.network

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.ProtocolException

/**
 * D164: [FrameGuardInputStream] sits under OkHttp on every node connection and fails as soon as a frame header (or a
 * fragmented message's running total) announces more than [ReceiveLimits.MAX_FRAME], before the payload is read.
 */
class FrameGuardTest {
    private val max = ReceiveLimits.MAX_FRAME.toLong()

    /** An inner stream that serves [prefix], then endless zero bytes, at most [chunk] bytes per read; counts what it served. */
    private class Source(private val prefix: ByteArray, private val chunk: Int = Int.MAX_VALUE) : InputStream() {
        var served = 0L
        override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 0xff }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = minOf(len, chunk)
            for (i in 0 until n) { val p = served + i; b[off + i] = if (p < prefix.size) prefix[p.toInt()] else 0 }
            served += n
            return n
        }
    }

    /** Reads everything through the guard in [chunk]-byte reads (with `read()` when [chunk] is 0) until EOF or failure. */
    private fun drain(input: InputStream, chunk: Int = 8192): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(maxOf(chunk, 1))
        while (true) {
            if (chunk == 0) { val b = input.read(); if (b < 0) break; out.write(b) }
            else { val n = input.read(buf, 0, chunk); if (n < 0) break; out.write(buf, 0, n) }
        }
        return out.toByteArray()
    }

    private fun stream(vararg parts: ByteArray) = ByteArrayInputStream(parts.fold(ByteArray(0)) { a, b -> a + b })

    @Test fun testHugeHeaderFailsBeforePayload() {
        val head = Ws.upgrade()
        val header = Ws.header(fin = true, opcode = 2, len = 2L shl 30) // 2 GiB
        // One byte per read: every read up to the header's last byte must succeed, the read that completes it must throw.
        val src = Source(head + header, chunk = 1)
        val guard = FrameGuardInputStream(LimitedStream(src, head.size + header.size + 65536))
        var handed = 0
        val e = assertThrows(OversizeFrame::class.java) {
            while (true) { val b = guard.read(); if (b < 0) break; handed++ }
        }
        assertEquals("frame: ${2L shl 30} bytes > $max", e.message)
        assertEquals("throws on the read that completes the header", (head.size + header.size - 1).toLong(), handed.toLong())
        assertEquals("no payload byte pulled", (head.size + header.size).toLong(), src.served)
        assertSame("the failure sticks", e, assertThrows(OversizeFrame::class.java) { guard.read() })
        assertSame(e, assertThrows(OversizeFrame::class.java) { guard.read(ByteArray(10), 0, 10) })

        // In bulk: the head, the header and some payload arrive in one read; nothing of it is handed over.
        val bulk = Source(head + header)
        val buf = ByteArray(65536)
        assertThrows(OversizeFrame::class.java) { FrameGuardInputStream(bulk).read(buf, 0, buf.size) }
        assertEquals(65536L, bulk.served)
    }

    @Test fun testExactlyMaxPasses() {
        val payload = ByteArray(max.toInt()) { 7 }
        val ok = stream(Ws.upgrade(), Ws.header(true, 2, max), payload, Ws.header(true, 1, 3), "end".toByteArray())
        val out = drain(FrameGuardInputStream(ok), chunk = 100_000)
        assertEquals(Ws.upgrade().size + 10 + max + 2 + 3, out.size.toLong())

        val over = stream(Ws.upgrade(), Ws.header(true, 2, max + 1))
        val e = assertThrows(OversizeFrame::class.java) { drain(FrameGuardInputStream(over)) }
        assertEquals("frame: ${max + 1} bytes > $max", e.message)
        // 16-bit and 7-bit lengths are parsed too (they can never exceed the limit, but must keep the stream in step)
        val small = stream(Ws.upgrade(), Ws.header(true, 2, 125), ByteArray(125), Ws.header(true, 2, 126), ByteArray(126),
            Ws.header(true, 2, 65535), ByteArray(65535), Ws.header(true, 2, 65536), ByteArray(65536), Ws.header(true, 2, max + 1))
        assertThrows(OversizeFrame::class.java) { drain(FrameGuardInputStream(small)) }
    }

    @Test fun testFragmentedOverMaxFails() {
        val part = 2L shl 20
        val firstTwo = Ws.upgrade() + Ws.header(false, 2, part) + ByteArray(part.toInt()) + Ws.header(false, 0, part) + ByteArray(part.toInt())
        val all = firstTwo + Ws.header(true, 0, part) + ByteArray(part.toInt())
        val src = Source(all, chunk = 1000)
        val guard = FrameGuardInputStream(LimitedStream(src, all.size))
        var handed = 0L
        val buf = ByteArray(1000)
        val e = assertThrows(OversizeFrame::class.java) { while (true) { val n = guard.read(buf, 0, buf.size); if (n < 0) break; handed += n } }
        assertEquals("frame: ${3 * part} bytes > $max", e.message)
        assertTrue("fails at the second continuation's header, not before", handed >= firstTwo.size - 1000L && handed < firstTwo.size + 10)
        assertTrue("before its payload", src.served <= firstTwo.size + 10 + 1000L)

        // A ping between the fragments does not reset the total; a finished message does.
        val ping = Ws.header(true, 9, 4) + "ping".toByteArray()
        assertThrows(OversizeFrame::class.java) {
            drain(FrameGuardInputStream(stream(Ws.upgrade(), Ws.header(false, 2, part), ByteArray(part.toInt()), ping,
                Ws.header(false, 0, part), ByteArray(part.toInt()), ping, Ws.header(true, 0, 1))))
        }
        val twoMessages = stream(Ws.upgrade(), Ws.header(false, 2, part), ByteArray(part.toInt()), Ws.header(true, 0, part), ByteArray(part.toInt()),
            Ws.header(false, 1, part), ByteArray(part.toInt()), Ws.header(true, 0, part), ByteArray(part.toInt()))
        drain(FrameGuardInputStream(twoMessages), chunk = 65536)
    }

    @Test fun testControlFramesPass() {
        val frames = Ws.upgrade() +
            Ws.header(true, 9, 125) + ByteArray(125) { 1 } +          // ping, the largest control frame
            Ws.header(true, 10, 0) +                                     // empty pong
            Ws.header(true, 2, 3) + byteArrayOf(1, 2, 3) +
            Ws.header(true, 8, 2) + byteArrayOf(0x03, 0xE8.toByte())    // close 1000
        assertArrayEquals(frames, drain(FrameGuardInputStream(ByteArrayInputStream(frames)), chunk = 7))

        // a control frame with a 16-bit length, a fragmented control frame, a masked frame: refused like OkHttp would
        assertThrows(ProtocolException::class.java) { drain(FrameGuardInputStream(stream(Ws.upgrade(), Ws.header(true, 9, 126), ByteArray(126)))) }
        assertThrows(ProtocolException::class.java) { drain(FrameGuardInputStream(stream(Ws.upgrade(), Ws.header(false, 9, 1), ByteArray(1)))) }
        assertThrows(ProtocolException::class.java) { drain(FrameGuardInputStream(stream(Ws.upgrade(), Ws.header(true, 2, 4, masked = true), ByteArray(8)))) }
        // a continuation with nothing to continue, a new message inside a fragmented one
        assertThrows(ProtocolException::class.java) { drain(FrameGuardInputStream(stream(Ws.upgrade(), Ws.header(true, 0, 1), ByteArray(1)))) }
        assertThrows(ProtocolException::class.java) {
            drain(FrameGuardInputStream(stream(Ws.upgrade(), Ws.header(false, 2, 1), ByteArray(1), Ws.header(true, 2, 1), ByteArray(1))))
        }
        // a 64-bit length with the top bit set announces more than any limit
        val top = Ws.header(true, 2, 0).copyOf(10).also { it[1] = 127; it[2] = 0x80.toByte() }
        assertThrows(OversizeFrame::class.java) { drain(FrameGuardInputStream(stream(Ws.upgrade(), top))) }
    }

    @Test fun testOneBytePerRead() {
        val payload = ByteArray(70_000) { (it % 251).toByte() }
        val ok = Ws.upgrade() + Ws.header(true, 9, 2) + byteArrayOf(5, 6) + Ws.header(true, 2, payload.size.toLong()) + payload +
            Ws.header(true, 2, 300) + ByteArray(300) + Ws.header(true, 2, 0)
        // read() one byte at a time, and read(buf, off, 1), over an inner stream that also gives one byte per read
        assertArrayEquals(ok, drain(FrameGuardInputStream(Source(ok, chunk = 1).let { s -> LimitedStream(s, ok.size) }), chunk = 0))
        assertArrayEquals(ok, drain(FrameGuardInputStream(LimitedStream(Source(ok, chunk = 1), ok.size)), chunk = 1))
        // a bad header split over single-byte reads is still caught, on its last byte
        val bad = Ws.upgrade() + Ws.header(true, 2, 10) + ByteArray(10) + Ws.header(true, 2, max + 1)
        for (chunk in listOf(0, 1, 2, 3, 5)) {
            val src = Source(bad, chunk = maxOf(chunk, 1))
            assertThrows("chunk $chunk", OversizeFrame::class.java) { drain(FrameGuardInputStream(LimitedStream(src, bad.size + 100)), chunk) }
            assertTrue("chunk $chunk: served ${src.served}", src.served <= bad.size + 4)
        }
    }

    @Test fun httpResponsesBeforeTheUpgradeAreSkippedByTheirLength() {
        // A node (or CDN) may answer on the same kept-alive connection with an ordinary response first; its body is not
        // frames. The 101 that follows is guarded.
        val chunked = "HTTP/1.1 503 Busy\r\nTransfer-Encoding: chunked\r\n\r\n5;x=y\r\nhello\r\n10\r\n" + "x".repeat(16) + "\r\n0\r\nT: 1\r\n\r\n"
        val sized = "HTTP/1.1 404 Not Found\r\ncontent-length: 4\r\n\r\n\u0082\u007fÿÿ"
        val bare = "HTTP/1.1 100 Continue\n\nHTTP/1.1 204 No Content\r\n\r\n"
        val prefix = (chunked + sized + bare).toByteArray(Charsets.ISO_8859_1)
        val ok = prefix + Ws.upgrade(lf = true) + Ws.header(true, 2, 1) + byteArrayOf(1)
        assertArrayEquals(ok, drain(FrameGuardInputStream(ByteArrayInputStream(ok)), chunk = 3))
        val hostile = prefix + Ws.upgrade() + Ws.header(true, 2, 2L shl 30)
        assertThrows(OversizeFrame::class.java) { drain(FrameGuardInputStream(LimitedStream(Source(hostile, chunk = 1), hostile.size + 100)), chunk = 0) }
        // a body without a length runs to the end of the connection: it can never be followed by a WebSocket
        val eof = "HTTP/1.1 200 OK\r\n\r\n".toByteArray() + Ws.header(true, 2, 2L shl 30)
        assertArrayEquals(eof, drain(FrameGuardInputStream(ByteArrayInputStream(eof))))
        // an endless response head fails like OkHttp's own 256 KiB header limit
        assertThrows(IOException::class.java) { drain(FrameGuardInputStream(LimitedStream(Source("HTTP/1.1 101 x\r\nA: ".toByteArray()), 1 shl 20))) }
    }

    @Test fun nothingIsReadAheadOfTheCaller() {
        // The guard never reads more from the socket than the caller asked for (OkHttp's buffers stay the only buffers).
        val src = Source(Ws.upgrade() + Ws.header(true, 2, 1000), chunk = 100_000)
        val guard = FrameGuardInputStream(src)
        val buf = ByteArray(16)
        guard.read(buf, 0, 16)
        assertEquals(16L, src.served)
        if (guard.read(buf, 4, 0) != 0) fail("len 0 reads nothing")
    }

    private class LimitedStream(private val inner: InputStream, private var left: Int) : InputStream() {
        override fun read(): Int = if (left <= 0) -1 else inner.read().also { left-- }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            return inner.read(b, off, minOf(len, left)).also { if (it > 0) left -= it }
        }
    }
}

/** WebSocket wire helpers for the guard tests (server → client: never masked unless asked). */
object Ws {
    fun upgrade(lf: Boolean = false): ByteArray {
        val nl = if (lf) "\n" else "\r\n"
        return ("HTTP/1.1 101 Switching Protocols${nl}Upgrade: websocket${nl}Connection: Upgrade${nl}" +
            "Sec-WebSocket-Accept: x$nl$nl").toByteArray()
    }

    fun header(fin: Boolean, opcode: Int, len: Long, masked: Boolean = false): ByteArray {
        val b0 = ((if (fin) 0x80 else 0) or opcode).toByte()
        val m = if (masked) 0x80 else 0
        val h = when {
            len <= 125 -> byteArrayOf(b0, (m or len.toInt()).toByte())
            len <= 0xFFFF -> byteArrayOf(b0, (m or 126).toByte(), (len shr 8).toByte(), len.toByte())
            else -> byteArrayOf(b0, (m or 127).toByte()) + ByteArray(8) { i -> (len shr (56 - 8 * i)).toByte() }
        }
        return if (masked) h + byteArrayOf(1, 2, 3, 4) else h
    }
}
