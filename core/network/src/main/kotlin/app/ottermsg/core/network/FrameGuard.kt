package app.ottermsg.core.network

import java.io.IOException
import java.io.InputStream
import java.net.ProtocolException

/**
 * D164: watches the bytes OkHttp reads from a node connection (plaintext: above TLS) and fails the read that completes a
 * WebSocket frame header announcing more than [max] bytes — or that brings a fragmented message's running total over
 * [max] — before OkHttp sees that header and starts buffering the payload. It never reads ahead or buffers: every read
 * goes straight to [inner], and the returned bytes are scanned before they are handed over, so any read chunking works,
 * down to one byte per read.
 *
 * The stream starts with HTTP. Each response head is passed through to its end (an empty line, CRLF or bare LF, as
 * OkHttp accepts); interim `1xx` heads (not `101`) are followed by another head; after `101` the rest is WebSocket
 * frames. After any other (final) answer the guard does not try to frame HTTP bodies the way OkHttp would: it passes at
 * most [MAX_HTTP_TAIL] more bytes, then fails ([OversizeFrame] `http`). Node clients never reuse a connection (no pool,
 * see [OkHttpTransport]), so nothing after such an answer can become an unguarded WebSocket.
 *
 * Frames: 2-byte header, then a 16-bit (126) or 64-bit (127, top bit clear) length; frames from the node are never
 * masked; control frames (opcode ≥ 8) are ≤ 125 bytes and never fragmented. Size breaches throw [OversizeFrame] (`frame`),
 * protocol breaches [ProtocolException]; the failure sticks for every later read.
 */
class FrameGuardInputStream(private val inner: InputStream, private val max: Long = ReceiveLimits.MAX_FRAME.toLong()) : InputStream() {
    private enum class State { HEAD, HTTP_TAIL, FRAME_HEADER, PAYLOAD }

    private var state = State.HEAD
    @Volatile private var failure: IOException? = null
    private val one = ByteArray(1)

    // HTTP: the current line, the head so far (bounded like OkHttp's 256 KiB header limit), bytes after a final non-101 head.
    private val line = StringBuilder()
    private var headBytes = 0
    private var status = -1
    private var tailBytes = 0L

    // Bytes left in the current frame's payload.
    private var remaining = 0L

    // WebSocket: the header being read, its expected size, and the running total of a fragmented message.
    private val header = ByteArray(10)
    private var headerLen = 0
    private var headerNeed = 2
    private var inMessage = false
    private var messageTotal = 0L

    override fun read(): Int {
        while (true) {
            val n = read(one, 0, 1)
            if (n < 0) return -1
            if (n == 1) return one[0].toInt() and 0xff
        }
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        failure?.let { throw it }
        if (len == 0) return 0
        val n = inner.read(b, off, len)
        if (n > 0) {
            try {
                scan(b, off, off + n)
            } catch (e: IOException) {
                failure = e
                throw e
            }
        }
        return n
    }

    override fun available(): Int = inner.available()
    override fun close() = inner.close()

    private fun scan(b: ByteArray, from: Int, to: Int) {
        var i = from
        while (i < to) {
            when (state) {
                State.HTTP_TAIL -> {
                    tailBytes += to - i
                    if (tailBytes > MAX_HTTP_TAIL) throw OversizeFrame("http", tailBytes, MAX_HTTP_TAIL)
                    return
                }
                State.PAYLOAD -> {
                    val k = minOf(remaining, (to - i).toLong()).toInt()
                    i += k
                    remaining -= k
                    if (remaining == 0L) state = State.FRAME_HEADER
                }
                State.FRAME_HEADER -> { header[headerLen++] = b[i++]; if (headerLen == 2 || headerLen == headerNeed) headerByteDone() }
                State.HEAD -> headByte(b[i++])
            }
        }
    }

    // --- HTTP ---------------------------------------------------------------------------------------------------

    private fun headByte(c: Byte) {
        if (++headBytes > MAX_HEAD) throw ProtocolException("response head over $MAX_HEAD bytes")
        if (c != '\n'.code.toByte()) {
            if (status < 0) line.append((c.toInt() and 0xff).toChar())
            else if (++lineLen == 1) lineFirstCr = c == '\r'.code.toByte()
            return
        }
        val text = line.removeSuffix("\r").toString()
        line.setLength(0)
        if (status < 0) {
            // The code where OkHttp's StatusLine.parse takes it; anything it cannot parse fails there, and here it
            // counts as 0: frames follow (fail closed).
            status = when {
                text.startsWith("HTTP/1.") && text.length >= 12 -> text.substring(9, 12)
                text.startsWith("ICY ") && text.length >= 7 -> text.substring(4, 7)
                else -> null
            }?.toIntOrNull() ?: 0
            return
        }
        if (!lineWasEmpty()) return // a header line: its content does not matter
        when (status) {
            101 -> { state = State.FRAME_HEADER; headerLen = 0; headerNeed = 2 }
            in 100..199 -> { headBytes = 0; status = -1 } // interim answer: another head follows
            in 200..599 -> { state = State.HTTP_TAIL; tailBytes = 0 } // final answer: no WebSocket on this connection
            else -> { state = State.FRAME_HEADER; headerLen = 0; headerNeed = 2 } // fail closed
        }
    }

    // A header line is not stored, only measured: it ends the head when it is empty after OkHttp strips one '\r'.
    private var lineLen = 0
    private var lineFirstCr = false
    private fun lineWasEmpty(): Boolean = (lineLen == 0 || (lineLen == 1 && lineFirstCr)).also { lineLen = 0 }

    // --- WebSocket ----------------------------------------------------------------------------------------------

    /** Called after the 2nd header byte and when the header is complete. */
    private fun headerByteDone() {
        val b0 = header[0].toInt() and 0xff
        val b1 = header[1].toInt() and 0xff
        val fin = b0 and 0x80 != 0
        val opcode = b0 and 0x0f
        val len7 = b1 and 0x7f
        if (headerLen == 2) {
            if (b1 and 0x80 != 0) throw ProtocolException("masked frame from the node")
            if (opcode >= 8) {
                if (!fin) throw ProtocolException("fragmented control frame")
                if (len7 > 125) throw ProtocolException("control frame over 125 bytes")
            }
            headerNeed = when (len7) { 126 -> 4; 127 -> 10; else -> 2 }
            if (headerLen < headerNeed) return
        }
        val len = when (len7) {
            126 -> ((header[2].toLong() and 0xff) shl 8) or (header[3].toLong() and 0xff)
            127 -> (2..9).fold(0L) { acc, k -> (acc shl 8) or (header[k].toLong() and 0xff) }
            else -> len7.toLong()
        }
        if (len < 0) throw OversizeFrame("frame", Long.MAX_VALUE, max) // 64-bit length with the top bit set
        if (opcode < 8) {
            if (opcode == 0) {
                if (!inMessage) throw ProtocolException("continuation frame without a message")
                if (len > max - messageTotal) throw OversizeFrame("frame", messageTotal + len, max)
                messageTotal += len
            } else {
                if (inMessage) throw ProtocolException("new message inside a fragmented one")
                if (len > max) throw OversizeFrame("frame", len, max)
                messageTotal = len
            }
            inMessage = !fin
        }
        headerLen = 0
        headerNeed = 2
        if (len > 0) { remaining = len; state = State.PAYLOAD }
    }

    private companion object {
        /** OkHttp's own response head limit (HeadersReader). */
        const val MAX_HEAD = 256 * 1024
        /** Bytes passed after a final non-101 answer (its body, for OkHttp's error) before the connection is failed. */
        const val MAX_HTTP_TAIL = 64L * 1024
    }
}
