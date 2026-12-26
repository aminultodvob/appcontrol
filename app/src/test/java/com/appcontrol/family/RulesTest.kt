package com.appcontrol.family

import com.appcontrol.family.core.*
import com.appcontrol.family.parent.ChannelLookup
import com.appcontrol.family.parent.SyncWorker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class RulesTest {
    private fun blocked(host: String, r: Rules = Rules()) = SiteFilter.decide(host, r) is SiteDecision.Block

    @Test fun adultFilterCatchesSitesButNotLookalikes() {
        listOf("pornhub.com", "www.xvideos.com", "cdn.xnxx.com", "something.xxx", "free-porn-videos.net", "sex.com", "best-sex.org")
            .forEach { assertTrue(it, blocked(it)) }
        listOf("essex.ac.uk", "sussex.gov.uk", "popcorn.com", "wikipedia.org", "google.com", "prothomalo.com", "khanacademy.org", "middlesex.edu")
            .forEach { assertFalse(it, blocked(it)) }
        assertFalse(blocked("pornhub.com", Rules(adultFilter = false)))
    }

    @Test fun parentChoicesWinOverFilters() {
        assertTrue(blocked("m.facebook.com", Rules(blockedCategories = setOf(SiteCategory.SOCIAL))))
        assertFalse(blocked("m.facebook.com", Rules(blockedCategories = setOf(SiteCategory.SOCIAL), allowedSites = listOf("facebook.com"))))
        assertFalse(blocked("notfacebook.com", Rules(blockedCategories = setOf(SiteCategory.SOCIAL))))
        assertTrue(blocked("dns.google"))
        assertTrue(blocked("rr3---sn.googlevideo.com", Rules(blockYoutube = true)))
    }

    @Test fun cleansTypedSites() {
        assertEquals("example.com", SiteFilter.normalizeSite(" https://www.Example.com/page?q=1 "))
        assertEquals("a.example.co.uk", SiteFilter.normalizeSite("a.example.co.uk:8080"))
        listOf("", "hello", "192.168.0.1", "bad domain.com", "x..com").forEach { assertNull(it, SiteFilter.normalizeSite(it)) }
    }

    @Test fun channelNamesMatchLoosely() {
        val rules = Rules(blockedChannels = listOf("Kids Diana Show", "মজার টিভি"))
        listOf("Kids Diana Show", "kids diana show ", "@KidsDianaShow", "Kids Diana Show - Topic").forEach { assertTrue(it, ChannelMatcher.mustBlock(it, rules)) }
        assertTrue(ChannelMatcher.mustBlock("মজার টিভি", rules))
        assertFalse(ChannelMatcher.mustBlock("মজর টভ", rules)) // vowel signs matter
        assertFalse(ChannelMatcher.mustBlock("Diana", rules))
        assertFalse(ChannelMatcher.mustBlock("", rules))
        val allow = Rules(channelMode = ChannelMode.ALLOW_LISTED_ONLY, allowedChannels = listOf("Peppa Pig"))
        assertFalse(ChannelMatcher.mustBlock("Peppa Pig", allow)); assertTrue(ChannelMatcher.mustBlock("Other", allow))
        assertFalse(ChannelMatcher.mustBlock("", allow))
    }

    @Test fun screenScanIgnoresFeedTiles() {
        val rules = Rules(blockedChannels = listOf("MrBeast"))
        assertNull(ChannelMatcher.blockedOnScreen(listOf("I built a city - 12 minutes - Go to channel - MrBeast - 90M views - play video"), rules))
        assertEquals("MrBeast", ChannelMatcher.blockedOnScreen(listOf("Home", "Subscribe to MrBeast."), rules))
        assertEquals("MrBeast", ChannelMatcher.blockedOnScreen(listOf("@mrbeast"), rules))
        assertEquals("MrBeast", ChannelMatcher.blockedOnScreen(listOf("Unsubscribe from MrBeast"), rules))
    }

    @Test fun bedtimeRunsPastMidnight() {
        val b = Bedtime(true, 21 * 60, 7 * 60, setOf(5)) // Friday night
        fun at(day: Int, h: Int, m: Int = 0) = Schedule.inBedtime(b, LocalDateTime.of(2026, 1, day, h, m)) // 2 Jan 2026 is a Friday
        assertFalse(at(2, 20, 59)); assertTrue(at(2, 21)); assertTrue(at(3, 6, 59)); assertFalse(at(3, 7)); assertFalse(at(3, 22)); assertFalse(at(2, 3))
    }

    @Test fun dailyLimitAndBonus() {
        val now = LocalDateTime.of(2026, 1, 2, 12, 0)
        val r = Rules(dailyLimitMinutes = 60)
        assertEquals(LockReason.NONE, Schedule.lockReason(r, now, 59))
        assertEquals(LockReason.DAILY_LIMIT, Schedule.lockReason(r, now, 60))
        assertEquals(LockReason.NONE, Schedule.lockReason(r.copy(bonusDate = "2026-01-02", bonusMinutes = 30), now, 60))
        assertEquals(LockReason.DAILY_LIMIT, Schedule.lockReason(r.copy(bonusDate = "2026-01-01", bonusMinutes = 30), now, 60))
        assertEquals(LockReason.PAUSED, Schedule.lockReason(Rules(internetPaused = true), now, 0))
    }

    @Test fun usageCountsAcrossMidnightAndScreenOff() {
        val c = UsageCounter(1000)
        c.background("old", 1500)              // open since before midnight
        c.foreground("a", 2000); c.foreground("a", 2500); c.screenOff(3000); c.background("a", 9000)
        c.foreground("b", 4000)
        assertEquals(mapOf("old" to 500L, "a" to 1000L, "b" to 1000L), c.result(5000))
    }

    @Test fun findsChannelsFromLinks() {
        val lookup = ChannelLookup { url ->
            if (url.encodedPath == "/oembed") """{"title":"x","author_name":"Tom & Jerry"}"""
            else """<html><meta property="og:title" content="Tom &amp; Jerry">"""
        }
        listOf("https://youtu.be/abc?si=1", "Watch this https://www.youtube.com/watch?v=abc", "youtube.com/shorts/abc", "https://www.youtube.com/@tom", "@tom")
            .forEach { assertEquals(it, "Tom & Jerry", lookup.find(it)) }
        assertEquals("Peppa Pig", lookup.find(" Peppa Pig "))
        assertEquals("@tom", ChannelLookup { error("offline") }.find("@tom"))
    }

    @Test fun alertSummaryIsShort() {
        fun e(t: EventType, title: String, blocked: Boolean) = ActivityEvent(1, 1, 0, 0, t, title, "", blocked)
        assertNull(SyncWorker.summary(listOf(e(EventType.SITE, "a.com", false))))
        assertEquals("Filter off\nBlocked: a, b, c and 1 more", SyncWorker.summary(listOf(e(EventType.ALERT, "Filter off", false)) + listOf("a", "b", "c", "d", "a").map { e(EventType.SITE, it, true) }))
    }

    @Test fun rulesSurviveUnknownFields() {
        val r = AppJson.decodeFromString(Rules.serializer(), """{"blockYoutube":true,"fromTheFuture":1}""")
        assertTrue(r.blockYoutube && r.adultFilter)
    }
}
