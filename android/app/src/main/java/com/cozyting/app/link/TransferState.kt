package com.cozyting.app.link

import com.cozyting.app.cast.RoomBalance
import org.json.JSONObject

/** A reply is useful only to the same capture, peer connection and complete speaker set. */
internal data class TransferState(
    val ref: String, val capture: Long, val rooms: Set<String>, val session: String,
    val direct: Boolean, val born: Long,
) {
    fun accepts(id: String, handle: Long, current: Set<String>, mix: String, now: Long) =
        ref.length == 32 && id == ref && capture != 0L && capture == handle &&
            rooms.isNotEmpty() && current == rooms && session == mix && now-born in 0L..12000L
}

/** Final values come from the departing sender, never from an idle status
 * message or the level used while a receiver is connecting. */
internal data class DirectSnapshot(
    val master:Int, val levels:Map<String,Int>, val trims:Map<String,Int>,
    val delay:Int, val muted:Boolean, val origin:RoomBalance?,
) {
    companion object {
        fun read(msg:JSONObject, expected:Set<String>):DirectSnapshot? {
            val rows=msg.rooms()
            val master=msg.optInt("master",-1)
            val delay=msg.optInt("delay",-1)
            if(master !in 0..100 || delay !in 50..3000 || expected.isEmpty() ||
                msg.optJSONArray("rooms")?.length()!=expected.size || rows.size!=expected.size ||
                rows.map { it.optString("id") }.toSet()!=expected ||
                msg.opt("castMuted") !is Boolean)return null
            val levels=rows.associate { it.optString("id") to it.optInt("volume",-1) }
            val trims=rows.associate { it.optString("id") to it.optInt("trim",Int.MIN_VALUE) }
            if(levels.values.any{it !in 0..100} || trims.values.any{it !in (50-delay)..(5000-delay)})return null
            val origin=RoomBalance(msg.optInt("baseMaster",-1),
                rows.associate{it.optString("id") to it.optInt("basis",-1)})
            return DirectSnapshot(master,levels,trims,delay,msg.optBoolean("castMuted"),
                origin.takeIf {it.fits(master,levels)})
        }
    }
}
