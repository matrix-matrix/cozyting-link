package com.cozyting.app.link

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Only restore the paired device channel after the user has unlocked.
 * Never opens a screen, starts audio, or changes system debugging settings. */
class LinkBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = context.linkPrefs()
        if (allowed(prefs.getBoolean("bootLink",false), DeskLink.paired(context), prefs.getBoolean("enabled",false))) {
            DeskLink.start(context)
        }
    }
    companion object {
        internal fun allowed(boot: Boolean, paired: Boolean, enabled: Boolean) = boot && paired && enabled
    }
}
