package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test

class GroupDeliveryProgressProjectionTest {
    @Test fun unconfirmedRecipientsAreNotDescribedAsOfflineOrDelivered() {
        val row = GroupDeliveryProgressRecord(
            messageId = "msg_001", state = GroupDeliveryState.QUEUED,
            createdAt = 1_000L, expiresAt = 60_000L, attempts = 0,
            totalRecipients = 2, acceptedRecipients = 0, deliveredRecipients = 0, readRecipients = 0,
            members = listOf(
                GroupRecipientProgressRecord("peer_a", null, null),
                GroupRecipientProgressRecord("peer_b", null, null)
            )
        )
        assertEquals("Queued; no recipient receipt confirmed", row.truthfulLabel())
        assertFalse(row.truthfulLabel().contains("offline", ignoreCase = true))
        assertFalse(row.truthfulLabel().contains("delivered", ignoreCase = true))
    }

    @Test fun partialAndTerminalLabelsDoNotOverstateDelivery() {
        val partial = GroupDeliveryProgressRecord(
            "msg_002", GroupDeliveryState.PARTIAL, 1_000L, 60_000L, 1,
            2, 1, 1, 0, listOf(
                GroupRecipientProgressRecord("peer_a", "DELIVERED", 2_000L),
                GroupRecipientProgressRecord("peer_b", null, null)
            )
        )
        assertEquals("Delivered to 1 of 2 recorded recipients", partial.truthfulLabel())
        val expired = partial.copy(state = GroupDeliveryState.EXPIRED)
        assertEquals("Expired after partial delivery: 1 of 2 recipients confirmed", expired.truthfulLabel())
        val queued = partial.copy(state = GroupDeliveryState.QUEUED, attempts = 0, acceptedRecipients = 0, deliveredRecipients = 0, readRecipients = 0, members = listOf(
            GroupRecipientProgressRecord("peer_a", null, null), GroupRecipientProgressRecord("peer_b", null, null)
        ))
        val cancelled = queued.copy(state = GroupDeliveryState.CANCELLED)
        assertEquals("Cancelled before dispatch; no delivery receipt confirmed", cancelled.truthfulLabel())
    }

    @Test fun progressModelRejectsEmptyOrDuplicateRecipientSnapshots() {
        assertThrows(IllegalArgumentException::class.java) {
            GroupDeliveryProgressRecord("msg_empty", GroupDeliveryState.QUEUED, 1_000L, 60_000L, 0, 0, 0, 0, 0, emptyList())
        }
        assertThrows(IllegalArgumentException::class.java) {
            GroupDeliveryProgressRecord(
                "msg_duplicate", GroupDeliveryState.QUEUED, 1_000L, 60_000L, 0, 2, 0, 0, 0,
                listOf(GroupRecipientProgressRecord("peer_a", null, null), GroupRecipientProgressRecord("peer_a", null, null))
            )
        }
    }

    @Test fun progressModelRejectsAggregateCountsThatDisagreeWithMemberRows() {
        assertThrows(IllegalArgumentException::class.java) {
            GroupDeliveryProgressRecord(
                "msg_mismatch", GroupDeliveryState.PARTIAL, 1_000L, 60_000L, 1,
                2, 1, 0, 0, listOf(
                    GroupRecipientProgressRecord("peer_a", "DELIVERED", 2_000L),
                    GroupRecipientProgressRecord("peer_b", null, null)
                )
            )
        }
    }

    @Test fun progressModelRejectsDeliveryClaimsThatDisagreeWithReceiptCounts() {
        assertThrows(IllegalArgumentException::class.java) {
            GroupDeliveryProgressRecord(
                "msg_false_complete", GroupDeliveryState.DELIVERED_TO_SNAPSHOT, 1_000L, 60_000L, 1,
                2, 1, 1, 0, listOf(
                    GroupRecipientProgressRecord("peer_a", "DELIVERED", 2_000L),
                    GroupRecipientProgressRecord("peer_b", null, null)
                )
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            GroupDeliveryProgressRecord(
                "msg_false_cancel", GroupDeliveryState.CANCELLED, 1_000L, 60_000L, 1,
                2, 1, 1, 0, listOf(
                    GroupRecipientProgressRecord("peer_a", "DELIVERED", 2_000L),
                    GroupRecipientProgressRecord("peer_b", null, null)
                )
            )
        }
    }

    @Test fun progressModelRejectsImpossibleCounters() {
        assertThrows(IllegalArgumentException::class.java) {
            GroupDeliveryProgressRecord(
                "msg_003", GroupDeliveryState.PARTIAL, 1_000L, 60_000L, 1,
                2, 0, 1, 0, listOf(
                    GroupRecipientProgressRecord("peer_a", "DELIVERED", 2_000L),
                    GroupRecipientProgressRecord("peer_b", null, null)
                )
            )
        }
    }
}
