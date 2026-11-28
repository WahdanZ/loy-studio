package io.github.wahdanz.deskpanel.displays

import io.github.wahdanz.deskpanel.data.RemoteDisplayConfig
import io.github.wahdanz.deskpanel.logic.DeskMode
import io.github.wahdanz.deskpanel.server.HttpJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Another screen with the Desk Panel Wi-Fi Display API (docs/display-api.md), e.g. a second phone. */
class RemoteDisplay(val config: RemoteDisplayConfig, private val scope: CoroutineScope) : Display {
    override val id = config.id
    override val name = config.name
    override val kind = DisplayKind.REMOTE

    private val _status = MutableStateFlow(DisplayStatus(summary = "Connecting…"))
    override val status: StateFlow<DisplayStatus> = _status
    private var poll: Job? = null

    override fun start() {
        if (poll?.isActive == true) return
        poll = scope.launch {
            while (isActive) {
                fetchStatus()
                delay(30_000)
            }
        }
    }

    override fun stop() {
        poll?.cancel()
        poll = null
    }

    override fun refresh() {
        scope.launch { fetchStatus() }
    }

    override suspend fun show(mode: DeskMode?) {
        val res = HttpJson.request("POST", "${config.baseUrl}/api/v1/mode", config.token, JSONObject().put("mode", mode?.id ?: JSONObject.NULL))
        applyResult(res)
    }

    private suspend fun fetchStatus() = applyResult(HttpJson.request("GET", "${config.baseUrl}/api/v1/status", config.token))

    private fun applyResult(res: HttpJson.Result) {
        _status.value = when {
            res.code == 200 && res.json != null -> {
                val mode = DeskMode.fromId(res.json.optString("mode").ifBlank { null })
                DisplayStatus(online = true, summary = mode?.let { "${it.emoji} ${it.label}" } ?: "No mode", mode = mode)
            }
            res.code == 401 -> DisplayStatus(summary = "Not paired any more. Remove it and add it again.")
            res.code == 0 -> DisplayStatus(summary = "Can't reach ${config.baseUrl.removePrefix("http://")}")
            else -> DisplayStatus(summary = "Error ${res.code}")
        }
    }
}
