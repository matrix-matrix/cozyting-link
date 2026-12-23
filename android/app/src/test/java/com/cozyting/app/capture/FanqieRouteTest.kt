package com.cozyting.app.capture

import com.cozyting.app.capture.AudioCaptureBackend.LocalMuteHandling.*
import org.junit.Assert.*
import org.junit.Test

class FanqieRouteTest {
    private val readers = listOf("com.dragon.read","com.dragon.read.oversea.gp")
    private fun route(pkg: String, keep: Boolean=false) = FanqieRoute.resolve(
        pkg, CaptureEngineMode.WIRELESS_DEBUG, CaptureScopeMode.SINGLE_APP, keep)

    @Test fun bothReadersStartIsolatedAndOfferAnExplicitFallback() {
        for (pkg in readers) {
            val r=route(pkg)
            assertFalse(r.renderLocally)
            assertTrue(r.watch)
            assertFalse(r.muteTargetTracks)
            val fallback=FanqieRoute.resolve(pkg,CaptureEngineMode.WIRELESS_DEBUG,
                CaptureScopeMode.SINGLE_APP,false,mode=FanqieRoute.Mode.COMPAT)
            assertFalse(fallback.renderLocally)
            assertFalse(fallback.watch)
            assertTrue(fallback.muteTargetTracks)
            assertTrue(route(pkg,true).renderLocally)
            assertFalse(route(pkg,true).watch)
        }
    }

    @Test fun hotSwitchInAndOutUsesTheDestinationPackage() {
        val sequence=listOf("com.maxmpz.audioplayer", readers[1], "com.tencent.qqmusic", readers[0])
        assertEquals(listOf(false,true,false,true), sequence.map { route(it).legacyTrack })
        assertFalse(route("com.dragon.read.oversea.gp.fake").legacyTrack)
        assertFalse(route(sequence.first()).muteTargetTracks)
    }

    @Test fun leavesOtherCaptureModesAlone() {
        for (pkg in readers) for (keep in listOf(true,false)) {
            for (engine in CaptureEngineMode.entries) for (scope in CaptureScopeMode.entries) {
                if (engine == CaptureEngineMode.WIRELESS_DEBUG && scope == CaptureScopeMode.SINGLE_APP) continue
                val r=FanqieRoute.resolve(pkg,engine,scope,keep)
                assertEquals(keep,r.renderLocally)
                assertFalse(r.muteTargetTracks)
            }
        }
    }

    @Test fun returningToAnAlreadyPlayingTrackDoesNotForceAReopen() {
        fun back(previous: String, playing: Boolean) = FanqieRoute.resolve(
            "com.maxmpz.audioplayer",CaptureEngineMode.WIRELESS_DEBUG,CaptureScopeMode.SINGLE_APP,
            false,previous,playing)
        assertTrue(back(readers[1],true).legacyTrack)
        assertFalse(back(readers[1],true).renderLocally)
        assertFalse(back(readers[1],false).legacyTrack)
        assertFalse(back("other.player",true).legacyTrack)
    }

    @Test fun singleAppOnlyNeverFallsBack() {
        val native=FanqieRoute.resolve(readers[1],CaptureEngineMode.WIRELESS_DEBUG,
            CaptureScopeMode.SINGLE_APP,false,mode=FanqieRoute.Mode.ISOLATED)
        assertFalse(native.watch)
        assertFalse(native.renderLocally)
    }
}
