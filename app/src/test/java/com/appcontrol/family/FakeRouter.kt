package com.appcontrol.family

import com.appcontrol.family.router.Envelope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.math.BigInteger
import java.net.URLDecoder
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Behaves like the web interface of an Archer router: it decrypts requests with its private keys and
 * rejects anything whose signature, length or token is off. Run [main] to try another client on it.
 */
class FakeRouter(private val envelope: Envelope, private val password: String, port: Int = 0) {
    private val passwordKey = rsa(if (envelope == Envelope.PLAIN) 2048 else 1024)
    private val signKey = rsa(if (envelope == Envelope.SHA256) 1024 else 512)
    private val seq = 123456789L
    private var stok = ""
    private var hashMatches = true
    private var aes: Pair<String, String>? = null
    private val server = MockWebServer()

    var accessControl = "off"
    var accessMode = "black"
    val blackList = ArrayList<Pair<String, String>>()
    var dns = "" to ""
    var logins = 0
    var loggedOut = false

    val address get() = "http://127.0.0.1:${server.port}"

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val response = MockResponse()
                return response.setBody(runCatching { handle(request, response) }.getOrElse { """{"success":false,"errorcode":"$it"}""" })
            }
        }
        server.start(port)
    }

    fun stop() = server.shutdown()

    private fun handle(x: RecordedRequest, response: MockResponse): String {
        val path = x.path!!.substringBefore('?')
        val query = parseForm(x.path!!.substringAfter('?', ""))
        val body = x.body.readUtf8()
        if (path.endsWith(";stok=/login")) return login(response, query["form"], body)
        if (path.endsWith(";stok=/device_config")) {
            return if (envelope == Envelope.SHA256) """{"success":true,"data":{"certification":["EU CE RED"]}}"""
            else """{"success":false,"errorcode":"no such callback"}"""
        }
        val prefix = "/cgi-bin/luci/;stok=$stok/"
        check(stok.isNotEmpty() && path.startsWith(prefix)) { "timeout" }
        check(x.getHeader("Cookie").orEmpty().contains("sysauth=cookie123")) { "no cookie" }
        val params = query + readParams(body)
        val answer = act(path.removePrefix(prefix), params)
        return if (envelope == Envelope.PLAIN) answer.toString() else """{"data":"${encrypt(answer.toString())}"}"""
    }

    private fun login(x: MockResponse, form: String?, body: String): String = when (form) {
        "keys" -> """{"success":true,"data":{"password":${keyJson(passwordKey)},"mode":"router"}}"""
        "auth" -> """{"success":true,"data":{"key":${keyJson(signKey)},"seq":$seq}}"""
        else -> {
            logins++
            val fields = parseForm(if (envelope == Envelope.PLAIN) body else openLogin(body))
            val given = decrypt(passwordKey, "RSA/ECB/PKCS1Padding", fields["password"]!!)
            val answer = if (fields["operation"] == "login" && given == password && hashMatches) {
                stok = "abcdef0123456789"
                x.addHeader("Set-Cookie", "sysauth=cookie123;path=/cgi-bin/luci")
                """{"success":true,"data":{"stok":"$stok"}}"""
            } else {
                """{"success":false,"errorcode":"login failed","data":{"failureCount":1,"attemptsAllowed":9}}"""
            }
            if (envelope == Envelope.PLAIN) answer else """{"data":"${encrypt(answer)}"}"""
        }
    }

    private fun openLogin(body: String): String {
        val form = parseForm(body)
        val transformation = if (envelope == Envelope.SHA256) "RSA/ECB/OAEPWithSHA-1AndMGF1Padding" else "RSA/ECB/PKCS1Padding"
        val block = (signKey.public as RSAPublicKey).modulus.bitLength() / 4
        val sign = parseForm(form["sign"]!!.chunked(block).joinToString("") { decrypt(signKey, transformation, it) })
        hashMatches = sign["h"] == loginHash()
        check(sign["s"]!!.toLong() == seq + form["data"]!!.length) { "login length" }
        aes = sign["k"]!! to sign["i"]!!
        return aes(Cipher.DECRYPT_MODE).doFinal(Base64.getDecoder().decode(form["data"])).decodeToString()
    }

    private fun readParams(body: String): Map<String, String> {
        if (envelope == Envelope.PLAIN) return jsonParams(body)
        val form = parseForm(body)
        val data = form["data"]!!
        val expected = seq + data.length
        if (envelope == Envelope.CLASSIC) {
            val block = (signKey.public as RSAPublicKey).modulus.bitLength() / 4
            val sign = parseForm(form["sign"]!!.chunked(block).joinToString("") { decrypt(signKey, "RSA/ECB/PKCS1Padding", it) })
            check(sign["h"] == loginHash() && sign["s"]!!.toLong() == expected) { "bad signature" }
        } else {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec("k=${aes!!.first}&i=${aes!!.second}".toByteArray(), "HmacSHA256"))
            val text = "h=${hash("SHA-256", data)}&s=$expected"
            check(form["sign"] == text.chunked(53).joinToString("") { hex(mac.doFinal(it.toByteArray())) }) { "bad signature" }
        }
        val plain = aes(Cipher.DECRYPT_MODE).doFinal(Base64.getDecoder().decode(data)).decodeToString()
        return if (plain.startsWith("{")) jsonParams(plain) else parseForm(plain)
    }

    private fun act(path: String, p: Map<String, String>): JsonObject {
        val op = p["operation"]
        fun ok(data: JsonElement) = buildJsonObject { put("success", JsonPrimitive(true)); put("data", data) }
        fun obj(vararg v: Pair<String, String>) = JsonObject(v.associate { it.first to JsonPrimitive(it.second) })
        return when ("$path?${p["form"]}") {
            "admin/status?all" -> ok(buildJsonObject {
                put("lan_macaddr", JsonPrimitive("AA-AA-AA-00-00-01"))
                put("access_devices_wired", buildJsonArray { add(obj("macaddr" to "10-00-00-00-00-01", "ipaddr" to "192.168.0.10", "hostname" to "LivingRoomTV", "wire_type" to "wired")) })
                put("access_devices_wireless_host", buildJsonArray { add(obj("macaddr" to "10-00-00-00-00-02", "ipaddr" to "192.168.0.11", "hostname" to "UNKNOWN", "wire_type" to "2.4G")) })
            })
            "admin/smart_network?game_accelerator" -> ok(buildJsonArray {
                add(obj("mac" to "10-00-00-00-00-02", "ip" to "192.168.0.11", "deviceName" to "Tablet", "deviceTag" to "5G", "onlineTime" to "55"))
                add(obj("mac" to "10-00-00-00-00-09", "ip" to "192.168.0.19", "deviceName" to "Gone", "deviceTag" to "5G", "onlineTime" to "0"))
            })
            "admin/firmware?upgrade" -> ok(obj("model" to "Archer C6", "hardware_version" to "Archer C6 v3.0", "firmware_version" to "1.1"))
            "admin/access_control?enable" -> { if (op == "write") accessControl = p["enable"]!!; ok(obj("enable" to accessControl)) }
            "admin/access_control?mode" -> { if (op == "write") accessMode = p["access_mode"]!!; ok(obj("access_mode" to accessMode)) }
            "admin/access_control?black_list" -> {
                if (op == "insert") {
                    val new = Json.parseToJsonElement(p["new"]!!).jsonObject.mapValues { (it.value as JsonPrimitive).content }
                    blackList.add(p["index"]!!.toInt(), new["mac"]!! to new["name"]!!)
                }
                if (op == "remove") check(blackList.removeAt(p["index"]!!.toInt()).first == p["key"]) { "wrong key" }
                ok(if (blackList.isEmpty()) JsonObject(emptyMap()) else JsonArray(blackList.map { obj("mac" to it.first, "name" to it.second) }))
            }
            "admin/dhcps?setting" -> {
                if (op == "write") {
                    check(p["ipaddr_start"] == "192.168.0.100" && p["leasetime"] == "120" && p["enable"] == "on") { "lost DHCP settings" }
                    dns = p["pri_dns"].orEmpty() to p["snd_dns"].orEmpty()
                }
                ok(obj("enable" to "on", "ipaddr_start" to "192.168.0.100", "ipaddr_end" to "192.168.0.199", "leasetime" to "120", "gateway" to "192.168.0.1", "domain" to "", "pri_dns" to dns.first, "snd_dns" to dns.second))
            }
            "admin/system?logout" -> { loggedOut = true; stok = ""; ok(obj()) }
            else -> error("unknown request $path $p")
        }
    }

    private fun loginHash() = hash(if (envelope == Envelope.SHA256) "SHA-256" else "MD5", "admin$password")
    private fun aes(mode: Int) = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
        init(mode, SecretKeySpec(aes!!.first.toByteArray(), "AES"), IvParameterSpec(aes!!.second.toByteArray()))
    }
    private fun encrypt(text: String) = Base64.getEncoder().encodeToString(aes(Cipher.ENCRYPT_MODE).doFinal(text.toByteArray()))

    companion object {
        private fun rsa(bits: Int): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(bits) }.generateKeyPair()
        private fun keyJson(k: KeyPair) = (k.public as RSAPublicKey).run { """["${modulus.toString(16)}","${publicExponent.toString(16).padStart(6, '0')}"]""" }
        private fun decrypt(k: KeyPair, transformation: String, hex: String): String {
            val size = ((k.public as RSAPublicKey).modulus.bitLength() + 7) / 8
            val raw = BigInteger(hex, 16).toByteArray().let { if (it.size > size) it.copyOfRange(it.size - size, it.size) else ByteArray(size - it.size) + it }
            return Cipher.getInstance(transformation).apply { init(Cipher.DECRYPT_MODE, k.private) }.doFinal(raw).decodeToString()
        }
        private fun hash(a: String, t: String) = hex(MessageDigest.getInstance(a).digest(t.toByteArray()))
        private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        private fun jsonParams(t: String) = Json.parseToJsonElement(t).jsonObject.mapValues { (it.value as JsonPrimitive).contentOrNull.orEmpty() }
        fun parseForm(t: String): Map<String, String> = t.split('&').filter { it.isNotEmpty() }
            .associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }

        /** Starts one fake router per envelope on ports 9101 to 9103 and waits. */
        @JvmStatic
        fun main(args: Array<String>) {
            Envelope.entries.forEachIndexed { i, e -> println("$e ${FakeRouter(e, "secret pass", 9101 + i).address}") }
            Thread.sleep(args.firstOrNull()?.toLongOrNull() ?: 60_000)
            System.exit(0)
        }
    }
}
