package com.appcontrol.family.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.appcontrol.family.child.DeviceInfo
import com.appcontrol.family.parent.HomeFilter
import com.appcontrol.family.parent.ParentRepository
import com.appcontrol.family.router.RouterDevice
import com.appcontrol.family.router.RouterDns
import com.appcontrol.family.router.RouterException
import com.appcontrol.family.router.TpLinkRouter
import com.appcontrol.family.router.UnsupportedRouterException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The router allows one admin at a time, so every job signs in, works and signs out by itself. */
private val routerTurn = Mutex()

private suspend fun <T> withRouter(address: String, user: String, password: String, work: (TpLinkRouter) -> T): T =
    withContext(Dispatchers.IO) {
        routerTurn.withLock {
            val router = TpLinkRouter(address, password, user)
            router.login()
            try { work(router) } finally { router.logout() }
        }
    }

private fun explain(e: Throwable): String =
    if (e is RouterException) e.message!! else "Couldn't reach the router. Check that this phone is on your home Wi-Fi."

@Composable
fun WifiTab(repo: ParentRepository, onRouterPage: (String) -> Unit) {
    val state by repo.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val login = state.router
    var gateway by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { gateway = withContext(Dispatchers.IO) { DeviceInfo.gateway(context) }.orEmpty() }
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (login == null) RouterLoginForm(repo, gateway, onRouterPage) else RouterDevices(repo, onRouterPage)
        HomeFilterPanel(repo, login?.address ?: gateway, onRouterPage)
    }
}

@Composable
private fun RouterLoginForm(repo: ParentRepository, gateway: String, onRouterPage: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var address by remember(gateway) { mutableStateOf(gateway) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Throwable?>(null) }
    Text("Connect your TP-Link router", style = MaterialTheme.typography.headlineSmall)
    Hint("See every device on your Wi-Fi and cut any of them off, including iPhones, consoles and TVs. Use the password of the router's own page, not the Wi-Fi password. It is stored encrypted on this phone only.")
    OutlinedTextField(address, { address = it.trim() }, label = { Text("Router address") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
    OutlinedTextField(
        password, { password = it }, label = { Text("Router password") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
    error?.let { e -> Notice(explain(e), Icons.Filled.Warning) }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button({
            busy = true; error = null
            scope.launch {
                runCatching { withRouter(address, "admin", password) { it.devices(); it.model() } }
                    .onSuccess { repo.saveRouter(address, "admin", password, it) }.onFailure { error = it }
                busy = false
            }
        }, enabled = !busy && address.isNotBlank() && password.isNotEmpty()) { Text(if (busy) "Connecting" else "Connect") }
        if (error is UnsupportedRouterException || error != null) OutlinedButton({ onRouterPage(address) }) { Text("Open router page") }
    }
}

@Composable
private fun RouterDevices(repo: ParentRepository, onRouterPage: (String) -> Unit) {
    val state by repo.state.collectAsStateWithLifecycle()
    val router = state.router ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var devices by remember { mutableStateOf<List<RouterDevice>?>(null) }
    var busy by remember { mutableStateOf<String?>("list") }
    var error by remember { mutableStateOf<String?>(null) }
    var rename by remember { mutableStateOf<RouterDevice?>(null) }
    var myIp by remember { mutableStateOf<String?>(null) }

    fun run(what: String, work: (TpLinkRouter) -> Unit) {
        busy = what; error = null
        scope.launch {
            runCatching {
                myIp = withContext(Dispatchers.IO) { DeviceInfo.homeAddress(context) }
                val password = repo.routerPassword() ?: throw RouterException("Sign in to the router again.")
                withRouter(router.address, router.username, password) { work(it); it.devices() }
            }.onSuccess { devices = it }.onFailure { error = explain(it) }
            busy = null
        }
    }
    LaunchedEffect(router.address) { run("list") {} }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Devices on your Wi-Fi", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
        TextButton({ run("list") {} }, enabled = busy == null) { Text(if (busy == "list") "Loading" else "Refresh") }
    }
    Hint("Switch a device off to cut it off from your Wi-Fi.")
    error?.let { Notice(it, Icons.Filled.Warning) }
    devices?.let { list ->
        Panel {
            list.sortedWith(compareBy({ !it.blocked }, { !it.online }, { (state.deviceNames[it.mac] ?: it.name).lowercase() })).forEach { d ->
                val name = state.deviceNames[d.mac] ?: d.name.ifEmpty { "Unnamed device" }
                val thisPhone = d.ip.isNotEmpty() && d.ip == myIp
                val detail = when {
                    thisPhone -> "This phone"
                    d.blocked -> "Blocked"
                    d.online -> listOf(d.connection, d.ip).filter { it.isNotEmpty() }.joinToString(" · ")
                    else -> "Not connected now"
                }
                Line(name, detail, if (thisPhone) Icons.Filled.PhoneAndroid else Icons.Filled.Devices, if (d.blocked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ rename = d }) { Icon(Icons.Filled.Edit, "Rename $name") }
                        // Blocking the phone that runs this app would lock the parent out of the router.
                        if (!thisPhone) Switch(!d.blocked, { allow -> run(d.mac) { if (allow) it.unblock(d.mac) else it.block(d.mac, name) } }, enabled = busy == null)
                    }
                }
            }
        }
        Hint("Phones can use a random address, so a blocked phone may come back as a new device. On the child's phone, open the Wi-Fi network's settings and choose the device's own address (MAC) to stop that.")
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton({ onRouterPage(router.address) }) { Text("Open router page") }
        TextButton({ repo.forgetRouter() }) { Text("Sign out of router") }
    }
    rename?.let { d ->
        var text by remember(d) { mutableStateOf(state.deviceNames[d.mac] ?: d.name) }
        AlertDialog(
            { rename = null }, title = { Text("Name this device") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(text, { text = it }, singleLine = true, label = { Text("Name") })
                    Hint("Address ${d.mac}")
                }
            },
            confirmButton = { TextButton({ repo.nameDevice(d.mac, text); rename = null }) { Text("Save") } },
            dismissButton = { TextButton({ rename = null }) { Text("Cancel") } },
        )
    }
}

