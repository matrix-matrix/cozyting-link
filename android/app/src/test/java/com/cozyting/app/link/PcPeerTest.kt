package com.cozyting.app.link

import com.cozyting.app.BuildConfig
import com.cozyting.app.link.PcPeer.Feature
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PcPeerTest {
    private fun hello() = JSONObject().put("op", "ok")
    private fun names(vararg values: String) = JSONArray(values.toList())
    private fun full() = JSONObject().put("op", "state").put("active", true).put("control", true)
        .put("master", 50).put("delay", 150).put("rooms", JSONArray())

    @Test fun bothHandshakesAdvertiseWithoutChangingAudioOrProtocol() {
        for (op in listOf("pair", "hello")) {
            val key = if (op == "pair") "code" else "token"
            val request = JSONObject().put("op", op).put(key, "example").put("version", 1)
                .put("audio", 2).put("repairPort", 3999)
            val sent = PcPeer.advertise(request)
            assertEquals(op, sent.getString("op"))
            assertEquals("example", sent.getString(key))
            assertEquals(1, sent.getInt("version"))
            assertEquals(2, sent.getInt("audio"))
            assertEquals(3999, sent.getInt("repairPort"))
            assertEquals(BuildConfig.VERSION_NAME, sent.getString("appVersion"))
            assertEquals(names("castMute", "repairAudio", "syncTargets").toString(),
                sent.getJSONArray("features").toString())
        }
    }

    @Test fun versionOrderingDoesNotDetermineSupportAndUnknownFeaturesAreHarmless() {
        for (version in listOf("0.9.2", "1.0.8", "2.0.1-rc.1+build.34", "99.0.1")) {
            val welcome = hello().put("appVersion", version)
                .put("features", names("syncTargets", "future", "castMute", "repairAudio"))
            val peer = PcPeer.fromWelcome(welcome)
            peer.observe(full())
            assertEquals(version, peer.version)
            assertTrue(peer.missing.isEmpty())
        }
    }

    @Test fun validFeatureListTakesPrecedenceEvenWhenItIsEmpty() {
        val peer = PcPeer.fromWelcome(hello().put("appVersion", "9.0.0").put("features", names("castMute")))
        peer.observe(full())
        assertEquals(listOf(Feature.REPAIR, Feature.TARGETS), peer.missing)
        assertEquals(Feature.entries.toList(), PcPeer.fromWelcome(hello().put("features", names())).missing)
        assertEquals(listOf(Feature.MUTE), PcPeer.fromWelcome(hello()
            .put("features", names("syncTargets", "repairAudio"))).missing)
    }

    @Test fun malformedOrIncompleteMetadataStaysQuietAndNeverTriesLegacyHeuristics() {
        for (bad in listOf("castMute", true, JSONObject.NULL, names("bad name"), names(""),
            names("a".repeat(65)), names("castMute").put(1), JSONArray(List(65) { "feature$it" }))) {
            val peer = PcPeer.fromWelcome(hello().put("features", bad))
            peer.observe(full())
            assertTrue(peer.missing.isEmpty())
        }
        for (bad in listOf(1, JSONObject.NULL, "v1.0.3", "1.0", "1.0.0\nPC", "1.2.3-" + "x".repeat(64))) {
            val peer = PcPeer.fromWelcome(hello().put("appVersion", bad))
            peer.observe(full())
            assertNull(peer.version)
            assertTrue(peer.missing.isEmpty())
        }
        val versionOnly = PcPeer.fromWelcome(hello().put("appVersion", "1.0.8"))
        versionOnly.observe(full())
        assertTrue(versionOnly.missing.isEmpty())
    }

    @Test fun legacyEvidenceRequiresAnActiveControllableFullSnapshot() {
        val peer = PcPeer.fromWelcome(hello())
        assertTrue(peer.missing.isEmpty())
        for (partial in listOf(full().put("op", "other"), full().put("active", false),
            full().put("control", false), full().put("active", "true"), full().put("rooms", false),
            full().put("master", "50"), full().apply { remove("delay") })) {
            peer.observe(partial)
            assertTrue(peer.missing.isEmpty())
        }
        peer.observe(full())
        assertEquals(listOf(Feature.MUTE), peer.missing)
        val reconnect = PcPeer.fromWelcome(hello())
        assertTrue(reconnect.missing.isEmpty())
        reconnect.observe(full().put("castMuted", false).put("muteSession", ""))
        assertTrue(reconnect.missing.isEmpty())
    }

    @Test fun eitherMuteKeyIsSufficientAndOnlyFirstEligibleSnapshotIsUsed() {
        for (snapshot in listOf(full().put("castMuted", false), full().put("muteSession", ""),
            full().put("castMuted", JSONObject.NULL))) {
            val peer = PcPeer.fromWelcome(hello())
            peer.observe(snapshot)
            peer.observe(full())
            assertTrue(peer.missing.isEmpty())
        }
    }
}
