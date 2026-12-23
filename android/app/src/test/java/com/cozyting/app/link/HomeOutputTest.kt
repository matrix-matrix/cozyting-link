package com.cozyting.app.link

import android.view.View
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
                assertEquals(active != null, key.isEnabled)
                assertEquals(ctx.getString(route.detail), (key.getChildAt(1) as TextView).text)
                assertTrue(key.height >= key.getChildAt(1).bottom)
                assertTrue(key.width > 0 && key.right <= group.width)
            }
        }
    }
}
