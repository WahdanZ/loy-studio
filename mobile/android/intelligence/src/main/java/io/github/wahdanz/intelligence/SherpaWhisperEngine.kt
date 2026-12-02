package io.github.wahdanz.intelligence

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineOmnilingualAsrCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File

/**
 * Native C++ ONNX Runtime ASR engine powered by Sherpa-ONNX v2.0.3.
 * Supports Whisper INT8, NVIDIA Parakeet TDT v3 (NeMo Transducer), and Meta Omnilingual 300M CTC
 * through one unified offline engine interface.
 */
class SherpaWhisperEngine : SpeechRecognitionEngine {
    override val engineId: String = "sherpa-onnx"

    @Volatile
    private var recognizer: OfflineRecognizer? = null

    @Volatile
    private var _activeBackend: InferenceBackend = InferenceBackend.CPU
    override val activeBackend: InferenceBackend get() = _activeBackend

    @Volatile
    private var _loadedModelId: String? = null
    override val loadedModelId: String? get() = _loadedModelId

    override val isLoaded: Boolean get() = recognizer != null

    private var loadedLanguage: String = ""

    @Synchronized
    override fun load(
        modelDir: File,
        spec: ModelSpec,
        language: String,
        threads: Int,
        backend: InferenceBackend,
    ): Long {
        unload()
        val startNs = System.nanoTime()
        val requestedProvider = when (backend) {
            InferenceBackend.NNAPI -> "nnapi"
            InferenceBackend.QNN -> "cpu"
            InferenceBackend.CPU -> "cpu"
        }

        var usedBackend = if (requestedProvider == "nnapi") InferenceBackend.NNAPI else InferenceBackend.CPU
        val rec = try {
            createRecognizer(modelDir, spec, language, threads, requestedProvider)
        } catch (e: Exception) {
            if (requestedProvider != "cpu") {
                usedBackend = InferenceBackend.CPU
                createRecognizer(modelDir, spec, language, threads, "cpu")
            } else {
                throw e
            }
        }

        recognizer = rec
        _activeBackend = usedBackend
        _loadedModelId = spec.id
        loadedLanguage = language
        return (System.nanoTime() - startNs) / 1_000_000L
    }

    private fun createRecognizer(
        modelDir: File,
        spec: ModelSpec,
        language: String,
        threads: Int,
        provider: String,
    ): OfflineRecognizer {
        val tokens = File(modelDir, spec.tokensFile)
        require(tokens.isFile) { "Tokens file missing for ${spec.id} in ${modelDir.absolutePath}" }
        val clampedThreads = threads.coerceIn(1, 8)

        val modelCfg = when (spec.kind) {
            ModelKind.NEMO_TRANSDUCER -> {
                val encoder = File(modelDir, spec.encoderFile)
                val decoder = File(modelDir, spec.decoderFile)
                val joiner = File(modelDir, spec.joinerFile)
                require(encoder.isFile && decoder.isFile && joiner.isFile) {
                    "Parakeet files missing for ${spec.id}"
                }
                OfflineModelConfig(
                    transducer = OfflineTransducerModelConfig(
                        encoder = encoder.absolutePath,
                        decoder = decoder.absolutePath,
                        joiner = joiner.absolutePath,
                    ),
                    tokens = tokens.absolutePath,
                    numThreads = clampedThreads,
                    debug = false,
                    provider = provider,
                    modelType = "nemo_transducer",
                )
            }
            ModelKind.OMNILINGUAL_CTC -> {
                val modelFile = File(modelDir, spec.singleModelFile)
                require(modelFile.isFile) { "Omnilingual model file missing for ${spec.id}" }
                OfflineModelConfig(
                    omnilingual = OfflineOmnilingualAsrCtcModelConfig(
                        model = modelFile.absolutePath,
                    ),
                    tokens = tokens.absolutePath,
                    numThreads = clampedThreads,
                    debug = false,
                    provider = provider,
                )
            }
            else -> {
                val encoder = File(modelDir, spec.encoderFile)
                val decoder = File(modelDir, spec.decoderFile)
                require(encoder.isFile && decoder.isFile) {
                    "Whisper files missing for ${spec.id}"
                }
                OfflineModelConfig(
                    whisper = OfflineWhisperModelConfig(
                        encoder = encoder.absolutePath,
                        decoder = decoder.absolutePath,
                        language = language,
                        task = "transcribe",
                        tailPaddings = -1,
                    ),
                    tokens = tokens.absolutePath,
                    numThreads = clampedThreads,
                    debug = false,
                    provider = provider,
                )
            }
        }
        val recCfg = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = 16_000, featureDim = 80),
            modelConfig = modelCfg,
            decodingMethod = "greedy_search",
        )
        return OfflineRecognizer(assetManager = null, config = recCfg)
    }

    @Synchronized
    override fun transcribe(samples: FloatArray, sampleRate: Int, languageOverride: String?): DecodeResult {
        val rec = recognizer ?: throw IllegalStateException("Whisper engine is not loaded")
        val audioMs = ((samples.size.toDouble() / sampleRate.toDouble()) * 1000.0).toLong().coerceAtLeast(1L)
        if (samples.isEmpty()) {
            return DecodeResult("", loadedLanguage, 0L, 0L, 0f)
        }

        val startNs = System.nanoTime()
        val stream = rec.createStream()
        return try {
            stream.acceptWaveform(samples, sampleRate)
            rec.decode(stream)
            val rawResult = rec.getResult(stream)
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            val cleaned = TranscriptPostProcessor.clean(rawResult.text)
            val lang = rawResult.lang.ifBlank { languageOverride ?: loadedLanguage }
            val rtf = elapsedMs.toFloat() / audioMs.toFloat()
            DecodeResult(
                text = cleaned,
                detectedLanguage = lang,
                inferenceMs = elapsedMs,
                audioDurationMs = audioMs,
                rtf = rtf,
            )
        } finally {
            stream.release()
        }
    }

    @Synchronized
    override fun unload() {
        val prev = recognizer
        recognizer = null
        _loadedModelId = null
        runCatching { prev?.release() }
    }
}

/**
 * Silero VAD v5 wrapper backed by Sherpa-ONNX C++ runtime.
 * Operates on 512-sample (32 ms) windows at 16 kHz.
 */
class SherpaSileroVad(
    vadModelFile: File,
    threshold: Float = 0.45f,
    minSilenceDuration: Float = 0.45f,
    minSpeechDuration: Float = 0.25f,
    maxSpeechDuration: Float = 12.0f,
    threads: Int = 1,
) : VoiceActivityDetector {
    private val vad: Vad

    init {
        require(vadModelFile.isFile) { "Silero VAD model missing: ${vadModelFile.absolutePath}" }
        val cfg = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = vadModelFile.absolutePath,
                threshold = threshold,
                minSilenceDuration = minSilenceDuration,
                minSpeechDuration = minSpeechDuration,
                windowSize = 512,
                maxSpeechDuration = maxSpeechDuration,
            ),
            sampleRate = 16_000,
            numThreads = threads,
            provider = "cpu",
            debug = false,
        )
        vad = Vad(assetManager = null, config = cfg)
    }

    override fun acceptWaveform(samples: FloatArray) = vad.acceptWaveform(samples)
    override fun isSpeechDetected(): Boolean = vad.isSpeechDetected()
    override fun hasSegment(): Boolean = !vad.empty()
    override fun popSegment(): FloatArray? {
        if (vad.empty()) return null
        val seg = vad.front()
        vad.pop()
        return seg.samples
    }
    override fun flush() = vad.flush()
    override fun clear() = vad.clear()
    override fun release() = vad.release()
}
