package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test
class TransactionConfirmationTest {
    @Test fun unknownClusterOrMintIsRejected() { assertFalse(ClusterMintConfirmation.valid(WalletNetworkContext("unknown","mint",true,true))) }
}
