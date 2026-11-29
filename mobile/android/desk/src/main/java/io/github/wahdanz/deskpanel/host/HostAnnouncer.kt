package io.github.wahdanz.deskpanel.host

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo

/**
 * Announces this phone as a Desk OS hub on the local Wi-Fi (`_loystudio._tcp`, TXT `path=/display`)
 * while Host mode is active, so other phones find it automatically with [HubFinder].
 */
class HostAnnouncer(context: Context) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private var listener: NsdManager.RegistrationListener? = null

    @Volatile
    var registeredName: String? = null
        private set

    fun start(name: String, port: Int = HostServer.DEFAULT_PORT) {
        if (listener != null || nsd == null) return
        val cleanName = name.trim().ifBlank { "LOY Desk" }.take(40)
        val info = NsdServiceInfo().apply {
            serviceName = cleanName
            serviceType = SERVICE_TYPE
            setPort(port)
            setAttribute("path", "/display")
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                registeredName = serviceInfo.serviceName
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                listener = null
                registeredName = null
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                registeredName = null
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                registeredName = null
            }
        }
        listener = l
        registeredName = cleanName
        try {
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l)
        } catch (_: Exception) {
            listener = null
            registeredName = null
        }
    }

    fun stop() {
        val l = listener ?: return
        listener = null
        registeredName = null
        try {
            nsd?.unregisterService(l)
        } catch (_: Exception) {
        }
    }

    companion object {
        const val SERVICE_TYPE = "_loystudio._tcp."
    }
}
