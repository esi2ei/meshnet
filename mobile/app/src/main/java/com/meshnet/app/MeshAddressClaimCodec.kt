package com.meshnet.app

/** Canonical signed payload for a group-scoped IPv4 address lease announcement. */
internal object MeshAddressClaimCodec {
    const val SIGNATURE_DOMAIN = "meshnet.ipv4.address-claim.v1"

    fun canonicalPayload(
        groupId: String,
        nodeId: String,
        address: String,
        generation: Long,
        issuedAt: Long,
        expiresAt: Long,
        keyFingerprint: String
    ): ByteArray {
        require(groupId.matches(Regex("[a-f0-9]{64}")))
        require(nodeId.matches(Regex("[A-Za-z0-9_-]{16,32}")))
        require(MeshIpAddress.isOverlayAddress(address))
        require(generation > 0L && issuedAt > 0L && expiresAt > issuedAt)
        require(keyFingerprint.matches(Regex("[a-f0-9]{64}")))
        return buildString {
            append("meshnet-ipv4-address-claim-v1\n")
            append(groupId).append('\n')
            append(nodeId).append('\n')
            append(address).append('\n')
            append(generation).append('\n')
            append(issuedAt).append('\n')
            append(expiresAt).append('\n')
            append(keyFingerprint).append('\n')
        }.toByteArray(Charsets.UTF_8)
    }
}
