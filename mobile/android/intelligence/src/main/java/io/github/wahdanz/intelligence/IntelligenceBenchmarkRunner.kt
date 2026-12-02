package io.github.wahdanz.intelligence

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class BenchmarkSample(
    val id: String,
    val language: String,
    val wavFile: File,
    val referenceText: String = "",
)

data class BenchmarkSampleResult(
    val id: String,
    val language: String,
    val detectedLanguage: String,
    val audioDurationMs: Long,
    val inferenceMs: Long,
    val rtf: Float,
    val hypothesis: String,
    val reference: String,
    val wer: Double?,
    val pssRamMb: Int,
    val thermalLabel: String,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("language", language)
        put("detectedLanguage", detectedLanguage)
        put("audioDurationMs", audioDurationMs)
        put("inferenceMs", inferenceMs)
        put("rtf", rtf.toDouble())
        put("hypothesis", hypothesis)
        if (reference.isNotEmpty()) put("reference", reference)
        if (wer != null) put("wer", wer)
        put("pssRamMb", pssRamMb)
        put("thermal", thermalLabel)
    }
}

data class BenchmarkReport(
    val timestampMs: Long,
    val deviceModel: String,
    val socModel: String,
    val androidVersion: String,
    val totalRamMb: Long,
    val modelId: String,
    val backend: String,
    val threads: Int,
    val modelLoadMs: Long,
    val peakPssRamMb: Int,
    val baselineBatteryPct: Int,
    val endBatteryPct: Int,
    val startTempC: Float,
    val endTempC: Float,
    val endThermalLabel: String,
    val avgRtf: Float,
    val samples: List<BenchmarkSampleResult>,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("timestampMs", timestampMs)
        put("deviceModel", deviceModel)
        put("socModel", socModel)
        put("androidVersion", androidVersion)
        put("totalRamMb", totalRamMb)
        put("modelId", modelId)
        put("backend", backend)
        put("threads", threads)
        put("modelLoadMs", modelLoadMs)
        put("peakPssRamMb", peakPssRamMb)
        put("baselineBatteryPct", baselineBatteryPct)
        put("endBatteryPct", endBatteryPct)
        put("startTempC", startTempC.toDouble())
        put("endTempC", endTempC.toDouble())
        put("endThermal", endThermalLabel)
        put("avgRtf", avgRtf.toDouble())
        put("samples", JSONArray().apply { samples.forEach { put(it.toJson()) } })
    }
}

/**
 * Reproducible on-device AI benchmark harness.
 * Reads 16 kHz mono 16-bit PCM WAV fixtures, runs [SpeechRecognitionEngine], captures
 * real load time, inference time, RTF, PSS RAM, thermal status, battery temp/level, and WER.
 */
