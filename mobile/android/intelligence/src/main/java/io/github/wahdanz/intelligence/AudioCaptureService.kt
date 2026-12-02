package io.github.wahdanz.intelligence

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Process
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * Native Android [AudioRecord] capture pipeline running on a dedicated high-priority audio thread.
 * Outputs 16 kHz mono float32 PCM into [AudioRingBuffer] without touching the UI thread.
 * Supports built-in microphone (P0) and optional Bluetooth SCO / BLE Audio microphone routing (P1).
 */
class AudioCaptureService(
    private val context: Context,
    private val ringBuffer: AudioRingBuffer,
    private val onAudioLevel: (Float) -> Unit = {},
    private val onError: (String) -> Unit = {},
) {
    private val running = AtomicBoolean(false)
    private var captureThread: Thread? = null
    private var audioRecord: AudioRecord? = null
    private var activeBtRouted = false

    val isCapturing: Boolean get() = running.get()

    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Returns true if a Bluetooth SCO or BLE Audio microphone is currently connected. */
    fun hasBluetoothMic(): Boolean {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        return findBluetoothInputDevice(am) != null
    }

    fun start(sourceType: AudioSourceType = AudioSourceType.BUILTIN_MIC): Boolean {
        if (running.get()) return true
        if (!hasMicPermission()) {
            onError("Microphone permission is required for local transcription.")
            return false
        }

        val minBufBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBufBytes <= 0) {
            onError("AudioRecord could not initialize 16 kHz mono capture on this device.")
            return false
        }
        val bufferBytes = maxOf(minBufBytes * 2, FRAME_SAMPLES * 2 * 4)

        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes,
            )
        } catch (se: SecurityException) {
            onError("Microphone permission denied.")
            return false
        } catch (e: Exception) {
            onError("Could not open microphone: ${e.message ?: "unknown error"}")
            return false
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { record.release() }
            onError("Microphone failed to initialize (another app may be holding the mic).")
            return false
        }

        if (sourceType == AudioSourceType.BLUETOOTH_MIC) {
            enableBluetoothMic(record)
        }

        ringBuffer.clear()
        ringBuffer.resetDroppedCounter()
        audioRecord = record
        running.set(true)

        val thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val pcm16 = ShortArray(FRAME_SAMPLES)
            val floats = FloatArray(FRAME_SAMPLES)
            try {
                record.startRecording()
                if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    onError("Microphone could not start recording.")
                    return@Thread
                }
                while (running.get()) {
                    val read = record.read(pcm16, 0, pcm16.size)
                    when {
                        read > 0 -> {
                            var sumSq = 0.0
                            for (i in 0 until read) {
                                val f = pcm16[i] / 32768.0f
                                floats[i] = f
                                sumSq += f * f
                            }
                            ringBuffer.write(floats, read)
                            val rms = sqrt(sumSq / read).toFloat().coerceIn(0f, 1f)
                            onAudioLevel(rms)
                        }
                        read == AudioRecord.ERROR_INVALID_OPERATION ||
                            read == AudioRecord.ERROR_BAD_VALUE ||
                            read == AudioRecord.ERROR_DEAD_OBJECT -> {
                            if (running.get()) {
                                onError("Microphone stream interrupted (code $read).")
                            }
                            break
                        }
                    }
                }
            } catch (e: Exception) {
                if (running.get()) {
                    onError("Audio capture error: ${e.message ?: "unknown"}")
                }
            } finally {
                runCatching { record.stop() }
                runCatching { record.release() }
                disableBluetoothMic()
                running.set(false)
                onAudioLevel(0f)
            }
        }, "loy-ai-audio-capture")
        captureThread = thread
        thread.start()
        return true
    }

    fun stop() {
        running.set(false)
        val rec = audioRecord
        audioRecord = null
        runCatching { rec?.stop() }
        val t = captureThread
        captureThread = null
        if (t != null && t !== Thread.currentThread()) {
            runCatching { t.join(800L) }
        }
        disableBluetoothMic()
    }

    private fun enableBluetoothMic(record: AudioRecord) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val btDev = findBluetoothInputDevice(am) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val ok = runCatching { am.setCommunicationDevice(btDev) }.getOrDefault(false)
            if (ok) activeBtRouted = true
            runCatching { record.preferredDevice = btDev }
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                am.startBluetoothSco()
                am.isBluetoothScoOn = true
                activeBtRouted = true
            }
        }
    }

    private fun disableBluetoothMic() {
        if (!activeBtRouted) return
        activeBtRouted = false
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { am.clearCommunicationDevice() }
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                am.isBluetoothScoOn = false
                am.stopBluetoothSco()
            }
        }
    }

    private fun findBluetoothInputDevice(am: AudioManager): AudioDeviceInfo? {
        val devices = am.getDevices(AudioManager.GET_DEVICES_INPUTS)
        return devices.firstOrNull { d ->
            d.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && d.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val FRAME_SAMPLES = 512 // 32 ms @ 16 kHz, matches Silero VAD window size
    }
}
