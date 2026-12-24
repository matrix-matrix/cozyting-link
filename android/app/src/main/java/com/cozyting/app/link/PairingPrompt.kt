package com.cozyting.app.link

/** A search must never open an activity. Require a targeted reply to a fresh
 * foreground-only challenge before offering the pairing screen. No credentials
 * are exchanged here. Authentication remains in DeskService over pinned TLS. */
internal class PairingPrompt(private val challenge: () -> String) {
    private data class Request(val from: String, val id: String, val challenge: String, val at: Long)
    private var pending: Request? = null
    private val knock = Regex("CozyTingKnock/1 ([0-9A-F]{24})")
    private val show = Regex("CozyTingShow/1 ([0-9A-F]{24}) ([0-9A-F]{24}) ([0-9A-F]{64})")
    data class Offer(val id: String, val fingerprint: String)

    fun reply(message: String, from: String, now: Long): String? {
        val id = knock.matchEntire(message)?.groupValues?.get(1) ?: return null
        val previous = pending
        if (previous != null && now - previous.at < 400) return null
        val nonce = challenge()
        pending = Request(from, id, nonce, now)
        return "CozyTingReady/1 $id $nonce"
    }

    fun accept(message: String, from: String, now: Long): Offer? {
        val request = pending ?: return null
        val values = show.matchEntire(message)?.groupValues ?: return null
        if (now - request.at !in 0..3000 || from != request.from ||
            request.id != values[1] || request.challenge != values[2]) return null
        pending = null
        return Offer(request.id, values[3])
    }

    companion object {
        fun eligible(focused: Boolean, unlocked: Boolean, paired: Boolean, active: Boolean) =
            focused && unlocked && !paired && active
    }
}
