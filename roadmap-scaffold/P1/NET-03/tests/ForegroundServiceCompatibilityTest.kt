package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test
class ForegroundServiceCompatibilityTest { @Test fun missingForegroundNotificationChannelBlocksServiceStart() { assertFalse(ServiceLifecyclePolicy.canStartForeground(false, true)) } }
