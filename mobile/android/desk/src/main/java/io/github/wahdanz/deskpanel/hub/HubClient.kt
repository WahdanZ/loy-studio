package io.github.wahdanz.deskpanel.hub

import io.github.wahdanz.deskpanel.data.Prefs
import io.github.wahdanz.deskpanel.security.PairingQrUri
import io.github.wahdanz.deskpanel.security.PinMismatchException
import io.github.wahdanz.deskpanel.security.SpkiSas
import io.github.wahdanz.deskpanel.security.TlsPinning
import io.github.wahdanz.deskpanel.security.VaultHealth
import io.github.wahdanz.deskpanel.server.HttpJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * The live link to the Desk OS hub (LOY Studio on the Mac, docs/desk-os.md & ADR-001).
 * Supports both legacy LAN pairing and PR 1B authenticated WSS + SPKI certificate pinning.
 *
 * Security invariants:
 * - Never silently downgrades a securely paired (`requireTls = true`) hub to plaintext `http://`/`ws://`.
 * - Never uses a trust-all certificate manager.
 * - Fails closed on certificate pin mismatch, host identity change, expiry, or revocation.
 */
class HubClient(private val prefs: Prefs, private val scope: CoroutineScope, private val listener: Listener) {

    interface Listener {
        fun onHubState(state: JSONObject)
        fun onHubLayout(layout: JSONObject)
        fun onHubFeed(feed: JSONObject)
        fun onHubAdminState(state: JSONObject) {}
        fun onHubAdminError(error: String) {}
        fun onHubTranscription(event: JSONObject) {}
        fun onHubCommandResult(result: JSONObject) {}
        fun onHubMeetingImport(result: JSONObject) {}
        fun onHubGone()
    }

    sealed interface Link {
        data object NotPaired : Link
        data class Joining(
            val code: String,
            val sasBound: Boolean = false,
            val spkiFingerprint: String? = null,
        ) : Link
        data object Connecting : Link
        data class Connected(
            val hub: String,
            val secure: Boolean = false,
            val capabilities: HubCapabilities = HubCapabilities.LEGACY_DEFAULT,
        ) : Link
        data class Offline(val reason: String) : Link
        data class CertMismatch(val expectedSpki: String, val observedSpki: String?) : Link
        data class HostIdentityChanged(val hubName: String, val observedSpki: String?) : Link
        data object PairingExpired : Link
        data object Revoked : Link
        data class MigrationRequired(val reason: String) : Link
    }

    private val _link = MutableStateFlow<Link>(initialLinkState())
    val link: StateFlow<Link> = _link

    private val _capabilities = MutableStateFlow(HubCapabilities.LEGACY_DEFAULT)
    val capabilities: StateFlow<HubCapabilities> = _capabilities

    private val _adaptiveContext = MutableStateFlow<AdaptiveContextState?>(null)
    val adaptiveContext: StateFlow<AdaptiveContextState?> = _adaptiveContext

    private val _eventTimeline = MutableStateFlow(EventTimelineState())
    val eventTimeline: StateFlow<EventTimelineState> = _eventTimeline

    private val _commandFeedback = MutableStateFlow<String?>(null)
    val commandFeedback: StateFlow<String?> = _commandFeedback

    private val _devState = MutableStateFlow(DevHubState())
    val devState: StateFlow<DevHubState> = _devState

    private val _notificationInbox = MutableStateFlow(NotificationInboxState())
    val notificationInbox: StateFlow<NotificationInboxState> = _notificationInbox

    private val _syncedDeckLayout = MutableStateFlow(
        SyncedDeckLayoutParser.restorePersisted(prefs.syncedDeckLayoutJson),
    )
    val syncedDeckLayout: StateFlow<SyncedDeckLayout?> = _syncedDeckLayout

    /** Experimental native macOS Touch Bar mirror decoded off-UI-thread (when LOY_EXPERIMENTAL_NATIVE_TOUCHBAR=1). */
    private val _nativeTouchBarPng = MutableStateFlow<ByteArray?>(null)
    val nativeTouchBarPng: StateFlow<ByteArray?> = _nativeTouchBarPng
    private val _nativeTouchBarAxTrusted = MutableStateFlow(false)
    val nativeTouchBarAxTrusted: StateFlow<Boolean> = _nativeTouchBarAxTrusted

    /** Live authorized private caption stream from the Mac hub (cleared immediately on stop or scope revocation). */
    data class RemoteCaptionState(
        val sessionId: String,
        val text: String,
        val language: String,
        val source: String,
        val state: String,
        val modelId: String,
        val isFinal: Boolean,
    )
    private val _remoteCaption = MutableStateFlow<RemoteCaptionState?>(null)
    val remoteCaption: StateFlow<RemoteCaptionState?> = _remoteCaption

    /** Opt-in authorized personal meeting summary pushed from Mac (never shown automatically in StandBy; cleared on revoke). */
    data class MeetingSummaryAction(
        val itemId: String,
        val description: String,
        val owner: String?,
        val deadline: String?,
        val completed: Boolean,
    )
    data class MeetingSummaryState(
        val sessionId: String,
        val title: String,
        val modelId: String,
        val reviewed: Boolean,
        val executiveSummary: String,
        val decisions: List<String>,
        val confirmedActions: List<MeetingSummaryAction>,
    )
    private val _meetingSummary = MutableStateFlow<MeetingSummaryState?>(null)
    val meetingSummary: StateFlow<MeetingSummaryState?> = _meetingSummary

