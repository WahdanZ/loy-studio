package io.github.wahdanz.deskpanel.hub

/**
 * Enforces strict pairing transport rules:
 * - Standard pairing (`HubClient.join`) never automatically downgrades HTTPS/WSS to HTTP.
 * - Explicit legacy HTTP compatibility mode (`HubClient.joinLegacyHttp`) is rejected for
 *   `https://` targets and for any host that is already securely paired (`requireTls == true`).
 */
object PairingTransportPolicy {

    fun validateLegacyHttpPairing(
        rawAddress: String,
        savedSecureHub: (httpsBaseUrl: String) -> Boolean,
        defaultPort: Int = HubClient.DEFAULT_PORT,
    ): String? {
        val trimmed = rawAddress.trim()
        if (trimmed.isEmpty()) return "Type the Mac's address."
        if (trimmed.startsWith("https://", ignoreCase = true) || trimmed.startsWith("wss://", ignoreCase = true)) {
            return "Refused: cannot use legacy HTTP compatibility mode with an https:// target."
        }
        val clean = trimmed.removePrefix("http://").removePrefix("ws://").removeSuffix("/")
        if (clean.isEmpty()) return "Type the Mac's address."
        val hostPort = if (':' in clean) clean else "$clean:$defaultPort"
        val httpsBase = "https://$hostPort"
        if (savedSecureHub(httpsBase)) {
            return "Refused: $hostPort is already securely paired over TLS. Forget the host first before using legacy HTTP."
        }
        return null
    }
}
