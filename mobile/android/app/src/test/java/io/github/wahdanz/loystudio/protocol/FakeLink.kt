package io.github.wahdanz.loystudio.protocol

import java.util.concurrent.Executors

/** Fake radio: records writes and answers each complete frame with a SET ACK, like MockTransport. */
internal class FakeLink(
    override var mtu: Int? = 247,
    private val ackStatus: Int = 0,
    private val dropFirstAcks: Int = 0,
) : BleLink {
    override var isConnected = true
    val writes = ArrayList<ByteArray>()
    /** Every complete frame the panel received, in order. */
    val frames = ArrayList<Packet>()
    lateinit var transport: StopAndWaitTransport
    private val parser = PacketParser()
    private var dropped = 0
    private val replies = Executors.newSingleThreadExecutor()

    override fun write(chunk: ByteArray, withResponse: Boolean) {
        writes.add(chunk)
        for (pkt in parser.feed(chunk)) {
            frames.add(pkt)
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

