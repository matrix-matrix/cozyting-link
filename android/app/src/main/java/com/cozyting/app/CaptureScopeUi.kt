package com.cozyting.app

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.widget.Toast
import com.cozyting.app.capture.AndroidPackageIdentityLookup
import com.cozyting.app.capture.CaptureEngineCapabilities
import com.cozyting.app.capture.CaptureEngineMode
import com.cozyting.app.capture.CaptureScopeMode
import com.cozyting.app.capture.CaptureTargetResolver
import com.cozyting.app.capture.CaptureTargetResult
import com.cozyting.app.capture.PrefsTargetAppStore
import com.cozyting.app.ui.PrefsCastSettingsStore

/** Home and settings share the same preference, validation and live service command. */
internal object CaptureScopeUi {
    const val PICK_FOR_SINGLE = 613
    val choices = listOf(CaptureScopeMode.GLOBAL_MEDIA, CaptureScopeMode.SINGLE_APP)
    val live get() = CastService.running.get() && CastService.source == "app"
    fun current(settings: PrefsCastSettingsStore) =
        if (live) CastService.activeScopeMode else settings.captureScopeMode

    fun canIsolate() = CaptureEngineCapabilities.forSdkInt(Build.VERSION.SDK_INT).supportsShellSingleAppPolicy

    fun change(activity: Activity, settings: PrefsCastSettingsStore, desired: CaptureScopeMode) {
        if (settings.captureEngineMode != CaptureEngineMode.WIRELESS_DEBUG) return
        if (desired == CaptureScopeMode.SINGLE_APP && !canIsolate()) {
            Toast.makeText(activity, R.string.home_scope_requires_android13, Toast.LENGTH_LONG).show()
            return
        }
        val applyNow = live && CastService.activeEngineMode == settings.captureEngineMode
        if (applyNow && desired == CaptureScopeMode.SINGLE_APP && current(settings) != desired) {
            // Never stop an existing global stream just because the saved app
            // is missing. Commit the new scope only after a valid selection.
            val targets = PrefsTargetAppStore(activity)
            val saved = targets.loadSelection()
            val valid = saved != null && CaptureTargetResolver(AndroidPackageIdentityLookup(activity))
                .resolveForCapture(saved.packageName, saved.signingCertSha256,
                    targets.loadSharedUidConsent(saved.packageName)) is CaptureTargetResult.Ok
            if (!valid) {
                activity.startActivityForResult(Intent(activity, AppPickerActivity::class.java), PICK_FOR_SINGLE)
                return
            }
        }
        settings.captureScopeMode = desired
        if (applyNow && current(settings) != desired) {
            activity.startService(Intent(activity, CastService::class.java)
                .setAction(CastService.ACTION_APPLY_AUDIO_SETTINGS))
        }
    }
}
