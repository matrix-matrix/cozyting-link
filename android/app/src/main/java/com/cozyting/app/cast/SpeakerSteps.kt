package com.cozyting.app.cast

import com.cozyting.app.ui.HardwareVolumeKeyController

/** Touch positions snap to the grid. Relative edits keep any existing offset. */
internal object SpeakerSteps {
    const val INTERVAL = HardwareVolumeKeyController.DEFAULT_STEP_PERCENT
    val stops = 0..100 step INTERVAL

    fun snap(percent: Int) = ((percent.coerceIn(0, 100) + INTERVAL / 2) / INTERVAL) * INTERVAL
}
