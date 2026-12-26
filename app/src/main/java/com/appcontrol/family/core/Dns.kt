package com.appcontrol.family.core

import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.nio.ByteBuffer

/** The first question of a DNS message. [end] is the offset just after the question section entry. */
data class DnsQuestion(val id: Int, val name: String, val type: Int, val end: Int)

data class DnsAnswer(val type: Int, val ttl: Long, val data: ByteArray)

/** Just enough of RFC 1035 to filter, answer and rewrite the queries phones and TVs send. */
object Dns {
    const val TYPE_A = 1
    const val TYPE_CNAME = 5
    const val TYPE_AAAA = 28
    const val RCODE_OK = 0
    const val RCODE_SERVFAIL = 2
    const val RCODE_NXDOMAIN = 3

    fun parseQuestion(msg: ByteArray): DnsQuestion? {
        if (msg.size < 17) return null
        if (msg[2].toInt() and 0x80 != 0) return null // a response, not a query
        if (u16(msg, 4) < 1) return null
        val (name, after) = readName(msg, 12) ?: return null
        if (after + 4 > msg.size) return null
        return DnsQuestion(u16(msg, 0), name.lowercase(), u16(msg, after), after + 4)
    }

    /** Builds a query for [name]; used for rewrites and self-tests. */
    fun query(id: Int, name: String, type: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.w16(id); out.w16(0x0100); out.w16(1); out.w16(0); out.w16(0); out.w16(0)
        out.writeName(name)
        out.w16(type); out.w16(1)
        return out.toByteArray()
    }

    /** An answer with no records: "no such name", "no data" or "server failure" depending on [rcode]. */
    fun emptyReply(query: ByteArray, q: DnsQuestion, rcode: Int): ByteArray =
        reply(query, q, rcode, emptyList())

    /**
     * Answers [query] as if the name were an alias of [target], using the address records found in
     * [targetResponse]. This is how SafeSearch and YouTube Restricted Mode are switched on.
     */
    fun aliasReply(query: ByteArray, q: DnsQuestion, target: String, targetResponse: ByteArray): ByteArray {
        val addresses = parseAnswers(targetResponse).filter { it.type == q.type }
        val cname = ByteArrayOutputStream().apply { writeName(target) }.toByteArray()
        val records = ArrayList<Record>()
        records += Record(null, TYPE_CNAME, 300, cname)
        addresses.forEach { records += Record(target, it.type, it.ttl.coerceAtMost(300), it.data) }
        return reply(query, q, RCODE_OK, records)
    }

    fun rcode(msg: ByteArray): Int = if (msg.size < 4) RCODE_SERVFAIL else msg[3].toInt() and 0x0f

    fun parseAnswers(msg: ByteArray): List<DnsAnswer> {
        if (msg.size < 12) return emptyList()
        var pos = 12
        repeat(u16(msg, 4)) {
            pos = (readName(msg, pos) ?: return emptyList()).second + 4
        }
        val result = ArrayList<DnsAnswer>()
        repeat(u16(msg, 6)) {
            val after = (readName(msg, pos) ?: return result).second
            if (after + 10 > msg.size) return result
            val type = u16(msg, after)
            val ttl = (u16(msg, after + 4).toLong() shl 16) or u16(msg, after + 6).toLong()
            val length = u16(msg, after + 8)
            val start = after + 10
            if (start + length > msg.size) return result
            result += DnsAnswer(type, ttl, msg.copyOfRange(start, start + length))
            pos = start + length
        }
        return result
    }

    /** Family DNS services answer a blocked name with an unusable address or with "no such name". */
    fun looksBlocked(msg: ByteArray): Boolean {
        if (rcode(msg) == RCODE_NXDOMAIN) return true
        return parseAnswers(msg).any { it.type == TYPE_A && isBlockAddress(it.data) }
    }

    fun isBlockAddress(a: ByteArray): Boolean {
        if (a.size != 4) return false
        val b = a.map { it.toInt() and 0xff }
        return b.all { it == 0 } ||
            (b[0] == 146 && b[1] == 112 && b[2] == 61) || // OpenDNS block pages
            (b[0] == 94 && b[1] == 140 && b[2] == 14 && b[3] in 33..35) // AdGuard block pages
    }

    private class Record(val name: String?, val type: Int, val ttl: Long, val data: ByteArray)

    private fun reply(query: ByteArray, q: DnsQuestion, rcode: Int, records: List<Record>): ByteArray {
        val out = ByteArrayOutputStream()
        out.w16(q.id)
        val recursionDesired = query[2].toInt() and 0x01
        out.write(0x80 or recursionDesired)
        out.write(0x80 or rcode)
        out.w16(1); out.w16(records.size); out.w16(0); out.w16(0)
        out.write(query, 12, q.end - 12)
        for (r in records) {
            if (r.name == null) out.w16(0xC00C) else out.writeName(r.name)
            out.w16(r.type); out.w16(1)
            out.w16((r.ttl shr 16).toInt()); out.w16(r.ttl.toInt() and 0xffff)
            out.w16(r.data.size)
            out.write(r.data)
        }
        return out.toByteArray()
    }

