package com.appcontrol.family

import com.appcontrol.family.child.DnsFilter
import com.appcontrol.family.core.Dns
import com.appcontrol.family.core.Rules
import com.appcontrol.family.core.UdpPacket
import com.appcontrol.family.core.ipBytes
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

class DnsTest {
    /** A DNS server that knows a few names, using compressed names like real ones do. */
    private class Upstream(private val answers: Map<String, String>) {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        val asked = java.util.Collections.synchronizedList(ArrayList<String>())
        init {
            Thread {
                runCatching {
                    while (true) {
                        val p = DatagramPacket(ByteArray(1500), 1500); socket.receive(p)
                        val query = p.data.copyOf(p.length)
                        val q = Dns.parseQuestion(query)!!
                        asked += q.name
                        val ip = answers[q.name]
                        val head = query.copyOf().also { it[2] = 0x81.toByte(); it[3] = 0x80.toByte(); it[7] = if (ip == null) 0 else 1 }
                        val record = if (ip == null) ByteArray(0) else byteArrayOf(0xC0.toByte(), 12, 0, 1, 0, 1, 0, 0, 1, 0, 0, 4) + ipBytes(ip)
                        val reply = head + record
                        socket.send(DatagramPacket(reply, reply.size, p.socketAddress))
                    }
                }
            }.apply { isDaemon = true }.start()
        }
    }

    private val upstream = Upstream(mapOf(
        "example.com" to "93.184.216.34", "sneaky.example" to "0.0.0.0",
        "restrict.youtube.com" to "216.239.38.120", "forcesafesearch.google.com" to "216.239.38.121",
    ))
    private val sites = ArrayList<Pair<String, String?>>()
    private var rules = Rules()
    private val local = listOf("127.0.0.1")
    private val filter = DnsFilter({ rules }, { local }, {}, { h, r -> sites += h to r }, local, local, upstream.socket.localPort)

    @After fun close() = upstream.socket.close()

    private fun ask(name: String, type: Int = Dns.TYPE_A) = filter.answer(Dns.query(77, name, type))!!
    private fun ip(reply: ByteArray) = Dns.parseAnswers(reply).firstOrNull { it.type == Dns.TYPE_A }?.data?.joinToString(".") { (it.toInt() and 255).toString() }

    @Test fun passesNormalSites() {
        assertEquals("93.184.216.34", ip(ask("example.com")))
        assertEquals(listOf<Pair<String, String?>>("example.com" to null), sites)
    }

    @Test fun blocksWithoutAskingAnyone() {
        rules = Rules(blockedSites = listOf("example.com"))
        assertEquals(Dns.RCODE_NXDOMAIN, Dns.rcode(ask("www.EXAMPLE.com")))
        assertTrue(upstream.asked.isEmpty())
        assertEquals("www.example.com" to "Blocked by you", sites.single())
    }

    @Test fun recognisesFamilyServiceBlocks() {
        ask("sneaky.example")
        assertEquals("sneaky.example" to "Adult content", sites.single())
    }

    @Test fun forcesRestrictedModeAndSafeSearch() {
        val reply = ask("www.youtube.com")
        assertEquals("216.239.38.120", ip(reply))
        assertEquals(listOf(Dns.TYPE_CNAME, Dns.TYPE_A), Dns.parseAnswers(reply).map { it.type })
        assertEquals("216.239.38.121", ip(ask("www.google.com.bd")))
        // HTTPS records must not leak a way around the alias.
        assertTrue(Dns.parseAnswers(ask("www.youtube.com", 65)).isEmpty())
    }

    @Test fun survivesGarbage() {
        assertNull(filter.answer(ByteArray(3)))
        assertNull(filter.answer(ByteArray(40) { 0xC0.toByte() }))
        val loop = Dns.query(1, "a.b", 1).also { it[12] = 0xC0.toByte(); it[13] = 12 }
        assertNull(filter.answer(loop))
    }

    @Test fun udpPacketsRoundTripWithValidChecksums() {
        for (size in listOf(1, 32, 33, 1200)) {
            val packet = UdpPacket(ipBytes("10.215.173.1"), 40000, ipBytes("10.215.173.2"), 53, ByteArray(size) { it.toByte() })
            val bytes = packet.replyWith(packet.payload).toBytes()
            assertEquals(0, UdpPacket.checksum(bytes, 0, 20, 0))
            val pseudo = UdpPacket.checksum(bytes, 12, 8, 0).inv() and 0xffff
            assertEquals(0, UdpPacket.checksum(bytes, 20, bytes.size - 20, pseudo + 17 + bytes.size - 20))
            val back = UdpPacket.parse(bytes, bytes.size)!!
            assertEquals(53, back.sourcePort); assertEquals(40000, back.destinationPort)
            assertArrayEquals(packet.payload, back.payload)
        }
        assertNull(UdpPacket.parse(ByteArray(60), 60))
    }
}
