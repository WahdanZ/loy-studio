package io.github.wahdanz.intelligence

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class IntelligenceUnitTests {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun ringBufferReadWriteAndWrapAround() {
        val rb = AudioRingBuffer(8)
        rb.write(floatArrayOf(1f, 2f, 3f, 4f, 5f))
        assertEquals(5, rb.availableSamples)
        assertEquals(0L, rb.droppedSamples)

        val first = rb.read(3)
        assertArrayEquals(floatArrayOf(1f, 2f, 3f), first, 1e-6f)
        assertEquals(2, rb.availableSamples)

        // Wrap around capacity 8: currently [4, 5], add 6 more -> exact full
        rb.write(floatArrayOf(6f, 7f, 8f, 9f, 10f, 11f))
        assertEquals(8, rb.availableSamples)
        assertEquals(0L, rb.droppedSamples)

        // Overflow by 2 -> drops 4, 5
        rb.write(floatArrayOf(12f, 13f))
        assertEquals(8, rb.availableSamples)
        assertEquals(2L, rb.droppedSamples)

        val all = rb.read(10)
        assertArrayEquals(floatArrayOf(6f, 7f, 8f, 9f, 10f, 11f, 12f, 13f), all, 1e-6f)
        assertEquals(0, rb.availableSamples)
    }

    @Test
    fun postProcessorStripsTokensAndHallucinations() {
        assertEquals("", TranscriptPostProcessor.clean("  [BLANK_AUDIO]  "))
        assertEquals("", TranscriptPostProcessor.clean("Thank you for watching."))
        assertEquals("", TranscriptPostProcessor.clean("Vielen Dank fürs Zuschauen."))
        assertEquals("", TranscriptPostProcessor.clean("اشتركوا في القناة"))
        assertEquals("Hello world", TranscriptPostProcessor.clean("<|en|>  Hello   world <|endoftext|>"))
        assertEquals("مرحبا بكم في الاستوديو", TranscriptPostProcessor.clean("  مرحبا بكم في الاستوديو  "))
        assertTrue(TranscriptPostProcessor.isRtlText("مرحبا بكم"))
        assertFalse(TranscriptPostProcessor.isRtlText("Guten Morgen LOY Studio"))
        assertTrue(TranscriptPostProcessor.isDuplicate("Hello world", "hello world"))
    }

    @Test
    fun werCalculatorHandlesEnglishGermanArabic() {
        val en = WerCalculator.compute("Hello world, this is a test.", "hello world this is a test")
        assertEquals(0.0, en.wer, 1e-6)

        val de = WerCalculator.compute("Guten Morgen und herzlich willkommen", "Guten Morgen herzlich willkommen")
        assertEquals(0.2, de.wer, 1e-6)
        assertEquals(1, de.deletions)

        // Arabic Alef & Teh Marbuta normalization
        val ar = WerCalculator.compute("أهلاً بكم في الإسكندرية الجميلة", "اهلا بكم في الاسكندريه الجميله")
        assertEquals(0.0, ar.wer, 1e-6)
    }

    @Test
    fun transcriptionEventRoundTripProtocolJson() {
        val ev = TranscriptionEvent(
            sessionId = "session-123",
            sequence = 42,
            text = "This is an example of live transcription.",
            language = "en",
            isFinal = true,
            timestampMs = 1796130000000L,
            state = "listening",
            rtf = 0.34f,
            inferenceMs = 420L,
            backend = "cpu",
            modelId = "whisper-base",
            source = "Test Phone",
        )
        val json = ev.toProtocolJson()
        assertEquals("ai.transcription", json.getString("type"))
        val parsed = TranscriptionEvent.fromProtocolJson(json)
        assertNotNull(parsed)
        assertEquals(ev.sessionId, parsed!!.sessionId)
        assertEquals(ev.sequence, parsed.sequence)
        assertEquals(ev.text, parsed.text)
        assertEquals(ev.language, parsed.language)
        assertEquals(ev.isFinal, parsed.isFinal)
        assertEquals(ev.timestampMs, parsed.timestampMs)
        assertEquals(ev.modelId, parsed.modelId)
        assertNull(TranscriptionEvent.fromProtocolJson(org.json.JSONObject().put("type", "state")))
    }

    @Test
    fun modelManagerChecksumAndDelete() {
        val root = tmp.newFolder("models")
        val mgr = ModelManager(root, freeSpaceProvider = { 10_000_000_000L })
        assertFalse(mgr.isInstalled("whisper-tiny"))

        val f = tmp.newFile("sample.bin")
        f.writeBytes("loy-intelligence".toByteArray())
        val hash = ModelManager.sha256Hex(f)
        assertTrue(ModelManager.verifyChecksum(f, hash))
        assertFalse(ModelManager.verifyChecksum(f, "0000000000000000000000000000000000000000000000000000000000000000"))

        // Simulate installed silero-vad
        val vadDir = mgr.modelDir(ModelCatalog.sileroVad).apply { mkdirs() }
        File(vadDir, "silero_vad.onnx").writeBytes(ByteArray(128) { 1 })
        mgr.refreshStates()
        assertTrue(mgr.isInstalled(ModelCatalog.SILERO_VAD_ID))
        assertTrue(mgr.delete(ModelCatalog.SILERO_VAD_ID))
        assertFalse(mgr.isInstalled(ModelCatalog.SILERO_VAD_ID))
    }

    @Test
    fun wavReaderDecodesPcm16Mono() {
        val wavFile = tmp.newFile("tone.wav")
        val samples = shortArrayOf(0, 16384, -16384, 32767)
        val dataBytes = samples.size * 2
        val bb = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray(Charsets.US_ASCII))
        bb.putInt(36 + dataBytes)
        bb.put("WAVE".toByteArray(Charsets.US_ASCII))
        bb.put("fmt ".toByteArray(Charsets.US_ASCII))
        bb.putInt(16)
        bb.putShort(1) // PCM
        bb.putShort(1) // mono
        bb.putInt(16_000)
        bb.putInt(32_000)
        bb.putShort(2)
        bb.putShort(16)
        bb.put("data".toByteArray(Charsets.US_ASCII))
        bb.putInt(dataBytes)
        for (s in samples) bb.putShort(s)
        wavFile.writeBytes(bb.array())

        val decoded = IntelligenceBenchmarkRunner.readPcm16MonoWav(wavFile)
        assertEquals(16_000, decoded.sampleRate)
        assertEquals(4, decoded.samples.size)
        assertEquals(0f, decoded.samples[0], 1e-4f)
        assertEquals(0.5f, decoded.samples[1], 1e-4f)
        assertEquals(-0.5f, decoded.samples[2], 1e-4f)
    }

    @Test
    fun floatArrayBuilderTrimsOldestBeyondMaxCapacity() {
        val b = FloatArrayBuilder(5)
        b.append(floatArrayOf(1f, 2f, 3f))
        b.append(floatArrayOf(4f, 5f, 6f, 7f))
        assertEquals(5, b.size)
        assertArrayEquals(floatArrayOf(3f, 4f, 5f, 6f, 7f), b.copyTail(5), 1e-6f)
        assertArrayEquals(floatArrayOf(6f, 7f), b.copyTail(2), 1e-6f)
    }
}
