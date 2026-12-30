package com.cozyting.app

/** State exists only while the user still has a cast. Timestamps are elapsedRealtime. */
internal class RouteRecovery {
    enum class Step { HEALTHY, WAIT_NETWORK, CHECK, PAUSE_LOCAL }
    private var since: Long? = null
    private var nextProbe = 0L
    private var attempts = 0
    val remaining get() = since
    fun clear() { since=null; nextProbe=0; attempts=0 }
    fun evaluate(now: Long, lan: Boolean, live: Int, total: Int): Step {
        if (!lan) { clear(); return Step.WAIT_NETWORK }
        if (total <= 0 || live >= total) { clear(); return Step.HEALTHY }
        if (live > 0) since=null
        else {
            val start=since ?: now.also { since=it; nextProbe=0; attempts=0 }
            if (now-start >= 60_000) return Step.PAUSE_LOCAL
        }
        return Step.CHECK
    }
    // A user retry can accelerate discovery but cannot reset the offline deadline.
    fun probeSoon() { nextProbe = 0L }
    fun due(now: Long, partial: Boolean): Boolean {
        if (now < nextProbe) return false
        nextProbe = now + when (++attempts) {
            1 -> 4_000L
            2 -> 7_000L
            else -> if (partial) 30_000L else 12_000L
        }
        return true
    }
}

internal data class RoomIdentity(val address:String,val name:String,val room:String,val deviceKey:String="") {
    // A DHCP change is safe to map only if there is one matching device on both sides.
    fun locate(previous: List<RoomIdentity>, seen: List<RoomIdentity>): RoomIdentity? {
        if(name.isBlank() || name==address) return null
        fun same(d:RoomIdentity)=if(deviceKey.isNotEmpty())deviceKey==d.deviceKey else d.name==name && d.room==room
        val matches=seen.filter(::same)
        matches.singleOrNull { it.address==address }?.let { return it }
        if((deviceKey.isBlank() && room.isBlank()) || previous.count(::same)!=1) return null
        return matches.singleOrNull()?.takeIf { new -> previous.none { it.address==new.address } }
    }
}
