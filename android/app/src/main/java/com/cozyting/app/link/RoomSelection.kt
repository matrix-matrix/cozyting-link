package com.cozyting.app.link

import android.os.SystemClock
import org.json.JSONObject

/** Windows orders room edits for a paired session. Never reflect periodic
 * snapshots back as commands, and don't replace a newer local tap with an
 * older snapshot while its acknowledgement is in flight. Main looper only. */
internal class RoomSelection {
    var selected: Set<String>? = null
        private set
    var confirmed: Set<String>? = null
        private set
    var pending = false
        private set
    private var request = 0
    private var until = 0L

    fun reset() {
        selected = null
        confirmed = null
        pending = false
        request = 0
    }

    fun edit(id: String, checked: Boolean, now: Long, send: (Int) -> Boolean): Boolean {
        val current = selected ?: return false
        if (checked == current.contains(id)) return true
        val serial = request + 1
        if (!send(serial)) return false
        request = serial
        selected = if (checked) current + id else current - id
        until = now + 5000
        pending = true
        return true
    }

    fun accept(ids: Set<String>, ack: Int, now: Long): Boolean {
        if (pending && ack < request && now < until) return false
        pending = false
        val changed = confirmed != ids
        confirmed = ids
        selected = ids
        return changed
    }

    fun preset(op:Int):Boolean {
        if(selected==null || !DeskLink.canControl || op !in 1..3 || pending)return false
        val serial=request+1
        if(!DeskLink.send(packet("roomPick","preset" to op,"on" to true,"edit" to serial)))return false
        request=serial
        pending=true
        until=SystemClock.elapsedRealtime()+5000
        return true
    }

    fun assign(id:String,bit:Int,checked:Boolean):Boolean {
        if (selected==null || !DeskLink.canControl || bit !in 1..2)return false
        val serial=request+1
        if(!DeskLink.send(packet("roomPick","id" to id,"on" to checked,"source" to bit,"edit" to serial)))return false
        request=serial
        pending=true
        until=SystemClock.elapsedRealtime()+5000
        return true
    }

    fun pick(id: String, checked: Boolean): Boolean {
        if (selected == null || !DeskLink.canControl) return false
        return edit(id, checked, SystemClock.elapsedRealtime()) { serial ->
            DeskLink.send(packet("roomPick","id" to id,"on" to checked,"edit" to serial))
        }
    }

    companion object {
        fun from(state: JSONObject, known: Set<String>): Set<String>? {
            val rows = state.rooms()
            val ids = rows.filter { it.optBoolean("on") }.map { it.optString("id") }
            if (ids.any { it.isBlank() || it !in known } || ids.distinct().size != ids.size) return null
            return ids.toSet()
        }
    }
}
