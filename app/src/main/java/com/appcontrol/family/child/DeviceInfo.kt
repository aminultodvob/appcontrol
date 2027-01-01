package com.appcontrol.family.child

import android.Manifest
import android.app.AppOpsManager
import android.app.NotificationManager
import android.app.UiModeManager
import android.app.admin.DevicePolicyManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import com.appcontrol.family.core.AppUsage
import com.appcontrol.family.core.InstalledApp
import com.appcontrol.family.core.Protection
import com.appcontrol.family.core.UsageCounter
import java.net.Inet4Address
import java.time.LocalDate
import java.time.ZoneId

/** Questions about this device that need Android APIs: permissions, installed apps and screen time. */
class DeviceInfo(private val context: Context) {
    private val pm: PackageManager = context.packageManager

    val isTv: Boolean by lazy {
        (context.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager)
            .currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    }

    fun vpnAllowed(): Boolean = VpnService.prepare(context) == null

    val adminComponent: ComponentName get() = ComponentName(context, AdminReceiver::class.java)

    private val dpm: DevicePolicyManager
        get() = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager

    fun adminActive(): Boolean = runCatching { dpm.isAdminActive(adminComponent) }.getOrDefault(false)

    /** True only if set up as Device Owner (via adb on a fresh device); this is the real uninstall lock. */
    fun isDeviceOwner(): Boolean = runCatching { dpm.isDeviceOwnerApp(context.packageName) }.getOrDefault(false)

    /** As Device Owner, block uninstall at the OS level so the child cannot remove the app at all. */
    fun enforceStrongLock() {
        if (!isDeviceOwner()) return
        runCatching { dpm.setUninstallBlocked(adminComponent, context.packageName, true) }
    }

    /** Relinquishes the Device Owner lock so a parent can remove the app. */
    fun releaseStrongLock() {
        runCatching { if (isDeviceOwner()) dpm.setUninstallBlocked(adminComponent, context.packageName, false) }
        @Suppress("DEPRECATION")
        runCatching { if (isDeviceOwner()) dpm.clearDeviceOwnerApp(context.packageName) }
        runCatching { if (adminActive()) dpm.removeActiveAdmin(adminComponent) }
    }

    fun screenGuardOn(): Boolean {
        val on = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val mine = ComponentName(context, ScreenGuardService::class.java)
        return on.split(':').any { ComponentName.unflattenFromString(it) == mine }
    }

