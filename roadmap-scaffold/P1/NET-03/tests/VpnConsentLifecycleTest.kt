package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test
class VpnConsentLifecycleTest { @Test fun revocationAlwaysStopsVpn() { assertEquals(VpnSessionState.STOPPED, VpnConsentPolicy.transition(VpnSessionState.ACTIVE, VpnConsentEvent.REVOKED)) } }
