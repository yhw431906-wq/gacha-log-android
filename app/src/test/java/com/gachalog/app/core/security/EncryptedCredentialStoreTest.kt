package com.gachalog.app.core.security

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class EncryptedCredentialStoreTest {

    @Test
    fun saveReadRemoveAndClear_roundTripsCorrectly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("test_cred_store", Context.MODE_PRIVATE)
        val store = EncryptedCredentialStore(prefs)

        val payload = VendorCredentialPayload(
            primaryToken = "stoken_v2_abc",
            secondaryToken = "mid_xyz",
            cookieHeader = "stoken=abc; mid=xyz",
            deviceId = "dev-001",
            extra = mapOf("aid" to "123456")
        )

        store.saveCredential("cred_hoyo_1", payload)
        assertTrue(store.hasCredential("cred_hoyo_1"))

        val loaded = store.getCredential("cred_hoyo_1")
        assertNotNull(loaded)
        assertEquals("stoken_v2_abc", loaded!!.primaryToken)
        assertEquals("mid_xyz", loaded.secondaryToken)
        assertEquals("123456", loaded.extra["aid"])

        store.removeCredential("cred_hoyo_1")
        assertFalse(store.hasCredential("cred_hoyo_1"))
        assertNull(store.getCredential("cred_hoyo_1"))

        store.saveCredential("cred_hg_1", payload)
        store.clearAll()
        assertFalse(store.hasCredential("cred_hg_1"))
    }
}
