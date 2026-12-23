package com.cozyting.app.cast

import com.cozyting.app.ui.VolumeSafetyGuard
import org.json.JSONObject

/** A per-room edit or a change in membership establishes a new baseline.
 * Master movements keep this baseline across gestures and sender handoffs. */
internal data class RoomBalance(val master: Int, val rooms: Map<String,Int>) {
    fun fits(current:Int, levels:Map<String,Int>) = master in 0..100 &&
        levels.size == rooms.size && rooms.all { (ip, v) ->
            v in 0..100 && levels[ip] == (v + current - master).coerceIn(0,100)
        }

    fun json(): JSONObject = JSONObject().put("master",master).put("rooms",JSONObject(rooms))

    data class Plan(val volume:Int,val levels:Map<String,Int>,val origin: RoomBalance) {
        fun requiresConfirmation(policy:VolumeSafetyGuard.Policy, before:Int, actual:Map<String,Int>):Boolean {
            val limit=policy.normalizedSafeLimit
            return policy.enabled && ((before<=limit && volume>limit) ||
                levels.any { (ip,v) -> v>limit && (actual[ip]?:before)<=limit })
        }
    }

    companion object {
        fun decode(value:String?):RoomBalance? = runCatching {
            val obj=JSONObject(value?:return null)
            val map=obj.getJSONObject("rooms")
            RoomBalance(obj.getInt("master"),map.keys().asSequence().associateWith { map.getInt(it) })
        }.getOrNull()

        fun plan(current:Int, levels:Map<String,Int>, target:Int, previous:RoomBalance?):Plan {
            val next=target.coerceIn(0,100)
            val start=previous?.takeIf { it.fits(current,levels) } ?: RoomBalance(current,levels.toMap())
            val merge=next==0 || next<current && next<(start.rooms.values.minOrNull()?:0)
            val result=start.rooms.mapValues { (_,v) ->
                if(merge)next else (v+next-start.master).coerceIn(0,100)
            }
            return Plan(next,result,if(merge)RoomBalance(next,result) else start)
        }

        fun safe(current:Int,levels:Map<String,Int>,target:Int,policy:VolumeSafetyGuard.Policy,previous:RoomBalance?):Plan{
            val wanted=target.coerceIn(0,100)
            if(!policy.enabled)return plan(current,levels,wanted,previous)
            var choice=plan(current,levels,current,previous)
            val delta=wanted.compareTo(current)
            var v=current
            while(v!=wanted){
                v+=delta
                val candidate=plan(current,levels,v,previous)
                if(candidate.requiresConfirmation(policy,current,levels))break
                choice=candidate
            }
            return choice
        }
    }
}

/** Reject stale snapshots until the last edit has actually been processed.
 * A bounded timeout allows genuine external updates if a command was lost. */
internal class VolumeEdits {
    private var serial=0
    private var until=0L
    fun reset(){ serial=0; until=0 }
    fun send(now:Long, post:(Int)->Boolean):Boolean {
        val id=serial+1
        if(!post(id))return false
        serial=id;until=now+3200
        return true
    }
    fun pending(ack:Int,now:Long):Boolean {
        if(ack>=serial)until=0
        return now<until
    }
}
