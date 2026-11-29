package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test

class PrivateDnsAndCaptivePortalTest {
    @Test fun fallbackOnlyOnTruncationOrRetryableTransportFailure() {
        assertTrue(DnsFallbackPolicy.mayTryTcp(DnsOutcome.TRUNCATED))
        assertTrue(DnsFallbackPolicy.mayTryTcp(DnsOutcome.TIMEOUT))
        assertFalse(DnsFallbackPolicy.mayTryTcp(DnsOutcome.NXDOMAIN))
        assertFalse(DnsFallbackPolicy.mayTryTcp(DnsOutcome.PRIVATE_DNS_FAILURE))
    }
}
