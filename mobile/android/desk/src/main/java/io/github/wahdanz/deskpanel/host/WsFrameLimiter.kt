package io.github.wahdanz.deskpanel.host

import fi.iki.elonen.NanoHTTPD.IHTTPSession
import java.io.IOException
import java.io.InputStream

/**
 * Guards NanoWSD against oversized WebSocket frames.
 *
 * NanoWSD reads a frame's length from the socket and allocates that many bytes before the app
 * sees the message, even before the display has said hello. This stream sits between the socket
 * and NanoWSD, follows the frame headers as they pass, and fails the read (NanoWSD then closes the
 * connection) when one frame, or one fragmented message, is larger than [maxMessage] bytes.
 */
internal class WsFrameLimiter(private val src: InputStream, private val maxMessage: Int) : InputStream() {
    private var stage = FIRST_BYTE
    private var fin = false
    private var opcode = 0
    private var masked = false
    private var extLeft = 0
    private var length = 0L
    private var maskLeft = 0
    private var payloadLeft = 0L
    private var messageBytes = 0L

    override fun read(): Int {
        val b = src.read()
        if (b >= 0) track(b)
        return b
    }

    override fun read(buf: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (stage == PAYLOAD && payloadLeft > 0) {
            val n = src.read(buf, off, minOf(len.toLong(), payloadLeft).toInt())
            if (n > 0) {
                payloadLeft -= n
                if (payloadLeft == 0L) stage = FIRST_BYTE
            }
            return n
        }
        // Header bytes: one at a time, so every one goes through track().
        val b = read()
        if (b < 0) return -1
        buf[off] = b.toByte()
        return 1
    }

    override fun available(): Int = src.available()

    override fun close() = src.close()

    private fun track(b: Int) {
        when (stage) {
            FIRST_BYTE -> {
                fin = b and 0x80 != 0
                opcode = b and 0x0F
                stage = SECOND_BYTE
            }
            SECOND_BYTE -> {
                masked = b and 0x80 != 0
                when (val l = b and 0x7F) {
                    126 -> startExtendedLength(2)
                    127 -> startExtendedLength(8)
                    else -> {
                        length = l.toLong()
                        lengthKnown()
                    }
                }
            }
            EXTENDED_LENGTH -> {
                length = (length shl 8) or b.toLong()
                if (--extLeft == 0) lengthKnown()
            }
            MASK -> if (--maskLeft == 0) startPayload()
            PAYLOAD -> {
                payloadLeft--
                if (payloadLeft <= 0L) stage = FIRST_BYTE
            }
        }
    }

    private fun startExtendedLength(bytes: Int) {
        extLeft = bytes
        length = 0L
        stage = EXTENDED_LENGTH
    }

    private fun lengthKnown() {
        // A 64-bit length with the top bit set reads as negative here: also too large.
        if (length < 0 || length > maxMessage) throw IOException("WebSocket frame too large")
        if (opcode < 8) { // data or continuation frame (control frames are at most 125 bytes)
            messageBytes += length
            if (messageBytes > maxMessage) throw IOException("WebSocket message too large")
            if (fin) messageBytes = 0
        }
        if (masked) {
            maskLeft = 4
            stage = MASK
        } else {
            startPayload()
        }
    }

    private fun startPayload() {
        payloadLeft = length
        stage = if (length > 0) PAYLOAD else FIRST_BYTE
    }

    private companion object {
        const val FIRST_BYTE = 0
        const val SECOND_BYTE = 1
        const val EXTENDED_LENGTH = 2
        const val MASK = 3
        const val PAYLOAD = 4
    }
}

/** The WebSocket handshake with its input stream wrapped in a [WsFrameLimiter]. */
internal class FrameLimitedSession(private val session: IHTTPSession, maxMessage: Int) : IHTTPSession by session {
    private val limited = WsFrameLimiter(session.inputStream, maxMessage)

    override fun getInputStream(): InputStream = limited
}