    /** P6C Contextual Desk Assistant resolved intent & execution result (ephemeral, cleared on host switch). */
    data class AssistantIntentState(
        val requestId: String,
        val intentId: String,
        val label: String,
        val category: String,
        val riskLevel: String,
        val contextRevision: Int,
        val requiresConfirmation: Boolean,
        val supported: Boolean,
        val resolutionPath: String,
        val latencyMs: Int,
        val explanation: String,
        val clarification: String?,
        val paramsJson: String,
        val confirmationToken: String? = null,
        val confirmationExpiresAt: Long? = null,
    )
    data class AssistantResultState(
        val ok: Boolean,
        val status: String,
        val summary: String,
        val error: String?,
        val duplicate: Boolean,
        val executionMs: Int,
    )
    private val _assistantIntent = MutableStateFlow<AssistantIntentState?>(null)
    val assistantIntent: StateFlow<AssistantIntentState?> = _assistantIntent
    private val _assistantResult = MutableStateFlow<AssistantResultState?>(null)
    val assistantResult: StateFlow<AssistantResultState?> = _assistantResult

    init {
        NotificationBridge.attachSink { payload -> sendNotificationIngest(payload) }
    }

    /** Host URL that the in-memory timeline snapshot & cursor belong to (prevents cross-host cursor leakage
     *  and ensures cold app restarts always request a full authoritative snapshot instead of delta-only). */
    private var syncedHostUrl: String? = null
    private var hasHydratedSnapshot: Boolean = false

    val connected: Boolean get() = _link.value is Link.Connected

    /** Name of the Mac the socket is on, kept while a switch to another Mac waits for Allow. */
    private var connectedHub: String? = null

    private val plainHttp = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()
    private var ws: WebSocket? = null
    private var lastRotationSeq: Long = 0L
    private var retryMs = 1_000L
    private var reconnectJob: Job? = null
    private var joinJob: Job? = null

    /** True while this phone hosts its own desk: stay off the Mac's hub but keep the pairing. */
    @Volatile private var paused = false

    private fun initialLinkState(): Link {
        val vh = prefs.vaultHealth
        if (vh is VaultHealth.Unavailable) return Link.MigrationRequired(vh.reason)
        return if (prefs.hubToken == null) Link.NotPaired else Link.Connecting
    }

    fun start() {
        if (paused) return
        val vh = prefs.vaultHealth
        if (vh is VaultHealth.Unavailable) {
            _link.value = Link.MigrationRequired(vh.reason)
            return
        }
        if (prefs.hubToken != null && ws == null) connect()
    }

    /** Back in front: reconnect now instead of waiting for the back-off. */
    fun nudge() {
        if (!paused && prefs.hubToken != null && _link.value is Link.Offline) {
            retryMs = 1_000L
            connect()
        }
    }

    private fun findPinMismatch(t: Throwable?): PinMismatchException? {
        var cur = t
        while (cur != null) {
            if (cur is PinMismatchException) return cur
            cur = cur.cause
        }
        return null
    }

