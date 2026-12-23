package com.cozyting.app.capture.shell

import android.media.AudioAttributes
import com.cozyting.app.capture.AudioCaptureBackend.CaptureRequest
import com.cozyting.app.capture.AudioCaptureBackend.LocalMuteHandling.*
import com.cozyting.app.capture.CaptureScopeMode.*
import org.junit.Assert.*
import org.junit.Test

class CaptureScopeSwitchTest {
    @Test fun wirelessSingleSourceCannotMuteTheWholePhone() {
        val isolated = CaptureRequest(SINGLE_APP, 10010, false)
        for (req in listOf(isolated, isolated.copy(muteTargetTracks = true), isolated.copy(keepLocalOutput = true))) {
            assertFalse(req.accepts(MANAGED_BY_GLOBAL_STREAM_MUTE))
            assertFalse(req.accepts(SYSTEM_ROUTE_LOOPBACK))
        }
        assertTrue(isolated.accepts(ISOLATED_APP_LOOPBACK))
        assertFalse(isolated.accepts(TARGET_TRACK_MUTE))
        assertTrue(isolated.copy(muteTargetTracks = true).accepts(TARGET_TRACK_MUTE))
        assertTrue(isolated.copy(keepLocalOutput = true).accepts(KEEP_LOCAL_OUTPUT))
    }

    @Test fun onlySelectedMediaIsEligible() {
        val target = 10010
        for (usage in listOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN)) {
            assertTrue(TargetTrackFilter.accepts(target, target, usage))
            assertFalse(TargetTrackFilter.accepts(target, 10011, usage))
            assertFalse(TargetTrackFilter.accepts(-1, -1, usage))
        }
        for (usage in listOf(AudioAttributes.USAGE_ALARM, AudioAttributes.USAGE_NOTIFICATION, AudioAttributes.USAGE_VOICE_COMMUNICATION))
            assertFalse(TargetTrackFilter.accepts(target, target, usage))
    }

    @Test fun globalModeHonorsTheLocalOutputSwitch() {
        val global = CaptureRequest(GLOBAL_MEDIA, -1, false)
        assertTrue(global.accepts(MANAGED_BY_GLOBAL_STREAM_MUTE))
        assertFalse(global.accepts(ISOLATED_APP_LOOPBACK))
        assertFalse(global.accepts(TARGET_TRACK_MUTE))
        assertFalse(global.copy(keepLocalOutput = true).accepts(MANAGED_BY_GLOBAL_STREAM_MUTE))
        assertTrue(global.copy(keepLocalOutput = true).accepts(KEEP_LOCAL_OUTPUT))
    }
}
