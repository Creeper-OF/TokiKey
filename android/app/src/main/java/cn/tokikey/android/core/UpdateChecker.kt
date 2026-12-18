package cn.tokikey.android.core

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

enum class UpdateChannel(
    val id: String,
    val label: String,
    val shortLabel: String,
    val mirrorPrefix: String,
) {
    DIRECT("direct", "直连 GitHub", "直连", ""),
    MIRROR_1("mirror1", "镜像站 1 (gh-proxy.com)", "镜像站 1", "https://gh-proxy.com/"),
    MIRROR_2("mirror2", "镜像站 2 (hk.gh-proxy.com)", "镜像站 2", "https://hk.gh-proxy.com/"),
    ;

    val isMirror: Boolean get() = mirrorPrefix.isNotEmpty()

    companion object {
        fun fromId(id: String?): UpdateChannel =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: DIRECT
    }
}

data class AppUpdateInfo(
    val currentVersion: String,
    val latestVersion: String,
    val hasUpdate: Boolean,
    val releaseUrl: String,
    val downloadUrl: String,
    val releaseNotes: String,
    val publishedAt: String,
    val channel: UpdateChannel = UpdateChannel.DIRECT,
)

object UpdateChecker {
    const val REPO_SLUG = "Creeper-OF/TokiKey"
    const val RELEASES_PAGE_URL = "https://github.com/$REPO_SLUG/releases"
    private const val LATEST_API_URL = "https://api.github.com/repos/$REPO_SLUG/releases/latest"
    private const val RELEASES_ATOM_URL = "https://github.com/$REPO_SLUG/releases.atom"

    fun checkLatestFromGitHub(
        currentVersion: String,
        assetKeyword: String = "tokikey-android-full",
        channel: UpdateChannel = UpdateChannel.DIRECT,
        apiUrl: String = LATEST_API_URL,
    ): AppUpdateInfo {
        val targetApi = applyMirror(channel, apiUrl)
        val jsonRes = runCatching {
            val body = httpGetText(targetApi, "application/vnd.github+json", currentVersion)
            parseReleaseJson(body, currentVersion, assetKeyword, channel)
        }
        if (jsonRes.isSuccess) return jsonRes.getOrThrow()

        // Mirror fallback: some GitHub mirrors proxy github.com/releases.atom more reliably than api.github.com
        if (channel.isMirror) {
            val atomRes = runCatching {
                val atomUrl = applyMirror(channel, RELEASES_ATOM_URL)
                val xml = httpGetText(atomUrl, "application/atom+xml, application/xml, */*", currentVersion)
                parseReleasesAtom(xml, currentVersion, assetKeyword, channel)
            }
            if (atomRes.isSuccess) return atomRes.getOrThrow()
        }
        throw jsonRes.exceptionOrNull() ?: IllegalStateException("检查更新失败")
    }

    fun applyMirror(channel: UpdateChannel, rawUrl: String): String {
        val clean = rawUrl.trim()
        if (!channel.isMirror || clean.isEmpty()) return clean
        val prefix = channel.mirrorPrefix.trimEnd('/') + "/"
        return if (clean.startsWith(prefix, ignoreCase = true)) clean else prefix + clean
    }

    private fun httpGetText(urlStr: String, accept: String, currentVersion: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
            instanceFollowRedirects = true
            setRequestProperty("Accept", accept)
            setRequestProperty("User-Agent", "TokiKey-Android/$currentVersion")
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
            if (code !in 200..299) {
                error("服务器返回 HTTP $code")
            }
            return body
        } finally {
            conn.disconnect()
        }
    }

    fun parseReleaseJson(
        rawJson: String,
        currentVersion: String,
        assetKeyword: String = "tokikey-android-full",
        channel: UpdateChannel = UpdateChannel.DIRECT,
    ): AppUpdateInfo {
        val obj = JSONObject(rawJson)
        val tag = obj.optString("tag_name", "").trim()
        val latest = tag.removePrefix("v").removePrefix("V")
        val htmlUrl = obj.optString("html_url", RELEASES_PAGE_URL).ifBlank { RELEASES_PAGE_URL }
        val notes = obj.optString("body", "").trim()
        val publishedAt = obj.optString("published_at", "").trim()

        var rawDownloadUrl = htmlUrl
        val assets = obj.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val name = a.optString("name", "")
                val dl = a.optString("browser_download_url", "")
                if (name.contains(assetKeyword, ignoreCase = true) && dl.isNotBlank()) {
                    rawDownloadUrl = dl
                    break
                }
            }
        }
        return AppUpdateInfo(
            currentVersion = normalizeVersion(currentVersion),
            latestVersion = latest,
            hasUpdate = isNewerVersion(latest, currentVersion),
            releaseUrl = htmlUrl,
            downloadUrl = applyMirror(channel, rawDownloadUrl),
            releaseNotes = notes,
            publishedAt = publishedAt,
            channel = channel,
        )
    }

    fun parseReleasesAtom(
        rawXml: String,
        currentVersion: String,
        assetKeyword: String = "tokikey-android-full",
        channel: UpdateChannel = UpdateChannel.DIRECT,
    ): AppUpdateInfo {
        val entry = Regex("<entry>[\\s\\S]*?</entry>").find(rawXml)?.value
            ?: error("镜像站未返回有效的 Release 列表")
        val href = Regex("""<link[^>]*href="([^"]+/releases/tag/([^"]+))"""").find(entry)
            ?: error("镜像站响应中未找到版本标签")
        val htmlUrl = href.groupValues[1].trim()
        val tag = href.groupValues[2].trim()
        val latest = normalizeVersion(tag)
        val updated = Regex("<updated>([^<]+)</updated>").find(entry)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val title = Regex("<title>([^<]+)</title>").find(entry)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val rawApkUrl = "https://github.com/$REPO_SLUG/releases/download/$tag/$assetKeyword-$tag.apk"
        return AppUpdateInfo(
            currentVersion = normalizeVersion(currentVersion),
            latestVersion = latest,
            hasUpdate = isNewerVersion(latest, currentVersion),
            releaseUrl = htmlUrl,
            downloadUrl = applyMirror(channel, rawApkUrl),
            releaseNotes = title,
            publishedAt = updated,
            channel = channel,
        )
    }

    fun normalizeVersion(v: String): String =
        v.trim().removePrefix("v").removePrefix("V").substringBefore("-")

    fun isNewerVersion(candidate: String, current: String): Boolean {
        val a = parseVersionParts(candidate)
        val b = parseVersionParts(current)
        if (a.isEmpty() || b.isEmpty()) return false
        val len = maxOf(a.size, b.size)
        for (i in 0 until len) {
            val av = a.getOrElse(i) { 0 }
            val bv = b.getOrElse(i) { 0 }
            if (av != bv) return av > bv
        }
        return false
    }

    private fun parseVersionParts(v: String): List<Int> =
        normalizeVersion(v)
            .split(".")
            .mapNotNull { part -> part.takeWhile { it.isDigit() }.toIntOrNull() }
}
