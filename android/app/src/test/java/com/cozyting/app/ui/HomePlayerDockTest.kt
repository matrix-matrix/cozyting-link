package com.cozyting.app.ui

import com.cozyting.app.capture.CaptureScopeMode
import com.cozyting.app.link.SpeakerAssignment
import android.graphics.Rect
import android.widget.ScrollView
import androidx.core.view.ViewCompat
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.cozyting.app.CastService
import com.cozyting.app.MainActivity
import com.cozyting.app.R
import com.cozyting.app.capture.FavoriteAudioSource
import com.cozyting.app.capture.LaunchableApp
import com.cozyting.app.cast.CastProtocol
import com.cozyting.app.cast.CastRouteSelection.Device
import com.cozyting.app.cast.CastRouteSelection.Kind
import com.cozyting.app.cast.NowPlayingInfo
import com.cozyting.app.link.DeskLink
import com.cozyting.app.link.PcPlayerDock
import com.cozyting.app.link.DeskService
import com.cozyting.app.link.TransmitQueue
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w369dp-h750dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomePlayerDockTest {
    @Test fun pinnedPlayerAndDesktopTintTrackTheConnectionInBothThemes() {
        val controller = Robolectric.buildActivity(MainActivity::class.java, Intent().putExtra("ui_preview",true)).setup()
        val activity = controller.get()
        try {
            val devices = listOf(
                Device("this","本机播放",Kind.THIS_DEVICE,true),
                Device("192.0.2.10","家庭屏 10",Kind.SPEAKER,true,true,protocol=CastProtocol.MIPLAY,roomName="客厅"),
                Device("192.0.2.11","家庭屏 10",Kind.SPEAKER,true,true,protocol=CastProtocol.MIPLAY,roomName="卧室")
            )
            val rooms = devices.drop(1)
            val levels = rooms.mapIndexed { i,d -> d.id to (42 - i*8) }.toMap()
            val stats = JSONObject().put("receivers",JSONArray().apply {
                for (d in rooms) put(JSONObject().put("ip",d.id).put("phase","streaming")
                    .put("ui_state","streaming").put("volume_now",levels[d.id]).put("display_latency_ms",510))
            })
            val apps = listOf(LaunchableApp("com.example.read","番茄小说",true),LaunchableApp("com.example.music","QQ音乐",true))
            // Connect the real controls to an in-memory transmission queue.
            // Do not start a socket, foreground service or native network scan.
            val queue=TransmitQueue()
            val server=Robolectric.buildService(DeskService::class.java).get()
            DeskService::class.java.getDeclaredField("queue").apply{isAccessible=true}.set(server,queue)
            val outputs=JSONArray()
            rooms.forEach{d->outputs.put(JSONObject().put("id",d.id).put("on",true).put("phase","streaming").put("estimate",510).put("volume",levels[d.id]))}
            for (dark in listOf(false, true)) {
                DeskLink.online = true
                DeskLink.relay = true
                DeskLink.state = JSONObject().put("control",true).put("accept",true).put("active",true).put("receiving",true)
                    .put("master",42).put("rooms",outputs).put("delay",250).put("retryReceiverV",1)
                    .put("muteSession","test-cast").put("castMuted",false)
                activity.applyUiPreviewStateForTest(dark,
                    NowPlayingInfo("山间来信 · 第十二章","番茄小说",1260000,396000,true,null,"com.example.read",true,""),
                    devices, levels.keys, apps, apps.map { FavoriteAudioSource(it.packageName, true) },
                    "com.example.read","番茄小说",true,42,levels,true,stats)
                // Render the settled service state, after the initial start request.
                controller.pause().resume()
                val root = activity.findViewById<View>(android.R.id.content)
                fun exact(n: Int) = View.MeasureSpec.makeMeasureSpec(n,View.MeasureSpec.EXACTLY)
                DeskLink.service=server
                server.assignment = SpeakerAssignment(rooms.associate { it.id to 3 })
                DeskLink.state.put("duck",true).put("duckPercent",32).put("pc",100).put("mediaState","playing").put("mediaSerial",9)
                fun field(name: String) = MainActivity::class.java.getDeclaredField(name)
                    .apply { isAccessible = true }.get(activity)
                fun call(name: String) {
                    MainActivity::class.java.getDeclaredMethod(name)
                        .apply { isAccessible = true }.invoke(activity)
                }
                val player = field("pcPlayerCard") as PcPlayerDock
                val devicesBox = field("deviceList") as LinearLayout
                val routes = field("homeRoutes") as LinearLayout
                val shortcut = field("desktopShortcut") as TextView
                val scope = field("scopeButton") as TextView
                val main = devicesBox.parent as LinearLayout
                val scroll = main.parent.parent as ScrollView
                fun bounds(view: View) = Rect(0, 0, view.width, view.height).also {
                    (root as android.view.ViewGroup).offsetDescendantRectToMyCoords(view, it)
                }
                fun layout(width: Int, height: Int) {
                    root.measure(exact(width), exact(height))
                    root.layout(0, 0, width, height)
                }
                val dp = { n: Int -> UiComponents.dp(activity, n) }
                call("renderDevices")
                call("refreshHomeRoutes")
                // Resuming the activity can schedule an empty player update. Deliver
                // the fixture after the main queue settles, just like a real player.
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                MainActivity::class.java.getDeclaredField("nowPlaying").apply {
                    isAccessible = true
                }.set(activity, NowPlayingInfo("山间来信 · 第十二章", "番茄小说", 1260000, 396000,
                    true, null, "com.example.read", true, ""))
                call("bindNowPlaying")
                layout(738, 1500)
                val controls = ArrayList<View>()
                root.findViewsWithText(controls, activity.getString(R.string.main_play_pause_desc),
                    View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                val play = controls.single()

                fun assertFit(width: Int, height: Int, allVisible: Boolean) {
                    layout(width, height)
                    assertTrue(player.isShown)
                    assertEquals(height, bounds(player).bottom)
                    assertEquals(width, player.width)
                    assertEquals(dp(112), player.height)
                    val row = player.keys
                    assertEquals(dp(48), row.height)
                    for (i in 0..2) {
                        assertTrue(row.getChildAt(i).width >= dp(48))
                        val key = row.getChildAt(i)
                        val iconX = key.left + (key.width + key.paddingLeft - key.paddingRight) / 2f
                        assertEquals(row.width / 2f + (i - 1) * dp(77), iconX, 1f)
                    }
                    assertEquals(bounds(scroll).bottom, bounds(player).top)
                    assertTrue(play.isShown)
                    assertEquals(dp(42), play.height)
                    assertEquals(2, devicesBox.childCount)
                    assertEquals(2, routes.childCount)
                    for (i in 0..1) {
                        assertEquals(dp(112), devicesBox.getChildAt(i).height)
                        assertTrue(routes.getChildAt(i).height >= dp(56))
                    }
                    for (action in listOf(shortcut, scope)) {
                        assertEquals(2 * dp(5), action.compoundPaddingRight - action.compoundPaddingLeft)
                        assertEquals(0, action.layout.getEllipsisCount(0))
                        assertNotNull(action.compoundDrawablesRelative[2])
                    }
                    val initial = bounds(player)
                    if (allVisible) {
                        assertTrue("main=" + bounds(main).bottom + " available=" + bounds(scroll).bottom,
                            bounds(main).bottom <= bounds(scroll).bottom)
                    } else {
                        scroll.scrollTo(0, height)
                        assertTrue(scroll.scrollY > 0)
                        assertEquals(initial, bounds(player))
                        assertTrue(bounds(devicesBox).bottom < bounds(player).top)
                        scroll.scrollTo(0, 0)
                    }
                }
                assertFit(738, 1500, false)
                assertFit(720, 1440, false)
                assertFit(680, 1420, false)
                assertFit(738, 1896, true)

                fun assertConnection(online: Boolean, control: Boolean) {
                    DeskLink.online = online
                    DeskLink.state.put("control", control).put("active", false)
                    call("refreshHomeRoutes")
                    layout(738, 1500)
                    assertEquals(online, shortcut.isActivated)
                    assertEquals(online && control, player.isShown)
                    val label = if (online) R.string.desk_connected else R.string.desk_pc_off
                    assertEquals(activity.getString(label), ViewCompat.getStateDescription(shortcut))
                    val palette = UiPalette.forMode(dark)
                    val tint = if (online) palette.accentBright else palette.textSecondary
                    val icon = shortcut.compoundDrawablesRelative[2]
                    val bitmap = Bitmap.createBitmap(icon.bounds.width(), icon.bounds.height(), Bitmap.Config.ARGB_8888)
                    icon.draw(Canvas(bitmap))
                    assertTrue((0 until bitmap.width).any { x ->
                        (0 until bitmap.height).any { y -> bitmap.getPixel(x, y) == tint }
                    })
                    bitmap.recycle()
                }
                assertConnection(true, true)
                assertConnection(true, false)
                assertConnection(false, true)
                assertConnection(true, true)
                DeskLink.state.put("active", true)
                call("refreshHomeRoutes")
                val prefs = field("settingsStore") as PrefsCastSettingsStore
                val header = player.header
                val title = header.getChildAt(0) as TextView
                val duck = header.getChildAt(1) as android.widget.ToggleButton
                val amount = header.getChildAt(3) as TextView
                val keys = player.keys
                layout(738, 1500)
                assertEquals(0, title.layout.getEllipsisCount(0))
                val handle = player.handle
                assertEquals(dp(18), handle.height)
                assertEquals(player.width, handle.width)
                assertEquals(1f, handle.scaleY, 0f)
                assertTrue(prefs.pcPlayerExpanded)
                assertTrue(player.clipToOutline)
                val outline = android.graphics.Outline()
                player.outlineProvider.getOutline(player, outline)
                assertEquals(dp(UiPalette.RADIUS_CARD_DP).toFloat(), outline.radius, 0f)
                val before = scroll.height
                assertTrue(handle.performClick())
                layout(738, 1500)
                assertEquals(dp(30), player.height)
                assertEquals(-1f, handle.scaleY, 0f)
                assertEquals(before + dp(82), scroll.height)
                assertFalse(keys.isShown)
                assertFalse(PrefsCastSettingsStore(activity).pcPlayerExpanded)
                assertEquals(activity.getString(R.string.pc_player_show_controls), handle.contentDescription)
                assertEquals(player.width, handle.width)
                assertFalse(duck.isShown)
                assertFalse(amount.isShown)
                assertTrue(duck.isChecked)
                assertConnection(false, false)
                assertConnection(true, true)
                assertFalse(keys.isShown)
                assertTrue(handle.performClick())
                layout(738, 1500)
                assertEquals(activity.getString(R.string.pc_player_hide_controls), handle.contentDescription)
                assertTrue(PrefsCastSettingsStore(activity).pcPlayerExpanded)
                assertTrue(keys.isShown)
                assertTrue(duck.isShown && duck.isChecked && amount.isShown && amount.isClickable)
                assertEquals("至 32%", amount.text.toString())
                assertEquals(before, scroll.height)
                val previous = prefs.captureScopeMode
                val active = CastService.activeScopeMode
                try {
                    prefs.captureScopeMode = CaptureScopeMode.SINGLE_APP
                    CastService.activeScopeMode = CaptureScopeMode.SINGLE_APP
                    call("refreshTargetFromStore")
                    assertTrue((field("sourceCard") as View).isShown)
                    assertFit(738, 1500, false)
                } finally {
                    prefs.captureScopeMode = previous
                    CastService.activeScopeMode = active
                }
            }
        } finally {
            DeskLink.service = null
            DeskLink.online = false
            DeskLink.relay = false
            DeskLink.state = JSONObject()
            CastService.running.set(false)
            CastService.lastStats = ""
            CastService.setActiveReceiverIps(emptySet())
            controller.pause().stop().destroy()
        }
    }
}
