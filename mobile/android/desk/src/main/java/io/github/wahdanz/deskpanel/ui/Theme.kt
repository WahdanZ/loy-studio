package io.github.wahdanz.deskpanel.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Same colours as LOY Studio's dashboard: black for OLED, soft slate text. */
object Desk {
    val bg = Color(0xFF000000)
    val card = Color(0xFF0F172A)
    val border = Color(0xFF1E293B)
    val text = Color(0xFFE2E8F0)
    val clock = Color(0xFFCBD5E1)
    val muted = Color(0xFF94A3B8)
    val dim = Color(0xFF64748B)
    val accent = Color(0xFF3B82F6)
    val accentBg = Color(0xFF13254A)
    val now = Color(0xFFF472B6)
    val ok = Color(0xFF22C55E)
    val off = Color(0xFF475569)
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
