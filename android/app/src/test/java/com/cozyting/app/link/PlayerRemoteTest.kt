package com.cozyting.app.link

import com.cozyting.app.R
import com.cozyting.app.ui.UiPalette
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

class PlayerRemoteTest {
    @Test fun playingWinsAndPausedPlayerStaysSelected() {
        val target = PlayerTarget<Int>()
        assertEquals(2, target.select(listOf(1 to "paused", 2 to "playing"))?.first)
        val id = target.serial
        assertEquals(2, target.select(listOf(1 to "paused", 2 to "paused"))?.first)
        assertEquals(id, target.serial)
        assertEquals("play", target.command("play", id, "paused"))
        assertNull(target.command("pause", id, "paused"))
        assertNull(target.command("play", id, "playing"))
    }

    @Test fun latePressCannotMoveToDifferentPlayer() {
        val target = PlayerTarget<Int>()
        target.select(listOf(1 to "playing"))
        val id = target.serial
        target.select(listOf(2 to "playing"))
        assertNull(target.command("next", id, "playing"))
        assertNull(target.command("pause", id, "playing"))
        assertEquals("pause", target.command("toggle", 0, "playing"))
        target.select(emptyList())
        assertNull(target.command("toggle", 0, "paused"))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[29,35])
class PlayerKeysTest {
    @Test fun glyphLabelAndCommandFollowPeerInBothThemes() {
        val app = RuntimeEnvironment.getApplication()
        for (palette in listOf(UiPalette.light(), UiPalette.dark())) {
            val actions = mutableListOf<Pair<String,Int>>()
            val row = PlayerKeys(app,palette) { key, serial -> actions.add(key to serial) }
            val center = row.getChildAt(1)
            assertEquals(app.getString(R.string.desk_toggle), center.contentDescription)
            row.update("paused",7)
            assertEquals(app.getString(R.string.desk_play), center.contentDescription)
            center.performClick()
            assertEquals(app.getString(R.string.desk_play), center.contentDescription)
            row.update("playing",7)
            assertEquals(app.getString(R.string.desk_pause), center.contentDescription)
            center.performClick()
            row.update("playing",9)
            row.getChildAt(0).performClick()
            row.getChildAt(2).performClick()
            row.update("idle",0)
            assertFalse(center.isEnabled)
            center.performClick()
            assertEquals(listOf("play" to 7, "pause" to 7, "prev" to 9, "next" to 9), actions)
        }
    }
}
