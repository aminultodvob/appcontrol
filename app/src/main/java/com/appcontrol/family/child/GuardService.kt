package com.appcontrol.family.child

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import com.appcontrol.family.BuildConfig
import com.appcontrol.family.MainActivity
import com.appcontrol.family.R
import com.appcontrol.family.core.ActivityLog
import com.appcontrol.family.core.AppPrefs
import com.appcontrol.family.core.AppUsage
import com.appcontrol.family.core.ChildStatus
import com.appcontrol.family.core.Dns
import com.appcontrol.family.core.EventType
import com.appcontrol.family.core.LockReason
import com.appcontrol.family.core.Protection
import com.appcontrol.family.core.Role
import com.appcontrol.family.core.RpcOp
import com.appcontrol.family.core.RpcRequest
import com.appcontrol.family.core.RpcResponse
import com.appcontrol.family.core.Rules
import com.appcontrol.family.core.Schedule
import com.appcontrol.family.core.SiteFilter
import com.appcontrol.family.core.UdpPacket
import com.appcontrol.family.core.ipBytes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramSocket
import java.time.LocalDateTime
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Runs all the time on a child device. It filters DNS through a local VPN (nothing leaves the device
 * through it), answers the parent phone, and applies pause, bedtime and the daily limit.
 */
class GuardService : VpnService() {
    private lateinit var store: ChildStore
    private lateinit var info: DeviceInfo
    private lateinit var log: ActivityLog
    private lateinit var filter: DnsFilter
    private lateinit var server: RpcServer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var tunnel: Tunnel? = null
    private var nsd: NsdManager.RegistrationListener? = null
    private var knownProblems: Set<Protection>? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var netCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var usage: List<AppUsage> = emptyList()

