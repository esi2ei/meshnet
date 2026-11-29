package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test
class VpnProcessDeathRecoveryTest { @Test fun processDeathNeverRestoresVpnWithoutFreshConsent() { assertEquals(VpnSessionState.NEEDS_CONSENT, VpnConsentPolicy.recoverAfterProcessDeath()) } }
