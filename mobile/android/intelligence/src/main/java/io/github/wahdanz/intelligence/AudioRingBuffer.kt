package io.github.wahdanz.intelligence

import java.util.concurrent.atomic.AtomicLong

/**
 * Thread-safe fixed-capacity float32 PCM ring buffer (16 kHz mono).
 * AudioRecord writes on the capture thread; the VAD/inference worker drains chunks
 * without blocking audio capture. Overflow drops oldest frames and increments [droppedSamples].
 */
class AudioRingBuffer(val capacitySamples: Int) {
    init {
        require(capacitySamples > 0) { "capacitySamples must be positive" }
    }

    private val lock = Any()
    private val buf = FloatArray(capacitySamples)
    private var readPos = 0
    private var writePos = 0
    private var count = 0
    private val dropped = AtomicLong(0L)

    val droppedSamples: Long get() = dropped.get()

    val availableSamples: Int
        get() = synchronized(lock) { count }

    fun write(samples: FloatArray, length: Int = samples.size) {
        if (length <= 0) return
        val n = minOf(length, samples.size)
        synchronized(lock) {
            var srcOffset = 0
            var toWrite = n
            if (toWrite > capacitySamples) {
                val excess = toWrite - capacitySamples
                dropped.addAndGet(excess.toLong())
                srcOffset = excess
                toWrite = capacitySamples
            }
            val free = capacitySamples - count
            if (toWrite > free) {
                val drop = toWrite - free
                readPos = (readPos + drop) % capacitySamples
                count -= drop
                dropped.addAndGet(drop.toLong())
            }
            val first = minOf(toWrite, capacitySamples - writePos)
            System.arraycopy(samples, srcOffset, buf, writePos, first)
            val second = toWrite - first
            if (second > 0) {
                System.arraycopy(samples, srcOffset + first, buf, 0, second)
            }
            writePos = (writePos + toWrite) % capacitySamples
            count += toWrite
        }
    }

    /** Drains up to [maxSamples] into a newly allocated array, or empty array if none available. */
    fun read(maxSamples: Int): FloatArray {
        if (maxSamples <= 0) return FloatArray(0)
        synchronized(lock) {
            val n = minOf(maxSamples, count)
            if (n == 0) return FloatArray(0)
            val out = FloatArray(n)
            val first = minOf(n, capacitySamples - readPos)
            System.arraycopy(buf, readPos, out, 0, first)
            val second = n - first
            if (second > 0) {
                System.arraycopy(buf, 0, out, first, second)
            }
            readPos = (readPos + n) % capacitySamples
            count -= n
            return out
        }
    }

    fun clear() {
        synchronized(lock) {
            readPos = 0
            writePos = 0
            count = 0
        }
    }

    fun resetDroppedCounter() {
        dropped.set(0L)
    }
}
