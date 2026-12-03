package io.github.wahdanz.deskpanel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wahdanz.deskpanel.hub.HubCapabilities
import io.github.wahdanz.deskpanel.hub.HubClient
import io.github.wahdanz.deskpanel.hub.InboxNotificationItem
import io.github.wahdanz.deskpanel.hub.NotificationBridge
import io.github.wahdanz.deskpanel.hub.NotificationInboxState

/**
 * Native Kotlin Compose Unified Notification Inbox (P3B / ADR-004).
 *
 * Uses Track 01 semantic tokens (#000000 OLED surface, #57D7A1, #66B9F1, #EFB066, #FA574F).
 * Opens cleanly over StandBy / Adaptive Touch Bar without destroying active application context
 * or running developer tasks. Responsive across portrait, landscape, phones, and tablets.
 */
@Composable
fun UnifiedInboxView(
    inbox: NotificationInboxState,
    link: HubClient.Link,
    capabilities: HubCapabilities,
    onAck: (String) -> Unit,
    onDismissLoy: (String) -> Unit,
    onDismissSource: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val codingGreen = Color(0xFF57D7A1)
    val focusBlue = Color(0xFF66B9F1)
    val attentionAmber = Color(0xFFEFB066)
    val dangerRed = Color(0xFFFA574F)

    var activeTab by remember { mutableStateOf("inbox") } // inbox | history | prefs
    var filter by remember { mutableStateOf("all") } // all | unread | developer | android
    var groupBy by remember { mutableStateOf("flat") } // flat | app | category
    var searchQuery by remember { mutableStateOf("") }
    var expandedId by remember { mutableStateOf<String?>(null) }
    var policyState by remember { mutableStateOf(NotificationBridge.policy) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Desk.card)
            .border(1.dp, Desk.muted.copy(alpha = 0.24f), RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Header with unread count & immediate return to active context/deck
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Notification Inbox", color = Desk.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    if (inbox.unreadCount > 0) {
                        Text(
                            text = "${inbox.unreadCount} unread",
                            color = attentionAmber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(99.dp))
                                .background(attentionAmber.copy(alpha = 0.16f))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                Text(
                    text = "LOY Focus: ${if (inbox.loyFocusActive) "ON" else "OFF"} · OS Focus: ${inbox.osFocusStatus}",
                    color = Desk.muted,
                    fontSize = 11.sp,
                )
            }
            Text(
                text = "Back",
                color = focusBlue,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(99.dp))
                    .background(focusBlue.copy(alpha = 0.16f))
                    .clickable(onClick = onClose)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }

        // Offline / Reconnecting / Permission-Required states
        if (link !is HubClient.Link.Connected) {
            Text(
                text = when (link) {
                    is HubClient.Link.Connecting -> "Reconnecting to Mac hub…"
                    is HubClient.Link.Offline -> "Offline · ${link.reason}"
                    else -> "Not connected to Mac hub"
                },
                color = attentionAmber,
                fontSize = 12.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(attentionAmber.copy(alpha = 0.14f))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        } else if (!capabilities.canReadPersonal) {
            Text(
                text = "Personal notifications are restricted on this display (room-safe mode).",
                color = Desk.muted,
                fontSize = 12.sp,
            )
            return@Column
        }

        // Primary Tabs: Inbox | History | Preferences
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("inbox" to "Inbox", "history" to "History (${inbox.history.size})", "prefs" to "Preferences").forEach { (id, lbl) ->
                val sel = activeTab == id
                Text(
                    text = lbl,
                    color = if (sel) focusBlue else Desk.text.copy(alpha = 0.78f),
                    fontSize = 11.sp,
                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .background((if (sel) focusBlue else Desk.muted).copy(alpha = if (sel) 0.22f else 0.10f))
                        .clickable { activeTab = id }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }

        if (activeTab == "prefs") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (NotificationBridge.listenerConnected) "Android Notification Access: Connected" else "Android Notification Access: Not granted",
                    color = if (NotificationBridge.listenerConnected) codingGreen else attentionAmber,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Share Android notifications to Mac", color = Desk.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text("Defaults OFF · Metadata-only unless preview opted in · OTPs always redacted", color = Desk.muted, fontSize = 11.sp)
                    }
                    Switch(
                        checked = policyState.enabled,
                        onCheckedChange = { on ->
                            policyState = policyState.copy(enabled = on)
                            NotificationBridge.policy = policyState
                        },
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Allow remote phone dismissal", color = Desk.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text("Only dismisses on phone after explicit confirmation", color = Desk.muted, fontSize = 11.sp)
                    }
                    Switch(
                        checked = policyState.allowSourceDismiss,
                        onCheckedChange = { on ->
                            policyState = policyState.copy(allowSourceDismiss = on)
                            NotificationBridge.policy = policyState
                        },
                    )
                }
            }
            return@Column
        }

        // Search + Filter + Grouping controls
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            singleLine = true,
            placeholder = { Text("Search notifications…", fontSize = 12.sp) },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf("all" to "All", "unread" to "Unread", "developer" to "Developer", "android" to "Android").forEach { (id, lbl) ->
                val sel = filter == id
                Text(
                    text = lbl,
                    color = if (sel) codingGreen else Desk.muted,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .background((if (sel) codingGreen else Desk.muted).copy(alpha = if (sel) 0.18f else 0.10f))
                        .clickable { filter = id }
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                )
            }
            listOf("flat" to "Flat", "app" to "By App", "category" to "By Category").forEach { (id, lbl) ->
                val sel = groupBy == id
                Text(
                    text = lbl,
                    color = if (sel) focusBlue else Desk.muted,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .background((if (sel) focusBlue else Desk.muted).copy(alpha = if (sel) 0.18f else 0.10f))
                        .clickable { groupBy = id }
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                )
            }
        }

        val items = inbox.filteredItems(
            showHistory = activeTab == "history",
            filter = filter,
            query = searchQuery,
        )
        if (items.isEmpty()) {
            Text(
                text = if (activeTab == "history") "No notification history yet." else "All caught up — no active notifications.",
                color = Desk.muted,
                fontSize = 13.sp,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            return@Column
        }

        val grouped: Map<String, List<InboxNotificationItem>> = when (groupBy) {
            "app" -> items.groupBy { it.appLabel }
            "category" -> items.groupBy { it.category }
            else -> mapOf("" to items)
        }

        grouped.forEach { (groupHeader, groupItems) ->
            if (groupHeader.isNotEmpty()) {
                Text(
                    text = "${groupHeader.uppercase()} (${groupItems.size})",
                    color = Desk.muted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            groupItems.forEach { n ->
                val expanded = expandedId == n.notificationId
                val prioColor = when (n.priority) {
                    "urgent", "high" -> dangerRed
                    "attention" -> attentionAmber
                    "low" -> codingGreen
                    else -> focusBlue
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Desk.bg.copy(alpha = 0.65f))
                        .border(1.dp, prioColor.copy(alpha = if (n.acknowledged) 0.18f else 0.42f), RoundedCornerShape(12.dp))
                        .clickable { expandedId = if (expanded) null else n.notificationId }
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = n.title.ifBlank { n.appLabel },
                            color = if (n.acknowledged) Desk.muted else Desk.text,
                            fontSize = 13.sp,
                            fontWeight = if (n.acknowledged) FontWeight.Medium else FontWeight.Bold,
                            maxLines = if (expanded) 3 else 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = when {
                                n.dismissSourcePending -> "Dismissing…"
                                n.sourceUnavailable -> "Source offline"
                                n.acknowledged -> "Ack"
                                else -> n.priority
                            },
                            color = prioColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    if (n.subtitle.isNotBlank()) {
                        Text(
                            text = n.subtitle,
                            color = Desk.muted,
                            fontSize = 12.sp,
                            maxLines = if (expanded) 5 else 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (activeTab == "inbox" && (expanded || !n.acknowledged)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!n.acknowledged && capabilities.canAckNotifications) {
                                Text(
                                    text = "Ack",
                                    color = codingGreen,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(codingGreen.copy(alpha = 0.14f))
                                        .clickable { onAck(n.notificationId) }
                                        .padding(horizontal = 9.dp, vertical = 4.dp),
                                )
                            }
                            if (capabilities.canAckNotifications) {
                                Text(
                                    text = "Dismiss in LOY",
                                    color = Desk.muted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Desk.muted.copy(alpha = 0.14f))
                                        .clickable { onDismissLoy(n.notificationId) }
                                        .padding(horizontal = 9.dp, vertical = 4.dp),
                                )
                            }
                            if (n.canDismissSource && !n.dismissSourcePending && capabilities.canDismissSourceNotifications) {
                                Text(
                                    text = "Dismiss on Phone",
                                    color = attentionAmber,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(attentionAmber.copy(alpha = 0.14f))
                                        .clickable { onDismissSource(n.notificationId) }
                                        .padding(horizontal = 9.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
