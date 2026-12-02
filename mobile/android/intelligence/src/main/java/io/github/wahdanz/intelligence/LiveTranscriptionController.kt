package io.github.wahdanz.intelligence

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class CaptionEntry(
    val sequence: Long,
    val text: String,
    val language: String,
    val timestampMs: Long,
    val rtf: Float = 0f,
    val inferenceMs: Long = 0L,
)

data class LiveCaptionsSnapshot(
    val state: TranscriptionState = TranscriptionState.IDLE,
    val sessionId: String = "",
    val activeModelId: String = ModelCatalog.DEFAULT_ASR_MODEL_ID,
    val activeBackend: InferenceBackend = InferenceBackend.CPU,
    val profile: PerformanceProfile = PerformanceProfile.BALANCED,
    val language: CaptionLanguage = CaptionLanguage.AUTO,
    val audioSource: AudioSourceType = AudioSourceType.BUILTIN_MIC,
    val partialText: String = "",
    val entries: List<CaptionEntry> = emptyList(),
    val audioLevel: Float = 0f,
    val isSpeechActive: Boolean = false,
    val lastRtf: Float = 0f,
    val lastInferenceMs: Long = 0L,
    val modelLoadMs: Long = 0L,
    val droppedSamples: Long = 0L,
    val resource: ResourceSnapshot? = null,
    val error: String? = null,
    val startedAtMs: Long = 0L,
)

/**
 * Reusable LOY Intelligence live transcription pipeline:
 *   AudioCaptureService (AudioRecord, 16 kHz mono)
 *     -> AudioRingBuffer (lock-protected)
 *     -> VoiceActivityDetector (Silero VAD, 512-sample frames)
 *     -> SpeechRecognitionEngine (Sherpa-ONNX Whisper INT8)
 *     -> Partial & Final TranscriptionEvents
 *
 * Privacy invariants:
 * - Zero raw audio is ever persisted to disk.
 * - Zero transcript text is written to system debug logs.
 * - No automatic cloud fallback.
 */
