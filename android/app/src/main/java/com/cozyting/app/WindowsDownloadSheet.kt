package com.cozyting.app

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.cozyting.app.ui.UiComponents
import com.cozyting.app.ui.UiPalette
import com.cozyting.app.update.WindowsDownloads
import com.cozyting.app.update.WindowsDownloads.Check
import com.cozyting.app.update.WindowsDownloads.Source
import java.util.concurrent.Executors

/** A user-initiated handoff. No device, session or pairing information enters these links. */
internal class WindowsDownloadSheet(
    private val owner: Activity,
    private val query: (Source) -> Check? = WindowsDownloads::check,
) {
    private var active: Dialog? = null

    fun dismiss() {
        active?.dismiss()
        active = null
    }

    fun show(palette: UiPalette) {
        if (active?.isShowing == true || owner.isFinishing || owner.isDestroyed) return
        val dialog = Dialog(owner)
        active = dialog
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCanceledOnTouchOutside(true)
        val panel = UiComponents.panelCard(owner, palette, 18)
        dialog.setContentView(ScrollView(owner).apply { addView(panel) })
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setLayout(minOf(owner.resources.displayMetrics.widthPixels, dp(480)), LayoutParams.WRAP_CONTENT)
        }
        val main = Handler(Looper.getMainLooper())
        var cancel: (() -> Unit)? = null
        dialog.setOnDismissListener {
            cancel?.invoke()
            if (active === dialog) active = null
        }
        dialog.show()

        fun label(text: String, title: Boolean = false) = TextView(owner).apply {
            this.text = text
            textSize = if (title) 18f else 13f
            setTextColor(if (title) palette.textPrimary else palette.textSecondary)
            if (title) setTypeface(null, Typeface.BOLD)
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        fun button(id: Int, primary: Boolean = false, click: () -> Unit) =
            UiComponents.tonalButton(owner, palette, owner.getString(id), primary, click).apply {
                minimumHeight = dp(48)
            }
        fun append(view: View, padding: Int = 10) {
            panel.addView(view, LayoutParams(-1, -2).apply { topMargin = dp(padding) })
        }
        fun split(left: View, right: View) {
            append(LinearLayout(owner).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(left, LayoutParams(0, -1, 1f))
                addView(right, LayoutParams(0, -1, 1f).apply { marginStart = dp(8) })
            })
        }
        fun header() {
            panel.removeAllViews()
            append(label(owner.getString(R.string.windows_get), true), 0)
        }
        fun closeButton() = append(button(R.string.common_close) { dialog.dismiss() })

        fun render(choices: List<Check>, selected: Check) {
            header()
            val release = selected.release
            val url = selected.source.url(release)
            append(label(owner.getString(R.string.windows_version, release.version)), 4)
            fun sourceButton(source: Source, id: Int): View {
                val option = choices.firstOrNull { it.source == source }
                val current = selected.source == source
                return button(id, current) {
                    if (option != null && !current) render(choices, option)
                }.apply {
                    isSelected = current
                    isEnabled = option != null
                    if (!isEnabled) alpha = 0.45f
                }
            }
            split(sourceButton(Source.CNB, R.string.windows_cnb),
                sourceButton(Source.GITHUB, R.string.windows_github))
            if (choices.size == 1) append(label(owner.getString(R.string.windows_one_source)))
            append(label(owner.getString(R.string.windows_send_hint, release.name)))
            split(button(R.string.windows_copy) { copy(url) }, button(R.string.windows_share) {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, url)
                }
                launch(Intent.createChooser(send, owner.getString(R.string.windows_share)))
            })
            append(button(R.string.windows_browser, true) {
                launch(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            })
            closeButton()
        }

        fun load() {
            header()
            append(label(owner.getString(R.string.windows_checking)))
            append(ProgressBar(owner, null, android.R.attr.progressBarStyleHorizontal).apply {
                isIndeterminate = true
            })
            closeButton()
            var pending = Source.entries.size
            val checks = mutableListOf<Check>()
            val pool = Executors.newFixedThreadPool(2)
            var done = false
            fun finish() {
                if (done) return
                cancel?.invoke()
                if (!dialog.isShowing || owner.isDestroyed || owner.isFinishing) return
                val choices = WindowsDownloads.available(checks)
                if (choices.isEmpty()) {
                    header()
                    append(label(owner.getString(R.string.windows_unavailable)))
                    append(button(R.string.windows_retry, true) { load() })
                    closeButton()
                } else {
                    render(choices, choices.first())
                }
            }
            // A stalled network must not block a working source indefinitely. Ignore all
            // late callbacks after a timeout, dismissal or retry.
            val timeout = Runnable { finish() }
            cancel = {
                done = true
                main.removeCallbacks(timeout)
                pool.shutdownNow()
                cancel = null
            }
            main.postDelayed(timeout, 9500)
            for (source in Source.entries) pool.execute {
                val check = runCatching { query(source) }.getOrNull()
                main.post {
                    if (done) return@post
                    if (check != null) checks.add(check)
                    if (--pending == 0) finish()
                }
            }
        }
        load()
    }

    private fun dp(value: Int) = UiComponents.dp(owner, value)

    private fun launch(intent: Intent) {
        runCatching { owner.startActivity(intent) }.onFailure {
            Toast.makeText(owner, R.string.link_no_handler, Toast.LENGTH_SHORT).show()
        }
    }

    private fun copy(url: String) {
        val clipboard = owner.getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(owner.getString(R.string.windows_get), url))
        if (Build.VERSION.SDK_INT < 33) {
            Toast.makeText(owner, R.string.windows_copied, Toast.LENGTH_SHORT).show()
        }
    }
}
