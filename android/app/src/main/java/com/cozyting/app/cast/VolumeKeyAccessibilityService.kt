package com.cozyting.app.cast

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.cozyting.app.ui.HardwareVolumeKeyController

/**
 * Optional key filter. No window access, no event subscriptions and no
 * foreground package checks. Both the service and the cast run on main.
 */
class VolumeKeyAccessibilityService : AccessibilityService() {
    companion object {
        private var service: VolumeKeyAccessibilityService? = null
        private var output: CastVolumeSession? = null
        private var localControls = 0
        val connected get() = service != null

        /** Only called from the user's switch in the foreground settings page. */
        internal fun disableFromSettings(): Boolean {
            val active = service ?: return false
            active.controller.cancel()
            active.disableSelf()
            return true
        }

        internal fun attach(session: CastVolumeSession) {
            if (output === session) return
            output = session
            service?.refresh()
        }

        internal fun detach(session: CastVolumeSession) {
            if (output !== session) return
            output = null
            service?.refresh()
        }

        // Retain the in-app volume preview and high volume confirmation.
        internal fun localControlsVisible(visible: Boolean) {
            localControls = (localControls + if (visible) 1 else -1).coerceAtLeast(0)
            service?.refresh()
        }
    }

    private val controller = HardwareVolumeKeyController(
        shouldIntercept = { localControls == 0 && output?.acceptsKeys() == true },
        currentVolume = { output?.keyLevel ?: 0 },
        onPreview = {},
        onCommit = { level -> output?.setFromKey(level) },
    )

    private fun refresh() {
        controller.cancel()
        // Alter only the dynamic request flag. Capability is declared in XML.
        runCatching {
            val info = serviceInfo ?: return
            val flag = AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
            val request = service === this && output != null && localControls == 0
            val flags = if (request) info.flags or flag else info.flags and flag.inv()
            if (info.flags != flags) {
                info.flags = flags
                serviceInfo = info
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        service = this
        refresh()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_UP &&
            event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) return false
        if (service !== this || localControls != 0 || output == null) return false
        return controller.onDispatchKeyEvent(event)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = controller.cancel()

    private fun disconnect() {
        controller.cancel()
        if (service === this) service = null
    }

    override fun onUnbind(intent: Intent?): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }
}