class IntelligenceBenchmarkRunner(
    private val context: Context,
    private val modelManager: ModelManager = ModelManager(File(context.filesDir, "intelligence/models")),
    private val resourceMonitor: AIResourceMonitor = AIResourceMonitor(context),
) {
    fun run(
        modelId: String,
        samples: List<BenchmarkSample>,
        threads: Int = 4,
        backend: InferenceBackend = InferenceBackend.CPU,
        iterations: Int = 1,
    ): BenchmarkReport {
        val spec = ModelCatalog.byId(modelId)
            ?: throw IllegalArgumentException("Unknown model: $modelId")
        require(modelManager.isInstalled(spec.id)) { "Model ${spec.id} is not installed" }

        val caps = DeviceCapabilityDetector.detect(context)
        val startRes = resourceMonitor.sample()
        val engine = SherpaWhisperEngine()
        var peakPss = startRes.pssRamMb

        try {
            val loadMs = engine.load(
                modelDir = modelManager.modelDir(spec),
                spec = spec,
                language = "",
                threads = threads,
                backend = backend,
            )
            peakPss = maxOf(peakPss, resourceMonitor.sample().pssRamMb)

            val results = mutableListOf<BenchmarkSampleResult>()
            repeat(iterations.coerceAtLeast(1)) { iter ->
                for (sample in samples) {
                    val wav = readPcm16MonoWav(sample.wavFile)
                    val decoded = engine.transcribe(wav.samples, wav.sampleRate, sample.language.ifBlank { null })
                    val snap = resourceMonitor.sample()
                    peakPss = maxOf(peakPss, snap.pssRamMb)
                    val werVal = if (sample.referenceText.isNotBlank()) {
                        WerCalculator.compute(sample.referenceText, decoded.text).wer
                    } else {
                        null
                    }
                    results += BenchmarkSampleResult(
                        id = if (iterations > 1) "${sample.id}#${iter + 1}" else sample.id,
                        language = sample.language,
                        detectedLanguage = decoded.detectedLanguage,
                        audioDurationMs = decoded.audioDurationMs,
                        inferenceMs = decoded.inferenceMs,
                        rtf = decoded.rtf,
                        hypothesis = decoded.text,
                        reference = sample.referenceText,
                        wer = werVal,
                        pssRamMb = snap.pssRamMb,
                        thermalLabel = snap.thermalLabel,
                    )
                }
            }

            val endRes = resourceMonitor.sample()
            val avgRtf = if (results.isEmpty()) 0f else results.map { it.rtf }.average().toFloat()

            val report = BenchmarkReport(
                timestampMs = System.currentTimeMillis(),
                deviceModel = caps.model,
                socModel = caps.socModel,
                androidVersion = caps.androidVersion,
                totalRamMb = caps.totalRamMb,
                modelId = spec.id,
                backend = engine.activeBackend.id,
                threads = threads,
                modelLoadMs = loadMs,
                peakPssRamMb = peakPss,
                baselineBatteryPct = startRes.batteryPercent,
                endBatteryPct = endRes.batteryPercent,
                startTempC = startRes.batteryTempC,
                endTempC = endRes.batteryTempC,
                endThermalLabel = endRes.thermalLabel,
                avgRtf = avgRtf,
                samples = results,
            )

            val outDir = File(context.filesDir, "intelligence/benchmarks").apply { mkdirs() }
            File(outDir, "bench_${spec.id}_${report.timestampMs}.json")
                .writeText(report.toJson().toString(2), Charsets.UTF_8)
            return report
        } finally {
            engine.unload()
        }
    }

    data class WavData(val sampleRate: Int, val samples: FloatArray)

    companion object {
        /** Minimal, zero-dependency RIFF/WAVE PCM16 mono reader. */
        fun readPcm16MonoWav(file: File): WavData {
            val bytes = file.readBytes()
            require(bytes.size >= 44) { "WAV file too short: ${file.name}" }
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF") { "Not a RIFF file" }
            require(String(bytes, 8, 4, Charsets.US_ASCII) == "WAVE") { "Not a WAVE file" }

            var pos = 12
            var sampleRate = 16_000
            var channels = 1
            var bitsPerSample = 16
            var dataStart = -1
            var dataLen = 0

            while (pos + 8 <= bytes.size) {
                val chunkId = String(bytes, pos, 4, Charsets.US_ASCII)
                val chunkSize = bb.getInt(pos + 4)
                val bodyStart = pos + 8
                if (chunkId == "fmt " && bodyStart + 16 <= bytes.size) {
                    channels = bb.getShort(bodyStart + 2).toInt()
                    sampleRate = bb.getInt(bodyStart + 4)
                    bitsPerSample = bb.getShort(bodyStart + 14).toInt()
                } else if (chunkId == "data") {
                    dataStart = bodyStart
                    dataLen = minOf(chunkSize, bytes.size - bodyStart)
                    break
                }
                pos = bodyStart + chunkSize + (chunkSize and 1)
            }

            require(dataStart >= 0 && dataLen > 0) { "Missing data chunk in ${file.name}" }
            require(bitsPerSample == 16) { "Expected 16-bit PCM WAV, got $bitsPerSample-bit" }

            val frameCount = dataLen / (2 * channels)
            val floats = FloatArray(frameCount)
            var idx = dataStart
            for (i in 0 until frameCount) {
                var sum = 0f
                for (c in 0 until channels) {
                    val s = bb.getShort(idx)
                    sum += s / 32768.0f
                    idx += 2
                }
                floats[i] = sum / channels
            }
            return WavData(sampleRate, floats)
        }
    }
}
