package com.example

import com.example.data.model.SupabaseConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class B2UploadAndConfigTest {

    @Test
    fun `normalizeOriginUrl cleans quotes missing schemes trailing slashes and pasted paths`() {
        assertEquals(
            "https://jc-best-compliance-management.vercel.app",
            SupabaseConfig.normalizeOriginUrl("https://jc-best-compliance-management.vercel.app/")
        )
        assertEquals(
            "https://jc-best-compliance-management.vercel.app",
            SupabaseConfig.normalizeOriginUrl("\"https://jc-best-compliance-management.vercel.app/login?redirect=/admin\"")
        )
        assertEquals(
            "https://jc-best-compliance-management.vercel.app",
            SupabaseConfig.normalizeOriginUrl("jc-best-compliance-management.vercel.app/api/storage/b2/upload")
        )
        assertEquals(
            "http://localhost:3000",
            SupabaseConfig.normalizeOriginUrl("localhost:3000/dashboard")
        )
        assertEquals(
            "http://192.168.1.25:3000",
            SupabaseConfig.normalizeOriginUrl("192.168.1.25:3000/")
        )
        assertEquals("", SupabaseConfig.normalizeOriginUrl("   "))
    }

    @Test
    fun `SupabaseConfig validates B2 and Supabase readiness properly`() {
        val valid = SupabaseConfig(
            url = "https://abcxyzproject.supabase.co/",
            anonKey = "sb_publishable_1234567890",
            apiBaseUrl = "jc-best-compliance-management.vercel.app/login"
        )
        assertEquals("https://abcxyzproject.supabase.co", valid.normalizedUrl)
        assertEquals("https://jc-best-compliance-management.vercel.app", valid.normalizedApiBaseUrl)
        assertTrue(valid.isConfigured)
        assertTrue(valid.isB2Configured)

        val missingWebUrl = valid.copy(apiBaseUrl = "")
        assertTrue(missingWebUrl.isConfigured)
        assertFalse(missingWebUrl.isB2Configured)

        val placeholderWebUrl = valid.copy(apiBaseUrl = "https://your-web-app.vercel.app")
        assertFalse(placeholderWebUrl.isB2Configured)

        val exampleWebUrl = valid.copy(apiBaseUrl = "https://your-web-app.example.com")
        assertFalse(exampleWebUrl.isB2Configured)
    }
}
