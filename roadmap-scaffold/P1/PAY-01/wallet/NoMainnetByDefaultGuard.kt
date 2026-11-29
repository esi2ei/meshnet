package com.meshnet.app.roadmap


object NoMainnetByDefaultGuard {
    fun canUseMainnet(explicitBuildOptIn: Boolean, explicitUserConfirmation: Boolean): Boolean = explicitBuildOptIn && explicitUserConfirmation
    fun defaultCluster() = "devnet"
}
