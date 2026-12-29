package com.cozyting.app.link

import org.json.JSONObject

/** Bits 1 and 2 identify the phone and desktop sources respectively. Edits
 * change a single bit on the coordinator, never the whole snapshot. */
internal data class SpeakerAssignment(val masks:Map<String,Int>) {
    fun assigned(bit:Int)=masks.filterValues { it and bit != 0 }.keys
    val separate get()=masks.values.any { it==1 || it==2 }
    fun directTargets(active:Set<String>)=assigned(1).takeIf { it.isNotEmpty() && active.containsAll(it) }
    fun changesLastLive(id:String, bit:Int, enable:Boolean, live:Int)=
        !enable && (live and bit)!=0 && assigned(bit)==setOf(id)
    companion object {
        fun read(s:JSONObject, known:Set<String>):SpeakerAssignment? {
            if(s.optInt("assignmentV")!=1 || !s.optBoolean("roomReady") || !s.optBoolean("control"))return null
            val result=linkedMapOf<String,Int>()
            val rows=s.rooms()
            if(rows.size>63 || rows.size!=s.optJSONArray("rooms")?.length())return null
            for(row in rows) {
                val id=row.optString("id")
                val mask=row.opt("sources") as? Int ?:return null
                if(mask !in 0..3 || id.isBlank() || result.put(id,mask)!=null || (mask!=0 && id !in known))return null
            }
            return SpeakerAssignment(result)
        }
    }
}
