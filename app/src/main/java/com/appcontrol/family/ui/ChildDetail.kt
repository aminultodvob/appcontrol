package com.appcontrol.family.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.HourglassBottom
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.appcontrol.family.core.ActivityEvent
import com.appcontrol.family.core.ChannelMatcher
import com.appcontrol.family.core.ChannelMode
import com.appcontrol.family.core.EventType
import com.appcontrol.family.core.InstalledApp
import com.appcontrol.family.core.Rules
import com.appcontrol.family.core.SiteCategory
import com.appcontrol.family.core.SiteFilter
import com.appcontrol.family.parent.ChannelLookup
import com.appcontrol.family.parent.Child
import com.appcontrol.family.parent.ParentRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private val TABS = listOf("Activity", "YouTube", "Websites", "Apps", "Time")

/** The change function every tab uses: edit the rules and send them. */
private typealias Change = ((Rules) -> Rules) -> Unit

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChildScreen(repo: ParentRepository, id: String, onBack: () -> Unit) {
    val state by repo.state.collectAsStateWithLifecycle()
    val child = state.children.firstOrNull { it.id == id }
    if (child == null) { LaunchedEffect(Unit) { onBack() }; return }
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var events by remember { mutableStateOf<List<ActivityEvent>>(emptyList()) }
    var menu by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    LaunchedEffect(id) { events = repo.recentEvents(id) }
    KeepSynced(repo, listOf(id)) { events = repo.recentEvents(id) }
    val change: Change = { block -> scope.launch { repo.setRules(id, block) } }

    Page(child.name, onBack, actions = {
        IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Text("Remove this device") }, { menu = false; confirmRemove = true })
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            PrimaryScrollableTabRow(tab, edgePadding = 8.dp) {
                TABS.forEachIndexed { i, name -> Tab(tab == i, { tab = i }, text = { Text(name) }) }
            }
            if (child.rulesPending) {
                Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                    Notice("Your changes will reach this device when both are on your home Wi-Fi.", Icons.Filled.Sync, warning = false)
                }
            }
            Centered {
                LazyColumn(
                    Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 40.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    when (tab) {
                        0 -> activityTab(child, events, change)
                        1 -> item { YouTubeTab(child.rules, events, change) }
                        2 -> item { WebsitesTab(child.rules, change) }
                        3 -> item { AppsTab(repo, child, change) }
                        4 -> item { TimeTab(child, change) }
                    }
                }
            }
        }
    }
    if (confirmRemove) AlertDialog(
        { confirmRemove = false }, title = { Text("Remove ${child.name}?") },
        text = { Text("This phone forgets the device and its history. The rules on the device itself stay on until you change them there with the PIN.") },
        confirmButton = { TextButton({ confirmRemove = false; repo.forget(id); onBack() }) { Text("Remove") } },
        dismissButton = { TextButton({ confirmRemove = false }) { Text("Cancel") } },
    )
}

// --- Activity ---

private fun LazyListScope.activityTab(child: Child, events: List<ActivityEvent>, change: Change) {
    val status = child.status
    item {
        Panel {
            Line(statusText(child), status?.let { "${it.model} · ${minutesText(it.screenMinutesToday)} today" }.orEmpty(), Icons.Filled.Shield)
            SwitchLine("Pause internet", "Turns off the internet on this device until you switch it back on", child.rules.internetPaused, Icons.Filled.PauseCircle) { on ->
                change { it.copy(internetPaused = on) }
            }
        }
    }
    status?.problems?.forEach { p -> item(p.name) { Notice("${p.lossMessage}. On the device, open AppControl, tap Parent settings and turn it on.", Icons.Filled.Warning) } }
    val usage = status?.usageToday.orEmpty().take(6)
    if (usage.isNotEmpty()) item {
        SectionTitle("Apps today")
        Panel {
            val most = usage.first().minutes.coerceAtLeast(1)
            usage.forEach { u ->
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(u.label, Modifier.weight(1f)); Hint(minutesText(u.minutes))
                    }
                    LinearProgressIndicator({ u.minutes.toFloat() / most }, Modifier.fillMaxWidth(), drawStopIndicator = {})
                }
            }
        }
    }
    item { ActivityList(child.rules, events, change) }
}

