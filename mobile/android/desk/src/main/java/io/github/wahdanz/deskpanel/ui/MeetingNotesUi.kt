package io.github.wahdanz.deskpanel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wahdanz.deskpanel.DeskController
import io.github.wahdanz.deskpanel.data.MeetingExport
import io.github.wahdanz.deskpanel.data.MeetingNoteRecord
import io.github.wahdanz.deskpanel.hub.HubClient
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val RECORD_RED = Color(0xFFEF4444)

private enum class MeetingTab(val label: String) {
    TRANSCRIPT("Transcript"),
    NOTES("Notes"),
    SUMMARY("Summary"),
    TODOS("To-Do"),
}

/** Dashboard card for quick meeting recording, live transcript snippet, and opening the full view. */
@Composable
fun MeetingNotesCard(s: DashState, a: DashActions) {
    val m = s.meetingNotes
    val active = m.activeRecord

    if (m.isRecording) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(RECORD_RED))
            Text(
                active?.title ?: "Recording meeting",
                color = Desk.text,
                fontSize = if (s.compact) 15.sp else 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            DeskButton("■ Stop", small = true, onClick = a.stopMeetingRecording)
            DeskButton("Open", small = true, onClick = a.openMeetingNotes)
        }
        val preview = m.partialText.ifBlank { active?.transcript?.lastOrNull()?.text.orEmpty() }
        if (preview.isNotBlank()) {
            Text(
                preview,
                color = Desk.muted,
                fontSize = if (s.compact) 13.sp else 15.sp,
                fontStyle = if (m.partialText.isNotBlank()) FontStyle.Italic else FontStyle.Normal,
                maxLines = if (s.compact) 2 else 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
        } else if (!s.compact) {
            Text("Listening for speech…", color = Desk.dim, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
        }
        return
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        DeskButton("🎙 Record", small = s.compact, onClick = { a.startMeetingRecording(null) })
        DeskButton(
            if (m.records.isEmpty()) "Notes" else "Open (${m.records.size})",
            small = s.compact,
            onClick = a.openMeetingNotes,
        )
    }

    if (active == null) {
        if (!s.compact) {
            Text(
                "Tap Record during a meeting to capture live transcript, notes, summary, and to-dos.",
                color = Desk.dim,
                fontSize = 14.sp,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        return
    }

    val openTodos = active.todos.count { !it.done }
    val meta = buildList {
        if (active.transcript.isNotEmpty()) add("${active.transcript.size} lines")
        if (openTodos > 0) add("$openTodos to-do")
    }.joinToString(" · ")

    Text(
        active.title + if (meta.isNotEmpty()) "  ·  $meta" else "",
        color = Desk.text,
        fontSize = if (s.compact) 13.sp else 15.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 8.dp),
    )

    val snippet = active.summary.ifBlank {
        active.manualNotes.ifBlank { active.transcript.lastOrNull()?.text.orEmpty() }
    }
    if (snippet.isNotBlank() && !s.compact) {
        Text(
            snippet,
            color = Desk.muted,
            fontSize = 13.sp,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** Full-screen Meeting Notes workspace: live transcript, manual notes, summary, to-dos, and saved history. */
@Composable
fun MeetingNotesScreen(
    ctl: DeskController,
    requestMic: (() -> Unit) -> Unit,
    onClose: () -> Unit,
) {
    val state by ctl.meetingNotes.collectAsState()
    var tab by remember { mutableStateOf(MeetingTab.TRANSCRIPT) }
    var showHistory by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (state.records.isEmpty()) {
            ctl.openOrCreateMeetingDraft()
        }
    }

    val active = state.activeRecord

    Column(
        Modifier
            .fillMaxSize()
            .background(Desk.bg)
            .safeDrawingPadding()
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header row
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (state.isRecording) {
                Box(Modifier.size(11.dp).clip(CircleShape).background(RECORD_RED))
            }
            Text(
                if (showHistory) "Meeting History" else (active?.title ?: "Meeting Notes"),
                color = Desk.text,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (state.isRecording) {
                DeskButton("■ Stop", small = true, onClick = { ctl.stopMeetingRecording() })
            } else {
                DeskButton("🎙 Record", small = true, onClick = {
                    requestMic {
                        showHistory = false
                        tab = MeetingTab.TRANSCRIPT
                        ctl.startMeetingRecording(targetRecordId = active?.id?.takeIf { active.endedAt == null })
                    }
                })
            }
            if (!showHistory && active != null) {
                DeskButton(
                    if (state.isSummarizing) "…" else "✨ Summarize",
                    small = true,
                    enabled = !state.isSummarizing && (active.transcript.isNotEmpty() || active.manualNotes.isNotBlank()),
                    onClick = {
                        ctl.summarizeMeeting(active.id)
                        tab = MeetingTab.SUMMARY
                    },
                )
            }
            DeskButton(
                if (showHistory) "Back" else "History (${state.records.size})",
                small = true,
                onClick = { showHistory = !showHistory },
            )
            DeskButton("Done", small = true, onClick = onClose)
        }

        // Status line
        state.statusMessage?.let { msg ->
            Text(msg, color = if (state.isRecording) RECORD_RED else Desk.muted, fontSize = 13.sp)
        }

        // A finished meeting: share it, or keep a copy on the Mac.
        if (!showHistory && active != null && !state.isRecording && active.endedAt != null) {
            val context = LocalContext.current
            val link by ctl.hubClient.link.collectAsState()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                DeskButton("Share as Markdown", small = true, onClick = { shareMeeting(context, active, MeetingExport.Format.MARKDOWN) })
                DeskButton("Share as text", small = true, onClick = { shareMeeting(context, active, MeetingExport.Format.TEXT) })
                if (link is HubClient.Link.Connected) {
                    DeskButton("Send to Mac", small = true, onClick = { ctl.sendMeetingToMac(active.id) })
                }
            }
        }

        if (showHistory) {
            MeetingHistoryPane(
                records = state.records,
                activeId = active?.id,
                onSelect = { id ->
                    ctl.selectMeetingRecord(id)
                    showHistory = false
                },
                onNew = {
                    ctl.openOrCreateMeetingDraft()
                    showHistory = false
                },
                onDelete = { ctl.deleteMeetingRecord(it) },
            )
            return
        }

        // Tab strip
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            for (t in MeetingTab.entries) {
                val badge = when (t) {
                    MeetingTab.TODOS -> active?.todos?.count { !it.done }?.takeIf { it > 0 }?.let { " ($it)" } ?: ""
                    MeetingTab.TRANSCRIPT -> active?.transcript?.size?.takeIf { it > 0 }?.let { " ($it)" } ?: ""
                    else -> ""
                }
                DeskButton(
                    text = t.label + badge,
                    active = tab == t,
                    small = true,
                    onClick = { tab = t },
                )
            }
        }

        if (active == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                DeskButton("Start new meeting note", onClick = { ctl.openOrCreateMeetingDraft() })
            }
            return
        }

        // Tab content
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Desk.card)
                .border(1.dp, Desk.border, RoundedCornerShape(16.dp))
                .padding(16.dp),
        ) {
            when (tab) {
                MeetingTab.TRANSCRIPT -> TranscriptPane(active, state.isRecording, state.partialText)
                MeetingTab.NOTES -> ManualNotesPane(
                    record = active,
                    onTitleChange = { ctl.updateMeetingTitle(active.id, it) },
                    onNotesChange = { ctl.updateMeetingManualNotes(active.id, it) },
                )
                MeetingTab.SUMMARY -> SummaryPane(
                    record = active,
                    isSummarizing = state.isSummarizing,
                    onRegenerate = { ctl.summarizeMeeting(active.id) },
                )
                MeetingTab.TODOS -> TodosPane(
                    record = active,
                    onToggle = { ctl.toggleMeetingTodo(active.id, it) },
                    onAdd = { ctl.addMeetingTodo(active.id, it) },
                    onRemove = { ctl.removeMeetingTodo(active.id, it) },
                )
            }
        }
    }
}

