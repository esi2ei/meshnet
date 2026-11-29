package com.meshnet.app.roadmap


enum class ServiceSessionState { STOPPED, STARTING, CONNECTED, PAUSED, NEEDS_CONSENT }
object ServiceLifecyclePolicy {
    fun canStartForeground(notificationChannelReady: Boolean, userInitiated: Boolean): Boolean = notificationChannelReady && userInitiated
    fun onBackgroundRestricted(state: ServiceSessionState) = if (state == ServiceSessionState.CONNECTED) ServiceSessionState.PAUSED else state
}
enum class VpnSessionState { STOPPED, ACTIVE, NEEDS_CONSENT }
enum class VpnConsentEvent { GRANTED, REVOKED, PROCESS_DIED }
object VpnConsentPolicy {
    fun transition(state: VpnSessionState, event: VpnConsentEvent): VpnSessionState = when (state to event) {
        VpnSessionState.STOPPED to VpnConsentEvent.GRANTED,
        VpnSessionState.NEEDS_CONSENT to VpnConsentEvent.GRANTED -> VpnSessionState.ACTIVE
        VpnSessionState.ACTIVE to VpnConsentEvent.REVOKED -> VpnSessionState.STOPPED
        VpnSessionState.ACTIVE to VpnConsentEvent.PROCESS_DIED -> VpnSessionState.NEEDS_CONSENT
        else -> state
    }
    fun recoverAfterProcessDeath() = VpnSessionState.NEEDS_CONSENT
}
