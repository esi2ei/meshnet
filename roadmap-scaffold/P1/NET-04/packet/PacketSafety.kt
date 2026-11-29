package com.meshnet.app.roadmap


data class FragmentRecord(val packetId: String, val index: Int, val count: Int, val payloadHash: String, val expiresAt: Long)
object FragmentAssemblyPolicy {
    fun acceptDuplicate(old: FragmentRecord, incoming: FragmentRecord): Boolean = old.packetId == incoming.packetId && old.index == incoming.index && old.count == incoming.count && old.payloadHash == incoming.payloadHash && old.expiresAt == incoming.expiresAt
}
object PacketBounds { fun accepts(length: Int, mtu: Int): Boolean = length in 20..mtu && mtu in 576..9000 }
object RouteSafety {
    fun accept(hops: List<String>, expiresAt: Long, now: Long): Boolean = hops.isNotEmpty() && hops.size <= 16 && hops.distinct().size == hops.size && expiresAt > now && hops.all { RoadmapPrimitives.isIdentifier(it,64) }
}
