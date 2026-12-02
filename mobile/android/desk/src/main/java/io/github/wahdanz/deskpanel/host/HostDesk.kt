package io.github.wahdanz.deskpanel.host

import io.github.wahdanz.deskpanel.displays.LedStatus
import io.github.wahdanz.deskpanel.hub.AdminState
import io.github.wahdanz.deskpanel.hub.Cards
import io.github.wahdanz.deskpanel.hub.DeskGrid
import io.github.wahdanz.deskpanel.hub.LayoutItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID

/** WebSocket connection abstraction so HostDesk stays pure Kotlin and unit-testable. */
interface HostConn {
    fun sendJson(msg: JSONObject)
    fun close()
}

/**
 * Port of app/desk_os.py (DeskOS) for a phone-hosted desk.
 * Call all mutating methods on one serialized executor or under a single lock.
 */
class HostDesk(
    private val storeFile: File,
    var hubName: String,
    private val led: ((scene: String?, prev: String?) -> Unit)? = null,
    private val ledStatus: (() -> LedStatus?)? = null,
    var clock: () -> Long = { System.currentTimeMillis() },
) {
    data class SceneDef(val id: String, val label: String, val mode: String?, val color: String)

    data class DisplayRecord(
        val id: String,
        val name: String,
        val kind: String,
        var role: String = "display",
        val tokenHash: String,
        val joinedAt: Long,
        var seen: Long? = null,
        var alerts: Boolean? = null,
        var captions: Boolean = false,
        val layouts: MutableMap<String, List<LayoutItem>> = mutableMapOf(),
    )

    data class JoinRecord(
        val id: String,
        val name: String,
        val kind: String,
        val ip: String,
        val code: String,
        val createdMs: Long,
        var status: String = "pending",
        var token: String? = null,
        var displayId: String? = null,
    )

    data class TimerState(
        var phase: String = "idle",
        var endsAt: Long = 0L,
        var focusMin: Int = 25,
        var breakMin: Int = 5,
    )

    private val random = SecureRandom()

    val displays: MutableList<DisplayRecord> = mutableListOf()
    val joins: MutableMap<String, JoinRecord> = linkedMapOf()
    val conns: MutableMap<String, HostConn> = linkedMapOf()

    var scene: String? = null
        private set
    var sceneSinceMs: Long = clock()
        private set
    var manual: Boolean = true
        private set
    val timer = TimerState()
    private var beforeTimer: String? = null

    var rulesSettings: HostRules.Settings = HostRules.Settings()
    private var rulesSaved: Boolean = false
    var ruleNow: String? = null
        private set
    var reason: String? = null
        private set
    private var beforeRule: String? = null
    var meetingEndsAt: Long? = null
        private set
    var alerts: List<HostRules.Alert> = emptyList()
        private set
    private val dismissed: MutableSet<String> = mutableSetOf()
    private val phoneMeetings: MutableMap<String, Long> = mutableMapOf()
    private val phoneNext: MutableMap<String, Long> = mutableMapOf()
    private var lastSignals: HostRules.Signals = HostRules.Signals()

    private val _state = MutableStateFlow(AdminState.parse(adminStateMsg()))
    /** Live snapshot for the Host UI on this phone. */
    val state: StateFlow<AdminState> = _state

    private val _localState = MutableStateFlow(stateMsg())
    /**
     * This phone's own desk state message, built on the hub thread. Read this from the UI, never
     * [stateMsg]: that walks the live collections the hub thread changes.
     */
    val localState: StateFlow<JSONObject> = _localState

    init {
        load()
        publishLocalState()
    }

    // --- storage -------------------------------------------------------------------------------

    fun load() {
        if (!storeFile.exists()) return
        val data = runCatching { JSONObject(storeFile.readText()) }.getOrNull() ?: return
        displays.clear()
        val arr = data.optJSONArray("displays")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val hash = obj.optString("tokenHash")
                if (hash.isBlank()) continue
                val layouts = mutableMapOf<String, List<LayoutItem>>()
                val lObj = obj.optJSONObject("layouts")
                if (lObj != null) {
                    val keys = lObj.keys()
                    while (keys.hasNext()) {
                        val sid = keys.next()
                        if (sid in SCENE_IDS) {
                            layouts[sid] = DeskGrid.parse(lObj.optJSONArray(sid))
                        }
                    }
                }
                val role = obj.optString("role").takeIf { it in ROLES } ?: "display"
                val alertsVal = if (obj.has("alerts") && !obj.isNull("alerts")) obj.optBoolean("alerts") else null
                val seenVal = if (obj.has("seen") && !obj.isNull("seen")) obj.optLong("seen") else null
                displays.add(
                    DisplayRecord(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString().replace("-", "").take(12) },
                        name = obj.optString("name").ifBlank { "Display" },
                        kind = obj.optString("kind").takeIf { it in KINDS } ?: "browser",
                        role = role,
                        tokenHash = hash,
                        joinedAt = obj.optLong("joinedAt"),
                        seen = seenVal,
                        alerts = alertsVal,
                        layouts = layouts,
                    ),
                )
            }
        }
        val savedScene = if (data.isNull("scene")) null else data.optString("scene")
        if (savedScene in SCENE_IDS) scene = savedScene
        if (data.has("rules") && !data.isNull("rules")) {
            rulesSettings = HostRules.cleanSettings(data.optJSONObject("rules"))
            rulesSaved = true
        } else if (displays.isNotEmpty()) {
            rulesSettings = rulesSettings.copy(enabled = true)
            rulesSaved = true
        }
    }

    fun save() {
        storeFile.parentFile?.mkdirs()
        val dArr = JSONArray()
        for (d in displays) {
            val obj = JSONObject()
                .put("id", d.id)
                .put("name", d.name)
                .put("kind", d.kind)
                .put("role", d.role)
                .put("tokenHash", d.tokenHash)
                .put("joinedAt", d.joinedAt)
            d.seen?.let { obj.put("seen", it) }
            d.alerts?.let { obj.put("alerts", it) }
            if (d.layouts.isNotEmpty()) {
                val lObj = JSONObject()
                d.layouts.forEach { (sid, items) -> lObj.put(sid, HostLayout.itemsToJson(items)) }
                obj.put("layouts", lObj)
            }
            dArr.put(obj)
        }
        val root = JSONObject()
            .put("displays", dArr)
            .put("scene", scene ?: JSONObject.NULL)
        if (rulesSaved) root.put("rules", rulesSettings.toJson())

        val tmp = File(storeFile.parentFile, "${storeFile.name}.tmp")
        tmp.writeText(root.toString(1))
        tmp.setReadable(false, false)
        tmp.setReadable(true, true)
        tmp.setWritable(false, false)
        tmp.setWritable(true, true)
        if (!tmp.renameTo(storeFile)) {
            storeFile.writeText(root.toString(1))
            tmp.delete()
        }
    }

    // --- joining -------------------------------------------------------------------------------

    private fun expireJoins() {
        val now = clock()
        val expired = joins.values.filter { now - it.createdMs > JOIN_TTL_MS }.map { it.id }
        expired.forEach { joins.remove(it) }
    }

    fun requestJoin(name: String, kind: String, ip: String = ""): JSONObject {
        expireJoins()
        val pending = joins.values.count { it.status == "pending" }
        if (pending >= MAX_PENDING_JOINS) {
            throw IllegalArgumentException("Too many join requests. Try again in a minute.")
        }
        val jid = UUID.randomUUID().toString().replace("-", "")
        val code = (random.nextInt(900_000) + 100_000).toString()
        val cleanName = name.trim().ifBlank { "Display" }.take(40)
        val cleanKind = if (kind in KINDS) kind else "browser"
        joins[jid] = JoinRecord(jid, cleanName, cleanKind, ip, code, clock())
        broadcastAdmin()
        return JSONObject().put("id", jid).put("code", code)
    }

    fun answerJoin(jid: String, allow: Boolean): DisplayRecord? {
        expireJoins()
        val j = joins[jid]
        if (j == null || j.status != "pending") throw NoSuchElementException(jid)
        if (!allow) {
            j.status = "denied"
            broadcastAdmin()
            return null
        }
        val token = randomHex(32)
        val rec = DisplayRecord(
            id = UUID.randomUUID().toString().replace("-", "").take(12),
            name = j.name,
            kind = j.kind,
            role = "display",
            tokenHash = sha256Hex(token),
            joinedAt = clock() / 1000L,
        )
        displays.add(rec)
        if (!rulesSaved) {
            rulesSettings = rulesSettings.copy(enabled = true)
            rulesSaved = true
        }
        save()
        j.status = "allowed"
        j.token = token
        j.displayId = rec.id
        broadcastState()
        return rec
    }

    fun joinStatus(jid: String): JSONObject {
        expireJoins()
        val j = joins[jid] ?: return JSONObject().put("status", "expired")
        return when (j.status) {
            "allowed" -> {
                joins.remove(jid)
                JSONObject().put("status", "allowed").put("token", j.token).put("hub", hubName)
            }
            "denied" -> {
                joins.remove(jid)
                JSONObject().put("status", "denied")
            }
            else -> JSONObject().put("status", "pending").put("code", j.code)
        }
    }

    fun displayForToken(token: String?): DisplayRecord? {
        if (token.isNullOrEmpty()) return null
        val h = sha256Bytes(token)
        return displays.firstOrNull { MessageDigest.isEqual(hexToBytes(it.tokenHash), h) }
    }

    fun removeDisplay(displayId: String) {
        displays.removeAll { it.id == displayId }
        phoneMeetings.remove(displayId)
        phoneNext.remove(displayId)
        save()
        val conn = conns.remove(displayId)
        runCatching { conn?.close() }
        broadcastState()
    }

    // --- connections ---------------------------------------------------------------------------

    fun connect(display: DisplayRecord, conn: HostConn) {
        val old = conns.put(display.id, conn)
        if (old != null && old !== conn) {
            runCatching { old.close() }
        }
        display.seen = clock() / 1000L
        send(display.id, stateMsg(display))
        send(display.id, layoutMsg(display))
        broadcastState()
    }

    fun disconnect(displayId: String, conn: HostConn) {
        if (conns[displayId] === conn) {
            conns.remove(displayId)
            broadcastState()
        }
    }

    private fun send(displayId: String, msg: JSONObject) {
        val c = conns[displayId] ?: return
        try {
            c.sendJson(msg)
        } catch (_: Exception) {
            conns.remove(displayId)
        }
    }

    fun broadcastState() {
        val byId = displays.associateBy { it.id }
        for (id in conns.keys.toList()) {
            send(id, stateMsg(byId[id]))
        }
        broadcastAdmin()
    }

    fun broadcastAdmin() {
        publishLocalState()
        val byId = displays.associateBy { it.id }
        val remoteIds = conns.keys.toList().filter { byId[it]?.role == "remote" }
        if (remoteIds.isNotEmpty()) {
            val msg = adminStateMsg()
            for (id in remoteIds) send(id, msg)
        }
    }

    fun broadcastLayouts() {
        val byId = displays.associateBy { it.id }
        for (id in conns.keys.toList()) {
            val d = byId[id] ?: continue
            send(id, layoutMsg(d))
        }
    }

    private fun publishLocalState() {
        _state.value = AdminState.parse(adminStateMsg())
        _localState.value = stateMsg()
    }

    // --- messages ------------------------------------------------------------------------------

    fun sceneInfo(sid: String?): SceneDef? = SCENES.firstOrNull { it.id == sid }

    fun getsAlerts(display: DisplayRecord?): Boolean {
        if (display == null) return true
        return display.alerts ?: (display.kind == "android")
    }

    fun stateMsg(display: DisplayRecord? = null): JSONObject {
        val visibleAlerts = if (getsAlerts(display)) {
            alerts.filter { it.id !in dismissed }.map { it.toJson() }
        } else {
            emptyList()
        }
        val scenesArr = JSONArray().apply {
            for (s in SCENES) {
                put(
                    JSONObject()
                        .put("id", s.id)
                        .put("label", s.label)
                        .put("mode", s.mode ?: JSONObject.NULL)
                        .put("color", s.color),
                )
            }
        }
        val displaysArr = JSONArray().apply {
            put(JSONObject().put("name", "LED panel").put("kind", "led").put("online", JSONObject.NULL))
            for (d in displays) {
                put(JSONObject().put("name", d.name).put("kind", d.kind).put("online", d.id in conns))
            }
        }
        val autoObj = if (ruleNow != null && !manual) {
            JSONObject().put("rule", ruleNow).put("reason", reason ?: JSONObject.NULL)
        } else {
            JSONObject.NULL
        }
        val meetingObj = meetingEndsAt?.let { ends ->
            JSONObject().put("title", "").put("endsAt", ends).put("source", "phone")
        } ?: JSONObject.NULL

        val msg = JSONObject()
            .put("type", "state")
            .put("hub", hubName)
            .put("scene", scene ?: JSONObject.NULL)
            .put("mode", sceneInfo(scene)?.mode ?: JSONObject.NULL)
            .put("manual", manual)
            .put("since", sceneSinceMs)
            .put("scenes", scenesArr)
            .put(
                "timer",
                JSONObject()
                    .put("phase", timer.phase)
                    .put("endsAt", timer.endsAt)
                    .put("focusMin", timer.focusMin)
                    .put("breakMin", timer.breakMin),
            )
            .put("auto", autoObj)
            .put("meeting", meetingObj)
            .put("alerts", JSONArray(visibleAlerts))
            .put("buzz", rulesSettings.alertBuzz)
            .put("displays", displaysArr)
        ledStatus?.invoke()?.let { l ->
            val prev = l.preview ?: l.nowPlayingGif?.let { "/gifs/$it" } ?: ""
            msg.put(
                "led",
                JSONObject()
                    .put("connected", l.connected)
                    .put("powerOn", l.powerOn)
                    .put("brightness", l.brightness ?: JSONObject.NULL)
                    .put("name", l.name ?: "")
                    .put("nowPlaying", l.nowPlaying ?: "")
                    .put("preview", prev),
            )
        }
        if (display != null) {
            msg.put("you", JSONObject().put("id", display.id).put("name", display.name).put("role", display.role))
        }
        return msg
    }

    fun itemsFor(display: DisplayRecord, sceneId: String?): List<LayoutItem> =
        display.layouts[sceneId ?: "coding"] ?: HostLayout.defaultItems(sceneId, display.kind)

    fun layoutMsg(display: DisplayRecord): JSONObject {
        val items = itemsFor(display, scene)
        val cards = items.map { it.card }.filter { it in Cards.IDS }
        return JSONObject()
            .put("type", "layout")
            .put("scene", scene ?: JSONObject.NULL)
            .put("page", SCENE_PAGE[scene ?: ""] ?: "home")
            .put("items", HostLayout.itemsToJson(items))
            .put("cards", JSONArray(cards))
            .put("deck", JSONArray())
    }

    fun setLayout(displayId: String, sceneId: String, itemsRaw: Any?) {
        if (sceneId !in SCENE_IDS) throw IllegalArgumentException("Unknown scene")
        val d = displays.firstOrNull { it.id == displayId } ?: throw NoSuchElementException(displayId)
        if (itemsRaw == null || itemsRaw === JSONObject.NULL) {
            d.layouts.remove(sceneId)
        } else {
            d.layouts[sceneId] = HostLayout.cleanItems(itemsRaw, d.kind)
        }
        save()
        if (sceneId == (scene ?: "coding")) {
            send(displayId, layoutMsg(d))
        }
        broadcastAdmin()
    }

    fun publicJson(): JSONObject {
        expireJoins()
        val st = stateMsg()
        st.remove("type")
        val dList = JSONArray()
        for (d in displays) {
            val lObj = JSONObject()
            for (sid in SCENE_IDS) {
                lObj.put(sid, HostLayout.itemsToJson(itemsFor(d, sid)))
            }
            dList.put(
                JSONObject()
                    .put("id", d.id)
                    .put("name", d.name)
                    .put("kind", d.kind)
                    .put("role", d.role)
                    .put("online", d.id in conns)
                    .put("seen", d.seen ?: JSONObject.NULL)
                    .put("alerts", getsAlerts(d))
                    .put("layouts", lObj)
                    .put("custom", JSONArray(d.layouts.keys.sorted())),
            )
        }
        val jList = JSONArray()
        for (j in joins.values) {
            if (j.status == "pending") {
                jList.put(
                    JSONObject()
                        .put("id", j.id)
                        .put("name", j.name)
                        .put("kind", j.kind)
                        .put("code", j.code)
                        .put("ip", j.ip),
                )
            }
        }
        return st
            .put("displayList", dList)
            .put("catalog", HostLayout.catalogJson())
            .put("joins", jList)
            .put("deck", JSONArray())
            .put("rules", rulesSettings.toJson())
            .put("ruleList", HostRules.ruleListJson())
            .put("ruleNow", ruleNow ?: JSONObject.NULL)
            .put("reason", reason ?: JSONObject.NULL)
    }

    fun adminStateMsg(): JSONObject = publicJson().put("type", "admin_state")

    // --- desk state & timer --------------------------------------------------------------------

    fun setScene(next: String?, manual: Boolean = true, fromTimer: Boolean = false) {
        if (next != null && next !in SCENE_IDS) throw IllegalArgumentException("Unknown scene")
        if (manual && !fromTimer && timer.phase != "idle") {
            cancelTimer()
        }
        val prev = scene
        scene = next
        this.manual = manual
        sceneSinceMs = clock()
        save()
        broadcastState()
        if (prev != next) {
            broadcastLayouts()
            runCatching { led?.invoke(next, prev) }
        }
    }

    fun startTimer(focusMin: Int? = null, breakMin: Int? = null) {
        cancelTimer()
        if (focusMin != null && focusMin in 1..180) timer.focusMin = focusMin
        if (breakMin != null && breakMin in 1..180) timer.breakMin = breakMin
        if (scene !in setOf("focus", "break")) beforeTimer = scene
        enterPhase("focus")
    }

    fun stopTimer() {
        if (timer.phase == "idle") return
        cancelTimer()
        setScene(beforeTimer, manual = true, fromTimer = true)
    }

    private fun cancelTimer() {
        timer.phase = "idle"
        timer.endsAt = 0L
    }

    private fun enterPhase(phase: String) {
        val mins = if (phase == "focus") timer.focusMin else timer.breakMin
        timer.phase = phase
        timer.endsAt = clock() + mins * 60_000L
        setScene(phase, manual = false, fromTimer = true)
    }

    /** Advance the timer if its phase ended. Call every second from the host loop (and in tests). */
    fun tickTimer() {
        if (timer.phase == "idle") return
        if (clock() < timer.endsAt) return
        if (timer.phase == "focus") {
            enterPhase("break")
        } else {
            cancelTimer()
            setScene(beforeTimer, manual = true, fromTimer = true)
        }
    }

    // --- rules & signals -----------------------------------------------------------------------

    fun updateRules(patch: JSONObject?) {
        if (patch == null) throw IllegalArgumentException("Send the rule settings as an object")
        val cur = rulesSettings.toJson()
        val keys = patch.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k == "rules") {
                val merged = cur.getJSONObject("rules")
                val pRules = patch.optJSONObject("rules")
                if (pRules != null) {
                    val rk = pRules.keys()
                    while (rk.hasNext()) {
                        val r = rk.next()
                        merged.put(r, pRules.get(r))
                    }
                }
            } else {
                cur.put(k, patch.get(k))
            }
        }
        rulesSettings = HostRules.cleanSettings(cur)
        rulesSaved = true
        save()
        evaluate()
        broadcastState()
    }

    fun setDisplayAlerts(displayId: String, on: Boolean) {
        val d = displays.firstOrNull { it.id == displayId } ?: throw NoSuchElementException(displayId)
        d.alerts = on
        save()
        broadcastState()
    }

    fun setDisplayCaptions(displayId: String, on: Boolean) {
        val d = displays.firstOrNull { it.id == displayId } ?: throw NoSuchElementException(displayId)
        d.captions = on
        save()
        broadcastState()
    }

    private val captionSeq = mutableMapOf<String, Long>()

    /**
     * Validate, deduplicate, and fan out `ai.transcription` events to authorized displays only.
     * Pass `sender = null` when originating from the host phone itself.
     */
    fun handleTranscription(sender: DisplayRecord?, msg: JSONObject): Boolean {
        val sessionId = msg.optString("sessionId", "").trim().take(64)
        if (sessionId.isEmpty()) return false
        val seq = msg.optLong("sequence", -1L)
        if (seq < 0L) return false
        val prev = captionSeq[sessionId] ?: -1L
        if (seq <= prev) return false
        captionSeq[sessionId] = seq
        if (captionSeq.size > 16) {
            captionSeq.keys.firstOrNull { it != sessionId }?.let { captionSeq.remove(it) }
        }
        val stateStr = msg.optString("state", "listening").trim().take(16)
        val out = JSONObject().apply {
            put("type", "ai.transcription")
            put("sessionId", sessionId)
            put("sequence", seq)
            put("text", msg.optString("text", "").take(2000))
            put("language", msg.optString("language", "").take(16))
            put("isFinal", msg.optBoolean("isFinal", false))
            put("timestamp", msg.optLong("timestamp", clock()))
            put("state", if (stateStr in setOf("listening", "paused", "stopped", "loading", "error")) stateStr else "listening")
            put("source", msg.optString("source", sender?.name ?: hubName).take(40))
            val mid = msg.optString("modelId", "")
            if (mid.isNotEmpty()) put("modelId", mid.take(40))
            val bk = msg.optString("backend", "")
            if (bk.isNotEmpty()) put("backend", bk.take(24))
        }
        val byId = displays.associateBy { it.id }
        for (id in conns.keys.toList()) {
            if (id == sender?.id) continue
            val target = byId[id] ?: continue
            if (target.captions) send(id, out)
        }
        return true
    }

    fun setDisplayRole(displayId: String, role: String) {
        if (role !in ROLES) throw IllegalArgumentException("Unknown role")
        val d = displays.firstOrNull { it.id == displayId } ?: throw NoSuchElementException(displayId)
        d.role = role
        save()
        broadcastState()
    }

    /** Feed this host phone's own calendar meeting/next-meeting timestamps (no titles). */
    fun setHostMeeting(endsAtMs: Long?, nextStartsAtMs: Long?) {
        val nowMs = clock()
        if (endsAtMs != null && endsAtMs > nowMs) {
            phoneMeetings[HOST_SIGNAL_ID] = minOf(endsAtMs, nowMs + 8 * 3600_000L)
        } else {
            phoneMeetings.remove(HOST_SIGNAL_ID)
        }
        if (nextStartsAtMs != null && nextStartsAtMs > nowMs - 60_000L && nextStartsAtMs < nowMs + 24 * 3600_000L) {
            phoneNext[HOST_SIGNAL_ID] = nextStartsAtMs
        } else {
            phoneNext.remove(HOST_SIGNAL_ID)
        }
    }

    fun handleSignal(display: DisplayRecord, msg: JSONObject) {
        val nowMs = clock()
        when (msg.optString("kind")) {
            "meeting" -> {
                val active = msg.optBoolean("active", false)
                val ends = msg.optLong("endsAt", 0L)
                if (active && ends > nowMs) {
                    phoneMeetings[display.id] = minOf(ends, nowMs + 8 * 3600_000L)
                } else {
                    phoneMeetings.remove(display.id)
                }
                evaluate()
            }
            "meeting_next" -> {
                val starts = msg.optLong("startsAt", 0L)
                if (starts > nowMs - 60_000L && starts < nowMs + 24 * 3600_000L) {
                    phoneNext[display.id] = starts
                } else {
                    phoneNext.remove(display.id)
                }
                evaluate()
            }
        }
    }

    fun evaluate(signals: HostRules.Signals? = null) {
        if (signals != null) lastSignals = signals
        val nowMs = clock()
        phoneMeetings.entries.removeAll { it.value <= nowMs }
        phoneNext.entries.removeAll { it.value <= nowMs - 60_000L }

        val names = displays.associate { it.id to it.name } + (HOST_SIGNAL_ID to hubName)
        val sig = HostRules.Signals(
            minuteOfDay = lastSignals.minuteOfDay,
            phoneMeetings = (phoneMeetings.keys.map { names[it] ?: "a phone" } + lastSignals.phoneMeetings).distinct(),
            phoneNext = phoneNext.values.toList() + lastSignals.phoneNext,
        )

        val top = HostRules.activeRule(sig, rulesSettings)
        val rid = top?.first?.id
        val beforeReason = reason
        val beforeMeeting = meetingEndsAt
        val beforeAlerts = alerts

        meetingEndsAt = phoneMeetings.values.maxOrNull()
        alerts = HostRules.meetingSoonAlerts(sig, rulesSettings, nowMs)
        val activeIds = alerts.map { it.id }.toSet()
        dismissed.retainAll(activeIds)

        val timerOn = timer.phase != "idle"
        if (timerOn && rid != "meeting") {
            // Focus timer outranks Night; its start is seen after the timer ends.
        } else if (rid != ruleNow) {
            val prev = ruleNow
            ruleNow = rid
            reason = top?.second
            if (rid != null) {
                if (prev == null) {
                    beforeRule = if (timerOn) beforeTimer else scene
                }
                if (timerOn) cancelTimer()
                setScene(top.first.scene, manual = false)
            } else {
                val prevScene = HostRules.RULES.firstOrNull { it.id == prev }?.scene
                if (!manual && scene == prevScene) {
                    setScene(beforeRule, manual = true)
                }
                beforeRule = null
            }
            broadcastState()
            return
        }
        if (top != null) reason = top.second
        if (reason != beforeReason || meetingEndsAt != beforeMeeting || alerts != beforeAlerts) {
            broadcastState()
        }
    }

    // --- taps & remote admin -------------------------------------------------------------------

    fun handleTap(display: DisplayRecord, msg: JSONObject) {
        when (msg.optString("kind")) {
            "scene" -> {
                val sid = if (msg.isNull("scene")) null else msg.optString("scene").ifBlank { null }
                if (sid == null || sid in SCENE_IDS) setScene(sid)
            }
            "mode" -> {
                val mode = if (msg.isNull("mode")) null else msg.optString("mode").ifBlank { null }
                if (mode == null || mode in MODE_TO_SCENE) {
                    setScene(if (mode == null) null else MODE_TO_SCENE[mode])
                }
            }
            "timer" -> when (msg.optString("action")) {
                "start" -> startTimer(optMinutes(msg, "focusMin"), optMinutes(msg, "breakMin"))
                "stop" -> stopTimer()
            }
            "alert" -> {
                val id = msg.optString("id")
                if (msg.optString("action") == "dismiss" && alerts.any { it.id == id }) {
                    dismissed.add(id)
                    broadcastState()
                }
            }
        }
    }

    fun dismissAlert(id: String) {
        if (alerts.any { it.id == id }) {
            dismissed.add(id)
            broadcastState()
        }
    }

    fun handleAdmin(display: DisplayRecord, msg: JSONObject) {
        if (display.role != "remote") {
            send(display.id, JSONObject().put("type", "admin_error").put("error", "Remote rights needed"))
            return
        }
        val action = msg.optString("action")
        try {
            when (action) {
                "join" -> answerJoin(msg.optString("id"), msg.optBoolean("allow", false))
                "layout" -> setLayout(
                    msg.optString("display"),
                    msg.optString("scene"),
                    if (msg.has("items") && !msg.isNull("items")) msg.get("items") else null,
                )
                "alerts" -> setDisplayAlerts(msg.optString("display"), msg.optBoolean("on", false))
                "rules" -> updateRules(msg.optJSONObject("patch"))
                "remove" -> {
                    val targetId = msg.optString("display")
                    val target = displays.firstOrNull { it.id == targetId } ?: throw NoSuchElementException(targetId)
                    if (target.role == "remote") throw IllegalArgumentException("Only the host can remove a remote")
                    removeDisplay(targetId)
                }
                else -> throw IllegalArgumentException("Unknown admin action")
            }
        } catch (_: NoSuchElementException) {
            val err = if (action == "join") "This request expired. Ask the display to try again." else "No such display"
            send(display.id, JSONObject().put("type", "admin_error").put("error", err))
        } catch (e: IllegalArgumentException) {
            send(display.id, JSONObject().put("type", "admin_error").put("error", e.message ?: "Invalid request"))
        }
    }

    private fun optMinutes(obj: JSONObject, key: String): Int? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val n = runCatching { obj.getInt(key) }.getOrNull() ?: return null
        return n.takeIf { it in 1..180 }
    }

    private fun randomHex(bytes: Int): String {
        val buf = ByteArray(bytes)
        random.nextBytes(buf)
        return buf.joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val JOIN_TTL_MS = 120_000L
        const val MAX_PENDING_JOINS = 5
        private const val HOST_SIGNAL_ID = "__host__"

        val KINDS = setOf("android", "browser")
        val ROLES = setOf("display", "remote")

        val SCENES: List<SceneDef> = listOf(
            SceneDef("coding", "Coding", "coding", "#3B82F6"),
            SceneDef("meeting", "Meeting", "on_air", "#EF4444"),
            SceneDef("focus", "Focus", "focus", "#A855F7"),
            SceneDef("break", "Break", "break", "#F59E0B"),
            SceneDef("away", "Away", null, "#64748B"),
            SceneDef("night", "Night", null, "#6366F1"),
        )
        val SCENE_IDS: Set<String> = SCENES.map { it.id }.toSet()
        val MODE_TO_SCENE: Map<String, String> = mapOf(
            "coding" to "coding",
            "on_air" to "meeting",
            "focus" to "focus",
            "break" to "break",
        )
        val SCENE_PAGE: Map<String, String> = mapOf("focus" to "focus")

        fun sha256Bytes(s: String): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))

        fun sha256Hex(s: String): String =
            sha256Bytes(s).joinToString("") { "%02x".format(it) }

        fun hexToBytes(hex: String): ByteArray {
            if (hex.length % 2 != 0) return ByteArray(0)
            return ByteArray(hex.length / 2) { i ->
                hex.substring(i * 2, i * 2 + 2).toIntOrNull(16)?.toByte() ?: 0
            }
        }
    }
}
