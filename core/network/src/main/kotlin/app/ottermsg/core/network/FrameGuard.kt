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
 * OkHttp accepts); after `101` the rest is WebSocket frames. Any other response's body is skipped by its length
 * (`Content-Length` or `chunked`; none → to the end of the connection), as OkHttp frames it, so a kept-alive connection
 * that answers something else first still has its later `101` guarded.
 *
 * Frames: 2-byte header, then a 16-bit (126) or 64-bit (127, top bit clear) length; frames from the node are never
 * masked; control frames (opcode ≥ 8) are ≤ 125 bytes and never fragmented. Size breaches throw [OversizeFrame] (`frame`),
 * protocol breaches [ProtocolException]; the failure sticks for every later read.
 */
class FrameGuardInputStream(private val inner: InputStream, private val max: Long = ReceiveLimits.MAX_FRAME.toLong()) : InputStream() {
    private enum class State { HEAD, BODY, BODY_TO_EOF, CHUNK_SIZE, CHUNK_DATA, CHUNK_END, TRAILERS, FRAME_HEADER, PAYLOAD }

    private var state = State.HEAD
    @Volatile private var failure: IOException? = null
    private val one = ByteArray(1)

    // HTTP: the current line, the head so far (bounded like OkHttp's 256 KiB header limit), bytes left in a body/chunk.
    private val line = StringBuilder()
    private var headBytes = 0
    private var status = -1
    private var contentLength = -1L
    private var chunked = false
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
                State.BODY_TO_EOF -> return
                State.BODY, State.CHUNK_DATA, State.PAYLOAD -> {
                    val k = minOf(remaining, (to - i).toLong()).toInt()
                    i += k
                    remaining -= k
                    if (remaining == 0L) when (state) {
                        State.BODY -> newHead()
                        State.CHUNK_DATA -> state = State.CHUNK_END
                        else -> state = State.FRAME_HEADER
                    }
                }
                State.FRAME_HEADER -> { header[headerLen++] = b[i++]; if (headerLen == 2 || headerLen == headerNeed) headerByteDone() }
                else -> { lineByte(b[i++]) }
            }
        }
    }

    // --- HTTP ---------------------------------------------------------------------------------------------------

    private fun lineByte(c: Byte) {
        if (state == State.HEAD || state == State.TRAILERS) {
            if (++headBytes > MAX_HEAD) throw ProtocolException("response head over $MAX_HEAD bytes")
        } else if (line.length > MAX_CHUNK_LINE) throw ProtocolException("chunk size line too long")
        if (c != '\n'.code.toByte()) { line.append((c.toInt() and 0xff).toChar()); return }
        val text = line.removeSuffix("\r").toString()
        line.setLength(0)
        when (state) {
            State.HEAD -> headLine(text)
            State.CHUNK_SIZE -> {
                val size = text.substringBefore(';').trim().takeIf { it.isNotEmpty() && it.length <= 16 }?.toLongOrNull(16)
                if (size == null || size < 0) throw ProtocolException("bad chunk size")
                if (size == 0L) { state = State.TRAILERS; headBytes = 0 } else { remaining = size; state = State.CHUNK_DATA }
            }
            State.CHUNK_END -> state = State.CHUNK_SIZE
            State.TRAILERS -> if (text.isEmpty()) newHead()
            else -> error(state)
        }
    }

    private fun headLine(text: String) {
        if (status < 0) {
            // "HTTP/1.1 101 Switching Protocols"; unparsable → OkHttp fails it anyway; treat what follows as frames.
            status = text.split(' ').getOrNull(1)?.takeIf { it.length == 3 }?.toIntOrNull() ?: 0
            return
        }
        if (text.isNotEmpty()) {
            val name = text.substringBefore(':').trim()
            val value = text.substringAfter(':', "").trim()
            if (name.equals("Content-Length", ignoreCase = true)) contentLength = value.toLongOrNull()?.takeIf { it >= 0 } ?: -1
            if (name.equals("Transfer-Encoding", ignoreCase = true) && value.contains("chunked", ignoreCase = true)) chunked = true
            return
        }
        // end of the head
        when {
            status == 101 || status !in 100..599 -> { state = State.FRAME_HEADER; headerLen = 0; headerNeed = 2 }
            status in 100..199 || status == 204 || status == 304 -> newHead()
            chunked -> state = State.CHUNK_SIZE
            contentLength == 0L -> newHead()
            contentLength > 0 -> { remaining = contentLength; state = State.BODY }
            else -> state = State.BODY_TO_EOF
        }
    }

    private fun newHead() {
        state = State.HEAD; headBytes = 0; status = -1; contentLength = -1; chunked = false
    }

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
        const val MAX_CHUNK_LINE = 8 * 1024
    }
}
