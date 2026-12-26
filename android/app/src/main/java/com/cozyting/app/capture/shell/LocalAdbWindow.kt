package com.cozyting.app.capture.shell

/**
 * NSD may deliver yesterday's endpoint first and never signal another change
 * to that listener. Renew discovery in bounded windows against one deadline.
 * No guessed ports, external addresses or pairing services.
 */
internal object LocalAdbWindow {
    fun <T : Any> find(
        timeoutMs: Long,
        elapsed: () -> Long,
        valid: () -> Boolean,
        discover: (Long) -> T?,
    ): T? {
        val start = elapsed()
        for (window in longArrayOf(1200, 1800, 2500, 4000)) {
            val left = timeoutMs - (elapsed() - start)
            if (left <= 0 || !valid()) return null
            val result = discover(minOf(left, window))
            if (result != null && valid() && elapsed()-start <= timeoutMs) return result
        }
        return null
    }
}
