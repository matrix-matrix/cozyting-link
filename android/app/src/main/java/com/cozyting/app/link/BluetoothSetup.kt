package com.cozyting.app.link

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import com.cozyting.app.CastService
import com.cozyting.app.R

/** Pair only from a visible activity, with the adapter offered by this Link peer. */
@SuppressLint("MissingPermission")
internal class BluetoothSetup(private val page:DeskActivity,private val changed:()->Unit) {
    private val main=Handler(Looper.getMainLooper())
    private var restriction=""
    private var pairing=false
    private fun sameTrack()=restriction.isEmpty() || CastService.running.get() &&
        CastService.audioStatus=="limited" && !CastService.paused &&
        CastService.limitedApp.ifBlank { label(R.string.bt_player) }==restriction
    private var chooseAfter=false
    private var startAfter=false
    private var waiting=false
    private var requested=false
    private var expected=""
    private var since=0L
    private var bondAsked=false
    var withSetup=false
    private var consentAuto=false
    var afterLink=false
    private var error=false
    private fun label(id:Int)=page.getString(id)
    private fun notify(id:Int)=Toast.makeText(page,id,Toast.LENGTH_LONG).show()
    private val bt get()=DeskLink.bt
    fun status():String{
        val b=bt?:return label(R.string.bt_offline)
        return label(when{
            !DeskLink.online->R.string.bt_offline
            !b.supported->R.string.bt_update
            !b.canUse->R.string.bt_need_control
            error->R.string.bt_pair_guide
            waiting->R.string.bt_pending
            DeskLink.state.optBoolean("btChanging")->R.string.bt_checking
            b.live && b.path=="active"->R.string.bt_active
            b.live->R.string.bt_checking
            DeskLink.state.optString("btIssue")=="BtNoSource"->R.string.bt_pick
            DeskLink.state.optString("btIssue").isNotBlank()->R.string.bt_failed
            b.bound->R.string.bt_ready
            else->R.string.bt_pair_guide
        })
    }
    fun automatic(on:Boolean) {
        val b=bt
        if(b==null || !b.supported || !b.canUse){
            notify(if(!DeskLink.online) R.string.bt_offline else R.string.bt_need_control)
            changed()
            return
        }
        if(b.bound){b.setAuto(on);changed();return}
        if(!on){changed();return}
        changed()
        AlertDialog.Builder(page).setTitle(R.string.bt_guide_title)
            .setMessage(label(R.string.bt_explain)+"\n\n"+label(R.string.bt_guide))
            .setPositiveButton(R.string.bt_setup){_,_-> consentAuto=true;start(false)}
            .setNegativeButton(android.R.string.cancel,null).show()
    }
    fun mode(on:Boolean,now:Boolean=false){
        val b=bt
        if(b==null || !b.supported){notify(R.string.bt_offline);return}
        if(!on){cancel();b.choose(false);changed();return}
        if(b.bound && DeskLink.relay && b.canUse){
            if(!b.choose(true,true))notify(R.string.bt_failed)
            changed();return
        }
        if(!b.canUse){notify(R.string.bt_need_control);return}
        AlertDialog.Builder(page).setTitle(R.string.bt_compat)
            .setMessage(label(R.string.bt_explain)+"\n\n"+label(if(b.bound)R.string.bt_details else R.string.bt_guide))
            .setPositiveButton(if(b.bound)R.string.bt_choose else R.string.bt_setup){_,_->
                if(b.bound){if(!b.choose(true,now))notify(R.string.bt_failed);changed()}
                else start(true,now)
            }.setNegativeButton(android.R.string.cancel,null).show()
    }

    fun level(n:Int){
        val b=bt?:return
        if(!b.bound){mode(true);return}
        if(n==0){b.selectLevel(0);changed();return}
        AlertDialog.Builder(page).setTitle(R.string.bt_gain)
            .setMessage(page.getString(R.string.bt_level_confirm,n))
            .setPositiveButton(R.string.bt_confirm){_,_->
                if(b===bt && b.bound){b.selectLevel(n);changed()}
            }.setNegativeButton(android.R.string.cancel,null).show()
    }

