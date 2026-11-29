package com.meshnet.app.roadmap

import com.meshnet.app.MeshDeviceIdentity

/** Bridges the existing non-exportable Android Keystore identity into the roadmap signatures. */
internal class AndroidIdentityRoadmapAdapter(private val identity: MeshDeviceIdentity) :
    GroupSnapshotSigner,
    GroupSnapshotSignatureVerifier,
    ReceiptSigner,
    MemberReceiptSignatureVerifier,
    V7FrameSigner,
    V7OriginVerifier {

    override fun sign(domain: String, canonicalPayload: ByteArray): ByteArray =
        identity.signDetachedBytes(domain, canonicalPayload)

    override fun verify(
        senderId: String,
        senderPublicKey: String,
        domain: String,
        canonicalPayload: ByteArray,
        signature: ByteArray
    ): Boolean = MeshDeviceIdentity.verifyDetachedBytes(
        senderPublicKey, senderId, domain, canonicalPayload, signature
    )

    override fun verify(frame: ProtocolV7Frame): Boolean = MeshDeviceIdentity.verifyDetachedBytes(
        frame.deviceKey, frame.origin, "meshnet-group-frame-v7", frame.signatureTranscript(), frame.signature
    )
}

/** Separate adapter avoids ambiguous named-argument contracts between verifier interfaces. */
internal class AndroidCapabilityIdentityAdapter(private val identity: MeshDeviceIdentity) :
    CapabilityAnnouncementSigner, CapabilityAnnouncementVerifier {
    override fun sign(domain: String, canonicalPayload: ByteArray): ByteArray =
        identity.signDetachedBytes(domain, canonicalPayload)

    override fun verify(
        memberId: String,
        publicKey: String,
        domain: String,
        canonicalPayload: ByteArray,
        signature: ByteArray
    ): Boolean = MeshDeviceIdentity.verifyDetachedBytes(
        publicKey, memberId, domain, canonicalPayload, signature
    )
}

/** Uses the existing shared group key; no ratchet or forward secrecy is implied. */
class AndroidMeshCryptoV7PayloadCipher(private val crypto: com.meshnet.app.MeshCrypto) : V7GroupPayloadCipher {
    override fun encrypt(nonce: ByteArray, plaintext: ByteArray, associatedData: ByteArray): ByteArray? =
        runCatching { crypto.encryptBytes(plaintext, nonce, associatedData) }.getOrNull()

    override fun decrypt(nonce: ByteArray, ciphertext: ByteArray, associatedData: ByteArray): ByteArray? =
        runCatching { crypto.decryptBytes(nonce, ciphertext, associatedData) }.getOrNull()
}
