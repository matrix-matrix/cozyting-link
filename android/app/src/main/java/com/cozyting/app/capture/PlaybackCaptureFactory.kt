package com.cozyting.app.capture

import android.media.AudioAttributes
import android.media.AudioPlaybackCaptureConfiguration
import android.media.projection.MediaProjection

/**
 * Single-app requests always include a UID. Only the explicit global scope
 * omits that condition. Android still applies each player's capture policy.
 */
object PlaybackCaptureFactory {
    fun buildAppCapture(projection: MediaProjection, uid: Int): AudioPlaybackCaptureConfiguration =
        build(projection, CaptureScopeMode.SINGLE_APP, uid)

    fun build(projection: MediaProjection, scope: CaptureScopeMode, uid: Int): AudioPlaybackCaptureConfiguration {
        val spec = CaptureConfigSpec.forPlayback(scope, uid)
        val b = AudioPlaybackCaptureConfiguration.Builder(projection)
        for (u in spec.matchingUids) {
            b.addMatchingUid(u)
        }
        for (usage in spec.matchingUsages) {
            b.addMatchingUsage(usage)
        }
        return b.build()
    }

    /** 将 CaptureConfigSpec 的 usage 常量映射到框架常量（防御漂移）。 */
    fun frameworkUsages(): IntArray = intArrayOf(
        AudioAttributes.USAGE_MEDIA,
        AudioAttributes.USAGE_GAME,
        AudioAttributes.USAGE_UNKNOWN,
    )
}
