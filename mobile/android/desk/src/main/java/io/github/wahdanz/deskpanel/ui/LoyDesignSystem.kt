package io.github.wahdanz.deskpanel.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * P4 Unified Design System built on Track 01 semantic tokens (Theme.kt / tokens.json).
 *
 * Principles:
 * - OLED black canvas (#050507) with restrained neutral surfaces, zero neon/glassmorphism.
 * - Minimum 48dp touch targets on interactive keys and controls.
 * - Tabular numerals ("tnum") on all clocks, timers, and telemetry.
 * - Color is always paired with a text label or glyph (never color-only status).
 */
object LoyTokens {
    val spaceXs = 4.dp
    val spaceSm = 8.dp
    val spaceMd = 12.dp
    val spaceLg = 16.dp
    val spaceXl = 24.dp

    val radiusChip = 8.dp
    val radiusKey = 12.dp
    val radiusCard = 16.dp
    val radiusPill = 999.dp

    val minTouchTarget = 48.dp
    const val motionMs = 180

    val tabular = TextStyle(fontFeatureSettings = "tnum")
}

@Immutable
enum class LoyViewport {
    COMPACT_PORTRAIT,
    WIDE_LANDSCAPE,
    TABLET_WIDE;

    val isWide: Boolean get() = this != COMPACT_PORTRAIT
    val isPortrait: Boolean get() = this == COMPACT_PORTRAIT

    val clockHeroSize: TextUnit
        get() = when (this) {
            COMPACT_PORTRAIT -> 74.sp
            WIDE_LANDSCAPE -> 108.sp
            TABLET_WIDE -> 124.sp
        }

    val clockMediumSize: TextUnit
        get() = when (this) {
            COMPACT_PORTRAIT -> 44.sp
            WIDE_LANDSCAPE -> 54.sp
            TABLET_WIDE -> 64.sp
        }

    val titleSize: TextUnit
        get() = when (this) {
            COMPACT_PORTRAIT -> 22.sp
            WIDE_LANDSCAPE -> 26.sp
            TABLET_WIDE -> 30.sp
        }

    val gridColumns: Int
        get() = when (this) {
            COMPACT_PORTRAIT -> 2
            WIDE_LANDSCAPE -> 4
            TABLET_WIDE -> 4
        }

    companion object {
        fun resolve(maxWidth: Dp, maxHeight: Dp): LoyViewport = when {
            maxWidth >= 960.dp -> TABLET_WIDE
            maxWidth >= 560.dp && maxWidth >= maxHeight -> WIDE_LANDSCAPE
            else -> COMPACT_PORTRAIT
        }
    }
}

@Composable
fun LoySurfaceCard(
    modifier: Modifier = Modifier,
    padding: Dp = LoyTokens.spaceLg,
    borderColor: Color = Desk.border,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(LoyTokens.radiusCard))
            .background(Desk.card)
            .border(1.dp, borderColor, RoundedCornerShape(LoyTokens.radiusCard))
            .padding(padding),
        content = content,
    )
}

@Composable
fun LoySectionKicker(
    text: String,
    color: Color = Desk.muted,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text.uppercase(),
        color = color,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.5.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/**
 * Accessible status pill: dot + label + semantic tint (never color-only).
 */
@Composable
fun LoyStatusPill(
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val bg by animateColorAsState(color.copy(alpha = 0.14f), tween(LoyTokens.motionMs), label = "pillBg")
    val clickMod = if (onClick != null) {
        Modifier.clickable(role = Role.Button, onClick = onClick)
    } else {
        Modifier
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(LoyTokens.radiusPill))
            .background(bg)
            .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(LoyTokens.radiusPill))
            .then(clickMod)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(
            text = label,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Tactile action key (>=48dp touch target) for Touch Bar 2.0, Stream Deck grids, and media controls.
 */
@Composable
fun LoyActionKey(
    label: String,
    subtitle: String? = null,
    accent: Color = Desk.accent,
    enabled: Boolean = true,
    selected: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bgColor by animateColorAsState(
        targetValue = when {
            !enabled -> Desk.card.copy(alpha = 0.55f)
            selected -> accent.copy(alpha = 0.24f)
            else -> Desk.card
        },
        animationSpec = tween(LoyTokens.motionMs),
        label = "keyBg",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            !enabled -> Desk.border.copy(alpha = 0.45f)
            selected -> accent
            else -> accent.copy(alpha = 0.42f)
        },
        animationSpec = tween(LoyTokens.motionMs),
        label = "keyBorder",
    )
    Column(
        modifier = modifier
            .defaultMinSize(minWidth = LoyTokens.minTouchTarget, minHeight = LoyTokens.minTouchTarget)
            .clip(RoundedCornerShape(LoyTokens.radiusKey))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(LoyTokens.radiusKey))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = if (subtitle != null) "$label, $subtitle" else label
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = label,
            color = if (enabled) Desk.text else Desk.muted,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = if (enabled) accent else Desk.dim,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun LoyProgressBar(
    progress: Float,
    color: Color = Desk.accent,
    modifier: Modifier = Modifier,
) {
    val animated by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(LoyTokens.motionMs),
        label = "progress",
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(LoyTokens.radiusPill))
            .background(Desk.border),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(animated)
                .fillMaxHeight()
                .clip(RoundedCornerShape(LoyTokens.radiusPill))
                .background(color),
        )
    }
}

@Composable
fun LoyEmptyState(
    title: String,
    detail: String,
    accent: Color = Desk.muted,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, color = Desk.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text(detail, color = Desk.muted, fontSize = 13.sp)
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(4.dp))
            LoyStatusPill(label = actionLabel, color = accent, onClick = onAction)
        }
    }
}

/**
 * Low-contrast OLED-safe bottom navigation bar with tap-to-jump page labels and unread count.
 */
@Composable
fun LoyPageNavBar(
    labels: List<String>,
    selectedIndex: Int,
    unreadCount: Int,
    onSelectPage: (Int) -> Unit,
    onOpenInbox: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .horizontalScroll(rememberScrollState())
            .clip(RoundedCornerShape(LoyTokens.radiusPill))
            .background(Desk.card.copy(alpha = 0.72f))
            .border(1.dp, Desk.border.copy(alpha = 0.55f), RoundedCornerShape(LoyTokens.radiusPill))
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        labels.forEachIndexed { idx, lbl ->
            val selected = idx == selectedIndex
            Text(
                text = lbl,
                color = if (selected) Desk.text else Desk.muted,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(LoyTokens.radiusPill))
                    .background(if (selected) Desk.border.copy(alpha = 0.65f) else Color.Transparent)
                    .clickable { onSelectPage(idx) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
        if (unreadCount > 0) {
            Spacer(Modifier.width(2.dp))
            LoyStatusPill(
                label = "Inbox ($unreadCount)",
                color = Desk.warn,
                onClick = onOpenInbox,
            )
        }
    }
}
