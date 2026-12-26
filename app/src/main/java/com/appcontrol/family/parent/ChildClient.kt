package com.appcontrol.family.parent

import com.appcontrol.family.child.Hello
import com.appcontrol.family.core.AppJson
import com.appcontrol.family.core.RpcRequest
import com.appcontrol.family.core.RpcResponse
import com.appcontrol.family.core.SecureChannel
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.concurrent.TimeUnit

class WrongCodeException : IOException("The pairing code doesn't match. Check it on the child device.")

/** Sends encrypted requests to one child device. Calls block, so run them off the main thread. */
object ChildClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    fun hello(host: String, port: Int): Hello {
        http.newCall(Request.Builder().url("http://$host:$port/hello").build()).execute().use { r ->
            val hello = runCatching { AppJson.decodeFromString(Hello.serializer(), r.body!!.string()) }.getOrNull()
            if (hello?.app != "appcontrol") throw IOException("That device isn't running AppControl.")
            return hello
        }
    }

    /** [expectedId] guards against another device having taken over the address. */
    fun call(host: String, port: Int, expectedId: String, channel: SecureChannel, request: RpcRequest): RpcResponse {
        val hello = hello(host, port)
        if (hello.deviceId != expectedId) throw IOException("A different device answered.")
        val plain = AppJson.encodeToString(RpcRequest.serializer(), request).toByteArray()
        val http = Request.Builder().url("http://$host:$port/rpc").header("X-Nonce", hello.nonce)
            .post(channel.seal(plain, "request:${hello.nonce}").toRequestBody()).build()
        this.http.newCall(http).execute().use { r ->
            if (r.code == 403) throw WrongCodeException()
            if (!r.isSuccessful) throw IOException("The device did not answer properly (${r.code}).")
            val body = try {
                channel.open(r.body!!.bytes(), "response:${hello.nonce}")
            } catch (_: GeneralSecurityException) {
                throw WrongCodeException()
            }
            val response = AppJson.decodeFromString(RpcResponse.serializer(), String(body))
            if (!response.ok) throw IOException(response.error.ifBlank { "The device could not do that." })
            return response
        }
    }
}
