package com.cozyting.app.update

import com.cozyting.app.update.WindowsDownloads.Check
import com.cozyting.app.update.WindowsDownloads.Source
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class WindowsDownloadsTest {
    // Signed Windows record from v1.0.7 embedded in a later Android-only release.
    private val signed = """
        {
          "schema_version": 1,
          "repo": "matrix-matrix/cozyting-link",
          "channels": {
            "stable": {
              "tag": "v9.0.0"
            }
          },
          "windows": {
            "version": "1.0.7",
            "tag": "v1.0.7",
            "arch": "x64",
            "name": "CozyTing-Windows-1.0.7-x64-Setup.exe",
            "download_url": "https://github.com/matrix-matrix/cozyting-link/releases/download/v1.0.7/CozyTing-Windows-1.0.7-x64-Setup.exe",
            "size_bytes": 3199321,
            "sha256": "00c3d28b304e6ee0fbca7346a709eea2788929cd4990f9e69635c12390eedbc6",
            "notes": "在设置的常规页切换跟随系统、简体中文或 English。Link 命名的虚拟声卡随语言显示「小米妙播」或「Mi Play」。点击总音量左侧的喇叭可静音和恢复。Settings → General → Language. Click the speaker by Master to mute or unmute all speakers.",
            "signature": "yFEuKlQKAdEmDVrgKDQcmgpykvwa6A+OIjK4Wg6QSxJJD4Yhjz2Pu+1wT94VjDPRjLYaqh7axw08ZIy3iT2r2Q=="
          }
        }
    """.trimIndent()

    @Test fun verifiesRealWindowsSignatureAndSharesOnlyCanonicalLinks() {
        val release = WindowsDownloads.parse(signed)
        assertEquals("1.0.7", release.version)
        val path = "/download/v1.0.7/CozyTing-Windows-1.0.7-x64-Setup.exe"
        assertEquals("https://github.com/matrix-matrix/cozyting-link/releases$path", Source.GITHUB.url(release))
        assertEquals("https://cnb.cool/matrix-matrix-link/cozyting-link/-/releases$path", Source.CNB.url(release))
    }

    @Test fun rejectsSubstitutionAndMalformedOrUnsignedData() {
        val w = JSONObject(signed).getJSONObject("windows")
        val url = w.getString("download_url")
        for ((key, value) in listOf(
            "download_url" to url.replace("github.com", "github.com.invalid"),
            "download_url" to url.replace("matrix-matrix/", "other/"),
            "download_url" to "$url?token=extra",
            "download_url" to url.replace("/download/", "/redirect/"),
            "arch" to "arm64", "name" to "foreign.exe", "tag" to "v9.0.0",
            "version" to "01.0.7", "version" to "1.0.7-dev", "notes" to "edited",
            "size_bytes" to 3199322, "size_bytes" to "3199321",
            "sha256" to "e".repeat(64), "signature" to "A".repeat(88)
        )) {
            val manifest = JSONObject(signed)
            manifest.getJSONObject("windows").put(key, value)
            assertTrue("Accepted $key", runCatching { WindowsDownloads.parse(manifest.toString()) }.isFailure)
        }
        assertTrue(runCatching { WindowsDownloads.parse(signed.replace("matrix-matrix", "other")) }.isFailure)
    }

    @Test fun prefersCnbButDoesNotDowngradeOnBrokenFilesOrOutdatedMirrors() {
        val release = WindowsDownloads.parse(signed)
        val gh = Check(Source.GITHUB, release, true)
        val cn = Check(Source.CNB, release, true)
        fun choices(vararg checks: Check) = WindowsDownloads.available(checks.toList()).map { it.source }
        assertEquals(listOf(Source.CNB, Source.GITHUB), choices(gh, cn))
        assertEquals(listOf(Source.GITHUB), choices(cn.copy(reachable = false), gh))
        assertEquals(listOf(Source.CNB), choices(cn))
        val newer = gh.copy(release = release.copy(version = "1.0.10"))
        assertEquals(listOf(Source.GITHUB), choices(cn, newer))
        assertTrue(choices(cn, newer.copy(reachable = false)).isEmpty())
        assertTrue(choices(cn, gh.copy(release = release.copy(sha256 = "0".repeat(64)))).isEmpty())
        assertTrue(choices().isEmpty())
    }

    @Test fun headerProbeRequiresCorrectSizeOrFirstByteRangeAndRejectsErrorPages() {
        fun match(type: String?, size: Long = 128, status: Int = 200, range: String? = null, head: Boolean = true) =
            WindowsDownloads.matchesInstaller(status, type, size, range, 128, head)
        assertTrue(match("application/octet-stream"))
        assertTrue(match("application/vnd.microsoft.portable-executable"))
        assertFalse(match("Text/HTML; charset=UTF-8"))
        assertFalse(match("application/xhtml+xml"))
        assertFalse(match(null, size = -1))
        assertFalse(match(null, status = 403))
        assertTrue(match(null, 1, 206, "bytes 0-0/128", false))
        assertFalse(match(null, 1, 206, "bytes 0-0/128"))
        assertFalse(match(null, 1, 206, "bytes 0-0/127", false))
        assertFalse(match("text/html", 1, 206, "bytes 0-0/128", false))
    }

    @Test fun liveWindowsFeedsAndInstallerHeadersWhenRequested() {
        val target = System.getenv("LINK_WINDOWS_PROBE_VERSION")
        assumeTrue(!target.isNullOrBlank())
        for (source in Source.entries) {
            val check = requireNotNull(WindowsDownloads.check(source)) { "Invalid feed: $source" }
            assertEquals(source.name, target, check.release.version)
            assertTrue("Unreachable installer: $source", check.reachable)
        }
    }
}
