package io.github.wahdanz.deskpanel.host

import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoWSD
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * HTTP + WebSocket server for phone-hosted Desk OS (port 18420), matching app/server.py:
 *   GET  /display
 *   GET  /static/display.js, /static/display.css
 *   POST /api/desk/join
 *   GET  /api/desk/join/{id}
 *   GET  /api/desk/ws  (WebSocket)
 */
class HostServer(
    val desk: HostDesk,
    private val assetLoader: (String) -> ByteArray?,
    port: Int = DEFAULT_PORT,
    val hubExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "desk-host-hub").apply { isDaemon = true }
    },
) : NanoWSD(port) {

    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "desk-host-sched").apply { isDaemon = true }
    }

    fun startServer() {
        // timeout = 0 so long-lived WebSocket connections are never closed by NanoHTTPD's read timeout.
        start(0, true)
    }

    fun stopServer() {
        runCatching {
            hubExecutor.submit {
                for (c in desk.conns.values.toList()) runCatching { c.close() }
                desk.conns.clear()
            }.get(2, TimeUnit.SECONDS)
        }
        runCatching { stop() }
        scheduler.shutdownNow()
        hubExecutor.shutdown()
    }

    // Skip NanoHTTPD's reverse-DNS lookup of each client (about 6 s per request on home Wi-Fi).
    override fun createClientHandler(finalAccept: Socket, inputStream: InputStream): ClientHandler =
        super.createClientHandler(NoLookupSocket(finalAccept), inputStream)

    /** Run a hub operation serialized on the single hub thread and return its result. */
    fun <T> onHub(block: () -> T): T = hubExecutor.submit(Callable { block() }).get()

    /** Schedule a hub operation asynchronously on the single hub thread. */
    fun postHub(block: () -> Unit) {
        hubExecutor.execute {
            runCatching { block() }
        }
    }

    override fun serveHttp(session: IHTTPSession): Response {
        val uri = session.uri.orEmpty()
        val method = session.method
        return when {
            method == Method.GET && (uri == "/display" || uri == "/display/") ->
                serveAsset("display.html", "text/html; charset=utf-8")
            method == Method.GET && uri == "/static/display.js" ->
                serveAsset("display.js", "application/javascript; charset=utf-8")
            method == Method.GET && uri == "/static/display.css" ->
                serveAsset("display.css", "text/css; charset=utf-8")
            method == Method.GET && uri.startsWith("/gifs/") -> {
                val name = uri.removePrefix("/gifs/")
                if (!GIF_NAME_RE.matches(name) || name.contains("..")) {
                    jsonResponse(Response.Status.NOT_FOUND, JSONObject().put("error", "Not found"))
                } else {
                    serveAsset("public/gifs/$name", "image/gif")
                }
            }
            method == Method.POST && uri == "/api/desk/join" ->
                handleJoin(session)
            method == Method.GET && uri.startsWith("/api/desk/join/") -> {
                val id = uri.removePrefix("/api/desk/join/").substringBefore('/')
                val res = onHub { desk.joinStatus(id) }
                jsonResponse(Response.Status.OK, res)
            }
            else -> jsonResponse(Response.Status.NOT_FOUND, JSONObject().put("error", "Not found"))
        }
    }

    private fun serveAsset(name: String, mime: String): Response {
        val bytes = assetLoader(name)
            ?: return jsonResponse(Response.Status.NOT_FOUND, JSONObject().put("error", "Missing asset: $name"))
        val res = newFixedLengthResponse(Response.Status.OK, mime, ByteArrayInputStream(bytes), bytes.size.toLong())
        res.addHeader("Cache-Control", "no-store")
        return res
    }

    private fun handleJoin(session: IHTTPSession): Response {
        val bodyStr = readLimitedBody(session)
            ?: return jsonResponse(Response.Status.BAD_REQUEST, JSONObject().put("error", "Request too large"))
        val body = runCatching { if (bodyStr.isBlank()) JSONObject() else JSONObject(bodyStr) }.getOrNull()
            ?: return jsonResponse(Response.Status.BAD_REQUEST, JSONObject().put("error", "Invalid JSON"))
        val name = body.optString("name", "Display")
        val kind = body.optString("kind", "browser")
        val ip = session.remoteIpAddress.orEmpty()
        return try {
            val res = onHub { desk.requestJoin(name, kind, ip) }
            jsonResponse(Response.Status.OK, res)
        } catch (e: IllegalArgumentException) {
            jsonResponse(Response.Status.TOO_MANY_REQUESTS, JSONObject().put("error", e.message ?: "Too many requests"))
        }
    }

    private fun readLimitedBody(session: IHTTPSession): String? {
        val lenHeader = session.headers["content-length"]?.toIntOrNull()
        if (lenHeader != null && lenHeader > MAX_BODY_BYTES) return null
        val input = session.inputStream ?: return ""
        val target = lenHeader ?: 0
        if (target <= 0) return ""
        val out = ByteArrayOutputStream(minOf(target, MAX_BODY_BYTES))
        val buf = ByteArray(4096)
        var remaining = target
        while (remaining > 0) {
            val n = input.read(buf, 0, minOf(buf.size, remaining))
            if (n <= 0) break
            out.write(buf, 0, n)
            remaining -= n
            if (out.size() > MAX_BODY_BYTES) return null
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun jsonResponse(status: Response.IStatus, obj: JSONObject): Response {
        val res = newFixedLengthResponse(status, "application/json; charset=utf-8", obj.toString())
        res.addHeader("Cache-Control", "no-store")
        return res
    }

    // The handshake's stream is wrapped so an oversized frame closes the connection before NanoWSD
    // allocates it (see WsFrameLimiter).
    override fun openWebSocket(handshake: IHTTPSession): WebSocket =
        DeskWebSocket(FrameLimitedSession(handshake, MAX_BODY_BYTES))

    private inner class DeskWebSocket(handshake: IHTTPSession) : WebSocket(handshake) {
        private val sendLock = Any()
        @Volatile private var displayId: String? = null
        @Volatile private var helloTimer: ScheduledFuture<*>? = null
        @Volatile private var pingTimer: ScheduledFuture<*>? = null

        private val conn = object : HostConn {
            override fun sendJson(msg: JSONObject) {
                synchronized(sendLock) {
                    send(msg.toString())
                }
            }

            override fun close() {
                runCatching {
                    synchronized(sendLock) {
                        close(WebSocketFrame.CloseCode.NormalClosure, "Closed", false)
                    }
                }
            }
        }

        override fun onOpen() {
            if (handshakeRequest.uri != "/api/desk/ws") {
                runCatching { close(WebSocketFrame.CloseCode.PolicyViolation, "Unknown path", false) }
                return
            }
            helloTimer = scheduler.schedule({
                if (displayId == null) {
                    runCatching {
                        synchronized(sendLock) {
                            close(WebSocketFrame.CloseCode.PolicyViolation, "Send hello first", false)
                        }
                    }
                }
            }, HELLO_TIMEOUT_S, TimeUnit.SECONDS)

            pingTimer = scheduler.scheduleAtFixedRate({
                runCatching {
                    synchronized(sendLock) {
                        ping(ByteArray(0))
                    }
                }
            }, PING_EVERY_S, PING_EVERY_S, TimeUnit.SECONDS)
        }

        override fun onMessage(message: WebSocketFrame) {
            val text = message.textPayload ?: return
            if (text.length > MAX_BODY_BYTES) return
            val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
            postHub {
                val curId = displayId
                if (curId == null) {
                    helloTimer?.cancel(false)
                    helloTimer = null
                    val token = if (msg.optString("type") == "hello") msg.optString("token") else null
                    val rec = desk.displayForToken(token)
                    if (rec == null) {
                        runCatching { conn.sendJson(JSONObject().put("type", "error").put("error", "not_paired")) }
                        runCatching {
                            synchronized(sendLock) {
                                close(WebSocketFrame.CloseCode.PolicyViolation, "Not paired", false)
                            }
                        }
                        return@postHub
                    }
                    displayId = rec.id
                    desk.connect(rec, conn)
                    return@postHub
                }
                val rec = desk.displays.firstOrNull { it.id == curId } ?: return@postHub
                when (msg.optString("type")) {
                    "signal" -> desk.handleSignal(rec, msg)
                    "tap" -> desk.handleTap(rec, msg)
                    "admin" -> desk.handleAdmin(rec, msg)
                    "ai.transcription" -> desk.handleTranscription(rec, msg)
                }
            }
        }

        override fun onPong(pong: WebSocketFrame) {}

        override fun onClose(code: WebSocketFrame.CloseCode?, reason: String?, initiatedByRemote: Boolean) {
            cleanup()
        }

        override fun onException(exception: IOException?) {
            cleanup()
        }

        private fun cleanup() {
            helloTimer?.cancel(false)
            pingTimer?.cancel(false)
            val id = displayId ?: return
            displayId = null
            postHub { desk.disconnect(id, conn) }
        }
    }

    companion object {
        const val DEFAULT_PORT = 18420
        val GIF_NAME_RE = Regex("^[A-Za-z0-9_.-]+\\.gif$")
        private const val MAX_BODY_BYTES = 64 * 1024
        private const val HELLO_TIMEOUT_S = 10L
        private const val PING_EVERY_S = 20L

        /** This phone's local Wi-Fi IPv4 address, e.g. 192.168.1.20. */
        fun localIp(): String? = try {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                .sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
                ?.hostAddress
        } catch (_: Exception) {
            null
        }
    }
}
