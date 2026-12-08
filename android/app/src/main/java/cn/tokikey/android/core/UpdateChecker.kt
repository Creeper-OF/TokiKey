package cn.tokikey.android.core

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

data class AppUpdateInfo(
    val currentVersion: String,
    val latestVersion: String,
    val hasUpdate: Boolean,
    val releaseUrl: String,
    val downloadUrl: String,
    val releaseNotes: String,
    val publishedAt: String,
)

object UpdateChecker {
    const val REPO_SLUG = "Creeper-OF/TokiKey"
    const val RELEASES_PAGE_URL = "https://github.com/$REPO_SLUG/releases"
    private const val LATEST_API_URL = "https://api.github.com/repos/$REPO_SLUG/releases/latest"

    fun checkLatestFromGitHub(
        currentVersion: String,
        assetKeyword: String = "tokikey-android-full",
        apiUrl: String = LATEST_API_URL,
    ): AppUpdateInfo {
        val conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "TokiKey-Android/$currentVersion")
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
            if (code !in 200..299) {
                error("GitHub 返回 HTTP $code")
            }
            return parseReleaseJson(body, currentVersion, assetKeyword)
        } finally {
            conn.disconnect()
        }
    }

    fun parseReleaseJson(
        rawJson: String,
        currentVersion: String,
        assetKeyword: String = "tokikey-android-full",
    ): AppUpdateInfo {
        val obj = JSONObject(rawJson)
        val tag = obj.optString("tag_name", "").trim()
        val latest = tag.removePrefix("v").removePrefix("V")
        val htmlUrl = obj.optString("html_url", RELEASES_PAGE_URL).ifBlank { RELEASES_PAGE_URL }
        val notes = obj.optString("body", "").trim()
        val publishedAt = obj.optString("published_at", "").trim()

        var downloadUrl = htmlUrl
        val assets = obj.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val name = a.optString("name", "")
                val dl = a.optString("browser_download_url", "")
                if (name.contains(assetKeyword, ignoreCase = true) && dl.isNotBlank()) {
                    downloadUrl = dl
                    break
                }
            }
        }
        return AppUpdateInfo(
            currentVersion = normalizeVersion(currentVersion),
            latestVersion = latest,
            hasUpdate = isNewerVersion(latest, currentVersion),
            releaseUrl = htmlUrl,
            downloadUrl = downloadUrl,
            releaseNotes = notes,
            publishedAt = publishedAt,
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