private enum class Show(val label: String) { ALL("All"), VIDEOS("Videos"), SITES("Sites"), BLOCKED("Blocked"), ALERTS("Alerts") }

@Composable
private fun ActivityList(rules: Rules, events: List<ActivityEvent>, change: Change) {
    var show by rememberSaveable { mutableStateOf(Show.ALL) }
    var limit by rememberSaveable(show) { mutableIntStateOf(40) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle("History")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Show.entries.forEach { FilterChip(show == it, { show = it }, { Text(it.label) }) }
        }
        val shown = events.filter {
            when (show) {
                Show.ALL -> true
                Show.VIDEOS -> it.type == EventType.VIDEO
                Show.SITES -> it.type == EventType.SITE
                Show.BLOCKED -> it.blocked
                Show.ALERTS -> it.type == EventType.ALERT
            }
        }
        if (shown.isEmpty()) { Hint("Nothing here yet."); return@Column }
        Panel {
            shown.take(limit).forEach { EventLine(it, rules, change) }
            if (shown.size > limit) TextButton({ limit += 60 }, Modifier.padding(horizontal = 8.dp)) { Text("Show more") }
        }
    }
}

@Composable
private fun EventLine(e: ActivityEvent, rules: Rules, change: Change) {
    val icon = when (e.type) {
        EventType.SITE -> Icons.Filled.Public
        EventType.VIDEO -> Icons.Filled.PlayCircle
        EventType.APP -> Icons.Filled.Apps
        EventType.ALERT -> Icons.Filled.Warning
    }
    val tint = when {
        e.type == EventType.ALERT -> MaterialTheme.colorScheme.tertiary
        e.blocked -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }
    val detail = listOfNotNull(
        if (e.blocked && e.type != EventType.ALERT) "Blocked" else null, e.detail.ifEmpty { null }, whenText(e.lastTime),
    ).joinToString(" · ")
    var menu by remember { mutableStateOf(false) }
    val canBlock = !e.blocked && (e.type == EventType.SITE && !SiteFilter.matchesAny(e.title, rules.blockedSites) ||
        e.type == EventType.VIDEO && e.detail.isNotEmpty() && !ChannelMatcher.isListed(e.detail, rules.blockedChannels))
    val canAllow = e.blocked && e.type == EventType.SITE && e.title !in rules.allowedSites
    Line(e.title, detail, icon, tint) {
        if (canBlock || canAllow) {
            IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "Options for ${e.title}") }
            DropdownMenu(menu, { menu = false }) {
                if (canAllow) DropdownMenuItem({ Text("Always allow this site") }, {
                    menu = false; change { it.copy(allowedSites = it.allowedSites + e.title, blockedSites = it.blockedSites - e.title) }
                }) else DropdownMenuItem({ Text(if (e.type == EventType.SITE) "Block this site" else "Block the channel ${e.detail}") }, {
                    menu = false
                    if (e.type == EventType.SITE) change { it.copy(blockedSites = it.blockedSites + e.title, allowedSites = it.allowedSites - e.title) }
                    else change { it.copy(blockedChannels = it.blockedChannels + e.detail) }
                })
            }
        }
    }
}

private fun whenText(time: Long): String {
    val at = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
    val clock = clockText(at.hour * 60 + at.minute)
    return when (at.toLocalDate()) {
        LocalDate.now() -> clock
        LocalDate.now().minusDays(1) -> "Yesterday $clock"
        else -> "${at.dayOfMonth} ${at.month.name.take(3).lowercase().replaceFirstChar(Char::uppercase)}, $clock"
    }
}

// --- YouTube ---

