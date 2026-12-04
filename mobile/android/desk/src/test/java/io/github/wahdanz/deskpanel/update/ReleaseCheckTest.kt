package io.github.wahdanz.deskpanel.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class ReleaseCheckTest {
    // Signed with app/update_signing.py (secret = bytes 0..31), so the phone and the Mac agree.
    private val testKey = "03a107bff3ce10be1d70dd18e74bc09967e4d6309ba50d5f1ddc8664125531b8"
    private val apkSha = "cb4870807289f0ebb14bbfc941421b08f5766fa0346c1828bd5f09a955ccd560"
    private val sums = ("$apkSha  LOY-Studio-Android-arm64-v8a.apk\n" +
        "0000000000000000000000000000000000000000000000000000000000000000  LOY-Studio-macOS-arm64.zip\n").toByteArray()
    private val sig = ("f2944090a20d09927d9c63777e6aea0fa7e44f98eca1931e7be7be76223bc6f0" +
        "ff8a637f77c6e1d48c8a8458dec19e81168d2ec3669713655fff856a748f0c0a").toByteArray()

    @Test
    fun versionsCompareByNumberNotText() {
        assertTrue(ReleaseCheck.isNewer("v5.0.10", "5.0.9"))
        assertTrue(ReleaseCheck.isNewer("5.1.0", "5.0.99-next"))
        assertFalse(ReleaseCheck.isNewer("5.0.0", "5.0.0"))
        assertFalse(ReleaseCheck.isNewer("v5.0.0", "5.0.0-next"))
        assertFalse(ReleaseCheck.isNewer("4.9.9", "5.0.0"))
        assertFalse(ReleaseCheck.isNewer("", "5.0.0"))
        assertEquals(listOf(5, 0, 0), ReleaseCheck.parseVersion("v5"))
    }

    private fun a(name: String) = ReleaseCheck.Asset(name, "https://example.invalid/$name", 1)

    @Test
    fun picksThisPhonesReleaseApkAndNeverADebugOne() {
        val assets = listOf(
            a("LOY-Studio-Android-arm64-v8a-debug.apk"), a("LOY-Studio-Android-universal-debug.apk"),
            a("LOY-Dev-Android-arm64-v8a.apk"), a("LOY-Studio-Android-universal.apk"),
            a("LOY-Studio-Android-arm64-v8a.apk"), a("LOY-Studio-macOS-arm64.zip"),
        )
        assertEquals("LOY-Studio-Android-arm64-v8a.apk", ReleaseCheck.pickApk(assets, "LOY-Studio-Android", listOf("arm64-v8a")).first?.name)
        assertEquals("LOY-Studio-Android-universal.apk", ReleaseCheck.pickApk(assets, "LOY-Studio-Android", listOf("x86_64")).first?.name)
        assertEquals("LOY-Studio-Android-arm64-v8a.apk", ReleaseCheck.pickApk(assets, ReleaseCheck.APP_PREFIX, listOf("arm64-v8a")).first?.name)
        val noMain = assets.filterNot { it.name.startsWith("LOY-Studio-Android-") && !it.name.contains("debug") }
        assertNull(ReleaseCheck.pickApk(noMain, ReleaseCheck.APP_PREFIX, listOf("arm64-v8a")).first) // never a Dev APK
        val onlyDebug = assets.filter { it.name.contains("debug") }
        val (none, err) = ReleaseCheck.pickApk(onlyDebug, "LOY-Studio-Android", listOf("arm64-v8a"))
        assertNull(none)
        assertEquals("This release has no signed Android app", err)
    }

    @Test
    fun parsesAGithubRelease() {
        val json = """{"tag_name":"v5.0.2","body":"Fixes","html_url":"https://github.com/x/y/releases/tag/v5.0.2",
            "assets":[{"name":"SHA256SUMS","browser_download_url":"https://github.com/x/SHA256SUMS","size":200},
                      {"name":"bad","browser_download_url":"http://insecure/bad","size":1}]}"""
        val r = ReleaseCheck.parseRelease(json)
        assertEquals("5.0.2", r.version)
        assertEquals(listOf("SHA256SUMS"), r.assets.map { it.name })
    }

    @Test
    fun acceptsOnlyASignedMatchingChecksum() {
        ReleaseCheck.verify(sums, sig, "LOY-Studio-Android-arm64-v8a.apk", apkSha, testKey)
        expectUntrusted { ReleaseCheck.verify(sums, null, "LOY-Studio-Android-arm64-v8a.apk", apkSha, testKey) }
        expectUntrusted { ReleaseCheck.verify(sums, sig, "LOY-Studio-Android-arm64-v8a.apk", "0".repeat(64), testKey) }
        expectUntrusted { ReleaseCheck.verify(sums, sig, "LOY-Studio-Android-universal.apk", apkSha, testKey) }
        val tampered = sums.copyOf().also { it[0] = 'd'.code.toByte() }
        expectUntrusted { ReleaseCheck.verify(tampered, sig, "LOY-Studio-Android-arm64-v8a.apk", apkSha, testKey) }
        // Right signature, wrong key: the real release key must refuse a test-key signature.
        expectUntrusted { ReleaseCheck.verify(sums, sig, "LOY-Studio-Android-arm64-v8a.apk", apkSha) }
        expectUntrusted { ReleaseCheck.verify(sums, "zz".toByteArray(), "LOY-Studio-Android-arm64-v8a.apk", apkSha, testKey) }
    }

    @Test
    fun ed25519MatchesRfc8032TestVector1() {
        val pk = ReleaseCheck.hex("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a")
        val sg = ReleaseCheck.hex(
            "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b",
        )
        assertTrue(Ed25519.verify(pk, ByteArray(0), sg))
        assertFalse(Ed25519.verify(pk, byteArrayOf(1), sg))
    }

    @Test
    fun releaseKeyMatchesTheMacUpdater() {
        val py = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/update_signing.py") }.firstOrNull { it.exists() } ?: return
        val key = Regex("UPDATE_PUBLIC_KEY_HEX = \"([0-9a-f]*)\"").find(py.readText())?.groupValues?.get(1)
        assertEquals(key, ReleaseCheck.PUBLIC_KEY_HEX)
    }

    @Test
    fun verifiesTheRealV500ReleaseWithTheProductionKey() {
        // SHA256SUMS + .sig as CI published them for v5.0.0 (signed with LOY_UPDATE_SIGNING_KEY).
        val sumsReal = javaClass.getResource("/release-v5.0.0/SHA256SUMS")!!.readBytes()
        val sigReal = javaClass.getResource("/release-v5.0.0/SHA256SUMS.sig")!!.readBytes()
        val mac = "618fa171b1f3792e7f4ccf5b53d82852f3c1ba31cdf7506ea1807c8426594112"
        ReleaseCheck.verify(sumsReal, sigReal, "LOY-Studio-macOS-arm64.zip", mac)
        expectUntrusted { ReleaseCheck.verify(sumsReal + "\n".toByteArray(), sigReal, "LOY-Studio-macOS-arm64.zip", mac) }
        // That release has debug APKs only, so the phone finds nothing to install from it.
        val names = ReleaseCheck.parseSha256Sums(String(sumsReal)).keys.map { a(it) }
        assertNull(ReleaseCheck.pickApk(names, "LOY-Studio-Android", listOf("arm64-v8a")).first)
    }

    @Test
    fun parsesSha256SumsLikeTheMac() {
        val m = ReleaseCheck.parseSha256Sums("$apkSha *LOY-Studio-Android-arm64-v8a.apk\nnot a line\n${"g".repeat(64)}  x.apk\n")
        assertEquals(mapOf("LOY-Studio-Android-arm64-v8a.apk" to apkSha), m)
    }

    private fun expectUntrusted(block: () -> Unit) {
        try {
            block(); fail("expected Untrusted")
        } catch (_: ReleaseCheck.Untrusted) {
        }
    }
}
