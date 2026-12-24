package com.cozyting.app.cast

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[29,34])
class MediaMuteRecoveryTest {
    private class Volume(var level:Int=5,var muted:Boolean=false) : LocalOutputMute.StreamMusicVolume {
        var unmuteCalls=0
        var writeCalls=0
        var blocked=false
        override fun getIndex()=if(muted)0 else level
        override fun getMaxIndex()=15
        override fun isMuted()=muted
        override fun mute(){muted=true}
        override fun unmute(){unmuteCalls++;if(!blocked)muted=false}
        override fun setIndex(index:Int){writeCalls++;level=index}
    }
    private val app get()=RuntimeEnvironment.getApplication()
    private val prefs get()=app.getSharedPreferences("temporary_media_mute",Context.MODE_PRIVATE)
    private fun fresh(volume:Volume):LocalOutputMute{
        Settings.Global.putInt(app.contentResolver,Settings.Global.BOOT_COUNT,4)
        return LocalOutputMute(volume,journal=MediaMuteReceipt(app))
    }

    @Test fun packageReplacedWhileMuted(){
        val v=Volume()
        fresh(v).beginMuteForCast()
        assertTrue(v.muted)
        assertEquals(5,prefs.getInt("index",-1))
        val after=fresh(v)
        assertEquals(LocalOutputMute.Status.RESTORED,after.recoverPending().status)
        assertFalse(v.muted)
        assertEquals(5,v.level)
        assertFalse(prefs.contains("index"))
        fresh(v).recoverPending()
        assertEquals(1,v.unmuteCalls)
        assertEquals(0,v.writeCalls)
    }
    @Test fun nextCastInheritsOwnershipOnlyWithAReceipt(){
        val v=Volume()
        fresh(v).beginMuteForCast()
        val next=fresh(v)
        next.beginMuteForCast()
        assertEquals(5,next.snapshot().savedIndex)
        next.restore()
        assertFalse(v.muted)
        assertEquals(1,v.unmuteCalls)
        assertFalse(prefs.contains("index"))
    }
    @Test fun userMuteSurvivesStopUpdateAndAnotherCast(){
        val v=Volume(muted=true)
        val m=fresh(v)
        m.beginMuteForCast()
        assertEquals(LocalOutputMute.Status.PRESERVED_MUTE,m.restore().status)
        fresh(v).recoverPending()
        assertTrue(v.muted)
        assertEquals(0,v.unmuteCalls)
        assertFalse(prefs.contains("index"))
        val zero=Volume(level=0)
        fresh(zero).beginMuteForCast()
        assertFalse(zero.muted)
    }
    @Test fun changedVolumeWinsOverTheSavedLevel(){
        val v=Volume()
        val m=fresh(v)
        m.beginMuteForCast()
        v.level=3
        v.muted=false
        m.onCaptureEnergy(123.0)
        assertFalse(prefs.contains("index"))
        v.muted=true
        fresh(v).recoverPending()
        assertEquals(3,v.level)
        assertTrue(v.muted)
        assertEquals(0,v.unmuteCalls)
    }
    @Test fun inactiveOrChangedRoutesAreNotRestored(){
        for(kind in listOf("expired","boot","outputs","max")){
            val v=Volume()
            fresh(v).beginMuteForCast()
            val edit=prefs.edit()
            when(kind){
                "expired"->edit.putLong("when",SystemClock.elapsedRealtime()-43_200_001L)
                "boot"->edit.putInt("boot",1)
                "outputs"->edit.putString("outputs","different")
                else ->edit.putInt("max",0)
            }
            edit.commit()
            fresh(v).recoverPending()
            assertTrue(v.muted)
            assertEquals(0,v.unmuteCalls)
            assertFalse(prefs.contains("index"))
        }
    }
    @Test fun failedUnmuteRemainsPendingAndCanRetry(){
        val v=Volume()
        val m=fresh(v)
        m.beginMuteForCast()
        v.blocked=true
        assertEquals(LocalOutputMute.Status.RESTORE_PENDING,m.restore().status)
        assertTrue(v.muted)
        assertTrue(prefs.contains("index"))
        v.blocked=false
        fresh(v).recoverPending()
        assertFalse(v.muted)
        assertEquals(0,v.writeCalls)
    }
    @Test fun uncertainMuteNeedsPermissionAndDoesNotRaiseVolume(){
        val v=Volume()
        fresh(v).beginMuteForCast()
        val record=MediaMuteReceipt(app)
        assertTrue(record.claim()!!.automatic)
        prefs.edit().putBoolean("confirmed",false).commit()
        val candidate=record.claim()!!
        assertEquals(5,candidate.index)
        assertFalse(candidate.automatic)
        fresh(v).recoverPending()
        assertTrue(v.muted)
        assertEquals(0,v.unmuteCalls)
        assertEquals(0,v.writeCalls)
        assertTrue(prefs.contains("index"))
        prefs.edit().putBoolean("confirmed",true).commit()
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(100))
        assertFalse(record.claim()!!.automatic)
        fresh(v).recoverPending()
        assertTrue(v.muted)
        record.clear()
    }

    @Test fun foregroundQuestionRespectsKeepMuted(){
        val activity=Robolectric.buildActivity(android.app.Activity::class.java).setup()
        try {
            val screen=activity.get()
            activity.windowFocusChanged(true)
            val v=AndroidStreamMusicVolume.fromAttachedContext(screen)
            v.setIndex(4)
            v.unmute()
            val journal=MediaMuteReceipt(screen.applicationContext)
            Settings.Global.putInt(app.contentResolver,Settings.Global.BOOT_COUNT,4)
            journal.remember(4)
            v.mute()
            assertTrue(v.isMuted())
            MediaMuteReceipt.promptIfUncertain(screen)
            val dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
            assertTrue(dialog!=null && dialog.isShowing)
            dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertFalse(prefs.contains("index"))
            assertTrue(v.isMuted())
        } finally {activity.pause().stop().destroy()}
    }

    @Test fun phoneCrashRestoresOnlyLocalMediaAndNeverUsesSpeakerMuteAsEvidence() {
        val v=Volume(level=7)
        val gate=SpeakerGate()
        gate.begin()
        gate.set(gate.id,true)
        assertFalse(prefs.contains("index"))
        fresh(v).beginMuteForCast()
        assertTrue(v.muted)
        // A new process has a fresh speaker gate. The existing receipt alone
        // controls local recovery, independent of the live desktop stream.
        fresh(v).recoverPending()
        assertFalse(v.muted)
        assertEquals(7,v.level)
        assertFalse(SpeakerGate().muted)
        assertTrue(gate.muted)
        val originalMute=Volume(level=5,muted=true)
        fresh(originalMute).recoverPending()
        assertEquals(0,originalMute.unmuteCalls)
        assertTrue(originalMute.muted)
    }
}
