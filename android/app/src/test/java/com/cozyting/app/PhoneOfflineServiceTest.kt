package com.cozyting.app

import android.os.Looper
import com.cozyting.app.cast.LocalOutputMute
import com.cozyting.app.link.DeskLink
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class PhoneOfflineServiceTest {
    private class Output : LocalOutputMute.StreamMusicVolume {
        var muted=false
        var level=5
        override fun getIndex()=level
        override fun getMaxIndex()=15
        override fun isMuted()=muted
        override fun mute(){ muted=true }
        override fun unmute(){ muted=false }
        override fun setIndex(index:Int){ fail("Do not transfer a previous device volume") }
    }
    @After fun reset() {
        CastService.running.set(false)
        CastService.source="silent"
        CastService.handle=0
        CastService.lastFailMessage=""
        DeskLink.relay=false
        DeskLink.awaitingResume=false
        DeskLink.mixSession=""
    }

    @Test fun overnightMixStopsWithoutLaunchingSettings() = offline(true)
    @Test fun directCastStopsAndRestoresCurrentOutput() = offline(false)

    @Test fun callerDoesNotPauseOrStartActivitiesOnLostCapture() {
        for (reason in listOf(PhoneReturn.DEBUG_UNAVAILABLE, PhoneReturn.INPUT_LOST)) {
            val controller = Robolectric.buildService(CastService::class.java).create()
            val service = controller.get()
            val output = Output()
            val mute = LocalOutputMute(output, restoreVolumeIndex = true)
            mute.beginMuteForCast()
            output.level = 2
            ReflectionHelpers.setField(service, "localMute", mute)
            CastService.running.set(true)
            CastService.handle = 0L
            CastService.source = "app"
            DeskLink.relay = true
            DeskLink.mixSession = "original"
            CastService.lastFailMessage = service.getString(R.string.cast_debug_retry_detail)
            ReflectionHelpers.callInstanceMethod<Unit>(service, "returnPhoneOutput",
                ReflectionHelpers.ClassParameter.from(PhoneReturn::class.java, reason))
            assertFalse(CastService.running.get())
            assertFalse(output.muted)
            assertEquals(2, output.level)
            assertFalse(DeskLink.relay)
            assertEquals("", DeskLink.mixSession)
            assertEquals("", CastService.lastFailMessage)
            assertTrue(CastService.recentEventsSnapshot().any { "trigger=" + reason.trigger in it })
            assertNull(shadowOf(service).nextStartedActivity)
            controller.destroy()
        }
    }

    private fun offline(relay:Boolean) {
        val controller=Robolectric.buildService(CastService::class.java).create()
        val service=controller.get()
        val output=Output()
        val mute=LocalOutputMute(output,restoreVolumeIndex=true)
        mute.beginMuteForCast()
        output.level=0
        ReflectionHelpers.setField(service,"localMute",mute)
        CastService.running.set(true)
        CastService.handle=0L
        CastService.source="app"
        CastService.lastFailMessage=service.getString(R.string.cast_debug_retry_detail)
        DeskLink.relay=relay
        DeskLink.awaitingResume=relay
        if (relay) DeskLink.mixSession="original"
        val main=shadowOf(Looper.getMainLooper())
        assertTrue(ReflectionHelpers.callInstanceMethod<Boolean>(service,"checkPhoneNetwork"))
        main.idleFor(Duration.ofMillis(44_999L))
        assertTrue(CastService.running.get())
        assertTrue(output.muted)
        main.idleFor(Duration.ofMillis(1L))
        assertFalse(CastService.running.get())
        assertFalse(DeskLink.awaitingResume)
        assertFalse(DeskLink.relay)
        assertEquals("",DeskLink.mixSession)
        assertEquals("",CastService.lastFailMessage)
        assertTrue(CastService.recentEventsSnapshot().any { "trigger=lan_offline_limit" in it })
        assertFalse(output.muted)
        assertEquals(0,output.level)
        assertNull(shadowOf(service).nextStartedActivity)
        controller.destroy()
    }
}