    private fun connect() {
        if (paused) return
        val vh = prefs.vaultHealth
        if (vh is VaultHealth.Unavailable) {
            _link.value = Link.MigrationRequired(vh.reason)
            return
        }
        val base = prefs.hubUrl ?: return
        val token = prefs.hubToken ?: return
        val saved = prefs.savedHub(base)
        val requireTls = saved?.requireTls == true || base.startsWith("https://", ignoreCase = true)

        // Never allow silent downgrade from a securely paired hub to plaintext http:// / ws://
        if (requireTls && !base.startsWith("https://", ignoreCase = true)) {
            _link.value = Link.MigrationRequired("Secure hub cannot downgrade to plaintext transport. Re-pair securely.")
            return
        }

        val client: OkHttpClient = if (requireTls) {
            val pins = setOfNotNull(saved?.spkiPin, saved?.nextSpkiPin)
            if (pins.isEmpty()) {
                _link.value = Link.MigrationRequired("Missing pinned host identity. Re-pair with QR or SAS.")
                return
            }
            TlsPinning.buildPinnedOkHttpClient(pins)
        } else {
            plainHttp
        }

        val wsUrl = when {
            base.startsWith("https://", ignoreCase = true) -> "wss://" + base.substring(8) + "/api/desk/ws"
            base.startsWith("http://", ignoreCase = true) -> "ws://" + base.substring(7) + "/api/desk/ws"
            else -> {
                _link.value = Link.MigrationRequired("Invalid hub URL scheme")
                return
            }
        }

        reconnectJob?.cancel()
        ws?.cancel()
        // If switching hosts, reset cached context, timeline, and feedback immediately so
        // data from a previous Mac can never bleed into the new host session.
        if (syncedHostUrl != null && syncedHostUrl != base) {
            resetHostBoundState()
        }
        _link.value = Link.Connecting
        val req = Request.Builder().url(wsUrl).build()
        ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val hello = JSONObject()
                    .put("type", "hello")
                    .put("v", 1)
                    .put("versions", JSONArray().put(1).put(0))
                    .put("token", token)
                    .put("subscribe_events", true)
                // Only send cursor on same-host reconnects when we already hold a hydrated local projection;
                // cold restarts always request a fresh snapshot so the timeline is never incomplete.
                if (hasHydratedSnapshot && syncedHostUrl == base && _eventTimeline.value.seq > 0L) {
                    hello.put("events_cursor", _eventTimeline.value.seq)
                    _eventTimeline.value.epoch.takeIf { it.isNotBlank() }?.let { hello.put("events_epoch", it) }
                }
                webSocket.send(hello.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val m = runCatching { JSONObject(text) }.getOrNull() ?: return
                scope.launch(Dispatchers.Main) {
                    if (webSocket !== ws) return@launch
                    when (m.optString("type")) {
                        "hello.ack" -> {
                            val prevCanReadPersonal = _capabilities.value.canReadPersonal
                            val caps = HubCapabilities.fromHelloAck(m)
                            _capabilities.value = caps
                            if (prevCanReadPersonal && !caps.canReadPersonal) {
                                _eventTimeline.value = EventTimelineState(privacyClass = "room_safe")
                                _notificationInbox.value = NotificationInboxState(privacyClass = "room_safe")
                                _commandFeedback.value = null
                                hasHydratedSnapshot = false
                            }
                            if (requireTls && !caps.secureTls) {
                                // Hub claims non-TLS on a requireTls session: fail closed
                                webSocket.close(4008, "TLS required")
                                ws = null
                                _link.value = Link.MigrationRequired("Hub reported insecure transport; connection refused")
                                listener.onHubGone()
                            }
                        }
                        "host.cert_rotation" -> {
                            // Accept certificate rotation ONLY over an already-authenticated secure TLS session
                            // and reject replayed/older rotation sequences.
                            val st = _link.value
                            val rotSeq = m.optLong("rotation_seq", 0L)
                            val nextSpki = m.optString("next_spki", "").trim()
                            if (requireTls && st is Link.Connected && st.secure && nextSpki.startsWith("sha256/") && rotSeq >= lastRotationSeq) {
                                lastRotationSeq = rotSeq
                                prefs.updateHubNextSpkiPin(base, nextSpki)
                            }
                        }
                        "state" -> {
                            retryMs = 1_000L
                            connectedHub = m.optString("hub").ifBlank { "Mac" }
                            val updatedCaps = HubCapabilities.fromStateYou(m.optJSONObject("you"), _capabilities.value)
                            _capabilities.value = updatedCaps
                            prefs.saveHubToken(
                                url = base,
                                name = connectedHub ?: "Mac",
                                token = token,
                                spkiPin = saved?.spkiPin,
                                nextSpkiPin = saved?.nextSpkiPin,
                                requireTls = requireTls,
                            )
                            if (_link.value !is Link.Joining) {
                                _link.value = Link.Connected(
                                    hub = connectedHub ?: "Mac",
                                    secure = requireTls,
                                    capabilities = updatedCaps,
                                )
                            }
                            listener.onHubState(m)
                        }
                        "layout" -> listener.onHubLayout(m)
                        "feed" -> listener.onHubFeed(m)
                        "admin_state" -> listener.onHubAdminState(m)
                        "admin_error" -> listener.onHubAdminError(m.optString("error").ifBlank { "Admin action failed" })
                        "tap_error" -> listener.onHubAdminError(m.optString("error").ifBlank { "Action denied" })
                        "command.result" -> {
                            val st = m.optString("status")
                            val summary = m.optString("summary").ifBlank { m.optString("error").ifBlank { st } }
                            _commandFeedback.value = if (st == "succeeded") summary else "Rejected: $summary"
                            listener.onHubCommandResult(m)
                        }
                        "context.snapshot", "context.update" -> {
                            AdaptiveContextState.fromJson(m)?.let { _adaptiveContext.value = it }
                        }
                        "dev.task.snapshot", "dev.task.update" -> {
                            _devState.value = DevHubState.fromJson(m)
                        }
                        "notifications.snapshot" -> {
                            _notificationInbox.value = NotificationInboxState.fromJson(m)
                        }
                        "notification.source_dismiss_request" -> {
                            // Only dismiss on source if explicitly opted-in locally and listener is connected;
                            // report explicit failure if blocked so Mac hub never falsely claims success.
                            val nid = m.optString("notification_id")
                            val skey = m.optString("source_key")
                            val ok = NotificationBridge.handleSourceDismissRequest(skey)
                            if (!ok && nid.isNotBlank()) {
                                ws?.send(
                                    JSONObject()
                                        .put("type", "notification.source_dismiss_result")
                                        .put("v", 1)
                                        .put("notification_id", nid)
                                        .put("ok", false)
                                        .toString(),
                                )
                            }
                        }
                        "deck.layout.sync" -> {
                            val rev = m.optInt("revision", 0)
                            if (rev > 0) {
                                // 1. Acknowledge receipt prior to validation/persistence
                                ws?.send(
                                    JSONObject()
                                        .put("type", "deck.layout.ack")
                                        .put("v", 1)
                                        .put("revision", rev)
                                        .put("status", DeckApplyStatus.RECEIVED.wireValue)
                                        .toString(),
                                )
                                // 2. Validate payload strictly against safety & revision rules
                                val currentRev = _syncedDeckLayout.value?.revision ?: prefs.syncedDeckRevision
                                val outcome = SyncedDeckLayoutParser.parseAndValidate(m, currentRevision = currentRev)
                                if (outcome.status == DeckApplyStatus.APPLIED && outcome.layout != null) {
                                    // 3. Persist before applying to active client configuration and acking applied
                                    prefs.syncedDeckLayoutJson = outcome.layout.rawJson
                                    prefs.syncedDeckRevision = outcome.revision
                                    _syncedDeckLayout.value = outcome.layout
                                    _commandFeedback.value = "Layout rev #${outcome.revision} applied"
                                    ws?.send(
                                        JSONObject()
                                            .put("type", "deck.layout.ack")
                                            .put("v", 1)
                                            .put("revision", outcome.revision)
                                            .put("status", DeckApplyStatus.APPLIED.wireValue)
                                            .toString(),
                                    )
                                } else {
                                    _commandFeedback.value = "Layout rev #$rev rejected: ${outcome.error ?: "invalid"}"
                                    ws?.send(
                                        JSONObject()
                                            .put("type", "deck.layout.ack")
                                            .put("v", 1)
                                            .put("revision", rev)
                                            .put("status", DeckApplyStatus.REJECTED.wireValue)
                                            .put("error", outcome.error ?: "validation_failed")
                                            .toString(),
                                    )
                                }
                            }
                        }
                        "touchbar.frame" -> {
                            val b64 = m.optString("png", "")
                            _nativeTouchBarAxTrusted.value = m.optBoolean("ax_trusted", false)
                            val rev = m.optInt("context_revision", 0)
                            if (rev > 0) lastTouchBarContextRev = rev
                            if (b64.isNotEmpty()) {
                                scope.launch(Dispatchers.Default) {
                                    runCatching { android.util.Base64.decode(b64, android.util.Base64.DEFAULT) }
                                        .getOrNull()
                                        ?.let { _nativeTouchBarPng.value = it }
                                }
                            }
                        }
                        "touchbar.revoked", "touchbar.unavailable" -> {
                            _nativeTouchBarPng.value = null
                            lastTouchBarContextRev = 0
                        }
                        "context.error" -> {
                            _commandFeedback.value = m.optString("error").ifBlank { "Context action failed" }
                        }
                        "events.snapshot" -> {
                            val next = _eventTimeline.value.applySnapshot(m)
                            _eventTimeline.value = next
                            syncedHostUrl = base
                            hasHydratedSnapshot = true
                            prefs.eventsCursor = next.seq
                            if (next.epoch.isNotBlank()) prefs.eventsEpoch = next.epoch
                        }
                        "events.delta" -> {
                            val next = _eventTimeline.value.applyDelta(m)
                            _eventTimeline.value = next
                            syncedHostUrl = base
                            prefs.eventsCursor = next.seq
                            if (next.epoch.isNotBlank()) prefs.eventsEpoch = next.epoch
                        }
                        "events.resync_required" -> {
                            if (m.optString("reason") == "scope_changed") {
                                _eventTimeline.value = EventTimelineState(privacyClass = "room_safe").markResync()
                                _commandFeedback.value = null
                                hasHydratedSnapshot = false
                            } else {
                                _eventTimeline.value = _eventTimeline.value.markResync()
                            }
                        }
                        "meeting.import.result" -> listener.onHubMeetingImport(m)
                        "ai.transcription" -> {
                            listener.onHubTranscription(m)
                            val st = m.optString("state", "listening")
                            val txt = m.optString("text", "")
                            if (st == "stopped") {
                                _remoteCaption.value = null
                            } else if (txt.isNotBlank()) {
                                _remoteCaption.value = RemoteCaptionState(
                                    sessionId = m.optString("sessionId", ""),
                                    text = txt,
                                    language = m.optString("language", "auto"),
                                    source = m.optString("source", "Mac"),
                                    state = st,
                                    modelId = m.optString("modelId", ""),
                                    isFinal = m.optBoolean("isFinal", false),
                                )
                            }
                        }
                        "ai.transcription.revoked" -> {
                            _remoteCaption.value = null
                        }
                        "meeting.summary.update" -> {
                            val decArr = m.optJSONArray("decisions")
                            val decs = buildList {
                                if (decArr != null) {
                                    for (i in 0 until decArr.length()) {
                                        val txt = decArr.optJSONObject(i)?.optString("text").orEmpty()
                                        if (txt.isNotBlank()) add(txt)
                                    }
                                }
                            }
                            val actArr = m.optJSONArray("confirmed_actions")
                            val acts = buildList {
                                if (actArr != null) {
                                    for (i in 0 until actArr.length()) {
                                        val o = actArr.optJSONObject(i) ?: continue
                                        add(
                                            MeetingSummaryAction(
                                                itemId = o.optString("item_id"),
                                                description = o.optString("description"),
                                                owner = o.optString("owner").takeIf { it.isNotBlank() && it != "null" },
                                                deadline = o.optString("deadline").takeIf { it.isNotBlank() && it != "null" },
                                                completed = o.optBoolean("completed", false),
                                            ),
                                        )
                                    }
                                }
                            }
                            _meetingSummary.value = MeetingSummaryState(
                                sessionId = m.optString("session_id"),
                                title = m.optString("title", "Meeting Summary"),
                                modelId = m.optString("model_id"),
                                reviewed = m.optBoolean("reviewed", false),
                                executiveSummary = m.optString("executive_summary"),
                                decisions = decs,
                                confirmedActions = acts,
                            )
                        }
                        "meeting.summary.revoked" -> {
                            _meetingSummary.value = null
                        }
                        "assistant.intent" -> {
                            _assistantIntent.value = AssistantIntentState(
                                requestId = m.optString("request_id"),
                                intentId = m.optString("intent_id"),
                                label = m.optString("label", "Assistant"),
                                category = m.optString("category"),
                                riskLevel = m.optString("risk_level", "read_only"),
                                contextRevision = m.optInt("context_revision", 1),
                                requiresConfirmation = m.optBoolean("requires_confirmation", true),
                                supported = m.optBoolean("supported", false),
                                resolutionPath = m.optString("resolution_path", "deterministic"),
                                latencyMs = m.optInt("latency_ms", 0),
                                explanation = m.optString("explanation"),
                                clarification = m.optString("clarification").takeIf { it.isNotBlank() && it != "null" },
                                paramsJson = (m.optJSONObject("params") ?: JSONObject()).toString(),
                                confirmationToken = m.optString("confirmation_token").takeIf { it.isNotBlank() && it != "null" },
                                confirmationExpiresAt = m.optLong("confirmation_expires_at", 0L).takeIf { it > 0L },
                            )
                        }
                        "assistant.result" -> {
                            _assistantResult.value = AssistantResultState(
                                ok = m.optBoolean("ok", false),
                                status = m.optString("status", "failed"),
                                summary = m.optString("summary"),
                                error = m.optString("error").takeIf { it.isNotBlank() && it != "null" },
                                duplicate = m.optBoolean("duplicate", false),
                                executionMs = m.optInt("execution_ms", 0),
                            )
                        }
                        "error" -> {
                            val err = m.optString("error")
                            if (err == "not_paired" || err == "session_revoked") {
                                handleRevoked(base)
                            }
                        }
                    }
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (code == 4003) {
                    scope.launch(Dispatchers.Main) {
                        if (webSocket === ws) handleRevoked(base)
                    }
                } else {
                    dropped(webSocket, "Disconnected")
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val pinErr = findPinMismatch(t)
                if (pinErr != null) {
                    scope.launch(Dispatchers.Main) {
                        if (webSocket !== ws) return@launch
                        ws = null
                        reconnectJob?.cancel()
                        // Do NOT silently reconnect on certificate mismatch / identity change.
                        _link.value = if (saved?.name?.isNotBlank() == true) {
                            Link.HostIdentityChanged(saved.name, pinErr.observedPin)
                        } else {
                            Link.CertMismatch(saved?.spkiPin ?: "", pinErr.observedPin)
                        }
                        listener.onHubGone()
                    }
                    return
                }
                dropped(webSocket, "Can't reach the Mac")
            }
        })
    }

