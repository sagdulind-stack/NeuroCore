package org.neurocore.app.network.aisni

import org.junit.Assert.*
import org.junit.Test

class Ipv4UdpPacketTest {
    @Test fun buildsUdpDnsReplyWithSwappedAddressesAndPorts() {
        val dns = byteArrayOf(
            0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0,
            1, 97, 0, 0, 1, 0, 1
        )
        val packet = ByteArray(20 + 8 + dns.size)
        packet[0] = 0x45
        DnsPacketCodec.put16(packet, 2, packet.size)
        packet[8] = 64
        packet[9] = 17
        byteArrayOf(192.toByte(), 0, 2, 10).copyInto(packet, 12)
        byteArrayOf(10, 111, 0, 2).copyInto(packet, 16)
        DnsPacketCodec.put16(packet, 20, 53000)
        DnsPacketCodec.put16(packet, 22, 53)
        DnsPacketCodec.put16(packet, 24, 8 + dns.size)
        dns.copyInto(packet, 28)

        val parsed = Ipv4UdpPacket.parseDns(packet)
        assertNotNull(parsed)
        val replies = Ipv4UdpPacket.buildReply(parsed!!, dns)!!
        assertEquals(1, replies.size)
        val reply = replies.single()
        assertEquals(10, reply[12].toInt() and 0xFF)
        assertEquals(192, reply[16].toInt() and 0xFF)
        assertEquals(53, DnsPacketCodec.u16(reply, 20))
        assertEquals(53000, DnsPacketCodec.u16(reply, 22))
    }

    @Test fun fragmentsLargeDnsResponsesWithinMtu() {
        val dns = ByteArray(3_000)
        DnsPacketCodec.put16(dns, 0, 0x1234)
        DnsPacketCodec.put16(dns, 2, 0x8180)
        val parsed = Ipv4UdpPacket.Parsed(
            ByteArray(0), 20,
            byteArrayOf(192.toByte(), 0, 2, 10),
            byteArrayOf(10, 111, 0, 2),
            53000, ByteArray(12), 7
        )
        val fragments = Ipv4UdpPacket.buildReply(parsed, dns)!!
        assertTrue(fragments.size > 1)
        assertTrue(fragments.all { it.size <= 1500 })
        assertTrue((DnsPacketCodec.u16(fragments.first(), 6) and 0x2000) != 0)
        assertEquals(0, (DnsPacketCodec.u16(fragments.last(), 6) and 0x2000))
    }
}
