package pass.ui

import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import pass.Clip
import pass.Entry
import pass.Moving
import pass.State
import pass.link.SendState
import pass.size

class HomeActions(
    val settings: () -> Unit, val sendClip: () -> Unit, val cancel: (String) -> Unit, val retry: (String) -> Unit,
    /** Returns what to say it did, or null when it could not. */
    val use: (Entry) -> String?,
)

@Composable fun Home(state: State, clip: Clip?, actions: HomeActions) {
    val bars = WindowInsets.systemBars.asPaddingValues()
    // "just now" does not stay true by itself.
    val now by produceState(System.currentTimeMillis(), state.received) { while (true) { value = System.currentTimeMillis(); delay(20_000) } }
    val coming = state.incoming?.takeIf { item -> state.received.none { it.id == item.id } && takesLong(item) }
    val going = state.outgoing.filter { it.state != SendState.SENDING || takesLong(it) }
    LazyColumn(Modifier.fillMaxSize().background(Colors.back), contentPadding = PaddingValues(top = bars.calculateTopPadding(), bottom = bars.calculateBottomPadding() + 20.dp)) {
        item(key = "head") { Head(state, actions.settings) }
        if (clip != null) item(key = "clip") { ClipLine(clip, state.mac, actions.sendClip) }
        itemsIndexed(going, key = { _, item -> item.id }) { _, item -> GoingRow(item, state.mac, actions, Modifier.animateItem()) }
        item(key = "label") { Label("Received") }
        // What arrives has its place in the list from the start, and keeps it.
        if (coming != null) item(key = "got" + coming.id) { ComingRow(coming, state.received.isEmpty(), actions, Modifier.animateItem()) }
        else if (state.received.isEmpty()) item(key = "empty") { Empty() }
        itemsIndexed(state.received, key = { _, entry -> "got" + entry.id }) { i, entry -> EntryRow(entry, i == 0 && coming == null, i == state.received.lastIndex, now, actions.use, Modifier.animateItem()) }
    }
}

/** A row for something that is there in no time would only make the list jump. It counts from when it began, and not from when it is first seen here. */
@Composable private fun takesLong(item: Moving): Boolean = key(item.id) {
    val left = 500 - (SystemClock.elapsedRealtime() - item.since)
    val long by produceState(left <= 0, item.id) { if (left > 0) delay(left); value = true }
    long
}

@Composable fun status(state: State) = when {
    !state.connected -> "Not connected"
    state.over.isEmpty() -> "Connected"
    else -> "Connected over ${state.over}"
}