    private fun resetHostBoundState() {
        _adaptiveContext.value = null
        _eventTimeline.value = EventTimelineState()
        _devState.value = DevHubState()
        _notificationInbox.value = NotificationInboxState()
        _commandFeedback.value = null
        _remoteCaption.value = null
        _meetingSummary.value = null
        _assistantIntent.value = null
        _assistantResult.value = null
        _nativeTouchBarPng.value = null
        syncedHostUrl = null
        hasHydratedSnapshot = false
        prefs.eventsCursor = 0L
        prefs.eventsEpoch = null
    }

    private fun handleRevoked(baseUrl: String) {
        reconnectJob?.cancel()
        val s = ws
        ws = null
        s?.close(1000, "Revoked")
        resetHostBoundState()
        prefs.removeSavedHub(baseUrl)
        prefs.hubToken = null
        prefs.hubUrl = null
        _capabilities.value = HubCapabilities.LEGACY_DEFAULT
        _link.value = Link.Revoked
        listener.onHubGone()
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

    /** Send a tap to the hub. Enforces server-granted HubCapabilities client-side (server remains authoritative). */
    fun tap(kind: String, extras: JSONObject.() -> Unit = {}): Boolean {
        if (!connected) return false
        val caps = _capabilities.value
        val allowed = when (kind) {
            "scene", "mode", "timer" -> caps.canControlScene
            "deck", "media", "led" -> caps.canControlDeck
            "alert" -> caps.canReadPersonal
            else -> false
        }
        if (!allowed) return false
        return ws?.send(JSONObject().put("type", "tap").put("kind", kind).apply(extras).toString()) == true
    }

    /** Send a typed v1 command.request (only over secure WSS when authorized). */
    fun sendCommand(request: JSONObject): Boolean {
        val st = _link.value as? Link.Connected ?: return false
        if (!st.secure) return false
        return ws?.send(request.toString()) == true
    }

    @Volatile private var lastTouchBarContextRev: Int = 0

    /** Forward normalized touch coordinates (0..1) to the experimental native macOS Touch Bar bridge. */
    fun sendTouchBarTouch(phase: String, nx: Float, ny: Float): Boolean {
        val st = _link.value as? Link.Connected ?: return false
        if (!st.secure) return false
        val payload = JSONObject()
            .put("type", "touchbar.touch")
            .put("v", 1)
            .put("phase", phase)
            .put("x", nx.coerceIn(0f, 1f).toDouble())
            .put("y", ny.coerceIn(0f, 1f).toDouble())
        if (lastTouchBarContextRev > 0) {
            payload.put("context_revision", lastTouchBarContextRev)
        }
        return ws?.send(payload.toString()) == true
    }

    fun clearAssistantState() {
        _assistantIntent.value = null
        _assistantResult.value = null
    }

    /** P6C: Resolve a natural-language command over authenticated TLS WSS. */
    fun sendAssistantQuery(utterance: String, selectedMeetingId: String? = null): Boolean {
        val st = _link.value as? Link.Connected ?: return false
        if (!st.secure) return false
        _assistantResult.value = null
        val msg = JSONObject()
            .put("type", "assistant.query")
            .put("v", 1)
            .put("utterance", utterance.trim().take(500))
        if (!selectedMeetingId.isNullOrBlank()) msg.put("selected_meeting_id", selectedMeetingId)
        return ws?.send(msg.toString()) == true
    }

    /** P6C: Execute a resolved & explicitly confirmed intent through server-side ActionRegistry. */
    fun sendAssistantExecute(intent: AssistantIntentState, confirmed: Boolean): Boolean {
        val st = _link.value as? Link.Connected ?: return false
        if (!st.secure) return false
        val params = runCatching { JSONObject(intent.paramsJson) }.getOrElse { JSONObject() }
        val msg = JSONObject()
            .put("type", "assistant.execute")
            .put("v", 1)
            .put("intent_id", intent.intentId)
            .put("params", params)
            .put("request_id", intent.requestId)
            .put("context_revision", intent.contextRevision)
            .put("confirmed", confirmed)
        if (!intent.confirmationToken.isNullOrBlank()) {
            msg.put("confirmation_token", intent.confirmationToken)
        }
        return ws?.send(msg.toString()) == true
    }

    /** Send a manual/automatic adaptive profile override (PR 2B). */
    fun sendContextOverride(profileId: String?): Boolean {
        if (!connected) return false
        val caps = _capabilities.value
        if (!caps.canControlDeck && !caps.canControlScene) return false
        val msg = JSONObject().put("type", "context.override").put("v", 1)
        if (profileId != null) msg.put("profile", profileId) else msg.put("profile", JSONObject.NULL)
        return ws?.send(msg.toString()) == true
    }

    /** Send a source-redacted Android notification ingest event over secure WSS only (P3A). */
    fun sendNotificationIngest(payload: JSONObject): Boolean {
        val st = _link.value as? Link.Connected ?: return false
        if (!st.secure || !_capabilities.value.canPublishNotifications) return false
        return ws?.send(payload.toString()) == true
    }

    /** Acknowledge or locally dismiss a notification in LOY (never dismisses source silently). */
    fun sendNotificationAction(notificationId: String, action: String): Boolean {
        val st = _link.value as? Link.Connected ?: return false
        if (!st.secure || !_capabilities.value.canAckNotifications) return false
        return ws?.send(
            JSONObject()
                .put("type", "notification.action")
                .put("v", 1)
                .put("notification_id", notificationId)
                .put("action", action)
                .toString(),
        ) == true
    }

    /** Select one of the Mac's already-registered trusted workspaces when ambiguous (PR 2C). */
    fun selectDevWorkspace(workspaceId: String): Boolean {
        val st = _link.value as? Link.Connected ?: return false
        if (!st.secure) return false
        return ws?.send(
            JSONObject()
                .put("type", "dev.workspace.select")
                .put("v", 1)
                .put("workspace_id", workspaceId)
                .toString(),
        ) == true
    }

    /** Execute a semantic action with strict context_revision and TTL binding (PR 2B). */
    fun sendSemanticAction(action: SemanticActionItem): Boolean {
        val ctx = _adaptiveContext.value ?: return false
        if (!AdaptiveTouchGuard.canExecute(action, ctx)) {
            _commandFeedback.value = action.disabledReason ?: "Action unavailable or stale context"
            return false
        }
        val nowSec = System.currentTimeMillis() / 1000.0
        val req = JSONObject()
            .put("type", "command.request")
            .put("v", 1)
            .put("request_id", java.util.UUID.randomUUID().toString())
            .put("action_id", action.actionId)
            .put("args", JSONObject())
            .put("context_revision", action.contextRevision)
            .put("issued_at", nowSec)
            .put("expires_at", nowSec + 10.0)
        return sendCommand(req)
    }

    /** Report something this phone knows (a meeting running in its calendar). False when not authorized. */
    fun signal(kind: String, extras: JSONObject.() -> Unit = {}): Boolean {
        if (!connected || !_capabilities.value.canControlScene) return false
        return ws?.send(JSONObject().put("type", "signal").put("kind", kind).apply(extras).toString()) == true
    }

    /** Send a remote admin action to the hub. Requires server-granted Remote Admin capability when secure. */
    fun admin(action: String, extras: JSONObject.() -> Unit = {}): Boolean {
        val st = _link.value as? Link.Connected ?: return false
        if (st.secure && !_capabilities.value.isRemoteAdmin) return false
        return ws?.send(JSONObject().put("type", "admin").put("action", action).apply(extras).toString()) == true
    }

    /** True when this phone may save meetings on the hub: connected and trusted with personal data. */
    val canSendMeetings: Boolean
        get() {
            val st = _link.value as? Link.Connected ?: return false
            return !st.secure || _capabilities.value.canReadPersonal
        }

    /** Send one saved meeting to the hub's meeting store. The hub answers with `meeting.import.result`. */
    fun sendMeetingImport(meeting: JSONObject): Boolean {
        if (!canSendMeetings) return false
        return ws?.send(JSONObject().put("type", "meeting.import").put("v", 1).put("meeting", meeting).toString()) == true
    }

    /** Send a local AI transcription event to the hub (only when user enabled sharing). */
    fun sendTranscription(event: JSONObject): Boolean {
        if (!connected) return false
        return ws?.send(event.toString()) == true
    }

    /**
     * Primary PR 1B authenticated pairing flow: scan/enter out-of-band `loy-pair://v1?...` QR URI.
     * Pins `spkiSha256` BEFORE making any HTTPS request to the hub.
     */
    suspend fun joinWithQrUri(rawUri: String, name: String): String? {
        val qr = try {
            PairingQrUri.parse(rawUri)
        } catch (e: IllegalArgumentException) {
            if (e.message?.contains("expired", ignoreCase = true) == true) {
                _link.value = Link.PairingExpired
            }
            return e.message ?: "Invalid pairing QR code"
        }
        val pinnedClient = TlsPinning.buildPinnedOkHttpClient(setOf(qr.spkiSha256))
        val clientNonce = SpkiSas.generateClientNonce()
        val body = JSONObject()
            .put("name", name)
            .put("kind", "android")
            .put("pairNonce", qr.pairNonce)
            .put("clientNonce", clientNonce)

        val (code, json, err) = pinnedJsonRequest(pinnedClient, "POST", "${qr.httpsBaseUrl}/api/desk/join", body)
        if (err != null) return err
        val id = json?.optString("id").orEmpty()
        val serverCode = json?.optString("code").orEmpty()
        val serverNonce = json?.optString("serverNonce").orEmpty()
        if (code != 200 || id.isEmpty()) {
            return json?.optString("error")?.ifBlank { null } ?: "Secure join failed ($code)"
        }
        val displayCode = if (serverNonce.isNotBlank()) {
            val expectedSas = SpkiSas.compute(id, qr.spkiSha256, clientNonce, serverNonce)
            if (expectedSas != serverCode) {
                _link.value = Link.CertMismatch(qr.spkiSha256, null)
                return "Security verification code mismatch; pairing aborted"
            }
            expectedSas
        } else {
            serverCode
        }
        startPinnedJoinPolling(pinnedClient, qr.httpsBaseUrl, qr.host, qr.spkiSha256, id, displayCode, sasBound = true)
        return null
    }

    /**
     * Accessible fallback authenticated pairing flow when QR camera is unavailable:
     * probes peer TLS leaf SPKI, pins it for the session, and computes the SPKI-bound 6-digit SAS
     * for side-by-side visual verification with the Mac.
     */
    suspend fun joinWithSas(address: String, name: String): String? {
        val clean = address.trim().removePrefix("https://").removePrefix("http://").removeSuffix("/")
        if (clean.isEmpty()) return "Type the Mac's address."
        val host = clean.substringBefore(':')
        val port = clean.substringAfter(':', DEFAULT_PORT.toString()).toIntOrNull() ?: DEFAULT_PORT
        val observedSpki = try {
            withContext(Dispatchers.IO) { TlsPinning.probePeerSpkiForSas(host, port) }
        } catch (e: Exception) {
            return "Could not establish TLS with $host:$port (${e.message ?: "unreachable"})"
        }
        val pinnedClient = TlsPinning.buildPinnedOkHttpClient(setOf(observedSpki))
        val clientNonce = SpkiSas.generateClientNonce()
        val base = "https://$host:$port"
        val body = JSONObject()
            .put("name", name)
            .put("kind", "android")
            .put("clientNonce", clientNonce)

        val (code, json, err) = pinnedJsonRequest(pinnedClient, "POST", "$base/api/desk/join", body)
        if (err != null) return err
        val id = json?.optString("id").orEmpty()
        val serverCode = json?.optString("code").orEmpty()
        val serverNonce = json?.optString("serverNonce").orEmpty()
        if (code != 200 || id.isEmpty() || serverNonce.isBlank()) {
            return json?.optString("error")?.ifBlank { null } ?: "Secure SAS pairing not available on this hub ($code)"
        }
        val localSas = SpkiSas.compute(id, observedSpki, clientNonce, serverNonce)
        if (localSas != serverCode) {
            _link.value = Link.CertMismatch(observedSpki, null)
            return "Security verification code mismatch; possible MITM detected"
        }
        startPinnedJoinPolling(pinnedClient, base, host, observedSpki, id, localSas, sasBound = true)
        return null
    }

    private fun startPinnedJoinPolling(
        pinnedClient: OkHttpClient,
        base: String,
        host: String,
        spkiPin: String,
        joinId: String,
        displayCode: String,
        sasBound: Boolean,
    ) {
        _link.value = Link.Joining(displayCode, sasBound = sasBound, spkiFingerprint = spkiPin)
        joinJob?.cancel()
        joinJob = scope.launch {
            val until = System.currentTimeMillis() + 130_000
            while (System.currentTimeMillis() < until) {
                delay(2_000)
                val (_, stJson, pollErr) = pinnedJsonRequest(pinnedClient, "GET", "$base/api/desk/join/$joinId", null)
                if (pollErr != null) continue
                when (stJson?.optString("status")) {
                    "allowed" -> {
                        val tok = stJson.optString("token")
                        val hubTitle = stJson.optString("hub").ifBlank { host }
                        prefs.hubUrl = base
                        prefs.hubToken = tok
                        prefs.saveHubToken(base, hubTitle, tok, spkiPin = spkiPin, requireTls = true)
                        retryMs = 1_000L
                        connect()
                        return@launch
                    }
                    "denied" -> {
                        _link.value = Link.Offline("The Mac denied this pairing request")
                        return@launch
                    }
                    "expired" -> {
                        _link.value = Link.PairingExpired
                        return@launch
                    }
                }
            }
            if (_link.value is Link.Joining) _link.value = Link.PairingExpired
        }
    }

    private suspend fun pinnedJsonRequest(
        client: OkHttpClient,
        method: String,
        url: String,
        body: JSONObject?,
    ): Triple<Int, JSONObject?, String?> = withContext(Dispatchers.IO) {
        try {
            val reqBuilder = Request.Builder().url(url)
            if (method == "POST") {
                val rb = (body?.toString() ?: "{}").toRequestBody("application/json; charset=utf-8".toMediaType())
                reqBuilder.post(rb)
            } else {
                reqBuilder.get()
            }
            client.newCall(reqBuilder.build()).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val parsed = runCatching { JSONObject(raw) }.getOrNull()
                Triple(resp.code, parsed, null)
            }
        } catch (t: Throwable) {
            val pinErr = findPinMismatch(t)
            if (pinErr != null) {
                withContext(Dispatchers.Main) {
                    _link.value = Link.CertMismatch(pinErr.expectedPins.firstOrNull().orEmpty(), pinErr.observedPin)
                }
                Triple(0, null, "Host certificate fingerprint mismatch — pairing aborted")
            } else {
                Triple(0, null, "Can't reach hub securely: ${t.message ?: "network error"}")
            }
        }
    }

