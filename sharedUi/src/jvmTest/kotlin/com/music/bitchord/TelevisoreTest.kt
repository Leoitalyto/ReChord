package com.music.bitchord

import androidx.compose.ui.geometry.Offset
import com.music.bitchord.data.settings.TelevisoreVideos
import com.music.bitchord.ui.player.TV_GRILLE
import com.music.bitchord.ui.player.TV_H
import com.music.bitchord.ui.player.TV_KNOB_BOTTOM
import com.music.bitchord.ui.player.TV_KNOB_TOP
import com.music.bitchord.ui.player.TV_KNOB_TOUCH_R
import com.music.bitchord.ui.player.TV_PICTURE
import com.music.bitchord.ui.player.TV_SCREEN
import com.music.bitchord.ui.player.TV_SWITCH
import com.music.bitchord.ui.player.TV_W
import com.music.bitchord.ui.player.TelevisoreShows
import com.music.bitchord.ui.player.onTelevisoreScreen
import com.music.bitchord.ui.player.televisoreInterference
import com.music.bitchord.ui.player.televisoreOff
import com.music.bitchord.ui.player.televisoreShows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TelevisoreTest {

    @Test
    fun ownVideoWinsThenMusicVideoThenCover() {
        assertEquals(TelevisoreShows.OWN_VIDEO, televisoreShows("content://v/1", musicVideo = true))
        assertEquals(TelevisoreShows.MUSIC_VIDEO, televisoreShows(null, musicVideo = true))
        assertEquals(TelevisoreShows.COVER, televisoreShows(null, musicVideo = false))
    }

    @Test
    fun aSongsOwnVideoBeatsTheOneForEverySong() {
        val videos = TelevisoreVideos(allSongs = "content://all").withSong("a", "content://a")
        assertEquals("content://a", videos.forSong("a"))
        assertEquals("content://all", videos.forSong("b"))
        assertNull(TelevisoreVideos().forSong("a"))
        assertEquals("content://all", videos.withSong("a", null).forSong("a"))
    }

    @Test
    fun anUnreadableVideoIsDroppedEverywhere() {
        val videos = TelevisoreVideos(allSongs = "x").withSong("a", "x").withSong("b", "y")
        val left = videos.without("x")
        assertNull(left.allSongs)
        assertEquals(mapOf("b" to "y"), left.bySong)
        assertEquals(setOf("x", "y"), videos.uris())
    }

    @Test
    fun theTubeSwitchesOffOnlyAtTheEnd() {
        assertEquals(0f, televisoreOff(0.5f, 200_000L), 0f)
        assertEquals(0f, televisoreOff(1f - 1_000f / 200_000f, 200_000L), 0f)
        assertEquals(1f, televisoreOff(1f, 200_000L), 0f)
        val half = televisoreOff(1f - 450f / 200_000f, 200_000L)
        assertTrue("half way: $half", half in 0.45f..0.55f)
        assertEquals("unknown length", 0f, televisoreOff(1f, 0L), 0f)
    }

    @Test
    fun theWarmUpInterferenceClearsBeforeItEnds() {
        assertEquals(1f, televisoreInterference(0f), 0f)
        assertEquals(1f, televisoreInterference(0.2f), 0f)
        val mid = televisoreInterference(0.5f)
        assertTrue("fading: $mid", mid > 0f && mid < 1f)
        assertEquals(0f, televisoreInterference(0.85f), 0f)
        assertEquals(0f, televisoreInterference(1f), 0f)
    }

    @Test
    fun everyPartSitsInsideThePicture() {
        listOf(TV_SCREEN, TV_PICTURE, TV_SWITCH, TV_GRILLE).forEach {
            assertTrue("$it", it.left >= 0f && it.top >= 0f && it.right <= TV_W && it.bottom <= TV_H)
        }
        listOf(TV_KNOB_TOP, TV_KNOB_BOTTOM).forEach {
            assertTrue(it.x + TV_KNOB_TOUCH_R <= TV_W && it.y - TV_KNOB_TOUCH_R >= 0f)
            assertFalse("a knob is not on the glass", onTelevisoreScreen(it))
        }
        // The two knobs' touch areas don't overlap.
        assertTrue(TV_KNOB_BOTTOM.y - TV_KNOB_TOP.y >= 2 * TV_KNOB_TOUCH_R)
        assertTrue(onTelevisoreScreen(TV_SCREEN.center))
        assertFalse(onTelevisoreScreen(Offset(TV_SWITCH.center.x, TV_SWITCH.center.y)))
    }
}
