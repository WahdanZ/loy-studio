package io.github.wahdanz.intelligence

import android.os.StatFs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

sealed interface ModelInstallState {
    data object NotInstalled : ModelInstallState
    data class Downloading(val bytesDownloaded: Long, val totalBytes: Long, val currentFile: String) : ModelInstallState {
        val progress: Float get() = if (totalBytes > 0L) (bytesDownloaded.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
    }
    data object Verifying : ModelInstallState
    data class Installed(val sizeBytes: Long) : ModelInstallState
    data class Failed(val message: String) : ModelInstallState
}

/**
 * Manages on-device AI model lifecycle: storage checks, resumable/atomic downloads with SHA-256
 * checksum verification, listing installed models, and deletion.
 */
class ModelManager(
    private val modelsRoot: File,
    private val http: OkHttpClient = defaultClient(),
    private val freeSpaceProvider: () -> Long = { availableStorageBytes(modelsRoot) },
) {
    private val _states = MutableStateFlow<Map<String, ModelInstallState>>(emptyMap())
    val states: StateFlow<Map<String, ModelInstallState>> = _states

    init {
        refreshStates()
    }

    fun modelDir(spec: ModelSpec): File = File(modelsRoot, spec.id)

    fun isInstalled(modelId: String): Boolean {
        val spec = ModelCatalog.byId(modelId) ?: return false
        val dir = modelDir(spec)
        return spec.files.all { f ->
            val target = File(dir, f.fileName)
            target.isFile && target.length() > 0L
        }
    }

    fun installedSizeBytes(modelId: String): Long {
        val spec = ModelCatalog.byId(modelId) ?: return 0L
        val dir = modelDir(spec)
        return spec.files.sumOf { File(dir, it.fileName).takeIf { f -> f.isFile }?.length() ?: 0L }
    }

    fun totalInstalledBytes(): Long =
        ModelCatalog.allModels.sumOf { if (isInstalled(it.id)) installedSizeBytes(it.id) else 0L }

    fun availableBytes(): Long = freeSpaceProvider()

    fun refreshStates() {
        val cur = _states.value.toMutableMap()
        for (spec in ModelCatalog.allModels) {
            val prev = cur[spec.id]
            if (prev is ModelInstallState.Downloading || prev is ModelInstallState.Verifying) continue
            cur[spec.id] = if (isInstalled(spec.id)) {
                ModelInstallState.Installed(installedSizeBytes(spec.id))
            } else {
                ModelInstallState.NotInstalled
            }
        }
        _states.value = cur
    }

    /**
     * Downloads and verifies [spec] (plus Silero VAD automatically if downloading an ASR model).
     * Supports resuming interrupted `.part` files when the server honors HTTP Range headers.
     */
    suspend fun download(spec: ModelSpec): Result<File> = withContext(Dispatchers.IO) {
        if (spec.kind != ModelKind.VAD && !isInstalled(ModelCatalog.SILERO_VAD_ID)) {
            val vadRes = downloadSingle(ModelCatalog.sileroVad)
            if (vadRes.isFailure) return@withContext vadRes
        }
        downloadSingle(spec)
    }

    private suspend fun downloadSingle(spec: ModelSpec): Result<File> = withContext(Dispatchers.IO) {
        val dir = modelDir(spec)
        dir.mkdirs()

        val requiredBytes = spec.totalSizeBytes + SAFETY_MARGIN_BYTES
        val freeBytes = freeSpaceProvider()
        if (freeBytes >= 0L && freeBytes < requiredBytes) {
            val needMb = (requiredBytes / 1_048_576L).coerceAtLeast(1L)
            val haveMb = freeBytes / 1_048_576L
            val err = "Insufficient storage: need ~${needMb} MB free (only ${haveMb} MB available)."
            setState(spec.id, ModelInstallState.Failed(err))
            return@withContext Result.failure(IOException(err))
        }

        val totalBytes = spec.totalSizeBytes
        var completedPriorFiles = 0L

        try {
            for (fileSpec in spec.files) {
                val target = File(dir, fileSpec.fileName)
                if (target.isFile && target.length() == fileSpec.sizeBytes && verifyChecksum(target, fileSpec.sha256)) {
                    completedPriorFiles += fileSpec.sizeBytes
                    setState(spec.id, ModelInstallState.Downloading(completedPriorFiles, totalBytes, fileSpec.fileName))
                    continue
                }

                val part = File(dir, "${fileSpec.fileName}.part")
                val existingPartBytes = if (part.isFile) part.length() else 0L

                val reqBuilder = Request.Builder().url(fileSpec.url)
                if (existingPartBytes in 1L until fileSpec.sizeBytes) {
                    reqBuilder.header("Range", "bytes=$existingPartBytes-")
                }

                http.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful && resp.code != 206) {
                        throw IOException("HTTP ${resp.code} downloading ${fileSpec.fileName}")
                    }
                    val append = resp.code == 206 && existingPartBytes > 0L
                    var written = if (append) existingPartBytes else 0L
                    val body = resp.body ?: throw IOException("Empty response for ${fileSpec.fileName}")
                    body.byteStream().use { input ->
                        FileOutputStream(part, append).use { output ->
                            val buf = ByteArray(64 * 1024)
                            var lastReport = 0L
                            while (true) {
                                val read = input.read(buf)
                                if (read < 0) break
                                output.write(buf, 0, read)
                                written += read
                                val now = System.currentTimeMillis()
                                if (now - lastReport >= 120L) {
                                    lastReport = now
                                    setState(
                                        spec.id,
                                        ModelInstallState.Downloading(
                                            completedPriorFiles + written,
                                            totalBytes,
                                            fileSpec.fileName,
                                        ),
                                    )
                                }
                            }
                            output.fd.sync()
                        }
                    }
                }

                setState(spec.id, ModelInstallState.Verifying)
                if (!verifyChecksum(part, fileSpec.sha256)) {
                    part.delete()
                    throw IOException("Checksum mismatch for ${fileSpec.fileName}")
                }
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) {
                    throw IOException("Could not finalize ${fileSpec.fileName}")
                }
                completedPriorFiles += target.length()
            }

            setState(spec.id, ModelInstallState.Installed(installedSizeBytes(spec.id)))
            Result.success(dir)
        } catch (ce: CancellationException) {
            setState(spec.id, ModelInstallState.NotInstalled)
            throw ce
        } catch (e: Exception) {
            val msg = e.message ?: "Download failed"
            setState(spec.id, ModelInstallState.Failed(msg))
            Result.failure(e)
        }
    }

    fun delete(modelId: String): Boolean {
        val spec = ModelCatalog.byId(modelId) ?: return false
        val dir = modelDir(spec)
        val ok = !dir.exists() || dir.deleteRecursively()
        setState(modelId, ModelInstallState.NotInstalled)
        return ok
    }

    private fun setState(modelId: String, state: ModelInstallState) {
        val next = _states.value.toMutableMap()
        next[modelId] = state
        _states.value = next
    }

    companion object {
        private const val SAFETY_MARGIN_BYTES = 64L * 1024L * 1024L

        fun verifyChecksum(file: File, expectedSha256: String?): Boolean {
            if (!file.isFile || file.length() <= 0L) return false
            if (expectedSha256.isNullOrBlank()) return true
            return sha256Hex(file).equals(expectedSha256.trim(), ignoreCase = true)
        }

        fun sha256Hex(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        private fun availableStorageBytes(dir: File): Long = try {
            dir.mkdirs()
            StatFs(dir.absolutePath).availableBytes
        } catch (_: Exception) {
            -1L
        }

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}
