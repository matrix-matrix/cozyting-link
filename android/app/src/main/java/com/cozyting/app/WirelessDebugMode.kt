package com.cozyting.app

/** The persisted id is independent of localization and visual order. */
internal enum class WirelessDebugMode(val id: String, val label: Int, val description: Int) {
    KEEP_ON("keep_on", R.string.debug_mode_keep, R.string.debug_mode_keep_help),
    SMART("smart", R.string.debug_mode_smart, R.string.wifi_debug_when_needed),
    MANUAL("manual", R.string.debug_mode_manual, R.string.debug_mode_manual_help);

    val automatic get() = this != MANUAL

    companion object {
        fun fromSaved(id: String?, oldOnDemand: Boolean): WirelessDebugMode =
            if (id == null) {
                if (oldOnDemand) SMART else MANUAL
            } else entries.firstOrNull { it.id == id } ?: MANUAL
    }
}
