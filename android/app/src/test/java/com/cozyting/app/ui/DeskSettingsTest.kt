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
            DeskLink.status=R.string.desk_connected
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

    @Test fun englishOverrideOnChinesePhoneTranslatesLinkedControlsAndPairing() {
        val app = RuntimeEnvironment.getApplication()
        val prefs=app.linkPrefs()
        val oldLang=AppLocaleManager.readSelectedLanguage(app)
        val oldState=DeskLink.state
        val oldOnline=DeskLink.online
        val oldStatus=DeskLink.status
        try {
            AppLocaleManager.saveSelectedLanguage(app,AppLanguage.EN)
            DeskLink.status=R.string.desk_connected
            for(paired in listOf(true,false)){
                prefs.edit().clear().apply {
                    if(paired)putString("secret","test")
                }.putBoolean("enabled",false).commit()
                DeskLink.online=paired
                DeskLink.state=JSONObject().put("control",true).put("accept",true)
                    .put("active",true).put("receiving",true)
                val controller=Robolectric.buildActivity(DeskActivity::class.java)
                try {
                    val page=controller.create().get()
                    val texts=all(page.findViewById(android.R.id.content)).filterIsInstance<TextView>()
                        .map{it.text.toString().trim()}
                    assertTrue(texts.contains("PC link"))
                    assertEquals(!paired, texts.contains("Get the Windows app"))
                    assertTrue(texts.none { text -> text.any { it.code in 0x4e00..0x9fff } })
                    if (paired) {
                        assertTrue(texts.contains("Play/pause"))
                        assertTrue(texts.contains("Lower PC volume during phone audio"))
                        assertTrue(texts.contains("Limit peaks"))
                        assertTrue(texts.any{it.contains("Phone audio delay")})
                    } else assertTrue(texts.contains("Not paired yet"))
                } finally { controller.destroy() }
            }
        } finally {
            DeskLink.state=oldState
            DeskLink.online=oldOnline
            DeskLink.status=oldStatus
            prefs.edit().clear().commit()
            AppLocaleManager.saveSelectedLanguage(app,oldLang)
        }
    }
}
