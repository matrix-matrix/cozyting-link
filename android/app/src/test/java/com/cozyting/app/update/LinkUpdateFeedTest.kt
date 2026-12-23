package com.cozyting.app.update

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LinkUpdateFeedTest {
    private val releases = "https://github.com/matrix-matrix/cozyting-link/releases"
    private val sum = "a".repeat(64)
    private val apk = "CozyTing-Link-Android-0.7.4-arm64-v8a.apk"
    private val manifest = """{"repo":"matrix-matrix/cozyting-link","channels":{"stable":{
        "tag":"link-v0.7.2","version":"0.9.14+smart.18","release_url":"$releases/tag/link-v0.7.2",
        "android":{"assets":[]}}}}"""
    private val item = """{"tag_name":"link-v0.7.4","html_url":"$releases/tag/link-v0.7.4","draft":false,"assets":[
        {"name":"$apk","size":123,"digest":"sha256:$sum","browser_download_url":"$releases/download/link-v0.7.4/$apk"}]}"""
    private fun releases(raw:String) = JSONObject(LinkUpdateFeed.prepare(raw)).getJSONArray("releases")
    @Test fun oldMetadataUsesLinkTagAndNotUpstreamBuild() {
        assertEquals("0.7.2",releases(manifest).getJSONObject(0).getString("version"))
        assertTrue(UpdateConfig.MANIFEST_PRIMARY_URL.startsWith(releases+"/latest/"))
    }
    @Test fun newChannelRejectsTheLegacyRepository() {
        assertEquals("https://raw.githubusercontent.com/matrix-matrix/cozyting-link/main/update.json",
            UpdateConfig.MANIFEST_SECONDARY_URL)
        val legacy = manifest.replace("matrix-matrix/cozyting-link", "matrix-matrix/cozyting")
        assertTrue(runCatching { LinkUpdateFeed.prepare(legacy) }.isFailure)
    }
    @Test fun githubFallbackFiltersDraftsAndForeignTags() {
        val draft = item.replace("false","true")
        val other = item.replace("link-v","desktop-v")
        val list = releases("[$draft,$item,$other]")
        assertEquals(1,list.length())
        val release = list.getJSONObject(0)
        assertEquals("0.7.4",release.getString("version"))
        assertEquals("link-v0.7.4",release.getString("tag"))
        val asset = release.getJSONObject("android").getJSONArray("assets").getJSONObject(0)
        assertEquals(sum,asset.getString("sha256"))
        assertEquals(apk,asset.getString("name"))
    }
    @Test fun versionTagsWorkForBothCanonicalFeeds() {
        val stable = JSONObject(manifest).getJSONObject("channels").getJSONObject("stable")
        stable.put("tag","v0.7.8").put("version","0.7.8").put("release_url","$releases/tag/v0.7.8")
        val name = apk.replace("0.7.4","0.7.8")
        val asset = JSONObject().put("name",name).put("sha256",sum).put("signed",true)
            .put("download_url","$releases/download/v0.7.8/$name").put("size_bytes",123)
        stable.getJSONObject("android").getJSONArray("assets").put(asset)
        val source = JSONObject(manifest)
        source.getJSONObject("channels").put("stable",stable)
        val github = item.replace("link-v","v").replace("0.7.4","0.7.8")
        for (raw in listOf(source.toString(),"[$github]")) {
            val release = releases(raw).getJSONObject(0)
            assertEquals("v0.7.8",release.getString("tag"))
            assertEquals("0.7.8",release.getString("version"))
            assertEquals("$releases/download/v0.7.8/$name",
                release.getJSONObject("android").getJSONArray("assets").getJSONObject(0).getString("download_url"))
        }
        asset.put("signed",false)
        assertTrue(runCatching { releases(source.toString()) }.isFailure)
    }
    @Test fun mixedPlatformFeedIgnoresWindowsCopiesAndMissingApks() {
        val android = item.replace("link-v","v")
        val pc = android.replace("v0.7.4","v0.7.6")
        val absent = JSONObject(pc).put("assets",org.json.JSONArray())
        val list = releases("[$pc,$absent,$android]")
        assertEquals(1,list.length())
        assertEquals("0.7.4",list.getJSONObject(0).getString("version"))
    }
    @Test fun canonicalTagsRejectUntrustedLocationsAndHashes() {
        val github = item.replace("link-v","v")
        for (raw in listOf(github.replace("/download/","/wrong/"),github.replace("sha256:$sum",""),
            github.replace("matrix-matrix","other"),github.replace("arm64-v8a","debug-arm64-v8a"))) {
            assertTrue(runCatching { releases("[$raw]") }.isFailure)
        }
    }
    @Test fun stableMajorReleaseRecognizesOnlyTheMatchingSignedAsset() {
        val stable = item.replace("link-v0.7.4", "v1.0.0").replace("0.7.4", "1.0.0")
        val release = releases("[$stable]").getJSONObject(0)
        assertEquals("1.0.0", release.getString("version"))
        assertFalse(release.getBoolean("prerelease"))
        val mismatched = stable.replace("Android-1.0.0-", "Android-0.7.15-")
        assertTrue(runCatching { releases("[$mismatched]") }.isFailure)
    }

    @Test fun rejectsWrongRepositoryAndMismatchedAssetLocations() {
        assertTrue(runCatching { LinkUpdateFeed.prepare(manifest.replace("matrix-matrix/","foreign/")) }.isFailure)
        for (entry in listOf(item.replace("/download/","/other/"),item.replace("sha256:$sum",""),item.replace("arm64-v8a","unsigned"))) {
            val row = releases("[$entry]").getJSONObject(0)
            assertEquals(0,row.getJSONObject("android").getJSONArray("assets").length())
        }
    }
}