@Composable
private fun YouTubeTab(rules: Rules, events: List<ActivityEvent>, change: Change) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val allowMode = rules.channelMode == ChannelMode.ALLOW_LISTED_ONLY
    Panel {
        SwitchLine("Block YouTube completely", "The app and the website", rules.blockYoutube, Icons.Filled.Block, MaterialTheme.colorScheme.error) { on -> change { it.copy(blockYoutube = on) } }
        SwitchLine("Restricted Mode", "YouTube hides videos it considers mature, and all comments", rules.youtubeRestricted, Icons.Filled.Shield) { on -> change { it.copy(youtubeRestricted = on) } }
    }
    if (rules.blockYoutube) return@Column
    SectionTitle("Channels")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(!allowMode, { change { it.copy(channelMode = ChannelMode.BLOCK_LISTED) } }, { Text("Block some channels") })
        FilterChip(allowMode, { change { it.copy(channelMode = ChannelMode.ALLOW_LISTED_ONLY) } }, { Text("Allow only some") })
    }
    Hint(
        if (allowMode) "Only the channels in this list will play. Everything else stops. Best for young children."
        else "Videos from these channels stop as soon as they start.",
    )
    fun set(block: (List<String>) -> List<String>) = change {
        if (allowMode) it.copy(allowedChannels = block(it.allowedChannels)) else it.copy(blockedChannels = block(it.blockedChannels))
    }
    val list = if (allowMode) rules.allowedChannels else rules.blockedChannels
    Panel {
        AddField("Channel name or YouTube link", busy) { text ->
            busy = true; error = null
            scope.launch {
                withContext(Dispatchers.IO) { runCatching { ChannelLookup().find(text) } }
                    .onSuccess { name -> if (!ChannelMatcher.isListed(name, list)) set { it + name } }
                    .onFailure { error = it.message }
                busy = false
            }
            null
        }
        error?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.error) }
        list.forEach { name ->
            RemovableLine(name, if (allowMode) Icons.Filled.CheckCircle else Icons.Filled.Block, if (allowMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error) { set { it - name } }
        }
    }
    val watched = events.filter { it.type == EventType.VIDEO && it.detail.isNotBlank() && it.detail != "Opened a blocked channel" }
        .groupBy { it.detail }.entries.sortedByDescending { it.value.size }
        .filter { !ChannelMatcher.isListed(it.key, list) }.take(15)
    if (watched.isNotEmpty()) {
        SectionTitle("Channels watched lately")
        Panel {
            watched.forEach { (name, videos) ->
                Line(name, if (videos.size == 1) "1 video" else "${videos.size} videos", Icons.Filled.PlayCircle) {
                    OutlinedButton({ set { it + name } }) { Text(if (allowMode) "Allow" else "Block") }
                }
            }
        }
    }
}

// --- Websites ---

@Composable
private fun WebsitesTab(rules: Rules, change: Change) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Panel {
        SwitchLine("Block adult content", "In every browser and app", rules.adultFilter, Icons.Filled.Shield) { on -> change { it.copy(adultFilter = on) } }
        SwitchLine("SafeSearch", "Google, Bing and DuckDuckGo hide explicit results", rules.safeSearch, Icons.Filled.Search) { on -> change { it.copy(safeSearch = on) } }
    }
    SectionTitle("Block by type")
    Panel {
        SiteCategory.entries.forEach { c ->
            SwitchLine(c.label, c.hint, c in rules.blockedCategories) { on ->
                change { it.copy(blockedCategories = if (on) it.blockedCategories + c else it.blockedCategories - c) }
            }
        }
    }
    SectionTitle("Blocked sites")
    Panel {
        AddField("Site, like example.com") { text ->
            val site = SiteFilter.normalizeSite(text)
            if (site != null) change { it.copy(blockedSites = (it.blockedSites + site).distinct(), allowedSites = it.allowedSites - site) }
            if (site == null) "Type a site address, like example.com" else null
        }
        rules.blockedSites.forEach { site -> RemovableLine(site, Icons.Filled.Block, MaterialTheme.colorScheme.error) { change { it.copy(blockedSites = it.blockedSites - site) } } }
    }
    SectionTitle("Always allowed")
    Hint("Sites here open even if a filter above would block them.")
    Panel {
        AddField("Site, like example.com") { text ->
            val site = SiteFilter.normalizeSite(text)
            if (site != null) change { it.copy(allowedSites = (it.allowedSites + site).distinct(), blockedSites = it.blockedSites - site) }
            if (site == null) "Type a site address, like example.com" else null
        }
        rules.allowedSites.forEach { site -> RemovableLine(site, Icons.Filled.CheckCircle, MaterialTheme.colorScheme.primary) { change { it.copy(allowedSites = it.allowedSites - site) } } }
    }
}

// --- Apps ---

