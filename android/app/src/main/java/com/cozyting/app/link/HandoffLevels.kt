package com.cozyting.app.link

import org.json.JSONObject

internal data class HandoffLevels(val master:Int,val items:Map<String,Int>) {
    companion object {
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