    fun videoWatchOn(): Boolean {
        val mine = ComponentName(context, VideoWatchService::class.java)
        if (Build.VERSION.SDK_INT >= 27) {
            return (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .isNotificationListenerAccessGranted(mine)
        }
        return Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
            .split(':').any { ComponentName.unflattenFromString(it) == mine }
    }

    fun usageAccessOn(): Boolean {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        @Suppress("DEPRECATION")
        val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun batteryUnrestricted(): Boolean =
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .isIgnoringBatteryOptimizations(context.packageName)

    fun notificationsAllowed(): Boolean = Build.VERSION.SDK_INT < 33 ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun problems(filterRunning: Boolean, filterWanted: Boolean, uninstallLockWanted: Boolean): List<Protection> = buildList {
        // When the parent chose to filter on the router instead, a missing on-device VPN is not a fault.
        if (filterWanted && !filterRunning) add(Protection.WEB_FILTER)
        // Android sometimes lists a service as enabled although it stopped running it, so check both.
        if (!screenGuardOn() || Enforcer.isDead(Enforcer.screenGuard)) add(Protection.SCREEN_GUARD)
        if (!videoWatchOn() || Enforcer.isDead(VideoWatchService.instance)) add(Protection.VIDEO_WATCH)
        if (!usageAccessOn()) add(Protection.USAGE_ACCESS)
        if (privateDnsHost() != null) add(Protection.PRIVATE_DNS)
        if (uninstallLockWanted && !adminActive()) add(Protection.UNINSTALL_LOCK)
    }

    /** The host name typed into Android's Private DNS setting, which would bypass the filter. */
    fun privateDnsHost(): String? {
        if (Build.VERSION.SDK_INT < 28) return null
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return realNetworks(cm).firstNotNullOfOrNull { cm.getLinkProperties(it)?.privateDnsServerName }
    }

    fun label(pkg: String): String =
        runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)

    fun launchers(): Set<String> = pm.queryIntentActivities(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY,
    ).map { it.activityInfo.packageName }.toSet()

    /** Apps that keep working at bedtime and past the daily limit, so a child can always call for help. */
    fun essentialApps(): Set<String> = buildSet {
        add(context.packageName)
        addAll(launchers())
        addAll(listOf("android", "com.android.systemui", "com.android.settings", "com.android.phone",
            "com.android.server.telecom", "com.android.emergency", "com.google.android.apps.safetyhub",
            "com.google.android.deskclock", "com.android.deskclock", "com.sec.android.app.clockpackage"))
        (context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager)?.defaultDialerPackage?.let(::add)
        runCatching { Telephony.Sms.getDefaultSmsPackage(context) }.getOrNull()?.let(::add)
        Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.substringBefore('/')?.let(::add)
    }

    fun installedApps(): List<InstalledApp> {
        val main = Intent(Intent.ACTION_MAIN)
        val found = pm.queryIntentActivities(Intent(main).addCategory(Intent.CATEGORY_LAUNCHER), 0) +
            pm.queryIntentActivities(Intent(main).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0)
        return found.map { it.activityInfo.packageName }.distinct().filter { it != context.packageName }
            .map { InstalledApp(it, label(it)) }.sortedBy { it.label.lowercase() }
    }

    /** Foreground time per app since midnight, without home screens. */
    fun usageToday(): List<AppUsage> {
        if (!usageAccessOn()) return emptyList()
        val now = System.currentTimeMillis()
        val dayStart = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val events = (context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager)
            .queryEvents(dayStart, now) ?: return emptyList()
        val counter = UsageCounter(dayStart)
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> counter.foreground(event.packageName, event.timeStamp)
                UsageEvents.Event.ACTIVITY_PAUSED -> counter.background(event.packageName, event.timeStamp)
                // Values of SCREEN_NON_INTERACTIVE and DEVICE_SHUTDOWN, which older API levels lack names for.
                16, 26 -> counter.screenOff(event.timeStamp)
            }
        }
        // Only things a person can open count; setup wizards and home screens are not screen time.
        val apps = installedApps().map { it.packageName }.toSet() - launchers()
        return counter.result(now).filterKeys { it in apps }
            .map { (pkg, ms) -> AppUsage(pkg, label(pkg), (ms / 60_000).toInt()) }
            .filter { it.minutes > 0 }.sortedByDescending { it.minutes }
    }

    companion object {
        val modelName: String =
            if (Build.MODEL.startsWith(Build.MANUFACTURER, true)) Build.MODEL else "${Build.MANUFACTURER} ${Build.MODEL}"

        /** Networks with internet access, leaving out VPNs such as our own filter. */
        @Suppress("DEPRECATION")
        fun realNetworks(cm: ConnectivityManager) = cm.allNetworks.filter {
            val c = cm.getNetworkCapabilities(it)
            c != null && !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }

        /** This device's own address on the home network. */
        fun homeAddress(context: Context): String? {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val home = realNetworks(cm).sortedByDescending {
                val c = cm.getNetworkCapabilities(it)
                c?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
                    c?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
            }
            return home.firstNotNullOfOrNull { n ->
                cm.getLinkProperties(n)?.linkAddresses?.map { it.address }
                    ?.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
            }
        }

        /** The router's address, used as the default for signing in to it. */
        fun gateway(context: Context): String? {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            return realNetworks(cm).firstNotNullOfOrNull { n ->
                cm.getLinkProperties(n)?.routes
                    ?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
            }
        }

        fun dnsServers(context: Context): List<String> {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            return realNetworks(cm).flatMap { cm.getLinkProperties(it)?.dnsServers.orEmpty() }
                .filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }.distinct()
        }
    }
}
