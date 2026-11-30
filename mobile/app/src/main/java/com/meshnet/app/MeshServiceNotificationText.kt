package com.meshnet.app

/**
 * Separates in-app event content from text rendered outside the app by the foreground
 * notification. Private group-message content may be shown in the active UI, but the
 * notification shade must only receive a generic alert.
 */
internal object MeshServiceNotificationText {
    const val PRIVATE_GROUP_MESSAGE = "New encrypted group message received"
    const val PRIVATE_GROUP_ACTIVITY = "Private group activity"

    fun forEvent(
        message: String,
        containsPrivateContent: Boolean = false,
        privateGroupMessage: Boolean = false
    ): String = when {
        privateGroupMessage -> PRIVATE_GROUP_MESSAGE
        containsPrivateContent -> PRIVATE_GROUP_ACTIVITY
        else -> message.take(80)
    }
}