    fun start(choose:Boolean,now:Boolean=false){
        val b=bt?:return
        if(!b.canUse || !b.supported){notify(R.string.bt_need_control);return}
        chooseAfter=choose
        startAfter=now
        expected=page.linkPrefs().getString("fingerprint",null).orEmpty()
        if(expected.isEmpty())return
        since=SystemClock.elapsedRealtime()
        waiting=true;error=false;requested=false;bondAsked=false;pairing=false
        if(!b.permitted && Build.VERSION.SDK_INT>=31){
            page.requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT),5015)
        }else pump()
        changed()
    }

    fun cancel(){
        waiting=false;pairing=false;afterLink=false;restriction=""
        main.removeCallbacksAndMessages(null)
        bt?.pending=false;consentAuto=false
    }

    fun result(){
        if(!waiting)return
        if(bt?.permitted==true)pump() else fail(R.string.bt_permission)
    }
    private fun fail(label:Int){
        cancel();error=true;notify(label);changed()
    }

    fun update(){
        val b=bt?:return
        if(!page.hasWindowFocus())return
        if(page.intent.getBooleanExtra("btGuide",false)){
            page.intent.removeExtra("btGuide")
            automatic(true);return
        }
        if(page.intent.hasExtra("btRestricted") && b.supported && b.canUse && !waiting){
            restriction=page.intent.getStringExtra("btRestricted").orEmpty()
            page.intent.removeExtra("btRestricted")
            if(sameTrack()){start(true,true);return}
            restriction=""
        }
        if(afterLink && DeskLink.online && b.supported && !waiting){
            afterLink=false;start(false);return
        }
        if(b.guide && DeskLink.online && !waiting) {
            b.guide=false;automatic(true);return
        }
        if(waiting && b.permitted)pump()
    }

    private fun pump(){
        if(!waiting || page.isFinishing || page.isDestroyed)return
        val b=bt?:return
        if(!b.supported || !b.canUse || expected!=page.linkPrefs().getString("fingerprint",null))
            return fail(R.string.bt_offline)
        if(!b.enabled)return fail(R.string.bt_enable)
        if(!requested){requested=true;b.setup()}
        val elapsed=SystemClock.elapsedRealtime()-since
        if(elapsed>90000)return fail(R.string.bt_pair_guide)
        val pc=b.addressForConsent()
        if(pc==null){
            if(elapsed>10000)fail(R.string.bt_enable)
            return
        }
        val device=runCatching{b.adapter?.getRemoteDevice(pc)}.getOrNull()?:return fail(R.string.bt_enable)
        when(runCatching{device.bondState}.getOrDefault(-1)){
            BluetoothDevice.BOND_BONDED->{
                b.remember(pc)
                if(consentAuto){consentAuto=false;b.setAuto(true)}
                waiting=false;error=false;pairing=false
                DeskLink.service?.shareTransport()
                if(chooseAfter && sameTrack() && !b.choose(true,startAfter,restriction))notify(R.string.bt_failed)
                else notify(R.string.bt_ready)
                restriction=""
                changed()
            }
            BluetoothDevice.BOND_BONDING->pairing=true
            BluetoothDevice.BOND_NONE->{
                if(pairing || (bondAsked && elapsed>14000))return fail(R.string.bt_pair_guide)
                if(!bondAsked && page.hasWindowFocus()){
                    bondAsked=true
                    DeskLink.send(packet("btPair"))
                    if(!runCatching{device.createBond()}.getOrDefault(false)) fail(R.string.bt_pair_guide)
                }
            }
            else->fail(R.string.bt_pair_guide)
        }
    }
    fun settings(){runCatching{page.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))}}
}
