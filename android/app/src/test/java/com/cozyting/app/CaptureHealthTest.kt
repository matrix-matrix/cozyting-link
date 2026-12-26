package com.cozyting.app

import com.cozyting.app.CaptureHealth.Input
import com.cozyting.app.capture.shell.PlaybackPolicy
import org.junit.Assert.*
import org.junit.Test

class CaptureHealthTest {
    @Test fun explicitPauseWinsOverStalePlayers() {
        for (hint in Input.entries) assertEquals(Input.IDLE, CaptureHealth.resolve(false, hint))
        assertEquals(Input.LIMITED, CaptureHealth.resolve(true, Input.LIMITED))
        assertEquals(Input.ACTIVE, CaptureHealth.resolve(true, Input.UNKNOWN))
        assertEquals(Input.IDLE, CaptureHealth.resolve(null, Input.IDLE))
    }
    private fun track(uid: Int, flags: String, usage: String = "MEDIA") = sequenceOf(
        "  9. Port ID: 6; Session ID: 7; uid $uid; State: Active",
        "    AUDIO_FORMAT_PCM_FLOAT; 44100; Channel mask: 0x3",
        "    Attributes: { Usage: AUDIO_USAGE_$usage Source: AUDIO_SOURCE_DEFAULT Flags: $flags Tags: }",
        "    Stream: 3; Flags: 00000008; Refcount: 1"
    )

    @Test fun nativeTrackWithEffectiveCaptureLimit() {
        assertEquals(Input.LIMITED, PlaybackPolicy.inspect(track(101,"0x600"),-1))
        assertEquals(Input.ACTIVE, PlaybackPolicy.inspect(track(101,"0x200"),101))
        assertEquals(Input.LIMITED, PlaybackPolicy.inspect(track(101,"0x1000"),101))
    }
    @Test fun recordingInputDoesNotCountAsMediaOutput() {
        val start = sequenceOf(" Outputs (18):")
        val inputs = sequenceOf(" Inputs (1):") + track(2000,"0x800","UNKNOWN")
        assertEquals(Input.IDLE,PlaybackPolicy.inspect(start + inputs,-1))
        assertEquals(Input.LIMITED,PlaybackPolicy.inspect(start + track(101,"0x600") + inputs,-1))
        assertEquals(Input.UNKNOWN,PlaybackPolicy.inspect(start,-1))
        assertEquals(Input.IDLE,PlaybackPolicy.inspect(start + track(101,"0x600") + inputs,102))
    }
    @Test fun privacyAndAmbiguity() {
        val mixed = track(101,"0x600")+track(102,"0x0")
        assertEquals(Input.LIMITED, PlaybackPolicy.inspect(mixed,101))
        assertEquals(Input.ACTIVE, PlaybackPolicy.inspect(mixed,-1))
        assertEquals(Input.UNKNOWN, PlaybackPolicy.inspect(mixed,103))
        assertEquals(Input.UNKNOWN, PlaybackPolicy.inspect(track(101,"0x600","ALARM"),101))
        assertEquals(Input.UNKNOWN, PlaybackPolicy.inspect(track(101,"?"),101))
        assertEquals(Input.UNKNOWN, PlaybackPolicy.inspect(emptySequence(),-1))
    }
    @Test fun silenceIsNotFailureOrAnInstructionToRestart() {
        val h=CaptureHealth()
        for (i in 0L..60L) {
            val status=h.tick(i*1000,Input.ACTIVE,i+1,false,i+1,true,false)
            assertEquals(if(i<5) "idle" else "quiet",status)
            assertFalse(h.takeRepair(i*1000))
        }
        assertEquals("idle",h.tick(62000,Input.IDLE,65,false,65,true,false))
        assertEquals("limited",h.tick(63000,Input.LIMITED,66,false,66,true,false))
        assertEquals("signal",h.tick(64000,Input.LIMITED,67,true,67,true,false))
        assertEquals("muted",h.tick(65000,Input.ACTIVE,68,true,68,true,true))
    }
    @Test fun boundedRepairOnlyForStoppedCapture() {
        val h=CaptureHealth()
        assertEquals("signal",h.tick(0,Input.ACTIVE,2,true,2,true,false))
        assertEquals("signal",h.tick(1600,Input.ACTIVE,3,false,3,true,false))
        assertEquals("stalled",h.tick(6700,Input.ACTIVE,3,false,3,true,false))
        assertTrue(h.takeRepair(6700))
        assertFalse(h.takeRepair(8000))
        assertEquals("signal",h.tick(9000,Input.ACTIVE,9,true,9,true,false))
        assertEquals("stalled",h.tick(14000,Input.ACTIVE,11,true,9,true,false))
        assertFalse(h.takeRepair(14000))
        h.reset()
        assertEquals("checking",h.tick(30000000,Input.ACTIVE,18,true,10,false,false))
        assertFalse(h.takeRepair(30000000))
    }
    @Test fun requireNewFramesAndRepliesFromEverySpeaker() {
        val out=OutputProgress()
        assertFalse(out.sample("A",1,3,1))
        assertFalse(out.sample("A",1001,30,1))
        assertTrue(out.sample("A",2001,40,2))
        assertFalse(out.sample("B",2001,40,2))
        assertFalse(out.sample("A",12001,580,2))
        assertTrue(out.sample("A",13001,620,3))
        assertFalse(out.sample("A",18001,620,5))
        out.reset()
        assertFalse(out.sample("A",10000000,625,7))
    }
    @Test fun debugWindowReleasesAfterStableSilentCaptureOrDeadline() {
        assertFalse(DebugWindow.release(100,true,true))
        assertFalse(DebugWindow.release(2600,true,false))
        assertFalse(DebugWindow.release(2600,false,true))
        assertTrue(DebugWindow.release(2600,true,true))
        assertTrue(DebugWindow.release(8000,false,false))
    }
}
