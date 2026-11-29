package com.meshnet.app.roadmap


class NetworkGenerationTracker {
    @Volatile private var generation = 1L
    fun current(): Long = generation
    @Synchronized fun onNetworkChanged(): Long { generation += 1; return generation }
    fun isCurrent(captured: Long): Boolean = captured == generation
}
enum class DnsOutcome { ANSWER, TRUNCATED, TIMEOUT, SERVFAIL, REFUSED, NXDOMAIN, PRIVATE_DNS_FAILURE, CAPTIVE_PORTAL }
object DnsFallbackPolicy { fun mayTryTcp(outcome: DnsOutcome): Boolean = outcome == DnsOutcome.TRUNCATED || outcome == DnsOutcome.TIMEOUT }
