package com.meshnet.app

/**
 * Separates in-app event content from text rendered outside the app by the foreground
 * notification. Private group-message content may be shown in the active UI, but the
 * notification shade must only receive a generic alert.
 */
internal object MeshServiceNotificationText {
    const val PRIVATE_GROUP_MESSAGE = "New encrypted group message received"

    fun forEvent(message: String, containsPrivateContent: Boolean = false): String =
        if (containsPrivateContent) PRIVATE_GROUP_MESSAGE else message.take(80)
}
