package io.github.wahdanz.deskpanel.hub

/**
 * The Macs this phone can join, for Settings: the ones found on the Wi-Fi plus the one it is paired
 * with (shown even when Bonjour can't see it, e.g. typed by address). Pure, so it is unit-tested.
 */
object MacList {
    data class Row(val name: String, val address: String, val current: Boolean)

    /** "http://192.168.1.10:18420/" or "192.168.1.10" -> "192.168.1.10:18420"; null when empty. */
    fun hostPort(address: String?): String? {
        val host = address?.trim()?.removePrefix("http://")?.removePrefix("ws://")?.removeSuffix("/")
        if (host.isNullOrEmpty()) return null
        return if (':' in host) host else "$host:${HubClient.DEFAULT_PORT}"
    }

    /**
     * One row per Mac, the paired one first and marked current, then the rest by name.
     * `pairedUrl` is the saved hub address (null when not paired); `pairedName` its name when connected.
     */
    fun rows(found: List<FoundHub>, pairedUrl: String?, pairedName: String?): List<Row> {
        val current = hostPort(pairedUrl)
        val rows = found
            .distinctBy { hostPort(it.address) }
            .map { Row(it.name, hostPort(it.address) ?: it.address, current != null && hostPort(it.address) == current) }
        val withCurrent = if (current != null && rows.none { it.current }) {
            rows + Row(pairedName?.takeIf { it.isNotBlank() } ?: current.substringBefore(':'), current, true)
        } else {
            rows
        }
        return withCurrent.sortedWith(compareByDescending<Row> { it.current }.thenBy { it.name.lowercase() })
    }
}
