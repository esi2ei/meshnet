package com.meshnet.app.roadmap

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class FileAddressLeasePersistenceTest {
    @Test fun leaseStorePersistsAndRejectsDuplicateIpv4() {
        val dir=Files.createTempDirectory("meshnet-ip-lease").toFile()
        try {
            val persistence=FileAddressLeasePersistence(FileAtomicBlobPersistence(dir))
            val store=AddressLeaseStore(persistence) { 100L }
            assertTrue(store.reserve(AddressLease(0x6440000AL,"peer-a",1,1000)))
            assertFalse(store.reserve(AddressLease(0x6440000AL,"peer-b",1,1000)))
            assertEquals("peer-a",store.leaseFor("peer-a")?.peerId)
        } finally { dir.deleteRecursively() }
    }
    @Test fun generationsCannotRollBackOrChangeAddressAndHistorySurvivesExpiry() {
        val dir=Files.createTempDirectory("meshnet-ip-lease-generation").toFile()
        try {
            var now = 100L
            val persistence=FileAddressLeasePersistence(FileAtomicBlobPersistence(dir))
            val store=AddressLeaseStore(persistence) { now }
            assertTrue(store.reserve(AddressLease(0x6440000AL,"peer-a",3,200)))
            assertFalse(store.reserve(AddressLease(0x6440000BL,"peer-a",3,300)))
            assertFalse(store.reserve(AddressLease(0x6440000AL,"peer-a",2,300)))
            assertTrue(store.reserve(AddressLease(0x6440000AL,"peer-a",3,250)))
            // Same-generation renewals may extend but must never shorten the current lease.
            assertFalse(store.reserve(AddressLease(0x6440000AL,"peer-a",3,225)))
            now = 300L
            assertNull(store.leaseFor("peer-a"))
            assertEquals(3L, store.latestLeaseFor("peer-a")?.generation)
            assertFalse(store.reserve(AddressLease(0x6440000CL,"peer-a",3,400)))
            assertTrue(store.reserve(AddressLease(0x6440000CL,"peer-a",4,400)))
        } finally { dir.deleteRecursively() }
    }

    @Test fun expiredAddressRemainsReservedDuringReplayRetentionWindow() {
        val dir=Files.createTempDirectory("meshnet-ip-lease-retention").toFile()
        try {
            var now = 100L
            val persistence=FileAddressLeasePersistence(FileAtomicBlobPersistence(dir))
            val store=AddressLeaseStore(persistence) { now }
            val address = 0x6440000AL
            assertTrue(store.reserve(AddressLease(address,"peer-a",1,150)))
            now = 200L
            assertNull(store.leaseFor("peer-a"))
            assertFalse(store.reserve(AddressLease(address,"peer-b",1,500)))
            assertTrue(store.reserve(AddressLease(0x6440000BL,"peer-b",1,500)))
        } finally { dir.deleteRecursively() }
    }

    @Test fun nonCgnatAddressesAreRejectedAtThePersistenceBoundary() {
        val dir=Files.createTempDirectory("meshnet-ip-lease-range").toFile()
        try {
            val persistence=FileAddressLeasePersistence(FileAtomicBlobPersistence(dir))
            val store=AddressLeaseStore(persistence) { 100L }
            assertFalse(store.reserve(AddressLease(0x0A000001L,"peer-a",1,1000)))
            assertTrue(store.activeLeases().isEmpty())
        } finally { dir.deleteRecursively() }
    }
}
