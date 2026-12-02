package com.meshnet.app

/** Accept only named, WPA-protected local hotspots. Open networks are rejected. */
internal object MeshLocalHotspotPolicy {
    fun hasProtectedCredentials(ssid: String, passphrase: String): Boolean =
        ssid.isNotBlank() && passphrase.length in 8..63
}
