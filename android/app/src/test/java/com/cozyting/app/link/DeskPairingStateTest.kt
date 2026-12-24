package com.cozyting.app.link

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[29,34,35],qualifiers="zh-rCN-w360dp-h760dp-xhdpi")
class DeskPairingStateTest {
    private fun collect(root: View): List<String> = when(root) {
        is ViewGroup -> (0 until root.childCount).flatMap { collect(root.getChildAt(it)) }
        is TextView -> listOf(root.text.toString())
        else -> emptyList()
    }

    @Test fun disconnectedPairCanReconnectOrForgetWhilePreservingDeviceSettings(){
        val context=RuntimeEnvironment.getApplication()
        val prefs=context.linkPrefs()
        prefs.edit().putString("secret","fixture").putBoolean("control",true)
            .putBoolean("enabled",false).putInt("trim_demo",37).commit()
        val activity=Robolectric.buildActivity(DeskActivity::class.java)
        try {
            val screen=activity.create().get()
            val text=collect(screen.findViewById(android.R.id.content))
            assertTrue("重新连接" in text && "解除配对" in text)
            assertFalse("确认配对" in text)
            DeskLink.forget(context)
            assertEquals(37,prefs.getInt("trim_demo",0))
            assertFalse(DeskLink.paired(context))
            assertFalse(prefs.contains("control"))
        } finally { activity.destroy();prefs.edit().clear().commit() }
    }

    @Test fun grantOnNewPairOnlyAndPreserveRevocationWhenReconnecting(){
        val context=RuntimeEnvironment.getApplication()
        val prefs=context.linkPrefs()
        val peer=LinkWire.Host("192.0.2.1","A".repeat(64))
        try {
            assertFalse(prefs.getBoolean("control",false))
            prefs.linkAccepted(peer,"fixture")
            assertTrue(DeskLink.paired(context) && prefs.getBoolean("control",false))
            assertTrue(prefs.getBoolean("enabled",false))
            prefs.edit().putBoolean("control",false).commit()
            prefs.linkAccepted(peer.copy(address="192.0.2.2"),null)
            assertFalse(prefs.getBoolean("control",false))
            assertEquals("192.0.2.2",prefs.getString("address",null))
            DeskLink.forget(context)
            assertFalse(prefs.contains("control"))
            prefs.linkAccepted(peer,"second")
            assertTrue(prefs.getBoolean("control",false))
        } finally { prefs.edit().clear().commit() }
    }

    @Test fun noSavedPairShowsSetupNotAnUnpairAction(){
        val activity=Robolectric.buildActivity(DeskActivity::class.java)
        try {
            val text=collect(activity.create().get().findViewById(android.R.id.content))
            assertTrue("尚未配对" in text)
            assertFalse("解除配对" in text)
            assertFalse(RuntimeEnvironment.getApplication().linkPrefs().getBoolean("control",false))
        } finally { activity.destroy() }
    }

    @Test fun codePromptDisclosesRemoteAccessBeforeConfirmation(){
        val activity=Robolectric.buildActivity(DeskActivity::class.java)
        val previous=DeskLink.host
        try {
            DeskLink.host=LinkWire.Host("192.0.2.1","A".repeat(64))
            val text=collect(activity.create().get().findViewById(android.R.id.content))
            val disclosure=text.indexOfFirst { "双向遥控" in it && "锁屏" in it }
            assertTrue(disclosure>=0 && text.indexOf("确认配对")>disclosure)
            assertFalse(RuntimeEnvironment.getApplication().linkPrefs().getBoolean("control",false))
        } finally { DeskLink.host=previous;activity.destroy() }
    }
}