    /** Returns the name at [start] and the offset after it, or null if the message is malformed. */
    private fun readName(msg: ByteArray, start: Int): Pair<String, Int>? {
        val labels = StringBuilder()
        var pos = start
        var after = -1
        var jumps = 0
        while (true) {
            if (pos >= msg.size) return null
            val len = msg[pos].toInt() and 0xff
            when {
                len == 0 -> return labels.toString() to (if (after >= 0) after else pos + 1)
                len and 0xC0 == 0xC0 -> {
                    if (pos + 1 >= msg.size || ++jumps > 20) return null
                    if (after < 0) after = pos + 2
                    pos = ((len and 0x3f) shl 8) or (msg[pos + 1].toInt() and 0xff)
                }
                len > 63 || pos + 1 + len > msg.size -> return null
                else -> {
                    if (labels.isNotEmpty()) labels.append('.')
                    labels.append(String(msg, pos + 1, len, Charsets.ISO_8859_1))
                    if (labels.length > 255) return null
                    pos += 1 + len
                }
            }
        }
    }

    private fun u16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xff) shl 8) or (b[i + 1].toInt() and 0xff)

    private fun ByteArrayOutputStream.w16(v: Int) { write(v shr 8 and 0xff); write(v and 0xff) }

    private fun ByteArrayOutputStream.writeName(name: String) {
        name.split('.').filter { it.isNotEmpty() }.forEach {
            val b = it.toByteArray(Charsets.ISO_8859_1)
            write(b.size); write(b)
        }
        write(0)
    }
}

/** A UDP datagram inside an IPv4 packet, as read from and written to the VPN interface. */
class UdpPacket(
    val source: ByteArray,
    val sourcePort: Int,
    val destination: ByteArray,
    val destinationPort: Int,
    val payload: ByteArray,
) {
    fun replyWith(data: ByteArray) = UdpPacket(destination, destinationPort, source, sourcePort, data)

    fun toBytes(): ByteArray {
        val total = 28 + payload.size
        val b = ByteBuffer.allocate(total)
        b.put(0x45).put(0).putShort(total.toShort())
        b.putShort(0).putShort(0x4000) // don't fragment
        b.put(64).put(17).putShort(0)
        b.put(source).put(destination)
        b.putShort(sourcePort.toShort()).putShort(destinationPort.toShort())
        b.putShort((8 + payload.size).toShort()).putShort(0)
        b.put(payload)
        val a = b.array()
        putU16(a, 10, checksum(a, 0, 20, 0))
        // UDP pseudo header: addresses, protocol and length.
        val pseudo = sum(a, 12, 8) + 17 + 8 + payload.size
        val udp = checksum(a, 20, 8 + payload.size, pseudo)
        putU16(a, 26, if (udp == 0) 0xffff else udp)
        return a
    }

    companion object {
        fun parse(packet: ByteArray, length: Int): UdpPacket? {
            if (length < 28 || (packet[0].toInt() shr 4) and 0xf != 4) return null
            val header = (packet[0].toInt() and 0xf) * 4
            if (header < 20 || packet[9].toInt() != 17 || length < header + 8) return null
            if (((packet[6].toInt() and 0x1f) shl 8) or (packet[7].toInt() and 0xff) != 0) return null
            fun u16(i: Int) = ((packet[i].toInt() and 0xff) shl 8) or (packet[i + 1].toInt() and 0xff)
            val udpLength = u16(header + 4)
            if (udpLength < 8 || header + udpLength > length) return null
            return UdpPacket(
                packet.copyOfRange(12, 16), u16(header),
                packet.copyOfRange(16, 20), u16(header + 2),
                packet.copyOfRange(header + 8, header + udpLength),
            )
        }

        private fun putU16(a: ByteArray, i: Int, v: Int) {
            a[i] = (v shr 8).toByte(); a[i + 1] = v.toByte()
        }

        private fun sum(a: ByteArray, start: Int, len: Int): Int {
            var s = 0
            var i = start
            while (i < start + len - 1) {
                s += ((a[i].toInt() and 0xff) shl 8) or (a[i + 1].toInt() and 0xff); i += 2
            }
            if (len % 2 == 1) s += (a[start + len - 1].toInt() and 0xff) shl 8
            return s
        }

        fun checksum(a: ByteArray, start: Int, len: Int, initial: Int): Int {
            var s = initial + sum(a, start, len)
            while (s shr 16 != 0) s = (s and 0xffff) + (s shr 16)
            return s.inv() and 0xffff
        }
    }
}

fun ipBytes(address: String): ByteArray = InetAddress.getByName(address).address
