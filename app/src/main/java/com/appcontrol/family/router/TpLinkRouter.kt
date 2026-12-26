package com.appcontrol.family.router

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class RouterDevice(
    val mac: String,
    val name: String,
    val ip: String,
    val connection: String,
    val online: Boolean,
    val blocked: Boolean,
)

data class RouterDns(val primary: String, val secondary: String)

/** A problem worth showing to the parent as it is. */
open class RouterException(message: String) : IOException(message)

/** The router was reached, but it does not speak the protocol this app can automate. */
class UnsupportedRouterException :
    RouterException("This router model can't be controlled automatically. Use its own page instead.")

class RouterLoginException(message: String) : RouterException(message)

/**
 * Controls TP-Link Archer routers through the same local web interface their own admin page uses.
 * Calls block, so run them off the main thread. The router allows one admin session at a time, so
 * always finish with [logout].
 */
class TpLinkRouter(
    address: String,
    private val password: String,
    private val username: String = "admin",
) {
    private val base = normalizeAddress(address)
    private val http = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    private var envelope = Envelope.CLASSIC
    private var session: RouterSession? = null
    private var stok = ""
    private var cookie = ""

    fun login() {
        val passwordKey = keyFrom(readLoginForm("keys"), "password") ?: throw UnsupportedRouterException()
        val auth = runCatching { readLoginForm("auth") }.getOrNull()
        val signKey = auth?.let { keyFrom(it, "key") }
        val seq = auth?.get("seq")?.text()?.toLongOrNull()

        // Wrong attempts count towards a lockout, so pick the most likely scheme from what the
        // router shows before login and try another one only if the reply was unreadable.
        val order = when {
            signKey == null || seq == null -> listOf(Envelope.PLAIN)
            isCertified() -> listOf(Envelope.SHA256, Envelope.CLASSIC)
            passwordKey.bytes >= 256 -> listOf(Envelope.PLAIN, Envelope.SHA256)
            else -> listOf(Envelope.CLASSIC, Envelope.SHA256)
        }
        var last: RouterException = UnsupportedRouterException()
        for (candidate in order) {
            try {
                tryLogin(candidate, passwordKey, signKey, seq ?: 0)
                return
            } catch (e: RouterLoginException) {
                throw e
            } catch (e: RouterException) {
                last = e
            }
        }
        throw last
    }

    private fun tryLogin(kind: Envelope, passwordKey: RouterKey, signKey: RouterKey?, seq: Long) {
        val s = RouterSession(kind, username, password, signKey, seq)
        val confirm = if (kind == Envelope.PLAIN) "" else "&confirm=true"
        val body = "operation=login&password=${passwordKey.encryptPkcs1(password)}$confirm"
        val request = Request.Builder().url("$base/cgi-bin/luci/;stok=/login?form=login")
            .header("Referer", "$base/webpages/index.html")
            .post(s.wrap(body, isLogin = true).toRequestBody(FORM)).build()
        http.newCall(request).execute().use { response ->
            val outer = parseObject(response.body?.string().orEmpty()) ?: throw UnsupportedRouterException()
            val answer = decode(s, outer) ?: outer
            val data = answer["data"] as? JsonObject
            val token = data?.get("stok")?.text()
            if (!answer.isSuccess() || token.isNullOrEmpty()) {
                val code = answer["errorcode"]?.text() ?: data?.get("errorcode")?.text()
                throw loginError(code, data)
            }
            stok = token
            cookie = response.headers("Set-Cookie").firstNotNullOfOrNull {
                Regex("sysauth=([^;]+)").find(it)?.groupValues?.get(1)
            }.orEmpty()
            session = s
            envelope = kind
        }
    }

    private fun loginError(code: String?, data: JsonObject?): RouterException {
        val left = data?.get("attemptsAllowed")?.text()
        return when {
            code == null || code == "no such callback" -> UnsupportedRouterException()
            code == "login failed" || code.contains("password") || left != null -> RouterLoginException(
                "The router did not accept this password." +
                    (left?.let { " $it more tries before it locks for a while." } ?: ""),
            )
            code == "exceeded max attempts" ->
                RouterLoginException("Too many wrong passwords. The router is locked for a while; try again later.")
            code == "user conflict" ->
                RouterLoginException("Someone else is signed in to the router. Sign out there and try again.")
            else -> RouterLoginException("The router refused to sign in ($code).")
        }
    }

    fun logout() {
        if (session == null) return
        runCatching { call("admin/system?form=logout", "write") }
        session = null
    }

    fun model(): String = runCatching {
        (call("admin/firmware?form=upgrade", "read") as? JsonObject)?.get("model")?.text()
    }.getOrNull().orEmpty()

    /** Connected devices plus blocked ones that are currently offline. */
    fun devices(): List<RouterDevice> {
        val status = call("admin/status?form=all", "read") as? JsonObject
            ?: throw RouterException("The router sent an unexpected device list.")
        val blocked = blockedRows().mapNotNull { row -> formatMac(row["mac"]?.text())?.let { it to row } }.toMap()
        val found = LinkedHashMap<String, RouterDevice>()

        fun add(mac: String?, name: String?, ip: String?, link: String?, online: Boolean) {
            val id = formatMac(mac) ?: return
            val old = found[id]
            val betterName = name?.takeIf(::isRealName) ?: old?.name.orEmpty()
            found[id] = RouterDevice(
                id, betterName, ip?.takeIf { it != "0.0.0.0" } ?: old?.ip.orEmpty(),
                connectionLabel(link) ?: old?.connection.orEmpty(), online, id in blocked,
            )
        }

        for (key in listOf("access_devices_wired", "access_devices_wireless_host", "access_devices_wireless_guest")) {
            status[key].rows().forEach {
                add(it["macaddr"]?.text(), it["hostname"]?.text(), it["ipaddr"]?.text(), it["wire_type"]?.text(), true)
            }
        }
        // Models with HomeShield know nicer names and who has really left.
        runCatching { call("admin/smart_network?form=game_accelerator", "loadDevice").rows() }.getOrNull()?.forEach {
            val offline = (it["onlineTime"] ?: it["online_time"])?.text()?.toDoubleOrNull() == 0.0
            if (!offline || formatMac(it["mac"]?.text()) in found) {
                add(it["mac"]?.text(), it["deviceName"]?.text(), it["ip"]?.text(), it["deviceTag"]?.text(), !offline)
            }
        }
        blocked.forEach { (mac, row) ->
            if (mac !in found) found[mac] = RouterDevice(mac, row["name"]?.text().orEmpty(), "", "", false, true)
        }
        return found.values.toList()
    }

    /** Cuts a device off from the network by adding it to the router's own block list. */
    fun block(mac: String, name: String) {
        val id = formatMac(mac) ?: throw RouterException("That device has no valid address.")
        // Turning a white list into a block list would let every unlisted device in, so never do that silently.
        val wasOn = (call(ACCESS_ENABLE, "read") as? JsonObject)?.get("enable")?.text() == "on"
        val mode = (call(ACCESS_MODE, "read") as? JsonObject)?.get("access_mode")?.text()
        if (wasOn && mode == "white") {
            throw RouterException(
                "Your router only lets listed devices in (whitelist mode). Remove the device from that list on the router page.",
            )
        }
        val rows = blockedRows()
        if (rows.none { formatMac(it["mac"]?.text()) == id }) {
            val entry = buildJsonObject {
                put("name", JsonPrimitive(name.ifBlank { id }.take(64)))
                put("mac", JsonPrimitive(id))
            }
            call(BLACK_LIST, "insert", mapOf("new" to entry.toString(), "index" to "0"))
            if (blockedRows().none { formatMac(it["mac"]?.text()) == id }) {
                throw RouterException("The router did not save the block. Its list may be full.")
            }
        }
        if (mode != "black") call(ACCESS_MODE, "write", mapOf("access_mode" to "black"))
        if (!wasOn) call(ACCESS_ENABLE, "write", mapOf("enable" to "on"))
    }

    fun unblock(mac: String) {
        val id = formatMac(mac) ?: return
        val rows = blockedRows()
        val index = rows.indexOfFirst { formatMac(it["mac"]?.text()) == id }
        if (index < 0) return
        call(BLACK_LIST, "remove", mapOf("key" to rows[index]["mac"]!!.text()!!, "index" to index.toString()))
        if (blockedRows().any { formatMac(it["mac"]?.text()) == id }) {
            throw RouterException("The router did not remove the block. Try again.")
        }
    }

    /** The DNS servers the router hands to every device; blank means it uses the internet provider's. */
    fun dns(): RouterDns {
        val d = dhcpSettings()
        return RouterDns(d["pri_dns"]?.text().orEmpty(), d["snd_dns"]?.text().orEmpty())
    }

    fun setDns(dns: RouterDns) {
        val current = dhcpSettings()
        if (current["enable"]?.text() != "on") {
            throw RouterException("The router's DHCP server is off, so this setting would do nothing.")
        }
        val params = LinkedHashMap<String, String>()
        params["enable"] = "on"
        for (key in listOf("leasetime", "gateway", "ipaddr_start", "ipaddr_end", "domain")) {
            current[key]?.text()?.takeIf { it.isNotEmpty() }?.let { params[key] = it }
        }
        params["pri_dns"] = dns.primary
        params["snd_dns"] = dns.secondary
        call(DHCP, "write", params)
        fun norm(s: String) = if (s == "0.0.0.0") "" else s
        val saved = dns()
        if (norm(saved.primary) != norm(dns.primary) || norm(saved.secondary) != norm(dns.secondary)) {
            throw RouterException("The router did not save the new DNS servers.")
        }
    }

    private fun dhcpSettings() = call(DHCP, "read") as? JsonObject
        ?: throw RouterException("The router did not show its DHCP settings.")

    private fun blockedRows(): List<JsonObject> = call(BLACK_LIST, "load").rows()

    private fun call(path: String, operation: String, params: Map<String, String> = emptyMap()): JsonElement {
        val s = session ?: throw RouterException("Not signed in to the router.")
        val all = linkedMapOf("operation" to operation) + params
        val query = all.entries.joinToString("") { (k, v) -> "&$k=" + encode(v) }
        val plain = when (envelope) {
            Envelope.SHA256 -> all.entries.joinToString("&") { (k, v) -> "$k=" + encode(v) }
            else -> JsonObject(all.mapValues { JsonPrimitive(it.value) }).toString()
        }
        val url = "$base/cgi-bin/luci/;stok=$stok/$path" + if (envelope == Envelope.SHA256) "" else query
        val request = Request.Builder().url(url)
            .header("Referer", "$base/webpages/index.html").header("Origin", base)
            .header("Cookie", "sysauth=$cookie")
            .post(s.wrap(plain, isLogin = false).toRequestBody(if (envelope == Envelope.SHA256) FORM else JSON)).build()
        http.newCall(request).execute().use { response ->
            val outer = parseObject(response.body?.string().orEmpty())
                ?: throw RouterException("The router sent an answer this app does not understand (${response.code}).")
            val answer = decode(s, outer) ?: outer
            if (!answer.isSuccess()) {
                val code = answer["errorcode"]?.text().orEmpty()
                if (code == "timeout") throw RouterException("The router session ended. Try again.")
                throw RouterException("The router refused the request" + if (code.isEmpty()) "." else " ($code).")
            }
            return answer["data"] ?: JsonNull
        }
    }

    private fun decode(s: RouterSession, outer: JsonObject): JsonObject? {
        val data = (outer["data"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { parseObject(s.unwrap(data)) }.getOrNull()
    }

    private fun readLoginForm(form: String): JsonObject {
        val request = Request.Builder().url("$base/cgi-bin/luci/;stok=/login?form=$form&operation=read")
            .header("Referer", "$base/webpages/index.html")
            .post("operation=read".toRequestBody(FORM)).build()
        return http.newCall(request).execute().use { response ->
            parseObject(response.body?.string().orEmpty())?.get("data") as? JsonObject
        } ?: throw UnsupportedRouterException()
    }

    private fun isCertified(): Boolean = runCatching {
        val request = Request.Builder().url("$base/cgi-bin/luci/;stok=/device_config?form=config")
            .header("Referer", "$base/webpages/index.html")
            .post("operation=read".toRequestBody(FORM)).build()
        val data = http.newCall(request).execute().use { parseObject(it.body?.string().orEmpty()) }
            ?.get("data") as? JsonObject
        (data?.get("certification") as? JsonArray).orEmpty()
            .any { it.text() == "SG CLS L1 STAGE2" || it.text() == "EU CE RED" }
    }.getOrDefault(false)

    private fun keyFrom(data: JsonObject, name: String): RouterKey? {
        val pair = data[name] as? JsonArray ?: return null
        if (pair.size < 2) return null
        return runCatching { RouterKey(pair[0].text()!!, pair[1].text()!!) }.getOrNull()
    }

    companion object {
        private val FORM = "application/x-www-form-urlencoded".toMediaType()
        private val JSON = "application/json".toMediaType()
        private const val ACCESS_ENABLE = "admin/access_control?form=enable"
        private const val ACCESS_MODE = "admin/access_control?form=mode"
        private const val BLACK_LIST = "admin/access_control?form=black_list"
        private const val DHCP = "admin/dhcps?form=setting"

        fun normalizeAddress(input: String): String {
            val trimmed = input.trim().trimEnd('/')
            return if ("://" in trimmed) trimmed else "http://$trimmed"
        }

        /** "aa:bb:cc:dd:ee:ff" and "aabbccddeeff" become "AA-BB-CC-DD-EE-FF". */
        fun formatMac(mac: String?): String? {
            val hex = mac?.filter { it.isLetterOrDigit() }?.uppercase() ?: return null
            if (hex.length != 12 || hex.any { it !in "0123456789ABCDEF" } || hex.all { it == '0' }) return null
            return hex.chunked(2).joinToString("-")
        }

        private fun isRealName(name: String) =
            name.isNotBlank() && !name.equals("unknown", true) && name != "*" && name != "--"

        private fun connectionLabel(type: String?): String? = when {
            type == null -> null
            type == "wired" -> "Cable"
            type.startsWith("2.4") || type == "2g" -> "Wi-Fi 2.4 GHz"
            type.startsWith("5") -> "Wi-Fi 5 GHz"
            type.startsWith("6") -> "Wi-Fi 6 GHz"
            else -> "Wi-Fi"
        }

        private fun encode(v: String) = URLEncoder.encode(v, "UTF-8").replace("+", "%20")

        private fun parseObject(text: String): JsonObject? =
            runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()

        private fun JsonElement.text(): String? = (this as? JsonPrimitive)?.contentOrNull

        private fun JsonObject.isSuccess() = this["success"]?.text() == "true"

        /** Lists arrive as an array, as {"list": [...]}, or as {} when empty. */
        private fun JsonElement?.rows(): List<JsonObject> = when (this) {
            is JsonArray -> filterIsInstance<JsonObject>()
            is JsonObject -> (this["list"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            else -> emptyList()
        }
    }
}
