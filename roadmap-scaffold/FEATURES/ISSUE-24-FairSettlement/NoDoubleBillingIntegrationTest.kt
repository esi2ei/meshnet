package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test
class NoDoubleBillingIntegrationTest {
    @Test fun sameOrderCannotBeSettledWithoutBothMatchingSignatures() {
        val a=SettlementConsent("o","buyer",10,"a".repeat(64),true)
        val b=SettlementConsent("o","provider",10,"a".repeat(64),false)
        assertFalse(DualSignatureExchange.releasable("o",a,b))
    }
    @Test fun receiverCannotBillMoreThanDeliveredBytes() { assertNull(ReceiverPayloadAccounting.payable(PayloadUsage("t",10,11,true))) }
}
