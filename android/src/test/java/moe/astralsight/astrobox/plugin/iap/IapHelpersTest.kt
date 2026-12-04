package moe.astralsight.astrobox.plugin.iap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IapHelpersTest {
    @Test
    fun parsePlainProductId() {
        val parsed = parseProductId("ab_play_sub_pro")
        assertEquals("ab_play_sub_pro", parsed.rawId)
        assertEquals("ab_play_sub_pro", parsed.productId)
        assertNull(parsed.basePlanId)
    }

    @Test
    fun parseCompositeProductAndBasePlanId() {
        val parsed = parseProductId("ab_sub_pro:monthly")
        assertEquals("ab_sub_pro:monthly", parsed.rawId)
        assertEquals("ab_sub_pro", parsed.productId)
        assertEquals("monthly", parsed.basePlanId)
    }

    @Test
    fun parseProductIdIgnoresMalformedColon() {
        val trailing = parseProductId("ab_sub_pro:")
        assertEquals("ab_sub_pro:", trailing.productId)
        assertNull(trailing.basePlanId)

        val leading = parseProductId(":monthly")
        assertEquals(":monthly", leading.productId)
        assertNull(leading.basePlanId)
    }

    @Test
    fun normalizeOriginalOrderIdStripsRenewalSuffix() {
        assertEquals(
            "GPA.1234-5678-9012-34567",
            normalizeOriginalOrderId("GPA.1234-5678-9012-34567..0", "tok_1"),
        )
        assertEquals(
            "GPA.1234-5678-9012-34567",
            normalizeOriginalOrderId("GPA.1234-5678-9012-34567", "tok_1"),
        )
        assertEquals("tok_1", normalizeOriginalOrderId(null, "tok_1"))
        assertEquals("tok_1", normalizeOriginalOrderId("   ", "tok_1"))
    }

    @Test
    fun detectPlayStoreInstaller() {
        assertTrue(isPlayStoreInstaller("com.android.vending"))
        assertFalse(isPlayStoreInstaller("com.google.android.packageinstaller"))
        assertFalse(isPlayStoreInstaller(null))
    }
}
