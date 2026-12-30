package com.cozyting.app.link

/**
 * One authenticated stream, one read cursor. A soft deadline cannot restart
 * the parser half way through a length field or replay a control packet.
 */
internal object RelayHealth {
    const val HARD_MS = 15_000
    enum class Stage { HEALTHY, WATCH, RECOVER, EXPIRED }
    fun stage(readMs: Long, writeMs: Long): Stage = when {
        maxOf(readMs, writeMs) >= HARD_MS -> Stage.EXPIRED
        maxOf(readMs, writeMs) >= 6500L -> Stage.RECOVER
        maxOf(readMs, writeMs) >= 3000L -> Stage.WATCH
        else -> Stage.HEALTHY
    }

    fun lowLatencyEligible(api: Int, mode: Int, held: Boolean) =
        api >= 34 && mode == 2 && held

    // Discard old PCM before sending it, never drop an in-flight TLS record.
    // Keep a small current tail only after a real write stall.
    fun retainAfterWrite(stallMs: Long, frames: Int) =
        if (stallMs >= 350L && frames > 2) 2 else frames
}

/** Elapsed time and numeric counters only, no addresses, app metadata or audio. */
internal class RelayIncident {
    private val rows = ArrayDeque<Pair<Long,String>>()
    private var through = -1L
    fun sample(now: Long, data: String, trigger: Boolean): String? {
        while (rows.isNotEmpty() && now - rows.first().first > 30_000) rows.removeFirst()
        val tail = now <= through
        if (trigger) through = now + 30_000
        if (tail) return data
        if (!trigger) {
            if (rows.size >= 32) rows.removeFirst()
            rows.addLast(now to data)
            return null
        }
        val snapshot = rows.joinToString("\n") { it.second }
        rows.clear()
        return if (snapshot.isEmpty()) data else snapshot + "\n" + data
    }
    fun reset() { rows.clear(); through = -1L }
}
