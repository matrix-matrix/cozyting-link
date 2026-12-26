package com.cozyting.app.link

import android.media.AudioManager
import android.view.KeyEvent
import com.cozyting.app.CastService
import com.cozyting.app.cast.CastLevels
import com.cozyting.app.cast.CastVolumeSession
import com.cozyting.app.cast.RoomBalance
import com.cozyting.app.cast.VolumeKeyCastSession
import com.cozyting.app.cast.VolumeKeyServiceControl
import com.cozyting.app.ui.PrefsCastSettingsStore
import org.json.JSONObject

/** Bluetooth hands playback to Android, so no capture service owns the keys. */
internal class BluetoothKeys(private val owner: DeskService) {
    private val settings by lazy { PrefsCastSettingsStore(owner) }
    private var keys: VolumeKeyCastSession?=null
    private var unwatch:(()->Unit)?=null
    private var remote: CastVolumeSession?=null
    val temporary get()=keys?.isTemporary()==true
    private fun enabled()=DeskLink.btLive && DeskLink.canControl && settings.remoteKeys &&
        owner.linkPrefs().getBoolean("control",false) && !CastService.running.get()
    fun sync(playing:Boolean) {
        if(!enabled()){close();return}
        runCatching {
            val session=remote ?: CastVolumeSession(owner, ::enabled) { current,wanted,levels ->
                if(!enabled() || levels.isEmpty())return@CastVolumeSession null
                val policy=settings.volumeGuardPolicy()
                val limit=if(policy.enabled && current>policy.normalizedSafeLimit)minOf(wanted,current) else wanted
                val basis=if(DeskLink.waitingVolume)settings.roomBalance else DeskLink.desktopBalance()
                val plan=RoomBalance.safe(current,levels,limit,policy,basis)
                if(current==plan.volume)return@CastVolumeSession current
                if(!DeskLink.roomVolume("",plan.volume))return@CastVolumeSession null
                settings.saveMasterVolume(plan.volume)
                settings.roomBalance=plan.origin
                settings.saveSpeakerVolumes(settings.loadSpeakerVolumes()+plan.levels)
                CastService.levelsChanged()
                plan.volume
            }.also { remote=it }
            if(!DeskLink.waitingVolume)
                session.sync(JSONObject(DeskLink.desktopStats()),true,DeskLink.desktopLevels().first)
            session.onSourcePlaying(if(playing)"bt" else null)
            if(keys==null && session.acceptsKeys() && settings.volumeKeysOnDemand &&
                VolumeKeyServiceControl.state(owner).canWrite){
                val assistant=VolumeKeyServiceControl.newSession(owner)
                keys=assistant
                unwatch=VolumeKeyServiceControl.observe(owner,assistant)
                assistant.onStreaming(settings.volumeKeysOnDemand && settings.remoteKeys)
            }
            if(!settings.volumeKeysOnDemand)finishKeys()
        }.onFailure { close() }
    }

    fun dispatch(event:KeyEvent):Boolean {
        val v=remote?:return false
        if(!v.acceptsKeys())return false
        val direction=when(event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN->AudioManager.ADJUST_LOWER
            KeyEvent.KEYCODE_VOLUME_UP->AudioManager.ADJUST_RAISE
            else->return false
        }
        if(event.action==KeyEvent.ACTION_DOWN)v.setFromKey(CastLevels.adjust(v.keyLevel,direction))
        return true
    }
    private fun finishKeys() {
        runCatching { unwatch?.invoke() };unwatch=null
        runCatching { keys?.finish() };keys=null
    }
    fun close(){
        runCatching { remote?.release() };remote=null
        finishKeys()
    }
}
