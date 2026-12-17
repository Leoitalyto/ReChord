package com.music.bitchord

import com.music.bitchord.data.settings.GiradischiPrefs
import com.music.bitchord.data.settings.NowPlayingLayout
import com.music.bitchord.premium.PaypalReturnLink
import com.music.bitchord.premium.PremiumGate
import com.music.bitchord.premium.PremiumPolicy
import com.music.bitchord.premium.PremiumStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumGateTest {

    @Test
    fun `locked Giradischi falls back to the default layout`() {
        assertEquals(NowPlayingLayout.DEFAULT, PremiumGate.effectiveLayout(NowPlayingLayout.GIRADISCHI, unlocked = false))
        assertEquals(NowPlayingLayout.GIRADISCHI, PremiumGate.effectiveLayout(NowPlayingLayout.GIRADISCHI, unlocked = true))
        NowPlayingLayout.entries.filter { it != NowPlayingLayout.GIRADISCHI }.forEach {
            assertEquals(it, PremiumGate.effectiveLayout(it, unlocked = false))
        }
    }

    @Test
    fun `full disc cover stays off until unlocked and other options are kept`() {
        val chosen = GiradischiPrefs(rpm = 45, fullCover = true)
        assertEquals(GiradischiPrefs(rpm = 45, fullCover = false), PremiumGate.effectiveGiradischi(chosen, unlocked = false))
        assertEquals(chosen, PremiumGate.effectiveGiradischi(chosen, unlocked = true))
    }

    @Test
    fun `only paid or exempt unlocks, within the offline grace`() {
        val now = 10_000_000_000L
        assertTrue(PremiumPolicy.cachedUnlock(true, true, PremiumStatus.PAID, now - 1000, now))
        assertTrue(PremiumPolicy.cachedUnlock(true, true, PremiumStatus.EXEMPT, now, now))
        assertFalse(PremiumPolicy.cachedUnlock(true, true, PremiumStatus.LOCKED, now, now))
        assertFalse(PremiumPolicy.cachedUnlock(true, true, PremiumStatus.DEVICE_LIMIT, now, now))
        assertFalse(PremiumPolicy.cachedUnlock(true, true, PremiumStatus.PAID, now - PremiumPolicy.OFFLINE_GRACE_MS - 1, now))
        assertFalse("clock set back", PremiumPolicy.cachedUnlock(true, true, PremiumStatus.PAID, now + 1000, now))
        assertFalse("not configured", PremiumPolicy.cachedUnlock(false, true, PremiumStatus.PAID, now, now))
        assertFalse("signed out", PremiumPolicy.cachedUnlock(true, false, PremiumStatus.PAID, now, now))
        assertNull(PremiumPolicy.parse("anything"))
        assertEquals(PremiumStatus.DEVICE_LIMIT, PremiumPolicy.parse("device_limit"))
    }

    @Test
    fun `PayPal return link carries only a well formed order`() {
        assertEquals(PaypalReturnLink.Parsed("5O190127TN364715T", true), PaypalReturnLink.parse("rechord://paypal?token=5O190127TN364715T&result=ok"))
        assertEquals(false, PaypalReturnLink.parse("rechord://paypal?token=5O190127TN364715T&result=cancel")?.approved)
        assertNull(PaypalReturnLink.parse("rechord://paypal?token=../../x&result=ok"))
        assertNull(PaypalReturnLink.parse("rechord://party?token=5O190127TN364715T"))
        assertNull(PaypalReturnLink.parse("https://paypal?token=5O190127TN364715T"))
    }
}
