package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test
class PacketMtuAndMalformedFrameTest { @Test fun oversizedPacketIsRejected() { assertFalse(PacketBounds.accepts(65_536, 1500)); assertTrue(PacketBounds.accepts(1500,1500)) } }
