package com.cozyting.app

/** Local observations only. A transport ACK can also acknowledge encoded silence. */
internal class CaptureHealth {
    enum class Input { UNKNOWN, IDLE, ACTIVE, LIMITED }
    companion object {
        fun resolve(playing: Boolean?, hint: Input?): Input = when {
            playing == false -> Input.IDLE
            hint == Input.LIMITED -> Input.LIMITED
            playing == true -> Input.ACTIVE
            else -> hint ?: Input.UNKNOWN
        }
    }
    private var quietSince: Long? = null
    private var signalAt: Long? = null
    private var pcmAt: Long? = null
    private var progressAt: Long? = null
    private var firstTick: Long? = null
    private var lastPcm = -1L
    private var lastSent = -1L
    private var retryUsed = false

    fun reset() {
        quietSince = null
        signalAt = null
        pcmAt = null
        progressAt = null
        firstTick = null
        lastPcm = -1
        lastSent = -1
        retryUsed = false
    }

    /** Never retry merely because a playing track is quiet or forbids capture. */
    fun takeRepair(now: Long): Boolean {
        if (retryUsed || now - (pcmAt ?: firstTick ?: now) < 5000) return false
        retryUsed = true
        return true
    }

    fun tick(now: Long, input: Input, pcm: Long, heard: Boolean, sent: Long,
             outputReady: Boolean, muted: Boolean): String {
        val since = firstTick ?: now.also { firstTick = it }
        if (pcm > 0 && pcm != lastPcm) {
            pcmAt = now
            retryUsed = false
            if (heard) signalAt = now
        }
        lastPcm = pcm
        if (sent > 0 && sent != lastSent) progressAt = now
        lastSent = sent
        val recent = signalAt?.let { now - it < 2500 } == true
        if (recent || input == Input.IDLE) quietSince = null
        else if (quietSince == null) quietSince = now
        if (now - (pcmAt ?: since) >= 4000 || now - (progressAt ?: since) >= 4000) {
            return "stalled"
        }
        if (pcmAt == null || progressAt == null || !outputReady) return "checking"
        if (muted) return "muted"
        if (recent) return "signal"
        if (input == Input.LIMITED) return "limited"
        if (input == Input.ACTIVE && now - (quietSince ?: now) >= 5000) return "quiet"
        return "idle"
    }
}

/** Verify fresh progress per device. Written counts alone are not proof of a live receiver. */
internal class OutputProgress {
    private data class Mark(val written: Long, val acks: Long, val wroteAt: Long?, val replyAt: Long?)
    private val marks = mutableMapOf<String, Mark>()
    fun reset() = marks.clear()
    fun sample(id: String, now: Long, written: Long, acks: Long): Boolean {
        val prev = marks[id]?.takeIf { written >= it.written && acks >= it.acks }
        val wroteAt = if (prev != null && written > prev.written) now else prev?.wroteAt
        val replyAt = if (prev != null && acks > prev.acks) now else prev?.replyAt
        marks[id] = Mark(written, acks, wroteAt, replyAt)
        return wroteAt != null && replyAt != null && now - wroteAt < 4500 && now - replyAt < 9000
    }
}