@Composable private fun Head(state: State, onSettings: () -> Unit) = Row(Modifier.padding(start = 22.dp, end = 8.dp, top = 24.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        Text(state.mac ?: "Mac", style = MaterialTheme.typography.headlineLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(status(state), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, if (state.connected) Colors.dim else Colors.bad)
    }
    Button(Icons.Settings, "Settings", onClick = onSettings)
}

/** What is copied, ready to go. The size never gets cut off, the name does. */
@Composable private fun ClipLine(clip: Clip, mac: String?, onSend: () -> Unit) {
    var sent by remember(clip) { mutableStateOf(false) }
    LaunchedEffect(sent) { if (sent) { delay(1400); sent = false } }
    val file = clip.sources.isNotEmpty()
    Row(
        Modifier.padding(horizontal = 12.dp).fillMaxWidth().heightIn(min = 80.dp).clip(RoundedCornerShape(28.dp)).background(Colors.high)
            .padding(start = if (file) 16.dp else 22.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        if (file) Tile(clip.kind, clip.sources[0].path, 44.dp, source = clip.sources[0])
        Column(Modifier.weight(1f)) {
            Text("Clipboard", color = Colors.dim, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(clip.label, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (file) Text(size(clip.size), color = Colors.dim, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
            }
        }
        FilledIconButton({ sent = true; onSend() }, Modifier.size(56.dp), shape = RoundedCornerShape(18.dp)) {
            Icon(if (sent) Icons.Check else Icons.Send, "Send clipboard to ${mac ?: "Mac"}", Modifier.size(24.dp))
        }
    }
}

private fun why(item: Moving, mac: String?) = when {
    item.state == SendState.WAITING -> "Waiting for ${mac ?: "your Mac"}"
    item.why == "space" -> "No space on the Mac"
    item.why == "cancelled" -> "Stopped on the Mac"
    item.why == "gone" -> "The file is gone"
    else -> "Didn’t send"
}

@Composable private fun GoingRow(item: Moving, mac: String?, actions: HomeActions, modifier: Modifier) {
    val failed = item.state == SendState.FAILED
    Row(
        modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(if (failed) Colors.badBack else Colors.card)
            .heightIn(min = 66.dp).padding(start = 14.dp, end = 6.dp, top = 9.dp, bottom = 9.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        Tile(item.kind, item.label, 42.dp, way = if (item.state == SendState.SENDING) Icons.Up else null)
        Column(Modifier.weight(1f)) {
            if (item.state == SendState.SENDING) Bar(item)
            else {
                Text(item.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(why(item, mac), color = if (failed) Colors.bad else Colors.dim, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (failed) TextButton({ actions.retry(item.id) }) { Text("Retry", color = Colors.bad) }
        Button(Icons.Close, if (failed) "Remove" else "Cancel", size = 19.dp) { actions.cancel(item.id) }
    }
}

@Composable private fun ComingRow(item: Moving, last: Boolean, actions: HomeActions, modifier: Modifier) {
    val bottom = if (last) 24.dp else 5.dp
    Row(
        modifier.padding(start = 12.dp, end = 12.dp, bottom = if (last) 0.dp else 3.dp).fillMaxWidth().height(66.dp).clip(RoundedCornerShape(24.dp, 24.dp, bottom, bottom)).background(Colors.card).padding(start = 14.dp, end = 6.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        Tile(item.kind, item.label, 42.dp, way = Icons.Down)
        Column(Modifier.weight(1f)) { Bar(item) }
        Button(Icons.Close, "Cancel", size = 19.dp) { actions.cancel(item.id) }
    }
}

/** The name, how much of it is there, and a bar. */
@Composable private fun Bar(item: Moving) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(item.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (item.total > 0) Text("${(item.part * 100).toInt()}%", color = Colors.dim)
    }
    Spacer(Modifier.height(8.dp))
    val part by animateFloatAsState(item.part, label = "part")
    if (item.total > 0) LinearProgressIndicator({ part }, Modifier.fillMaxWidth(), Colors.accent, Colors.track, drawStopIndicator = {})
    else LinearProgressIndicator(Modifier.fillMaxWidth(), Colors.accent, Colors.track)
}

@Composable private fun EntryRow(entry: Entry, first: Boolean, last: Boolean, now: Long, use: (Entry) -> String?, modifier: Modifier) {
    var did by remember { mutableStateOf<String?>(null) }
    // Something that just came in stands out for a moment.
    var fresh by remember { mutableStateOf(System.currentTimeMillis() - entry.time < 4000) }
    LaunchedEffect(did) { if (did != null) { delay(1500); did = null } }
    LaunchedEffect(Unit) { if (fresh) { delay(5000); fresh = false } }
    val back by animateColorAsState(if (fresh) Color(0xFF34372F) else Colors.card, label = "fresh")
    val top = if (first) 24.dp else 5.dp
    val bottom = if (last) 24.dp else 5.dp
    Row(
        modifier.padding(start = 12.dp, end = 12.dp, bottom = if (last) 0.dp else 3.dp).fillMaxWidth().height(66.dp).clip(RoundedCornerShape(top, top, bottom, bottom)).background(back)
            .clickable(onClickLabel = when (entry.kind) { "text", "image" -> "Copy"; "link" -> "Open"; else -> "Show" }) { did = use(entry) }.padding(start = 14.dp, end = 18.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        Tile(entry.kind, entry.label, 42.dp, entry.files.singleOrNull())
        Column(Modifier.weight(1f)) {
            Text(entry.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(did ?: about(entry, now), color = if (did != null || fresh) Colors.accent else Colors.dim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable private fun Empty() = Column(
    Modifier.padding(horizontal = 12.dp).fillMaxWidth().height(300.dp).clip(RoundedCornerShape(28.dp)).background(Colors.card),
    Arrangement.Center, Alignment.CenterHorizontally,
) {
    Box(Modifier.size(72.dp).clip(RoundedCornerShape(26.dp)).background(Colors.high), Alignment.Center) { Icon(Icons.Mark, null, Modifier.size(32.dp), Colors.accent) }
    Spacer(Modifier.height(18.dp))
    Text("Ready to receive", style = MaterialTheme.typography.titleLarge)
    Text("Send something from your Mac and it lands here.", Modifier.width(230.dp).padding(top = 2.dp), Colors.dim, textAlign = TextAlign.Center)
}
