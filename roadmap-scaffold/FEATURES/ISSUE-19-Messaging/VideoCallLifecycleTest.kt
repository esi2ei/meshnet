package com.meshnet.app.roadmap

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoCallLifecycleTest {
    @Test fun outgoingCallTracksMediaConnectionRecoveryAndHangup() {
        var state = VideoCallLifecycle.transition(CallState.IDLE, CallEvent.OUTGOING)
        assertEquals(CallState.CONNECTING, state)
        state = VideoCallLifecycle.transition(state, CallEvent.CONNECTED)
        assertEquals(CallState.ACTIVE, state)
        state = VideoCallLifecycle.transition(state, CallEvent.LINK_LOST)
        assertEquals(CallState.RECONNECTING, state)
        state = VideoCallLifecycle.transition(state, CallEvent.LINK_RESTORED)
        assertEquals(CallState.ACTIVE, state)
        state = VideoCallLifecycle.transition(state, CallEvent.HANGUP)
        assertEquals(CallState.ENDED, state)
    }

    @Test fun acceptedIncomingCallAndFailureHaveTerminalStates() {
        var state = VideoCallLifecycle.transition(CallState.IDLE, CallEvent.INCOMING)
        assertEquals(CallState.RINGING, state)
        state = VideoCallLifecycle.transition(state, CallEvent.ACCEPT)
        assertEquals(CallState.CONNECTING, state)
        state = VideoCallLifecycle.transition(state, CallEvent.FAILURE)
        assertEquals(CallState.FAILED, state)
        assertEquals(CallState.FAILED, VideoCallLifecycle.transition(state, CallEvent.HANGUP))
    }

    @Test fun unsupportedEventsDoNotMutateState() {
        assertEquals(CallState.IDLE, VideoCallLifecycle.transition(CallState.IDLE, CallEvent.CONNECTED))
        assertEquals(CallState.ENDED, VideoCallLifecycle.transition(CallState.ENDED, CallEvent.LINK_RESTORED))
    }
}
