package com.cozyting.app

import org.junit.Assert.assertEquals
import org.junit.Test

class WirelessDebugControlTest {
    @Test fun enableOnlyOnAnOptedInDirectForegroundStart() {
        // All 128 combinations. In particular automation intents and helper
        // restarts must never be able to turn on wireless debugging.
        for (mask in 0..127) {
            fun set(bit: Int) = mask and (1 shl bit) != 0
            val actual = WirelessDebugControl.shouldStart(
                optedIn = set(0), userGesture = set(1), foreground = set(2),
                seamless = set(3), paired = set(4), alreadyOn = set(5), running = set(6)
            )
            assertEquals("mask=$mask", mask == 31, actual)
        }
    }
}
