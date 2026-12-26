package com.appcontrol.family.parent

import com.appcontrol.family.core.AppJson
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Turns whatever a parent pastes or shares from YouTube into the channel's display name. */
class ChannelLookup(private val fetch: (HttpUrl) -> String = ::download) {

    /** Accepts a channel name, an @handle, a channel link or a video link. */
    fun find(input: String): String {
        val text = input.trim()
        val url = findUrl(text)
        return when {
            url != null -> fromUrl(url)
            text.startsWith("@") && ' ' !in text ->
                runCatching { fromUrl("https://www.youtube.com/$text".toHttpUrl()) }.getOrDefault(text)
            else -> text
        }.trim()
    }

    private fun fromUrl(url: HttpUrl): String {
        val first = url.pathSegments.firstOrNull().orEmpty()
        val isVideo = url.host == "youtu.be" || first in setOf("watch", "shorts", "live", "embed")
        if (isVideo) {
            val oembed = "https://www.youtube.com/oembed".toHttpUrl().newBuilder()
                .addQueryParameter("url", url.toString()).addQueryParameter("format", "json").build()
            val name = runCatching {
                AppJson.parseToJsonElement(fetch(oembed)).jsonObject["author_name"]?.jsonPrimitive?.content
            }.getOrNull()
            return name ?: throw IOException("Couldn't find the channel of that video. Type the channel's name instead.")
        }
        if (first.startsWith("@") || first in setOf("channel", "c", "user")) {
            val title = runCatching { fetch(url) }.getOrNull()?.let(::pageTitle)
            return title ?: if (first.startsWith("@")) first
            else throw IOException("Couldn't open that channel link. Type the channel's name instead.")
        }
        throw IOException("That isn't a YouTube channel or video link.")
    }

    companion object {
        fun findUrl(text: String): HttpUrl? {
            val raw = Regex("(https?://)?([a-z]+\\.)?(youtube\\.com|youtu\\.be)/\\S+", RegexOption.IGNORE_CASE).find(text)?.value
                ?: return null
            return (if ("://" in raw) raw else "https://$raw").toHttpUrlOrNull()
        }

        fun pageTitle(html: String): String? =
            Regex("<meta property=\"og:title\" content=\"([^\"]+)\"").find(html)?.groupValues?.get(1)
                ?.replace("&quot;", "\"")?.replace("&#39;", "'")?.replace("&lt;", "<")?.replace("&gt;", ">")
                ?.replace("&amp;", "&")

        private val http = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build()

        private fun download(url: HttpUrl): String {
            val request = Request.Builder().url(url)
                .header("Accept-Language", "en")
                .header("Cookie", "SOCS=CAI") // skips the cookie question page shown in some countries
                .build()
            http.newCall(request).execute().use {
                if (!it.isSuccessful) throw IOException("YouTube answered ${it.code}")
                return it.body!!.string()
            }
        }
    }
}
