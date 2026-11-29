package com.meshnet.app.roadmap


data class WalletNetworkContext(val cluster: String, val mintAddress: String, val confirmedMint: Boolean, val userConfirmed: Boolean)
object ClusterMintConfirmation {
    const val DEVNET_USDC_MINT = "4zMMC9srt5Ri5X14GAgXhaHii3GnPAEERYPJgZJDncDU"
    const val MAINNET_USDC_MINT = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
    fun valid(context: WalletNetworkContext): Boolean = context.userConfirmed && context.confirmedMint && when(context.cluster) { "devnet" -> context.mintAddress == DEVNET_USDC_MINT; "mainnet-beta" -> context.mintAddress == MAINNET_USDC_MINT; else -> false }
}
