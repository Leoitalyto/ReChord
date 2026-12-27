package com.music.bitchord.premium

import java.util.UUID

/** What the server says about an account. */
enum class PremiumStatus { EXEMPT, PAID, LOCKED, DEVICE_LIMIT }

/** Pure rules for the paid layouts, kept apart so they can be unit tested. */
object PremiumPolicy {

    /** How long the last good answer holds without reaching the server. */
    const val OFFLINE_GRACE_MS = 30L * 24 * 60 * 60 * 1000

    /** At most one check-in a day for an install that is not signed in. */
    const val INSTALL_PING_INTERVAL_MS = 24L * 60 * 60 * 1000

    /** Server checks on resume are spaced at least this much. */
    const val REFRESH_INTERVAL_MS = 60L * 60 * 1000

    /** A PayPal order left unfinished longer than this is dropped. */
    const val PENDING_ORDER_TTL_MS = 3L * 60 * 60 * 1000

    fun parse(access: String?): PremiumStatus? = when (access) {
        "exempt" -> PremiumStatus.EXEMPT
        "paid" -> PremiumStatus.PAID
        "locked" -> PremiumStatus.LOCKED
        "device_limit" -> PremiumStatus.DEVICE_LIMIT
        else -> null
    }

    /**
     * Each product's status in a server answer. [access] is the top-level
     * field, the Giradischi's; [productAccess] reads `products.<id>.access`
     * and gives null when the server is older than per-product answers, in
     * which case only the Giradischi is known and the others stay locked.
     * Null when the answer has no usable status at all.
     */
    fun parseProducts(access: String?, productAccess: (String) -> String?): Map<PremiumProduct, PremiumStatus>? {
        val legacy = parse(access) ?: return null
        return PremiumProduct.entries.associateWith { product ->
            parse(productAccess(product.id))
                ?: if (product == PremiumProduct.GIRADISCHI) legacy else PremiumStatus.LOCKED
        }
    }

    /** The products [statuses] unlock. */
    fun unlockedProducts(statuses: Map<PremiumProduct, PremiumStatus?>): Set<PremiumProduct> =
        statuses.filterValues(::unlocks).keys

    fun unlocks(status: PremiumStatus?): Boolean =
        status == PremiumStatus.EXEMPT || status == PremiumStatus.PAID

    /**
     * Whether a saved answer still unlocks. A clock set back before the check
     * does not count as fresh, and an unconfigured build never unlocks.
     */
    fun cachedUnlock(configured: Boolean, signedIn: Boolean, status: PremiumStatus?, checkedAtMs: Long, nowMs: Long): Boolean {
        if (!configured || !signedIn || !unlocks(status)) return false
        val age = nowMs - checkedAtMs
        return age in 0..OFFLINE_GRACE_MS
    }

    /**
     * This install's code in the register. Made from [androidId], which stays
     * the same when the app is reinstalled, so a reinstall does not use up a
     * second phone slot; random when the phone gives none (or the constant
     * some old phones shared).
     */
    fun newInstallId(androidId: String?): String =
        if (androidId.isNullOrBlank() || androidId == "9774d56d682e549c") UUID.randomUUID().toString()
        else UUID.nameUUIDFromBytes("rechord-install:$androidId".toByteArray()).toString()

    fun due(lastMs: Long, nowMs: Long, intervalMs: Long): Boolean {
        val age = nowMs - lastMs
        return age < 0 || age >= intervalMs
    }
}
