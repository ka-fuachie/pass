package pass.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import pass.State

@Composable fun SettingsScreen(
    state: State, store: pass.Settings, background: Boolean, onBackground: () -> Unit, notifications: Boolean, onNotifications: () -> Unit,
    folder: String, onFolder: (chosen: Boolean) -> Unit, onForget: () -> Unit, onClear: () -> Unit, onBack: () -> Unit,
) = Column(Modifier.fillMaxSize().background(Colors.back).verticalScroll(rememberScrollState()).systemBarsPadding().padding(bottom = 20.dp)) {
    Box(Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) { Button(Icons.Back, "Back", onClick = onBack) }
    Text("Settings", Modifier.padding(start = 22.dp, top = 4.dp), style = MaterialTheme.typography.headlineLarge)
    Label("Device")
    Group({
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 14.dp, end = 10.dp, bottom = 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Box(Modifier.size(46.dp).clip(CircleShape).background(Colors.accent), Alignment.Center) { Icon(Icons.Laptop, null, Modifier.size(23.dp), Colors.onAccent) }
            Column(Modifier.weight(1f)) {
                Text(state.mac ?: "Mac", style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(status(state), color = if (state.connected) Colors.dim else Colors.bad, style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onForget) { Text("Forget") }
        }
    })
    val missing = buildList<@Composable () -> Unit> {
        if (!background) add { Missing("Run in the background is off", "Your Mac can’t reach this phone while it is locked.", onBackground) }
        if (!notifications) add { Missing("Notifications are off", "Things still arrive, but silently.", onNotifications) }
    }
    if (missing.isNotEmpty()) { Label("Needs your attention"); Group(*missing.toTypedArray()) }
    Label("When something arrives")
    var copy by remember { mutableStateOf(store.copyText) }
    var vibrate by remember { mutableStateOf(store.vibrate) }
    Group({ Toggle("Copy text", copy) { copy = it; store.copyText = it } }, { Toggle("Vibrate", vibrate) { vibrate = it; store.vibrate = it } })
    Label("General")
    Group({
        var choosing by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable { choosing = true }.padding(start = 20.dp, end = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Text("Save files to", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Box {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(folder, Modifier.widthIn(max = 160.dp), Colors.dim, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                    Icon(Icons.Chevron, null, Modifier.padding(start = 4.dp).size(18.dp), Colors.dim)
                }
                // Android's picker does not let anybody choose Downloads itself, so that one is offered here.
                DropdownMenu(choosing, { choosing = false }, shape = RoundedCornerShape(20.dp), containerColor = Colors.high) {
                    DropdownMenuItem({ Text("Downloads", style = MaterialTheme.typography.bodyLarge) }, { choosing = false; onFolder(false) }, leadingIcon = { if (folder == "Downloads") Icon(Icons.Check, "Chosen", Modifier.size(20.dp), Colors.accent) else Icon(Icons.Folder, null, Modifier.size(20.dp), Colors.dim) })
                    DropdownMenuItem({ Text("Another folder", style = MaterialTheme.typography.bodyLarge) }, { choosing = false; onFolder(true) }, leadingIcon = { if (folder != "Downloads") Icon(Icons.Check, "Chosen", Modifier.size(20.dp), Colors.accent) else Icon(Icons.OpenFolder, null, Modifier.size(20.dp), Colors.dim) })
                }
            }
        }
    }, {
        Box(Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(enabled = state.received.isNotEmpty(), onClick = onClear).padding(horizontal = 20.dp), Alignment.CenterStart) {
            Text("Clear received", color = if (state.received.isEmpty()) Colors.dim else Colors.ink, style = MaterialTheme.typography.bodyLarge)
        }
    })
}

@Composable private fun Group(vararg rows: @Composable () -> Unit) = Column(Modifier.padding(horizontal = 12.dp), Arrangement.spacedBy(3.dp)) {
    rows.forEachIndexed { i, row ->
        val top = if (i == 0) 24.dp else 5.dp
        val bottom = if (i == rows.lastIndex) 24.dp else 5.dp
        Box(Modifier.clip(RoundedCornerShape(top, top, bottom, bottom)).background(Colors.card)) { row() }
    }
}

@Composable private fun Missing(title: String, body: String, onFix: () -> Unit) =
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, top = 12.dp, end = 10.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(body, color = Colors.dim, style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onFix) { Text("Allow") }
    }

@Composable private fun Toggle(label: String, on: Boolean, change: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 60.dp).toggleable(on, role = Role.Switch, onValueChange = change).padding(start = 20.dp, end = 16.dp),
    Arrangement.SpaceBetween, Alignment.CenterVertically,
) {
    Text(label, style = MaterialTheme.typography.bodyLarge)
    Switch(on, null, thumbContent = if (on) ({ Icon(Icons.Check, null, Modifier.size(SwitchDefaults.IconSize), Colors.accent) }) else null,
        colors = SwitchDefaults.colors(checkedThumbColor = Colors.onAccent, checkedTrackColor = Colors.accent, uncheckedThumbColor = Colors.dim, uncheckedTrackColor = Colors.track, uncheckedBorderColor = Colors.track))
}
