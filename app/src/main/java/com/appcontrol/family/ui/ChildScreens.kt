package com.appcontrol.family.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.HourglassBottom
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.appcontrol.family.child.AppIcon
import com.appcontrol.family.child.ChildStore
import com.appcontrol.family.child.DeviceInfo
import com.appcontrol.family.child.Enforcer
import com.appcontrol.family.child.GuardService
import com.appcontrol.family.core.LockReason
import com.appcontrol.family.core.SecureChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** What the child sees on opening the app: that the device is looked after, and what that means. */
@Composable
fun ChildHomeScreen(store: ChildStore, onParent: () -> Unit) {
    val paired by store.pairedWith.collectAsStateWithLifecycle()
    var lock by remember { mutableStateOf(Enforcer.lock) }
    LaunchedEffect(Unit) { while (true) { lock = Enforcer.lock; delay(1000) } }
    Page("AppControl") { padding ->
        Centered(padding) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Badge(Icons.Filled.Shield, MaterialTheme.colorScheme.primary, 64.dp)
                Text("This device is protected", style = MaterialTheme.typography.headlineMedium)
                val state = when (lock) {
                    LockReason.NONE -> if (paired.isEmpty()) "No parent phone is connected yet." else "Your parent looks after it from their phone."
                    LockReason.PAUSED -> "Your parent paused the internet for now."
                    LockReason.BEDTIME -> "It's bedtime, so the internet and most apps are off."
                    LockReason.DAILY_LIMIT -> "Screen time is used up for today."
                }
                Hint(state)
                SectionTitle("What your parent can see")
                Panel {
                    Line("Sites you open", "Only the site's name, not the page", Icons.Filled.Public)
                    Line("Videos you watch on YouTube", "The title and the channel", Icons.Filled.PlayCircle)
                    Line("How long you use each app", icon = Icons.Filled.HourglassBottom)
                }
                Hint("Your messages, calls, photos and passwords are not shared.")
                OutlinedButton(onParent) { Text("Parent settings") }
            }
        }
    }
}

private class Step(
    val title: String, val why: String, val icon: ImageVector, val done: Boolean, val optional: Boolean = false,
    val open: () -> Unit,
)

