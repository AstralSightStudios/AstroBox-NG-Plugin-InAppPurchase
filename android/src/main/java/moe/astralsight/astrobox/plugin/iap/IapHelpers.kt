package moe.astralsight.astrobox.plugin.iap

internal const val PLAY_STORE_PACKAGE = "com.android.vending"

internal data class ParsedProductId(
    val rawId: String,
    val productId: String,
    val basePlanId: String?,
)

/**
 * Parses either a plain Play product ID (`"ab_play_sub_pro"`) or a composite
 * `"productId:basePlanId"` identifier (`"ab_sub_pro:monthly"`).
 */
internal fun parseProductId(raw: String): ParsedProductId {
    val trimmed = raw.trim()
    val colonIndex = trimmed.indexOf(':')
    if (colonIndex <= 0 || colonIndex >= trimmed.lastIndex) {
        return ParsedProductId(rawId = trimmed, productId = trimmed, basePlanId = null)
    }
    return ParsedProductId(
        rawId = trimmed,
        productId = trimmed.substring(0, colonIndex),
        basePlanId = trimmed.substring(colonIndex + 1),
    )
}

/**
 * Google Play renewal order IDs append `..0`, `..1`, etc. to the initial order ID.
 * Strip the renewal suffix so `originalTransactionId` stays stable across renewals.
 */
internal fun normalizeOriginalOrderId(orderId: String?, purchaseToken: String): String {
    val normalized = orderId?.trim().orEmpty()
    if (normalized.isEmpty()) return purchaseToken
    return normalized.substringBefore("..")
}

internal fun isPlayStoreInstaller(installerPackage: String?): Boolean {
    return installerPackage?.trim() == PLAY_STORE_PACKAGE
}
