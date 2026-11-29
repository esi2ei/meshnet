package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test

class DeviceOnboardingSecurityTest {
    @Test fun fingerprintChangesWhenKeyChanges() {
        val a = FingerprintVerification.fingerprint(byteArrayOf(1,2,3))!!
        assertFalse(FingerprintVerification.matches(a, byteArrayOf(1,2,4)))
    }
    @Test fun recoveryCodeDoesNotAcceptWrongValue() {
        val recovery = DeviceRecovery(); val code = recovery.createOneTimeCode(); val verifier = recovery.verifier(code)
        assertTrue(recovery.verify(code, verifier)); assertFalse(recovery.verify(code + "x", verifier))
    }
}
