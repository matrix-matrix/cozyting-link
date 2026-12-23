package com.cozyting.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeModeTest {
    @Test
    fun speakerCardsFollowDarkModeWithReadableLabels() {
        fun luminance(rgb: Int): Double {
            fun channel(shift: Int): Double {
                val c = ((rgb ushr shift) and 255) / 255.0
                return if (c <= 0.04045) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
            }
            return channel(16) * 0.2126 + channel(8) * 0.7152 + channel(0) * 0.0722
        }
        val day = UiPalette.light()
        assertEquals(day, day.forSpeakerRows())
        val dark = UiPalette.dark().forSpeakerRows()
        assertTrue(luminance(dark.rowSelectedBg) < 0.07)
        assertTrue(luminance(dark.rowIdleBg) < 0.07)
        fun legible(text: Int, bg: Int) =
            (luminance(text) + 0.05) / (luminance(bg) + 0.05) >= 4.5
        assertTrue(legible(dark.onSelectedPrimary, dark.rowSelectedBg))
        assertTrue(legible(dark.speakerSecondary, dark.rowSelectedBg))
        assertTrue(legible(dark.selectedPillText, dark.selectedPillBg))
        assertTrue(legible(dark.statusWarning, dark.rowSelectedBg))
        assertTrue(legible(dark.textSecondary, dark.rowIdleBg))
    }

    @Test
    fun parsesKnownModesAndDefaultsToSystem() {
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromId("system"))
        assertEquals(ThemeMode.LIGHT, ThemeMode.fromId("LIGHT"))
        assertEquals(ThemeMode.DARK, ThemeMode.fromId(" dark "))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromId(null))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromId("unknown"))
    }

    @Test
    fun resolvesDarkFlagAcrossSystemLightAndDarkModes() {
        assertTrue(ThemeMode.resolveIsDark(ThemeMode.SYSTEM, systemNight = true))
        assertFalse(ThemeMode.resolveIsDark(ThemeMode.SYSTEM, systemNight = false))
        assertFalse(ThemeMode.resolveIsDark(ThemeMode.LIGHT, systemNight = true))
        assertTrue(ThemeMode.resolveIsDark(ThemeMode.DARK, systemNight = false))
    }

    @Test
    fun quickToggleSwitchesBetweenLightAndDark() {
        assertEquals(ThemeMode.LIGHT, ThemeMode.quickToggleTarget(currentIsDark = true))
        assertEquals(ThemeMode.DARK, ThemeMode.quickToggleTarget(currentIsDark = false))
    }

    @Test
    fun palettesMaintainDistinctDarkAndLightStyleBContrast() {
        val dark = UiPalette.forMode(isDark = true)
        val light = UiPalette.forMode(isDark = false)
        assertTrue(dark.isDark)
        assertFalse(light.isDark)
        assertNotEquals(dark.bgCanvas, light.bgCanvas)
        assertNotEquals(dark.rowSelectedBg, light.rowSelectedBg)
        assertNotEquals(dark.rowSelectedBg, dark.onSelectedPrimary)
        assertNotEquals(light.rowSelectedBg, light.onSelectedPrimary)
    }
}
