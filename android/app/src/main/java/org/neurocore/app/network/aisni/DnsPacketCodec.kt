package org.neurocore.app.network.aisni

internal object DnsPacketCodec {
    data class Question(val name: String, val type: Int, val clazz: Int, val endOffset: Int)

    fun question(packet: ByteArray, length: Int): Question? {
        if (length < 17 || length > packet.size) return null
        val flags = u16(packet, 2)
        if ((flags and 0x8000) != 0 || ((flags ushr 11) and 0xF) != 0 || u16(packet, 4) != 1) return null
        val parsed = readName(packet, length, 12) ?: return null
        val end = parsed.second
        if (end + 4 > length) return null
        return Question(parsed.first.lowercase().trimEnd('.'), u16(packet, end), u16(packet, end + 2), end + 4)
    }

    fun addressResponse(query: ByteArray, question: Question, ipv4: ByteArray?): ByteArray {
        val questionBytes = query.copyOfRange(12, question.endOffset)
        val answerLength = if (ipv4 == null) 0 else 16
        val response = ByteArray(12 + questionBytes.size + answerLength)
        query.copyInto(response, 0, 0, 12)
        val oldFlags = u16(query, 2)
        put16(response, 2, 0x8000 or (oldFlags and 0x0100) or 0x0080)
        put16(response, 4, 1)
        put16(response, 6, if (ipv4 == null) 0 else 1)
        put16(response, 8, 0)
        put16(response, 10, 0)
        questionBytes.copyInto(response, 12)
        if (ipv4 != null) {
            var p = 12 + questionBytes.size
            response[p++] = 0xC0.toByte()
            response[p++] = 0x0C
            put16(response, p, 1); p += 2
            put16(response, p, 1); p += 2
            response[p++] = 0; response[p++] = 0; response[p++] = 0; response[p++] = 60
            put16(response, p, 4); p += 2
            ipv4.copyInto(response, p)
        }
        return response
    }

    fun truncateResponse(response: ByteArray): ByteArray {
        if (response.size < 17) return servfail(response)
        val parsed = readName(response, response.size, 12) ?: return servfail(response)
        val questionEnd = parsed.second + 4
        if (questionEnd > response.size) return servfail(response)
        val truncated = response.copyOfRange(0, questionEnd)
        put16(truncated, 2, u16(response, 2) or 0x0200)
        put16(truncated, 6, 0)
        put16(truncated, 8, 0)
        put16(truncated, 10, 0)
        return truncated
    }

    fun servfail(query: ByteArray): ByteArray {
        if (query.size < 12) return query
        val response = query.copyOf()
        val flags = u16(query, 2)
        put16(response, 2, 0x8000 or (flags and 0x0100) or 0x0080 or 2)
        put16(response, 6, 0); put16(response, 8, 0); put16(response, 10, 0)
        return response
    }

    private fun readName(data: ByteArray, length: Int, start: Int): Pair<String, Int>? {
        val labels = ArrayList<String>()
        var pos = start
        var next = -1
        var jumps = 0
        var total = 0
        while (pos < length) {
            val size = data[pos].toInt() and 0xFF
            if (size == 0) {
                if (next < 0) next = pos + 1
                return Pair(labels.joinToString("."), next)
            }
            if ((size and 0xC0) == 0xC0) {
                if (pos + 1 >= length || ++jumps > 8) return null
                val pointer = ((size and 0x3F) shl 8) or (data[pos + 1].toInt() and 0xFF)
                if (pointer >= length) return null
                if (next < 0) next = pos + 2
                pos = pointer
                continue
            }
            if ((size and 0xC0) != 0 || size > 63 || pos + 1 + size > length) return null
            total += size + 1
            if (total > 255) return null
            labels.add(String(data, pos + 1, size, Charsets.US_ASCII))
            pos += size + 1
        }
        return null
    }

    fun u16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)

    fun put16(data: ByteArray, offset: Int, value: Int) {
        data[offset] = (value ushr 8).toByte()
        data[offset + 1] = value.toByte()
    }
}
