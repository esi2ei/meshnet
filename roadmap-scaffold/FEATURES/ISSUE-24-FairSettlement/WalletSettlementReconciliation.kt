package com.meshnet.app.roadmap


data class SettlementEntry(
    val orderId: String,
    val debit: Long,
    val credit: Long,
    val chainSignature: String?,
    val confirmed: Boolean
) {
    fun canonicalPayload(): ByteArray = listOf(
        "meshnet.settlement.entry.v1", orderId, debit.toString(), credit.toString(), chainSignature.orEmpty()
    ).joinToString("|").toByteArray(Charsets.UTF_8)
}

fun interface ChainFinalityVerifier {
    fun isFinal(chainSignature: String, canonicalEntry: ByteArray): Boolean
}

object WalletSettlementReconciliation {
    /** Arithmetic-only diagnostic; it must never be treated as proof that funds settled. */
    fun arithmeticallyBalanced(entries: List<SettlementEntry>): Boolean {
        if (entries.isEmpty() || entries.map { it.orderId }.distinct().size != entries.size || entries.any {
                !RoadmapPrimitives.isIdentifier(it.orderId, 96) || it.debit < 0L || it.credit < 0L ||
                    (it.debit == 0L && it.credit == 0L) || (it.debit > 0L && it.credit > 0L)
            }) return false
        val net = runCatching {
            entries.fold(0L) { total, entry -> Math.addExact(total, Math.subtractExact(entry.credit, entry.debit)) }
        }.getOrNull() ?: return false
        return net == 0L
    }

    /** Verifies each chain receipt independently before treating an arithmetic balance as finalized. */
    fun balanced(entries: List<SettlementEntry>, finalityVerifier: ChainFinalityVerifier): Boolean {
        if (!arithmeticallyBalanced(entries)) return false
        return entries.filter { it.debit > 0L || it.credit > 0L }.all { entry ->
            val signature = entry.chainSignature?.takeIf { it.length in 32..128 } ?: return@all false
            entry.confirmed && runCatching {
                finalityVerifier.isFinal(signature, entry.canonicalPayload())
            }.getOrDefault(false)
        }
    }

    /** Old boolean-only checks are deliberately not sufficient to authorize a release. */
    @Deprecated("Supply a trusted chain finality verifier")
    fun balanced(entries: List<SettlementEntry>): Boolean = false
}
