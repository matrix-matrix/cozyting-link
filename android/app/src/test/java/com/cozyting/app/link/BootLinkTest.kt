package com.cozyting.app.link

import android.content.Intent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[29,34,35])
class BootLinkTest {
    @Test fun onlyStartCompanionWhenPairedEnabledAndUnlocked(){
        val app=RuntimeEnvironment.getApplication()
        val r=LinkBootReceiver()
        val shadow=shadowOf(app)
        val prefs=app.linkPrefs()
        val boot=Intent(Intent.ACTION_BOOT_COMPLETED)
        prefs.edit().clear().putBoolean("bootLink",true).putBoolean("enabled",true).commit()
        r.onReceive(app,boot)
        assertNull(shadow.nextStartedService)
        prefs.edit().putString("secret","fixture").commit()
        r.onReceive(app,Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED))
        assertNull(shadow.nextStartedService)
        r.onReceive(app,boot)
        val started=shadow.nextStartedService
        assertEquals(DeskService::class.java.name,started?.component?.className)
        assertNull(shadow.nextStartedService)
        prefs.edit().putBoolean("enabled",false).commit()
        r.onReceive(app,boot)
        assertNull(shadow.nextStartedService)
        prefs.edit().clear().commit()
    }
}
