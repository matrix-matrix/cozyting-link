package com.cozyting.app.cast

import android.content.Context
import android.content.Intent
import android.os.Build
import com.cozyting.app.AuthModeResolve
import com.cozyting.app.BuildConfig
import com.cozyting.app.CastService
import com.cozyting.app.R
import com.cozyting.app.WirelessDebugControl
import com.cozyting.app.capture.CaptureEngineCapabilities
import com.cozyting.app.capture.CaptureEngineMode
import com.cozyting.app.capture.CaptureScopeMode
import com.cozyting.app.capture.PrefsTargetAppStore
import com.cozyting.app.capture.shell.PairingNotificationGuide
import com.cozyting.app.compat.AcceptanceAudioDefaults
import com.cozyting.app.link.DeskLink
import com.cozyting.app.link.RouteControls
import com.cozyting.app.link.rooms
import com.cozyting.app.ui.PrefsCastSettingsStore
import com.cozyting.app.ui.VolumeSafetyGuard
import org.json.JSONObject

/** Background shortcuts can only reuse a permitted capture path.
 * MediaProjection consent is collected from the main activity. */
internal object CastStartRequest {
    fun create(
        ctx: Context, settings: PrefsCastSettingsStore, ids: Set<String>,
        engine: CaptureEngineMode, scope: CaptureScopeMode, mix: Boolean,
        master: Int, levels: Map<String, Int>, volumeConfirmed: Boolean,
    ): Intent {
        val initial = ids.singleOrNull()?.let { levels[it] } ?: master
        val json = JSONObject()
        ids.forEach { id -> json.put(id, levels[id] ?: master) }
        return Intent(ctx, CastService::class.java).setAction(CastService.ACTION_START)
            .putExtra(CastService.EXTRA_DESKTOP_MIX, mix)
            .putExtra(CastService.EXTRA_IPS, ids.joinToString(","))
            .putExtra(CastService.EXTRA_DELAY, settings.delayMs)
            .putExtra(CastService.EXTRA_PREMUTE, initial)
            .putExtra(CastService.EXTRA_SPEAKER_VOLUMES, json.toString())
            .putExtra(CastService.EXTRA_VOLUME_CONFIRMED, volumeConfirmed)
            .putExtra(CastService.EXTRA_REF, settings.refFunction)
            .putExtra(CastService.EXTRA_AUTH, AuthModeResolve.coerceMode(settings.authMode))
            .putExtra(CastService.EXTRA_LOCAL_MUTE_POLICY, if (settings.keepLocalOutput) "keep_local" else "global_mute")
            .putExtra(CastService.EXTRA_CAPTURE_ENGINE, engine.id)
            .putExtra(CastService.EXTRA_CAPTURE_SCOPE, scope.id)
    }
}

/** Called synchronously by the private notification receiver. The pending intent
 * supplies no speakers, capture settings, volume, credentials or grant tokens. */
internal object InlineCast {
    fun destination(known: List<CastRouteSelection.Device>, saved: List<String>, fromPc: List<String>): Set<String> {
        val ids = CastRouteSelection.resolveRestorableSpeakerIds(known, fromPc.ifEmpty { saved }).toSet()
        return if (ids.containsAll(fromPc)) ids else emptySet()
    }

    fun destination(known: List<CastRouteSelection.Device>, saved: List<String>, controls: RouteControls): Set<String> {
        if (controls.linked) DeskLink.sharedRooms?.let { requested ->
            if (requested.isEmpty()) return emptySet()
            return destination(known, saved, requested.toList())
        }
        val pcRooms = if (controls.linked) DeskLink.state.rooms().filter { it.optBoolean("on") }
            .map { it.optString("id") }.filter { it.isNotBlank() } else emptyList()
        return destination(known, saved, pcRooms)
    }

