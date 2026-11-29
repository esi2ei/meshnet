package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test
class AuthorizationRestoreTest {
    @Test fun restoreDoesNotEnableMainnetByDefault() { assertEquals("devnet",NoMainnetByDefaultGuard.defaultCluster()); assertFalse(NoMainnetByDefaultGuard.canUseMainnet(false,true)) }
}
