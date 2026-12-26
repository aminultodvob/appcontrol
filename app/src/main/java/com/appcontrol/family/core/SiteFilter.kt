package com.appcontrol.family.core

import kotlinx.serialization.Serializable

@Serializable
enum class SiteCategory(val label: String, val hint: String, val domains: List<String>) {
    SOCIAL(
        "Social media", "Facebook, Instagram, Snapchat, X",
        listOf(
            "facebook.com", "facebook.net", "fbcdn.net", "fb.com", "messenger.com", "instagram.com",
            "cdninstagram.com", "threads.net", "threads.com", "snapchat.com", "sc-cdn.net", "snap.com",
            "twitter.com", "x.com", "twimg.com", "t.co", "reddit.com", "redd.it", "redditmedia.com",
            "redditstatic.com", "pinterest.com", "pinimg.com", "tumblr.com", "vk.com", "likee.video",
            "bsky.app", "mastodon.social",
        ),
    ),
    SHORT_VIDEO(
        "TikTok and short video", "TikTok, CapCut, Kwai",
        listOf(
            "tiktok.com", "tiktokv.com", "tiktokcdn.com", "tiktokcdn-us.com", "ttwstatic.com",
            "byteoversea.com", "ibyteimg.com", "ibytedtos.com", "musical.ly", "muscdn.com", "capcut.com",
            "kwai.com", "kwai.net", "snackvideo.com", "triller.co",
        ),
    ),
    CHAT(
        "Chat with strangers", "Discord, Omegle, Telegram",
        listOf(
            "discord.com", "discord.gg", "discordapp.com", "discordapp.net", "discord.media", "omegle.com",
            "ome.tv", "chatroulette.com", "emeraldchat.com", "monkey.app", "telegram.org", "t.me",
            "telegram.me", "telegram.dog", "kik.com", "yubo.live", "azarlive.com", "bigo.tv", "imo.im",
        ),
    ),
    GAMES(
        "Online games", "Roblox, Free Fire, PUBG, Steam",
        listOf(
            "roblox.com", "rbxcdn.com", "rbx.com", "ff.garena.com", "garena.com", "freefiremobile.com",
            "pubgmobile.com", "igamecj.com", "proximabeta.com", "mobilelegends.com", "epicgames.com",
            "epicgames.dev", "fortnite.com", "steampowered.com", "steamcommunity.com", "steamstatic.com",
            "minecraft.net", "supercell.com", "clashroyaleapp.com", "brawlstarsgame.com", "poki.com",
            "crazygames.com", "miniclip.com", "friv.com", "y8.com", "ea.com", "callofduty.com",
        ),
    ),
    STREAMING(
        "Movies and streaming", "Netflix, Prime Video, Twitch",
        listOf(
            "netflix.com", "nflxvideo.net", "nflximg.net", "nflxext.com", "nflxso.net", "primevideo.com",
            "aiv-cdn.net", "disneyplus.com", "hotstar.com", "hoichoi.tv", "chorki.com", "bongobd.com",
            "twitch.tv", "ttvnw.net", "dailymotion.com", "dmcdn.net", "vimeo.com", "hulu.com", "max.com",
            "crunchyroll.com", "mxplayer.in", "zee5.com", "sonyliv.com",
        ),
    ),
    GAMBLING(
        "Gambling", "Betting and casino sites",
        listOf(
            "bet365.com", "1xbet.com", "1xbet.mobi", "melbet.com", "mostbet.com", "betway.com",
            "betwinner.com", "22bet.com", "parimatch.com", "stake.com", "dafabet.com", "linebet.com",
            "megapari.com", "krikya.com", "jeetbuzz.com", "baji.live", "crickex.com", "babu88.com",
            "betfair.com", "pokerstars.com", "888casino.com", "casumo.com", "roobet.com", "williamhill.com",
        ),
    ),
    DATING(
        "Dating", "Tinder, Badoo, Bumble",
        listOf(
            "tinder.com", "gotinder.com", "tindersparks.com", "badoo.com", "bumble.com", "tantanapp.com",
            "okcupid.com", "pof.com", "hinge.co", "grindr.com", "match.com", "happn.com", "mocospace.com",
            "ashleymadison.com", "adultfriendfinder.com",
        ),
    ),
}

