package io.github.wahdanz.loystudio.protocol

import java.io.ByteArrayOutputStream

/**
 * Minimal animated GIF89a writer for the panel's native GIF passthrough (alerts drawn on the phone).
 * One global palette built from the frames' exact colours (alert frames use a few dozen), so pixels
 * survive unchanged; more than 256 colours fall back to a 3-3-2 palette. Infinite loop, disposal 2
 * (restore to background) like the Mac's Pillow output.
 */
object GifEncoder {
    fun encode(frames: List<ByteArray>, width: Int, height: Int, delayMs: Int): ByteArray {
        require(frames.isNotEmpty()) { "No frames" }
        frames.forEach { require(it.size == width * height * 3) { "Frame must be RGB ${width}x$height" } }

        val colors = LinkedHashMap<Int, Int>()
        outer@ for (f in frames) {
            for (i in 0 until width * height) {
                val c = rgbAt(f, i)
                if (c !in colors) {
                    if (colors.size == 256) {
                        colors.clear()
                        break@outer
                    }
                    colors[c] = colors.size
                }
            }
        }
        val exact = colors.isNotEmpty()
        val palette: IntArray = if (exact) colors.keys.toIntArray() else IntArray(256) { rgb332(it) }
        val bits = maxOf(2, 32 - Integer.numberOfLeadingZeros(maxOf(1, palette.size - 1)))
        val tableSize = 1 shl bits

        val out = ByteArrayOutputStream()
        out.write("GIF89a".toByteArray())
        le16(out, width)
        le16(out, height)
        out.write(0x80 or ((bits - 1) shl 4) or (bits - 1)) // global table, colour resolution, size
        out.write(0) // background colour index
        out.write(0) // pixel aspect
        for (i in 0 until tableSize) {
            val c = if (i < palette.size) palette[i] else 0
            out.write((c shr 16) and 0xFF)
            out.write((c shr 8) and 0xFF)
            out.write(c and 0xFF)
        }
        // NETSCAPE2.0: loop forever
        out.write(byteArrayOf(0x21, 0xFF.toByte(), 0x0B))
        out.write("NETSCAPE2.0".toByteArray())
        out.write(byteArrayOf(0x03, 0x01, 0x00, 0x00, 0x00))

        val delay = (delayMs + 5) / 10
        for (f in frames) {
            out.write(byteArrayOf(0x21, 0xF9.toByte(), 0x04, (2 shl 2).toByte())) // disposal 2, no transparency
            le16(out, delay)
            out.write(byteArrayOf(0x00, 0x00))
            out.write(0x2C)
            le16(out, 0)
            le16(out, 0)
            le16(out, width)
            le16(out, height)
            out.write(0) // no local table, not interlaced
            val indices = ByteArray(width * height) { i ->
                val c = rgbAt(f, i)
                (if (exact) colors[c]!! else nearest332(c)).toByte()
            }
            out.write(bits)
            writeSubBlocks(out, lzw(indices, bits))
        }
        out.write(0x3B)
        return out.toByteArray()
    }

    private fun rgbAt(f: ByteArray, i: Int) =
        ((f[i * 3].toInt() and 0xFF) shl 16) or ((f[i * 3 + 1].toInt() and 0xFF) shl 8) or (f[i * 3 + 2].toInt() and 0xFF)

    private fun rgb332(i: Int): Int {
        val r = (i shr 5) and 7
        val g = (i shr 2) and 7
        val b = i and 3
        return ((r * 255 / 7) shl 16) or ((g * 255 / 7) shl 8) or (b * 255 / 3)
    }

    private fun nearest332(c: Int): Int =
        ((((c shr 16) and 0xFF) * 7 + 127) / 255 shl 5) or ((((c shr 8) and 0xFF) * 7 + 127) / 255 shl 2) or (((c and 0xFF) * 3 + 127) / 255)

    private fun le16(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v shr 8) and 0xFF)
    }

    private fun writeSubBlocks(out: ByteArrayOutputStream, data: ByteArray) {
        var i = 0
        while (i < data.size) {
            val n = minOf(255, data.size - i)
            out.write(n)
            out.write(data, i, n)
            i += n
        }
        out.write(0)
    }

    /** Variable-width LZW as GIF requires (codes up to 12 bits, clear when the table is full). */
    private fun lzw(indices: ByteArray, minCodeSize: Int): ByteArray {
        val clear = 1 shl minCodeSize
        val eoi = clear + 1
        val out = ByteArrayOutputStream()
        var bitBuf = 0L
        var bitCount = 0
        var codeSize = minCodeSize + 1
        fun emit(code: Int) {
            bitBuf = bitBuf or (code.toLong() shl bitCount)
            bitCount += codeSize
            while (bitCount >= 8) {
                out.write((bitBuf and 0xFF).toInt())
                bitBuf = bitBuf shr 8
                bitCount -= 8
            }
        }

        val table = HashMap<Int, Int>() // (prefix << 8 | byte) -> code
        var next = eoi + 1
        emit(clear)
        var prefix = indices[0].toInt() and 0xFF
        for (k in 1 until indices.size) {
            val c = indices[k].toInt() and 0xFF
            val key = (prefix shl 8) or c
            val found = table[key]
            if (found != null) {
                prefix = found
                continue
            }
            emit(prefix)
            if (next < 4096) {
                // The decoder adds its entries one code later than we do, so grow when the code we
                // are about to add no longer fits the current width (classic GIF LZW timing).
                if (next == (1 shl codeSize) && codeSize < 12) codeSize++
                table[key] = next
                next++
            } else {
                emit(clear)
                table.clear()
                next = eoi + 1
                codeSize = minCodeSize + 1
            }
            prefix = c
        }
        emit(prefix)
        if (next == (1 shl codeSize) && codeSize < 12) codeSize++ // the decoder grows after that last code too
        emit(eoi)
        if (bitCount > 0) out.write((bitBuf and 0xFF).toInt())
        return out.toByteArray()
    }
}