    fun start(ctx: Context, controls: RouteControls, mix: Boolean, remoteRequest: Int = 0): Int? {
        if (CastService.running.get() || controls.linked != DeskLink.canControl ||
            (mix && (!DeskLink.canMix || DeskLink.mode == 2))) return R.string.notice_route_changed
        val settings = PrefsCastSettingsStore(ctx)
        val silent = settings.sourceMode == "silent"
        if (silent && (mix || remoteRequest != 0)) return R.string.inline_cast_setup
        if (!silent && settings.captureEngineMode != CaptureEngineMode.WIRELESS_DEBUG)
            return R.string.inline_cast_permission

        val devices = PrefsDiscoveredDeviceStore(ctx)
        val ids = destination(devices.loadDevices(), devices.loadLastSelectedSpeakerIds(), controls)
        if (ids.isEmpty()) return R.string.inline_cast_receiver

        val pairing = PairingNotificationGuide.keyStore(ctx)
        if (!silent && pairing.trust.rejected) return R.string.adb_pairing_rejected
        val paired = !silent && pairing.isPaired()
        val scope = if (silent) CaptureScopeMode.SINGLE_APP else settings.captureScopeMode
        val engine = if (silent) CaptureEngineMode.STANDARD else settings.captureEngineMode
        if (!silent) {
            val validation = CaptureEngineCapabilities.forSdkInt(Build.VERSION.SDK_INT).validate(
                requestedEngine = engine, requestedScope = scope, hasPairedCertificate = paired,
                keepLocalOutput = settings.keepLocalOutput,
            )
            if (validation !is CaptureEngineCapabilities.ValidationResult.Allowed ||
                validation.effectiveEngine != CaptureEngineMode.WIRELESS_DEBUG ||
                validation.effectiveScope != scope) return R.string.inline_cast_setup
        }
        val single = !silent && scope == CaptureScopeMode.SINGLE_APP
        val target = if (single) PrefsTargetAppStore(ctx).loadSelection() else null
        if (single && target?.packageName.isNullOrBlank()) return R.string.inline_cast_setup
        val volumeGuard = settings.volumeGuardPolicy()
        fun safe(level: Int) = VolumeSafetyGuard.clampForColdStartRestore(volumeGuard, level)
        val master = safe(settings.loadMasterVolume(AcceptanceAudioDefaults.speakerPremutePercent(BuildConfig.IS_ACCEPTANCE)))
        val levels = settings.loadSpeakerVolumes().mapValues { safe(it.value) }
        val request = CastStartRequest.create(ctx, settings, ids, engine, scope, mix, master, levels, false)
            .putExtra(CastService.EXTRA_SOURCE, if (silent) "silent" else "app")
        if (remoteRequest != 0) request.putExtra(CastService.EXTRA_LINK_REQUEST, remoteRequest)
        if (target != null) {
            request.putExtra(CastService.EXTRA_TARGET_PACKAGE, target.packageName)
                .putExtra(CastService.EXTRA_TARGET_LABEL, target.label)
                .putExtra(CastService.EXTRA_TARGET_CERT, target.signingCertSha256)
        }

        // The same opt-ins apply to a tap on a private notification action. Only
        // CastService changes temporary settings and owns their restoration.
        if (!silent) {
            if (!WirelessDebugControl.enabled(ctx)) {
                if (!settings.wirelessDebugOnDemand || !WirelessDebugControl.canWrite(ctx) || !paired)
                    return R.string.inline_cast_setup
                request.putExtra(CastService.EXTRA_REQUEST_WIRELESS_DEBUG, true)
            }
            if (settings.volumeKeysOnDemand && settings.remoteKeys) {
                val state = VolumeKeyServiceControl.state(ctx)
                if (state.canWrite && state.enabled == false) request.putExtra(CastService.EXTRA_REQUEST_VOLUME_KEYS, true)
            }
        }
        if (ctx.startForegroundService(request) == null) return R.string.inline_cast_rejected
        devices.saveLastSelectedSpeakerIds(ids)
        return null
    }
}
