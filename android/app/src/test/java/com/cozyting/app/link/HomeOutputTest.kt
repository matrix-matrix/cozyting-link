package com.cozyting.app.link

import android.view.View
import com.cozyting.app.CastService
import android.widget.LinearLayout
import android.widget.TextView
import com.cozyting.app.ui.UiPalette
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w320dp-h720dp-xxhdpi")
class HomeOutputTest {
    @Test fun disconnectedMixStillOffersOnlyLocalStopDuringRecovery() {
        val ctx = RuntimeEnvironment.getApplication()
        for (online in listOf(false,true)) {
            val state = RouteControls.state(true,false,online,online,true,true,false,true,true,true,
                waitingForRelay = online)
            val group = LinearLayout(ctx)
            var picked:OutputChoice? = null
            group.addOutputChoices(UiPalette.dark(),state,waiting=true,compact=true) { picked=it }
            val row=group.getChildAt(0) as LinearLayout
            assertFalse(row.getChildAt(0).isEnabled)
            assertTrue(row.getChildAt(1).isEnabled)
            assertFalse(row.getChildAt(1).isSelected)
            // Reject a stale offline button after playback has already stopped.
            row.getChildAt(1).performClick()
            assertNull(picked)
            val running=CastService.running.getAndSet(true)
            val relay=DeskLink.relay
            val wait=DeskLink.awaitingResume
            try {
                DeskLink.relay=true
                DeskLink.awaitingResume=true
                row.getChildAt(1).performClick()
                assertEquals(OutputChoice.LOCAL,picked)
            } finally {
                CastService.running.set(running)
                DeskLink.relay=relay
                DeskLink.awaitingResume=wait
            }
            assertFalse(state.linked)
            assertNull(state.selected)
            for (key in OutputChoice.entries) assertEquals(key == OutputChoice.LOCAL,state.block(key)==null)
        }
        val joining=RouteControls.state(true,false,true,true,true,true,false,true,true,true)
        assertFalse(joining.localExitOnly)
        assertNotNull(joining.block(OutputChoice.LOCAL))
    }

    @Test fun compactPickerHasAllFourCaptionsAndOnlyTheConfirmedSelection() {
        val ctx = RuntimeEnvironment.getApplication()
        val controls = RouteControls(true, OutputChoice.PHONE, false, true, true, false, false)
        for (active in OutputChoice.entries + listOf(null)) {
            val group = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            group.addOutputChoices(UiPalette.dark(), controls.copy(selected = active),
                waiting = active == null, compact = true) { fail("Binding should not switch outputs") }
            group.measure(View.MeasureSpec.makeMeasureSpec(768, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            group.layout(0, 0, group.measuredWidth, group.measuredHeight)
            assertEquals(2, group.childCount)
            OutputChoice.entries.forEachIndexed { i, route ->
                val row = group.getChildAt(i / 2) as LinearLayout
                val key = row.getChildAt(i % 2) as LinearLayout
                assertEquals(route == active, key.isSelected)
                assertEquals(ctx.getString(route.title), (key.getChildAt(0) as TextView).text)
                if(route == active) {
                    assertEquals(android.graphics.Color.WHITE,(key.getChildAt(0) as TextView).currentTextColor)
                    assertEquals(android.graphics.Color.WHITE,(key.getChildAt(1) as TextView).currentTextColor)
                }
                assertEquals(active != null, key.isEnabled)
                assertEquals(ctx.getString(route.detail), (key.getChildAt(1) as TextView).text)
                assertTrue(key.height >= key.getChildAt(1).bottom)
                assertTrue(key.width > 0 && key.right <= group.width)
            }
        }
    }
}
