package com.appcontrol.family.child

import com.appcontrol.family.core.Dns
import com.appcontrol.family.core.Rules
import com.appcontrol.family.core.SiteDecision
import com.appcontrol.family.core.SiteFilter
import com.appcontrol.family.core.ipBytes
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/** Answers DNS queries according to the rules, asking a family-safe DNS service for everything allowed. */
class DnsFilter(
    private val rules: () -> Rules,
    private val localServers: () -> List<String>,
    private val prepareSocket: (DatagramSocket) -> Unit = {},
    private val onSite: (host: String, blockedReason: String?) -> Unit,
    private val familyServers: List<String> = listOf("1.1.1.3", "1.0.0.3"),
    private val plainServers: List<String> = listOf("1.1.1.1", "8.8.8.8"),
    private val port: Int = 53,
) {
    /** Returns the reply for [query], or null if it is not a DNS query. */
    fun answer(query: ByteArray): ByteArray? {
        val q = Dns.parseQuestion(query) ?: return null
        val isAddress = q.type == Dns.TYPE_A || q.type == Dns.TYPE_AAAA
        if (SiteFilter.isLocalName(q.name)) {
            return forward(query, localServers()) ?: Dns.emptyReply(query, q, Dns.RCODE_NXDOMAIN)
        }
        val r = rules()
        return when (val decision = SiteFilter.decide(q.name, r)) {
            is SiteDecision.Block -> {
                if (isAddress) onSite(q.name, decision.reason)
                Dns.emptyReply(query, q, Dns.RCODE_NXDOMAIN)
            }
            is SiteDecision.Alias -> {
                // Other record types (such as HTTPS) could point back at the unrestricted servers.
                if (!isAddress) return Dns.emptyReply(query, q, Dns.RCODE_OK)
                onSite(q.name, null)
                val target = forward(Dns.query(q.id, decision.target, q.type), plainServers)
                    ?: return Dns.emptyReply(query, q, Dns.RCODE_SERVFAIL)
                Dns.aliasReply(query, q, decision.target, target)
            }
            is SiteDecision.Allow -> {
                val filtered = r.adultFilter && !decision.unfiltered
                val reply = forward(query, if (filtered) familyServers else plainServers)
                    ?: return Dns.emptyReply(query, q, Dns.RCODE_SERVFAIL)
                val blocked = filtered && q.type == Dns.TYPE_A &&
                    Dns.parseAnswers(reply).any { it.type == Dns.TYPE_A && Dns.isBlockAddress(it.data) }
                if (isAddress) onSite(q.name, if (blocked) SiteFilter.REASON_ADULT else null)
                reply
            }
        }
    }

    /** True or false if the family DNS service does or does not filter; null if it could not be asked. */
    fun familyServiceWorks(): Boolean? =
        forward(Dns.query(0x4143, "nudity.testcategory.com", Dns.TYPE_A), familyServers)?.let(Dns::looksBlocked)

    private fun forward(query: ByteArray, servers: List<String>): ByteArray? {
        for (server in servers) {
            val reply = runCatching { ask(query, server) }.getOrNull()
            if (reply != null) return reply
        }
        return null
    }

    private fun ask(query: ByteArray, server: String): ByteArray? = DatagramSocket().use { socket ->
        prepareSocket(socket)
        socket.soTimeout = 2_500
        // Connecting makes the system drop packets that come from any other address.
        socket.connect(InetAddress.getByAddress(ipBytes(server)), port)
        socket.send(DatagramPacket(query, query.size))
        val packet = DatagramPacket(ByteArray(4096), 4096)
        repeat(3) {
            socket.receive(packet)
            val sameId = packet.length >= 12 && packet.data[0] == query[0] && packet.data[1] == query[1]
            if (sameId) return packet.data.copyOf(packet.length)
        }
        null
    }
}
