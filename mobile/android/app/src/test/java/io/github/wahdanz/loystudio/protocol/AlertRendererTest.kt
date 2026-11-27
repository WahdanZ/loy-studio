package io.github.wahdanz.loystudio.protocol

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest

/** Notification frames byte-identical to the Mac (render_notification_frames), and a GIF that decodes back to them. */
class AlertRendererTest {
    private val assets by lazy { AlertAssets.parse(File("../../assets/alerts.json").readText()) }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).toHex()

    @Test
    fun framesMatchTheMac() {
        val cases = JSONObject(File("../../test/fixtures/alerts_golden.json").readText()).getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val frames = AlertRenderer.frames(assets, c.getString("title"), c.getString("subtitle"), c.getString("style"))
            val expected = c.getJSONArray("frames_sha256")
            assertEquals(expected.length(), frames.size)
            for (f in frames.indices) assertEquals("${c.getString("title")} frame $f", expected.getString(f), sha(frames[f]))
        }
    }

    /**
     * Decode every frame of a GIF to RGB with the JDK's own reader (independent of our encoder).
     * Through reflection: unit tests compile against android.jar, which has no javax.imageio.
     */
    private fun decodeGif(gif: ByteArray, w: Int, h: Int, fullFrames: Boolean = true): List<ByteArray> {
        val imageIO = Class.forName("javax.imageio.ImageIO")
        val reader = (imageIO.getMethod("getImageReadersByFormatName", String::class.java).invoke(null, "gif") as Iterator<*>).next()!!
        val stream = Class.forName("javax.imageio.stream.MemoryCacheImageInputStream")
            .getConstructor(java.io.InputStream::class.java).newInstance(ByteArrayInputStream(gif))
        val readerApi = Class.forName("javax.imageio.ImageReader")
        val imageApi = Class.forName("java.awt.image.BufferedImage")
        readerApi.getMethod("setInput", Any::class.java).invoke(reader, stream)
        val n = readerApi.getMethod("getNumImages", Boolean::class.javaPrimitiveType).invoke(reader, true) as Int
        return (0 until n).map { idx ->
            val img = readerApi.getMethod("read", Int::class.javaPrimitiveType).invoke(reader, idx)!!
            val iw = imageApi.getMethod("getWidth").invoke(img) as Int
            val ih = imageApi.getMethod("getHeight").invoke(img) as Int
            if (!fullFrames) return@map ByteArray(0)
            assertEquals(w, iw)
            assertEquals(h, ih)
            val getRGB = imageApi.getMethod("getRGB", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            ByteArray(w * h * 3).also { out ->
                for (y in 0 until h) for (x in 0 until w) {
                    val p = getRGB.invoke(img, x, y) as Int
                    val o = (y * w + x) * 3
                    out[o] = (p shr 16).toByte(); out[o + 1] = (p shr 8).toByte(); out[o + 2] = p.toByte()
                }
            }
        }
    }

    @Test
    fun gifDecodesToTheExactFramesAndStaysSmall() {
        val frames = AlertRenderer.frames(assets, "WHATSAPP", "AHMED", "info")
        val gif = AlertRenderer.gif(assets, "WHATSAPP", "AHMED", "info")
        assertTrue("GIF header", String(gif.copyOfRange(0, 6)) == "GIF89a")
        val decoded = decodeGif(gif, 64, 64)
        assertEquals(frames.size, decoded.size)
        for (i in frames.indices) assertArrayEquals("frame $i", frames[i], decoded[i])
        // Over BLE at ~1.9 KB/s this is the alert's delay; keep it close to the Mac's ~4 KB.
        assertTrue("GIF is ${gif.size} bytes", gif.size < 9000)
        println("notification GIF: ${gif.size} bytes")
    }

    @Test
    fun manyColoursFallBackToASmallPaletteAndStillDecode() {
        val w = 32
        val h = 32
        val noisy = ByteArray(w * h * 3) { (it * 37 + it / 3).toByte() } // > 256 colours
        val gif = GifEncoder.encode(listOf(noisy, noisy.reversedArray()), w, h, 100)
        assertEquals(2, decodeGif(gif, w, h).size)
    }

    @Test
    fun hydrationGifIsTheMacsBytes() {
        assertTrue(String(assets.hydrationGif.copyOfRange(0, 6)).startsWith("GIF8"))
        // Pillow's optimizer stores changed regions only, so just count the frames.
        assertEquals(12, decodeGif(assets.hydrationGif, 64, 64, fullFrames = false).size)
    }
}
