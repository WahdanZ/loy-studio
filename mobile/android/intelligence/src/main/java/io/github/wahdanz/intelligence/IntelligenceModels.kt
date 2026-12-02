package io.github.wahdanz.intelligence

import org.json.JSONObject

/**
 * Hardware inference backend selection for local AI engines.
 * CPU (ARM64 NEON / ONNX Runtime) is the verified baseline across all Android devices.
 * NNAPI and QNN are guarded behind explicit capability checks and opt-in selection.
 */
enum class InferenceBackend(val id: String, val label: String) {
    CPU("cpu", "CPU (ONNX Runtime)"),
    NNAPI("nnapi", "NNAPI (Experimental)"),
    QNN("qnn", "Qualcomm QNN / NPU (Future)");

    companion object {
        fun fromId(id: String?): InferenceBackend =
            entries.firstOrNull { it.id == id?.trim()?.lowercase() } ?: CPU
    }
}

/**
 * Adaptive performance profiles controlling model choice, thread count, and partial update cadence.
 * Profiles never silently swap an active model mid-session.
 */
enum class PerformanceProfile(
    val id: String,
    val label: String,
    val description: String,
    val recommendedModelId: String,
    val threads: Int,
    val partialIntervalMs: Long,
    val maxSegmentSec: Float,
) {
    EFFICIENCY(
        id = "efficiency",
        label = "Efficiency",
        description = "Smallest model, lowest battery and thermal impact",
        recommendedModelId = "whisper-tiny",
        threads = 2,
        partialIntervalMs = 1_500L,
        maxSegmentSec = 10f,
    ),
    BALANCED(
        id = "balanced",
        label = "Balanced",
        description = "Best practical accuracy and responsiveness for live captions",
        recommendedModelId = "whisper-base",
        threads = 4,
        partialIntervalMs = 1_000L,
        maxSegmentSec = 12f,
    ),
    QUALITY(
        id = "quality",
        label = "Quality",
        description = "Higher multilingual accuracy (German & Arabic), higher CPU/RAM",
        recommendedModelId = "whisper-small",
        threads = 4,
        partialIntervalMs = 1_400L,
        maxSegmentSec = 15f,
    );

    companion object {
        fun fromId(id: String?): PerformanceProfile =
            entries.firstOrNull { it.id == id?.trim()?.lowercase() } ?: BALANCED
    }
}

enum class AudioSourceType(val id: String, val label: String) {
    BUILTIN_MIC("builtin_mic", "Built-in microphone"),
    BLUETOOTH_MIC("bluetooth_mic", "Bluetooth microphone");

    companion object {
        fun fromId(id: String?): AudioSourceType =
            entries.firstOrNull { it.id == id?.trim()?.lowercase() } ?: BUILTIN_MIC
    }
}

enum class TranscriptionState(val wireName: String) {
    IDLE("stopped"),
    LOADING_MODEL("loading"),
    LISTENING("listening"),
    PAUSED("paused"),
    ERROR("error"),
}

/** Supported language choices for Live Captions. Empty code lets Whisper auto-detect per utterance. */
enum class CaptionLanguage(val code: String, val label: String, val isRtl: Boolean = false) {
    AUTO("", "Auto (EN/DE/AR)"),
    ENGLISH("en", "English"),
    GERMAN("de", "Deutsch"),
    ARABIC("ar", "العربية", isRtl = true);

    companion object {
        fun fromCode(raw: String?): CaptionLanguage {
            val clean = raw?.trim()?.lowercase()?.substringBefore('-').orEmpty()
            return entries.firstOrNull { it.code == clean } ?: AUTO
        }
    }
}

/**
 * Single transcription update emitted by LOY Intelligence and optionally synced over Desk OS.
 * Wire schema matches `type: "ai.transcription"`.
 */
data class TranscriptionEvent(
    val sessionId: String,
    val sequence: Long,
    val text: String,
    val language: String,
    val isFinal: Boolean,
    val timestampMs: Long,
    val state: String = TranscriptionState.LISTENING.wireName,
    val rtf: Float = 0f,
    val inferenceMs: Long = 0L,
    val audioDurationMs: Long = 0L,
    val backend: String = InferenceBackend.CPU.id,
    val modelId: String = "",
    val source: String = "",
) {
    fun toProtocolJson(): JSONObject = JSONObject().apply {
        put("type", PROTOCOL_TYPE)
        put("sessionId", sessionId)
        put("sequence", sequence)
        put("text", text)
        put("language", language)
        put("isFinal", isFinal)
        put("timestamp", timestampMs)
        put("state", state)
        if (rtf > 0f) put("rtf", rtf.toDouble())
        if (inferenceMs > 0L) put("inferenceMs", inferenceMs)
        if (backend.isNotEmpty()) put("backend", backend)
        if (modelId.isNotEmpty()) put("modelId", modelId)
        if (source.isNotEmpty()) put("source", source)
    }

    companion object {
        const val PROTOCOL_TYPE = "ai.transcription"

        fun fromProtocolJson(obj: JSONObject): TranscriptionEvent? {
            if (obj.optString("type") != PROTOCOL_TYPE) return null
            val sessionId = obj.optString("sessionId", "").trim()
            if (sessionId.isEmpty()) return null
            return TranscriptionEvent(
                sessionId = sessionId,
                sequence = obj.optLong("sequence", 0L),
                text = obj.optString("text", ""),
                language = obj.optString("language", ""),
                isFinal = obj.optBoolean("isFinal", false),
                timestampMs = obj.optLong("timestamp", System.currentTimeMillis()),
                state = obj.optString("state", TranscriptionState.LISTENING.wireName),
                rtf = obj.optDouble("rtf", 0.0).toFloat(),
                inferenceMs = obj.optLong("inferenceMs", 0L),
                backend = obj.optString("backend", ""),
                modelId = obj.optString("modelId", ""),
                source = obj.optString("source", ""),
            )
        }
    }
}

/** Result of decoding a single speech segment. */
data class DecodeResult(
    val text: String,
    val detectedLanguage: String,
    val inferenceMs: Long,
    val audioDurationMs: Long,
    val rtf: Float,
)

/** High-level local AI engine abstraction so future capabilities (translation, commands) share one lifecycle. */
interface LocalAIEngine {
    val engineId: String
    val activeBackend: InferenceBackend
    val isLoaded: Boolean
    fun unload()
}

/** Speech-to-text engine contract decoupled from UI, audio capture, and network sync. */
interface SpeechRecognitionEngine : LocalAIEngine {
    val loadedModelId: String?

    /** Load model weights from disk. Returns load duration in milliseconds. */
    fun load(
        modelDir: java.io.File,
        spec: ModelSpec,
        language: String,
        threads: Int,
        backend: InferenceBackend = InferenceBackend.CPU,
    ): Long

    /** Transcribe a 16 kHz mono float32 waveform in [-1.0, 1.0]. */
    fun transcribe(samples: FloatArray, sampleRate: Int = 16_000, languageOverride: String? = null): DecodeResult
}

/** Voice activity detection contract decoupled from specific VAD backends. */
interface VoiceActivityDetector {
    fun acceptWaveform(samples: FloatArray)
    fun isSpeechDetected(): Boolean
    fun hasSegment(): Boolean
    fun popSegment(): FloatArray?
    fun flush()
    fun clear()
    fun release()
}
