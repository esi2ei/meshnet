package com.meshnet.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Portable, passphrase-encrypted backup of signed membership history for one group.
 *
 * The bundle intentionally contains public signed JOIN/LEAVE records only. It does not contain
 * device private keys, group credentials, sync cursors, messages or owner authority.
 */
internal object MeshGroupMembershipBackupCodec {
    private const val FORMAT = "meshnet-group-membership-history-v1"
    private const val MAGIC_TEXT = "MNETMEM1"
    private val MAGIC = MAGIC_TEXT.toByteArray(Charsets.US_ASCII)
    private const val VERSION = 1
    private const val DEFAULT_ITERATIONS = 310_000
    private const val MIN_ITERATIONS = 210_000
    private const val MAX_ITERATIONS = 600_000
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val TAG_BYTES = 16
    private const val KEY_BITS = 256
    private const val TAG_BITS = 128
    private const val MIN_PASSPHRASE_CHARS = 12
    private const val MAX_PASSPHRASE_CHARS = 256
    private const val MAX_EVENTS = 10_000
    private const val MAX_PLAINTEXT_BYTES = 2 * 1024 * 1024
    private const val HEADER_BYTES = 8 + 4 + 4 + 4 + SALT_BYTES + 4 + NONCE_BYTES + 4
    private const val MAX_ENCODED_BYTES = HEADER_BYTES + MAX_PLAINTEXT_BYTES + TAG_BYTES

