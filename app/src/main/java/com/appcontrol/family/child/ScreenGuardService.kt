package com.appcontrol.family.child

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.appcontrol.family.R
import com.appcontrol.family.core.ActivityLog
import com.appcontrol.family.core.ChannelMatcher
import com.appcontrol.family.core.EventType

/**
 * Sees which app is on screen and leaves it if the parent blocked it. It reads page text only inside
 * YouTube apps (to find a blocked channel) and system settings (to protect this app). None of that
 * text is stored or sent.
 */
class ScreenGuardService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var store: ChildStore
    private lateinit var info: DeviceInfo
    private var essential: Set<String> = emptySet()
    private var essentialAt = -1L
    private var lastScan = 0L
    private var lastBlock = 0L
    private val scan = Runnable { scanScreen() }

    override fun onServiceConnected() {
        store = ChildStore.get(this)
        info = DeviceInfo(this)
        Enforcer.screenGuard = this
        GuardService.ensureRunning(this)
        recheck()
    }

    override fun onDestroy() {
        if (Enforcer.screenGuard === this) Enforcer.screenGuard = null
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onInterrupt() = Unit

    fun goHomeIfStillOpen(pkg: String) {
        main.postDelayed({
            if (rootInActiveWindow?.packageName?.toString() == pkg) performGlobalAction(GLOBAL_ACTION_HOME)
        }, 1_500)
    }

    /** Applies the current rules to whatever is open right now, for example when bedtime starts. */
    fun recheck() {
        main.post {
            val pkg = rootInActiveWindow?.packageName?.toString() ?: return@post
            checkApp(pkg)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString() ?: return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            // Keyboards and system bars send this event too; the active window tells what is really open.
            val active = rootInActiveWindow?.packageName?.toString() ?: pkg
            if (active == pkg && checkApp(pkg)) return
        }
        if (pkg in Enforcer.YOUTUBE_APPS || isSettings(pkg)) {
            val wait = (lastScan + SCAN_GAP_MS - SystemClock.uptimeMillis()).coerceAtLeast(0)
            main.removeCallbacks(scan)
            main.postDelayed(scan, wait.coerceAtLeast(150))
        }
    }

    /** Returns true if [pkg] was blocked. */
    private fun checkApp(pkg: String): Boolean {
        if (pkg == packageName) return false
        val now = SystemClock.elapsedRealtime()
        if (essentialAt < 0 || now - essentialAt > 60_000) {
            essential = info.essentialApps()
            essentialAt = now
        }
        val reason = Enforcer.reasonToBlock(pkg, store.rules.value, essential, pauseLocksApps = !store.filterOnDevice)
        if (reason == null) {
            if (pkg != "com.android.systemui") Enforcer.currentApp = info.label(pkg)
            return false
        }
        val label = info.label(pkg)
        Enforcer.logBlocked(this, EventType.APP, label, reason)
        block(pkg, reason, label)
        return true
    }

    private fun scanScreen() {
        lastScan = SystemClock.uptimeMillis()
        val root = rootInActiveWindow ?: return
        val pkg = root.packageName?.toString() ?: return
        val rules = store.rules.value
        if (pkg in Enforcer.YOUTUBE_APPS) {
            val page = read(root)
            val channel = ChannelMatcher.blockedOnScreen(page.texts, rules) ?: return
            Enforcer.logBlocked(this, EventType.VIDEO, "Opened a blocked channel", channel)
            block(pkg, "This channel is blocked", channel)
        } else if (isSettings(pkg) && store.setupDone && rules.protectSettings && !Enforcer.settingsAllowed) {
            val page = read(root)
            val label = getString(R.string.app_name)
            // A plain list of apps that merely includes this one is fine; its own page or a dialog about it is not.
            val danger = page.texts.any { t -> val lc = t.lowercase(); DANGER_WORDS.any { it in lc } }
            val aboutUs = page.texts.any { it == label || (it.length < 200 && "$label?" in it) } &&
                (pkg != SETTINGS || page.ids.any { it in PROTECTED_IDS } || danger)
            if (aboutUs) {
                ActivityLog.get(this).record(EventType.ALERT, "Tried to change AppControl's settings", "Stopped", true)
                block(pkg, "Ask your parent to change this", label)
            }
        }
    }

    private fun block(pkg: String, reason: String, detail: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastBlock < 700) return
        lastBlock = now
        VideoWatchService.pauseAll()
        Enforcer.showBlock(this, pkg, reason, detail)
    }

    private class Page(val texts: Set<String>, val ids: Set<String>)

    private fun read(root: AccessibilityNodeInfo): Page {
        val texts = LinkedHashSet<String>()
        val ids = HashSet<String>()
        val queue = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
        var visited = 0
        while (queue.isNotEmpty() && visited++ < 600) {
            val node = queue.removeFirst()
            node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(texts::add)
            node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(texts::add)
            node.viewIdResourceName?.substringAfter('/')?.let(ids::add)
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
        }
        return Page(texts, ids)
    }

    private fun isSettings(pkg: String) = pkg == SETTINGS || pkg in OTHER_SETTINGS

    private companion object {
        const val SCAN_GAP_MS = 700L
        const val SETTINGS = "com.android.settings"
        val OTHER_SETTINGS = setOf(
            "com.android.packageinstaller", "com.google.android.packageinstaller", "com.android.vpndialogs",
            "com.android.tv.settings", "com.samsung.android.packageinstaller", "com.miui.securitycenter",
        )
        val PROTECTED_IDS = setOf(
            "entity_header_title", "entity_header", "force_stop_button", "uninstall_button", "switch_bar",
            "main_switch_bar", "switch_widget_bar", "button1", "button3", "alertTitle", "permission_enable_allow_button",
        )

        // On a settings page that names this app, these words mark a removal or admin-deactivation screen.
        val DANGER_WORDS = setOf("deactivate", "uninstall", "device admin", "force stop", "turn off app")
    }
}