    /**
     * Join a hub by address using strictly authenticated SPKI-bound TLS SAS pairing (`joinWithSas`).
     * Never silently downgrades to plaintext HTTP on TLS failure; reports the actual failure.
     */
    suspend fun join(address: String, name: String): String? {
        val clean = address.trim().removePrefix("https://").removePrefix("http://").removeSuffix("/")
        if (clean.isEmpty()) return "Type the Mac's address."
        return joinWithSas(clean, name)
    }

    /**
     * Explicit compatibility-only plaintext HTTP pairing for legacy hubs that do not speak TLS.
     * Never invoked automatically; refuses to downgrade an `https://` URL or an already securely
     * paired host (`requireTls == true`).
     */
    suspend fun joinLegacyHttp(address: String, name: String): String? {
        val trimmed = address.trim()
        val policyErr = PairingTransportPolicy.validateLegacyHttpPairing(
            rawAddress = trimmed,
            savedSecureHub = { httpsBase -> prefs.savedHub(httpsBase)?.requireTls == true },
        )
        if (policyErr != null) return policyErr
        val clean = trimmed.removePrefix("http://").removeSuffix("/")
        val base = "http://" + if (':' in clean) clean else "$clean:$DEFAULT_PORT"
        val res = HttpJson.request("POST", "$base/api/desk/join", null, JSONObject().put("name", name).put("kind", "android"))
        if (res.code == 0) return "Can't reach $clean over legacy HTTP. Is LOY Studio open on the Mac, on the same Wi-Fi?"
        val id = res.json?.optString("id").orEmpty()
        val code = res.json?.optString("code").orEmpty()
        if (res.code != 200 || id.isEmpty()) return res.json?.optString("error")?.ifBlank { null } ?: "Join failed (${res.code})"
        _link.value = Link.Joining(code, sasBound = false)
        joinJob?.cancel()
        joinJob = scope.launch {
            val until = System.currentTimeMillis() + 130_000
            while (System.currentTimeMillis() < until) {
                delay(2_000)
                val st = HttpJson.request("GET", "$base/api/desk/join/$id")
                when (st.json?.optString("status")) {
                    "allowed" -> {
                        val tok = st.json.optString("token")
                        val hubTitle = st.json.optString("hub").ifBlank { clean }
                        prefs.hubUrl = base
                        prefs.hubToken = tok
                        prefs.saveHubToken(base, hubTitle, tok, requireTls = false)
                        retryMs = 1_000L
                        connect()
                        return@launch
                    }
                    "denied" -> {
                        _link.value = Link.Offline("The Mac said no")
                        return@launch
                    }
                    "expired" -> {
                        _link.value = Link.PairingExpired
                        return@launch
                    }
                }
            }
            if (_link.value is Link.Joining) _link.value = Link.PairingExpired
        }
        return null
    }

