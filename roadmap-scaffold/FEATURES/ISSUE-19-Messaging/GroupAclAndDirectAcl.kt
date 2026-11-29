package com.meshnet.app.roadmap


enum class MessageAction { SEND, EDIT, DELETE, ATTACH, INVITE }
data class ConversationAcl(val conversationId: String, val group: Boolean, val ownerId: String, val members: Set<String>, val moderators: Set<String>, val directPeer: String?)
object GroupAclAndDirectAcl {
    fun allowed(acl: ConversationAcl, actor: String, action: MessageAction): Boolean {
        if (!RoadmapPrimitives.isIdentifier(actor,64) || actor !in acl.members) return false
        if (!acl.group) return acl.directPeer == actor && action in setOf(MessageAction.SEND, MessageAction.ATTACH)
        return when(action) {
            MessageAction.SEND, MessageAction.ATTACH -> true
            MessageAction.INVITE -> actor == acl.ownerId || actor in acl.moderators
            MessageAction.EDIT, MessageAction.DELETE -> actor == acl.ownerId || actor in acl.moderators
        }
    }
}
