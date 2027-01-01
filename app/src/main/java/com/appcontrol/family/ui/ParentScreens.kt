package com.appcontrol.family.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.appcontrol.family.child.RpcServer
import com.appcontrol.family.core.LockReason
import com.appcontrol.family.core.SecureChannel
import com.appcontrol.family.parent.ChannelLookup
import com.appcontrol.family.parent.Child
import com.appcontrol.family.parent.FoundChild
import com.appcontrol.family.parent.PairingInfo
import com.appcontrol.family.parent.ParentRepository
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Keeps child devices fresh while a screen showing them is open. */
@Composable
fun KeepSynced(repo: ParentRepository, ids: List<String>, onSynced: suspend () -> Unit = {}) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(ids) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            ids.forEach { id ->
                launch {
                    while (true) {
                        val ok = runCatching { repo.sync(id) }.isSuccess
                        onSynced()
                        delay(if (ok) 5_000 else 12_000)
                    }
                }
            }
        }
    }
}

fun statusText(c: Child): String {
    val s = c.status
    return when {
        !c.reachable && c.lastSeen == 0L -> "Not reached yet"
        !c.reachable -> "Offline · last seen ${agoText(c.lastSeen)}"
        s == null -> "Connected"
        s.lock == LockReason.PAUSED -> "Internet paused"
        s.lock == LockReason.BEDTIME -> "Bedtime, locked"
        s.lock == LockReason.DAILY_LIMIT -> "Daily limit reached, locked"
        s.nowPlaying.isNotEmpty() -> "Watching ${s.nowPlaying}"
        s.currentApp.isNotEmpty() -> "Using ${s.currentApp}"
        else -> "Connected"
    }
}