class LiveTranscriptionController(
    private val context: Context,
    val modelManager: ModelManager = ModelManager(File(context.filesDir, "intelligence/models")),
    private val engineFactory: () -> SpeechRecognitionEngine = { SherpaWhisperEngine() },
    private val vadFactory: (File, Float) -> VoiceActivityDetector = { file, maxSec ->
        SherpaSileroVad(vadModelFile = file, maxSpeechDuration = maxSec)
    },
    private val resourceMonitor: AIResourceMonitor = AIResourceMonitor(context),
) {
    private val inferenceDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "loy-ai-inference").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + inferenceDispatcher)

    private val ringBuffer = AudioRingBuffer(AudioCaptureService.SAMPLE_RATE * 20)
    private val audioCapture = AudioCaptureService(
        context = context,
        ringBuffer = ringBuffer,
        onAudioLevel = { lvl -> _snapshot.value = _snapshot.value.copy(audioLevel = lvl) },
        onError = { msg -> handleRuntimeError(msg) },
    )

    private var engine: SpeechRecognitionEngine? = null
    private var vad: VoiceActivityDetector? = null
    private var workerJob: Job? = null
    private val paused = AtomicBoolean(false)
    private val sequenceGen = AtomicLong(0L)
    private var lastFinalText: String? = null

    private val _snapshot = MutableStateFlow(LiveCaptionsSnapshot())
    val snapshot: StateFlow<LiveCaptionsSnapshot> = _snapshot

    private val _events = MutableSharedFlow<TranscriptionEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<TranscriptionEvent> = _events

    fun hasMicPermission(): Boolean = audioCapture.hasMicPermission()
    fun hasBluetoothMic(): Boolean = audioCapture.hasBluetoothMic()

    fun start(
        modelId: String = _snapshot.value.activeModelId,
        language: CaptionLanguage = _snapshot.value.language,
        profile: PerformanceProfile = _snapshot.value.profile,
        backend: InferenceBackend = _snapshot.value.activeBackend,
        audioSource: AudioSourceType = _snapshot.value.audioSource,
        deviceName: String = "",
        useForegroundService: Boolean = true,
    ): Boolean {
        if (_snapshot.value.state == TranscriptionState.LISTENING ||
            _snapshot.value.state == TranscriptionState.LOADING_MODEL
        ) {
            return true
        }
        if (!audioCapture.hasMicPermission()) {
            _snapshot.value = _snapshot.value.copy(
                state = TranscriptionState.ERROR,
                error = "Microphone permission is required to start Live Captions.",
            )
            return false
        }

        val asrSpec = ModelCatalog.byId(modelId) ?: ModelCatalog.whisperBase
        if (!modelManager.isInstalled(asrSpec.id) || !modelManager.isInstalled(ModelCatalog.SILERO_VAD_ID)) {
            _snapshot.value = _snapshot.value.copy(
                state = TranscriptionState.ERROR,
                error = "${asrSpec.name} is not installed yet. Download it in Model Manager.",
            )
            return false
        }

        val sessionId = "loy-${UUID.randomUUID().toString().take(8)}"
        sequenceGen.set(0L)
        lastFinalText = null
        paused.set(false)

        _snapshot.value = _snapshot.value.copy(
            state = TranscriptionState.LOADING_MODEL,
            sessionId = sessionId,
            activeModelId = asrSpec.id,
            activeBackend = backend,
            profile = profile,
            language = language,
            audioSource = audioSource,
            partialText = "",
            error = null,
            startedAtMs = System.currentTimeMillis(),
        )

        if (useForegroundService) {
            LiveCaptionsForegroundService.start(context, asrSpec.name)
        }

        workerJob?.cancel()
        workerJob = scope.launch {
            try {
                val eng = engine ?: engineFactory().also { engine = it }
                val loadMs = if (!eng.isLoaded || eng.loadedModelId != asrSpec.id || eng.activeBackend != backend) {
                    eng.load(
                        modelDir = modelManager.modelDir(asrSpec),
                        spec = asrSpec,
                        language = language.code,
                        threads = profile.threads,
                        backend = backend,
                    )
                } else {
                    _snapshot.value.modelLoadMs
                }

                vad?.release()
                val vadFile = File(modelManager.modelDir(ModelCatalog.sileroVad), ModelCatalog.sileroVad.singleModelFile)
                val activeVad = vadFactory(vadFile, profile.maxSegmentSec)
                vad = activeVad

                if (!audioCapture.start(audioSource)) {
                    LiveCaptionsForegroundService.stop(context)
                    return@launch
                }

                val res = resourceMonitor.sample()
                _snapshot.value = _snapshot.value.copy(
                    state = TranscriptionState.LISTENING,
                    activeBackend = eng.activeBackend,
                    modelLoadMs = loadMs,
                    resource = res,
                    error = null,
                )
                emitLifecycleEvent(sessionId, TranscriptionState.LISTENING, language.code, eng.activeBackend.id, asrSpec.id, deviceName)

                runInferenceLoop(
                    sessionId = sessionId,
                    eng = eng,
                    activeVad = activeVad,
                    asrSpec = asrSpec,
                    language = language,
                    profile = profile,
                    deviceName = deviceName,
                )
            } catch (e: Exception) {
                handleRuntimeError("Local AI error: ${e.message ?: "unexpected failure"}")
            }
        }
        return true
    }

    fun pause() {
        if (_snapshot.value.state != TranscriptionState.LISTENING) return
        paused.set(true)
        audioCapture.stop()
        ringBuffer.clear()
        val cur = _snapshot.value
        _snapshot.value = cur.copy(state = TranscriptionState.PAUSED, partialText = "", isSpeechActive = false, audioLevel = 0f)
        emitLifecycleEvent(cur.sessionId, TranscriptionState.PAUSED, cur.language.code, cur.activeBackend.id, cur.activeModelId, "")
    }

    fun resume() {
        val cur = _snapshot.value
        if (cur.state != TranscriptionState.PAUSED) return
        paused.set(false)
        if (!audioCapture.start(cur.audioSource)) return
        _snapshot.value = cur.copy(state = TranscriptionState.LISTENING, error = null)
        emitLifecycleEvent(cur.sessionId, TranscriptionState.LISTENING, cur.language.code, cur.activeBackend.id, cur.activeModelId, "")
    }

    fun stop() {
        paused.set(false)
        audioCapture.stop()
        workerJob?.cancel()
        workerJob = null
        ringBuffer.clear()
        LiveCaptionsForegroundService.stop(context)

        val cur = _snapshot.value
        if (cur.sessionId.isNotEmpty() && cur.state != TranscriptionState.IDLE) {
            emitLifecycleEvent(cur.sessionId, TranscriptionState.IDLE, cur.language.code, cur.activeBackend.id, cur.activeModelId, "")
        }
        _snapshot.value = cur.copy(
            state = TranscriptionState.IDLE,
            partialText = "",
            isSpeechActive = false,
            audioLevel = 0f,
        )
    }

    fun clearHistory() {
        lastFinalText = null
        _snapshot.value = _snapshot.value.copy(entries = emptyList(), partialText = "")
    }

    fun unloadModels() {
        stop()
        scope.launch {
            runCatching { vad?.release() }
            vad = null
            runCatching { engine?.unload() }
            engine = null
        }
    }

    private suspend fun runInferenceLoop(
        sessionId: String,
        eng: SpeechRecognitionEngine,
        activeVad: VoiceActivityDetector,
        asrSpec: ModelSpec,
        language: CaptionLanguage,
        profile: PerformanceProfile,
        deviceName: String,
    ) {
        val inProgressSpeech = FloatArrayBuilder(AudioCaptureService.SAMPLE_RATE * 16)
        var lastPartialAtMs = 0L
        var lastResourceSampleMs = System.currentTimeMillis()
        var currentResource = resourceMonitor.sample()
        val minPartialSamples = (AudioCaptureService.SAMPLE_RATE * 0.85f).toInt()
        val maxPartialSamples = (AudioCaptureService.SAMPLE_RATE * 10.0f).toInt()

        while (scope.isActive) {
            if (paused.get()) {
                delay(100L)
                continue
            }

            // Drain all available 512-sample frames into VAD first so we never decode stale audio
            var drainedAny = false
            while (ringBuffer.availableSamples >= AudioCaptureService.FRAME_SAMPLES) {
                val chunk = ringBuffer.read(AudioCaptureService.FRAME_SAMPLES)
                if (chunk.isEmpty()) break
                drainedAny = true
                activeVad.acceptWaveform(chunk)
                if (activeVad.isSpeechDetected()) {
                    inProgressSpeech.append(chunk)
                }
            }
            if (!drainedAny) {
                delay(20L)
                continue
            }
            val speechNow = activeVad.isSpeechDetected()

            val now = System.currentTimeMillis()
            if (now - lastResourceSampleMs >= 4_000L) {
                lastResourceSampleMs = now
                currentResource = resourceMonitor.sample()
            }

            // 1. Finalized utterance segments from Silero VAD
            var emittedFinal = false
            while (activeVad.hasSegment()) {
                val segment = activeVad.popSegment() ?: break
                inProgressSpeech.clear()
                if (segment.size < AudioCaptureService.SAMPLE_RATE / 4) continue // < 250 ms
                val decoded = eng.transcribe(segment, AudioCaptureService.SAMPLE_RATE, language.code.ifEmpty { null })
                if (decoded.text.isNotEmpty() && !TranscriptPostProcessor.isDuplicate(decoded.text, lastFinalText)) {
                    lastFinalText = decoded.text
                    val seq = sequenceGen.incrementAndGet()
                    val ts = System.currentTimeMillis()
                    val entry = CaptionEntry(
                        sequence = seq,
                        text = decoded.text,
                        language = decoded.detectedLanguage,
                        timestampMs = ts,
                        rtf = decoded.rtf,
                        inferenceMs = decoded.inferenceMs,
                    )
                    val cur = _snapshot.value
                    _snapshot.value = cur.copy(
                        partialText = "",
                        entries = (cur.entries + entry).takeLast(MAX_HISTORY_ENTRIES),
                        isSpeechActive = speechNow,
                        lastRtf = decoded.rtf,
                        lastInferenceMs = decoded.inferenceMs,
                        droppedSamples = ringBuffer.droppedSamples,
                        resource = currentResource,
                    )
                    _events.tryEmit(
                        TranscriptionEvent(
                            sessionId = sessionId,
                            sequence = seq,
                            text = decoded.text,
                            language = decoded.detectedLanguage,
                            isFinal = true,
                            timestampMs = ts,
                            state = TranscriptionState.LISTENING.wireName,
                            rtf = decoded.rtf,
                            inferenceMs = decoded.inferenceMs,
                            audioDurationMs = decoded.audioDurationMs,
                            backend = eng.activeBackend.id,
                            modelId = asrSpec.id,
                            source = deviceName,
                        ),
                    )
                    emittedFinal = true
                }
            }

            // 2. Periodic partial caption while speech is ongoing.
            // Skip mid-speech partial re-decodes if the active model is too slow (RTF >= 0.65)
            // so the inference thread never falls behind live audio.
            val lastRtf = _snapshot.value.lastRtf
            val fastEnoughForPartials = lastRtf == 0f || lastRtf < 0.65f
            val basePartialMs = if (lastRtf in 0.001f..0.25f) minOf(profile.partialIntervalMs, 750L) else profile.partialIntervalMs
            val effectivePartialInterval = (basePartialMs * resourceMonitor.partialIntervalMultiplier(currentResource)).toLong()
            if (!emittedFinal && fastEnoughForPartials && speechNow && inProgressSpeech.size >= minPartialSamples &&
                now - lastPartialAtMs >= effectivePartialInterval
            ) {
                lastPartialAtMs = now
                val partialWindow = inProgressSpeech.copyTail(maxPartialSamples)
                val decoded = eng.transcribe(partialWindow, AudioCaptureService.SAMPLE_RATE, language.code.ifEmpty { null })
                if (decoded.text.isNotEmpty()) {
                    val seq = sequenceGen.incrementAndGet()
                    val ts = System.currentTimeMillis()
                    _snapshot.value = _snapshot.value.copy(
                        partialText = decoded.text,
                        isSpeechActive = true,
                        lastRtf = decoded.rtf,
                        lastInferenceMs = decoded.inferenceMs,
                        droppedSamples = ringBuffer.droppedSamples,
                        resource = currentResource,
                    )
                    _events.tryEmit(
                        TranscriptionEvent(
                            sessionId = sessionId,
                            sequence = seq,
                            text = decoded.text,
                            language = decoded.detectedLanguage,
                            isFinal = false,
                            timestampMs = ts,
                            state = TranscriptionState.LISTENING.wireName,
                            rtf = decoded.rtf,
                            inferenceMs = decoded.inferenceMs,
                            audioDurationMs = decoded.audioDurationMs,
                            backend = eng.activeBackend.id,
                            modelId = asrSpec.id,
                            source = deviceName,
                        ),
                    )
                }
            } else if (!speechNow) {
                if (inProgressSpeech.size > 0 && !activeVad.hasSegment()) {
                    inProgressSpeech.clear()
                }
                if (_snapshot.value.isSpeechActive) {
                    _snapshot.value = _snapshot.value.copy(isSpeechActive = false, resource = currentResource)
                }
            }
        }
    }

    private fun emitLifecycleEvent(
        sessionId: String,
        state: TranscriptionState,
        lang: String,
        backend: String,
        modelId: String,
        source: String,
    ) {
        val seq = sequenceGen.incrementAndGet()
        _events.tryEmit(
            TranscriptionEvent(
                sessionId = sessionId,
                sequence = seq,
                text = "",
                language = lang,
                isFinal = false,
                timestampMs = System.currentTimeMillis(),
                state = state.wireName,
                backend = backend,
                modelId = modelId,
                source = source,
            ),
        )
    }

    private fun handleRuntimeError(message: String) {
        audioCapture.stop()
        LiveCaptionsForegroundService.stop(context)
        _snapshot.value = _snapshot.value.copy(
            state = TranscriptionState.ERROR,
            error = message,
            isSpeechActive = false,
            audioLevel = 0f,
        )
    }

    companion object {
        private const val MAX_HISTORY_ENTRIES = 200
    }
}

