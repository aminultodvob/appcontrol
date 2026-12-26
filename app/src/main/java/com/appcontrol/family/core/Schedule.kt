package com.appcontrol.family.core

import java.time.LocalDateTime

object Schedule {
    fun inBedtime(b: Bedtime, now: LocalDateTime): Boolean {
        if (!b.enabled || b.startMinute == b.endMinute) return false
        val minute = now.hour * 60 + now.minute
        val today = now.dayOfWeek.value
        val yesterday = if (today == 1) 7 else today - 1
        return if (b.startMinute < b.endMinute) {
            today in b.days && minute in b.startMinute until b.endMinute
        } else {
            (today in b.days && minute >= b.startMinute) || (yesterday in b.days && minute < b.endMinute)
        }
    }

    /** Minutes allowed today, or null when there is no limit. */
    fun allowanceToday(r: Rules, now: LocalDateTime): Int? {
        if (r.dailyLimitMinutes <= 0) return null
        val bonus = if (r.bonusDate == now.toLocalDate().toString()) r.bonusMinutes else 0
        return r.dailyLimitMinutes + bonus
    }

    fun lockReason(r: Rules, now: LocalDateTime, usedMinutes: Int): LockReason {
        if (inBedtime(r.bedtime, now)) return LockReason.BEDTIME
        val allowance = allowanceToday(r, now)
        if (allowance != null && usedMinutes >= allowance) return LockReason.DAILY_LIMIT
        return if (r.internetPaused) LockReason.PAUSED else LockReason.NONE
    }
}

/** Adds up foreground time per app from raw "came to front" / "left front" events. */
class UsageCounter(private val dayStart: Long) {
    private val openSince = HashMap<String, Long>()
    private val totals = HashMap<String, Long>()

    fun foreground(pkg: String, time: Long) { openSince.putIfAbsent(pkg, time.coerceAtLeast(dayStart)) }

    fun background(pkg: String, time: Long) {
        // Leaving the front without having come to it means the app was open since before midnight.
        val start = openSince.remove(pkg) ?: if (pkg in totals) return else dayStart
        totals.merge(pkg, (time - start).coerceAtLeast(0), Long::plus)
    }

    fun screenOff(time: Long) { openSince.keys.toList().forEach { background(it, time) } }

    fun result(now: Long): Map<String, Long> {
        val copy = HashMap(totals)
        openSince.forEach { (pkg, start) -> copy.merge(pkg, (now - start).coerceAtLeast(0), Long::plus) }
        return copy
    }
}
