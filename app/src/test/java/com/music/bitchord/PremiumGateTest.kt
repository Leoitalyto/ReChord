package com.music.bitchord

import com.music.bitchord.data.settings.GiradischiPrefs
import com.music.bitchord.data.settings.NowPlayingLayout
import com.music.bitchord.premium.PaypalReturnLink
import com.music.bitchord.premium.PremiumGate
import com.music.bitchord.premium.PremiumPolicy
import com.music.bitchord.premium.PremiumProduct
import com.music.bitchord.premium.PremiumStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PremiumGateTest {

    private val none = emptySet<PremiumProduct>()
    private val giradischi = setOf(PremiumProduct.GIRADISCHI)
    private val auralis = setOf(PremiumProduct.AURALIS)
    private val televisore = setOf(PremiumProduct.TELEVISORE)

    @Test
    fun `locked paid layouts fall back to the default layout`() {
        assertEquals(NowPlayingLayout.DEFAULT, PremiumGate.effectiveLayout(NowPlayingLayout.GIRADISCHI, none))
        assertEquals(NowPlayingLayout.GIRADISCHI, PremiumGate.effectiveLayout(NowPlayingLayout.GIRADISCHI, giradischi))
        assertEquals(NowPlayingLayout.DEFAULT, PremiumGate.effectiveLayout(NowPlayingLayout.AURALIS, none))
        assertEquals(NowPlayingLayout.AURALIS, PremiumGate.effectiveLayout(NowPlayingLayout.AURALIS, auralis))
        NowPlayingLayout.entries.filter { PremiumProduct.forLayout(it) == null }.forEach {
            assertEquals(it, PremiumGate.effectiveLayout(it, none))
        }
    }

    @Test
    fun `each layout is paid on its own`() {
        assertEquals(NowPlayingLayout.DEFAULT, PremiumGate.effectiveLayout(NowPlayingLayout.AURALIS, giradischi))
        assertEquals(NowPlayingLayout.DEFAULT, PremiumGate.effectiveLayout(NowPlayingLayout.GIRADISCHI, auralis))
        assertTrue(PremiumGate.isLocked(NowPlayingLayout.AURALIS, giradischi))
        assertFalse(PremiumGate.isLocked(NowPlayingLayout.AURALIS, giradischi + auralis))
    }

    @Test
    fun `the Televisore is its own product`() {
        assertEquals(NowPlayingLayout.DEFAULT, PremiumGate.effectiveLayout(NowPlayingLayout.TELEVISORE, none))
        assertEquals(NowPlayingLayout.DEFAULT, PremiumGate.effectiveLayout(NowPlayingLayout.TELEVISORE, giradischi + auralis))
        assertEquals(NowPlayingLayout.TELEVISORE, PremiumGate.effectiveLayout(NowPlayingLayout.TELEVISORE, televisore))
        assertTrue(PremiumGate.isLocked(NowPlayingLayout.AURALIS, televisore))
        assertEquals(PremiumProduct.TELEVISORE, PremiumProduct.forLayout(NowPlayingLayout.TELEVISORE))
        assertEquals(PremiumProduct.TELEVISORE, PremiumProduct.fromId("televisore"))
        assertEquals(
            setOf(PremiumProduct.TELEVISORE),
            PremiumPolicy.unlockedProducts(PremiumPolicy.parseProducts("locked") { if (it == "televisore") "paid" else null }!!),
        )
    }

    @Test
    fun `full disc cover stays off until the Giradischi is unlocked and other options are kept`() {
        val chosen = GiradischiPrefs(rpm = 45, fullCover = true)
        assertEquals(GiradischiPrefs(rpm = 45, fullCover = false), PremiumGate.effectiveGiradischi(chosen, none))
        assertEquals(GiradischiPrefs(rpm = 45, fullCover = false), PremiumGate.effectiveGiradischi(chosen, auralis))
        assertEquals(chosen, PremiumGate.effectiveGiradischi(chosen, giradischi))
    }

    @Test
    fun `server answers per product, older servers only for the Giradischi`() {
        val answer = mapOf("giradischi" to "locked", "auralis" to "paid")
        assertEquals(
            mapOf(
                PremiumProduct.GIRADISCHI to PremiumStatus.LOCKED,
                PremiumProduct.AURALIS to PremiumStatus.PAID,
                PremiumProduct.TELEVISORE to PremiumStatus.LOCKED,
            ),
            PremiumPolicy.parseProducts("locked") { answer[it] },
        )
        assertEquals(
            mapOf(
                PremiumProduct.GIRADISCHI to PremiumStatus.PAID,
                PremiumProduct.AURALIS to PremiumStatus.LOCKED,
                PremiumProduct.TELEVISORE to PremiumStatus.LOCKED,
            ),
            PremiumPolicy.parseProducts("paid") { null },
        )
        assertNull(PremiumPolicy.parseProducts(null) { "paid" })
        assertEquals(
            setOf(PremiumProduct.AURALIS),
            PremiumPolicy.unlockedProducts(mapOf(PremiumProduct.GIRADISCHI to PremiumStatus.DEVICE_LIMIT, PremiumProduct.AURALIS to PremiumStatus.EXEMPT)),
        )
        assertEquals(PremiumProduct.AURALIS, PremiumProduct.forLayout(NowPlayingLayout.AURALIS))
        assertEquals(PremiumProduct.AURALIS, PremiumProduct.fromId("auralis"))
        assertNull(PremiumProduct.fromId("other"))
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
    fun `install id survives a reinstall and differs between phones`() {
        val id = PremiumPolicy.newInstallId("a1b2c3d4e5f60718")
        assertEquals(id, PremiumPolicy.newInstallId("a1b2c3d4e5f60718"))
        assertFalse(id == PremiumPolicy.newInstallId("a1b2c3d4e5f60719"))
        assertFalse(PremiumPolicy.newInstallId(null) == PremiumPolicy.newInstallId(null))
        // The shape the server accepts (rules.ts INSTALL_ID).
        val shape = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
        assertTrue(shape.matches(id) && shape.matches(PremiumPolicy.newInstallId(" ")))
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
