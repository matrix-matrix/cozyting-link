package com.cozyting.app.ui

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.cozyting.app.MainActivity
import com.cozyting.app.R
import com.cozyting.app.link.DeskActivity
import com.cozyting.app.link.DeskLink
import com.cozyting.app.link.linkPrefs
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DesktopLinkAppearanceTest {
    @Test fun volumeStepsCommitExactlyOnePointAndRespectBounds(){
        val context=RuntimeEnvironment.getApplication()
        val row=LinearLayout(context)
        val seek=android.widget.SeekBar(context).apply { max=100;progress=50 }
        val changes=mutableListOf<Int>()
        UiComponents.addVolumeSteps(row,seek,UiPalette.forMode(false),"Room") { v ->
            changes.add(v);seek.progress=v
        }
        assertEquals(3,row.childCount)
        assertSame(seek,row.getChildAt(1))
        row.getChildAt(2).performClick()
        row.getChildAt(0).performClick()
        seek.progress=0;row.getChildAt(0).performClick()
        seek.progress=100;row.getChildAt(2).performClick()
        seek.isEnabled=false;row.getChildAt(0).performClick()
        assertEquals(listOf(51,50),changes)
    }

    @Test fun compactStepsKeepTheFullTouchAreaAndDoNotChangeMasterControls() {
        val ctx = RuntimeEnvironment.getApplication()
        val scale = ctx.resources.displayMetrics.density
        for (small in listOf(false, true)) {
            val row = android.widget.LinearLayout(ctx)
            val bar = android.widget.SeekBar(ctx).apply { max = 100; progress = 50 }
            UiComponents.addVolumeSteps(row, bar, UiPalette.forMode(false), "Room", small, small) { bar.progress = it }
            assertEquals((if(small) 40 else 42) * scale, bar.layoutParams.height.toFloat(), 1f)
            for (i in listOf(0, 2)) {
                val step = row.getChildAt(i)
                assertEquals(40 * scale, step.layoutParams.height.toFloat(), 1f)
                assertEquals(40 * scale, step.layoutParams.width.toFloat(), 1f)
                assertEquals(small, step.background is android.graphics.drawable.InsetDrawable)
                assertTrue(step.performClick())
                assertEquals(if (i == 0) 49 else 50, bar.progress)
            }
        }
    }

    @Test fun pairedDesktopCardLeavesAllRoomControlsOnHome(){
        val app=RuntimeEnvironment.getApplication()
        val before=DeskLink.state
        val online=DeskLink.online
        app.linkPrefs().edit().putString("secret","fixture").putBoolean("enabled",false).commit()
        DeskLink.online=true
        DeskLink.state=org.json.JSONObject("""{"control":true,"delay":250,"rooms":[
            {"on":true,"name":"Room A","trim":25},{"on":false,"name":"Room B","trim":0}]}""")
        val controller=Robolectric.buildActivity(DeskActivity::class.java)
        try {
            val activity=controller.create().get()
            val root=activity.findViewById<View>(android.R.id.content)
            fun has(text:String):Boolean {
                val views=ArrayList<View>()
                root.findViewsWithText(views,text,View.FIND_VIEWS_WITH_TEXT)
                return views.isNotEmpty()
            }
            assertFalse(has("电脑投送延迟"))
            assertFalse(has("全组缓冲"))
            assertFalse(has("Room A"))
            assertFalse(has("让电脑重新搜索音箱"))
            assertFalse(has("Room B"))
            assertFalse(has("电脑输出设备"))
            assertTrue(has(activity.getString(R.string.pc_link_forget)))
            assertFalse(has("设备音量"))
            assertFalse(has("总音量"))
        } finally {
            controller.destroy()
            DeskLink.online=online
            DeskLink.state=before
            app.linkPrefs().edit().clear().commit()
        }
    }

    @Test fun homeHasSettingsAndGap() = checkEntry(MainActivity::class.java)

    private fun <T : Activity> checkEntry(type: Class<T>) {
        val controller = Robolectric.buildActivity(type, Intent().putExtra("ui_preview", true)).setup()
        try {
            val activity = controller.get()
            val root = activity.findViewById<View>(android.R.id.content)
            val metrics = activity.resources.displayMetrics
            fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
            root.measure(exact(metrics.widthPixels), exact(metrics.heightPixels))
            root.layout(0, 0, metrics.widthPixels, metrics.heightPixels)
            val matches = ArrayList<View>()
            root.findViewsWithText(matches, activity.getString(R.string.desktop_link_settings),
                View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
            val entry = matches.single() as TextView
            val row = if (activity is MainActivity) entry.parent as LinearLayout else entry
            val parent = row.parent as LinearLayout
            val next = (parent.indexOfChild(row) + 1 until parent.childCount)
                .map { parent.getChildAt(it) }.first { it.visibility == View.VISIBLE }
            assertEquals(UiComponents.dp(activity, 12), next.top - row.bottom)
            assertEquals(UiComponents.dp(activity, 20), entry.compoundDrawablesRelative[2].bounds.width())
            if (row is LinearLayout) {
                val scope = row.getChildAt(1) as TextView
                assertEquals(activity.getString(R.string.home_desktop_short), entry.text.toString())
                assertEquals(activity.getString(R.string.main_source_global_title), scope.text.toString())
                assertTrue(kotlin.math.abs(entry.width - scope.width) <= 1)
                val latency = ArrayList<View>()
                root.findViewsWithText(latency, activity.getString(R.string.latency_switch_desc),
                    View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                assertEquals(UiComponents.dp(activity, 32), latency.single().height)
                assertEquals(latency.single().height, entry.height)
                assertEquals(entry.height, scope.height)
                assertEquals(UiComponents.dp(activity, 10), scope.left - entry.right)
                assertEquals(1, entry.lineCount)
                assertEquals(1, scope.lineCount)
                for (button in listOf(entry, scope)) {
                    assertEquals(2 * UiComponents.dp(activity, 5),
                        button.compoundPaddingRight - button.compoundPaddingLeft)
                    assertEquals(0, button.layout.getEllipsisCount(0))
                }
            } else {
                assertEquals(entry.compoundPaddingLeft, entry.compoundPaddingRight)
                assertTrue(entry.height >= UiComponents.dp(activity, 48))
            }
            assertTrue(entry.performClick())
            assertEquals(DeskActivity::class.java.name, shadowOf(activity).nextStartedActivity.component?.className)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun linkBackgroundsAndAdaptiveIcons() {
        val app = RuntimeEnvironment.getApplication()
        val sheet = Bitmap.createBitmap(528, 256, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        for ((idx, night) in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES).withIndex()) {
            val config = Configuration(app.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
            }
            val ctx = app.createConfigurationContext(config)
            val expected = Color.parseColor(if (idx == 0) "#92DCF5" else "#154981")
            val background = requireNotNull(ctx.getDrawable(R.drawable.ic_launcher_background))
            val tile = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            background.setBounds(0, 0, 64, 64)
            background.draw(Canvas(tile))
            assertEquals(expected, tile.getPixel(32, 32))
            val icon = requireNotNull(ctx.getDrawable(R.mipmap.ic_launcher))
            if (idx == 0) {
                // Render the actual Link asset for each Windows shell size,
                // without a launcher mask from another device or a screenshot.
                val out = File("build/ui-previews/windows-icon").apply { mkdirs() }
                for (size in listOf(16, 20, 24, 32, 40, 48, 64, 96, 128, 256)) {
                    val image = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                    icon.setBounds(0, 0, size, size)
                    icon.draw(Canvas(image))
                    File(out, "$size.png").outputStream().use {
                        assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                    image.recycle()
                }
            }
            icon.setBounds(idx * 272, 0, idx * 272 + 256, 256)
            icon.draw(canvas)
            assertEquals(expected, sheet.getPixel(idx * 272 + 128, 14))
        }
        val dir = File(System.getProperty("cozyting.uiPreviewDir") ?: "build/ui-previews").apply { mkdirs() }
        File(dir, "link_icons.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
