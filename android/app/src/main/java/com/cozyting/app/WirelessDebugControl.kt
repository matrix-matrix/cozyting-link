package com.cozyting.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings
import com.cozyting.app.capture.CaptureEngineMode
import com.cozyting.app.capture.shell.PairingNotificationGuide
import com.cozyting.app.ui.PrefsCastSettingsStore

/** Manual settings taps and an opted-in cast may toggle wireless debugging.
 * No background re-enable or network trust changes. */
internal object WirelessDebugControl {
    private const val SWITCH = "adb_wifi_enabled"
    enum class Result { SUBMITTED, NEED_WIFI, USE_SETTINGS }

    private fun read(context: Context): Boolean? = runCatching {
        when (Settings.Global.getInt(context.contentResolver, SWITCH, -1)) {
            0 -> false
            1 -> true
            else -> null
        }
    }.getOrNull()

    fun enabled(context: Context): Boolean = read(context) == true

    fun observe(context: Context, session: WirelessDebugSession): () -> Unit {
        val observer = object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) = session.onSettingChanged()
        }
        val resolver = context.contentResolver
        resolver.registerContentObserver(Settings.Global.getUriFor(SWITCH), false, observer)
        return { resolver.unregisterContentObserver(observer) }
    }

    fun newSession(context: Context) = WirelessDebugSession(
        read = { read(context) },
        write = { request(context, it) },
    )

    fun canWrite(context: Context) =
        context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    internal fun shouldStart(
        optedIn: Boolean, userGesture: Boolean, foreground: Boolean, seamless: Boolean,
        paired: Boolean, alreadyOn: Boolean, running: Boolean,
    ) = optedIn && userGesture && foreground && seamless && paired && !alreadyOn && !running

    /** Mark only a new, direct foreground gesture. Let the service make
     * the change after it accepts the request, so a failed launch cannot leak it. */
    fun prepareCast(activity: Activity, prefs: PrefsCastSettingsStore, intent: Intent, userGesture: Boolean) {
        if (!prefs.wirelessDebugOnDemand || !userGesture) return
        val start = shouldStart(
            optedIn = prefs.wirelessDebugOnDemand,
            userGesture = userGesture,
            foreground = activity.hasWindowFocus() && !activity.isFinishing && !activity.isDestroyed,
            seamless = prefs.captureEngineMode == CaptureEngineMode.WIRELESS_DEBUG,
            paired = PairingNotificationGuide.keyStore(activity).isPaired(),
            alreadyOn = enabled(activity),
            running = CastService.running.get(),
        )
        if (start) intent.putExtra(CastService.EXTRA_REQUEST_WIRELESS_DEBUG, true)
    }

    fun request(context: Context, turnOn: Boolean): Result {
        if (!canWrite(context)) return Result.USE_SETTINGS
        return runCatching {
            val resolver = context.contentResolver
            if (turnOn) {
                if (Settings.Global.getInt(resolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) != 1)
                    return Result.USE_SETTINGS
                val connectivity = context.getSystemService(ConnectivityManager::class.java)
                @Suppress("DEPRECATION")
                if (connectivity.allNetworks.none {
                        connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
                    }) return Result.NEED_WIFI
            }
            if (Settings.Global.putInt(resolver, SWITCH, if (turnOn) 1 else 0))
                Result.SUBMITTED else Result.USE_SETTINGS
        }.getOrDefault(Result.USE_SETTINGS)
    }
}
