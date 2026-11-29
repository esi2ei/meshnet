package com.meshnet.app

internal class MeshFrame(val kind: String) {
    fun encode(): ByteArray = byteArrayOf(1)
    companion object {
        const val KIND_MESSAGE = "MESSAGE"
        const val KIND_ACK = "ACK"
        fun decode(bytes: ByteArray): MeshFrame = MeshFrame(if (bytes.isNotEmpty()) KIND_MESSAGE else "INVALID")
    }
}
