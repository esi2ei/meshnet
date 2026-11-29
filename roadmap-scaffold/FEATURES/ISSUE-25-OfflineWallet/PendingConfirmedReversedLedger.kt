package com.meshnet.app.roadmap


enum class WalletEntryState { PENDING, CONFIRMED, REVERSED }

data class WalletLedgerEntry(
    val entryId: String,
    val amount: Long,
    val state: WalletEntryState,
    val sequence: Long,
    val referenceId: String
)

data class WalletFinalityProof(
    val entryId: String,
    val referenceId: String,
    val sequence: Long,
    val chainSignature: String,
    val confirmedAt: Long,
    val authorityId: String,
    val signature: ByteArray
) {
    fun canonicalPayload(): ByteArray = listOf(
        "meshnet.wallet.finality.v1", entryId, referenceId, sequence.toString(),
        chainSignature, confirmedAt.toString(), authorityId
    ).joinToString("|").toByteArray(Charsets.UTF_8)
}

fun interface WalletFinalityProofVerifier {
    fun verify(proof: WalletFinalityProof, canonicalPayload: ByteArray): Boolean
}

class PendingConfirmedReversedLedger {
    /** Reversal may be recorded locally; confirmation requires externally verifiable finality proof. */
    fun transition(
        entry: WalletLedgerEntry,
        next: WalletEntryState,
        expectedSequence: Long,
        proof: WalletFinalityProof? = null,
        verifier: WalletFinalityProofVerifier? = null
    ): WalletLedgerEntry? {
        if (!valid(entry) || entry.sequence != expectedSequence || entry.sequence == Long.MAX_VALUE ||
            next == entry.state || !RoadmapPrimitives.isIdentifier(entry.referenceId, 96)) return null
        val allowed = when (entry.state) {
            WalletEntryState.PENDING -> setOf(WalletEntryState.CONFIRMED, WalletEntryState.REVERSED)
            WalletEntryState.CONFIRMED -> setOf(WalletEntryState.REVERSED)
            WalletEntryState.REVERSED -> emptySet()
        }
        if (next !in allowed) return null
        if (next == WalletEntryState.CONFIRMED) {
            val finality = proof ?: return null
            val authority = verifier ?: return null
            if (finality.entryId != entry.entryId || finality.referenceId != entry.referenceId ||
                finality.sequence != expectedSequence || finality.chainSignature.length !in 32..128 ||
                finality.confirmedAt <= 0L || !RoadmapPrimitives.isIdentifier(finality.authorityId, 64) ||
                finality.signature.size !in 8..128) return null
            val canonical = finality.canonicalPayload()
            if (!runCatching { authority.verify(finality, canonical) }.getOrDefault(false)) return null
        } else if (proof != null) {
            return null
        }
        return entry.copy(state = next, sequence = entry.sequence + 1L)
    }

    private fun valid(entry: WalletLedgerEntry): Boolean =
        RoadmapPrimitives.isIdentifier(entry.entryId, 96) && entry.amount in 1..MAX_LOCAL_VOUCHER_AMOUNT &&
            entry.sequence > 0L && RoadmapPrimitives.isIdentifier(entry.referenceId, 96)

    companion object {
        const val MAX_LOCAL_VOUCHER_AMOUNT = 9_000_000_000_000L
    }
}
