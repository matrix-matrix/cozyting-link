package com.cozyting.app.update

import com.cozyting.app.ui.PrefsCastSettingsStore
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class LinkUpdateRoutesTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val prefs get() = PrefsCastSettingsStore(ctx)

    @After fun reset() {
        AppUpdateManager.resetForTest()
        prefs.cachedUpdateManifestJson = ""
        prefs.lastUpdateCheckMs = 0L
        prefs.updateEtag = ""
    }

    private fun asset(ver: String, mirror: Boolean = false): UpdateDecision {
        val name = "CozyTing-Link-Android-$ver-arm64-v8a.apk"
        return UpdateDecision.fromJson(JSONObject()
            .put("latest_tag","v$ver").put("asset_name",name)
            .put("download_url",UpdateConfig.PUBLIC_RELEASES_WEB_URL + "/download/v$ver/$name")
            .put("status","update_available").toString()).copy(fromMirror = mirror)
    }

    @Test fun endpointsAreVersionLocked() {
        val d = asset("1.0.6")
        val urls = LinkUpdateRoutes.apkUrls(d)
        assertEquals(d.downloadUrl,urls[0])
        assertTrue(urls[1].startsWith(LinkUpdateRoutes.CNB_RELEASES + "/download/v1.0.6/"))
        assertEquals(urls.reversed(),LinkUpdateRoutes.apkUrls(d.copy(fromMirror=true)))
        assertTrue(LinkUpdateRoutes.apkUrls(d.copy(latestTag="v1.0.7")).isEmpty())
        assertTrue(LinkUpdateRoutes.apkUrls(d.copy(assetName="../bad.apk")).isEmpty())
        assertTrue(LinkUpdateRoutes.apkUrls(d.copy(downloadUrl="https://example.org/evil")).isEmpty())
        assertTrue(LinkUpdateRoutes.allowed(urls[1],"https://asset.cnb.cool/a"))
        for (bad in listOf("https://asset.cnb.cool.bad.org/a","https://x@asset.cnb.cool/a",
            "http://asset.cnb.cool/a","https://asset.cnb.cool:8443/a","https://github.com/a")) {
            assertFalse(LinkUpdateRoutes.allowed(urls[1],bad))
        }
    }

    @Test fun retryOnlyNetworkFailure() {
        val urls = LinkUpdateRoutes.apkUrls(asset("1.0.6"))
        val cancel = AtomicBoolean()
        assertEquals(urls[1], LinkUpdateRoutes.download(urls,cancel) {
            if (it == urls[0]) throw IOException("offline")
            it
        })
        var count=0
        val unsafe=runCatching { LinkUpdateRoutes.download(urls,cancel) {
            count++
            throw SecurityException("bad redirect")
        } }
        assertTrue(unsafe.exceptionOrNull() is SecurityException)
        assertEquals(1,count)
        val stopped=runCatching { LinkUpdateRoutes.download(urls,cancel) {
            count++
            cancel.set(true)
            throw IOException("interrupted")
        } }
        assertTrue(stopped.isFailure)
        assertEquals(2,count)
    }

    @Test fun mirrorDoesNotLeakEtagToPrimary() {
        val calls=mutableListOf<Pair<String,String?>>()
        prefs.updateEtag=""
        AppUpdateManager.transport=AppUpdateManager.Transport { url,tag ->
            calls+=url to tag
            if(url==LinkUpdateRoutes.CNB_FEED) UpdateHttpClient.FetchResult.Ok("{}", "cn-only")
            else UpdateHttpClient.FetchResult.HttpError(503,"offline")
        }
        AppUpdateManager.evaluator=AppUpdateManager.Evaluator { _,_,_,_,_,_,_ -> """{"status":"up_to_date"}""" }
        repeat(2){
            val state=AppUpdateManager.checkBlocking(ctx,manual=true) as UpdateCheckState.Ready
            assertTrue(state.decision.fromMirror)
            assertEquals("",prefs.updateEtag)
        }
        assertEquals(listOf(UpdateConfig.MANIFEST_PRIMARY_URL,LinkUpdateRoutes.CNB_FEED).let { it+it },calls.map { it.first })
        assertTrue(calls.all { it.second==null })
    }

    // Opt-in online test. Download only, without invoking the platform installer.
    @Test fun verifyPublishedChannels() {
        val ver=System.getenv("LINK_PROBE_VERSION")
        assumeTrue(!ver.isNullOrBlank())
        for (mode in listOf("GH","CN","file","back")) {
            val cn=mode=="CN" || mode=="back"
            val calls=mutableListOf<String>()
            AppUpdateManager.transport=AppUpdateManager.Transport { url,etag ->
                calls+=url
                if (cn && url==UpdateConfig.MANIFEST_PRIMARY_URL)
                    UpdateHttpClient.FetchResult.HttpError(503,"test outage")
                else UpdateHttpClient.getText(url,etag)
            }
            AppUpdateManager.evaluator=AppUpdateManager.Evaluator { _,_,_,_,_,_,raw ->
                val entry=JSONObject(LinkUpdateFeed.prepare(raw)).getJSONArray("releases").getJSONObject(0)
                assertEquals("v$ver",entry.getString("tag"))
                """{"status":"update_available"}"""
            }
            val ready=AppUpdateManager.checkBlocking(ctx,true) as UpdateCheckState.Ready
            assertEquals(cn,ready.decision.fromMirror)
            assertEquals(if(cn) 2 else 1,calls.size)
            val info=JSONObject(prefs.cachedUpdateManifestJson).getJSONObject("channels")
                .getJSONObject("stable").getJSONObject("android").getJSONArray("assets").getJSONObject(0)
            val urls=LinkUpdateRoutes.apkUrls(asset(ver!!,cn))
            val file=File.createTempFile("probe",".apk",ctx.cacheDir)
            val cancelled=AtomicBoolean()
            try {
                var count=0
                val second=mode=="file" || mode=="back"
                LinkUpdateRoutes.download(urls,cancelled){ url ->
                    count++
                    if(second && count==1){
                        file.writeText("partial")
                        throw IOException("simulated asset outage")
                    }
                    ApkUpdateDownloader.transfer(url,file,info.getLong("size_bytes"),cancelled){}
                }
                assertEquals(if(second) 2 else 1,count)
                assertEquals(info.getLong("size_bytes"),file.length())
                assertTrue(ApkIntegrityVerifier.verifySha256(file,info.getString("sha256")) is ApkIntegrityVerifier.VerifyResult.Ok)
                println("PASS $mode $ver " + file.length() + " " + ApkIntegrityVerifier.computeFileSha256Hex(file))
            } finally { file.delete() }
        }
    }
}
