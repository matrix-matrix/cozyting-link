package com.cozyting.app.cast

import org.junit.Assert.*
import org.junit.Test

class CommunicationMuteTest {
    private var now = 0L
    private class Media : LocalOutputMute.StreamMusicVolume {
        var level = 40
        var muted = false
        var adjustments = 0
        var route: String? = "speaker"
        override fun getIndex() = if (muted) 0 else level
        override fun getMaxIndex() = 60
        override fun isMuted() = muted
        override fun mute() { adjustments++; muted = true }
        override fun unmute() { adjustments++; muted = false }
        override fun setIndex(index: Int) { error("Do not raise the media volume") }
        override fun outputKey() = route
    }
    private class Receipt : LocalOutputMute.Journal {
        var index: Int? = null
        var verified = false
        override fun pending() = index.takeIf { verified }
        override fun remember(index: Int) { this.index = index; verified = false }
        override fun confirmed() { verified = true }
        override fun refresh() {}
        override fun clear() { index = null; verified = false }
    }
    private val media = Media()
    private val receipt = Receipt()
    private val mute = LocalOutputMute(media, verifyAudibleSamples = 1, journal = receipt, elapsedMs = { now })

    private fun begin() {
        mute.beginMuteForCast()
        mute.onCaptureEnergy(450.0)
    }
    private fun external() {
        media.muted = false
        mute.onCaptureEnergy(0.0)
    }
    private fun enter() { mute.communicationMode(true) }
    private fun exit() { mute.communicationMode(false) }
    private fun tick(ms: Long) { now += ms; exit() }

    @Test fun wechatUnmutesJustBeforeCallAndAgainAfterHangup() {
        begin()
        external()
        assertNull(receipt.pending())
        now += 247
        enter()
        now += 34 * 60_000L
        enter()
        assertFalse(media.muted)
        exit()
        now += 35
        external()
        tick(65)
        assertTrue(media.muted)
        assertEquals(2,media.adjustments)
        assertEquals(40,receipt.pending())
        assertEquals(LocalOutputMute.Status.ACTIVE_VERIFIED, mute.onCaptureEnergy(850.0).status)
        repeat(20) { tick(100) }
        assertEquals(2,media.adjustments)
        mute.restore()
        assertFalse(media.muted)
        assertNull(receipt.pending())
        assertEquals(40,media.level)
    }
    @Test fun releaseAfterModeNormalWithNoPcmWhilePaused() {
        begin()
        enter()
        now += 86 * 60_000L
        exit()
        tick(100)
        media.muted = false
        tick(350)
        assertTrue(media.muted)
        assertEquals(2,media.adjustments)
        media.muted = false
        repeat(40) { tick(100) }
        assertFalse(media.muted)
    }
    @Test fun ordinaryVolumeChangeDoesNotCauseAutomaticMute() {
        begin()
        external()
        repeat(6) { tick(300) }
        enter()
        tick(1000)
        tick(1000)
        assertFalse(media.muted)
        assertNull(receipt.pending())
    }
    @Test fun noChangeToDeliberateVolumeDuringCall() {
        begin()
        enter()
        external()
        media.level = 31
        exit()
        tick(100)
        tick(900)
        assertFalse(media.muted)
        assertEquals(1,media.adjustments)
        mute.restore()
        assertEquals(31,media.level)
    }
    @Test fun changedOutputDoesNotInheritMute() {
        begin()
        enter()
        external()
        media.route = "headphones"
        exit()
        tick(100)
        assertFalse(media.muted)
        media.route = "speaker"
        tick(400)
        assertFalse(media.muted)
    }
    @Test fun originalMuteIsNeverClaimed() {
        media.muted = true
        begin()
        enter()
        exit()
        tick(320)
        mute.restore()
        assertTrue(media.muted)
        assertEquals(0,media.adjustments)
    }
    @Test fun preexistingMuteReleasedByAnotherAppStillNotOurs() {
        media.muted = true
        begin()
        enter()
        external()
        exit()
        tick(100)
        assertEquals(0,media.adjustments)
    }
    @Test fun stopOrLocalModeCancelsAnyPendingAction() {
        begin()
        enter()
        external()
        exit()
        mute.restore()
        tick(100)
        assertFalse(media.muted)
        begin()
        enter()
        external()
        exit()
        mute.beginMuteForCast(LocalOutputMute.Policy.KEEP_LOCAL_OUTPUT)
        tick(100)
        assertFalse(media.muted)
        begin()
        enter()
        external()
        exit()
        mute.skip("isolated playback")
        tick(350)
        assertFalse(media.muted)
    }
    @Test fun noAudioDeviceInformationFailsClosed() {
        media.route = null
        begin()
        enter()
        external()
        exit()
        tick(100)
        assertFalse(media.muted)
    }
    @Test fun staleAndRepeatedNormalCallbacksDoNotOverwriteLaterUserChanges() {
        begin()
        enter()
        exit()
        tick(2000)
        external()
        tick(200)
        tick(300)
        assertFalse(media.muted)
    }
    @Test fun twoCallsInOneCastAndExternalUnmuteAfterRecovery() {
        begin()
        repeat(2) {
            enter()
            external()
            exit()
            tick(110)
            assertTrue(media.muted)
            mute.onCaptureEnergy(300.0)
        }
        assertEquals(3,media.adjustments)
        external()
        tick(300)
        assertFalse(media.muted)
    }
}
