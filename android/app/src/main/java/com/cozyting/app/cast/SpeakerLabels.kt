package com.cozyting.app.cast

import org.json.JSONObject

/** Display metadata only. Device identifiers, discovery records and volume keys stay unchanged. */
internal object SpeakerLabels {
    private val token = Regex("[0-9a-f]{64}")
    private val logKey = Regex("""("device_key"\s*:\s*")[0-9a-f]{64}(")""")
    fun forLog(text: String) = logKey.replace(text, "$1$2")
    fun key(value: String) = value.takeIf { token.matches(it) }.orEmpty()
    fun conflict(a: String, b: String) = a.isNotEmpty() && b.isNotEmpty() && a != b

    // A new address or a replacement receiver must go through discovery.
    // A peer may report a rename only for an already matched device.
    fun updated(old: CastRouteSelection.Device, row: JSONObject, local: Boolean): CastRouteSelection.Device {
        if (!old.isCastSink || !old.castable || old.id != row.optString(if (local) "ip" else "id")) return old
        val name = row.optString(if (local) "mi_name" else "deviceName").trim()
        val room = row.optString(if (local) "room_name" else "roomName").trim().ifBlank { old.roomName }
        val id = key(row.optString(if (local) "device_key" else "deviceKey"))
        if (name.isBlank() || name == old.id || name.length > 256 || room.length > 256 ||
            conflict(old.deviceKey, id)) return old
        if (!local && (id.isEmpty() || old.deviceKey.isEmpty() &&
                (old.name != name || old.roomName.isNotEmpty() && old.roomName != room))) return old
        if (name == old.name && room == old.roomName && (id.isEmpty() || old.deviceKey == id)) return old
        return old.copy(name = name, roomName = room, nameFromDeviceInfo = true,
            roomInfoQueried = true, deviceKey = id.ifEmpty { old.deviceKey })
    }

    fun display(room: String, model: String): String {
        val where = room.trim()
        val name = model.trim()
        return when {
            where.isEmpty() -> name
            name.isEmpty() || where == name -> where
            else -> "$where·$name"
        }
    }

    fun labels(local: List<CastRouteSelection.Device>, remote: List<JSONObject>): Map<String, String> {
        val speakers = local.filter { it.isCastSink && it.id.isNotBlank() }.associateBy { it.id }
        val desktop = remote.associateBy { it.optString("id") }
        return (speakers.keys + desktop.keys).filter { it.isNotBlank() }.associateWith { id ->
            val mobile = speakers[id]
            val pc = desktop[id]?.takeUnless {
                conflict(mobile?.deviceKey.orEmpty(), key(it.optString("deviceKey"))) ||
                    (mobile?.nameFromDeviceInfo == true && it.optString("phase") == "idle")
            }
            fun reported(s: String?) = s.orEmpty().trim().takeUnless { it == id }.orEmpty()
            val room = pc?.optString("roomName").orEmpty().trim().ifBlank { mobile?.roomName.orEmpty() }
            val name = reported(pc?.optString("deviceName")).ifBlank { reported(mobile?.name) }
            // Old peers only advertised a formatted caption. Never split a real name on punctuation.
            val caption = reported(pc?.optString("name"))
            if (pc != null && !pc.has("roomName") && caption.isNotBlank() && (room.isBlank() || name.isBlank())) {
                caption
            } else {
                display(room, name)
            }
        }
    }
}
