package com.cozyting.app.cast

import com.cozyting.app.capture.CaptureScopeMode.GLOBAL_MEDIA
import com.cozyting.app.capture.CaptureScopeMode.SINGLE_APP
import com.cozyting.app.ui.VolumeSafetyGuard
import org.junit.Assert.*
import org.junit.Test

class VolumeRoutingTest {
    @Test fun keysAndNotificationFollowTheLiveSources() {
        for (scope in listOf(SINGLE_APP, GLOBAL_MEDIA)) {
            assertEquals(CastVolumeRoute.LOCAL, CastVolumeRoute.resolve(false, scope, false, false))
            assertEquals(CastVolumeRoute.SPEAKER_ROW, CastVolumeRoute.resolve(false, scope, false, true))
            assertEquals(CastVolumeRoute.SPEAKER_KEYS, CastVolumeRoute.resolve(false, scope, true, true))
        }
        for (pc in listOf(true, false)) {
            assertEquals(CastVolumeRoute.SPEAKER_ROW, CastVolumeRoute.resolve(true, SINGLE_APP, false, pc))
            assertEquals(CastVolumeRoute.SPEAKER_KEYS, CastVolumeRoute.resolve(true, GLOBAL_MEDIA, false, pc))
            assertEquals(CastVolumeRoute.SPEAKER_KEYS, CastVolumeRoute.resolve(true, SINGLE_APP, true, pc))
        }
    }

    @Test fun sameSnapGridAcrossBothSurfaces() {
        for (value in 0..100) {
            val snapped = SpeakerSteps.snap(value)
            assertTrue(snapped in SpeakerSteps.stops)
            assertTrue(kotlin.math.abs(value - snapped) <= 2)
            assertEquals(snapped, SpeakerSteps.snap(snapped))
        }
        assertEquals(0, SpeakerSteps.snap(-10))
        assertEquals(100, SpeakerSteps.snap(102))
    }

    @Test fun adjustmentsKeepExactSpeakerOffsetsAndNeverChangeMute() {
        val volume = NoticeVolume(NoticeVolume.Owner.MIX, "a", 45, true)
        val levels = mapOf("a" to 45, "b" to 24)
        val policy = VolumeSafetyGuard.Policy()
        val lower = volume.plan(NoticeVolume.DOWN, levels, policy, null)
        assertEquals(mapOf("a" to 40,"b" to 19), lower.levels)
        assertEquals(levels, volume.copy(level = 40).plan(NoticeVolume.UP, lower.levels, policy, lower.origin).levels)
        assertEquals(mapOf("a" to 40,"b" to 19), volume.plan(40, levels, policy, null).levels)
        assertEquals(mapOf("a" to 20,"b" to 20), volume.plan(20, levels, policy, null).levels)
        assertTrue(volume.muted)
    }

    @Test fun limitChecksEveryReceiverWithoutDisplayingAConfirmation() {
        val policy = VolumeSafetyGuard.Policy(true, 60)
        val row = NoticeVolume(NoticeVolume.Owner.DIRECT, "direct", 45, false)
        assertEquals(50, row.plan(100, mapOf("hot" to 55, "quiet" to 23), policy, null).volume)
        assertEquals(75, row.copy(level = 75).plan(90, mapOf("a" to 75), policy, null).volume)
        assertEquals(100, row.plan(100, mapOf("a" to 45), policy.copy(enabled = false), null).volume)
        assertEquals(0, row.copy(level = 0).target(NoticeVolume.DOWN))
        assertEquals(100, row.copy(level = 100).target(NoticeVolume.UP))
    }
}
