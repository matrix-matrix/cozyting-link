package com.cozyting.app.link

import com.cozyting.app.BuildConfig
import com.cozyting.app.R
import org.json.JSONArray
import org.json.JSONObject

/** Per authenticated connection only. These fields are advisory, never authorization or routing input. */
internal class PcPeer private constructor(
    val version: String?,
    declared: Set<String>?,
    private var legacyPending: Boolean,
) {
    enum class Feature(val id: String, val title: Int) {
        MUTE("castMute", R.string.pc_peer_mute),
        REPAIR("repairAudio", R.string.pc_peer_repair),
        TARGETS("syncTargets", R.string.pc_peer_targets),
    }

    @Volatile var missing: List<Feature> =
        if (declared == null) emptyList() else Feature.entries.filterNot { it.id in declared }
        private set

    /** Older Windows clients lack metadata. Only an active, controllable full snapshot can
     * establish missing mute support. A false mute flag or an empty session is still support. */
    fun observe(state: JSONObject) {
        if (!legacyPending || state.opt("op") != "state" || state.opt("active") != true ||
            state.opt("control") != true || state.opt("rooms") !is JSONArray ||
            state.opt("master") !is Int || state.opt("delay") !is Int) return
        legacyPending = false
        if (!state.has("castMuted") && !state.has("muteSession")) missing = listOf(Feature.MUTE)
    }

    companion object {
        private val appVersion = Regex("""(?:0|[1-9][0-9]*)(?:\.(?:0|[1-9][0-9]*)){2}(?:-[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)*)?(?:\+[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)*)?""")
        private val featureId = Regex("[A-Za-z][A-Za-z0-9._-]{0,63}")

        fun advertise(request: JSONObject): JSONObject = request
            .put("appVersion", BuildConfig.VERSION_NAME)
            .put("features", JSONArray(Feature.entries.map { it.id }))

        fun fromWelcome(welcome: JSONObject): PcPeer {
            val version = (welcome.opt("appVersion") as? String)?.takeIf {
                it.length <= 64 && appVersion.matches(it)
            }
            return PcPeer(version, parseFeatures(welcome.optJSONArray("features")),
                !welcome.has("features") && !welcome.has("appVersion"))
        }

        private fun parseFeatures(features: JSONArray?): Set<String>? {
            if (features == null || features.length() > 64) return null
            val result = mutableSetOf<String>()
            for (i in 0 until features.length()) {
                val id = features.opt(i) as? String ?: return null
                if (!featureId.matches(id)) return null
                result.add(id)
            }
            return result
        }
    }
}
