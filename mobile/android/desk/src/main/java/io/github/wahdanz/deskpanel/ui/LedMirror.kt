package io.github.wahdanz.deskpanel.ui

import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.os.Build
import android.widget.ImageView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.wahdanz.deskpanel.displays.LedStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.Base64

sealed class LedPreviewSource {
    data object None : LedPreviewSource()
    data class Asset(val path: String) : LedPreviewSource()
    data class HubUrl(val url: String) : LedPreviewSource()
    class Bytes(val data: ByteArray) : LedPreviewSource() {
        override fun equals(other: Any?): Boolean = other is Bytes && data.contentEquals(other.data)
        override fun hashCode(): Int = data.contentHashCode()
    }
}

object LedPreviewResolver {
    val GIF_NAME_RE = Regex("^[A-Za-z0-9_.-]+\\.gif$")

    fun resolve(preview: String?, hubUrl: String?): LedPreviewSource {
        val raw = preview?.trim().orEmpty()
        if (raw.isEmpty()) return LedPreviewSource.None

        if (raw.startsWith("/gifs/")) {
            val name = raw.removePrefix("/gifs/")
            if (!GIF_NAME_RE.matches(name) || name.contains("..")) return LedPreviewSource.None
            return LedPreviewSource.Asset("public/gifs/$name")
        }

        if (raw.startsWith("data:", ignoreCase = true)) {
            val comma = raw.indexOf(',')
            if (comma <= 0) return LedPreviewSource.None
            val header = raw.substring(0, comma).lowercase()
            if (!header.startsWith("data:image/") || !header.endsWith(";base64")) return LedPreviewSource.None
            val payload = raw.substring(comma + 1)
            val decoded = runCatching { Base64.getDecoder().decode(payload) }.getOrNull() ?: return LedPreviewSource.None
            if (decoded.isEmpty()) return LedPreviewSource.None
            return LedPreviewSource.Bytes(decoded)
        }

        if (raw.startsWith("/")) {
            if (raw.startsWith("//") || raw.contains("..") || raw.any { it.isWhitespace() || it.code < 0x20 }) {
                return LedPreviewSource.None
            }
            val base = hubUrl?.trim()?.trimEnd('/')
                ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                ?: return LedPreviewSource.None
            return LedPreviewSource.HubUrl("$base$raw")
        }

        return LedPreviewSource.None
    }
}

private object LedPreviewCache {
    @Volatile
    private var lastUrl: String? = null

    @Volatile
    private var lastBytes: ByteArray? = null

    fun get(url: String): ByteArray? = if (lastUrl == url) lastBytes else null

    fun put(url: String, bytes: ByteArray) {
        lastUrl = url
        lastBytes = bytes
    }
}

private sealed class DecodedPreview {
    data class Animated(val drawable: AnimatedImageDrawable) : DecodedPreview()
    data class Still(val bitmap: ImageBitmap) : DecodedPreview()
}

private fun decodePreviewBytes(bytes: ByteArray): DecodedPreview? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val drawable = runCatching {
            val src = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
            ImageDecoder.decodeDrawable(src)
        }.getOrNull()
        if (drawable is AnimatedImageDrawable) {
            @Suppress("DEPRECATION")
            drawable.setFilterBitmap(false)
            drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
            return DecodedPreview.Animated(drawable)
        }
    }
    val bmp = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull() ?: return null
    return DecodedPreview.Still(bmp.asImageBitmap())
}

private fun fetchHubBytes(urlStr: String): ByteArray? {
    LedPreviewCache.get(urlStr)?.let { return it }
    val conn = (URL(urlStr).openConnection() as? HttpURLConnection) ?: return null
    return try {
        conn.connectTimeout = 5_000
        conn.readTimeout = 5_000
        conn.requestMethod = "GET"
        if (conn.responseCode !in 200..299) return null
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        conn.inputStream.use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
                if (out.size() > 512 * 1024) return null
            }
        }
        val bytes = out.toByteArray()
        if (bytes.isEmpty()) null else {
            LedPreviewCache.put(urlStr, bytes)
            bytes
        }
    } catch (_: Exception) {
        null
    } finally {
        conn.disconnect()
    }
}

/**
 * Mirrors the 64×64 LED panel animation with crisp square pixels.
 */
@Composable
fun LedMirror(status: LedStatus?, hubUrl: String?, maxSize: Dp = 180.dp) {
    val context = LocalContext.current
    val previewStr = status?.preview ?: status?.nowPlayingGif?.let { "/gifs/$it" }
    // Keeps the last image while the next one loads, so a change never flashes "Nothing playing".
    var decoded by remember { mutableStateOf<DecodedPreview?>(null) }

    LaunchedEffect(previewStr, hubUrl) {
        // Resolving a data: preview Base64-decodes up to 200 KB, so keep it off the main thread.
        val source = withContext(Dispatchers.Default) { LedPreviewResolver.resolve(previewStr, hubUrl) }
        decoded = when (source) {
            LedPreviewSource.None -> null
            is LedPreviewSource.Bytes -> withContext(Dispatchers.IO) { decodePreviewBytes(source.data) }
            is LedPreviewSource.Asset -> withContext(Dispatchers.IO) {
                val bytes = runCatching { context.assets.open(source.path).use { it.readBytes() } }.getOrNull()
                bytes?.let { decodePreviewBytes(it) }
            }
            is LedPreviewSource.HubUrl -> withContext(Dispatchers.IO) {
                fetchHubBytes(source.url)?.let { decodePreviewBytes(it) }
            }
        }
    }

    val connected = status?.connected == true
    val powerOff = connected && !status!!.powerOn
    val boxShape = RoundedCornerShape(if (Desk.pixel) Desk.corner else 6.dp)
    val label = when {
        !connected -> null
        powerOff -> "Off"
        else -> status?.nowPlaying?.takeIf { it.isNotBlank() }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .sizeIn(maxWidth = maxSize, maxHeight = maxSize)
                .fillMaxWidth()
                .aspectRatio(1f)
                .alpha(if (powerOff) 0.35f else 1f)
                .clip(boxShape)
                .background(Color.Black)
                .border(1.dp, Desk.border, boxShape),
            contentAlignment = Alignment.Center,
        ) {
            when {
                !connected -> Text(
                    "LED not connected",
                    color = Desk.dim,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(8.dp),
                )
                decoded != null -> {
                    when (val d = decoded) {
                        is DecodedPreview.Animated -> {
                            DisposableEffect(d.drawable) {
                                d.drawable.start()
                                onDispose { d.drawable.stop() }
                            }
                            AndroidView(
                                factory = { ctx ->
                                    ImageView(ctx).apply {
                                        scaleType = ImageView.ScaleType.FIT_CENTER
                                    }
                                },
                                update = { iv ->
                                    if (iv.drawable !== d.drawable) {
                                        iv.setImageDrawable(d.drawable)
                                    }
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        is DecodedPreview.Still -> {
                            Image(
                                bitmap = d.bitmap,
                                contentDescription = status?.nowPlaying ?: "LED panel",
                                contentScale = ContentScale.Fit,
                                filterQuality = FilterQuality.None,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        null -> {}
                    }
                }
                else -> Text(
                    if (powerOff) "Off" else "Nothing playing",
                    color = Desk.dim,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(8.dp),
                )
            }
        }
        if (label != null) {
            Text(
                label,
                color = Desk.muted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