/** Lightweight growable float buffer for in-progress partial speech accumulation. */
internal class FloatArrayBuilder(private val maxCapacity: Int) {
    private var data = FloatArray(minOf(16_000, maxCapacity))
    var size: Int = 0
        private set

    fun append(chunk: FloatArray) {
        if (chunk.isEmpty()) return
        val needed = size + chunk.size
        if (needed > maxCapacity) {
            // Keep the newest audio up to maxCapacity
            val keep = (maxCapacity - chunk.size).coerceAtLeast(0)
            if (keep > 0) {
                val shiftFrom = (size - keep).coerceAtLeast(0)
                System.arraycopy(data, shiftFrom, data, 0, keep)
                size = keep
            } else {
                size = 0
            }
        }
        val targetSize = size + chunk.size
        if (targetSize > data.size) {
            val newCap = minOf(maxCapacity, maxOf(data.size * 2, targetSize))
            data = data.copyOf(newCap)
        }
        val toCopy = minOf(chunk.size, data.size - size)
        System.arraycopy(chunk, chunk.size - toCopy, data, size, toCopy)
        size += toCopy
    }

    fun copyTail(maxSamples: Int): FloatArray {
        val len = minOf(size, maxSamples)
        val start = size - len
        return data.copyOfRange(start, size)
    }

    fun clear() {
        size = 0
    }
}
