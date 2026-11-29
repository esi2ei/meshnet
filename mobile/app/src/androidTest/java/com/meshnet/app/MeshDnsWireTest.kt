package com.meshnet.app

import org.junit.Assert.*
import org.junit.Test

class MeshDnsWireTest {
    @Test fun validatesDnsTransactionIdFlagsAndExactQuestion() {
        val query = dnsPacket(0x0100, "example.com")
        val response = dnsPacket(0x8180, "example.com")
        assertTrue(isMatchingDnsResponse(query, response))
        assertFalse(isMatchingDnsResponse(query, response.copyOf().apply { this[1] = 0x35 }))
        assertFalse(isMatchingDnsResponse(query, dnsPacket(0x0180, "example.com")))
        assertFalse(isMatchingDnsResponse(query, dnsPacket(0x8980, "example.com")))
        assertFalse(isMatchingDnsResponse(query, dnsPacket(0x8180, "attacker.example")))
        assertFalse(isMatchingDnsResponse(query, response.copyOfRange(0, 8)))
    }

    @Test fun dnsTcpFallbackIsOnlyForTimeoutOrTruncation() {
        val truncated = dnsPacket(0x8380, "example.com")
        val complete = dnsPacket(0x8180, "example.com")
        assertTrue(MeshDnsWire.isTruncated(truncated))
        assertFalse(MeshDnsWire.isTruncated(complete))
    }

    @Test fun rejectsCompressedOrMalformedDnsQuestionNames() {
        val query = dnsPacket(0x0100, "example.com")
        val compressedResponse = dnsPacket(0x8180, "example.com").apply {
            this[12] = 0xc0.toByte()
            this[13] = 0x0c
        }
        assertFalse(isMatchingDnsResponse(query, compressedResponse))
        assertFalse(isMatchingDnsResponse(query, query))
    }

    private fun dnsPacket(flags: Int, name: String): ByteArray {
        val labels = name.split('.').map { it.toByteArray(Charsets.US_ASCII) }
        val question = buildList<Byte> {
            labels.forEach { label -> add(label.size.toByte()); label.forEach { add(it) } }
            add(0)
            add(0); add(1) // A
            add(0); add(1) // IN
        }.toByteArray()
        return ByteArray(12).apply {
            this[0] = 0x12; this[1] = 0x34
            this[2] = (flags ushr 8).toByte(); this[3] = flags.toByte()
            this[5] = 1
        } + question
    }

}
