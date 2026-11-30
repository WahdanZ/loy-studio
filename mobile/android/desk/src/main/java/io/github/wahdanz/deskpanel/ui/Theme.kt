package io.github.wahdanz.deskpanel.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Track 01 shared appearance modes for LOY Desk phone. */
enum class AppearanceMode(val key: String) {
    DARK("dark"),
    LIGHT("light"),
    RED_NIGHT("red_night"),
    ADAPTIVE("adaptive");

    companion object {
        fun fromKey(raw: String?): AppearanceMode =
            entries.firstOrNull { it.key == raw } ?: DARK
    }
}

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
    val warn: Color = Color(0xFFEFB066),
    val danger: Color = Color(0xFFFA574F),
    val off: Color,
    val onAccent: Color = Color(0xFF050507),
    val pixel: Boolean = false,
    val light: Boolean = false,
    val redNight: Boolean = false,
    val corner: Dp = 14.dp,
)

object Palettes {
    /** Track 01 Dark OLED palette. */
    val Default = Palette(
        bg = Color(0xFF050507),
        card = Color(0xFF1B1C21),
        border = Color(0xFF31343A),
        text = Color(0xFFF2F2F4),
        clock = Color(0xFFF2F2F4),
        muted = Color(0xFF92939A),
        dim = Color(0xFF60717E),
        accent = Color(0xFF66B9F1),
        accentBg = Color(0xFF122638),
        now = Color(0xFFFA574F),
        ok = Color(0xFF57D7A1),
        warn = Color(0xFFEFB066),
        danger = Color(0xFFFA574F),
        off = Color(0xFF60717E),
        onAccent = Color(0xFF050507),
        pixel = false,
        light = false,
        redNight = false,
        corner = 14.dp,
    )

    /** Track 01 Light (Day) palette — warm paper background, WCAG AA semantic accents. */
    val Light = Palette(
        bg = Color(0xFFF0F0EC),
        card = Color(0xFFFFFFFF),
        border = Color(0xFFD1D2D5),
        text = Color(0xFF17191D),
        clock = Color(0xFF17191D),
        muted = Color(0xFF63656C),
        dim = Color(0xFF8A8D95),
        accent = Color(0xFF235EA7),
        accentBg = Color(0xFFE3EDF8),
        now = Color(0xFFB42321),
        ok = Color(0xFF1E6F4B),
        warn = Color(0xFF995516),
        danger = Color(0xFFB42321),
        off = Color(0xFF52606D),
        onAccent = Color(0xFFFFFFFF),
        pixel = false,
        light = true,
        redNight = false,
        corner = 14.dp,
    )

    /** Track 01 Red Night palette — zero blue/white pixels for dark-room preservation. */
    val RedNight = Palette(
        bg = Color(0xFF070000),
        card = Color(0xFF1B0504),
        border = Color(0xFF37100D),
        text = Color(0xFFBD352E),
        clock = Color(0xFFBD352E),
        muted = Color(0xFF83251E),
        dim = Color(0xFF542018),
        accent = Color(0xFFC7372C),
        accentBg = Color(0xFF2E100D),
        now = Color(0xFFC7372C),
        ok = Color(0xFFA32C23),
        warn = Color(0xFFB52D24),
        danger = Color(0xFFC7372C),
        off = Color(0xFF73201A),
        onAccent = Color(0xFF070000),
        pixel = false,
        light = false,
        redNight = true,
        corner = 14.dp,
    )

    /** Preserved retro LED Pixel look. */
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
        warn = Color(0xFFFFB000),
        danger = Color(0xFFFF3B3B),
        off = Color(0xFF3A3A3A),
        onAccent = Color(0xFF000000),
        pixel = true,
        light = false,
        redNight = false,
        corner = 2.dp,
    )

    /** Resolve active palette from appearance mode, night policy, system dark mode, and pixelLook. */
    fun resolve(
        mode: AppearanceMode,
        isNight: Boolean,
        systemDark: Boolean = true,
        pixelLook: Boolean = false,
    ): Palette {
        if (mode == AppearanceMode.RED_NIGHT || (mode == AppearanceMode.ADAPTIVE && isNight)) {
            return RedNight
        }
        if (pixelLook) return Pixel
        return when (mode) {
            AppearanceMode.LIGHT -> Light
            AppearanceMode.DARK -> Default
            AppearanceMode.ADAPTIVE -> if (systemDark) Default else Light
            AppearanceMode.RED_NIGHT -> RedNight
        }
    }

    /** Canonical Track 01 scene semantic color adapted to the active palette. */
    fun sceneColor(sceneId: String, palette: Palette = Desk.palette): Color {
        val id = sceneId.lowercase()
        if (palette.redNight) {
            return when (id) {
                "coding" -> Color(0xFFA92A1F)
                "meeting", "on_air" -> Color(0xFFC7372C)
                "focus" -> Color(0xFF9E281F)
                "break" -> Color(0xFF9D291E)
                "away" -> Color(0xFF73201A)
                "night" -> Color(0xFFA52B20)
                else -> palette.accent
            }
        }
        if (palette.light) {
            return when (id) {
                "coding" -> Color(0xFF1E6F4B)
                "meeting", "on_air" -> Color(0xFFB42321)
                "focus" -> Color(0xFF235EA7)
                "break" -> Color(0xFF995516)
                "away" -> Color(0xFF52606D)
                "night" -> Color(0xFF7A231A)
                else -> palette.accent
            }
        }
        return when (id) {
            "coding" -> Color(0xFF57D7A1)
            "meeting", "on_air" -> Color(0xFFFA574F)
            "focus" -> Color(0xFF66B9F1)
            "break" -> Color(0xFFEFB066)
            "away" -> Color(0xFF7A8A99)
            "night" -> Color(0xFFA52B20)
            else -> palette.accent
        }
    }
}

/** Switchable desk colours: Track 01 Dark / Light / Red Night or retro LED Pixel look. */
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
    val warn get() = palette.warn
    val danger get() = palette.danger
    val off get() = palette.off
    val onAccent get() = palette.onAccent
    val pixel get() = palette.pixel
    val light get() = palette.light
    val redNight get() = palette.redNight
    val corner get() = palette.corner
}

@Composable
fun DeskTheme(content: @Composable () -> Unit) {
    val scheme = if (Desk.light) {
        lightColorScheme(
            primary = Desk.accent,
            onPrimary = Desk.onAccent,
            background = Desk.bg,
            surface = Desk.card,
            onSurface = Desk.text,
            onBackground = Desk.text,
            outline = Desk.border,
        )
    } else {
        darkColorScheme(
            primary = Desk.accent,
            onPrimary = Desk.onAccent,
            background = Desk.bg,
            surface = Desk.card,
            onSurface = Desk.text,
            onBackground = Desk.text,
            outline = Desk.border,
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
