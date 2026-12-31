package com.cozyting.app.cast

import com.cozyting.app.CastService
import com.cozyting.app.capture.CaptureScopeMode
import com.cozyting.app.link.DeskLink

/** Key ownership comes from the running audio path, never a requested scope or a saved selection. */
internal enum class CastVolumeRoute {
    LOCAL, SPEAKER_KEYS, SPEAKER_ROW;

    companion object {
        fun resolve(phone: Boolean, scope: CaptureScopeMode, bluetooth: Boolean, desktop: Boolean) = when {
            bluetooth -> SPEAKER_KEYS
            phone && scope == CaptureScopeMode.GLOBAL_MEDIA -> SPEAKER_KEYS
            phone || desktop -> SPEAKER_ROW
            else -> LOCAL
        }

        fun current() = resolve(CastService.running.get() && !CastService.paused,
            CastService.activeScopeMode, DeskLink.btLive, DeskLink.desktopOnly)
    }
}
