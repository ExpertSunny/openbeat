package onl.sunny.openbeat.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import onl.sunny.openbeat.ble.FoundWatch
import onl.sunny.openbeat.ble.Link
import onl.sunny.openbeat.ble.PairedWatch
import onl.sunny.openbeat.ble.WatchState

@Composable
fun PairingScreen(
    state: WatchState,
    permissionDenied: Boolean,
    onScan: () -> Unit,
    onStopScan: () -> Unit,
    onPair: (FoundWatch) -> Unit,
    onConnect: () -> Unit,
    onForget: () -> Unit,
    onOpenSettings: () -> Unit,
    header: @Composable () -> Unit,
    footer: @Composable () -> Unit,
) {
    var showOthers by rememberSaveable { mutableStateOf(false) }
    val connecting = state.link as? Link.Connecting

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { header() }
        if (permissionDenied) item { PermissionCard(onOpenSettings) }

        val paired = state.paired
        if (paired != null) {
            item { PairedCard(paired, state.link, onConnect, onForget) }
            item { footer() }
        } else if (connecting != null) {
            item { ConnectingCard(connecting) }
        } else {
            (state.link as? Link.Failed)?.let { failed ->
                item { MessageCard("Pairing failed", failed.reason) }
            }
            item {
                ScanControls(state, onScan, onStopScan)
            }
            val (likely, others) = state.found.sortedByDescending { it.rssi }.partition {
                it.protocol != null || it.name.contains("marv", ignoreCase = true) ||
                    it.name.contains("beatxp", ignoreCase = true)
            }
            items(likely, key = { it.address }) { FoundRow(it, onPair) }
            if (others.isNotEmpty()) {
                item {
                    TextButton(onClick = { showOthers = !showOthers }) {
                        Text(if (showOthers) "Hide other devices" else "Show ${others.size} other devices")
                    }
                }
                if (showOthers) items(others, key = { it.address }) { FoundRow(it, onPair) }
            }
        }

        if (state.log.isNotEmpty()) item { LogSection(state.log) }
    }
}

@Composable
private fun ScanControls(state: WatchState, onScan: () -> Unit, onStopScan: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "Close or uninstall the beatXP app first. A watch that is connected to another app " +
                "does not show up here.",
            style = MaterialTheme.typography.bodyMedium,
        )
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            Text(
                "This Android version also needs Location switched on to scan for Bluetooth devices.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (state.scanning) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            OutlinedButton(onClick = onStopScan, modifier = Modifier.fillMaxWidth()) { Text("Stop") }
        } else {
            Button(onClick = onScan, modifier = Modifier.fillMaxWidth()) { Text("Find my watch") }
        }
        state.scanError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun FoundRow(watch: FoundWatch, onPair: (FoundWatch) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(watch.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    listOfNotNull(watch.protocol?.label, watch.address, "${watch.rssi} dBm").joinToString("  ·  "),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Button(onClick = { onPair(watch) }) { Text("Pair") }
        }
    }
}

@Composable
private fun ConnectingCard(link: Link.Connecting) {
    Card(Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            CircularProgressIndicator(Modifier.size(28.dp))
            Column {
                Text(link.name, style = MaterialTheme.typography.titleMedium)
                Text(link.step, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun PairedCard(watch: PairedWatch, link: Link, onConnect: () -> Unit, onForget: () -> Unit) {
    var confirmForget by rememberSaveable { mutableStateOf(false) }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(watch.name, style = MaterialTheme.typography.titleLarge)
            Text(
                when (link) {
                    is Link.Connected -> "Connected"
                    is Link.Connecting -> "${link.step}…"
                    is Link.Waiting -> "${link.reason}. Trying again shortly."
                    is Link.Failed -> link.reason
                    Link.Idle -> "Not connected"
                },
                color = if (link is Link.Connected) MaterialTheme.colorScheme.primary else Color.Unspecified,
            )
            if (link is Link.Connected) {
                Spacer(Modifier.height(6.dp))
                link.info.batteryPercent?.let { Detail("Battery", "$it%") }
                link.info.firmware?.let { Detail("Firmware", it) }
            }
            Detail("Protocol", watch.protocol.label)
            Detail("Address", watch.address)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (link == Link.Idle || link is Link.Failed) Button(onClick = onConnect) { Text("Connect") }
                OutlinedButton(onClick = { confirmForget = true }) { Text("Forget watch") }
            }
        }
    }

    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            title = { Text("Forget ${watch.name}?") },
            text = { Text("OpenBeat will disconnect. Nothing on the watch is erased, and stats already synced stay on this phone.") },
            confirmButton = {
                TextButton(onClick = { confirmForget = false; onForget() }) { Text("Forget") }
            },
            dismissButton = { TextButton(onClick = { confirmForget = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Detail(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun PermissionCard(onOpenSettings: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Permission needed", style = MaterialTheme.typography.titleMedium)
            Text(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    "OpenBeat needs the Nearby devices permission to find your watch."
                } else {
                    "Android requires the Location permission to scan for Bluetooth devices. " +
                        "OpenBeat never reads your location."
                },
            )
            Button(onClick = onOpenSettings) { Text("Open settings") }
        }
    }
}

@Composable
private fun MessageCard(title: String, text: String) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
            Text(text)
        }
    }
}

@Composable
private fun LogSection(log: List<String>) {
    var open by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    Column {
        Row {
            TextButton(onClick = { open = !open }) { Text(if (open) "Hide connection log" else "Connection log") }
            if (open) {
                TextButton(onClick = {
                    context.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText("OpenBeat log", log.joinToString("\n")))
                }) { Text("Copy") }
            }
        }
        if (open) {
            Text(log.joinToString("\n"), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
    }
}
