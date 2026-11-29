package io.github.wahdanz.deskpanel.host

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class WsFrameLimiterTest {
    /** A client frame: FIN/opcode byte, masked length, 4 mask bytes, payload. */
    private fun frame(payloadLen: Int, fin: Boolean = true, opcode: Int = 1, extended: Long? = null): ByteArray {
        val out = mutableListOf<Byte>()
        out += ((if (fin) 0x80 else 0) or opcode).toByte()
        when {
            extended != null -> {
                out += (0x80 or 127).toByte()
                for (i in 7 downTo 0) out += ((extended shr (8 * i)) and 0xFF).toByte()
            }
            payloadLen < 126 -> out += (0x80 or payloadLen).toByte()
            else -> {
                out += (0x80 or 126).toByte()
                out += (payloadLen shr 8).toByte()
                out += payloadLen.toByte()
            }
        }
        repeat(4) { out += 0x11 }
        repeat(if (extended == null) payloadLen else 0) { out += 'a'.code.toByte() }
        return out.toByteArray()
    }

    private fun drain(bytes: ByteArray, max: Int = 1024): ByteArray {
        val lim = WsFrameLimiter(ByteArrayInputStream(bytes), max)
        val buf = ByteArray(bytes.size)
        var off = 0
        while (off < buf.size) {
            val n = lim.read(buf, off, buf.size - off)
            if (n < 0) break
            off += n
        }
        return buf.copyOf(off)
    }

    @Test fun smallFramesPassThroughUnchanged() {
        val bytes = frame(5) + frame(300) + frame(0, opcode = 9)
        assertArrayEquals(bytes, drain(bytes))
    }

    @Test fun aFrameOverTheLimitFailsBeforeItsPayload() {
        assertThrows(IOException::class.java) { drain(frame(2000)) }
        // A 64-bit length (here ~1.5 GB) fails on the header alone.
        assertThrows(IOException::class.java) { drain(frame(0, extended = 1_500_000_000L)) }
        assertThrows(IOException::class.java) { drain(frame(0, extended = Long.MIN_VALUE)) }
    }

    @Test fun fragmentsAddUpToOneMessage() {
        val ok = frame(600, fin = false) + frame(400, fin = true, opcode = 0)
        assertArrayEquals(ok, drain(ok))
        val tooBig = frame(600, fin = false) + frame(600, fin = true, opcode = 0)
        assertThrows(IOException::class.java) { drain(tooBig) }
        // A finished message starts the count again.
        val two = frame(900) + frame(900)
        assertArrayEquals(two, drain(two))
    }
}
