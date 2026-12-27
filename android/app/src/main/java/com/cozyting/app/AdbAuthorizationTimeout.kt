package com.cozyting.app

import android.content.Context
import android.os.Build
import android.os.UserManager
import android.provider.Settings

/**
 * The platform stores one inactivity policy for the entire phone.
 * Never change it when discovering a service, starting a cast, upgrading,
 * retrying a connection or simply reading the current pairing.
 */
internal class AdbAuthorizationTimeout(
    private val context: Context,
    private val readable: () -> String? = {
        val resolver = context.contentResolver
        val value = Settings.Global.getLong(resolver, SETTING, Long.MIN_VALUE)
        if (value != Long.MIN_VALUE) value.toString() else Settings.Global.getString(resolver, SETTING)
    },
    private val write: (Long) -> Boolean = {
        Settings.Global.putLong(context.contentResolver, SETTING, it)
    },
    private val permitted: () -> Boolean = {
        Build.VERSION.SDK_INT >= 30 && WirelessDebugControl.canWrite(context) &&
            context.getSystemService(UserManager::class.java).isSystemUser &&
            !context.getSystemService(UserManager::class.java)
                .hasUserRestriction(UserManager.DISALLOW_DEBUGGING_FEATURES)
    },
) {
    companion object {
        const val SETTING = "adb_allowed_connection_time"
        const val DEFAULT_MS = 7L * 24 * 60 * 60 * 1000
        private const val PREVIOUS = "previous_nonzero"
        private const val CHOICE = "choose_on_pair"
        private const val NEW_PAIR = "pending_new_pair"
    }

    enum class Result { APPLIED, UNCHANGED, DENIED, FAILED }

    private val saved = context.getSharedPreferences("link_debug_timeout", Context.MODE_PRIVATE)
    val current: Long? get() = runCatching {
        val raw = readable()
        if (raw == null) DEFAULT_MS else raw.toLongOrNull()?.takeIf { it >= 0 }
    }.getOrNull()
    val restoreValue get() = saved.getLong(PREVIOUS, DEFAULT_MS).takeIf { it > 0 } ?: DEFAULT_MS

    // Choice shown in the pairing wizard. This does not change the system.
    var chosen: Boolean
        get() = saved.getBoolean(CHOICE, true)
        set(value) { saved.edit().putBoolean(CHOICE, value).apply() }

    // Only a real successful pairing creates an offer. A successful recheck
    // of an existing identity must not count as a new pairing.
    fun paired() {
        val before = current
        val edit = saved.edit().remove(NEW_PAIR)
        if (before != null && before > 0) edit.putLong(NEW_PAIR, before)
        edit.apply()
    }

    val awaitingFinish get() = saved.contains(NEW_PAIR)

    fun finishPairing(paired: Boolean): Result {
        val original = saved.getLong(NEW_PAIR, -1L)
        if (!paired || original <= 0) return Result.UNCHANGED
        saved.edit().remove(NEW_PAIR).apply()
        if (!chosen || current != original) return Result.UNCHANGED
        return setDisabled(true, original)
    }

    fun setDisabled(disabled: Boolean, expected: Long? = current): Result {
        val before = current ?: return Result.FAILED
        if (expected != before) return Result.FAILED
        if ((before == 0L) == disabled) return Result.UNCHANGED
        if (!runCatching { permitted() }.getOrDefault(false)) return Result.DENIED
        val target = if (disabled) 0L else restoreValue
        // Make the previous value durable before changing an OS-wide setting.
        if (disabled && !saved.edit().putLong(PREVIOUS, before).commit()) return Result.FAILED
        if (current != before || !runCatching { write(target) }.getOrDefault(false) || current != target)
            return Result.FAILED
        val edit = saved.edit().remove(NEW_PAIR).putBoolean(CHOICE, disabled)
        if (!disabled) edit.remove(PREVIOUS)
        edit.apply()
        return Result.APPLIED
    }

    fun duration(value: Long): String {
        val unit = when {
            value % 86_400_000 == 0L -> R.string.adb_timeout_days to 86_400_000L
            value % 3_600_000 == 0L -> R.string.adb_timeout_hours to 3_600_000L
            value % 60_000 == 0L -> R.string.adb_timeout_minutes to 60_000L
            else -> R.string.adb_timeout_ms to 1L
        }
        return context.getString(unit.first, value / unit.second)
    }
}
