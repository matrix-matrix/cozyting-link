package com.cozyting.app.link

import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.cozyting.app.compat.QuickSettingsTileCompat

class DeskTileService:TileService(){
    override fun onStartListening(){
        super.onStartListening()
        qsTile?.apply{
            label="电脑协同"
            state=if(DeskLink.online)Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            subtitle=when{
                DeskLink.relay->"混音中"
                DeskLink.pcLive->"遥控电脑"
                DeskLink.online->"已连接"
                else->"打开连接面板"
            }
            updateTile()
        }
    }
    override fun onClick(){
        super.onClick()
        val go={QuickSettingsTileCompat.startActivityAndCollapse(this,
            Intent(this,DeskActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}
        if(isLocked)unlockAndRun(go)else go()
    }
}
