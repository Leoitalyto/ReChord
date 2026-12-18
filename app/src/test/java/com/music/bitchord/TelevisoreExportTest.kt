package com.music.bitchord

import com.music.bitchord.ui.player.televisoreFileLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TelevisoreExportTest {

    @Test
    fun `file names keep letters and digits only`() {
        assertEquals("vasco rossi albachiara", televisoreFileLabel("Vasco Rossi", "Albachiara"))
        assertEquals("ac dc back in black", televisoreFileLabel("AC/DC", "Back in Black!"))
        assertEquals("video", televisoreFileLabel(null, "  /// "))
        assertTrue(televisoreFileLabel("a".repeat(50), "b".repeat(50)).length <= 60)
    }
}
