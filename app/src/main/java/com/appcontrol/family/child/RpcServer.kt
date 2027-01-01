package com.appcontrol.family.child

import com.appcontrol.family.core.AppJson
import com.appcontrol.family.core.NonceBook
import com.appcontrol.family.core.RpcRequest
import com.appcontrol.family.core.RpcResponse
import com.appcontrol.family.core.SecureChannel
import kotlinx.serialization.Serializable
import java.io.BufferedInputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.GeneralSecurityException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** The only thing a child device says to someone without the key. */
@Serializable
data class Hello(val app: String = "appcontrol", val deviceId: String, val name: String, val nonce: String)

/**
 * A tiny HTTP server for the parent phone. `GET /hello` returns a one-time nonce and `POST /rpc`
 * takes one encrypted request made with it. Everything else is refused.
 */
class RpcServer(
    private val deviceId: String,
    private val name: () -> String,
    private val channel: () -> SecureChannel,
    private val handler: (RpcRequest) -> RpcResponse,
) {
    private val nonces = NonceBook()
    private var socket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val pool = ThreadPoolExecutor(1, 4, 30, TimeUnit.SECONDS, ArrayBlockingQueue(16), ThreadPoolExecutor.DiscardPolicy())

    val port: Int get() = socket?.localPort ?: 0

    private fun bind(): ServerSocket {
        val make = { p: Int -> ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(p), 50) } }
        return runCatching { make(DEFAULT_PORT) }.getOrElse { make(0) }
    }

    @Synchronized
    fun start() {
        runCatching { socket?.close() }
        val server = bind()
        socket = server
        acceptThread = Thread({
            while (!server.isClosed) {
                val client = runCatching { server.accept() }.getOrNull()
                if (client == null) { if (server.isClosed) break else { Thread.sleep(200); continue } }
                pool.execute { client.use { runCatching { serve(it) } } }
            }
        }, "rpc-accept").apply { isDaemon = true; start() }
    }

    /** Rebinds if the socket was closed or the accept thread died, e.g. after the radio slept. */
    @Synchronized
    fun ensureAlive() {
        if (socket?.isClosed != false || acceptThread?.isAlive != true) start()
    }

    @Synchronized
    fun stop() {
        runCatching { socket?.close() }
        pool.shutdownNow()
    }

    private fun serve(client: Socket) {
        client.soTimeout = 8_000
        if (!isHomeAddress(client.inetAddress)) return
        val input = BufferedInputStream(client.getInputStream())
        val requestLine = readLine(input) ?: return
        val headers = HashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: return
            if (line.isEmpty()) break
            if (headers.size > 40) return
            headers[line.substringBefore(':').trim().lowercase()] = line.substringAfter(':').trim()
        }
        val (method, path) = requestLine.split(' ').let { if (it.size < 2) return else it[0] to it[1] }
        when {
            method == "GET" && path == "/hello" -> {
                val hello = Hello(deviceId = deviceId, name = name(), nonce = nonces.issue())
                respond(client, 200, AppJson.encodeToString(Hello.serializer(), hello).toByteArray())
            }
            method == "POST" && path == "/rpc" -> {
                val length = headers["content-length"]?.toIntOrNull() ?: 0
                if (length !in 1..MAX_BODY) return respond(client, 413, ByteArray(0))
                val body = ByteArray(length)
                var read = 0
                while (read < length) {
                    val n = input.read(body, read, length - read)
                    if (n < 0) return
                    read += n
                }
                rpc(client, headers["x-nonce"].orEmpty(), body)
            }
            else -> respond(client, 404, ByteArray(0))
        }
    }

    private fun rpc(client: Socket, nonce: String, body: ByteArray) {
        if (!nonces.redeem(nonce)) return respond(client, 409, ByteArray(0))
        val secure = channel()
        val request = try {
            AppJson.decodeFromString(RpcRequest.serializer(), String(secure.open(body, "request:$nonce")))
        } catch (_: GeneralSecurityException) {
            Thread.sleep(500) // slows down anyone guessing codes
            return respond(client, 403, ByteArray(0))
        }
        val response = runCatching { handler(request) }
            .getOrElse { RpcResponse(false, it.message ?: "The device could not do that") }
        val plain = AppJson.encodeToString(RpcResponse.serializer(), response).toByteArray()
        respond(client, 200, secure.seal(plain, "response:$nonce"))
    }

    private fun respond(client: Socket, code: Int, body: ByteArray) {
        val head = "HTTP/1.1 $code ${if (code == 200) "OK" else "Error"}\r\nContent-Length: ${body.size}\r\n" +
            "Content-Type: application/octet-stream\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
        client.getOutputStream().run { write(head.toByteArray()); write(body); flush() }
    }

    private fun readLine(input: InputStream): String? {
        val line = StringBuilder()
        while (true) {
            when (val c = input.read()) {
                -1 -> return null
                '\n'.code -> return line.toString().trimEnd('\r')
                else -> if (line.length < 4096) line.append(c.toChar()) else return null
            }
        }
    }

    private fun isHomeAddress(a: InetAddress): Boolean {
        val b = a.address
        val uniqueLocal = b.size == 16 && b[0].toInt() and 0xfe == 0xfc
        return a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress || uniqueLocal
    }

    companion object {
        const val DEFAULT_PORT = 47800
        const val MAX_BODY = 512 * 1024
    }
}