    /**
     * Switch to another hub on the local network. Reuses a cached pairing token immediately
     * when this phone has paired with that hub before; preserves `requireTls` if securely paired.
     */
    suspend fun switchTo(address: String, name: String): String? {
        val host = address.trim().removePrefix("https://").removePrefix("http://").removeSuffix("/")
        if (host.isEmpty()) return "Invalid device address."
        val hostPort = if (':' in host) host else "$host:$DEFAULT_PORT"
        val httpsBase = "https://$hostPort"
        val httpBase = "http://$hostPort"
        val savedSecure = prefs.savedHub(httpsBase)
        if (savedSecure != null && savedSecure.token.isNotEmpty()) {
            joinJob?.cancel()
            prefs.hubUrl = savedSecure.url
            prefs.hubToken = savedSecure.token
            retryMs = 1_000L
            paused = false
            connect()
            return null
        }
        val cachedToken = prefs.savedHubToken(httpBase)
        if (!cachedToken.isNullOrEmpty()) {
            joinJob?.cancel()
            prefs.hubUrl = httpBase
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
            ws != null -> Link.Connected(connectedHub ?: "Mac", capabilities = _capabilities.value)
            else -> Link.Offline("Not connected")
        }
    }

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
        prefs.removeSavedHub(prefs.hubUrl)
        prefs.hubToken = null
        prefs.hubUrl = null
        _capabilities.value = HubCapabilities.LEGACY_DEFAULT
        _link.value = Link.NotPaired
        listener.onHubGone()
    }

    companion object {
        const val DEFAULT_PORT = 18420
    }
}
