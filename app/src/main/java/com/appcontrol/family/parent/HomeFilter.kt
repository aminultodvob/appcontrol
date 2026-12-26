package com.appcontrol.family.parent

import com.appcontrol.family.core.Dns
import com.appcontrol.family.core.ipBytes
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/** The free family DNS service a router can hand to every device in the house. */
object HomeFilter {
    const val PRIMARY = "185.228.168.168"
    const val SECONDARY = "185.228.169.168"

    enum class Result { FILTERED, OPEN, UNKNOWN }

    /**
     * Asks the network's own DNS servers for well-known adult sites. This only looks the names up; no
     * page is opened.
     */
    fun check(servers: List<String>): Result {
        val server = servers.firstOrNull { ask(it, "example.com")?.let(Dns::looksBlocked) == false } ?: return Result.UNKNOWN
        val answers = listOf("pornhub.com", "xvideos.com").map { ask(server, it) }
        return when {
            answers.any { it == null } -> Result.UNKNOWN
            answers.all { Dns.looksBlocked(it!!) } -> Result.FILTERED
            else -> Result.OPEN
        }
    }

    private fun ask(server: String, name: String): ByteArray? = runCatching {
        DatagramSocket().use { s ->
            s.soTimeout = 3_000
            s.connect(InetAddress.getByAddress(ipBytes(server)), 53)
            val query = Dns.query((1..65535).random(), name, Dns.TYPE_A)
            s.send(DatagramPacket(query, query.size))
            val packet = DatagramPacket(ByteArray(4096), 4096)
            s.receive(packet)
            packet.data.copyOf(packet.length)
        }
    }.getOrNull()
}
