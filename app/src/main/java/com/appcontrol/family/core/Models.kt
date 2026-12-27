package com.appcontrol.family.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Shared JSON settings. Unknown keys are ignored so older and newer app versions can talk. */
val AppJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

@Serializable
enum class ChannelMode {
    /** Everything plays except the listed channels. */
    BLOCK_LISTED,

    /** Nothing plays except the listed channels. */
    ALLOW_LISTED_ONLY,
}

/** Minutes are counted from midnight. A window whose end is before its start runs past midnight. */
@Serializable
data class Bedtime(
    val enabled: Boolean = false,
    val startMinute: Int = 21 * 60,
    val endMinute: Int = 7 * 60,
    /** ISO weekday numbers (1 = Monday) of the evening on which the window starts. */
    val days: Set<Int> = setOf(1, 2, 3, 4, 5, 6, 7),
)

/** Everything a parent can set for one child device. */
@Serializable
data class Rules(
    val internetPaused: Boolean = false,
    val adultFilter: Boolean = true,
    val safeSearch: Boolean = true,
    val youtubeRestricted: Boolean = true,
    val blockYoutube: Boolean = false,
    val channelMode: ChannelMode = ChannelMode.BLOCK_LISTED,
    val blockedChannels: List<String> = emptyList(),
    val allowedChannels: List<String> = emptyList(),
    val blockedSites: List<String> = emptyList(),
    val allowedSites: List<String> = emptyList(),
    val blockedCategories: Set<SiteCategory> = setOf(SiteCategory.GAMBLING, SiteCategory.DATING),
    /** Package name to label, so the list is readable while the device is offline. */
    val blockedApps: Map<String, String> = emptyMap(),
    val bedtime: Bedtime = Bedtime(),
    /** 0 means no limit. */
    val dailyLimitMinutes: Int = 0,
    /** Extra minutes, valid only on [bonusDate] (ISO date on the child device). */
    val bonusMinutes: Int = 0,
    val bonusDate: String = "",
    val protectSettings: Boolean = true,
) {
    /** Only the parts that change how site names are answered. */
    fun siteRules() = Rules(
        adultFilter = adultFilter, safeSearch = safeSearch, youtubeRestricted = youtubeRestricted,
        blockYoutube = blockYoutube, blockedSites = blockedSites, allowedSites = allowedSites,
        blockedCategories = blockedCategories,
    )
}

@Serializable
enum class EventType { SITE, VIDEO, APP, ALERT }

/** One line of the activity log. [rev] grows on every insert and update, which makes syncing simple. */
@Serializable
data class ActivityEvent(
    val id: Long,
    val rev: Long,
    val firstTime: Long,
    val lastTime: Long,
    val type: EventType,
    /** Site domain, video title, app label or alert text. */
    val title: String,
    /** Channel name for a video, block reason for a site, and so on. */
    val detail: String = "",
    val blocked: Boolean = false,
    val count: Int = 1,
)

@Serializable
enum class Protection(val label: String, val lossMessage: String) {
    WEB_FILTER("Web filter", "The web filter is off, so sites are not being blocked"),
    SCREEN_GUARD("App and screen guard", "The screen guard is off, so apps are not being blocked"),
    VIDEO_WATCH("YouTube channel watch", "YouTube channel watch is off, so channels are not being blocked"),
    USAGE_ACCESS("Screen time", "Screen time access is off, so the daily limit does not work"),
    FAMILY_DNS("Adult site lookup", "This network interferes with the family DNS service, so only the built-in adult site list is working"),
    PRIVATE_DNS("Private DNS", "Private DNS is set on this device and lets it get around the web filter"),
    UNINSTALL_LOCK("Removal lock", "The removal lock is off, so the app can be uninstalled from the device"),
}

@Serializable
data class AppUsage(val packageName: String, val label: String, val minutes: Int)

@Serializable
data class InstalledApp(val packageName: String, val label: String)

@Serializable
data class ChildStatus(
    val deviceId: String,
    val name: String,
    val model: String,
    val isTv: Boolean,
    val appVersion: String,
    val time: Long,
    /** Protections that are currently not working. */
    val problems: List<Protection> = emptyList(),
    val lock: LockReason = LockReason.NONE,
    val currentApp: String = "",
    val nowPlaying: String = "",
    val screenMinutesToday: Int = 0,
    val usageToday: List<AppUsage> = emptyList(),
    val latestRev: Long = 0,
)

@Serializable
enum class LockReason { NONE, PAUSED, BEDTIME, DAILY_LIMIT }

@Serializable
enum class RpcOp { PAIR, STATUS, SET_RULES, EVENTS, APPS }

@Serializable
data class RpcRequest(
    val op: RpcOp,
    val rules: Rules? = null,
    val sinceRev: Long = 0,
    val parentName: String = "",
)

@Serializable
data class RpcResponse(
    val ok: Boolean,
    val error: String = "",
    val status: ChildStatus? = null,
    val rules: Rules? = null,
    val events: List<ActivityEvent> = emptyList(),
    val apps: List<InstalledApp> = emptyList(),
)
