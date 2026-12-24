package com.cozyting.app.link

import android.content.Intent
import com.cozyting.app.R
import com.cozyting.app.ui.AppLocaleManager
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.cozyting.app.compat.QuickSettingsTileCompat

class DeskTileService:TileService(){
    override fun onStartListening(){
        super.onStartListening()
        val ctx=AppLocaleManager.localizedContext(this)
        qsTile?.apply{
            label=ctx.getString(R.string.desk_title)
            state=if(DeskLink.online)Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            subtitle=when{
                DeskLink.relay->ctx.getString(R.string.desk_mixing)
                DeskLink.pcLive->ctx.getString(R.string.desk_remote)
                DeskLink.online->ctx.getString(R.string.desk_connected)
                else->ctx.getString(R.string.desk_open)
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
