package com.meshnet.app.roadmap


/** v6 remains a separate best-effort path. A generic v6 ACK can never satisfy a v7 group receipt. */
object V6Interoperability {
    enum class Action { DIRECT_UNICAST, BEST_EFFORT_BROADCAST, GROUP_RECEIPT, RELIABLE_GROUP_SEND }
    fun allowed(action: Action, explicitUserChoice: Boolean, hasV7Snapshot: Boolean): Boolean = when (action) {
        Action.DIRECT_UNICAST -> explicitUserChoice
        Action.BEST_EFFORT_BROADCAST -> explicitUserChoice && !hasV7Snapshot
        Action.GROUP_RECEIPT, Action.RELIABLE_GROUP_SEND -> false
    }
    fun genericAckCanRetireBroadcast(): Boolean = false
}
