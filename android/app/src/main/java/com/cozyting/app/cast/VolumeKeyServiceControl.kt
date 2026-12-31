package com.cozyting.app.cast

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.provider.Settings
import com.cozyting.app.CastService
import com.cozyting.app.cast.VolumeKeyCastSession.Change
import com.cozyting.app.ui.PrefsCastSettingsStore
import java.util.concurrent.atomic.AtomicLong

/** Only the Cast volume keys component is owned by this control. */
internal object VolumeKeyServiceControl {
    private const val KEY = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    private val manualActions = AtomicLong()
    internal val manualRevision get() = manualActions.get()

    data class State(val enabled: Boolean?, val connected: Boolean, val canWrite: Boolean) {
        fun settled(wanted: Boolean) = enabled == wanted && connected == wanted
    }

    private fun component(context: Context) =
        ComponentName(context, VolumeKeyAccessibilityService::class.java)

    private fun hasPermission(context: Context) =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    fun state(context: Context): State {
        val enabled = runCatching {
            val name = component(context)
            val list = Settings.Secure.getString(context.contentResolver, KEY).orEmpty()
            ServiceEntries(name.flattenToString(), name.flattenToShortString()).contains(list)
        }.getOrNull()
        return State(enabled, VolumeKeyAccessibilityService.connected, hasPermission(context))
    }

    /** Direct manual toggle. A later cast cleanup must not override this choice. */
    fun request(activity: Activity, enable: Boolean): Boolean {
        if (!activity.hasWindowFocus() || activity.isFinishing || activity.isDestroyed) return false
        val disabled = !enable && runCatching { VolumeKeyAccessibilityService.disableFromSettings() }
            .getOrDefault(false)
        val accepted = disabled || change(activity, enable) != Change.FAILED
        if (accepted) manualActions.incrementAndGet()
        return accepted
    }

    fun prepareCast(activity: Activity, prefs: PrefsCastSettingsStore, intent: Intent, userGesture: Boolean) {
        if (userGesture && activity.hasWindowFocus() && !activity.isFinishing && !activity.isDestroyed &&
            !CastService.running.get() && prefs.remoteKeys && prefs.volumeKeysOnDemand &&
            hasPermission(activity) && state(activity).enabled == false
        ) {
            intent.putExtra(CastService.EXTRA_REQUEST_VOLUME_KEYS, true)
        }
    }

    fun newSession(context: Context) = VolumeKeyCastSession(
        read = { state(context).enabled },
        write = { change(context, it) },
        manualAction = { manualActions.get() },
    )

    fun observe(context: Context, session: VolumeKeyCastSession): () -> Unit {
        val resolver = context.contentResolver
        val observer = object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) = session.onSettingChanged()
        }
        resolver.registerContentObserver(Settings.Secure.getUriFor(KEY), false, observer)
        return { resolver.unregisterContentObserver(observer) }
    }

    private fun change(context: Context, enable: Boolean): Change {
        if (!hasPermission(context)) return Change.FAILED
        return runCatching {
            val resolver = context.contentResolver
            val name = component(context)
            val entries = ServiceEntries(name.flattenToString(), name.flattenToShortString())
            // Read the current user's list again just before editing. If it changed
            // concurrently, leave it alone. The OS owns the global accessibility flag.
            val before = Settings.Secure.getString(resolver, KEY).orEmpty()
            val after = entries.update(before, enable)
            if (before == after) return Change.UNCHANGED
            if (Settings.Secure.getString(resolver, KEY).orEmpty() != before) return Change.FAILED
            if (Settings.Secure.putString(resolver, KEY, after)) Change.WRITTEN else Change.FAILED
        }.getOrDefault(Change.FAILED)
    }
}

/** Android may store full or relative class names. Unrelated entries remain untouched. */
internal class ServiceEntries(private val full: String, private val short: String) {
    private fun own(item: String) = item == full || item == short

    fun contains(value: String) = value.splitToSequence(':').any(::own)

    fun update(value: String, enable: Boolean): String {
        if (enable == contains(value)) return value
        if (!enable) return value.split(':').filterNot(::own).joinToString(":")
        return if (value.isEmpty()) full else "$value:$full"
    }
}
