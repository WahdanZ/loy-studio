package io.github.wahdanz.deskpanel.server

import io.github.wahdanz.deskpanel.data.DeckButton
import io.github.wahdanz.deskpanel.data.MacFeed
import io.github.wahdanz.deskpanel.data.MacFeedJson
import io.github.wahdanz.deskpanel.data.PairedClient
import io.github.wahdanz.deskpanel.data.Prefs
import io.github.wahdanz.deskpanel.displays.ThisPhoneDisplay
import io.github.wahdanz.deskpanel.logic.DeskMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

data class ServerState(
    val running: Boolean = false,
    val address: String? = null,
    val pairingCode: String = "",
    val clients: List<String> = emptyList(),
    val error: String? = null,
)

/** What a hub (LOY Studio on the Mac) sends us. Called on a server thread. */
interface HubBridge {
    /** cards = null: back to this phone's own layout. deck = null: keep the deck. */
    fun onLayout(cards: Set<String>?, deck: List<DeckButton>?)
    fun onFeed(feed: MacFeed)
}

/**
 * The Wi-Fi Display API (docs/display-api.md): lets LOY Studio on the Mac, or another Desk Panel,
 * add this phone as a display and set its mode. Off by default. Pairing needs the 6-digit code
 * shown in Settings; after that every call needs the token. Never serves calendar data.
 */
