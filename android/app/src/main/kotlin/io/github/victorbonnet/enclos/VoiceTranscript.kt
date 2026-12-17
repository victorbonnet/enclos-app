package io.github.victorbonnet.enclos

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.*

/** A voice conversation in its chat: how long it was, its summary ([coming] while the agent writes it), and all of it on a tap. */
@Composable
internal fun VoiceConversationLine(talk: VoiceTalk, coming: Boolean, open: () -> Unit) {
    val p = palette
    Row(
        Modifier.fillMaxWidth()
            .clip(Shapes.bubbleIn)
            .background(p.surface)
            .border(BorderStroke(1.dp, p.line), Shapes.bubbleIn)
            .clickable(role = Role.Button, onClickLabel = "Open the voice conversation", onClick = open)
            .defaultMinSize(minHeight = 48.dp)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Glyph(Glyphs.mic, p.accent, Modifier.padding(top = 2.dp), size = 16.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Voice conversation · ${talk.length}", style = Type.label, color = p.text)
            val summary = talk.summary
            if (summary != null) {
                Text(remember(summary) { Markdown.plain(summary) }, style = Type.small, color = p.text)
            } else if (coming) {
                Text("Summary on its way", style = Type.small, color = p.textMuted)
            } else talk.firstWords?.let {
                Text("“$it”", style = Type.small, color = p.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(Times.clock(talk.time), style = Type.meta, color = p.textFaint)
        }
        Glyph(Glyphs.chevron, p.textFaint, Modifier.align(Alignment.CenterVertically), size = 16.dp)
    }
}

/** All of the voice conversation [voice] of the conversation [id], as text, its summary first. */
@Composable
internal fun VoiceTranscriptScreen(model: AppModel, id: String, voice: String, back: () -> Unit) {
    val conversation = model.conversations.firstOrNull { it.id == id }
    val lines = model.lines[id].orEmpty()
    val talk = remember(lines, voice) { voiceTalks(lines)[voice] }
    // Deleted meanwhile, or not on this phone: its conversation says what there is.
    val gone = model.ready && (conversation == null || talk == null)
    LaunchedEffect(gone) { if (gone) back() }
    if (conversation == null || talk == null) return
    VoiceTranscript(
        model.agentLabel("${conversation.host}/${conversation.agent}"), model.statusSource(conversation), talk, back,
    ) { Files(conversation.host, it, model.files) { file -> model.fetch(conversation.host, file) } }
}

@Composable
internal fun VoiceTranscript(agent: String, runtime: String, talk: VoiceTalk, back: () -> Unit, files: @Composable (List<Attachment>) -> Unit = {}) {
    val p = palette
    val opened = remember { mutableStateMapOf<Long, Boolean>() }
    GlassScaffold(
        insets = WindowInsets.navigationBars,
        top = {
            AppBar {
                IconButton(Glyphs.back, "Back", back)
                Column(Modifier.weight(1f)) {
                    Text("Voice conversation", style = Type.heading, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("$agent · ${Times.day(talk.time)} · ${talk.length}", style = Type.meta, color = p.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        },
    ) { room ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp + room.calculateTopPadding(), bottom = 12.dp + room.calculateBottomPadding()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            talk.summary?.let { summary ->
                item(key = "summary") {
                    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Summary", style = Type.label, color = p.textMuted)
                        MarkdownText(summary, p.text)
                    }
                }
            }
            items(talk.said, key = { it.seq }) { line ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (line.steps.isNotEmpty()) ToolSteps(line.steps, live = false, expanded = opened[line.seq] == true) {
                        opened[line.seq] = opened[line.seq] != true
                    }
                    if (drawnAs(line) == Drawn.Status) StatusLine(runtime, line.text, Times.clock(line.time))
                    else Bubble(
                        text = line.shownText,
                        time = Times.clock(line.time),
                        outgoing = line.from != "agent",
                        files = line.shownAttachments.takeIf { it.isNotEmpty() }?.let { attached -> { files(attached) } },
                    )
                }
            }
        }
    }
}
