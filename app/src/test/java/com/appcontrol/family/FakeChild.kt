package com.appcontrol.family
import com.appcontrol.family.child.RpcServer
import com.appcontrol.family.core.*
object FakeChild { @JvmStatic fun main(a: Array<String>) {
    var rules = Rules(blockedChannels = listOf("Loud Pranks TV")); val ch = SecureChannel(SecureChannel.deriveKey("ABCDEFGHJKMN", "kid1")); val now = System.currentTimeMillis()
    val ev = listOf(
        Triple(EventType.SITE, "khanacademy.org" to "", false), Triple(EventType.VIDEO, "How volcanoes work" to "SciShow Kids", false), Triple(EventType.SITE, "roblox.com" to "", false),
        Triple(EventType.VIDEO, "100 pranks in one day" to "Loud Pranks TV", true), Triple(EventType.VIDEO, "Peppa goes camping" to "Peppa Pig - Official Channel", false), Triple(EventType.SITE, "bet365.com" to "Gambling", true),
        Triple(EventType.ALERT, "Tried to change AppControl's settings" to "Stopped", true), Triple(EventType.VIDEO, "Counting to 100" to "SciShow Kids", false)).mapIndexed { i, (t, x, b) -> ActivityEvent(i + 1L, i + 1L, now, now - (8 - i) * 600_000L, t, x.first, x.second, b) }
    RpcServer("kid1", { "Rafi's tablet" }, { ch }) { r -> r.rules?.let { rules = it }
        RpcResponse(true, rules = rules, events = if (r.op == RpcOp.EVENTS) ev.filter { it.rev > r.sinceRev } else emptyList(),
            apps = listOf("YouTube", "Chrome", "Roblox", "Free Fire", "Calculator").map { InstalledApp("x." + it.filter(Char::isLetter), it) },
            status = ChildStatus("kid1", "Rafi's tablet", "Samsung SM-T505", false, "1.0", now, if (a.isNotEmpty()) listOf(Protection.VIDEO_WATCH) else emptyList(), if (rules.internetPaused) LockReason.PAUSED else LockReason.NONE, "YouTube", "Counting to 100 · SciShow Kids", 96,
                listOf(AppUsage("a", "YouTube", 52), AppUsage("b", "Roblox", 31), AppUsage("c", "Chrome", 13)), 8)) }.start()
    println("child up"); Thread.sleep(7_200_000) } }
