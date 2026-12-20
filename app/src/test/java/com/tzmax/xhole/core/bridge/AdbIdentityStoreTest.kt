package com.tzmax.xhole.core.bridge

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Files

class AdbIdentityStoreTest {

    @Test
    fun getOrCreate_generatesValidSelfSignedCertAndPersistsAcrossCalls() {
        val tempDir = Files.createTempDirectory("adb_identity_test").toFile()
        try {
            val first = AdbIdentityStore.getOrCreate(tempDir)
            first.certificate.checkValidity()
            first.certificate.verify(first.certificate.publicKey)
            assertEquals("RSA", first.privateKey.algorithm)

            val reloaded = AdbIdentityStore.getOrCreate(tempDir)
            assertArrayEquals(first.privateKey.encoded, reloaded.privateKey.encoded)
            assertArrayEquals(first.certificate.encoded, reloaded.certificate.encoded)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