/** The parent's side of a child device: permissions, the pairing code and the device's name. */
@SuppressLint("BatteryLife") // This app is sideloaded and has to keep filtering in the background.
@Composable
fun ChildSetupScreen(store: ChildStore, onClose: () -> Unit, onChangePin: () -> Unit) {
    val context = LocalContext.current
    val info = remember { DeviceInfo(context) }
    var check by remember { mutableIntStateOf(0) }
    var missing by remember { mutableStateOf(false) }
    var askNewCode by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) { check++; onPauseOrDispose { } }
    val result = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        check++
        GuardService.start(context)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { check++ }

    fun open(vararg intents: Intent) {
        Enforcer.allowSettings(10)
        // Some TVs leave out individual settings pages, so fall back to the general one.
        missing = intents.none { runCatching { result.launch(it) }.isSuccess }
    }

    val pkg = Uri.parse("package:${context.packageName}")
    val steps = remember(check) {
        listOfNotNull(
            if (Build.VERSION.SDK_INT >= 33) Step(
                "Show notifications", "Tells your child when the internet is paused or it is bedtime.",
                Icons.Filled.Notifications, info.notificationsAllowed(), optional = true,
            ) { permission.launch(Manifest.permission.POST_NOTIFICATIONS) } else null,
            Step(
                "Web filter", "Blocks adult content and the sites you choose, in every app. Android calls this a VPN, but it runs only on this device.",
                Icons.Filled.Public, info.vpnAllowed(),
            ) {
                val ask = VpnService.prepare(context)
                if (ask != null) open(ask) else { GuardService.start(context); check++ }
            },
            Step(
                "App and screen guard",
                "Closes blocked apps and YouTube channels. It uses Android's accessibility service to see which app is open. It reads the screen only in YouTube and system settings, and saves none of it. Choose AppControl in the list. If it is already on, switch it off and on again.",
                Icons.Filled.Block, info.screenGuardOn() && !Enforcer.isDead(Enforcer.screenGuard),
            ) { open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), Intent(Settings.ACTION_SETTINGS)) },
            Step(
                "YouTube channel watch",
                "Sees the title and channel of what is playing. Android calls this notification access; your child's notifications are not read.",
                Icons.Filled.PlayCircle, info.videoWatchOn(),
            ) { open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS), Intent(Settings.ACTION_SETTINGS)) },
            Step(
                "Screen time", "Counts how long each app is used, for reports and the daily limit.",
                Icons.Filled.HourglassBottom, info.usageAccessOn(),
            ) { open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, pkg), Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS), Intent(Settings.ACTION_SETTINGS)) },
            Step(
                "Keep running", "Stops the battery saver from switching protection off.",
                Icons.Filled.BatteryFull, info.batteryUnrestricted(), optional = info.isTv,
            ) { open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg), Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) },
            Step(
                "Lock the app on",
                "Stops your child uninstalling AppControl. To remove it later, use \"Unlock so this app can be removed\" below, which needs your PIN.",
                Icons.Filled.Lock, info.adminActive(), optional = true,
            ) {
                open(
                    Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                        .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, info.adminComponent)
                        .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "So your child can't remove AppControl without your PIN."),
                )
            },
        )
    }
    // Keep the "wanted" flag true once the lock has ever been turned on, so the parent is alerted if it goes off.
    LaunchedEffect(check) { if (info.adminActive()) store.uninstallLock = true }
    var hideIcon by remember { mutableStateOf(store.hideIcon) }
    var routerMode by remember { mutableStateOf(!store.filterOnDevice) }
    val left = steps.count { !it.done && !it.optional }

    Page("Set up this device", onClose) { padding ->
        Centered(padding) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                NameField(store)
                SectionTitle(if (left == 0) "1. Permissions are ready" else "1. Turn on protection ($left left)")
                Panel {
                    steps.forEach { step ->
                        Line(step.title, step.why, step.icon, if (step.done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary) {
                            if (step.done) Icon(Icons.Filled.Check, "On", tint = MaterialTheme.colorScheme.primary)
                            else Button(step.open) { Text("Turn on") }
                        }
                    }
                }
                if (missing) Notice("This device has no settings page for that. The README explains how to turn it on from a computer.", Icons.Filled.Warning)
                if (Build.VERSION.SDK_INT >= 33 && (!info.screenGuardOn() || !info.videoWatchOn())) {
                    Notice(
                        "Does Android say \"Restricted setting\"? Try the switch once, then open the app info page, tap the three dots at the top, choose \"Allow restricted settings\", and come back.",
                        Icons.Filled.Warning, warning = false,
                    ) { TextButton({ open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)) }) { Text("Open app info") } }
                }

                SectionTitle("2. Connect your phone")
                Pairing(store, onNewCode = { askNewCode = true })

                SectionTitle("3. Keep it out of sight")
                Panel {
                    SwitchLine(
                        "Hide the app icon", "Takes AppControl off this device's app list. To open it again, dial *#*#227862#*#* in the phone app, or reach it from Settings \u2192 Apps.",
                        hideIcon, Icons.Filled.VisibilityOff,
                    ) { on -> hideIcon = on; store.hideIcon = on; AppIcon.setHidden(context, on) }
                    SwitchLine(
                        "Remove the VPN key icon", "Filters sites through your router instead of this device, so no key shows at the top. Needs family DNS set in Home Wi-Fi, and site blocking then works on your home Wi-Fi only.",
                        routerMode, Icons.Filled.VpnKey,
                    ) { on -> routerMode = on; store.filterOnDevice = !on; GuardService.start(context) }
                }

                SectionTitle("4. Finish")
                Hint("Once finished, your child needs your PIN to change anything here. AppControl's own settings pages are protected too.")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button({ store.setupDone = true; Enforcer.allowSettings(0); GuardService.start(context); onClose() }) { Text("Finish and lock") }
                    OutlinedButton(onChangePin) { Text("Change PIN") }
                }
                if (info.adminActive()) OutlinedButton({
                    runCatching {
                        (context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager)
                            .removeActiveAdmin(info.adminComponent)
                    }
                    store.uninstallLock = false
                    if (store.hideIcon) { store.hideIcon = false; hideIcon = false; AppIcon.setHidden(context, false) }
                    check++
                }, Modifier.padding(top = 4.dp)) { Text("Unlock so this app can be removed") }
            }
        }
    }
    if (askNewCode) AlertDialog(
        { askNewCode = false }, title = { Text("Make a new code?") },
        text = { Text("Phones connected now will stop working with this device until you pair them again.") },
        confirmButton = { TextButton({ store.newPairingCode(); askNewCode = false }) { Text("Make new code") } },
        dismissButton = { TextButton({ askNewCode = false }) { Text("Keep this one") } },
    )
}

@Composable
private fun NameField(store: ChildStore) {
    var name by remember { mutableStateOf(store.name) }
    OutlinedTextField(
        name, { if (it.length <= 40) { name = it; if (it.isNotBlank()) store.name = it.trim() } },
        Modifier.padding(top = 4.dp), label = { Text("Name of this device") },
        supportingText = { Text("For example \"Living room TV\"") }, singleLine = true,
    )
}

@Composable
private fun Pairing(store: ChildStore, onNewCode: () -> Unit) {
    val context = LocalContext.current
    val paired by store.pairedWith.collectAsStateWithLifecycle()
    val address by produceState<String?>(null) {
        while (true) { value = withContext(Dispatchers.IO) { DeviceInfo.homeAddress(context) }; delay(3000) }
    }
    val code by produceState("", paired) { value = withContext(Dispatchers.Default) { store.pairingCode } }
    LaunchedEffect(Unit) { GuardService.start(context) }
    Panel {
        val ip = address
        if (ip == null) {
            Line("Connect this device to your home Wi-Fi", "The pairing code appears once it is connected.", Icons.Filled.Warning, MaterialTheme.colorScheme.tertiary)
        } else if (code.isNotEmpty()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (paired.isNotEmpty()) Line("Connected to $paired", icon = Icons.Filled.PhoneAndroid)
                Hint("On your own phone, open AppControl, choose \"Add a device\" and scan this code.")
                QrCode("appcontrol://pair?h=$ip&p=${Enforcer.serverPort}&c=$code", 210.dp)
                Text(SecureChannel.formatCode(code), style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Monospace)
                Hint("Or type the code. This device's address is $ip")
                TextButton(onNewCode) { Text("Make a new code") }
            }
        }
    }
}

@Composable
fun BlockScreen(reason: String, detail: String, onLeave: () -> Unit) = Surface(Modifier.fillMaxSize()) {
    Column(
        Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Icon(Icons.Filled.Shield, null, Modifier.size(72.dp), tint = MaterialTheme.colorScheme.primary)
        Text(reason, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Hint("Think this is a mistake? Ask your parent.")
        Button(onLeave) { Text("Go to home screen") }
    }
}