@Composable
private fun AppsTab(repo: ParentRepository, child: Child, change: Change) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    var apps by remember { mutableStateOf<List<InstalledApp>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(child.reachable) {
        runCatching { repo.apps(child.id) }.onSuccess { apps = it; failed = false }.onFailure { failed = true }
    }
    // While the device is away, blocked apps can still be reviewed and allowed again.
    val known = apps ?: child.rules.blockedApps.map { InstalledApp(it.key, it.value) }
    if (apps == null) Hint(if (failed) "This device can't be reached now, so only blocked apps are shown." else "Loading apps")
    if (known.size > 12) OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), label = { Text("Search apps") }, singleLine = true)
    val shown = known.filter { search.isBlank() || search.trim() in it.label || it.label.contains(search.trim(), true) }
        .sortedBy { it.packageName !in child.rules.blockedApps }
    if (shown.isNotEmpty()) Panel {
        shown.forEach { app ->
            val allowed = app.packageName !in child.rules.blockedApps
            SwitchLine(app.label, if (allowed) "Allowed" else "Blocked", allowed) { on ->
                change { it.copy(blockedApps = if (on) it.blockedApps - app.packageName else it.blockedApps + (app.packageName to app.label)) }
            }
        }
    }
}

// --- Time ---

@Composable
private fun TimeTab(child: Child, change: Change) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    val rules = child.rules
    val bed = rules.bedtime
    var pick by remember { mutableStateOf<Boolean?>(null) }
    Panel {
        SwitchLine("Bedtime", "Internet and apps are off. Calls still work.", bed.enabled, Icons.Filled.Bedtime) { on -> change { it.copy(bedtime = it.bedtime.copy(enabled = on)) } }
        if (bed.enabled) {
            Line("Starts", onClick = { pick = true }) { Text(clockText(bed.startMinute), style = MaterialTheme.typography.titleMedium) }
            Line("Ends", onClick = { pick = false }) { Text(clockText(bed.endMinute), style = MaterialTheme.typography.titleMedium) }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").forEachIndexed { i, name ->
                    val day = i + 1
                    FilterChip(day in bed.days, {
                        change { r -> r.copy(bedtime = r.bedtime.copy(days = if (day in r.bedtime.days) r.bedtime.days - day else r.bedtime.days + day)) }
                    }, { Text(name) })
                }
            }
        }
    }
    val limited = rules.dailyLimitMinutes > 0
    Panel {
        SwitchLine("Daily limit", "When it is used up, internet and apps turn off until midnight", limited, Icons.Filled.HourglassBottom) { on ->
            change { it.copy(dailyLimitMinutes = if (on) 120 else 0) }
        }
        if (limited) {
            Line("Every day", minutesText(rules.dailyLimitMinutes)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton({ change { it.copy(dailyLimitMinutes = (it.dailyLimitMinutes - 15).coerceAtLeast(15)) } }) { Text("−15") }
                    FilledTonalButton({ change { it.copy(dailyLimitMinutes = (it.dailyLimitMinutes + 15).coerceAtMost(24 * 60)) } }) { Text("+15") }
                }
            }
            val today = LocalDate.now().toString()
            val bonus = if (rules.bonusDate == today) rules.bonusMinutes else 0
            val used = child.status?.screenMinutesToday ?: 0
            Line("Today", "${minutesText(used)} used of ${minutesText(rules.dailyLimitMinutes + bonus)}") {
                FilledTonalButton({
                    change { it.copy(bonusDate = today, bonusMinutes = (if (it.bonusDate == today) it.bonusMinutes else 0) + 30) }
                }) { Text("Give 30 more") }
            }
        }
    }
    pick?.let { isStart ->
        TimeDialog(if (isStart) bed.startMinute else bed.endMinute, { pick = null }) { minute ->
            pick = null
            change { it.copy(bedtime = if (isStart) it.bedtime.copy(startMinute = minute) else it.bedtime.copy(endMinute = minute)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(initial: Int, onClose: () -> Unit, onPick: (Int) -> Unit) {
    val time = rememberTimePickerState(initial / 60, initial % 60, false)
    AlertDialog(
        onClose, text = { TimePicker(time) },
        confirmButton = { TextButton({ onPick(time.hour * 60 + time.minute) }) { Text("Set time") } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}
