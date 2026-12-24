package com.cozyting.app

import android.content.Intent
import android.service.quicksettings.TileService
import com.cozyting.app.compat.QuickSettingsTileCompat
import com.cozyting.app.ui.AppLanguage
import com.cozyting.app.ui.AppLocaleManager
import com.cozyting.app.ui.PrefsCastSettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HomeAndTileTest {

    @Test
    fun quickSettingsTileCompat_gatesRequestAddTileToApi33Plus() {
        assertFalse(QuickSettingsTileCompat.canRequestAddTile(29))
        assertFalse(QuickSettingsTileCompat.canRequestAddTile(32))
        assertTrue(QuickSettingsTileCompat.canRequestAddTile(33))
        assertTrue(QuickSettingsTileCompat.canRequestAddTile(36))
    }

    @Test
    fun quickTileStringsLocalizedInZhEnJa() {
        val app = RuntimeEnvironment.getApplication()
        val labels = mutableSetOf<String>()
        val actions = mutableSetOf<String>()
        val settingsTitles = mutableSetOf<String>()

        for (lang in listOf(AppLanguage.ZH_CN, AppLanguage.EN, AppLanguage.JA)) {
            AppLocaleManager.saveSelectedLanguage(app, lang)
            val ctx = AppLocaleManager.localizedContext(app)
            assertTrue(ctx.getString(R.string.qs_tile_label).isNotBlank())
            assertTrue(ctx.getString(R.string.qs_tile_sub_idle).isNotBlank())
            assertTrue(ctx.getString(R.string.qs_tile_sub_casting_fmt, 2, 40).contains("40%"))
            assertTrue(ctx.getString(R.string.qs_tile_sub_paused_fmt, 2).contains("2"))
            assertTrue(ctx.getString(R.string.settings_qs_tile_guide_msg).isNotBlank())
            assertTrue(ctx.getString(R.string.settings_qs_tile_added_badge).isNotBlank())
            assertTrue(ctx.getString(R.string.main_qs_tile_tip_title).isNotBlank())
            assertTrue(ctx.getString(R.string.main_qs_tile_tip_sub).isNotBlank())
            assertTrue(ctx.getString(R.string.main_qs_tile_tip_dismiss_cd).isNotBlank())

            labels += ctx.getString(R.string.qs_tile_label)
            actions += ctx.getString(R.string.cast_action_devices_volume)
            settingsTitles += ctx.getString(R.string.settings_qs_tile_title)
        }
        assertEquals(3, actions.size)
        assertEquals(3, settingsTitles.size)
        assertTrue(labels.contains("窝爱听·Link"))
        assertTrue(labels.contains("CozyTing Link"))
        AppLocaleManager.saveSelectedLanguage(app, AppLanguage.SYSTEM)
    }

    @Test
    fun homeIntentReturnsToOneExistingTaskWithoutTriggeringAnOutputChange() {
        val app = RuntimeEnvironment.getApplication()
        val home = MainActivity.homeIntent(app)
        assertEquals(MainActivity::class.java.name, home.component?.className)
        assertEquals(app.packageName, home.component?.packageName)
        assertTrue(home.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertTrue(home.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP != 0)
        assertTrue(home.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP != 0)
        assertEquals(0, home.flags and (Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK))
        assertTrue(home.extras == null && home.action == null)
        assertNotNull(home.resolveActivity(app.packageManager))
    }

    @Test
    fun settingsActivity_rendersQuickTileEntryWithoutCrash() {
        val controller = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        val activity = controller.get()
        assertNotNull(activity.window.decorView)
        controller.pause().stop().destroy()
    }

    @Test
    fun qsTilePreferencesIntent_resolvesToMainActivity() {
        val app = RuntimeEnvironment.getApplication()
        val intent = Intent(TileService.ACTION_QS_TILE_PREFERENCES).setPackage(app.packageName)
        val resolved = app.packageManager.queryIntentActivities(intent, 0)
        assertTrue(
            "Expected MainActivity to handle ACTION_QS_TILE_PREFERENCES",
            resolved.any { it.activityInfo.name == MainActivity::class.java.name },
        )
    }

    @Test
    fun qsTileOnboardingFlags_persistAndControlVisibility() {
        val app = RuntimeEnvironment.getApplication()
        val store = PrefsCastSettingsStore(app)
        assertFalse(store.qsTileAdded)
        assertFalse(store.qsTileTipDismissed)

        store.qsTileAdded = true
        assertTrue(PrefsCastSettingsStore(app).qsTileAdded)

        store.qsTileAdded = false
        store.qsTileTipDismissed = true
        assertFalse(PrefsCastSettingsStore(app).qsTileAdded)
        assertTrue(PrefsCastSettingsStore(app).qsTileTipDismissed)

        // Reset clean state
        store.qsTileTipDismissed = false
    }
}