@Composable
private fun TranscriptPane(record: MeetingNoteRecord, isRecording: Boolean, partialText: String) {
    val scroll = rememberScrollState()
    LaunchedEffect(record.transcript.size, partialText) {
        scroll.animateScrollTo(scroll.maxValue)
    }
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    Column(
        Modifier.fillMaxSize().verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (record.transcript.isEmpty() && partialText.isBlank()) {
            Text(
                if (isRecording) "Listening… speak near the phone to see live transcription."
                else "No transcript yet. Tap 🎙 Record above to start live speech-to-text.",
                color = Desk.muted,
                fontSize = 15.sp,
            )
            return
        }
        for (line in record.transcript) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Text(fmt.format(Date(line.ts)), color = Desk.dim, fontSize = 13.sp)
                Text(line.text, color = Desk.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
            }
        }
        if (partialText.isNotBlank()) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Text("now", color = RECORD_RED, fontSize = 13.sp)
                Text(partialText, color = Desk.muted, fontSize = 16.sp, fontStyle = FontStyle.Italic, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ManualNotesPane(
    record: MeetingNoteRecord,
    onTitleChange: (String) -> Unit,
    onNotesChange: (String) -> Unit,
) {
    var title by remember(record.id) { mutableStateOf(record.title) }
    var notes by remember(record.id) { mutableStateOf(record.manualNotes) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedTextField(
            value = title,
            onValueChange = {
                title = it.take(80)
                onTitleChange(title)
            },
            label = { Text("Meeting title") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = notes,
            onValueChange = {
                notes = it.take(8000)
                onNotesChange(notes)
            },
            label = { Text("Notes (tip: start a line with TODO: to add action items)") },
            modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp),
        )
    }
}

@Composable
private fun SummaryPane(
    record: MeetingNoteRecord,
    isSummarizing: Boolean,
    onRegenerate: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Summary", color = Desk.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (record.summarySource.isNotBlank()) {
                val label = when (record.summarySource) {
                    "gemini" -> "Gemini"
                    "openai" -> "OpenAI"
                    else -> "Offline"
                }
                Text(
                    label,
                    color = Desk.accent,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Desk.accentBg)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            DeskButton(
                if (isSummarizing) "Working…" else "Regenerate",
                small = true,
                enabled = !isSummarizing && (record.transcript.isNotEmpty() || record.manualNotes.isNotBlank()),
                onClick = onRegenerate,
            )
        }
        if (record.summary.isBlank()) {
            Text(
                "No summary yet. Stop recording or tap ✨ Summarize to generate a summary and to-do list from your transcript and notes.",
                color = Desk.muted,
                fontSize = 15.sp,
            )
        } else {
            Text(record.summary, color = Desk.text, fontSize = 16.sp, lineHeight = 24.sp)
        }
    }
}

