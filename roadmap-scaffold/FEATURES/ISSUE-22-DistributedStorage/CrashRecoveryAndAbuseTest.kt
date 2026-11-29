package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test
class CrashRecoveryAndAbuseTest {
    @Test fun storageCannotExceedQuota() { assertFalse(QuotaExpiryAndBackup.canStore(StorageQuota("a",100,90,1000),11,1)) }
    @Test fun backupNeverIncludesPrivateKeys() { assertFalse(QuotaExpiryAndBackup.backupAllowed(true,true,true)) }
}
