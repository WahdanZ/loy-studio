package io.github.wahdanz.deskpanel.hub

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.Inet4Address

/** A LOY Studio hub announced on this Wi-Fi. */
data class FoundHub(val name: String, val address: String)

/**
 * Finds LOY Studio on the Wi-Fi (Bonjour/mDNS `_loystudio._tcp`, announced by the Mac), so joining
 * the desk needs no typing. Runs while the app is in front and the phone is not paired, or while
 * Settings lists the Macs to switch to (see `DeskController.syncFinder`).
 */
class HubFinder(context: Context, private val ignoreName: () -> String? = { null }) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val _found = MutableStateFlow<List<FoundHub>>(emptyList())
    val found: StateFlow<List<FoundHub>> = _found

    private var listener: NsdManager.DiscoveryListener? = null
    private val queue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    fun start() {
        if (listener != null || nsd == null) return
        _found.value = emptyList() // a fresh look: don't keep a Mac that left while we weren't listening
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                main.post { listener = null }
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceFound(info: NsdServiceInfo) {
                if (info.serviceName != null && info.serviceName == ignoreName()) return
                main.post {
                    queue.addLast(info)
                    resolveNext()
                }
            }
            override fun onServiceLost(info: NsdServiceInfo) {
                main.post { _found.value = _found.value.filterNot { it.name == info.serviceName } }
            }
        }
        listener = l
        try {
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l)
        } catch (_: Exception) {
            listener = null
        }
    }

    fun stop() {
        val l = listener ?: return
        listener = null
        queue.clear()
        try {
            nsd?.stopServiceDiscovery(l)
        } catch (_: Exception) {
        }
    }

    // NsdManager resolves one service at a time.
    @Suppress("DEPRECATION")
    private fun resolveNext() {
        if (resolving || listener == null) return
        val info = queue.removeFirstOrNull() ?: return
        resolving = true
        nsd?.resolveService(info, object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                main.post {
                    resolving = false
                    resolveNext()
                }
            }

            override fun onServiceResolved(s: NsdServiceInfo) {
                main.post {
                    resolving = false
                    val host = s.host
                    if (host is Inet4Address && listener != null && s.serviceName != ignoreName()) {
                        val hub = FoundHub(s.serviceName, "${host.hostAddress}:${s.port}")
                        _found.value = (_found.value.filterNot { it.name == hub.name } + hub).sortedBy { it.name }
                    }
                    resolveNext()
                }
            }
        })
    }

    companion object {
        const val SERVICE_TYPE = "_loystudio._tcp."
    }
}