/** A family DNS service on the router covers devices that can't run this app. */
@Composable
private fun HomeFilterPanel(repo: ParentRepository, address: String, onRouterPage: (String) -> Unit) {
    val state by repo.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<HomeFilter.Result?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val router = state.router
    val filterOn = router?.dnsBeforeFilter != null

    fun check() {
        scope.launch {
            busy = true
            result = withContext(Dispatchers.IO) { HomeFilter.check(DeviceInfo.dnsServers(context)) }
            busy = false
        }
    }

    fun setFilter(on: Boolean) {
        busy = true; message = null
        scope.launch {
            runCatching {
                val password = repo.routerPassword() ?: throw RouterException("Sign in to the router again.")
                withRouter(router!!.address, router.username, password) { r ->
                    if (on) r.dns().also { r.setDns(RouterDns(HomeFilter.PRIMARY, HomeFilter.SECONDARY)) }
                    else null.also { r.setDns(router.dnsBeforeFilter!!.let { d -> RouterDns(d.first, d.second) }) }
                }
            }.onSuccess {
                repo.rememberDns(it)
                message = "Saved on the router. Turn Wi-Fi off and on again on each device, or restart it, so it picks this up."
            }.onFailure { message = explain(it) }
            busy = false
        }
    }

    SectionTitle("Adult filter for the whole house")
    Hint("Makes the router use CleanBrowsing's free family DNS. It blocks adult sites and turns on SafeSearch and YouTube's restricted mode for every device, including TVs and iPhones. Parents' devices are filtered too.")
    Panel {
        if (router != null) {
            SwitchLine("Family filter on the router", if (busy) "Working" else "", filterOn, Icons.Filled.Home, enabled = !busy) { setFilter(it) }
        } else {
            Line("Set it up on the router page", "Go to Advanced, Network, DHCP Server, and enter these two DNS addresses:", Icons.Filled.Router)
            CopyLine("Primary DNS", HomeFilter.PRIMARY)
            CopyLine("Secondary DNS", HomeFilter.SECONDARY)
            Line("Open router page", icon = Icons.Filled.OpenInBrowser, onClick = { onRouterPage(address) })
        }
        Line(
            when (result) {
                HomeFilter.Result.FILTERED -> "Adult sites are blocked on this Wi-Fi"
                HomeFilter.Result.OPEN -> "Adult sites are not blocked on this Wi-Fi"
                HomeFilter.Result.UNKNOWN -> "The check didn't get an answer"
                null -> "Check if it works"
            },
        ) { OutlinedButton(::check, enabled = !busy) { Text("Check") } }
    }
    message?.let { Notice(it, Icons.Filled.Router, warning = false) }
}

@Composable
private fun CopyLine(label: String, value: String) {
    val context = LocalContext.current
    Line(value, label) {
        IconButton({
            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(label, value))
        }) { Icon(Icons.Filled.ContentCopy, "Copy $label") }
    }
}

/** The router's own admin page, for models this app can't control by itself. */
@SuppressLint("SetJavaScriptEnabled") // The admin page needs it, and only the router's own address is loaded.
@Composable
fun RouterPageScreen(address: String, onBack: () -> Unit) {
    var web by remember { mutableStateOf<WebView?>(null) }
    val home = remember(address) { TpLinkRouter.normalizeAddress(address.ifBlank { "tplinkwifi.net" }) }
    BackHandler { if (web?.canGoBack() == true) web?.goBack() else onBack() }
    Page("Router page", onBack) { padding ->
        AndroidView(
            factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.allowFileAccess = false
                    webViewClient = WebViewClient()
                    loadUrl(home)
                    web = this
                }
            },
            modifier = Modifier.fillMaxSize().padding(padding),
            onRelease = { it.destroy() },
        )
    }
}
