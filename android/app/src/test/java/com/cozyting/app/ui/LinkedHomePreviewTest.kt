package com.cozyting.app.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.ToggleButton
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
import com.cozyting.app.link.PcPlayerHeader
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w392dp-h954dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LinkedHomePreviewTest {
    private fun checkDucking(player: PcPlayerDock, queue: TransmitQueue, dark: Boolean) {
        val header = player.header
        val title = header.getChildAt(0) as TextView
        val duck = header.getChildAt(1) as ToggleButton
        val full = player.context.getString(R.string.desk_duck)
        assertEquals(full, duck.text.toString())
        assertEquals(full, duck.contentDescription)
        assertTrue(duck.isShown && duck.isClickable && !duck.isChecked)
        assertTrue(title.right < duck.left && duck.right <= header.width)
        assertTrue(kotlin.math.abs(title.top + title.bottom - duck.top - duck.bottom) <= 1)
        assertEquals(1, duck.lineCount)
        assertTrue(duck.height >= 96)
        val inset = android.graphics.Rect()
        duck.background.getPadding(inset)
        assertEquals(52, duck.height - inset.top - inset.bottom)

        fun report(value: Boolean, bluetooth: Boolean = false) {
            DeskLink.state.put("duck",value).put("btLive",bluetooth)
            DeskLink.volumeObservers.toList().forEach { it() }
        }
        for (next in listOf(true, false)) {
            assertTrue(duck.performClick())
            val command = JSONObject(String(queue.next()!!.bytes))
            assertEquals("mix", command.getString("op"))
            assertEquals("duck", command.getString("k"))
            assertEquals(if (next) 1 else 0, command.getInt("v"))
            report(!next) // An older snapshot cannot undo a tap while awaiting the PC.
            assertEquals(next, duck.isChecked)
            report(next)
            assertTrue(duck.isClickable)
            assertEquals(next, duck.isChecked)
            val colors = UiPalette.forMode(dark)
            assertEquals(if (next) colors.forSpeakerRows().selectedPillText else colors.textSecondary,
                duck.currentTextColor)
            if (next) {
                val dot = duck.compoundDrawablesRelative[0] as android.graphics.drawable.GradientDrawable
                assertEquals(14, dot.bounds.width())
                assertEquals(14, dot.bounds.height())
                assertEquals(colors.statusSuccess, dot.color?.defaultColor)
            } else {
                assertNull(duck.compoundDrawablesRelative[0])
                assertEquals(0, duck.compoundDrawablePadding)
                assertEquals(duck.compoundPaddingStart, duck.compoundPaddingEnd)
            }
        }
        report(true, bluetooth = true)
        assertEquals(View.GONE, duck.visibility)
        assertTrue(player.keys.isShown)
        report(true)
        assertTrue(duck.isShown && duck.isChecked)
        report(false)
        assertFalse(duck.isChecked)
        // If sending fails, keep the last value the PC actually reported.
        val service = DeskLink.service
        try {
            DeskLink.service = null
            assertTrue(duck.performClick())
            assertFalse(duck.isChecked)
        } finally {
            DeskLink.service = service
        }
        // A state change from the PC must not send a command back to it.
        report(!dark)
        // Only a capable PC advertises the editable half. The left action
        // stays independent and changing the amount does not switch it on.
        val amount=header.getChildAt(3) as TextView
        assertEquals(View.GONE,amount.visibility)
        DeskLink.state.put("duckPercent",32).put("pc",80)
        report(true)
        val seam=header.getChildAt(2)
        assertTrue(seam.background is android.graphics.drawable.InsetDrawable)
        val surface = PcPlayerHeader::class.java.getDeclaredField("pill").apply { isAccessible = true }
        fun fill() = (surface.get(header) as android.graphics.drawable.GradientDrawable).color?.defaultColor
        val palette = UiPalette.forMode(dark)
        assertEquals(palette.forSpeakerRows().selectedPillBg, fill())
        assertEquals(UiComponents.dpf(header.context, 12f),
            (surface.get(header) as android.graphics.drawable.GradientDrawable).cornerRadius, 1f)
        report(false)
        assertEquals(palette.rowIdleBg, fill())
        assertEquals(duck.paddingStart, amount.paddingEnd)
        val space = Math.round(duck.paint.measureText(" ")).coerceAtLeast(1)
        assertEquals(space, duck.paddingEnd)
        assertEquals(space, amount.paddingStart)
        assertEquals(android.view.Gravity.START, amount.gravity and android.view.Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK)
        report(true)
        val w=header.width
        header.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),0)
        header.layout(0,0,w,header.measuredHeight)
        assertTrue(amount.isShown && amount.isClickable)
        assertEquals("至 32%",amount.text.toString())
        assertTrue(duck.right<=amount.left && amount.right<=header.width)
        assertEquals(duck.height,amount.height)
        assertEquals(duck.height-2*header.touchInset,seam.height)
        assertEquals(duck.right,seam.left)
        assertEquals(amount.left,seam.right)
        assertEquals(space, duck.compoundPaddingEnd)
        assertEquals(space, amount.compoundPaddingStart)
        assertEquals(space * 2 + seam.width,
            (amount.left + amount.compoundPaddingStart) - (duck.right - duck.compoundPaddingEnd))
        assertTrue(seam.width <= 2)
        assertTrue(amount.width >= 96)
        assertEquals(0,title.layout.getEllipsisCount(0))
        assertTrue(amount.performClick())
        val field=com.cozyting.app.link.PcPlayerHeader::class.java.getDeclaredField("panel").apply{isAccessible=true}
        val panel=field.get(header) as com.cozyting.app.link.DuckLevelPanel
        assertTrue(panel.window.isShowing)
        assertEquals(32,panel.slider.progress)
        assertTrue(panel.presets[0].performClick())
        val edit=JSONObject(String(queue.next()!!.bytes))
        assertEquals("mix",edit.getString("op"))
        assertEquals("duckPercent",edit.getString("k"))
        assertEquals(15,edit.getInt("v"))
        assertEquals(15,panel.slider.progress)
        report(true)
        assertEquals(15,panel.slider.progress)
        DeskLink.state.put("duckAck",edit.getInt("edit")).put("duckPercent",15)
        report(true)
        for (v in listOf(60,0,100,37,32)) {
            DeskLink.state.put("duckPercent",v)
            report(v!=37)
            assertEquals(v,panel.slider.progress)
            assertEquals(v!=37,duck.isChecked)
        }
        report(true,bluetooth=true)
        assertFalse(panel.window.isShowing)
        assertEquals(View.GONE,amount.visibility)
        DeskLink.state.put("duckPercent", 32)
        DeskLink.state.remove("duckAck")
        report(!dark)
    }

    @Test fun duckPanelFitsAboveBottomAnchorAndClampsToSafeFrame() {
        val geometry=com.cozyting.app.link.DuckLevelPanel
        val top=geometry.popupTop(162,2590,2235,2391,702,7)
        assertEquals(1526,top)
        assertTrue(top+702<2235)
        assertEquals(386,geometry.popupTop(165,2600,224,379,700,7))
        assertEquals(30,geometry.popupTop(30,530,250,310,500,6))
    }

    @Test fun pcHeaderAdaptsToWidthWithoutLosingTheFullAction() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val online = DeskLink.online
        val state = DeskLink.state
        try {
            DeskLink.online = true
            DeskLink.state = JSONObject().put("control", true).put("duck", true)
            for (locale in listOf(java.util.Locale.CHINA, java.util.Locale.US, java.util.Locale.JAPAN)) {
                val context = app.createConfigurationContext(android.content.res.Configuration(app.resources.configuration)
                    .apply { setLocale(locale) })
                val header = PcPlayerHeader(context, UiPalette.forMode(false))
                val title = header.getChildAt(0) as TextView
                val button = header.getChildAt(1) as ToggleButton
                val full = context.getString(R.string.desk_duck)
                if (locale == java.util.Locale.US) assertEquals("Lower PC volume during phone audio", full)
                for (width in listOf(680, 422, 538, 680)) {
                    fun display(on: Boolean) {
                        DeskLink.state.put("duck", on)
                        header.refresh()
                        header.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), 0)
                        header.layout(0, 0, width, header.measuredHeight)
                    }
                    display(true)
                    val expected = button.text.toString()
                    if (width == 422) assertEquals(context.getString(R.string.desk_duck_short), expected)
                    if (width == 680) assertEquals(full, expected)
                    assertEquals(full, button.contentDescription)
                    assertTrue(button.isChecked && title.right < button.left)
                    assertEquals(locale.toString() + " w=" + width, 0, title.layout.getEllipsisCount(0))
                    assertTrue(button.paint.measureText(expected) <= button.width - button.compoundPaddingLeft - button.compoundPaddingRight)
                    val onWidth = button.width
                    val onRight = button.right
                    val textLeft = button.left + button.compoundPaddingLeft
                    display(false)
                    assertEquals(expected, button.text.toString())
                    assertEquals(onWidth - 24, button.width) // 7 dp indicator + 5 dp gap at xhdpi
                    assertEquals(onRight, button.right)
                    assertEquals(textLeft, button.left + button.compoundPaddingLeft)
                    assertEquals(18, button.compoundPaddingLeft)
                    assertEquals(18, button.compoundPaddingRight)
                }
            }
        } finally {
            DeskLink.online = online
            DeskLink.state = state
        }
    }

    @Test fun secondLineDoesNotMoveWhenSourceButtonsToggle() {
        val controller = Robolectric.buildActivity(MainActivity::class.java, Intent().putExtra("ui_preview",true)).setup()
        try {
            val activity=controller.get()
            fun px(d:Int)=com.cozyting.app.ui.UiComponents.dp(activity,d)
            val device = Device("192.0.2.21","Screen",Kind.SPEAKER,true,false,protocol=CastProtocol.MIPLAY,roomName="North")
            val cls=MainActivity::class.java
            val render=cls.getDeclaredMethod("deviceRow",Device::class.java,Boolean::class.javaPrimitiveType).apply { isAccessible=true }
            val assignment=cls.getDeclaredField("shownAssignment").apply { isAccessible=true }
            cls.getDeclaredField("shownSources").apply { isAccessible=true }.setInt(activity,3)
            cls.getDeclaredField("displayedRoomIds").apply { isAccessible=true }.set(activity,null)
            fun bounds(mask:Int, widthDp:Int):List<Int> {
                assignment.set(activity, com.cozyting.app.link.SpeakerAssignment(mapOf(device.id to mask)))
                val card=render.invoke(activity,device,true) as LinearLayout
                card.measure(View.MeasureSpec.makeMeasureSpec(px(widthDp),View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED))
                card.layout(0,0,card.measuredWidth,card.measuredHeight)
                val top=card.getChildAt(0) as LinearLayout
                val info=card.getChildAt(1) as LinearLayout
                val address=info.getChildAt(1) as TextView
                val firstCenter=top.top+top.height/2
                val secondCenter=info.top+address.top+address.height/2
                assertEquals(px(12),firstCenter-px(12))
                assertEquals(px(8),secondCenter-firstCenter-px(24))
                if(mask!=0){
                    val gain=card.getChildAt(card.childCount-1) as LinearLayout
                    val lastCenter=gain.top+gain.height/2
                    assertEquals(px(8),lastCenter-secondCenter-px(24))
                    assertEquals(px(12),card.height-lastCenter-px(12))
                } else assertEquals(px(12),card.height-secondCenter-px(12))
                return listOf(info.left+address.left,info.top+address.top+address.baseline,info.height)
            }
            for(width in listOf(300,360,412)) {
                val idle=bounds(0,width)
                for(mask in listOf(1,2,3,0)) assertEquals(idle,bounds(mask,width))
            }
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun homeAdaptsBetweenFourDestinationsAndTwoPhoneButtons() {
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
            val discovering=MainActivity::class.java.getDeclaredField("discovering").apply{isAccessible=true}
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
                root.measure(exact(784),exact(1908))
                root.layout(0,0,784,1908)
                val status = MainActivity::class.java.getDeclaredField("headerStatusLabel").apply {
                    isAccessible = true
                }.get(activity) as TextView
                val pill = status.parent as View
                val slot = pill.parent as View
                val bar = slot.parent as LinearLayout
                assertSame(slot, bar.getChildAt(0))
                assertEquals(0, pill.left)
                assertTrue(pill.right <= slot.width && slot.right < bar.getChildAt(1).left)
                assertEquals(bar.getChildAt(1).height, pill.height)
                assertEquals(1, status.lineCount)
                assertEquals(0, status.layout.getEllipsisCount(0))
                val brand = ArrayList<View>()
                bar.findViewsWithText(brand, activity.getString(R.string.app_brand_name), View.FIND_VIEWS_WITH_TEXT)
                assertTrue(brand.isEmpty())
                fun selected(title: Int): Boolean {
                    val matches = ArrayList<View>()
                    root.findViewsWithText(matches,activity.getString(title),View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                    assertTrue(matches.single().isEnabled)
                    return matches.single().isSelected
                }
                DeskLink.service=server
                val player = MainActivity::class.java.getDeclaredField("pcPlayerCard").apply {
                    isAccessible=true
                }.get(activity) as PcPlayerDock
                assertTrue(player.isShown)
                checkDucking(player, queue, dark)
                val row = player.keys
                assertEquals(3, row.childCount)
                for ((i, key) in listOf("prev","toggle","next").withIndex()) {
                    val view=row.getChildAt(i)
                    assertTrue(view.isShown && view.height>=96 && view.width>0)
                    assertTrue(view.performClick())
                    val command=JSONObject(String(queue.next()!!.bytes))
                    assertEquals("media",command.getString("op"))
                    assertEquals(key,command.getString("key"))
                }
                val update = MainActivity::class.java.getDeclaredMethod("refreshHomeRoutes").apply { isAccessible=true }
                DeskLink.state.put("control",false)
                update.invoke(activity)
                assertEquals(View.GONE,player.visibility)
                DeskLink.state.put("control",true)
                update.invoke(activity)
                assertTrue(player.isShown)
                fun toggleMute(action:Int, next:Boolean) {
                    val mute=ArrayList<View>()
                    root.findViewsWithText(mute,activity.getString(action),View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                    assertTrue(mute.single().performClick())
                    val command = JSONObject(String(queue.next()!!.bytes))
                    assertEquals("castMute",command.getString("op"))
                    assertEquals("test-cast",command.getString("muteSession"))
                    assertEquals(next,command.getBoolean("on"))
                    DeskLink.state.put("castMuted",next)
                    DeskLink.volumeObservers.toList().forEach { it() }
                    assertEquals(42,activity.currentMasterVolumeForTest())
                }
                toggleMute(R.string.desk_mute,true)
                // After a reconnect the authoritative PC still reports a muted session.
                DeskLink.online=false
                DeskLink.volumeObservers.toList().forEach { it() }
                DeskLink.online=true
                DeskLink.volumeObservers.toList().forEach { it() }
                toggleMute(R.string.desk_unmute,false)
                val refresh=ArrayList<View>()
                root.findViewsWithText(refresh,activity.getString(R.string.main_refresh_devices_desc),
                    View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                discovering.setBoolean(activity,true)
                assertTrue(refresh.single().performClick())
                discovering.setBoolean(activity,false)
                assertEquals("discover",JSONObject(String(queue.next()!!.bytes)).getString("op"))
                val mute = MainActivity::class.java.getDeclaredField("speakerToggle").apply { isAccessible = true }
                    .get(activity) as View
                val masterRow = mute.parent as LinearLayout
                val dpScale = activity.resources.displayMetrics.density
                assertTrue(masterRow.height <= 50 * dpScale + 1)
                assertEquals(24 * dpScale, (mute.height-mute.paddingTop-mute.paddingBottom).toFloat(), 2f)
                for (ix in listOf(1,3)) {
                    val step = masterRow.getChildAt(ix)
                    val pad = android.graphics.Rect()
                    (step.background as android.graphics.drawable.InsetDrawable).getPadding(pad)
                    assertTrue(step.isClickable && step.height >= 40 * dpScale - 1)
                    assertEquals(mute.height-mute.paddingTop-mute.paddingBottom, step.height-pad.top-pad.bottom)
                    assertTrue(kotlin.math.abs(step.top+step.bottom-mute.top-mute.bottom)<=1)
                }
                for (room in rooms) {
                    val caption = room.roomName + "·" + room.name
                    val headings = ArrayList<View>()
                    root.findViewsWithText(headings, caption, View.FIND_VIEWS_WITH_TEXT)
                    val heading = headings.filterIsInstance<android.widget.TextView>().single { it.text.toString() == caption }
                    assertEquals(1, heading.lineCount)
                    assertEquals(0, heading.layout.getEllipsisCount(0))
                    val labels=ArrayList<View>()
                    root.findViewsWithText(labels,activity.getString(R.string.link_room_trim,caption),
                        View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                    val key=labels.single()
                    assertTrue(key.isClickable && key.width>0 && key.height>0)
                    val hitArea = heading.parent as android.widget.LinearLayout
                    val titleRow = hitArea.parent as android.widget.LinearLayout
                    assertTrue(hitArea.isClickable && hitArea.getChildAt(1)===heading)
                    assertTrue(hitArea.right <= titleRow.getChildAt(1).left)
                    val check = titleRow.getChildAt(titleRow.childCount - 1)
                    val checkPos = IntArray(2).also { check.getLocationInWindow(it) }
                    val trimPos = IntArray(2).also { key.getLocationInWindow(it) }
                    val density = activity.resources.displayMetrics.density
                    assertTrue(trimPos[1] - checkPos[1] - check.height >= 8 * density - 1)
                    assertEquals(24 * density, key.height.toFloat(), 1f)
                    val card = titleRow.parent as android.widget.LinearLayout
                    val gain = card.getChildAt(card.childCount - 1) as android.widget.LinearLayout
                    val step = gain.getChildAt(0)
                    assertEquals(40 * density, step.height.toFloat(), 1f)
                    val bg = step.background as android.graphics.drawable.InsetDrawable
                    val padding = android.graphics.Rect().also { bg.getPadding(it) }
                    assertEquals(key.height, step.height - padding.top - padding.bottom)
                    assertTrue(key.performClick())
                    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                    val dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
                    assertTrue(dialog.isShowing)
                    val buttons=ArrayList<View>()
                    dialog.window!!.decorView.findViewsWithText(buttons,"+10",View.FIND_VIEWS_WITH_TEXT)
                    buttons.single().performClick()
                    val edits=ArrayList<View>()
                    dialog.window!!.decorView.findViewsWithText(edits,activity.getString(R.string.link_trim_input),
                        View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                    assertEquals("10",(edits.single() as android.widget.EditText).text.toString())
                    if(dark){
                        assertTrue(DeskLink.relay && DeskLink.canControl)
                        assertTrue(dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick())
                        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                        val edit=JSONObject(String(queue.next()!!.bytes))
                        assertEquals("trim",edit.getString("op"))
                        assertEquals(room.id,edit.getString("id"))
                        assertEquals(10,edit.getInt("v"))
                        // The simulated PC acknowledges a reset to zero.
                        MainActivity::class.java.getDeclaredMethod("updateTrimLabels").apply {
                            isAccessible=true
                        }.invoke(activity)
                    }else dialog.cancel()
                    assertEquals(0,DeskLink.roomTrim(activity,room.id))
                }
                // Real assignment controls with synthetic rooms. The living room
                // gets both inputs, the bedroom only the phone.
                server.assignment = com.cozyting.app.link.SpeakerAssignment(
                    mapOf(rooms[0].id to 3, rooms[1].id to 1))
                DeskLink.state.put("mediaState","playing").put("mediaSerial",7)
                update.invoke(activity)
                fun bindFixturePlayer() {
                    val info = NowPlayingInfo("山间来信 · 第十二章","番茄小说",1260000,396000,true,null,"com.example.read",true,"")
                    MainActivity::class.java.getDeclaredField("nowPlaying").apply { isAccessible=true }.set(activity,info)
                    MainActivity::class.java.getDeclaredMethod("bindNowPlaying").apply { isAccessible=true }.invoke(activity)
                    // Robolectric's fallback CJK font adds extra top/bottom padding
                    // to both labels. Use the font metrics without this surplus in
                    // the off-screen fixture, retaining the production key sizes.
                    val playKeys = ArrayList<View>()
                    root.findViewsWithText(playKeys, activity.getString(R.string.main_play_pause_desc),
                        View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                    val key = playKeys.single()
                    val strip = key.parent as LinearLayout
                    val meta = strip.parent as LinearLayout
                    for (i in 0 until meta.childCount) {
                        (meta.getChildAt(i) as? TextView)?.includeFontPadding = false
                    }
                    root.measure(exact(784),exact(1908))
                    root.layout(0,0,784,1908)
                    // Fit the 42 dp control inside the row even when the JVM
                    // renders the two labels taller than Android does.
                    val missing = key.measuredHeight - strip.measuredHeight
                    if (missing > 0) {
                        val margins = strip.layoutParams as LinearLayout.LayoutParams
                        margins.topMargin = (margins.topMargin - missing - 2).coerceAtLeast(0)
                        strip.layoutParams = margins
                        root.measure(exact(784),exact(1908))
                        root.layout(0,0,784,1908)
                    }
                    assertTrue("Player clipped: key=${key.top}..${key.bottom} strip=${strip.height} " +
                        "metadata=${strip.top}..${strip.bottom}/${meta.height}",
                        key.top >= 0 && key.bottom <= strip.height && strip.bottom <= meta.height)
                }
                bindFixturePlayer()
                val buttons = ArrayList<View>()
                root.findViewsWithText(buttons,activity.getString(R.string.assign_menu),View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                val assign = buttons.single() as TextView
                val header = assign.parent as LinearLayout
                val count = header.getChildAt(0) as TextView
                val refreshButton = refresh.single()
                assertEquals(activity.getString(R.string.assign_menu), assign.text.toString())
                val caption = activity.getString(R.string.main_output_devices) + " · " +
                    activity.getString(R.string.main_found_castable_count, 2)
                assertEquals(caption, count.text.toString())
                assertEquals(1, count.lineCount)
                assertEquals(0, count.layout.getEllipsisCount(0))
                assertEquals(header.paddingLeft, count.left)
                assertTrue(kotlin.math.abs(count.top + count.bottom - assign.top - assign.bottom) <= 1)
                assertTrue(count.right <= assign.left && assign.right <= refreshButton.left)
                assertTrue(kotlin.math.abs(assign.top+assign.bottom-refreshButton.top-refreshButton.bottom)<=1)
                assertTrue(assign.performClick())
                val menu = MainActivity::class.java.getDeclaredField("deviceMenu").apply { isAccessible=true }
                    .get(activity) as android.widget.PopupWindow
                assertTrue(menu.isShowing)
                assertEquals(3,(menu.contentView as LinearLayout).childCount)
                val menuInset = (menu.contentView as LinearLayout).paddingLeft
                assertEquals(menuInset, menu.contentView.paddingRight)
                val maximum = com.cozyting.app.ui.UiComponents.dp(activity,282)
                assertTrue(menu.width in 1..maximum)
                val longest = (0..2).maxOf { index ->
                    val item = (menu.contentView as LinearLayout).getChildAt(index) as LinearLayout
                    assertEquals(item.paddingStart,item.paddingEnd)
                    val block = item.getChildAt(1) as LinearLayout
                    val directions = item.getChildAt(0).layoutParams as LinearLayout.LayoutParams
                    val ink=(0..1).maxOf { n ->
                        val t=block.getChildAt(n) as TextView
                        kotlin.math.ceil(t.paint.measureText(t.text.toString())).toInt()
                    }
                    ink + item.paddingStart + item.paddingEnd + menuInset * 2 + directions.width + directions.marginEnd
                }
                assertTrue("menu width=${menu.width} text=$longest",
                    kotlin.math.abs(menu.width-minOf(maximum,longest))<=com.cozyting.app.ui.UiComponents.dp(activity,4))
                // Render only the synthetic controls for the public usage guide.
                fun guideShot(name: String, origin: View, height: Int, overlay: Boolean = false) {
                    if (dark) return
                    val pos = IntArray(2)
                    origin.getLocationInWindow(pos)
                    val offset = IntArray(2)
                    root.getLocationInWindow(offset)
                    val area = Bitmap.createBitmap(root.width - 80, height, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(area)
                    canvas.translate(-40f, 16f - pos[1] + offset[1])
                    root.draw(canvas)
                    if (overlay) {
                        val items = menu.contentView
                        items.measure(exact(menu.width), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                        items.layout(0, 0, menu.width, items.measuredHeight)
                        canvas.translate((pos[0] - offset[0] + assign.width - menu.width).toFloat(),
                            (pos[1] - offset[1] + assign.height + 8).toFloat())
                        menu.background.setBounds(0, 0, menu.width, items.height)
                        menu.background.draw(canvas)
                        items.draw(canvas)
                    }
                    val dest = File("build/ui-previews").apply { mkdirs() }
                    File(dest, name + ".png").outputStream().use { area.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                bindFixturePlayer()
                guideShot("device-menu", assign, 492, true)
                menu.dismiss()
                val retries = ArrayList<View>()
                val bedroom = rooms.last()
                root.findViewsWithText(retries, activity.getString(R.string.retry_device,
                    bedroom.roomName + "·" + bedroom.name), View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                assertTrue(retries.single().isShown && retries.single().performClick())
                val title = retries.single() as LinearLayout
                val retryField = MainActivity::class.java.getDeclaredField("retryMenu").apply { isAccessible=true }
                val popup = retryField.get(activity) as android.widget.PopupWindow
                assertTrue(popup.isShowing)
                assertEquals(2, title.childCount)
                assertTrue(title.getChildAt(0) is android.widget.ImageView)
                val deviceCard = title.parent.parent as LinearLayout
                val infoLine = deviceCard.getChildAt(1) as LinearLayout
                val badge = infoLine.getChildAt(0) as android.widget.ImageView
                assertTrue(badge.isShown && badge.drawable is android.graphics.drawable.InsetDrawable)
                assertEquals(com.cozyting.app.ui.UiComponents.dp(activity,15),badge.width)
                assertTrue(infoLine.getChildAt(1) is TextView)
                val icon = title.getChildAt(0)
                assertTrue(kotlin.math.abs(badge.left + badge.width/2 - icon.left - icon.width/2)
                    <= activity.resources.displayMetrics.density)
                assertTrue(title.getChildAt(1) is android.widget.TextView)
                assertTrue(title.width > title.getChildAt(0).width)
                val retryRows = popup.contentView as LinearLayout
                assertEquals(bedroom.roomName + "·" + bedroom.name,(retryRows.getChildAt(0) as TextView).text)
                assertTrue(retryRows.getChildAt(2).performClick())
                assertTrue(!popup.isShowing)
                val retry = JSONObject(String(queue.next()!!.bytes))
                assertEquals("retryReceiver",retry.getString("op"))
                assertEquals("test-cast",retry.getString("sessionId"))
                assertEquals(bedroom.id,retry.getString("id"))
                val refreshIndicators=MainActivity::class.java.getDeclaredMethod("updateLatencyAndSubtitleIndicators",
                    JSONObject::class.java).apply { isAccessible=true }
                outputs.getJSONObject(1).put("restartSuggested",true).put("phase","error").put("reverseTimeouts",3)
                refreshIndicators.invoke(activity,stats)
                val hints=ArrayList<View>()
                root.findViewsWithText(hints,activity.getString(R.string.retry_device_restart),View.FIND_VIEWS_WITH_TEXT)
                assertEquals(1,hints.count { it.isShown })
                root.measure(exact(784),exact(1908))
                root.layout(0,0,784,1908)
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                bindFixturePlayer()
                guideShot("speaker-retry", (retries.single().parent as View).parent as View, 340)
                outputs.getJSONObject(1).put("restartSuggested",false).put("phase","streaming").put("reverseTimeouts",0)
                refreshIndicators.invoke(activity,stats)
                assertTrue(hints.none { it.isShown })
                // A ToggleButton can request a second measure after its text
                // has been autosized. Let the native renderer settle first.
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                bindFixturePlayer()
                for ((label, selections) in listOf(R.string.source_phone to listOf(true,true),
                    R.string.source_pc to listOf(true,false))) {
                    val found = ArrayList<View>()
                    root.findViewsWithText(found,activity.getString(label),View.FIND_VIEWS_WITH_TEXT)
                    // Android matches substrings, including the PC ducking label.
                    val keys = found.filterIsInstance<ToggleButton>().filter { it.text.toString() == activity.getString(label) }
                    assertEquals(selections,keys.map { it.isChecked })
                    // Robolectric does not perform the final TextView layout
                    // pass for auto-sized toggle buttons on an offscreen view.
                    keys.forEach { key ->
                        key.setAutoSizeTextTypeWithDefaults(android.widget.TextView.AUTO_SIZE_TEXT_TYPE_NONE)
                        key.textSize=11f
                        key.text = activity.getString(label)
                        key.forceLayout()
                        key.measure(exact(102),exact(48))
                        key.layout(key.left,key.top,key.left+102,key.top+48)
                        assertEquals(1,key.lineCount)
                    }
                    assertTrue(keys.all { it.isShown && it.width==102 && it.height==48 })
                }
                assertEquals(activity.getString(R.string.desk_pause),row.getChildAt(1).contentDescription)
                assertTrue(selected(R.string.route_mix))
                assertFalse(selected(R.string.route_phone))
                val screen = Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
                root.draw(Canvas(screen))
                val dir = File("build/ui-previews").apply { mkdirs() }
                File(dir, if (dark) "home-night.png" else "home-day.png").outputStream().use {
                    screen.compress(Bitmap.CompressFormat.PNG,100,it)
                }
                fun savePlayer(name: String) {
                    val card = Bitmap.createBitmap(player.width, player.height, Bitmap.Config.ARGB_8888)
                    player.draw(Canvas(card))
                    File(dir, name).outputStream().use { card.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
                savePlayer(if (dark) "pc-player-night.png" else "pc-player-day.png")
                DeskLink.state.put("duck", dark)
                update.invoke(activity)
                bindFixturePlayer()
                savePlayer(if (dark) "pc-player-night-on.png" else "pc-player-day-off.png")

                // Render the folded dock using the same settled source labels, too.
                assertTrue(player.handle.performClick())
                bindFixturePlayer()
                assertFalse(player.keys.isShown)
                assertFalse(player.header.isShown)
                assertEquals(root.height, (player.parent as View).height)
                val folded = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                root.draw(Canvas(folded))
                File(dir, if (dark) "folded-night.png" else "folded-day.png").outputStream().use {
                    folded.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                folded.recycle()
                assertTrue(player.handle.performClick())
                bindFixturePlayer()
                assertTrue(player.keys.isShown)
                server.assignment=null
                DeskLink.service=null
                DeskLink.online = false
                DeskLink.relay = false
                controller.pause().resume()
                root.measure(exact(784),exact(1908))
                root.layout(0,0,784,1908)
                val hiddenPlayer = MainActivity::class.java.getDeclaredField("pcPlayerCard").apply {
                    isAccessible=true
                }.get(activity) as View
                assertEquals(View.GONE,hiddenPlayer.visibility)
                assertTrue(selected(R.string.notice_phone_route))
                assertFalse(selected(R.string.notice_local_route))
                val offline = ArrayList<View>()
                root.findViewsWithText(offline,activity.getString(R.string.route_mix),View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                assertFalse(offline.any { it.isShown })
                bindFixturePlayer()
                val alone = Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
                root.draw(Canvas(alone))
                File(dir, if (dark) "offline-night.png" else "offline-day.png").outputStream().use {
                    alone.compress(Bitmap.CompressFormat.PNG,100,it)
                }
            }
        } finally {
            DeskLink.service=null
            DeskLink.online=false
            DeskLink.relay=false
            DeskLink.state=JSONObject()
            CastService.running.set(false)
            CastService.lastStats=""
            CastService.setActiveReceiverIps(emptySet())
            controller.pause().stop().destroy()
        }
    }
}
