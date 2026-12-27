package com.cozyting.app

import com.cozyting.app.ui.PrefsCastSettingsStore

/** Remember the exact action while the system permission flow is open. */
internal enum class OnDemandFeature(val reason: Int, val done: Int) {
    WIRELESS_SMART(R.string.access_need_wifi_demand, R.string.access_wifi_enabled),
    WIRELESS_KEEP(R.string.access_need_wifi_keep, R.string.access_wifi_keep_enabled),
    DISABLE_AUTH_TIMEOUT(R.string.adb_timeout_scope, R.string.adb_timeout_done),
    RESTORE_AUTH_TIMEOUT(R.string.adb_timeout_restore_reason, R.string.adb_timeout_restored),
    VOLUME_KEYS(R.string.access_need_keys_demand, R.string.access_keys_enabled);

    val changesTimeout get() = this == DISABLE_AUTH_TIMEOUT || this == RESTORE_AUTH_TIMEOUT

    fun enableIfGranted(
        prefs: PrefsCastSettingsStore,
        verified: Boolean,
        timeout: AdbAuthorizationTimeout? = null,
    ): Boolean {
        if (!verified) return false
        when (this) {
            WIRELESS_SMART -> prefs.wirelessDebugMode = WirelessDebugMode.SMART
            WIRELESS_KEEP -> prefs.wirelessDebugMode = WirelessDebugMode.KEEP_ON
            VOLUME_KEYS -> prefs.volumeKeysOnDemand = true
            DISABLE_AUTH_TIMEOUT, RESTORE_AUTH_TIMEOUT -> {
                val result = timeout?.setDisabled(this == DISABLE_AUTH_TIMEOUT) ?: return false
                return result == AdbAuthorizationTimeout.Result.APPLIED ||
                    result == AdbAuthorizationTimeout.Result.UNCHANGED
            }
        }
        return true
    }
}

/** Activity-local and one-shot. No extras, disk state or unrelated permission checks can select an option. */
internal class OnDemandReturn {
    enum class From { PAIRING, SETTINGS }
    data class Request(val feature: OnDemandFeature, val from: From)

    private var away: Request? = null
    private var returned: Request? = null

    fun leave(feature: OnDemandFeature, from: From) {
        clear()
        away = Request(feature, from)
    }

    fun onResult(ok: Boolean) {
        val request = away ?: return
        away = null
        // Our pairing guide explicitly returns OK on completion. Android developer
        // settings may return CANCELED even after a change, so check actual state there.
        returned = request.takeIf { ok || it.from == From.SETTINGS }
    }

    fun take(focused: Boolean, busy: Boolean): Request? {
        if (!focused || busy) return null
        return returned.also { returned = null }
    }

    fun clear() {
        away = null
        returned = null
    }
}
