package com.cozyting.app.capture.shell

import com.cozyting.app.CaptureHealth.Input

/**
 * Some AAudio tracks advertise ordinary attributes to PlaybackConfiguration,
 * but carry a different effective policy at the output port. Parse only active
 * media clients, never retain a dump, address, title, UID or playback history.
 * Missing or ambiguous evidence is not a restriction.
 */
internal object PlaybackPolicy {
    private val client = Regex("""Port ID:\s*\d+;\s*Session ID:\s*\d+;\s*uid\s+(\d+);\s*State:\s*Active\b""")
    private val usage = Regex("""\bUsage:\s*AUDIO_USAGE_(MEDIA|GAME|UNKNOWN)\b""")
    private val flags = Regex("""\bFlags:\s*0x([0-9a-fA-F]+)\b""")
    fun inspect(lines: Sequence<String>, target: Int): Input {
        var remaining = 0
        var outputSection = false
        var complete = false
        var blocked = false
        var uncertain = false
        for (s in lines) {
            // Ignore the recorder itself and any other input clients.
            if (s.trimStart().startsWith("Outputs (")) outputSection = true
            if (s.trimStart().startsWith("Inputs (")) {
                complete = outputSection
                break
            }
            if ("Port ID:" in s) {
                val uid = client.find(s)?.groupValues?.get(1)?.toIntOrNull()
                remaining = if (uid != null && (target < 0 || uid == target)) 4 else 0
            } else if (remaining > 0) {
                remaining--
                if ("Attributes:" !in s) continue
                remaining = 0
                if (!usage.containsMatchIn(s) || "AUDIO_SOURCE_REMOTE_SUBMIX" in s) continue
                val bits = flags.find(s)?.groupValues?.get(1)?.toLongOrNull(16)
                if (bits == null) uncertain = true
                else if ((bits and 0x1400L) != 0L) blocked = true
                else return Input.ACTIVE
            }
        }
        return when {
            uncertain -> Input.UNKNOWN
            blocked -> Input.LIMITED
            complete -> Input.IDLE
            else -> Input.UNKNOWN
        }
    }
}
