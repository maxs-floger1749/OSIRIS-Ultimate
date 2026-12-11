package com.osiris.ultimate

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class GitHubTokenStoreInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val credentialFile get() = File(context.noBackupFilesDir, "github_credential.bin")

    @Test
    fun encryptsAndReadsCredentialUsingAndroidKeystore() {
        val store = GitHubTokenStore(context)
        val token = "ghp_" + "synthetic-token-for-keystore-test".repeat(2)
        store.clear()
        try {
            store.save(token)
            assertEquals(token, store.read())
            assertFalse(credentialFile.readBytes().toString(Charsets.ISO_8859_1).contains(token))
        } finally {
            store.clear()
        }
        assertEquals(null, store.read())
    }

    @Test
    fun authenticatedEncryptionRejectsTamperedCredential() {
        val store = GitHubTokenStore(context)
        val token = "ghp_" + "tamper-detection-test-token".repeat(2)
        store.clear()
        try {
            store.save(token)
            val bytes = credentialFile.readBytes()
            bytes[bytes.lastIndex] = (bytes.last().toInt() xor 0x01).toByte()
            credentialFile.writeBytes(bytes)
            try {
                store.read()
                fail("Tampered credential must not decrypt.")
            } catch (_: Exception) {
                // AES-GCM authentication must reject modified ciphertext or tag.
            }
        } finally {
            store.clear()
        }
    }
}
