package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test
class OemBackgroundRestrictionTest { @Test fun backgroundRestrictionMovesSessionToPausedNotConnected() { assertEquals(ServiceSessionState.PAUSED, ServiceLifecyclePolicy.onBackgroundRestricted(ServiceSessionState.CONNECTED)) } }
