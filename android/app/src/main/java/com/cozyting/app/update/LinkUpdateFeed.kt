package com.cozyting.app.update

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** Convert only Link releases from the Link repository to the native update schema.
 * Older published manifests used the upstream version plus build metadata.
 * The tag identifies the release across both feed formats. */
internal object LinkUpdateFeed {
    private val tagPattern = Regex("""(?:link-)?v([0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z.-]+)?)""")
    private val apkPattern = Regex("""CozyTing-Link-Android-[0-9A-Za-z.+-]+-arm64-v8a\.apk""")
    private val checksum = Regex("[0-9a-fA-F]{64}")
    private const val releases = UpdateConfig.PUBLIC_RELEASES_WEB_URL

    fun prepare(raw: String): String {
        val items = JSONArray()
        fun add(entry: JSONObject?, github: Boolean) {
            if (entry == null || entry.optBoolean("draft")) return
            val tag = entry.optString(if (github) "tag_name" else "tag")
            val version = tagPattern.matchEntire(tag)?.groupValues?.get(1) ?: return
            val url = entry.optString(if (github) "html_url" else "release_url")
            if (url != "$releases/tag/$tag") return
            val assets = if (github) entry.optJSONArray("assets") else entry.optJSONObject("android")?.optJSONArray("assets")
            // Windows-only releases can bundle an older Android installer.
            // Do not promote a mismatched or absent APK to the Windows version.
            val expected = "CozyTing-Link-Android-$version-arm64-v8a.apk"
            val canonical = tag.startsWith("v")
            val apks = JSONArray()
            if (assets != null) for (i in 0 until assets.length()) {
                val file = assets.optJSONObject(i) ?: continue
                val name = file.optString("name")
                if (!apkPattern.matches(name) || name.contains("-debug", true) || name.contains("-unsigned", true)) continue
                if (canonical && name != expected) continue
                val download = file.optString(if (github) "browser_download_url" else "download_url")
                if (download != "$releases/download/$tag/$name") continue
                val sum = if (github) file.optString("digest").removePrefix("sha256:") else file.optString("sha256")
                if (!checksum.matches(sum) || (!github && !file.optBoolean("signed", false))) continue
                apks.put(JSONObject().put("abi", "arm64-v8a").put("name", name).put("download_url", download)
                    .put("sha256", sum).put("signed", true)
                    .put("size_bytes", file.optLong(if (github) "size" else "size_bytes", 0)))
            }
            // A standard tag is shared across platforms. Only offer a verified
            // Android build of the same version from the configured repository.
            if (canonical && apks.length() == 0) return
            val minimum = entry.optJSONObject("android")?.optInt("min_sdk", 29) ?: 29
            items.put(JSONObject().put("tag",tag).put("version",version).put("release_url",url)
                .put("notes",entry.optString(if (github) "body" else "notes"))
                .put("prerelease",entry.optBoolean("prerelease") || '-' in version)
                .put("published_at",entry.optString("published_at"))
                .put("android",JSONObject().put("assets",apks).put("min_sdk",minimum)))
        }
        when (val data = JSONTokener(raw).nextValue()) {
            is JSONArray -> for (i in 0 until data.length()) add(data.optJSONObject(i), true)
            is JSONObject -> {
                require(data.optString("repo") == UpdateConfig.PUBLIC_RELEASE_REPO)
                val channels = data.optJSONObject("channels")
                add(channels?.optJSONObject("stable"), false)
                add(channels?.optJSONObject("prerelease"), false)
                data.optJSONArray("releases")?.let { history ->
                    for (i in 0 until history.length()) add(history.optJSONObject(i), false)
                }
            }
        }
        require(items.length() > 0) { "Invalid Link release feed" }
        return JSONObject().put("schema_version", 1).put("releases",items).toString()
    }
}
