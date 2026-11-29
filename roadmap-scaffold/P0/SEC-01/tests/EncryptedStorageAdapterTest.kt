package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import javax.crypto.KeyGenerator

class EncryptedStorageAdapterTest {
    @Test fun aesGcmEnvelopeAuthenticatesAssociatedData() {
        val generator = KeyGenerator.getInstance("AES"); generator.init(256)
        val cipher = AesGcmAuthenticatedBlobCipher(generator.generateKey())
        val plain = "private membership record".toByteArray()
        val encrypted = cipher.encrypt(plain, "group-a".toByteArray())!!
        assertArrayEquals(plain, cipher.decrypt(encrypted, "group-a".toByteArray()))
        assertNull(cipher.decrypt(encrypted, "group-b".toByteArray()))
        val tampered = encrypted.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        assertNull(cipher.decrypt(tampered, "group-a".toByteArray()))
    }

    @Test fun atRestKeyAliasesAreScopedByGroup() {
        val aliases=mutableSetOf<String>()
        val generator=KeyGenerator.getInstance("AES"); generator.init(256)
        val factory=AndroidAtRestCipherFactory(DatabaseKeyProvider { alias -> aliases += alias; generator.generateKey() })
        assertNotNull(factory.forGroup("a".repeat(64)))
        assertNotNull(factory.forGroup("b".repeat(64)))
        assertEquals(2,aliases.size)
        assertTrue(factory.forGroup("invalid") == null)
    }

    @Test fun atomicBlobStoreRejectsPathTraversal() {
        val dir = Files.createTempDirectory("meshnet-blob-test").toFile()
        try {
            val store = FileAtomicBlobPersistence(dir)
            assertFalse(store.writeAtomically("../escape", byteArrayOf(1)))
            assertTrue(store.writeAtomically("record_1", byteArrayOf(1,2,3)))
            assertArrayEquals(byteArrayOf(1,2,3), store.read("record_1"))
        } finally { dir.deleteRecursively() }
    }
}
