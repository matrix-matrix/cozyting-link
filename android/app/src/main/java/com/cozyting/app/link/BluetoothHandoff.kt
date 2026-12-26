package com.cozyting.app.link

import android.content.ComponentName
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.util.Log
import com.cozyting.app.CastService
import com.cozyting.app.NowPlayingNotificationListener
import com.cozyting.app.capture.CaptureScopeMode

/** Resume only a transition we initiated, once, on the same local media session.
 * Nothing survives a disconnect, process exit, seek, competing player or timeout. */
internal class BluetoothHandoff(private val owner:DeskService) {
    private data class Held(val token:MediaSession.Token,val track:String,val pc:String,val at:Long,
                            var acknowledgedPosition:Long?=null)
    private var held:Held?=null
    private val audio=owner.getSystemService(AudioManager::class.java)
    private fun players()=owner.getSystemService(MediaSessionManager::class.java)
        .getActiveSessions(ComponentName(owner,NowPlayingNotificationListener::class.java))
        .filter { it.packageName!=owner.packageName }
    private fun MediaController.local()=playbackInfo?.playbackType==MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL
    private fun MediaController.track():String {
        val m=metadata?:return ""
        return m.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)?.takeIf {it.isNotBlank()}
            ?:m.getText(MediaMetadata.METADATA_KEY_TITLE)?.toString()?.takeIf { it.isNotBlank() }
                ?.let { it+"\n"+m.getText(MediaMetadata.METADATA_KEY_ARTIST) }.orEmpty()
    }
    fun cancel(){held=null}
    fun hold(pc:String) {
        if(held!=null || pc.isBlank() || audio.mode!=AudioManager.MODE_NORMAL ||
            !CastService.running.get() || CastService.paused || CastService.audioStatus!="limited")return
        runCatching {
            val player=players().singleOrNull { it.playbackState?.state==PlaybackState.STATE_PLAYING }?:return
            if(!player.local() || CastService.activeScopeMode==CaptureScopeMode.SINGLE_APP &&
                player.packageName!=CastService.targetPackage)return
            val state=player.playbackState?:return
            val track=player.track()
            if(track.isBlank() || state.actions and (PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE)==0L)return
            val pending=Held(player.sessionToken,track,pc,SystemClock.elapsedRealtime())
            player.transportControls.pause()
            held=pending
            Log.i("LinkBt","holding active restricted session")
            fun confirm(){
                if(held!==pending)return
                val next=runCatching{player.playbackState}.getOrNull()
                if(next?.state==PlaybackState.STATE_PAUSED){
                    pending.acknowledgedPosition=next.position
                }else if(SystemClock.elapsedRealtime()-pending.at<1200){
                    DeskLink.main.postDelayed({confirm()},100)
                }else cancel()
            }
            DeskLink.main.postDelayed({confirm()},100)
            DeskLink.main.postDelayed({if(held===pending)cancel()},15000)
        }
    }

    fun ready(pc:String) {
        val old=held?:return
        cancel()
        runCatching {
            val list=players()
            val player=list.singleOrNull { it.sessionToken==old.token }?:return
            val state=player.playbackState?:return
            if(!allowed(SystemClock.elapsedRealtime()-old.at,pc==old.pc,player.local(),player.track()==old.track,
                    old.acknowledgedPosition,state.position,state.state==PlaybackState.STATE_PAUSED,
                    audio.mode!=AudioManager.MODE_NORMAL || list.any{it.playbackState?.state==PlaybackState.STATE_PLAYING}))return
            if(state.actions and (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE)==0L)return
            player.transportControls.play()
            Log.i("LinkBt","resumed held session on verified A2DP")
        }.onFailure{Log.i("LinkBt","session no longer available")}
    }
    companion object {
        internal fun allowed(age:Long,samePc:Boolean,local:Boolean,sameTrack:Boolean,heldPosition:Long?,
                             position:Long,paused:Boolean,competing:Boolean)=
            age in 0L..15000L && samePc && local && sameTrack && paused && !competing &&
                heldPosition!=null && heldPosition>=0 && position>=0 &&
                kotlin.math.abs(heldPosition-position)<=300L
    }
}
