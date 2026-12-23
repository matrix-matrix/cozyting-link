package com.cozyting.app.capture

import com.cozyting.app.capture.SmartMuteProbe.Route.*
import org.junit.Assert.*
import org.junit.Test

class SmartMuteProbeTest {
    @Test fun retiredSpeakerTrackDoesNotOverrideAPausedReaderOrGoodAudio() {
        val p=SmartMuteProbe(10,true)
        repeat(10) { assertFalse(p.shouldRetry(SPEAKER,false,it*500L)) }
        assertFalse(p.shouldRetry(SPEAKER,true,5000L))
        p.heard = true
        repeat(10) { assertFalse(p.shouldRetry(SPEAKER,true,5500L+it*500)) }
    }
    @Test fun twoPhysicalReadingsAndOnlyOneRetry() {
        val probe=SmartMuteProbe(11200,true)
        assertFalse(probe.shouldRetry(SPEAKER,true,0))
        assertTrue(probe.shouldRetry(SPEAKER,true,500))
        assertFalse(probe.shouldRetry(SPEAKER,true,1000))
    }

    @Test fun pausedSilenceAndSuccessfulCaptureDoNotTriggerRetry() {
        val probe=SmartMuteProbe(11200,true)
        repeat(20) { assertFalse(probe.shouldRetry(IDLE,true,it*500L)) }
        repeat(20) { assertFalse(probe.shouldRetry(UNKNOWN,false,10000L+it*500)) }
        repeat(20) { assertFalse(probe.shouldRetry(REMOTE,true,20000L+it*500)) }
        probe.heard=true
        repeat(20) { assertFalse(probe.shouldRetry(ACTIVE,true,30000L+it*500)) }
    }

    @Test fun requiresUninterruptedEvidenceWhenRouteIsHidden() {
        val probe=SmartMuteProbe(11200,true)
        repeat(8) { assertFalse(probe.shouldRetry(UNKNOWN,true,it*500L)) }
        assertFalse(probe.shouldRetry(UNKNOWN,true,9000))
        repeat(7) { assertFalse(probe.shouldRetry(UNKNOWN,true,9500L+it*500)) }
        assertTrue(probe.shouldRetry(UNKNOWN,true,13000))
    }
}
