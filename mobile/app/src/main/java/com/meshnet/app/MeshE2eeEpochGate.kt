package com.meshnet.app

/** Pure state policy for a sender's Megolm epoch; safe to exercise without Android/JNI. */
internal object MeshE2eeEpochGate {
    fun pending(sessionId: String, rosterFingerprint: String): String {
        require(sessionId.isNotBlank() && rosterFingerprint.matches(Regex("[0-9a-f]{64}")))
        return "PENDING:$sessionId:$rosterFingerprint"
    }

    fun ready(sessionId: String, rosterFingerprint: String): String {
        require(sessionId.isNotBlank() && rosterFingerprint.matches(Regex("[0-9a-f]{64}")))
        return "READY:$sessionId:$rosterFingerprint"
    }

    fun canSend(status: String?, currentRosterFingerprint: String): Boolean =
        status?.startsWith("READY:") == true && status.endsWith(":$currentRosterFingerprint")

    fun canResume(status: String?, currentRosterFingerprint: String): Boolean =
        status?.let { (it.startsWith("PENDING:") || it.startsWith("READY:")) && it.endsWith(":$currentRosterFingerprint") } == true

    fun mustRotate(savedRosterFingerprint: String?, currentRosterFingerprint: String): Boolean =
        savedRosterFingerprint != currentRosterFingerprint
}
