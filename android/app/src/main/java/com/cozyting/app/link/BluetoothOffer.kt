package com.cozyting.app.link

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.widget.Toast
import com.cozyting.app.CastService
import com.cozyting.app.R

/** A user gesture is required if automatic switching or pairing is unavailable. */
internal class BluetoothOffer(private val page:Activity) {
    private var offered:String?=null
    private var dialog:AlertDialog?=null
    private fun app()=CastService.limitedApp.ifBlank { page.getString(R.string.bt_player) }
    private fun valid()=CastService.running.get() && CastService.audioStatus=="limited" &&
        !CastService.paused && CastService.networkStatus.isEmpty() && !DeskLink.btLive
    private fun visible()=page.hasWindowFocus() && !page.isFinishing && !page.isDestroyed
    fun refresh(force:Boolean=false) {
        val b=DeskLink.bt
        if(!valid()){
            offered=null
            dialog?.dismiss()
            dialog=null
            if(b?.guide==true && visible()){
                b.guide=false
                page.startActivity(Intent(page,DeskActivity::class.java).putExtra("btGuide",true))
            }
            return
        }
        val name=app()
        val key="${DeskLink.relay}:${name}"
        if(offered!=key){dialog?.dismiss();dialog=null}
        if(!force && b?.allowAutomatic==true && b.readyToSwitch()){
            dialog?.dismiss();dialog=null;return
        }
        if(!visible() || dialog?.isShowing==true || b?.transitioning==true)return
        val ready=b!=null && b.canUse && b.bound
        if(!force && (offered==key || ready && b?.auto==true))return
        offered=key
        val extra=when{
            !DeskLink.online -> R.string.bt_offline
            b==null || !b.supported -> R.string.bt_update
            !b.canUse -> R.string.bt_need_control
            !ready -> R.string.bt_guide
            else -> 0
        }
        val text=page.getString(R.string.bt_offer,name)+if(extra!=0)"\n\n"+page.getString(extra) else ""
        dialog=AlertDialog.Builder(page).setTitle(R.string.bt_guide_title).setMessage(text)
            .setPositiveButton(if(ready)R.string.bt_choose else R.string.bt_setup){_,_->
                if(!valid() || app()!=name)return@setPositiveButton
                if(ready && b===DeskLink.bt) {
                    if(b?.choose(true,true,name,automatic=false)!=true)
                        Toast.makeText(page,R.string.bt_failed,Toast.LENGTH_LONG).show()
                } else page.startActivity(Intent(page,DeskActivity::class.java).putExtra("btRestricted",name))
            }.setNegativeButton(android.R.string.cancel,null).show()
    }
}
