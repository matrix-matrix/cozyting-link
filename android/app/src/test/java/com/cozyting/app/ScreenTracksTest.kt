package com.cozyting.app

import org.junit.Assert.*
import org.junit.Test

class ScreenTracksTest {
    @Test fun bothFanqiePackagesTakePrecedenceOverMusicFlags() {
        for (pkg in listOf("com.dragon.read", "com.dragon.read.oversea.gp", "com.xs.fm")) {
            val kind=ScreenTracks.kind(pkg,false,true,false)
            assertEquals("speech",kind)
            assertFalse(ScreenTracks.allowed(kind,true))
            assertTrue(ScreenTracks.allowed(kind,false))
        }
    }
    @Test fun recognizeDeclaredSpeechAndBooks() {
        assertEquals("speech",ScreenTracks.kind("unknown",true,false,false))
        assertEquals("speech",ScreenTracks.kind("unknown",false,true,true))
        assertEquals("music",ScreenTracks.kind("com.maxmpz.audioplayer",false,false,false))
        assertFalse(ScreenTracks.allowed("none",false))
    }
    @Test fun oneLocalPlayerOnly() {
        assertNull(ScreenTracks.index(emptyList()))
        assertNull(ScreenTracks.index(listOf("music","music")))
        assertEquals(1,ScreenTracks.index(listOf("speech","music")))
        assertEquals(0,ScreenTracks.index(listOf("speech")))
    }
}