@Composable
fun KidsTab(repo: ParentRepository, onOpen: (String) -> Unit, onAdd: () -> Unit) {
    val state by repo.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    KeepSynced(repo, state.children.map { it.id })
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.children.isEmpty()) {
            Text("Add your first device", style = MaterialTheme.typography.headlineSmall)
            Hint("Install AppControl on your child's Android phone, tablet or TV and choose \"Child's device\". Then connect it here to block sites, apps and YouTube channels, and to see what is being used.")
            Hint("For iPhones, consoles and other TVs, use the Home Wi-Fi tab.")
        }
        state.children.forEach { child ->
            ChildCard(child, { onOpen(child.id) }) { paused ->
                scope.launch { repo.setRules(child.id) { it.copy(internetPaused = paused) } }
            }
        }
        Button(onAdd) {
            Icon(Icons.Filled.Add, null)
            Text("Add a device", Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun ChildCard(child: Child, onOpen: () -> Unit, onPause: (Boolean) -> Unit) = Card(
    onOpen, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
) {
    Column(Modifier.padding(vertical = 8.dp)) {
        val icon = if (!child.reachable) Icons.Filled.CloudOff else if (child.status?.isTv == true) Icons.Filled.Tv else Icons.Filled.PhoneAndroid
        val tint = if (child.reachable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        Line(child.name, statusText(child), icon, tint) {
            child.status?.let {
                Column(horizontalAlignment = Alignment.End) {
                    Text(minutesText(it.screenMinutesToday), style = MaterialTheme.typography.titleMedium)
                    Hint("today")
                }
            }
        }
        child.status?.problems?.size?.takeIf { it > 0 }?.let {
            Line(if (it == 1) "1 protection is off" else "$it protections are off", "Tap to see how to fix it", Icons.Filled.Warning, MaterialTheme.colorScheme.tertiary)
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
        SwitchLine("Pause internet", if (child.rulesPending) "Waiting to reach the device" else "", child.rules.internetPaused, onChange = onPause)
    }
}

@Composable
fun AddChildScreen(repo: ParentRepository, onBack: () -> Unit, onDone: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var host by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var found by remember { mutableStateOf<List<FoundChild>?>(null) }
    val known = repo.state.collectAsStateWithLifecycle().value.children.map { it.id }

    LaunchedEffect(Unit) {
        found = repo.discover()
        found?.firstOrNull { it.deviceId !in known }?.let { if (host.isEmpty()) host = address(it) }
    }

    fun connect(info: PairingInfo) {
        busy = true; error = null
        scope.launch {
            runCatching { repo.pair(info) }
                .onSuccess { onDone(it.id) }
                .onFailure {
                    error = it.message?.takeIf { m -> it is com.appcontrol.family.parent.WrongCodeException || "AppControl" in m }
                        ?: "Couldn't reach the device. Check that both are on the same Wi-Fi and that AppControl is open on it."
                }
            busy = false
        }
    }

    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val text = result.contents ?: return@rememberLauncherForActivityResult
        val info = PairingInfo.fromQr(text)
        if (info != null) connect(info) else error = "That isn't an AppControl pairing code."
    }

    Page("Add a device", onBack) { padding ->
        Centered(padding) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Hint("On your child's device, open AppControl, choose \"Child's device\" and follow the steps until a code appears.")
                Button({
                    scanner.launch(
                        ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false)
                            .setOrientationLocked(false).setPrompt("Point at the code on your child's device"),
                    )
                }, enabled = !busy) {
                    Icon(Icons.Filled.QrCodeScanner, null)
                    Text("Scan the code", Modifier.padding(start = 8.dp))
                }
                error?.let { Notice(it, Icons.Filled.Warning) }
                SectionTitle("Or type it")
                found?.filter { it.deviceId !in known }?.takeIf { it.size > 1 }?.let { list ->
                    Panel { list.forEach { Line("Device at ${it.host}", onClick = { host = address(it) }) } }
                }
                OutlinedTextField(
                    code, { code = it.uppercase() }, label = { Text("12-character code") }, singleLine = true,
                    textStyle = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                )
                OutlinedTextField(
                    host, { host = it.trim() }, label = { Text("Device address") }, singleLine = true,
                    supportingText = { Text(if (found == null) "Looking for devices on your Wi-Fi" else "Shown under the code, like 192.168.0.12") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                val clean = SecureChannel.cleanCode(code)
                Button({
                    val port = host.substringAfterLast(':', "").toIntOrNull() ?: RpcServer.DEFAULT_PORT
                    connect(PairingInfo(if (host.count { it == ':' } == 1) host.substringBefore(':') else host, port, clean))
                }, enabled = !busy && clean.length == SecureChannel.CODE_LENGTH && host.isNotBlank()) {
                    Text(if (busy) "Connecting" else "Connect")
                }
            }
        }
    }
}

private fun address(c: FoundChild) = if (c.port == RpcServer.DEFAULT_PORT) c.host else "${c.host}:${c.port}"

@Composable
fun MoreTab(repo: ParentRepository, onChangePin: () -> Unit) {
    val state by repo.state.collectAsStateWithLifecycle()
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Panel {
            SwitchLine("Alerts", "Tell me when something is blocked or protection is turned off", state.alerts, Icons.Filled.Notifications) { repo.setAlerts(it) }
            Line("Change PIN", "The PIN that opens this app", Icons.Filled.Password, onClick = onChangePin)
        }
        SectionTitle("Good to know")
        Panel {
            Line("Block a channel from YouTube", "On this phone, open a video, tap Share and choose AppControl.", Icons.Filled.PlayCircle)
            Line("You need to be at home", "This phone reaches the kids' devices over your Wi-Fi. Rules stay on when you are out, and changes you make then are sent when you get back.", Icons.Filled.PhoneAndroid)
        }
    }
}

/** Opened by sharing a YouTube video or channel to this app. */
@Composable
fun ShareDialog(repo: ParentRepository, shared: String, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val children = repo.state.collectAsStateWithLifecycle().value.children
    var channel by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var picked by remember { mutableStateOf(children.map { it.id }.toSet()) }
    LaunchedEffect(shared) {
        withContext(Dispatchers.IO) { runCatching { ChannelLookup().find(ChannelLookup.findUrl(shared)?.toString() ?: shared) } }
            .onSuccess { channel = it }.onFailure { error = it.message }
    }
    AlertDialog(
        onClose,
        title = { Text(channel?.let { "Block $it?" } ?: "Block a channel") },
        text = {
            Column {
                when {
                    error != null -> Text(error!!)
                    channel == null -> Text("Looking up the channel")
                    children.isEmpty() -> Text("Add a child's device first.")
                    else -> children.forEach { c ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(c.id in picked, { on -> picked = if (on) picked + c.id else picked - c.id })
                            Text(c.name)
                        }
                    }
                }
            }
        },
        confirmButton = {
            val name = channel
            if (name != null && children.isNotEmpty()) TextButton({
                scope.launch {
                    picked.forEach { id -> launch { repo.setRules(id) { it.copy(blockedChannels = (it.blockedChannels + name).distinct()) } } }
                    onClose()
                }
            }, enabled = picked.isNotEmpty()) { Text("Block") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}
