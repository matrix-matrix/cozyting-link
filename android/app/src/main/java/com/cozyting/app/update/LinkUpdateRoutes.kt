package com.cozyting.app.update

import java.io.IOException
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean

/** Only replace the transport for a validated, canonical Link release path. */
internal object LinkUpdateRoutes {
    const val CNB_RELEASES = "https://cnb.cool/matrix-matrix-link/cozyting-link/-/releases"
    const val CNB_FEED = "$CNB_RELEASES/latest/download/update.json"
    private const val GITHUB = UpdateConfig.PUBLIC_RELEASES_WEB_URL
    private val tag = Regex("""v(\d+\.\d+\.\d+(?:-[A-Za-z0-9.-]+)?)""")
    private val githubHosts = setOf("github.com", "api.github.com", "raw.githubusercontent.com",
        "objects.githubusercontent.com", "release-assets.githubusercontent.com")
    private val mirrorHosts = setOf("cnb.cool", "asset.cnb.cool")

    fun allowed(origin: String, url: String): Boolean = runCatching {
        val uri = URI(url)
        val hosts = if (origin.startsWith("$CNB_RELEASES/")) mirrorHosts else githubHosts
        uri.scheme.equals("https", true) && uri.userInfo == null && uri.port in listOf(-1, 443) &&
            uri.host?.lowercase() in hosts
    }.getOrDefault(false)

    fun apkUrls(decision: UpdateDecision): List<String> {
        val version = tag.matchEntire(decision.latestTag)?.groupValues?.get(1) ?: return emptyList()
        val name = "CozyTing-Link-Android-$version-arm64-v8a.apk"
        val path = "/download/v$version/$name"
        if (decision.assetName != name || decision.downloadUrl != GITHUB + path) return emptyList()
        val pair = listOf(GITHUB + path, CNB_RELEASES + path)
        return if (decision.fromMirror) pair.asReversed() else pair
    }

    /** Only transport errors retry. A user cancellation or failed verification must stop here. */
    fun <T> download(urls: List<String>, cancelled: AtomicBoolean, fetch: (String) -> T): T {
        require(urls.size == 2)
        if (cancelled.get()) throw IOException("cancelled")
        return try {
            fetch(urls.first())
        } catch (e: IOException) {
            if (cancelled.get()) throw e
            fetch(urls.last())
        }
    }
}
