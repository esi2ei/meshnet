package com.meshnet.app.roadmap

/**
 * UI-neutral state model for the live one-to-one WebRTC call.
 * It describes observed lifecycle state; it does not promise automatic ICE repair.
 */
enum class CallState { IDLE, RINGING, CONNECTING, ACTIVE, RECONNECTING, ENDED, FAILED }
enum class CallEvent {
    INCOMING, ACCEPT, OUTGOING, CONNECTED, LINK_LOST, LINK_RESTORED,
    REJECT, HANGUP, TIMEOUT, FAILURE
}

object VideoCallLifecycle {
    fun transition(state: CallState, event: CallEvent): CallState = when (state to event) {
        CallState.IDLE to CallEvent.INCOMING -> CallState.RINGING
        CallState.IDLE to CallEvent.OUTGOING -> CallState.CONNECTING
        CallState.RINGING to CallEvent.ACCEPT -> CallState.CONNECTING
        CallState.RINGING to CallEvent.REJECT,
        CallState.RINGING to CallEvent.TIMEOUT,
        CallState.IDLE to CallEvent.HANGUP -> CallState.ENDED
        CallState.CONNECTING to CallEvent.CONNECTED,
        CallState.RECONNECTING to CallEvent.LINK_RESTORED -> CallState.ACTIVE
        CallState.CONNECTING to CallEvent.TIMEOUT,
        CallState.CONNECTING to CallEvent.FAILURE,
        CallState.ACTIVE to CallEvent.FAILURE,
        CallState.RECONNECTING to CallEvent.FAILURE -> CallState.FAILED
        CallState.ACTIVE to CallEvent.LINK_LOST -> CallState.RECONNECTING
        CallState.ACTIVE to CallEvent.HANGUP,
        CallState.RECONNECTING to CallEvent.HANGUP,
        CallState.CONNECTING to CallEvent.HANGUP -> CallState.ENDED
        else -> state
    }
}
