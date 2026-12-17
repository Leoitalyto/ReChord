package com.music.bitchord.premium

import com.music.bitchord.data.settings.GiradischiPrefs
import com.music.bitchord.data.settings.NowPlayingLayout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The one place that decides what the Giradischi unlock allows.
 *
 * [com.music.bitchord.data.settings.AppSettings] keeps what the listener
 * chose and publishes only what this allows, so every screen that reads the
 * layout gets the gated value without a check of its own. [PremiumAccess]
 * feeds [unlocked]; the unlock sheet listens to [unlockRequested].
 */
object PremiumGate {

    private val _unlocked = MutableStateFlow(false)
    val unlocked: StateFlow<Boolean> = _unlocked.asStateFlow()

    private val _unlockRequested = MutableStateFlow(false)
    val unlockRequested: StateFlow<Boolean> = _unlockRequested.asStateFlow()

    private val listeners = mutableListOf<(Boolean) -> Unit>()

    /** Called by AppSettings once, so it can republish the gated values. */
    @Synchronized
    fun addListener(listener: (Boolean) -> Unit) {
        listeners += listener
    }

    fun setUnlocked(value: Boolean) {
        if (_unlocked.value == value) return
        _unlocked.value = value
        val copy = synchronized(this) { listeners.toList() }
        copy.forEach { it(value) }
        if (value) _unlockRequested.value = false
    }

    /** Asks the UI to show the unlock sheet. */
    fun requestUnlock() {
        _unlockRequested.value = true
    }

    fun dismissRequest() {
        _unlockRequested.value = false
    }

    fun isLocked(layout: NowPlayingLayout, unlocked: Boolean = _unlocked.value): Boolean =
        layout == NowPlayingLayout.GIRADISCHI && !unlocked

    /** The layout actually shown for the listener's [chosen] one. */
    fun effectiveLayout(chosen: NowPlayingLayout, unlocked: Boolean = _unlocked.value): NowPlayingLayout =
        if (isLocked(chosen, unlocked)) NowPlayingLayout.DEFAULT else chosen

    /** "Copertina su tutto il disco" stays off until unlocked. */
    fun effectiveGiradischi(chosen: GiradischiPrefs, unlocked: Boolean = _unlocked.value): GiradischiPrefs =
        if (unlocked || !chosen.fullCover) chosen else chosen.copy(fullCover = false)
}
