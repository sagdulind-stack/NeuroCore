package org.neurocore.app.network.aisni

import org.junit.Assert.*
import org.junit.Test

class DnsPacketCodecTest {
    private fun query(name: String = "chatgpt.com", type: Int = 1): ByteArray {
        val labels = name.split('.')
        val qname = labels.flatMap { label ->
            listOf(label.length.toByte()) + label.toByteArray(Charsets.US_ASCII).toList()
        }.toByteArray() + byteArrayOf(0)
        val packet = ByteArray(12 + qname.size + 4)
        DnsPacketCodec.put16(packet, 0, 0x1234)
        DnsPacketCodec.put16(packet, 2, 0x0100)
        DnsPacketCodec.put16(packet, 4, 1)
        qname.copyInto(packet, 12)
        DnsPacketCodec.put16(packet, 12 + qname.size, type)
        DnsPacketCodec.put16(packet, 14 + qname.size, 1)
        return packet
    }

    @Test fun parsesSingleAQuestion() {
        val packet = query()
        val q = DnsPacketCodec.question(packet, packet.size)
        assertNotNull(q)
        assertEquals("chatgpt.com", q!!.name)
        assertEquals(1, q.type)
        assertEquals(1, q.clazz)
    }

    @Test fun synthesizesProxyAddressAndPreservesTransactionId() {
        val packet = query()
        val q = DnsPacketCodec.question(packet, packet.size)!!
        val answer = DnsPacketCodec.addressResponse(packet, q, byteArrayOf(84, 38, 189.toByte(), 217.toByte()))
        assertEquals(0x1234, DnsPacketCodec.u16(answer, 0))
        assertTrue((DnsPacketCodec.u16(answer, 2) and 0x8000) != 0)
        assertEquals(1, DnsPacketCodec.u16(answer, 6))
        assertEquals(84, answer[answer.size - 4].toInt() and 0xFF)
        assertEquals(217, answer.last().toInt() and 0xFF)
    }

    @Test fun rejectsSelfReferencingCompressionPointer() {
        val packet = ByteArray(18)
        DnsPacketCodec.put16(packet, 4, 1)
        packet[12] = 0xC0.toByte()
        packet[13] = 12
        assertNull(DnsPacketCodec.question(packet, packet.size))
    }

    @Test fun validatesIpv4Endpoint() {
        assertTrue(DomainListRepository.isValidIpv4("84.38.189.217"))
        assertFalse(DomainListRepository.isValidIpv4("256.38.189.217"))
        assertFalse(DomainListRepository.isValidIpv4("example.com"))
        assertFalse(DomainListRepository.isValidIpv4("1.2.3"))
    }
}
