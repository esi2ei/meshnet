package com.meshnet.app.roadmap


import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** Shared, dependency-free primitives for roadmap modules. No network or global mutable state. */
object RoadmapPrimitives {
    private val random = SecureRandom()
    fun isIdentifier(value: String, max: Int = 96): Boolean =
        value.length in 1..max && value.matches(Regex("[A-Za-z0-9_-]+"))
    fun isSha256(value: String): Boolean = value.matches(Regex("[a-f0-9]{64}"))
    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }
    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)
    fun randomBytes(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)
    fun randomId(size: Int = 24): String = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes(size))
    fun utf8(value: String): ByteArray = value.toByteArray(Charsets.UTF_8)
    fun writeLengthPrefixed(buffer: java.io.DataOutputStream, value: ByteArray, max: Int) {
        require(value.size <= max) { "Field exceeds maximum length" }
        buffer.writeInt(value.size)
        buffer.write(value)
    }
}

fun interface RoadmapClock { fun nowMillis(): Long }
object SystemRoadmapClock : RoadmapClock { override fun nowMillis(): Long = System.currentTimeMillis() }

sealed class RoadmapDecision<out T> {
    data class Accepted<T>(val value: T) : RoadmapDecision<T>()
    data class Rejected(val reason: String) : RoadmapDecision<Nothing>()
}

/** Atomic persistence boundary. Implementations must make the callback all-or-nothing. */
interface RoadmapAtomicStore<K, V> {
    fun <R> transaction(block: MutableMap<K, V>.() -> R): R
}

class InMemoryRoadmapAtomicStore<K, V> : RoadmapAtomicStore<K, V> {
    private val lock = Any()
    private val rows = linkedMapOf<K, V>()
    override fun <R> transaction(block: MutableMap<K, V>.() -> R): R = synchronized(lock) {
        val staged = LinkedHashMap(rows)
        val result = staged.block()
        rows.clear(); rows.putAll(staged)
        result
    }
}