sealed interface SiteDecision {
    /** Let the query through. [unfiltered] skips the family DNS service for sites the parent approved. */
    data class Allow(val unfiltered: Boolean = false) : SiteDecision

    data class Block(val reason: String) : SiteDecision

    /** Answer with the addresses of [target] instead. */
    data class Alias(val target: String) : SiteDecision
}

object SiteFilter {
    const val REASON_ADULT = "Adult content"
    const val REASON_YOUTUBE = "YouTube is blocked"
    const val REASON_SITE = "Blocked by you"
    const val REASON_BYPASS = "Filter bypass"

    private val YOUTUBE = listOf(
        "youtube.com", "youtu.be", "youtube-nocookie.com", "youtubei.googleapis.com",
        "youtube.googleapis.com", "ytimg.com", "googlevideo.com", "youtubekids.com",
    )

    /** Hosts Google documents for enforcing Restricted Mode through DNS. */
    private val YOUTUBE_RESTRICTABLE = setOf(
        "www.youtube.com", "m.youtube.com", "youtubei.googleapis.com", "youtube.googleapis.com",
        "www.youtube-nocookie.com",
    )

    /** Encrypted DNS services. Browsers fall back to the normal resolver when these are missing. */
    private val BYPASS = listOf(
        "use-application-dns.net", "dns.google", "dns.google.com", "cloudflare-dns.com", "one.one.one.one",
        "dns.quad9.net", "dns9.quad9.net", "dns.adguard.com", "dns.adguard-dns.com", "doh.opendns.com",
        "dns.nextdns.io", "doh.cleanbrowsing.org", "dns.mullvad.net", "doh.mullvad.net", "dns.controld.com",
        "freedns.controld.com", "doh.dns.sb", "dns.alidns.com", "doh.pub", "dns0.eu", "doh.libredns.gr",
    )

    private val ADULT_SITES = listOf(
        "pornhub.com", "phncdn.com", "xvideos.com", "xnxx.com", "xhamster.com", "redtube.com", "youporn.com",
        "spankbang.com", "eporner.com", "tube8.com", "beeg.com", "brazzers.com", "onlyfans.com", "fansly.com",
        "chaturbate.com", "stripchat.com", "livejasmin.com", "bongacams.com", "cam4.com", "myfreecams.com",
        "rule34.xxx", "nhentai.net", "e-hentai.org", "motherless.com", "erome.com", "literotica.com",
        "fapello.com", "coomer.su", "hqporner.com", "missav.com", "javhd.com", "desixnxx.net",
    )
    private val ADULT_TLDS = setOf("xxx", "porn", "sex", "adult", "sexy", "cam")
    private val ADULT_WORDS = listOf("porn", "xvideo", "xnxx", "xhamster", "hentai", "sexcam", "camgirl", "milf")
    private val ADULT_LABELS = setOf("xxx", "sex", "nude", "nudes", "nsfw", "escort", "escorts")

    private val GOOGLE_SEARCH = Regex("www\\.google\\.(com|cat|[a-z]{2}|co\\.[a-z]{2}|com\\.[a-z]{2})")

    fun decide(host: String, rules: Rules): SiteDecision {
        val name = host.trimEnd('.').lowercase()
        if (matchesAny(name, rules.blockedSites)) return SiteDecision.Block(REASON_SITE)
        if (matchesAny(name, rules.allowedSites)) return SiteDecision.Allow(unfiltered = true)
        if (matchesAny(name, BYPASS)) return SiteDecision.Block(REASON_BYPASS)
        if (rules.blockYoutube && matchesAny(name, YOUTUBE)) return SiteDecision.Block(REASON_YOUTUBE)
        rules.blockedCategories.firstOrNull { matchesAny(name, it.domains) }
            ?.let { return SiteDecision.Block(it.label) }
        if (rules.adultFilter && isAdult(name)) return SiteDecision.Block(REASON_ADULT)
        if (rules.youtubeRestricted && name in YOUTUBE_RESTRICTABLE) return SiteDecision.Alias("restrict.youtube.com")
        if (rules.safeSearch) safeSearchTarget(name)?.let { return SiteDecision.Alias(it) }
        return SiteDecision.Allow()
    }

