package io.github.wahdanz.deskpanel.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

data class Palette(
    val bg: Color,
    val card: Color,
    val border: Color,
    val text: Color,
    val clock: Color,
    val muted: Color,
    val dim: Color,
    val accent: Color,
    val accentBg: Color,
    val now: Color,
    val ok: Color,
    val off: Color,
    val pixel: Boolean = false,
    val corner: Dp = 14.dp,
)

object Palettes {
    val Default = Palette(
        bg = Color(0xFF000000),
        card = Color(0xFF0F172A),
        border = Color(0xFF1E293B),
        text = Color(0xFFE2E8F0),
        clock = Color(0xFFCBD5E1),
        muted = Color(0xFF94A3B8),
        dim = Color(0xFF64748B),
        accent = Color(0xFF3B82F6),
        accentBg = Color(0xFF13254A),
        now = Color(0xFFF472B6),
        ok = Color(0xFF22C55E),
        off = Color(0xFF475569),
        pixel = false,
        corner = 14.dp,
    )

    val Pixel = Palette(
        bg = Color(0xFF000000),
        card = Color(0xFF0A0A0A),
        border = Color(0xFF1F1F1F),
        text = Color(0xFFFFB000),
        clock = Color(0xFFFFB000),
        muted = Color(0xFFB37B00),
        dim = Color(0xFF7A5400),
        accent = Color(0xFF00FF66),
        accentBg = Color(0xFF002A12),
        now = Color(0xFFFF3B3B),
        ok = Color(0xFF00FF66),
        off = Color(0xFF3A3A3A),
        pixel = true,
        corner = 2.dp,
    )
}

/** Switchable desk colours: default OLED slate or retro LED Pixel look. */
object Desk {
    var palette by mutableStateOf(Palettes.Default)
    val bg get() = palette.bg
    val card get() = palette.card
    val border get() = palette.border
    val text get() = palette.text
    val clock get() = palette.clock
    val muted get() = palette.muted
    val dim get() = palette.dim
    val accent get() = palette.accent
    val accentBg get() = palette.accentBg
    val now get() = palette.now
    val ok get() = palette.ok
    val off get() = palette.off
    val pixel get() = palette.pixel
    val corner get() = palette.corner
}

@Composable
fun DeskTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Desk.accent,
            background = Desk.bg,
            surface = Desk.card,
            onSurface = Desk.text,
            onBackground = Desk.text,
            outline = Desk.border,
        ),
        content = content,
    )
}
