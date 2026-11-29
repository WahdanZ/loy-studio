package io.github.wahdanz.loystudio.protocol

import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** The radio side of the transport: one GATT write to FFF2. Blocking; throws on failure. */
interface BleLink {
    val isConnected: Boolean

    /** Negotiated ATT MTU, or null if unknown (then 180-byte chunks are used). */
    val mtu: Int?

    fun write(chunk: ByteArray, withResponse: Boolean)
}

class AckTimeoutException(val sno: Int) : Exception("Timed out waiting for ACK on sno=$sno")

class AckFailedException(val response: Response) :
    Exception("Display rejected sno=${response.sno} (errcode ${response.errcode})")

/**
 * Stop-and-wait sender (port of BleTransport in transport.js / transport.py):
 * one frame in flight, wait for its ACK by sno, retry on timeout. swnd is always 1 (CLAUDE.md #2).
 *
 * Feed every FFF1 notification to [onNotify]. Not thread-safe for concurrent senders: callers hold
 * the display session (DisplayService) while sending.
 */
class StopAndWaitTransport(
    private val link: BleLink,
    private val writeDelayMs: Long = 15,
    private val writeWithResponse: Boolean = false,
    private val retries: Int = 3,
    private val retryBackoffMs: Long = 150,
    firstSno: Int = 30000,
) {
    private val parser = PacketParser()
    private val pending = ConcurrentHashMap<Int, CompletableFuture<Response>>()
    private var sno = firstSno

    /** Called with responses nobody is waiting for (late ACKs, RESP_TYPE_UPLOAD events). */
    @Volatile
    var onUnsolicited: ((Response) -> Unit)? = null

    val chunkSize: Int
        get() {
            val mtu = link.mtu
            return if (mtu != null && mtu > 23) minOf(DEFAULT_BLE_CHUNK_SIZE, maxOf(20, mtu - 3)) else DEFAULT_BLE_CHUNK_SIZE
        }

    @Synchronized
    fun nextSno(): Int {
        val v = sno
        sno = (sno % 65535) + 1
        return v
    }

    /** Reserve the snos a multi-frame builder used, so the next command never reuses one. */
    @Synchronized
    fun reserveSnos(frames: List<ByteArray>) {
        if (frames.isEmpty()) return
        val last = frames.last().u16le(6)
        sno = (last % 65535) + 1
    }

    fun onNotify(data: ByteArray) {
        val packets = synchronized(parser) { parser.feed(data) }
        for (pkt in packets) {
            val resp = decodeResponse(pkt)
            val waiter = pending.remove(pkt.sno)
            if (waiter != null) waiter.complete(resp) else onUnsolicited?.invoke(resp)
        }
    }

    fun reset() {
        synchronized(parser) { parser.reset() }
        failPending(IllegalStateException("Transport reset"))
    }

    fun failPending(err: Throwable) {
        val waiters = pending.values.toList()
        pending.clear()
        waiters.forEach { it.completeExceptionally(err) }
    }

    /** Send one frame; returns its decoded ACK (null if the frame does not ask for one). */
    fun sendFrame(frame: ByteArray, waitAck: Boolean = true, timeoutMs: Long = 5000): Response? {
        check(link.isConnected) { "Not connected to BLE display" }
        val frameSno = frame.u16le(6)
        val expectsAck = waitAck && (frame.u8(8) and FLAG_ACK_REQUIRED) != 0
        val future = if (expectsAck) CompletableFuture<Response>().also { pending[frameSno] = it } else null
        try {
            val chunks = splitBleWrites(frame, chunkSize)
            for ((i, chunk) in chunks.withIndex()) {
                link.write(chunk, writeWithResponse)
                if (i + 1 < chunks.size && writeDelayMs > 0) Thread.sleep(writeDelayMs)
            }
        } catch (e: Exception) {
            pending.remove(frameSno)
            throw e
        }
        if (future == null) return null
        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            pending.remove(frameSno)
            throw AckTimeoutException(frameSno)
        } catch (e: java.util.concurrent.ExecutionException) {
            throw (e.cause ?: e)
        }
    }

    private fun sendWithRetry(frame: ByteArray, timeoutMs: Long): Response? {
        var last: Exception? = null
        for (attempt in 1..retries) {
            try {
                return sendFrame(frame, true, timeoutMs)
            } catch (e: Exception) {
                last = e
                if (!link.isConnected) break // a dropped link will not come back by retrying the write
                if (attempt < retries) Thread.sleep(retryBackoffMs * attempt)
            }
        }
        throw last!!
    }

    /** Send frames stop-and-wait; throws if any ACK reports failure. */
    fun sendFrames(frames: List<ByteArray>, timeoutMs: Long = 5000): List<Response?> =
        frames.map { f ->
            val resp = sendWithRetry(f, timeoutMs)
            if (resp != null && resp.status == "failed") throw AckFailedException(resp)
            resp
        }

    /** One command with retries; throws if the display rejects it. */
    fun command(frame: ByteArray, timeoutMs: Long = 5000): Response? = sendFrames(listOf(frame), timeoutMs).first()
}