    fun isAdult(name: String): Boolean {
        if (matchesAny(name, ADULT_SITES)) return true
        val labels = name.split('.')
        if (labels.size > 1 && labels.last() in ADULT_TLDS) return true
        if (labels.dropLast(1).any { label -> label.split('-').any { it in ADULT_LABELS } }) return true
        return ADULT_WORDS.any { it in name }
    }

    private fun safeSearchTarget(name: String): String? = when {
        GOOGLE_SEARCH.matches(name) -> "forcesafesearch.google.com"
        name == "www.bing.com" || name == "bing.com" -> "strict.bing.com"
        name == "duckduckgo.com" || name == "www.duckduckgo.com" -> "safe.duckduckgo.com"
        else -> null
    }

    /** True when [name] is one of [domains] or a subdomain of one. */
    fun matchesAny(name: String, domains: Collection<String>): Boolean =
        domains.any { name == it || (name.length > it.length && name.endsWith(it) && name[name.length - it.length - 1] == '.') }

    /**
     * Turns what a parent types or pastes ("https://www.Example.com/page") into "example.com".
     * Returns null when it is not a usable domain.
     */
    fun normalizeSite(input: String): String? {
        val host = input.trim().lowercase()
            .substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
            .substringAfterLast('@').substringBefore(':').trim('.').removePrefix("*.").removePrefix("www.")
        val valid = Regex("([a-z0-9_]([a-z0-9_-]{0,61}[a-z0-9_])?\\.)+[a-z0-9-]{2,63}")
        if (host.length > 253 || !valid.matches(host)) return null
        if (host.all { it.isDigit() || it == '.' }) return null
        return host
    }

    /** Lookups that phones make on their own; showing them would bury what the child actually opened. */
    private val NOISE = listOf(
        "googleapis.com", "gstatic.com", "gvt1.com", "gvt2.com", "gvt3.com", "ggpht.com", "googleusercontent.com",
        "google-analytics.com", "googletagmanager.com", "googletagservices.com", "googlesyndication.com",
        "doubleclick.net", "googleadservices.com", "app-measurement.com", "crashlytics.com", "firebaseio.com",
        "ytimg.com", "googlevideo.com", "akamai.net", "akamaiedge.net", "akamaihd.net", "akadns.net",
        "edgekey.net", "edgesuite.net", "cloudfront.net", "amazonaws.com", "fastly.net", "cloudflare.com",
        "cloudflare.net", "azureedge.net", "msftconnecttest.com", "samsungcloud.com", "samsungcloudcdn.com",
        "samsungqbe.com", "samsungdm.com", "samsungapps.com", "xiaomi.com", "xiaomi.net", "miui.com",
        "heytapmobile.com", "heytapdl.com", "vivoglobal.com", "hicloud.com", "ntp.org", "appsflyer.com",
        "appsflyersdk.com", "adjust.com", "branch.io", "unity3d.com", "applovin.com", "applvn.com",
        "scorecardresearch.com", "sentry.io", "fbcdn.net", "facebook.net", "cdninstagram.com", "twimg.com",
        "in-addr.arpa", "ip6.arpa", "local", "lan", "testcategory.com",
    )

    fun isNoise(name: String): Boolean = '.' !in name || matchesAny(name, NOISE) ||
        name.startsWith("connectivitycheck.") || name.startsWith("time.") || name.startsWith("mtalk.") ||
        name.startsWith("clients") && name.endsWith(".google.com") || name == "play.google.com" ||
        name.startsWith("android.") && name.endsWith(".google.com")

    /** Names only the home router can answer. */
    fun isLocalName(name: String): Boolean = '.' !in name || name.endsWith(".lan") || name.endsWith(".local") ||
        name.endsWith(".home") || name == "tplinkwifi.net" || name == "tplinklogin.net" || name == "tplinkdeco.net" ||
        name.endsWith(".in-addr.arpa")
}
