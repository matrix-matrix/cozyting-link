package com.cozyting.app.cast

import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29, 34])
class CommunicationMonitorTest {
    private val main = shadowOf(Looper.getMainLooper())
    private val am = RuntimeEnvironment.getApplication().getSystemService(AudioManager::class.java)
    private var live = true
    private var muted = false
    private var writes = 0
    private val media = object : LocalOutputMute.StreamMusicVolume {
        override fun getIndex() = if (muted) 0 else 40
        override fun getMaxIndex() = 60
        override fun isMuted() = muted
        override fun mute() { muted = true; writes++ }
        override fun unmute() { muted = false }
        override fun setIndex(index: Int) = error("Unexpected index change")
        override fun outputKey() = "speaker"
    }
    private val local = LocalOutputMute(media, elapsedMs = SystemClock::elapsedRealtime)
    private val observer = CommunicationMonitor(am, Handler(Looper.getMainLooper()),
        enabled = { live }, observe = { local.communicationMode(it) })
    private fun waitMs(ms: Long) = main.idleFor(Duration.ofMillis(ms))

    private fun interrupted() {
        am.mode = AudioManager.MODE_NORMAL
        local.beginMuteForCast()
        observer.tick()
        muted = false
        local.onCaptureEnergy(0.0)
        waitMs(247)
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        observer.tick()
        waitMs(1800)
        assertFalse(muted)
        am.mode = AudioManager.MODE_NORMAL
        observer.tick()
        waitMs(35)
        muted = false
    }

    @Test fun modeAndDelayedMediaChangeAreReconciledEvenWithoutPcm() {
        interrupted()
        waitMs(100)
        assertTrue(muted)
        assertEquals(2,writes)
        waitMs(1800)
        assertEquals(2,writes)
        observer.close()
        local.restore()
        assertFalse(muted)
    }
    @Test fun endingCastCancelsDelayedActions() {
        interrupted()
        live = false
        observer.close()
        local.restore()
        waitMs(2000)
        assertFalse(muted)
        assertEquals(1,writes)
    }
}
