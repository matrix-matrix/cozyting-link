package com.cozyting.app.link

import org.json.JSONObject

internal data class HandoffLevels(val master:Int,val items:Map<String,Int>) {
    companion object {
        // Freeze one snapshot while the direct sender still owns the rooms.
        // A fresh slider edit outranks an older receiver poll. Disconnected
        // receivers retain their own saved level, never a neighbour's value.
        fun direct(selected: Set<String>, master: Int, saved: Map<String, Int>,
                   stats: String, editing: Boolean): HandoffLevels {
            val live = mutableMapOf<String, Int>()
            val rows = runCatching { JSONObject(stats).optJSONArray("receivers") }.getOrNull()
            if (rows != null) for (i in 0 until rows.length()) {
                val r = rows.optJSONObject(i) ?: continue
                val id = r.optString("ip")
                val v = r.optInt("volume_now", -1)
                if (id in selected && r.optString("phase") == "streaming" && v in 0..100) live[id] = v
            }
            return HandoffLevels(master, selected.associateWith { id ->
                val previous = saved[id]?.takeIf { it in 0..100 }
                (if (editing) previous ?: live[id] else live[id] ?: previous) ?: master
            })
        }

        fun from(state:JSONObject, selected:Set<String>):HandoffLevels? {
            val master=state.optInt("master",-1)
            if (master !in 0..100 || selected.isEmpty()) return null
            val rooms=state.rooms().filter { it.optBoolean("on") }
            if (rooms.size!=selected.size || rooms.map { it.optString("id") }.toSet()!=selected) return null
            val values = rooms.filter { it.optString("phase")=="streaming" && it.optInt("volume",-1) in 0..100 }
                .associate { it.getString("id") to it.getInt("volume") }
            return if(values.isEmpty()) null else HandoffLevels(master,values)
        }
    }
}
