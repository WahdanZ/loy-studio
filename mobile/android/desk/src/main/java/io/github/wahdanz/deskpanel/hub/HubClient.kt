package io.github.wahdanz.deskpanel.hub

import io.github.wahdanz.deskpanel.data.Prefs
import io.github.wahdanz.deskpanel.server.HttpJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * The live link to the Desk OS hub (LOY Studio on the Mac, docs/desk-os.md).
 * Joins once with approval on the Mac, then keeps one WebSocket open and reconnects by itself.
 */
class HubClient(private val prefs: Prefs, private val scope: CoroutineScope, private val listener: Listener) {

    interface Listener {
        fun onHubState(state: JSONObject)
        fun onHubLayout(layout: JSONObject)
        fun onHubFeed(feed: JSONObject)
        fun onHubAdminState(state: JSONObject) {}
        fun onHubAdminError(error: String) {}
        fun onHubTranscription(event: JSONObject) {}
        fun onHubGone()
    }

    sealed interface Link {
        data object NotPaired : Link
        data class Joining(val code: String) : Link
        data object Connecting : Link
        data class Connected(val hub: String) : Link
        data class Offline(val reason: String) : Link
    }

    private val _link = MutableStateFlow<Link>(if (prefs.hubToken == null) Link.NotPaired else Link.Connecting)
    val link: StateFlow<Link> = _link

    val connected: Boolean get() = _link.value is Link.Connected

    /** Name of the Mac the socket is on, kept while a switch to another Mac waits for Allow. */
    private var connectedHub: String? = null

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()
    private var ws: WebSocket? = null
    private var retryMs = 1_000L
    private var reconnectJob: Job? = null
    private var joinJob: Job? = null

    /** True while this phone hosts its own desk: stay off the Mac's hub but keep the pairing. */
    @Volatile private var paused = false

    fun start() {
        if (!paused && prefs.hubToken != null && ws == null) connect()
    }

    /** Back in front: reconnect now instead of waiting for the back-off. */
    fun nudge() {
        if (!paused && prefs.hubToken != null && _link.value is Link.Offline) {
            retryMs = 1_000L
            connect()
        }
    }

    private fun connect() {
        if (paused) return
        val base = prefs.hubUrl ?: return
        val token = prefs.hubToken ?: return
        reconnectJob?.cancel()
        ws?.cancel()
        _link.value = Link.Connecting
        val req = Request.Builder().url(base.replaceFirst("http", "ws") + "/api/desk/ws").build()
        ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(JSONObject().put("type", "hello").put("token", token).toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val m = runCatching { JSONObject(text) }.getOrNull() ?: return
                scope.launch(Dispatchers.Main) {
                    if (webSocket !== ws) return@launch
                    when (m.optString("type")) {
                        "state" -> {
                            retryMs = 1_000L
                            connectedHub = m.optString("hub").ifBlank { "Mac" }
                            prefs.hubUrl?.let { u -> prefs.hubToken?.let { t -> prefs.saveHubToken(u, connectedHub ?: "Mac", t) } }
                            // Switching Macs: stay on this one, but keep showing the new one's code.
                            if (_link.value !is Link.Joining) _link.value = Link.Connected(connectedHub ?: "Mac")
                            listener.onHubState(m)
                        }
                        "layout" -> listener.onHubLayout(m)
                        "feed" -> listener.onHubFeed(m)
                        "admin_state" -> listener.onHubAdminState(m)
                        "admin_error" -> listener.onHubAdminError(m.optString("error").ifBlank { "Admin action failed" })
                        "ai.transcription" -> listener.onHubTranscription(m)
                        "error" -> if (m.optString("error") == "not_paired") {
                            prefs.removeSavedHub(prefs.hubUrl)
                            forget()
                        }
                    }
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = dropped(webSocket, "Disconnected")
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = dropped(webSocket, "Can't reach the Mac")
        })
    }

    private fun dropped(socket: WebSocket, reason: String) {
        scope.launch(Dispatchers.Main) {
            if (socket !== ws || prefs.hubToken == null || paused) return@launch
            ws = null
            _link.value = Link.Offline(reason)
            listener.onHubGone()
            reconnectJob = scope.launch {
                delay(retryMs)
                retryMs = (retryMs * 2).coerceAtMost(30_000L)
                connect()
            }
        }
    }

    /** Send a tap to the hub. False when not connected. */
    fun tap(kind: String, extras: JSONObject.() -> Unit = {}): Boolean {
        if (!connected) return false
        return ws?.send(JSONObject().put("type", "tap").put("kind", kind).apply(extras).toString()) == true
    }