class DisplayApiServer(
    private val prefs: Prefs,
    private val phone: ThisPhoneDisplay,
    private val appVersion: String,
    private val bridge: HubBridge,
) {
    private val _state = MutableStateFlow(ServerState(pairingCode = prefs.pairingCode, clients = prefs.pairedClients.map { it.name }))
    val state: StateFlow<ServerState> = _state

    @Volatile private var socket: ServerSocket? = null
    private val pool = Executors.newFixedThreadPool(6) { r -> Thread(r, "desk-api-conn").apply { isDaemon = true } }
    private val failedPairs = ArrayDeque<Long>()
    private val random = SecureRandom()

    /** Taps waiting for the hub (deck buttons, modes, media keys), picked up by GET /events. */
    private val events = LinkedBlockingQueue<JSONObject>(64)
    @Volatile private var lastHubPollAt = 0L

    /** A hub polled /events in the last minute: it will see what we post. */
    val hubListening: Boolean get() = System.currentTimeMillis() - lastHubPollAt < 60_000

    /** Queue an event for the hub. Dropped when no hub is listening, so old taps never run later. */
    fun postEvent(event: JSONObject) {
        if (!hubListening) return
        event.put("at", System.currentTimeMillis())
        while (!events.offer(event)) events.poll()
    }

    @Synchronized
    fun start() {
        if (socket != null) return
        try {
            val s = ServerSocket()
            s.reuseAddress = true
            s.bind(InetSocketAddress(PORT))
            socket = s
            thread(name = "desk-api", isDaemon = true) {
                while (!s.isClosed) {
                    val c = try {
                        s.accept()
                    } catch (_: IOException) {
                        break
                    }
                    pool.execute { handle(c) }
                }
            }
            publish(running = true, error = null)
        } catch (e: IOException) {
            publish(running = false, error = "Can't open port $PORT: ${e.message}")
        }
    }

    @Synchronized
    fun stop() {
        try {
            socket?.close()
        } catch (_: IOException) {
        }
        socket = null
        publish(running = false, error = null)
    }

    fun forgetClients() {
        prefs.pairedClients = emptyList()
        publish()
    }

    fun refreshAddress() = publish()

    private fun publish(running: Boolean = _state.value.running, error: String? = _state.value.error) {
        _state.value = ServerState(
            running = running,
            address = if (running) localIp()?.let { "http://$it:$PORT" } else null,
            pairingCode = prefs.pairingCode,
            clients = prefs.pairedClients.map { it.name },
            error = error,
        )
    }

    // --- HTTP ----------------------------------------------------------------------------------

    private class Request(val method: String, val path: String, val query: String, val headers: Map<String, String>, val body: String)

    private fun handle(c: Socket) {
        c.use { sock ->
            try {
                sock.soTimeout = 5_000
                val req = read(BufferedInputStream(sock.getInputStream())) ?: return
                val (code, json) = route(req)
                val body = json.toString().toByteArray()
                val head = "HTTP/1.1 $code ${reason(code)}\r\n" +
                    "Content-Type: application/json; charset=utf-8\r\n" +
                    "Content-Length: ${body.size}\r\n" +
                    "Cache-Control: no-store\r\n" +
                    "Connection: close\r\n\r\n"
                sock.getOutputStream().apply {
                    write(head.toByteArray())
                    write(body)
                    flush()
                }
            } catch (_: Exception) {
                // a broken or slow client: drop it
            }
        }
    }

    private fun read(input: BufferedInputStream): Request? {
        val head = ByteArrayOutputStream()
        var last4 = 0
        while (true) {
            val b = input.read()
            if (b < 0) return null
            head.write(b)
            last4 = (last4 shl 8) or b
            if (last4 == 0x0D0A0D0A) break
            if (head.size() > MAX_HEAD) return null
        }
        val lines = head.toString(Charsets.ISO_8859_1.name()).split("\r\n")
        val parts = lines.first().split(" ")
        if (parts.size < 2) return null
        val headers = lines.drop(1).mapNotNull { l ->
            val i = l.indexOf(':')
            if (i <= 0) null else l.substring(0, i).trim().lowercase() to l.substring(i + 1).trim()
        }.toMap()
        val len = headers["content-length"]?.toIntOrNull() ?: 0
        if (len !in 0..MAX_BODY) return null
        val body = ByteArray(len)
        var off = 0
        while (off < len) {
            val n = input.read(body, off, len - off)
            if (n < 0) return null
            off += n
        }
        return Request(parts[0].uppercase(), parts[1].substringBefore('?'), parts[1].substringAfter('?', ""), headers, String(body, Charsets.UTF_8))
    }

    private fun route(r: Request): Pair<Int, JSONObject> {
        val path = r.path.trimEnd('/')
        return when {
            r.method == "GET" && path == "/api/v1/info" -> 200 to info()
            r.method == "POST" && path == "/api/v1/pair" -> pair(r)
            path in AUTH_PATHS -> {
                if (!authorized(r)) return 401 to error("Pair first: POST /api/v1/pair with the code shown on the phone.")
                when {
                    r.method == "GET" && path == "/api/v1/status" -> 200 to status()
                    r.method == "POST" && path == "/api/v1/mode" -> setMode(r)
                    r.method == "POST" && path == "/api/v1/layout" -> setLayout(r)
                    r.method == "POST" && path == "/api/v1/feed" -> feed(r)
                    r.method == "GET" && path == "/api/v1/events" -> waitEvents(r)
                    else -> 405 to error("Method not allowed")
                }
            }
            else -> 404 to error("Not found")
        }
    }

    private fun info() = JSONObject()
        .put("api", API_VERSION)
        .put("app", "Desk Panel")
        .put("version", appVersion)
        .put("name", prefs.settings.value.deviceName)
        .put("kind", "android-phone")
        .put("modes", JSONArray(DeskMode.entries.map { it.id }))
        .put("features", JSONArray(listOf("mode", "layout", "feed", "events")))
        .put("cards", JSONArray(CARD_IDS))

    private fun status(): JSONObject {
        val mode = phone.status.value.mode
        return JSONObject()
            .put("name", prefs.settings.value.deviceName)
            .put("mode", mode?.id ?: JSONObject.NULL)
            .put("modeLabel", mode?.label ?: JSONObject.NULL)
    }

    private fun setMode(r: Request): Pair<Int, JSONObject> {
        val json = runCatching { JSONObject(r.body) }.getOrNull() ?: return 400 to error("Send JSON: {\"mode\": \"on_air\"}")
        val id = if (json.isNull("mode")) null else json.optString("mode")
        val mode = DeskMode.fromId(id)
        if (id != null && mode == null) return 400 to error("Unknown mode. Use one of: ${DeskMode.entries.joinToString { it.id }}, or null.")
        phone.set(mode)
        return 200 to status()
    }

    private fun setLayout(r: Request): Pair<Int, JSONObject> {
        val json = runCatching { JSONObject(r.body) }.getOrNull() ?: return 400 to error("Send JSON: {\"cards\": [\"clock\", ...]}")
        val cards = if (!json.has("cards") || json.isNull("cards")) null
        else json.optJSONArray("cards")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it in CARD_IDS }.toSet() }
            ?: return 400 to error("cards must be a list of card ids, or null")
        val deck = if (json.has("deck")) MacFeedJson.parseDeck(json.optJSONArray("deck")) else null
        bridge.onLayout(cards, deck)
        return 200 to JSONObject().put("ok", true)
    }

    private fun feed(r: Request): Pair<Int, JSONObject> {
        val json = runCatching { JSONObject(r.body) }.getOrNull() ?: return 400 to error("Send JSON")
        bridge.onFeed(MacFeedJson.parse(json, System.currentTimeMillis()))
        return 200 to JSONObject().put("ok", true)
    }

    /** Long poll: waits up to `wait` seconds (max 25) for taps on the phone. */
    private fun waitEvents(r: Request): Pair<Int, JSONObject> {
        lastHubPollAt = System.currentTimeMillis()
        val wait = r.query.split('&').firstOrNull { it.startsWith("wait=") }?.substringAfter('=')?.toLongOrNull()?.coerceIn(0, 25) ?: 0
        val out = JSONArray()
        val first = events.poll(wait, TimeUnit.SECONDS)
        lastHubPollAt = System.currentTimeMillis()
        val now = lastHubPollAt
        (listOfNotNull(first) + generateSequence { events.poll() }.take(32).toList())
            .filter { now - it.optLong("at") < 30_000 }
            .forEach { out.put(it) }
        return 200 to JSONObject().put("events", out)
    }

    @Synchronized
    private fun pair(r: Request): Pair<Int, JSONObject> {
        val now = System.currentTimeMillis()
        while (failedPairs.isNotEmpty() && now - failedPairs.first() > 60_000) failedPairs.removeFirst()
        if (failedPairs.size >= MAX_FAILED_PAIRS) return 429 to error("Too many wrong codes. Wait a minute.")
        val json = runCatching { JSONObject(r.body) }.getOrNull() ?: JSONObject()
        val code = json.optString("code").filter(Char::isDigit)
        if (!same(code, prefs.pairingCode)) {
            failedPairs.addLast(now)
            return 403 to error("Wrong code")
        }
        val client = json.optString("client").trim().take(40).ifBlank { "Unnamed app" }
        val token = ByteArray(32).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        prefs.pairedClients = (prefs.pairedClients + PairedClient(client, token, now)).takeLast(MAX_CLIENTS)
        prefs.newPairingCode()
        publish()
        return 200 to JSONObject().put("token", token).put("name", prefs.settings.value.deviceName).put("api", API_VERSION)
    }

    private fun authorized(r: Request): Boolean {
        val token = r.headers["authorization"]?.removePrefix("Bearer ")?.trim().orEmpty()
        if (token.isEmpty()) return false
        return prefs.pairedClients.any { same(it.token, token) }
    }

    private fun same(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

    private fun error(msg: String) = JSONObject().put("error", msg)

    private fun reason(code: Int) = when (code) {
        200 -> "OK"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"
        404 -> "Not Found"; 405 -> "Method Not Allowed"; 429 -> "Too Many Requests"; else -> "Error"
    }

    companion object {
        const val PORT = 8787
        const val API_VERSION = 1
        private const val MAX_HEAD = 8 * 1024
        private const val MAX_BODY = 4 * 1024
        private const val MAX_FAILED_PAIRS = 5
        private const val MAX_CLIENTS = 8
        private val AUTH_PATHS = setOf("/api/v1/status", "/api/v1/mode", "/api/v1/layout", "/api/v1/feed", "/api/v1/events")

        /** Every card a hub may turn on or off (POST /api/v1/layout). */
        val CARD_IDS = listOf(
            "clock", "mode", "meeting", "weather", "displays", "controls",
            "pomodoro", "notes", "music",
            "mac_stats", "mac_music", "mac_sessions", "deck",
        )

        /** This phone's Wi-Fi address, e.g. 192.168.1.20. */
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
