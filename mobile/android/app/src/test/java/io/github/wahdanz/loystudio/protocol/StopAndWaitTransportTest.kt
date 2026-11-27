package io.github.wahdanz.loystudio.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executors

/** Fake radio: records writes and answers each complete frame with a SET ACK, like MockTransport. */
private class FakeLink(
    override var mtu: Int? = 247,
    private val ackStatus: Int = 0,
    private val dropFirstAcks: Int = 0,
) : BleLink {
    override var isConnected = true
    val writes = ArrayList<ByteArray>()
    lateinit var transport: StopAndWaitTransport
    private val parser = PacketParser()
    private var dropped = 0
    private val replies = Executors.newSingleThreadExecutor()

    override fun write(chunk: ByteArray, withResponse: Boolean) {
        writes.add(chunk)
        for (pkt in parser.feed(chunk)) {
            if (dropped < dropFirstAcks) {
                dropped++
                continue
            }
            val ack = buildFrame(bytesOf(ackStatus), pkt.sno, RESP_TYPE_SET_ACK, FLAG_CHECKSUM or 1)
            // Notifications arrive on another thread, split in two, like a real GATT callback.
            replies.execute {
                transport.onNotify(ack.copyOfRange(0, 5))
                transport.onNotify(ack.copyOfRange(5, ack.size))
            }
        }
    }
}

class StopAndWaitTransportTest {
    private fun setup(link: FakeLink, retries: Int = 3) =
        StopAndWaitTransport(link, writeDelayMs = 0, retries = retries, retryBackoffMs = 1).also { link.transport = it }

    @Test
    fun sendsOneFrameAtATimeAndReturnsItsAck() {
        val link = FakeLink()
        val t = setup(link)
        val frames = Commands.gifProgramFrames(concat("GIF89a".toByteArray(), ByteArray(3000)), 64, 64, programId = 2, startSno = t.nextSno(), showNow = false)
        t.reserveSnos(frames)
        val acks = t.sendFrames(frames)
        assertEquals(frames.size, acks.size)
        assertTrue(acks.all { it!!.status == "ok" })
        // Every chunk fits the negotiated MTU and the frames go out in order, untouched.
        assertTrue(link.writes.all { it.size <= 180 })
        assertEquals(concat(frames).toHex(), concat(link.writes).toHex())
        // The next command does not reuse an upload sno.
        assertEquals(frames.last().u16le(6) + 1, t.nextSno())
    }

    @Test
    fun smallMtuShrinksTheChunks() {
        val link = FakeLink(mtu = 23 + 40)
        val t = setup(link)
        t.command(Commands.getDevInfoAll(t.nextSno()))
        assertTrue(link.writes.all { it.size <= 60 })
    }

    @Test
    fun retriesAfterALostAck() {
        val link = FakeLink(dropFirstAcks = 1)
        val t = setup(link)
        val r = t.sendFrames(listOf(Commands.setBrightness(9, t.nextSno())), timeoutMs = 100)
        assertEquals("ok", r.single()!!.status)
        assertEquals(2, link.writes.size) // sent twice: the first ACK never came
    }

    @Test
    fun givesUpAfterTheLastRetry() {
        val link = FakeLink(dropFirstAcks = 99)
        val t = setup(link, retries = 2)
        assertThrows(AckTimeoutException::class.java) { t.command(Commands.setPower(true, t.nextSno()), timeoutMs = 50) }
    }

    @Test
    fun aRejectedFrameStopsTheUpload() {
        val link = FakeLink(ackStatus = 3)
        val t = setup(link)
        val e = assertThrows(AckFailedException::class.java) { t.command(Commands.setPower(false, t.nextSno())) }
        assertEquals(3, e.response.errcode)
    }

    @Test
    fun refusesToSendWhenDisconnected() {
        val link = FakeLink().apply { isConnected = false }
        val t = setup(link)
        assertThrows(IllegalStateException::class.java) { t.sendFrame(Commands.setPower(true)) }
    }
}
