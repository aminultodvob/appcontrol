package com.appcontrol.family.core

import java.text.Normalizer

/** Decides whether a YouTube channel may play, from what the player or the screen reports. */
object ChannelMatcher {
    /** "Kids  Diana Show ✓" and "@kidsDIANAshow" should both match "Kids Diana Show". */
    fun normalize(name: String): String =
        Normalizer.normalize(name, Normalizer.Form.NFKC).lowercase()
            .removeSuffix(" - topic")
            .filter { it.isLetterOrDigit() || isCombining(it) }

    // Vowel signs carry meaning in Bangla, Hindi, Arabic and other scripts, so they must be kept.
    private fun isCombining(c: Char): Boolean = when (Character.getType(c).toByte()) {
        Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK -> true
        else -> false
    }

    fun isListed(channel: String, list: List<String>): Boolean {
        val n = normalize(channel)
        return n.isNotEmpty() && list.any { normalize(it) == n }
    }

    /** Whether a video by [channel] must be stopped. An unknown channel passes in block mode only. */
    fun mustBlock(channel: String, rules: Rules): Boolean = when {
        rules.blockYoutube -> true
        rules.channelMode == ChannelMode.BLOCK_LISTED -> isListed(channel, rules.blockedChannels)
        else -> channel.isNotBlank() && !isListed(channel, rules.allowedChannels)
    }

    private val SUBSCRIBE = Regex("^(?:un)?subscribed? (?:to|from) (.+?)\\.?$", RegexOption.IGNORE_CASE)

    /**
     * Looks for a blocked channel among the texts of a YouTube page. Only a text that is exactly the
     * channel name, its handle, or its subscribe button counts: a home feed tile that merely mentions
     * the channel is one long sentence and must not close the app.
     */
    fun blockedOnScreen(texts: Collection<String>, rules: Rules): String? {
        if (rules.channelMode != ChannelMode.BLOCK_LISTED || rules.blockedChannels.isEmpty()) return null
        return texts.firstNotNullOfOrNull { raw ->
            val text = raw.trim()
            if (text.length > 120) return@firstNotNullOfOrNull null
            val candidate = SUBSCRIBE.find(text)?.groupValues?.get(1) ?: text
            rules.blockedChannels.firstOrNull { normalize(it).isNotEmpty() && normalize(it) == normalize(candidate) }
        }
    }
}
