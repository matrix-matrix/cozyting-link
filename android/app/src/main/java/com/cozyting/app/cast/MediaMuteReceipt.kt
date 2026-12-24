package com.cozyting.app.cast

import android.app.Activity
import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import com.cozyting.app.CastService
import com.cozyting.app.R

/** Persist only Link's own temporary global media mute. No audio, account,
 * volume history, device addresses or Bluetooth identifiers are stored. */
internal class MediaMuteReceipt(private val context:Context):LocalOutputMute.Journal {
    private val prefs=context.getSharedPreferences("temporary_media_mute",Context.MODE_PRIVATE)
    private var touched=-1L
    private val audio=context.getSystemService(AudioManager::class.java)
    private fun boot()=runCatching{Settings.Global.getInt(context.contentResolver,Settings.Global.BOOT_COUNT)}.getOrNull()
    private fun outputs()=runCatching{
        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map{"${it.type}/${it.id}"}.sorted().joinToString(",")
    }.getOrNull()
    override fun remember(index:Int){
        if(index<=0)return
        val start=boot()?:return
        val route=outputs()?:return
        val time=SystemClock.elapsedRealtime()
        val top=runCatching{audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}.getOrNull()?:return
        if(index>top)return
        if(prefs.edit().putInt("index",index).putInt("max",top).putInt("boot",start).putBoolean("confirmed",false)
            .putLong("when",time).putString("outputs",route).commit())touched=time
    }
    override fun confirmed(){
        if(touched>=0)prefs.edit().putBoolean("confirmed",true).commit()
    }
    override fun refresh(){
        if(touched<0)return
        val now=SystemClock.elapsedRealtime()
        if(now-touched<60000L)return
        touched=now
        prefs.edit().putLong("when",now).apply()
    }
    data class Claim(val index:Int,val max:Int,val automatic:Boolean,val at:Long)
    fun claim():Claim? {
        if(!prefs.contains("index"))return null
        val index=prefs.getInt("index",0)
        val at=prefs.getLong("when",-1)
        val age=SystemClock.elapsedRealtime()-at
        val top=runCatching{audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}.getOrDefault(0)
        if(index !in 1..top || top!=prefs.getInt("max",-1) || at<0 || age !in 0..43_200_000L ||
            boot()!=prefs.getInt("boot",-1) || outputs()!=prefs.getString("outputs","?")) {
            clear()
            return null
        }
        return Claim(index,top,age<=90_000 && prefs.getBoolean("confirmed",false),at)
    }
    override fun pending():Int? {
        val c=claim()?.takeIf{it.automatic}?:return null
        touched=SystemClock.elapsedRealtime()
        return c.index
    }
    override fun clear(){
        touched=-1
        if(prefs.contains("index"))prefs.edit().clear().commit()
    }
    companion object {
        // A short-lived receipt avoids undoing a later intentional user mute.
        // Only release the stream mute here. Never force an old index onto a
        // different currently selected output after another process took over.
        fun recoverIfIdle(c:Context){
            if(CastService.running.get())return
            val context=c.applicationContext
            val journal=MediaMuteReceipt(context)
            if(!journal.prefs.contains("index"))return
            val service=AndroidStreamMusicVolume.fromAttachedContext(context)
            if(CastService.running.get())return
            if(!runCatching{service.isMuted()}.getOrElse{return}){
                journal.clear()
                return
            }
            val result=LocalOutputMute(service,restoreVolumeIndex=false,journal=journal).recoverPending()
            if(result.status==LocalOutputMute.Status.RESTORE_PENDING)
                journal.prefs.edit().putBoolean("confirmed",false).apply()
            if(result.status!=LocalOutputMute.Status.IDLE)
                android.util.Log.i("CozyLink","temporary mute recovery: "+result.status)
        }

        // The decision is rechecked when pressed. A new cast, a different
        // output or a user volume change invalidates the prompt.
        fun promptIfUncertain(screen:Activity){
            fun interactive()=!screen.isFinishing && !screen.isDestroyed &&
                !CastService.running.get() &&
                screen.getSystemService(PowerManager::class.java)?.isInteractive==true &&
                screen.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked==false
            if(!screen.hasWindowFocus() || !interactive())return
            val journal=MediaMuteReceipt(screen.applicationContext)
            val prior=journal.claim()?.takeIf{!it.automatic}?:return
            val volume=AndroidStreamMusicVolume.fromAttachedContext(screen)
            if(!runCatching{volume.isMuted()}.getOrElse{return}){ journal.clear();return }
            fun same()=!CastService.running.get() && journal.claim()==prior
            AlertDialog.Builder(screen)
                .setTitle(R.string.restore_interrupted_media)
                .setMessage(screen.getString(R.string.restore_interrupted_media_info,prior.index,prior.max))
                .setNegativeButton(R.string.recovery_leave_muted){_,_->if(same())journal.clear()}
                .setPositiveButton(R.string.recovery_restore_index){_,_->
                    if(same() && interactive()){
                        runCatching {
                            if(volume.isMuted()){
                                volume.setIndex(prior.index)
                                if(volume.isMuted())volume.unmute()
                            }
                            if(!volume.isMuted())journal.clear()
                        }
                    }
                }
                .setOnCancelListener{if(same())journal.clear()}
                .show()
        }
    }
}

/** An external package replacement may kill a service without onDestroy. */
class MediaMuteUpdateReceiver:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        if(intent.action==Intent.ACTION_MY_PACKAGE_REPLACED)MediaMuteReceipt.recoverIfIdle(context)
    }
}
