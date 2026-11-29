package com.meshnet.app

/**
 * Orders durable bridge inbox side effects so a frame is never marked as relayed before
 * the local router has accepted it. If the replay-marker write fails after dispatch,
 * the encrypted inbox event is deliberately left pending; router-level durable dedup makes
 * the next delivery attempt safe.
 */
internal object MeshGlobalBridgeInboxGate {
    enum class Result { ALREADY_SEEN, DELIVERED, REJECTED, RETRY_LATER }

    fun consume(
        isSeen: () -> Boolean,
        dispatch: () -> Boolean,
        markSeen: () -> Boolean,
        acknowledge: () -> Unit
    ): Result {
        val seen = try {
            isSeen()
        } catch (_: Exception) {
            return Result.RETRY_LATER
        }
        if (seen) {
            return try {
                acknowledge()
                Result.ALREADY_SEEN
            } catch (_: Exception) {
                Result.RETRY_LATER
            }
        }

        val accepted = try {
            dispatch()
        } catch (_: Exception) {
            return Result.RETRY_LATER
        }
        if (!accepted) {
            // Authentication/format failures are permanent for this immutable E2EE event.
            return try {
                acknowledge()
                Result.REJECTED
            } catch (_: Exception) {
                Result.RETRY_LATER
            }
        }

        val persisted = try {
            markSeen()
        } catch (_: Exception) {
            false
        }
        if (!persisted) return Result.RETRY_LATER

        return try {
            acknowledge()
            Result.DELIVERED
        } catch (_: Exception) {
            // The marker is durable, so a replay will only acknowledge and will not dispatch.
            Result.RETRY_LATER
        }
    }
}
