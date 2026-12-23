package com.cozyting.app.cast

import org.json.JSONObject

/** Display metadata only. Device identifiers, discovery records and volume keys stay unchanged. */
internal object SpeakerLabels {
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
            val pc = desktop[id]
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
