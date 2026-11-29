package com.meshnet.app.roadmap

/** Capabilities that are never optional for the signed v7 group-delivery path. */
object V7CapabilityProfile {
    const val PROTOCOL_VERSION = 7
    const val FRAME_FEATURE = "group-frame-v7"
    const val SNAPSHOT_FEATURE = "signed-group-snapshot-v7"
    const val PREVIEW_FEATURE = "group-delivery-v7-preview-disabled"
    const val PER_MEMBER_RECEIPT_FEATURE = "per-member-signed-receipts-v7"
    const val DURABLE_RECEIVE_FEATURE = "durable-group-receive-v7"
    val REQUIRED_FEATURES = setOf(
        FRAME_FEATURE,
        SNAPSHOT_FEATURE,
        PER_MEMBER_RECEIPT_FEATURE,
        DURABLE_RECEIVE_FEATURE
    )
}
