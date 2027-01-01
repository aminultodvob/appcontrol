package com.appcontrol.family

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChildCare
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SupervisorAccount
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.appcontrol.family.child.ChildStore
import com.appcontrol.family.child.GuardService
import com.appcontrol.family.core.AppPrefs
import com.appcontrol.family.core.Role
import com.appcontrol.family.parent.ParentRepository
import com.appcontrol.family.parent.SyncWorker
import com.appcontrol.family.ui.AddChildScreen
import com.appcontrol.family.ui.AppTheme
import com.appcontrol.family.ui.Badge
import com.appcontrol.family.ui.Centered
import com.appcontrol.family.ui.ChildHomeScreen
import com.appcontrol.family.ui.ChildScreen
import com.appcontrol.family.ui.ChildSetupScreen
import com.appcontrol.family.ui.CreatePinScreen
import com.appcontrol.family.ui.EnterPinScreen
import com.appcontrol.family.ui.Hint
import com.appcontrol.family.ui.KidsTab
import com.appcontrol.family.ui.MoreTab
import com.appcontrol.family.ui.Page
import com.appcontrol.family.ui.RouterPageScreen
import com.appcontrol.family.ui.ShareDialog
import com.appcontrol.family.ui.WifiTab

class MainActivity : ComponentActivity() {
    private var shared by mutableStateOf<String?>(null)
    private var unlocked by mutableStateOf(false)
    private var leftAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) readShare(intent)
        setContent {
            AppTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    App(unlocked, { unlocked = it }, shared) { shared = null }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readShare(intent)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) leftAt = SystemClock.elapsedRealtime()
    }

    override fun onStart() {
        super.onStart()
        // Setup on a child device goes back and forth to system settings, so allow a few minutes.
        val grace = if (AppPrefs(this).role == Role.CHILD) 5 * 60_000 else 60_000
        if (leftAt > 0 && SystemClock.elapsedRealtime() - leftAt > grace) unlocked = false
    }

    private fun readShare(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND) shared = intent.getStringExtra(Intent.EXTRA_TEXT)
    }
}

@Composable
private fun App(unlocked: Boolean, setUnlocked: (Boolean) -> Unit, shared: String?, onShareDone: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { AppPrefs(context) }
    var role by remember { mutableStateOf(prefs.role) }
    var choosing by rememberSaveable { mutableStateOf<Role?>(null) }

    when {
        role == Role.UNSET && choosing == null -> WelcomeScreen { choosing = it }
        role == Role.UNSET -> {
            BackHandler { choosing = null }
            val child = choosing == Role.CHILD
            CreatePinScreen(
                "Create a parent PIN",
                if (child) "Your child will need this PIN to change anything on this device, so keep it to yourself."
                else "This PIN opens AppControl on your phone, so your kids can't change the rules.",
                { choosing = null },
            ) { pin ->
                prefs.setPin(pin)
                prefs.role = choosing!!
                role = choosing!!
                setUnlocked(true)
            }
        }
        role == Role.CHILD -> ChildApp(prefs, unlocked, setUnlocked)
        !unlocked -> EnterPinScreen(prefs) { setUnlocked(true) }
        else -> {
            ParentApp(prefs)
            if (shared != null) ShareDialog(ParentRepository.get(context), shared, onShareDone)
        }
    }
}

@Composable
private fun WelcomeScreen(onPick: (Role) -> Unit) = Page("AppControl") { padding ->
    Centered(padding) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Badge(Icons.Filled.Shield, MaterialTheme.colorScheme.primary, 64.dp)
            Text("Whose device is this?", style = MaterialTheme.typography.headlineMedium)
            Hint("Install AppControl on your own phone and on each Android phone, tablet or TV your kids use.")
            Choice("My phone", "Set rules and see activity from here", Icons.Filled.SupervisorAccount) { onPick(Role.PARENT) }
            Choice("Child's device", "This phone, tablet or TV will follow the rules you set", Icons.Filled.ChildCare) { onPick(Role.CHILD) }
        }
    }
}

@Composable
private fun Choice(title: String, detail: String, icon: ImageVector, onClick: () -> Unit) = Card(
    onClick, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
) {
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Badge(icon, MaterialTheme.colorScheme.primary, 44.dp)
        Text(title, style = MaterialTheme.typography.titleLarge)
        Hint(detail)
    }
}

@Composable
private fun ChildApp(prefs: AppPrefs, unlocked: Boolean, setUnlocked: (Boolean) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val store = remember { ChildStore.get(context) }
    // The first run goes straight to setup, because the parent has just created the PIN.
    var parentArea by rememberSaveable { mutableStateOf(!store.setupDone) }
    var newPin by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { GuardService.start(context) }
    BackHandler(parentArea) { if (newPin) newPin = false else parentArea = false }
    when {
        !parentArea -> ChildHomeScreen(store) { parentArea = true }
        !unlocked -> EnterPinScreen(prefs, { parentArea = false }) { setUnlocked(true) }
        newPin -> CreatePinScreen("Change PIN", "This replaces the PIN on this device only.", { newPin = false }) { prefs.setPin(it); newPin = false }
        else -> ChildSetupScreen(store, { parentArea = false; setUnlocked(false) }, { newPin = true })
    }
}

@Composable
private fun ParentApp(prefs: AppPrefs) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val repo = remember { ParentRepository.get(context) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    // One screen can be open above the tabs: "add", "pin", "child:<id>" or "router:<address>".
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        SyncWorker.schedule(context)
        if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    BackHandler(open != null) { open = null }
    val close = { open = null }
    val current = open
    when {
        current == "add" -> AddChildScreen(repo, close) { open = "child:$it" }
        current == "pin" -> CreatePinScreen("Change PIN", "This replaces the PIN on this phone only.", close) { prefs.setPin(it); close() }
        current?.startsWith("child:") == true -> ChildScreen(repo, current.removePrefix("child:"), close)
        current?.startsWith("router:") == true -> RouterPageScreen(current.removePrefix("router:"), close)
        else -> Page(listOf("Kids' devices", "Home Wi-Fi", "Settings")[tab], bottomBar = {
            NavigationBar {
                listOf("Kids" to Icons.Filled.Groups, "Home Wi-Fi" to Icons.Filled.Wifi, "Settings" to Icons.Filled.MoreHoriz)
                    .forEachIndexed { i, (label, icon) ->
                        NavigationBarItem(tab == i, { tab = i }, { Icon(icon, null) }, label = { Text(label) })
                    }
            }
        }) { padding ->
            Centered(padding) {
                when (tab) {
                    0 -> KidsTab(repo, { open = "child:$it" }, { open = "add" })
                    1 -> WifiTab(repo) { open = "router:$it" }
                    else -> MoreTab(repo) { open = "pin" }
                }
            }
        }
    }
}
