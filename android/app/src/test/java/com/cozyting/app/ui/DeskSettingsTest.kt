package com.cozyting.app.ui

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.cozyting.app.CastService
import com.cozyting.app.R
import com.cozyting.app.link.DeskActivity
import com.cozyting.app.link.DeskLink
import com.cozyting.app.link.OutputChoice
import com.cozyting.app.link.linkPrefs
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="zh-rCN-w392dp-h954dp-xhdpi")
class DeskSettingsTest {
    private fun all(view:View):List<View> = listOf(view) + if(view is ViewGroup)
        (0 until view.childCount).flatMap { all(view.getChildAt(it)) } else emptyList()

    @Test fun linkedSettingsShowStatusAndMixerWithoutDuplicateActions() {
        val prefs=RuntimeEnvironment.getApplication().linkPrefs()
        prefs.edit().putString("secret","test").putBoolean("enabled",false).commit()
        val before=DeskLink.state
        val oldStatus=DeskLink.status
        val live=CastService.running.get()
        val online=DeskLink.online
        val relay=DeskLink.relay
        val ctl=Robolectric.buildActivity(DeskActivity::class.java)
        try {
            DeskLink.status="已连接"
            DeskLink.online=true
            DeskLink.state=JSONObject().put("active",true).put("receiving",true)
                .put("control",true).put("accept",true)
            CastService.running.set(true)
            DeskLink.relay=true
            val a=ctl.create().get()
            val controls=all(a.findViewById(android.R.id.content))
            val labels=controls.filterIsInstance<TextView>()
            assertTrue(labels.any{!it.isClickable && it.text.contains(a.getString(R.string.route_mix))})
            assertTrue(labels.any{it.text.toString()==a.getString(R.string.route_win_controls)})
            assertTrue(labels.any{it.text.toString()==a.getString(R.string.route_mix_controls)})
            for(route in OutputChoice.entries){
                assertFalse(controls.any{it.contentDescription?.toString()?.startsWith(a.getString(route.title))==true})
            }
            assertFalse(labels.any{it.text.toString() in setOf("暂停传输","恢复传输")})
            assertTrue(labels.any{it.isClickable && it.text.toString()=="播放 / 暂停"})
        } finally {
            ctl.destroy()
            prefs.edit().clear().commit()
            DeskLink.state=before
            DeskLink.status=oldStatus
            DeskLink.online=online
            DeskLink.relay=relay
            CastService.running.set(live)
        }
    }
}
