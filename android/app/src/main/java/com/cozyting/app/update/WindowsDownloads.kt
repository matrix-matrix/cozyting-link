package com.cozyting.app.update

import java.math.BigInteger
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import org.json.JSONObject

/** Matches WindowsRelease.ParseSigned. Never infer a PC version from the Android release tag. */
internal object WindowsDownloads {
    private const val KEY = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEKzreU4oEAKk+FH++7HNgURM3mmsjFTxrl8N+fbA8MO7ZjPK/qExLbGM/NcYcB6WcK+pqv5JjofxBH8VUwXdyig=="
    private const val REPO = UpdateConfig.PUBLIC_RELEASE_REPO

    enum class Source(val feed: String, private val root: String) {
        CNB(LinkUpdateRoutes.CNB_FEED, LinkUpdateRoutes.CNB_RELEASES),
        GITHUB(UpdateConfig.MANIFEST_PRIMARY_URL, UpdateConfig.PUBLIC_RELEASES_WEB_URL);

        fun url(release: Release) = root + release.path
    }

    data class Release(val version: String, val bytes: Long, val sha256: String) {
        val name = "CozyTing-Windows-$version-x64-Setup.exe"
        val path = "/download/v$version/$name"
        val parts = version.split('.').map(String::toInt)
    }

    data class Check(val source: Source, val release: Release, val reachable: Boolean)

    fun parse(text: String): Release {
        val root = JSONObject(text)
        require(root.get("schema_version") == 1 && root.get("repo") == REPO)
        val w = root.getJSONObject("windows")
        val version = w.get("version") as String
        val bytes = w.get("size_bytes")
        require(bytes is Long || bytes is Int)
        val release = Release(version, (bytes as Number).toLong(), w.get("sha256") as String)
        val tag = "v$version"
        val url = Source.GITHUB.url(release)
        val notes = w.get("notes") as String
        val signature = w.get("signature") as String
        require(release.parts.size == 3 && release.parts.all { it >= 0 } && release.parts.joinToString(".") == version)
        require(release.bytes in 1..128L * 1024 * 1024 && release.sha256.matches(Regex("[a-f0-9]{64}")))
        require(w.get("arch") == "x64" && w.get("tag") == tag && w.get("name") == release.name)
        require(w.get("download_url") == url && notes.length <= 1000 && signature.length == 88)
        val payload = listOf("CozyTing.Windows.x64/1", REPO, tag, version, release.name,
            url, release.bytes.toString(), release.sha256, notes).joinToString("\n")
        val decoder = Base64.getDecoder()
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(decoder.decode(KEY))))
        verifier.update(payload.toByteArray(Charsets.UTF_8))
        require(verifier.verify(derSignature(decoder.decode(signature))))
        return release
    }

    // .NET publishes P1363 r || s. Android's EC provider consumes DER INTEGERs.
    private fun derSignature(raw: ByteArray): ByteArray {
        require(raw.size == 64)
        fun integer(offset: Int): ByteArray {
            val bytes = BigInteger(1, raw.copyOfRange(offset, offset + 32)).toByteArray()
            return byteArrayOf(2, bytes.size.toByte()) + bytes
        }
        val pair = integer(0) + integer(32)
        return byteArrayOf(0x30, pair.size.toByte()) + pair
    }

    /** Never silently select a stale mirror when a newer authenticated release is known. */
    fun available(checks: List<Check>): List<Check> {
        val latest = checks.maxWithOrNull(compareBy({ it.release.parts[0] }, { it.release.parts[1] },
            { it.release.parts[2] }))?.release ?: return emptyList()
        if (checks.any { it.release.version == latest.version && it.release != latest }) return emptyList()
        return checks.filter { it.release == latest && it.reachable }.sortedBy { it.source.ordinal }
    }

    /** Only public metadata and headers. Never persist redirects or share a signed CDN URL. */
    fun check(source: Source): Check? {
        val release = try {
            val result = UpdateHttpClient.getText(source.feed, timeoutMs = 4500)
            parse((result as? UpdateHttpClient.FetchResult.Ok)?.body ?: return null)
        } catch (_: Exception) {
            return null
        }
        if (Thread.currentThread().isInterrupted) return null
        val url = source.url(release)
        val ok = try {
            probe(url, release.bytes, head = true) ||
                (!Thread.currentThread().isInterrupted && probe(url, release.bytes, head = false))
        } catch (_: Exception) {
            false
        }
        return Check(source, release, ok)
    }

    private fun probe(url: String, bytes: Long, head: Boolean): Boolean {
        val conn = UpdateHttpClient.openHttpsWithRedirects(url, readTimeoutMs = 4000,
            probe = if (head) UpdateHttpClient.Probe.HEAD else UpdateHttpClient.Probe.FIRST_BYTE)
        return try {
            matchesInstaller(conn.responseCode, conn.contentType, conn.contentLengthLong,
                conn.getHeaderField("Content-Range"), bytes, head)
        } finally {
            conn.disconnect()
        }
    }

    internal fun matchesInstaller(status: Int, type: String?, size: Long, range: String?,
        expectedBytes: Long, head: Boolean): Boolean {
        val mime = type?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        if (mime.startsWith("text/") || mime == "application/xhtml+xml" || mime == "application/json") return false
        return when (status) {
            200 -> size == expectedBytes
            206 -> !head && size in listOf(-1L, 1L) && range == "bytes 0-0/$expectedBytes"
            else -> false
        }
    }
}