    override fun onCreate() {
        super.onCreate()
        running = true
        startInForeground() // first, because Android allows only a few seconds for this
        store = ChildStore.get(this)
        info = DeviceInfo(this)
        log = ActivityLog.get(this)
        AppIcon.setHidden(this, store.hideIcon)
        info.enforceStrongLock()
        holdWifiAwake()
        watchNetwork()
        filter = DnsFilter(
            rules = { store.rules.value },
            localServers = { DeviceInfo.dnsServers(this) },
            prepareSocket = { protect(it) },
            onSite = ::logSite,
        )
        server = RpcServer(store.deviceId, { store.name }, { store.channel }, ::handle)
        server.start()
        Enforcer.serverPort = server.port
        announce()
        scope.launch { runCatching { store.channel } } // ready before the parent's first call
        scope.launch { store.rules.drop(1).collect { applyRules() } }
        scope.launch {
            var round = 0
            while (isActive) {
                runCatching { tick(round++) }
                delay(TICK_MS)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startInForeground()
        scope.launch { applyRules() }
        return START_STICKY
    }

    override fun onRevoke() {
        // Another VPN took over or someone pressed "disconnect". Stay alive so the parent hears about it.
        scope.launch { closeTunnel(); checkProblems() }
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
        server.stop()
        nsd?.let { runCatching { (getSystemService(NSD_SERVICE) as NsdManager).unregisterService(it) } }
        netCallback?.let { cb -> runCatching { (getSystemService(ConnectivityManager::class.java)).unregisterNetworkCallback(cb) } }
        runCatching { wifiLock?.release() }
        closeTunnel()
        super.onDestroy()
    }

    /** Keeps the Wi-Fi radio responsive when the screen is off, so the parent can still reach this device. */
    private fun holdWifiAwake() {
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wifiLock = runCatching {
            wm.createWifiLock(mode, "appcontrol:reachable").apply { setReferenceCounted(false); acquire() }
        }.getOrNull()
    }

    /** When Wi-Fi comes back (or changes), re-announce and make sure the server is listening again. */
    private fun watchNetwork() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scope.launch { runCatching { server.ensureAlive() }; announce(); runCatching { applyRules() } }
            }
        }
        runCatching {
            cm.registerNetworkCallback(
                NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), cb,
            )
            netCallback = cb
        }
    }

    private fun tick(round: Int) {
        if (round % 2 == 0) {
            usage = info.usageToday()
            Enforcer.screenMinutes = usage.sumOf { it.minutes }
        }
        // Wait for the first network before judging, then look again every half hour.
        if (round == 1 || round % 90 == 0) filter.familyServiceWorks()?.let { Enforcer.familyDnsWorks = it }
        // Make sure the parent can always reach us: revive the server and keep the NSD record fresh.
        runCatching { server.ensureAlive() }
        if (server.port != 0 && Enforcer.serverPort != server.port) { Enforcer.serverPort = server.port; announce() }
        else if (round % 15 == 5) announce()
        applyRules()
        if (info.videoWatchOn()) VideoWatchService.reconnectIfNeeded(this)
        checkProblems()
    }

    @Synchronized
    private fun applyRules() {
        val rules = store.rules.value
        val before = Enforcer.lock
        Enforcer.lock = Schedule.lockReason(rules, LocalDateTime.now(), Enforcer.screenMinutes)
        val cutOff = Enforcer.lock != LockReason.NONE
        val current = tunnel
        if (!info.vpnAllowed() || !store.filterOnDevice) {
            // Router-filtering mode: no local VPN (and so no VPN key icon). Apps and channels are still
            // enforced by the screen guard, which also locks apps during a pause when there is no VPN.
            closeTunnel()
        } else if (current == null || current.cutOff != cutOff || current.siteRules != rules.siteRules() || !current.alive) {
            // Android caches lookups per network, so a new interface makes changed site rules count at once.
            val next = openTunnel(cutOff, rules.siteRules())
            if (next != null) {
                tunnel = next
                current?.close()
                Enforcer.filterRunning = true
            } else {
                closeTunnel()
            }
        }
        if (before != Enforcer.lock) startInForeground()
        Enforcer.screenGuard?.recheck()
        VideoWatchService.recheck()
    }

    @Synchronized
    private fun closeTunnel() {
        tunnel?.close()
        tunnel = null
        Enforcer.filterRunning = false
    }

    private fun checkProblems() {
        val now = problems().toSet()
        val before = knownProblems
        knownProblems = now
        if (before == null || !store.setupDone) return
        (now - before).forEach { log.record(EventType.ALERT, it.lossMessage, mergeMs = 0) }
        (before - now).forEach { log.record(EventType.ALERT, "${it.label} is working again", mergeMs = 0) }
    }

    private fun problems(): List<Protection> =
        info.problems(Enforcer.filterRunning, store.filterOnDevice, store.uninstallLock).let {
            if (Enforcer.familyDnsWorks || !store.rules.value.adultFilter || !store.filterOnDevice) it
            else it + Protection.FAMILY_DNS
        }

    private fun logSite(host: String, reason: String?) {
        if (reason == null && SiteFilter.isNoise(host)) return
        // "m.example.co.uk" and "www.example.co.uk" are the same site to a parent.
        val site = "http://$host/".toHttpUrlOrNull()?.topPrivateDomain() ?: host
        log.record(EventType.SITE, site, reason.orEmpty(), blocked = reason != null)
    }

    private fun handle(request: RpcRequest): RpcResponse {
        when (request.op) {
            RpcOp.PAIR -> store.setPaired(request.parentName)
            RpcOp.SET_RULES -> store.setRules(request.rules ?: return RpcResponse(false, "No rules were sent"))
            RpcOp.EVENTS -> return RpcResponse(true, events = log.since("", request.sinceRev, 500))
            RpcOp.APPS -> return RpcResponse(true, apps = info.installedApps())
            RpcOp.STATUS -> Unit
        }
        return RpcResponse(true, status = status(), rules = store.rules.value)
    }

    private fun status() = ChildStatus(
        deviceId = store.deviceId, name = store.name, model = DeviceInfo.modelName, isTv = info.isTv,
        appVersion = BuildConfig.VERSION_NAME, time = System.currentTimeMillis(), problems = problems(),
        lock = Schedule.lockReason(store.rules.value, LocalDateTime.now(), Enforcer.screenMinutes),
        currentApp = Enforcer.currentApp, nowPlaying = Enforcer.nowPlaying, screenMinutesToday = Enforcer.screenMinutes,
        usageToday = usage.take(30), latestRev = log.latestRev(""),
    )

    // --- VPN ---

    private fun openTunnel(cutOff: Boolean, siteRules: Rules): Tunnel? {
        val builder = Builder().setSession(getString(R.string.app_name))
            .addAddress(VPN_ADDRESS, 30).addDnsServer(VPN_DNS).setMtu(VPN_MTU)
            // Our own lookups and the parent's connection must keep working while everything else is filtered.
            .addDisallowedApplication(packageName)
            .setConfigureIntent(openAppIntent())
        if (cutOff) {
            builder.addRoute("0.0.0.0", 0).addAddress("fd6b:4143::1", 126).addRoute("::", 0)
        } else {
            builder.addRoute(VPN_DNS, 32).allowFamily(OsConstants.AF_INET6)
        }
        if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false)
        val fd = runCatching { builder.establish() }.getOrNull() ?: return null
        return Tunnel(fd, cutOff, siteRules).also { it.start() }
    }

    /** One VPN interface and the thread that reads it. */
    private inner class Tunnel(private val fd: ParcelFileDescriptor, val cutOff: Boolean, val siteRules: Rules) {
        private val pool = ThreadPoolExecutor(
            2, 24, 20, TimeUnit.SECONDS, ArrayBlockingQueue(128), ThreadPoolExecutor.DiscardOldestPolicy(),
        ).apply { allowCoreThreadTimeOut(true) }
        private val output = FileOutputStream(fd.fileDescriptor)
        private val dns = ipBytes(VPN_DNS)
        @Volatile private var open = true
        private val thread = Thread(::loop, "dns-filter")

        val alive: Boolean get() = open && thread.isAlive

        fun start() = thread.start()

        fun close() { open = false; pool.shutdown() }

        private fun loop() {
            val input = FileInputStream(fd.fileDescriptor)
            val buffer = ByteArray(VPN_MTU + 100)
            val poll = StructPollfd().apply { fd = this@Tunnel.fd.fileDescriptor; events = OsConstants.POLLIN.toShort() }
            try {
                while (open) {
                    // Polling with a timeout lets close() take effect without another packet arriving.
                    if (Os.poll(arrayOf(poll), 500) == 0) continue
                    val length = input.read(buffer)
                    if (length < 0) break
                    if (length == 0) continue
                    val packet = UdpPacket.parse(buffer, length) ?: continue
                    if (packet.destinationPort != 53 || !packet.destination.contentEquals(dns)) continue
                    pool.execute { reply(packet) }
                }
            } catch (_: Exception) {
                // The interface went away; the next tick opens a new one if it is still allowed.
            } finally {
                open = false
                pool.shutdownNow()
                runCatching { fd.close() }
            }
        }

        private fun reply(packet: UdpPacket) {
            val answer = if (cutOff) {
                Dns.parseQuestion(packet.payload)?.let { Dns.emptyReply(packet.payload, it, Dns.RCODE_NXDOMAIN) }
            } else {
                runCatching { filter.answer(packet.payload) }.getOrNull()
            } ?: return
            if (answer.size + 28 > VPN_MTU || !open) return
            val bytes = packet.replyWith(answer).toBytes()
            synchronized(output) { runCatching { output.write(bytes) } }
        }
    }

    // --- Being found by the parent, and staying alive ---

    @Synchronized
    private fun announce() {
        if (server.port == 0) return
        // Drop any earlier record first, so a changed port or a dropped registration is replaced cleanly.
        nsd?.let { runCatching { (getSystemService(NSD_SERVICE) as NsdManager).unregisterService(it) }; nsd = null }
        val service = NsdServiceInfo().apply {
            serviceName = "AppControl-${store.deviceId}"
            serviceType = SERVICE_TYPE
            port = server.port
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo?) = Unit
            override fun onRegistrationFailed(i: NsdServiceInfo?, code: Int) = Unit
            override fun onServiceUnregistered(i: NsdServiceInfo?) = Unit
            override fun onUnregistrationFailed(i: NsdServiceInfo?, code: Int) = Unit
        }
        runCatching {
            (getSystemService(NSD_SERVICE) as NsdManager).registerService(service, NsdManager.PROTOCOL_DNS_SD, listener)
            nsd = listener
        }
    }

    private fun openAppIntent() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun startInForeground() {
        // MIN keeps the required foreground-service entry out of the status bar; it sits quietly in the shade.
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(
            NotificationChannel(CHANNEL, "Protection status", NotificationManager.IMPORTANCE_MIN),
        )
        val text = when (Enforcer.lock) {
            LockReason.NONE -> "Your parent can see sites, videos and apps used here."
            LockReason.PAUSED -> "Your parent paused the internet."
            LockReason.BEDTIME -> "It's bedtime. The internet is off."
            LockReason.DAILY_LIMIT -> "Screen time is used up for today."
        }
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_shield).setContentTitle("This device is protected")
            .setContentText(text).setOngoing(true).setContentIntent(openAppIntent()).build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, notification)
        }
    }

    companion object {
        const val SERVICE_TYPE = "_appcontrol._tcp"
        private const val CHANNEL = "guard"
        private const val TICK_MS = 20_000L
        private const val VPN_ADDRESS = "10.215.173.1"
        private const val VPN_DNS = "10.215.173.2"
        private const val VPN_MTU = 4096

        fun start(context: Context) {
            val intent = Intent(context, GuardService::class.java)
            // While the app is open a plain start works and has no time limit, which matters on slow TVs.
            try {
                context.startService(intent)
            } catch (_: IllegalStateException) {
                context.startForegroundService(intent)
            }
        }

        /**
         * Called whenever Android wakes any part of the app by itself. It may refuse a start from the
         * background, in which case the next wake-up tries again.
         */
        fun ensureRunning(context: Context) {
            if (!running && AppPrefs(context).role == Role.CHILD) runCatching { start(context) }
        }

        @Volatile private var running = false
    }
}

/** Brings protection back after a restart or an app update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        GuardService.ensureRunning(context)
    }
}
