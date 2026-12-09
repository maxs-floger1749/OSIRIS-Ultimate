package com.osiris.ultimate

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GitHubTokenStoreInstrumentedTest {
    @Test
    fun encryptsAndReadsCredentialUsingAndroidKeystore() {
        val store = GitHubTokenStore(InstrumentationRegistry.getInstrumentation().targetContext)
        val token = "ghp_" + "synthetic-token-for-keystore-test".repeat(2)
        store.clear()
        try {
            store.save(token)
            assertEquals(token, store.read())
        } finally {
            store.clear()
        }
        assertEquals(null, store.read())
    }
}
