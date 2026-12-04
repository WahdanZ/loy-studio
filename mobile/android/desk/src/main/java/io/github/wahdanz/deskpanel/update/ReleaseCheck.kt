package io.github.wahdanz.deskpanel.update

import org.json.JSONObject
import java.security.MessageDigest

/**
 * What the Android updater trusts, and how it picks the APK from a GitHub Release. Pure logic, no
 * network or Android calls, so it is unit-tested. Same trust model as the Mac updater
 * (app/updater.py + app/update_signing.py): SHA256SUMS must list the APK with a matching hash, and
 * SHA256SUMS must carry a valid Ed25519 signature from the LOY release key.
 */
object ReleaseCheck {
    /** Same public key as UPDATE_PUBLIC_KEY_HEX in app/update_signing.py (a test keeps them equal). */
    const val PUBLIC_KEY_HEX = "d7855fed5f1c51ec6b6a646fc92abc8a3e952a76fe2ada4b89164d7891d39b3c"
    const val REPO = "WahdanZ/loy-studio"
    /** Releases carry one Android app, LOY Studio. Dev builds are never attached to a release. */
    const val APP_PREFIX = "LOY-Studio-Android"
    const val MAX_APK_BYTES = 400L * 1024 * 1024
    const val MAX_MANIFEST_BYTES = 64 * 1024

    data class Asset(val name: String, val url: String, val size: Long)

    data class Release(
        val version: String,
        val notes: String,
        val pageUrl: String,
        val assets: List<Asset>,
    ) {
        fun asset(name: String) = assets.firstOrNull { it.name == name }
    }

    /** "v5.0.1" or "5.0.1-next" → [5, 0, 1]. Missing parts are 0. */
    fun parseVersion(v: String?): List<Int> {
        val core = (v ?: "").trim().removePrefix("v").removePrefix("V").substringBefore('-').substringBefore('+')
        val nums = Regex("\\d+").findAll(core).map { it.value.toIntOrNull() ?: 0 }.take(3).toMutableList()
        while (nums.size < 3) nums.add(0)
        return nums
    }

    fun isNewer(latest: String?, current: String?): Boolean {
        val a = parseVersion(latest)
        val b = parseVersion(current)
        for (i in 0 until 3) if (a[i] != b[i]) return a[i] > b[i]
        return false
    }

    fun parseRelease(json: String): Release {
        val o = JSONObject(json)
        val arr = o.optJSONArray("assets")
        val assets = buildList {
            if (arr != null) for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                val name = a.optString("name")
                val url = a.optString("browser_download_url")
                if (name.isNotEmpty() && url.startsWith("https://")) add(Asset(name, url, a.optLong("size", -1)))
            }
        }
        return Release(
            version = o.optString("tag_name").trim().removePrefix("v").removePrefix("V"),
            notes = o.optString("body").take(2000),
            pageUrl = o.optString("html_url").ifEmpty { "https://github.com/$REPO/releases" },
            assets = assets,
        )
    }

    /**
     * The release-signed APK for this CPU, named "[prefix]-<abi>.apk" (normally [APP_PREFIX]), else
     * the universal one. Debug APKs are never picked. Returns the asset or an error message.
     */
    fun pickApk(assets: List<Asset>, prefix: String, abis: List<String>): Pair<Asset?, String?> {
        val apks = assets.filter {
            val n = it.name.lowercase()
            n.endsWith(".apk") && !n.contains("debug") && it.name.startsWith("$prefix-")
        }
        if (apks.isEmpty()) return null to "This release has no signed Android app"
        for (abi in abis + "universal") {
            apks.firstOrNull { it.name == "$prefix-$abi.apk" }?.let { return it to null }
        }
        return null to "This release has no Android app for this phone's CPU"
    }

    fun parseSha256Sums(text: String): Map<String, String> = buildMap {
        for (line in text.lines()) {
            val parts = line.trim().split(Regex("\\s+"))
            if (parts.size == 2 && parts[0].length == 64 && parts[0].all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
                put(parts[1].removePrefix("*"), parts[0].lowercase())
            }
        }
    }

    class Untrusted(message: String) : Exception(message)

    /** Throws [Untrusted] unless SHA256SUMS is signed by the release key and lists [assetName] with [sha256]. */
    fun verify(sums: ByteArray, sig: ByteArray?, assetName: String, sha256: String, publicKeyHex: String = PUBLIC_KEY_HEX) {
        if (sig == null) throw Untrusted("The release has no signature, so it can't be trusted")
        val sigBytes = if (sig.size == 64) sig else runCatching { hex(String(sig, Charsets.US_ASCII).trim()) }.getOrNull()
        if (sigBytes == null || !Ed25519.verify(hex(publicKeyHex), sums, sigBytes)) {
            throw Untrusted("The release signature is not valid")
        }
        val expected = parseSha256Sums(String(sums, Charsets.UTF_8))[assetName]
            ?: throw Untrusted("The signed checksum list has no entry for $assetName")
        if (expected != sha256.lowercase()) throw Untrusted("The download does not match the signed checksum")
    }

    fun hex(s: String): ByteArray {
        require(s.length % 2 == 0 && s.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) { "not hex" }
        return ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    fun toHex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    fun sha256(b: ByteArray): String = toHex(MessageDigest.getInstance("SHA-256").digest(b))
}
