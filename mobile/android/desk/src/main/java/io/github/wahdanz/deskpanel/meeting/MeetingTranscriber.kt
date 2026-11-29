package io.github.wahdanz.deskpanel.meeting

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

/**
 * Continuous live speech-to-text wrapper around Android's [SpeechRecognizer].
 * Automatically restarts recognition loops between utterances so it can transcribe
 * an entire meeting until the user taps Stop.
 */
class MeetingTranscriber(
    private val context: Context,
    private val onFinalText: (String) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var active = false
    private var languageTag: String = ""

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording

    private val _partialText = MutableStateFlow("")
    val partialText: StateFlow<String> = _partialText

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    /** Set when speech may be processed online (no on-device model on this phone). */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice

    /** Android 12+ with an on-device recognizer: the audio stays on the phone. */
    val onDevice: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    private val restartRunnable = Runnable {
        if (active) startListeningInternal()
    }

    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun isAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(context)

    fun start(language: String = ""): Boolean {
        if (!hasMicPermission()) {
            _error.value = "Microphone permission is required to transcribe meetings."
            return false
        }
        if (!isAvailable()) {
            _error.value = "Speech recognition is not available on this phone."
            return false
        }
        languageTag = language.trim()
        active = true
        _error.value = null
        _notice.value = if (onDevice) null
        else "This phone has no on-device speech model, so Android's speech service may process the audio online."
        _partialText.value = ""
        _isRecording.value = true
        mainHandler.post { startListeningInternal() }
        return true
    }

    fun stop() {
        active = false
        mainHandler.removeCallbacks(restartRunnable)
        val pendingPartial = _partialText.value.trim()
        _partialText.value = ""
        _isRecording.value = false
        if (pendingPartial.isNotEmpty()) {
            onFinalText(pendingPartial)
        }
        mainHandler.post {
            runCatching { recognizer?.stopListening() }
            runCatching { recognizer?.cancel() }
            runCatching { recognizer?.destroy() }
            recognizer = null
        }
    }

    fun destroy() = stop()

    private fun startListeningInternal() {
        if (!active) return
        mainHandler.removeCallbacks(restartRunnable)
        try {
            if (recognizer == null) {
                // Meeting audio includes other people's voices: keep it on the phone when possible.
                val ctx = context.applicationContext
                recognizer = (
                    if (onDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
                    else SpeechRecognizer.createSpeechRecognizer(ctx)
                    ).apply { setRecognitionListener(listener) }
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2500L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
                val lang = languageTag.ifBlank { Locale.getDefault().toLanguageTag() }
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
            }
            recognizer?.startListening(intent)
        } catch (e: Exception) {
            _error.value = "Could not start speech recognizer: ${e.message ?: "unknown error"}"
            stop()
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        if (!active) return
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.postDelayed(restartRunnable, delayMs)
    }

    private fun recreateAndRestart(delayMs: Long) {
        if (!active) return
        runCatching { recognizer?.destroy() }
        recognizer = null
        scheduleRestart(delayMs)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            _error.value = null
        }

        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}

        override fun onPartialResults(partialResults: Bundle?) {
            if (!active) return
            val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val text = matches?.firstOrNull()?.trim().orEmpty()
            if (text.isNotEmpty()) _partialText.value = text
        }

        override fun onResults(results: Bundle?) {
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val text = matches?.firstOrNull()?.trim().orEmpty()
            _partialText.value = ""
            if (text.isNotEmpty()) {
                onFinalText(text)
            }
            if (active) scheduleRestart(250L)
        }

        override fun onError(errorCode: Int) {
            if (!active) return
            val pendingPartial = _partialText.value.trim()
            if (pendingPartial.isNotEmpty() && errorCode != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                _partialText.value = ""
                onFinalText(pendingPartial)
            }
            when (errorCode) {
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                -> scheduleRestart(300L)

                SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                SpeechRecognizer.ERROR_CLIENT,
                SpeechRecognizer.ERROR_NETWORK,
                SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                SpeechRecognizer.ERROR_SERVER,
                -> recreateAndRestart(900L)

                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    _error.value = "Microphone permission denied."
                    stop()
                }

                SpeechRecognizer.ERROR_AUDIO -> {
                    _error.value = "Microphone audio error (is another app using the mic?)."
                    stop()
                }

                else -> recreateAndRestart(700L)
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }
}
