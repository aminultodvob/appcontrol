package com.appcontrol.family.child

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.appcontrol.family.core.ActivityLog
import com.appcontrol.family.core.EventType
import com.appcontrol.family.core.LockReason
import com.appcontrol.family.core.Rules

/** Live state shared by the child-side services, and the one place that decides if an app may run. */
object Enforcer {
    val YOUTUBE_APPS = setOf(
        "com.google.android.youtube", "com.google.android.youtube.tv", "com.google.android.youtube.tvkids",
        "com.google.android.apps.youtube.kids", "com.google.android.apps.youtube.music",
        "com.google.android.youtube.googletv", "com.amazon.firetv.youtube", "app.revanced.android.youtube",
        "com.liskovsoft.smarttubetv.beta", "com.teamsmart.videomanager.tv", "org.smarttube.stable",
        "org.smarttube.beta", "org.schabi.newpipe", "free.rm.skytube.oss",
    )
    val BROWSERS = setOf(
        "com.android.chrome", "com.chrome.beta", "org.mozilla.firefox", "org.mozilla.focus", "com.microsoft.emmx",
        "com.opera.browser", "com.opera.mini.native", "com.opera.gx", "com.brave.browser",
        "com.sec.android.app.sbrowser", "com.mi.globalbrowser", "com.UCMobile.intl", "com.duckduckgo.mobile.android",
        "com.vivaldi.browser", "com.kiwibrowser.browser", "com.phlox.tvwebbrowser",
    )

    @Volatile var lock = LockReason.NONE
    @Volatile var filterRunning = false
    @Volatile var familyDnsWorks = true
    @Volatile var currentApp = ""
    @Volatile var nowPlaying = ""
    @Volatile var screenMinutes = 0
    @Volatile var serverPort = RpcServer.DEFAULT_PORT
    @Volatile var screenGuard: ScreenGuardService? = null

    private val startedAt = SystemClock.elapsedRealtime()

    /** Android needs a moment to connect its services after the app starts. */
    fun isDead(service: Any?): Boolean = service == null && SystemClock.elapsedRealtime() - startedAt > 60_000

    @Volatile private var settingsOpenUntil = 0L
    private val lastLogged = HashMap<String, Long>()

    /** After the PIN is entered the parent may change this device's settings for a few minutes. */
    fun allowSettings(minutes: Int) { settingsOpenUntil = SystemClock.elapsedRealtime() + minutes * 60_000L }

    val settingsAllowed: Boolean get() = SystemClock.elapsedRealtime() < settingsOpenUntil

    /**
     * The message to show instead of [pkg], or null if it may run. When [pauseLocksApps] is set (there is
     * no on-device VPN to cut the internet), a pause blocks non-essential apps instead.
     */
    fun reasonToBlock(pkg: String, rules: Rules, essential: Set<String>, pauseLocksApps: Boolean = false): String? = when {
        pkg in rules.blockedApps -> "This app is blocked"
        rules.blockYoutube && pkg in YOUTUBE_APPS -> "YouTube is blocked"
        lock == LockReason.BEDTIME && pkg !in essential -> "It's bedtime"
        lock == LockReason.DAILY_LIMIT && pkg !in essential -> "Screen time is used up for today"
        pauseLocksApps && lock == LockReason.PAUSED && pkg !in essential -> "The internet is paused"
        else -> null
    }

    /** Covers [pkg] with the block page. Leaving that page goes to the home screen, not back to the app. */
    fun showBlock(context: Context, pkg: String, reason: String, detail: String) {
        val intent = Intent(context, BlockActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            .putExtra(BlockActivity.REASON, reason).putExtra(BlockActivity.DETAIL, detail)
        runCatching { context.startActivity(intent) }
        // Some phones refuse to open a page over another app; going home still gets the child out of it.
        screenGuard?.goHomeIfStillOpen(pkg)
    }

    /** Logs a blocked attempt at most once every few seconds, because Android reports the same screen repeatedly. */
    fun logBlocked(context: Context, type: EventType, title: String, detail: String) {
        val now = SystemClock.elapsedRealtime()
        synchronized(lastLogged) {
            val key = "$type|$title|$detail"
            if (now - (lastLogged[key] ?: -60_000L) < 5_000) return
            lastLogged[key] = now
            if (lastLogged.size > 200) lastLogged.entries.removeAll { now - it.value > 60_000 }
        }
        ActivityLog.get(context).record(type, title, detail, blocked = true)
    }
}
