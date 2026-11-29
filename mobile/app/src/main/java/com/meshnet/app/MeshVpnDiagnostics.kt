package com.meshnet.app

/** DNS wire checks shared by the VPN forwarder and its pure JVM regression tests. */
internal object MeshDnsWire {
    private data class Question(val labels: List<ByteArray>, val type: Int, val clazz: Int)

    fun isMatchingResponse(query: ByteArray, response: ByteArray): Boolean {
        if (query.size !in 17..1_472 || response.size !in 17..4_096) return false
        if (query[0] != response[0] || query[1] != response[1]) return false
        val qFlags = u16(query, 2)
        val rFlags = u16(response, 2)
        if ((qFlags and 0x8000) != 0 || (qFlags and 0x7800) != 0) return false
        if ((rFlags and 0x8000) == 0 || (rFlags and 0x7800) != (qFlags and 0x7800)) return false
        if (u16(query, 4) != 1 || u16(response, 4) != 1) return false
        val qQuestion = readQuestion(query) ?: return false
        val rQuestion = readQuestion(response) ?: return false
        if (qQuestion.type != rQuestion.type || qQuestion.clazz != rQuestion.clazz) return false
        if (qQuestion.labels.size != rQuestion.labels.size) return false
        return qQuestion.labels.zip(rQuestion.labels).all { (left, right) ->
            left.size == right.size && left.indices.all { i ->
                (left[i].toInt() and 0xff).toChar().lowercaseChar() ==
                    (right[i].toInt() and 0xff).toChar().lowercaseChar()
            }
        }
    }

    fun isTruncated(response: ByteArray): Boolean =
        response.size >= 4 && (u16(response, 2) and 0x0200) != 0

    private fun readQuestion(packet: ByteArray): Question? {
        var cursor = 12
        val labels = mutableListOf<ByteArray>()
        var wireLength = 1
        var terminated = false
        while (cursor < packet.size) {
            val length = packet[cursor++].toInt() and 0xff
            if (length == 0) {
                terminated = true
                break
            }
            // Compression is not valid in a query question and is unnecessary in a response question.
            if (length > 63 || (length and 0xc0) != 0 || cursor + length > packet.size) return null
            wireLength += length + 1
            if (wireLength > 255) return null
            labels += packet.copyOfRange(cursor, cursor + length)
            cursor += length
        }
        if (!terminated || cursor + 4 > packet.size) return null
        val type = u16(packet, cursor)
        val clazz = u16(packet, cursor + 2)
        if (type == 0 || clazz == 0) return null
        return Question(labels, type, clazz)
    }

    private fun u16(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xff) shl 8) or (bytes[offset + 1].toInt() and 0xff)
}

/** Backward-compatible entry point used by existing diagnostics and tests. */
internal fun isMatchingDnsResponse(query: ByteArray, response: ByteArray): Boolean =
    MeshDnsWire.isMatchingResponse(query, response)

/**
 * Rate-limited, cumulative diagnostics for packets the mesh did not fully accept.
 * Packet retention/retry is handled separately by MeshIpPacketRouter; this reporter only
 * summarizes drops observed at the TUN boundary and is not a delivery guarantee.
 */
internal class MeshVpnPacketDropReporter(
    private val nowMillis: () -> Long,
    private val onReport: (Long) -> Unit,
    private val reportIntervalMillis: Long = DEFAULT_REPORT_INTERVAL_MS
) {
    private var droppedPackets = 0L
    private var lastReportAt: Long? = null

    init {
        require(reportIntervalMillis > 0L) { "Report interval must be positive" }
    }

    @Synchronized
    fun recordDrop(): Long {
        droppedPackets += 1
        val now = nowMillis()
        val last = lastReportAt
        if (last == null || now - last >= reportIntervalMillis) {
            lastReportAt = now
            onReport(droppedPackets)
        }
        return droppedPackets
    }

    companion object {
        const val DEFAULT_REPORT_INTERVAL_MS = 5_000L
    }
}

