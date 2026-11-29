package com.meshnet.app.roadmap

/** Broadcasts durable sender records as bounded chunks on the existing authenticated v6 ephemeral overlay. */
class V7GroupTransportDispatcher(
    private val outbox: DurableGroupOutbox,
    private val sendChunk: (String) -> Boolean,
    private val now: () -> Long = System::currentTimeMillis
) {
    data class DispatchReport(val messagesAttempted: Int, val messagesQueued: Int, val messagesPartial: Int, val chunksQueued: Int)

    fun dispatchMessage(messageId: String): Boolean {
        val record = outbox.find(messageId) ?: return false
        return dispatch(record)
    }

    fun dispatchPending(limit: Int = 16): DispatchReport {
        if (limit !in 1..64) return DispatchReport(0, 0, 0, 0)
        val ready = outbox.pendingReady(limit, now(), RETRY_DELAY_MS)
        var queued = 0
        var partial = 0
        var chunks = 0
        ready.forEach { record ->
            val result = dispatchInternal(record)
            if (result.first) queued++ else partial++
            chunks += result.second
        }
        return DispatchReport(ready.size, queued, partial, chunks)
    }

    private fun dispatch(record: GroupOutboundRecord): Boolean = dispatchInternal(record).first

    private fun dispatchInternal(record: GroupOutboundRecord): Pair<Boolean, Int> {
        val at = now()
        val packet = runCatching { GroupDeliveryPacketCodec.encode(record, at) }.getOrNull() ?: return false to 0
        val chunks = V7TransferChunker.encode(V7TransferKind.GROUP_PACKET, packet) ?: return false to 0
        // Record the attempt before touching the network. A crash mid-send is recovered by the retry timer.
        if (!outbox.noteDispatchAttempt(record.frame.messageId, at)) return false to 0
        var sent = 0
        for (chunk in chunks) {
            if (!runCatching { sendChunk(chunk) }.getOrDefault(false)) return false to sent
            sent++
        }
        return true to sent
    }

    companion object { private const val RETRY_DELAY_MS = 30_000L }
}