    fun export(groupId: String, sourceEvents: List<MeshMembershipEvent>, passphrase: CharArray): ByteArray {
        require(isGroupId(groupId)) { "Invalid group ID for membership backup" }
        require(passphrase.size in MIN_PASSPHRASE_CHARS..MAX_PASSPHRASE_CHARS) {
            "Use a backup passphrase between 12 and 256 characters"
        }
        require(sourceEvents.size <= MAX_EVENTS) { "Group membership history exceeds the backup event limit" }

        val events = sourceEvents.sortedWith(compareBy<MeshMembershipEvent>({ it.memberId }, { it.counter }, { it.eventId }))
        val seen = LinkedHashMap<String, String>()
        events.forEach { event ->
            require(event.groupId == groupId && event.verify()) {
                "Membership backup contains an invalid or foreign signed event"
            }
            val encoded = event.encode()
            val prior = seen.putIfAbsent(event.eventId, encoded)
            require(prior == null || prior == encoded) {
                "Membership backup contains conflicting uses of an event ID"
            }
        }

        val payload = JSONObject()
            .put("format", FORMAT)
            .put("groupId", groupId)
            .put("createdAt", System.currentTimeMillis())
            .put("events", JSONArray().apply { events.forEach { put(it.encode()) } })
            .toString()
            .toByteArray(Charsets.UTF_8)
        require(payload.size <= MAX_PLAINTEXT_BYTES) { "Membership backup exceeds the 2 MiB size limit" }

        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val nonce = ByteArray(NONCE_BYTES).also { random.nextBytes(it) }
        val encryptedLength = payload.size + TAG_BYTES
        val header = createHeader(DEFAULT_ITERATIONS, salt, nonce, encryptedLength)
        val keyBytes = deriveKey(passphrase, salt, DEFAULT_ITERATIONS)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            cipher.updateAAD(header)
            val ciphertext = cipher.doFinal(payload)
            check(ciphertext.size == encryptedLength) { "Unexpected membership backup ciphertext size" }
            return header + ciphertext
        } finally {
            keyBytes.fill(0)
            payload.fill(0)
        }
    }

    fun import(
        expectedGroupId: String,
        encryptedBundle: ByteArray,
        passphrase: CharArray
    ): List<MeshMembershipEvent> {
        require(isGroupId(expectedGroupId)) { "Invalid current group ID" }
        require(passphrase.size in MIN_PASSPHRASE_CHARS..MAX_PASSPHRASE_CHARS) {
            "Use a backup passphrase between 12 and 256 characters"
        }
        require(encryptedBundle.size in (HEADER_BYTES + TAG_BYTES)..MAX_ENCODED_BYTES) {
            "Membership backup has an invalid size"
        }

        val plaintext = decrypt(encryptedBundle, passphrase)
        try {
            val root = try {
                JSONObject(plaintext.toString(Charsets.UTF_8))
            } catch (error: Exception) {
                throw IllegalArgumentException("Membership backup payload is malformed", error)
            }
            require(root.optString("format") == FORMAT) { "Unsupported membership backup format" }
            require(root.optString("groupId") == expectedGroupId) {
                "Membership backup belongs to a different group"
            }
            val createdAt = root.optLong("createdAt", 0L)
            require(createdAt in 1L..(System.currentTimeMillis() + 5L * 60L * 1000L)) {
                "Membership backup timestamp is invalid"
            }
            val encodedEvents = root.optJSONArray("events")
                ?: throw IllegalArgumentException("Membership backup is missing its event list")
            require(encodedEvents.length() <= MAX_EVENTS) { "Membership backup contains too many events" }

            val byId = LinkedHashMap<String, MeshMembershipEvent>()
            for (index in 0 until encodedEvents.length()) {
                val encoded = encodedEvents.getString(index)
                val event = MeshMembershipEvent.decode(encoded)
                require(event.groupId == expectedGroupId && event.verify()) {
                    "Membership backup contains an invalid signature or group binding at event $index"
                }
                val previous = byId.putIfAbsent(event.eventId, event)
                require(previous == null || previous.encode() == event.encode()) {
                    "Membership backup contains conflicting uses of an event ID"
                }
            }
            return byId.values.sortedWith(compareBy({ it.memberId }, { it.counter }, { it.eventId }))
        } finally {
            plaintext.fill(0)
        }
    }

    private fun decrypt(bundle: ByteArray, passphrase: CharArray): ByteArray {
        try {
            DataInputStream(ByteArrayInputStream(bundle)).use { input ->
                val magic = ByteArray(MAGIC.size).also(input::readFully)
                require(magic.contentEquals(MAGIC)) { "Unrecognized membership backup file" }
                val version = input.readInt()
                require(version == VERSION) { "Unsupported membership backup version" }
                val iterations = input.readInt()
                require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "Membership backup KDF parameters are invalid" }
                val saltLength = input.readInt()
                require(saltLength == SALT_BYTES) { "Membership backup salt is invalid" }
                val salt = ByteArray(saltLength).also(input::readFully)
                val nonceLength = input.readInt()
                require(nonceLength == NONCE_BYTES) { "Membership backup nonce is invalid" }
                val nonce = ByteArray(nonceLength).also(input::readFully)
                val ciphertextLength = input.readInt()
                require(ciphertextLength in TAG_BYTES..(MAX_PLAINTEXT_BYTES + TAG_BYTES)) {
                    "Membership backup ciphertext length is invalid"
                }
                require(ciphertextLength == input.available()) { "Membership backup has trailing or truncated data" }
                val ciphertext = ByteArray(ciphertextLength).also(input::readFully)
                val header = createHeader(iterations, salt, nonce, ciphertextLength)
                val keyBytes = deriveKey(passphrase, salt, iterations)
                try {
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(TAG_BITS, nonce))
                    cipher.updateAAD(header)
                    return try {
                        cipher.doFinal(ciphertext).also {
                            require(it.isNotEmpty() && it.size <= MAX_PLAINTEXT_BYTES) {
                                "Membership backup plaintext size is invalid"
                            }
                        }
                    } catch (error: Exception) {
                        throw IllegalArgumentException(
                            "Membership backup authentication failed; check the passphrase and file integrity",
                            error
                        )
                    }
                } finally {
                    keyBytes.fill(0)
                    ciphertext.fill(0)
                }
            }
        } catch (error: IllegalArgumentException) {
            throw error
        } catch (error: Exception) {
            throw IllegalArgumentException("Membership backup file is malformed", error)
        }
    }

    private fun createHeader(iterations: Int, salt: ByteArray, nonce: ByteArray, ciphertextLength: Int): ByteArray =
        ByteArrayOutputStream(HEADER_BYTES).use { bytes ->
            DataOutputStream(bytes).use { output ->
                output.write(MAGIC)
                output.writeInt(VERSION)
                output.writeInt(iterations)
                output.writeInt(salt.size)
                output.write(salt)
                output.writeInt(nonce.size)
                output.write(nonce)
                output.writeInt(ciphertextLength)
            }
            bytes.toByteArray()
        }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun isGroupId(value: String): Boolean = value.matches(Regex("[a-f0-9]{64}"))
}
