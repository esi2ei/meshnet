package com.meshnet.app.roadmap

data class LocalReceiptIdentity(val memberId: String, val publicKey: String)
fun interface LocalReceiptIdentityProvider { fun current(): LocalReceiptIdentity? }

/** Binds a receiver receipt to the authenticated local identity and sends it only to the snapshot sender. */
class PerMemberGroupReceiptEmitter(
    private val identityProvider: LocalReceiptIdentityProvider,
    private val transport: PerMemberReceiptTransport,
    private val now: () -> Long = System::currentTimeMillis
) : GroupReceiptEmitter {
    override fun persistAndSend(frame: ProtocolV7Frame, snapshot: ImmutableGroupSnapshot, localMemberId: String): Boolean {
        val identity=runCatching { identityProvider.current() }.getOrNull() ?: return false
        if (identity.memberId != localMemberId || !RoadmapPrimitives.isIdentifier(localMemberId,64)) return false
        val recipient=snapshot.recipients.singleOrNull { it.memberId==localMemberId } ?: return false
        if (recipient.publicKey != identity.publicKey || frame.origin != snapshot.senderId || frame.groupId != snapshot.groupId ||
            frame.messageId != snapshot.messageId || frame.snapshotDigest != snapshot.digest) return false
        return transport.createAndSend(frame.origin,frame.groupId,frame.messageId,snapshot.digest,localMemberId,identity.publicKey,"DELIVERED",now())
    }
}
