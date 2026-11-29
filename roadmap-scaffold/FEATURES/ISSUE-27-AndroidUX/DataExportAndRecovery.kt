package com.meshnet.app.roadmap


data class ExportPolicy(val includeMessages: Boolean, val includePublicIdentity: Boolean, val includePrivateKeys: Boolean, val encrypted: Boolean, val userConfirmed: Boolean)
object DataExportAndRecovery {
    fun allowed(policy: ExportPolicy): Boolean = policy.userConfirmed && policy.encrypted && !policy.includePrivateKeys && (policy.includeMessages || policy.includePublicIdentity)
}
