package io.github.wahdanz.intelligence

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Physical-device benchmark runner executed via `adb shell am instrument` on an Android test device.
 * Expects models in `/data/local/tmp/loy_bench/models/<modelId>` (copied into app filesDir if present)
 * and 16 kHz mono PCM16 WAV fixtures in `/data/local/tmp/loy_bench/audio/`.
 */
@RunWith(AndroidJUnit4::class)
class OnDeviceBenchmarkTest {
    @Test
    fun runMultilingualBenchmark() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val args = InstrumentationRegistry.getArguments()
        val modelIdsArg = args.getString("models") ?: "whisper-tiny,whisper-base"
        val threads = (args.getString("threads") ?: "4").toIntOrNull() ?: 4
        val iterations = (args.getString("iterations") ?: "1").toIntOrNull() ?: 1

        val stageRoot = File("/data/local/tmp/loy_bench")
        val modelsRoot = File(ctx.filesDir, "intelligence/models").apply { mkdirs() }
        val audioDir = File(ctx.filesDir, "intelligence/bench_audio").apply { mkdirs() }

        // Copy staged models/audio if placed in /data/local/tmp/loy_bench
        val stagedModels = File(stageRoot, "models")
        if (stagedModels.isDirectory) {
            stagedModels.listFiles()?.forEach { srcDir ->
                if (srcDir.isDirectory) {
                    val dstDir = File(modelsRoot, srcDir.name).apply { mkdirs() }
                    srcDir.listFiles()?.forEach { f ->
                        val dst = File(dstDir, f.name)
                        if (!dst.exists() || dst.length() != f.length()) {
                            f.copyTo(dst, overwrite = true)
                        }
                    }
                }
            }
        }
        val stagedAudio = File(stageRoot, "audio")
        if (stagedAudio.isDirectory) {
            stagedAudio.listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".wav")) {
                    f.copyTo(File(audioDir, f.name), overwrite = true)
                }
            }
        }

        val samples = buildList {
            val specs = listOf(
                Triple("en_sample.wav", "en", "Hello everyone, welcome to LOY Studio. This is a live on-device transcription test running completely offline."),
                Triple("de_sample.wav", "de", "Guten Tag und herzlich willkommen bei LOY Studio. Dies ist ein lokaler Spracherkennungstest ohne Cloud."),
                Triple("ar_sample.wav", "ar", "أهلاً بكم في استوديو لوي. هذا اختبار للتعرف على الكلام محلياً بدون إنترنت."),
            )
            for ((fileName, lang, ref) in specs) {
                val f = File(audioDir, fileName)
                if (f.isFile) add(BenchmarkSample(fileName.removeSuffix(".wav"), lang, f, ref))
            }
        }
        assertTrue("No benchmark WAV fixtures found in ${audioDir.absolutePath}", samples.isNotEmpty())

        val manager = ModelManager(modelsRoot)
        val runner = IntelligenceBenchmarkRunner(ctx, manager)
        val summary = StringBuilder()

        for (modelId in modelIdsArg.split(",").map { it.trim() }.filter { it.isNotEmpty() }) {
            if (!manager.isInstalled(modelId)) {
                Log.w("LoyBench", "Skipping $modelId (not installed)")
                continue
            }
            val report = runner.run(
                modelId = modelId,
                samples = samples,
                threads = threads,
                backend = InferenceBackend.CPU,
                iterations = iterations,
            )
            val jsonStr = report.toJson().toString(2)
            File(ctx.filesDir, "intelligence/benchmarks/latest_${modelId}.json").writeText(jsonStr)
            Log.i("LoyBench", "=== REPORT $modelId ===\n$jsonStr")
            summary.appendLine("$modelId: load=${report.modelLoadMs}ms avgRtf=${"%.3f".format(report.avgRtf)} peakPss=${report.peakPssRamMb}MB thermal=${report.endThermalLabel}")
        }
        Log.i("LoyBench", "SUMMARY:\n$summary")
    }
}
