package com.cozyting.app

import android.app.Activity
import android.content.ClipboardManager
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.cozyting.app.ui.UiPalette
import com.cozyting.app.update.WindowsDownloads.Check
import com.cozyting.app.update.WindowsDownloads.Release
import com.cozyting.app.update.WindowsDownloads.Source
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-rUS-w360dp-h640dp-xhdpi")
class WindowsDownloadSheetTest {
    private val release = Release("1.2.3", 123, "a".repeat(64))
    private val main get() = shadowOf(Looper.getMainLooper())

    private fun find(view: View, label: String): TextView? {
        if (view is TextView && view.text.toString() == label) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) {
            find(view.getChildAt(i), label)?.let { return it }
        }
        return null
    }

    private fun button(owner: Activity, id: Int): TextView {
        val label = owner.getString(id)
        val decor = requireNotNull(ShadowDialog.getLatestDialog().window).decorView
        // The worker performs no network. Drain its result on the Robolectric main thread.
        repeat(200) {
            main.idle()
            find(decor, label)?.let { return it }
            Thread.sleep(5)
        }
        error("Missing control: $label")
    }

    @Suppress("DEPRECATION")
    @Test fun actionsRequireExplicitTapAndUseOnlyTheChosenPublicUrl() {
        val ctl = Robolectric.buildActivity(Activity::class.java).setup()
        val owner = ctl.get()
        val calls = AtomicInteger()
        val sheet = WindowsDownloadSheet(owner) {
            calls.incrementAndGet()
            Check(it, release, true)
        }
        try {
            assertEquals(0, calls.get())
            sheet.show(UiPalette.forMode(false))
            assertTrue(button(owner, R.string.windows_cnb).isSelected)
            assertEquals(2, calls.get())
            assertNull(shadowOf(owner).nextStartedActivity)
            button(owner, R.string.windows_copy).performClick()
            val clipboard = requireNotNull(owner.getSystemService(ClipboardManager::class.java))
            assertEquals(Source.CNB.url(release), clipboard.primaryClip?.getItemAt(0)?.text?.toString())
            button(owner, R.string.windows_github).performClick()
            assertTrue(button(owner, R.string.windows_github).isSelected)
            assertNull(shadowOf(owner).nextStartedActivity)
            button(owner, R.string.windows_share).performClick()
            val chooser = shadowOf(owner).nextStartedActivity
            assertEquals(Intent.ACTION_CHOOSER, chooser.action)
            val share = requireNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
            assertEquals(Intent.ACTION_SEND, share.action)
            assertEquals(Source.GITHUB.url(release), share.getStringExtra(Intent.EXTRA_TEXT))
            button(owner, R.string.windows_browser).performClick()
            val browser = shadowOf(owner).nextStartedActivity
            assertEquals(Intent.ACTION_VIEW, browser.action)
            assertEquals(Source.GITHUB.url(release), browser.dataString)
            assertEquals(2, calls.get())
        } finally {
            sheet.dismiss()
            main.idle()
            ctl.pause().stop().destroy()
        }
    }

    @Test fun timeoutAllowsRetryAndDismissalInterruptsBothPendingChecks() {
        val ctl = Robolectric.buildActivity(Activity::class.java).setup()
        val owner = ctl.get()
        val started = CountDownLatch(2)
        val stop = CountDownLatch(2)
        val retryStarted = CountDownLatch(2)
        val retryStop = CountDownLatch(2)
        val count = AtomicInteger()
        val sheet = WindowsDownloadSheet(owner) {
            val retry = count.incrementAndGet() > 2
            (if (retry) retryStarted else started).countDown()
            try {
                CountDownLatch(1).await(5, TimeUnit.SECONDS)
            } finally {
                (if (retry) retryStop else stop).countDown()
            }
            null
        }
        try {
            sheet.show(UiPalette.forMode(true))
            assertTrue(started.await(2, TimeUnit.SECONDS))
            main.idleFor(10, TimeUnit.SECONDS)
            assertTrue(stop.await(2, TimeUnit.SECONDS))
            button(owner, R.string.windows_retry).performClick()
            assertTrue(retryStarted.await(2, TimeUnit.SECONDS))
            button(owner, R.string.common_close).performClick()
            main.idle()
            assertTrue(retryStop.await(2, TimeUnit.SECONDS))
            assertFalse(ShadowDialog.getLatestDialog().isShowing)
            assertNull(shadowOf(owner).nextStartedActivity)
        } finally {
            sheet.dismiss()
            main.idle()
            ctl.pause().stop().destroy()
        }
    }
}