    /** Report something this phone knows (a meeting running in its calendar). False when not connected. */
    fun signal(kind: String, extras: JSONObject.() -> Unit = {}): Boolean {
        if (!connected) return false
        return ws?.send(JSONObject().put("type", "signal").put("kind", kind).apply(extras).toString()) == true
    }

    /** Send a remote admin action to the hub. False when not connected. */
    fun admin(action: String, extras: JSONObject.() -> Unit = {}): Boolean {
        if (!connected) return false
        return ws?.send(JSONObject().put("type", "admin").put("action", action).apply(extras).toString()) == true
    }

    /** Send a local AI transcription event to the hub (only when user enabled sharing). */
    fun sendTranscription(event: JSONObject): Boolean {
        if (!connected) return false
        return ws?.send(event.toString()) == true
    }

    /**
     * Ask the hub to let this phone join. `address` is "192.168.1.10" or "192.168.1.10:18420".
     * Returns null when the request is waiting for Allow on the Mac, else a short error.
     */
    suspend fun join(address: String, name: String): String? {
        val host = address.trim().removePrefix("http://").removeSuffix("/")
        if (host.isEmpty()) return "Type the Mac's address."
        val base = "http://" + if (':' in host) host else "$host:$DEFAULT_PORT"
        val res = HttpJson.request("POST", "$base/api/desk/join", null, JSONObject().put("name", name).put("kind", "android"))
        if (res.code == 0) return "Can't reach $host. Is LOY Studio open on the Mac, on the same Wi-Fi?"
        val id = res.json?.optString("id").orEmpty()
        val code = res.json?.optString("code").orEmpty()
        if (res.code != 200 || id.isEmpty()) return res.json?.optString("error")?.ifBlank { null } ?: "Join failed (${res.code})"
        _link.value = Link.Joining(code)
        joinJob?.cancel()
        joinJob = scope.launch {
            val until = System.currentTimeMillis() + 130_000
            while (System.currentTimeMillis() < until) {
                delay(2_000)
                val st = HttpJson.request("GET", "$base/api/desk/join/$id")
                when (st.json?.optString("status")) {
                    "allowed" -> {
                        val tok = st.json.optString("token")
                        val hubTitle = st.json.optString("hub").ifBlank { host }
                        prefs.hubUrl = base
                        prefs.hubToken = tok
                        prefs.saveHubToken(base, hubTitle, tok)
                        retryMs = 1_000L
                        connect()
                        return@launch
                    }
                    "denied" -> {
                        _link.value = Link.Offline("The Mac said no")
                        return@launch
                    }
                    "expired" -> break
                }
            }
            if (_link.value is Link.Joining) _link.value = Link.Offline("The request timed out")
        }
        return null
    }

    /**
     * Switch to another hub on the local network. Reuses a cached pairing token immediately
     * when this phone has paired with that hub before; otherwise starts the 6-digit join flow.
     */
    suspend fun switchTo(address: String, name: String): String? {
        val host = address.trim().removePrefix("http://").removeSuffix("/")
        if (host.isEmpty()) return "Invalid device address."
        val base = "http://" + if (':' in host) host else "$host:$DEFAULT_PORT"
        val cachedToken = prefs.savedHubToken(base)
        if (!cachedToken.isNullOrEmpty()) {
            joinJob?.cancel()
            prefs.hubUrl = base
            prefs.hubToken = cachedToken
            retryMs = 1_000L
            paused = false
            connect()
            return null
        }
        return join(address, name)
    }

    fun cancelJoin() {
        joinJob?.cancel()
        _link.value = when {
            prefs.hubToken == null -> Link.NotPaired
            ws != null -> Link.Connected(connectedHub ?: "Mac") // gave up switching: still on the old Mac
            else -> Link.Offline("Not connected")
        }
    }

    /** Leave the hub (or the hub removed us). */
    /**
     * Leave the hub for now without unpairing (this phone starts hosting). The token and address
     * stay saved, so [resume] reconnects with no new join or Allow on the Mac.
     */
    fun pause() {
        paused = true
        reconnectJob?.cancel()
        joinJob?.cancel()
        val s = ws
        ws = null
        s?.close(1000, "Hosting")
        _link.value = if (prefs.hubToken == null) Link.NotPaired else Link.Offline("Paused while this phone hosts")
        listener.onHubGone()
    }

    /** Back from hosting: reconnect to the saved hub, if any. */
    fun resume() {
        if (!paused) return
        paused = false
        retryMs = 1_000L
        if (prefs.hubToken != null) connect()
    }

    fun forget() {
        reconnectJob?.cancel()
        val s = ws
        ws = null
        s?.close(1000, "Leaving")
        prefs.hubToken = null
        prefs.hubUrl = null
        _link.value = Link.NotPaired
        listener.onHubGone()
    }

    companion object {
        const val DEFAULT_PORT = 18420
    }
}
