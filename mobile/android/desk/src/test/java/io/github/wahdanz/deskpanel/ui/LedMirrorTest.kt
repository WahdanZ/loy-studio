package io.github.wahdanz.deskpanel.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class LedMirrorTest {
    @Test
    fun builtInGifResolvesToApkAsset() {
        val src = LedPreviewResolver.resolve("/gifs/17_mode_away_brb.gif", "http://10.0.2.2:18431")
        assertEquals(LedPreviewSource.Asset("public/gifs/17_mode_away_brb.gif"), src)
    }

    @Test
    fun otherRelativePathsResolveAgainstHubUrl() {
        assertEquals(
            LedPreviewSource.HubUrl("http://192.168.1.10:18420/user_gifs/cat.gif"),
            LedPreviewResolver.resolve("/user_gifs/cat.gif", "http://192.168.1.10:18420/"),
        )
        assertEquals(
            LedPreviewSource.HubUrl("http://10.0.2.2:18431/api/hw_clock_preview/ring?color=ff0000"),
            LedPreviewResolver.resolve("/api/hw_clock_preview/ring?color=ff0000", "http://10.0.2.2:18431"),
        )
        assertEquals(LedPreviewSource.None, LedPreviewResolver.resolve("/user_gifs/cat.gif", null))
    }

    @Test
    fun dataUriDecodesToBytes() {
        val raw = byteArrayOf(0x47, 0x49, 0x46, 0x38, 0x39, 0x61)
        val uri = "data:image/gif;base64," + Base64.getEncoder().encodeToString(raw)
        val src = LedPreviewResolver.resolve(uri, null)
        assertTrue(src is LedPreviewSource.Bytes)
        assertArrayEquals(raw, (src as LedPreviewSource.Bytes).data)
    }

    @Test
    fun emptyAndBadPreviewValuesAreRefused() {
        val bad = listOf(
            null,
            "",
            "   ",
            "/gifs/../x.gif",
            "/gifs/..gif",
            "/gifs/sub/a.gif",
            "/gifs/not_a_gif.png",
            "/gifs/space name.gif",
            "/user_gifs/../secret.gif",
            "//evil.example/a.gif",
            "http://evil.example/a.gif",
            "data:text/html;base64,PGh0bWw+",
            "data:image/gif;base64,!!!not-base64!!!",
        )
        for (input in bad) {
            assertEquals("Expected None for $input", LedPreviewSource.None, LedPreviewResolver.resolve(input, "http://10.0.2.2:18431"))
        }
    }
}