@Composable
private fun TodosPane(
    record: MeetingNoteRecord,
    onToggle: (Long) -> Unit,
    onAdd: (String) -> Unit,
    onRemove: (Long) -> Unit,
) {
    var draft by remember(record.id) { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it.take(180) },
                placeholder = { Text("Add a meeting to-do") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            DeskButton("Add", small = true, enabled = draft.isNotBlank(), onClick = {
                onAdd(draft)
                draft = ""
            })
        }
        if (record.todos.isEmpty()) {
            Text(
                "No to-dos yet. Tap ✨ Summarize to extract action items automatically, or add one above.",
                color = Desk.muted,
                fontSize = 15.sp,
            )
        }
        for (todo in record.todos) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                Text(
                    (if (todo.done) "☑  " else "☐  ") + todo.text,
                    color = if (todo.done) Desk.dim else Desk.text,
                    fontSize = 17.sp,
                    textDecoration = if (todo.done) TextDecoration.LineThrough else null,
                    modifier = Modifier.weight(1f).clickableNoRipple { onToggle(todo.id) },
                )
                Text(
                    "✕",
                    color = Desk.dim,
                    fontSize = 17.sp,
                    modifier = Modifier.padding(start = 12.dp).clickableNoRipple { onRemove(todo.id) },
                )
            }
        }
    }
}

@Composable
private fun MeetingHistoryPane(
    records: List<MeetingNoteRecord>,
    activeId: String?,
    onSelect: (String) -> Unit,
    onNew: () -> Unit,
    onDelete: (String) -> Unit,
) {
    val fmt = remember { SimpleDateFormat("MMM d · HH:mm", Locale.getDefault()) }
    // Deleting removes the transcript for good, so it always asks first.
    var confirmDelete by remember { mutableStateOf<MeetingNoteRecord?>(null) }
    confirmDelete?.let { r ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = Desk.card,
            title = { Text("Delete this meeting?", color = Desk.text) },
            text = {
                Text(
                    "\"${r.title}\" (${fmt.format(Date(r.startedAt))}): its transcript, notes and to-dos are removed from this phone. Share it first to keep a copy.",
                    color = Desk.muted,
                )
            },
            confirmButton = {
                TextButton(onClick = { onDelete(r.id); confirmDelete = null }) { Text("Delete", color = RECORD_RED) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text("Keep", color = Desk.text) }
            },
        )
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        DeskButton("+ New meeting note", small = true, onClick = onNew)
        if (records.isEmpty()) {
            Text("No saved meetings yet.", color = Desk.muted, fontSize = 15.sp)
            return
        }
        for (r in records) {
            val selected = r.id == activeId
            val openTodos = r.todos.count { !it.done }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (selected) Desk.accentBg else Desk.card)
                    .border(1.dp, if (selected) Desk.accent else Desk.border, RoundedCornerShape(14.dp))
                    .clickableNoRipple { onSelect(r.id) }
                    .padding(14.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(r.title, color = Desk.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${fmt.format(Date(r.startedAt))}  ·  ${r.transcript.size} lines  ·  $openTodos open to-do(s)",
                        color = Desk.muted,
                        fontSize = 13.sp,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    "✕",
                    color = Desk.dim,
                    fontSize = 18.sp,
                    modifier = Modifier.padding(4.dp).clickableNoRipple { confirmDelete = r },
                )
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

/** Opens the share sheet with the meeting as a file (and as text when it is short). */
private fun shareMeeting(context: Context, record: MeetingNoteRecord, format: MeetingExport.Format) {
    val body = MeetingExport.render(record, format)
    // Shared from the cache, so a copy never piles up in the app's files.
    val dir = File(context.cacheDir, "meeting-exports").apply { mkdirs() }
    dir.listFiles()?.forEach { it.delete() }
    val file = File(dir, MeetingExport.fileName(record, format)).apply { writeText(body, Charsets.UTF_8) }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = format.mime
        putExtra(Intent.EXTRA_SUBJECT, record.title)
        putExtra(Intent.EXTRA_STREAM, uri)
        if (body.length <= 100_000) putExtra(Intent.EXTRA_TEXT, body)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share meeting").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
