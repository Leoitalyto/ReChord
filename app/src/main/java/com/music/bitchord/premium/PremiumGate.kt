package com.music.bitchord.premium

import com.music.bitchord.data.settings.GiradischiPrefs
import com.music.bitchord.data.settings.NowPlayingLayout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The one place that decides what the paid layouts allow.
 *
 * [com.music.bitchord.data.settings.AppSettings] keeps what the listener
 * chose and publishes only what this allows, so every screen that reads the
 * layout gets the gated value without a check of its own. [PremiumAccess]
 * feeds [unlocked]; the unlock sheet listens to [unlockRequested].
 */
object PremiumGate {

    private val _unlocked = MutableStateFlow<Set<PremiumProduct>>(emptySet())
    val unlocked: StateFlow<Set<PremiumProduct>> = _unlocked.asStateFlow()

    /** The product whose unlock sheet is open, or null. */
    private val _unlockRequested = MutableStateFlow<PremiumProduct?>(null)
    val unlockRequested: StateFlow<PremiumProduct?> = _unlockRequested.asStateFlow()

    private val listeners = mutableListOf<(Set<PremiumProduct>) -> Unit>()

    /** Called by AppSettings once, so it can republish the gated values. */
    @Synchronized
    fun addListener(listener: (Set<PremiumProduct>) -> Unit) {
        listeners += listener
    }

    fun setUnlocked(value: Set<PremiumProduct>) {
        if (_unlocked.value == value) return
        _unlocked.value = value
        val copy = synchronized(this) { listeners.toList() }
        copy.forEach { it(value) }
        _unlockRequested.value?.let { if (it in value) _unlockRequested.value = null }
    }

    /** Asks the UI to show the unlock sheet for [product]. */
    fun requestUnlock(product: PremiumProduct) {
        _unlockRequested.value = product
    }

    fun dismissRequest() {
        _unlockRequested.value = null
    }

    fun isUnlocked(product: PremiumProduct, unlocked: Set<PremiumProduct> = _unlocked.value): Boolean =
        product in unlocked

    fun isLocked(layout: NowPlayingLayout, unlocked: Set<PremiumProduct> = _unlocked.value): Boolean =
        PremiumProduct.forLayout(layout)?.let { it !in unlocked } ?: false

    /** Opens the unlock sheet when [layout] is locked; true when it did. */
    fun requestIfLocked(layout: NowPlayingLayout): Boolean {
        val product = PremiumProduct.forLayout(layout) ?: return false
        if (product in _unlocked.value) return false
        requestUnlock(product)
        return true
    }

    /** The layout actually shown for the listener's [chosen] one. */
    fun effectiveLayout(chosen: NowPlayingLayout, unlocked: Set<PremiumProduct> = _unlocked.value): NowPlayingLayout =
        if (isLocked(chosen, unlocked)) NowPlayingLayout.DEFAULT else chosen

    /** "Copertina su tutto il disco" stays off until the Giradischi is unlocked. */
    fun effectiveGiradischi(chosen: GiradischiPrefs, unlocked: Set<PremiumProduct> = _unlocked.value): GiradischiPrefs =
        if (PremiumProduct.GIRADISCHI in unlocked || !chosen.fullCover) chosen else chosen.copy(fullCover = false)
}
