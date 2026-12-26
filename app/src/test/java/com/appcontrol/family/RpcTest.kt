package com.appcontrol.family

import com.appcontrol.family.child.RpcServer
import com.appcontrol.family.core.*
import com.appcontrol.family.parent.ChildClient
import com.appcontrol.family.parent.WrongCodeException
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.GeneralSecurityException

class RpcTest {
    private val code = SecureChannel.newCode()
    private val channel = SecureChannel(SecureChannel.deriveKey(code, "dev1"))
    private var calls = 0
    private val server = RpcServer("dev1", { "Tablet" }, { channel }) { calls++; RpcResponse(true, rules = it.rules) }.apply { start() }

    @After fun stop() = server.stop()

    @Test fun parentReachesChildWithTheRightCode() {
        val typed = SecureChannel.cleanCode(SecureChannel.formatCode(code).lowercase())
        val parent = SecureChannel(SecureChannel.deriveKey(typed, ChildClient.hello("127.0.0.1", server.port).deviceId))
        val rules = Rules(blockedChannels = listOf("চ্যানেল"))
        assertEquals(rules, ChildClient.call("127.0.0.1", server.port, "dev1", parent, RpcRequest(RpcOp.SET_RULES, rules)).rules)
    }

    @Test fun wrongCodeIsRefused() {
        val wrong = SecureChannel(SecureChannel.deriveKey("AAAABBBBCCCC", "dev1"))
        assertThrows(WrongCodeException::class.java) { ChildClient.call("127.0.0.1", server.port, "dev1", wrong, RpcRequest(RpcOp.STATUS)) }
        assertEquals(0, calls)
    }

    @Test fun capturedRequestsCannotBeReplayed() {
        val nonce = ChildClient.hello("127.0.0.1", server.port).nonce
        val body = channel.seal(AppJson.encodeToString(RpcRequest.serializer(), RpcRequest(RpcOp.STATUS)).toByteArray(), "request:$nonce")
        fun send(n: String) = OkHttpClient().newCall(Request.Builder().url("http://127.0.0.1:${server.port}/rpc").header("X-Nonce", n).post(body.toRequestBody()).build()).execute().use { it.code }
        assertEquals(200, send(nonce))
        assertEquals(409, send(nonce))
        assertEquals(403, send(ChildClient.hello("127.0.0.1", server.port).nonce))
        assertEquals(1, calls)
    }

    @Test fun sealingDetectsTampering() {
        val sealed = channel.seal("hi".toByteArray(), "a")
        assertArrayEquals("hi".toByteArray(), channel.open(sealed, "a"))
        assertThrows(GeneralSecurityException::class.java) { channel.open(sealed, "b") }
        sealed[14] = (sealed[14] + 1).toByte()
        assertThrows(GeneralSecurityException::class.java) { channel.open(sealed, "a") }
    }

    @Test fun noncesExpire() {
        var now = 0L
        val book = NonceBook { now }
        val a = book.issue(); val b = book.issue()
        assertTrue(book.redeem(a)); assertFalse(book.redeem(a))
        now = 61_000_000_000
        assertFalse(book.redeem(b))
    }
}
