package cn.tokikey.android.data

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

enum class InstallLaunchStatus {
    LAUNCHED,
    NEEDS_UNKNOWN_SOURCE_PERMISSION,
}

object ApkUpdateInstaller {
    private const val MIN_VALID_APK_BYTES = 1_000_000L

    fun cleanupStaleApks(context: Context) {
        runCatching {
            val dir = File(context.cacheDir, "updates")
            if (dir.exists()) {
                dir.listFiles()?.forEach { it.delete() }
            }
        }
    }

    fun extractExpectedSha256(releaseNotes: String, fileName: String): String? {
        if (releaseNotes.isBlank() || fileName.isBlank()) return null
        val escaped = Regex.escape(fileName)
        val rx = Regex("""(?im)\b([0-9a-f]{64})\s+\*?${escaped}\b""")
        return rx.find(releaseNotes)?.groupValues?.getOrNull(1)?.lowercase()
    }

    suspend fun downloadApk(
        context: Context,
        downloadUrl: String,
        latestVersion: String,
        releaseNotes: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): File {
        require(downloadUrl.startsWith("https://", ignoreCase = true)) { "更新下载链接必须使用 HTTPS" }
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val fileName = "tokikey-android-full-v${latestVersion.removePrefix("v")}.apk"
        val partFile = File(dir, "$fileName.part")
        val finalFile = File(dir, fileName)
        if (partFile.exists()) partFile.delete()

        val conn = openFollowingRedirects(downloadUrl)
        try {
            val total = conn.contentLengthLong.takeIf { it > 0L } ?: -1L
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            val headerBytes = ByteArray(4)
            var headerFilled = 0

            conn.inputStream.use { input ->
                FileOutputStream(partFile).use { out ->
                    val buf = ByteArray(32 * 1024)
                    var lastEmitMs = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        if (n == 0) continue
                        if (headerFilled < 4) {
                            val copyLen = minOf(4 - headerFilled, n)
                            System.arraycopy(buf, 0, headerBytes, headerFilled, copyLen)
                            headerFilled += copyLen
                        }
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        downloaded += n
                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs >= 80L) {
                            lastEmitMs = now
                            onProgress(downloaded, total)
                        }
                    }
                    out.flush()
                }
            }
            onProgress(downloaded, total)

            val isZipMagic = headerFilled == 4 &&
                headerBytes[0] == 0x50.toByte() &&
                headerBytes[1] == 0x4B.toByte() &&
                headerBytes[2] == 0x03.toByte() &&
                headerBytes[3] == 0x04.toByte()
            if (!isZipMagic || downloaded < MIN_VALID_APK_BYTES) {
                partFile.delete()
                error("下载内容不是有效的 APK 安装包（可能镜像站返回了错误页），请尝试切换镜像线路")
            }

            val expectedSha = extractExpectedSha256(releaseNotes, fileName)
            if (expectedSha != null) {
                val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                    partFile.delete()
                    error("APK SHA-256 校验不一致，已拦截安装以防文件损坏或篡改")
                }
            }

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }
            return finalFile
        } finally {
            conn.disconnect()
        }
    }

    fun launchInstaller(activity: Activity, apkFile: File): InstallLaunchStatus {
        require(apkFile.exists() && apkFile.length() >= MIN_VALID_APK_BYTES) { "安装包文件不存在或已清理，请重新下载" }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${activity.packageName}"),
            )
            activity.startActivity(permIntent)
            return InstallLaunchStatus.NEEDS_UNKNOWN_SOURCE_PERMISSION
        }
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", apkFile)
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activity.startActivity(installIntent)
        return InstallLaunchStatus.LAUNCHED
    }

    private fun openFollowingRedirects(startUrl: String): HttpURLConnection {
        var current = startUrl
        repeat(6) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "TokiKey-Android-Updater")
                setRequestProperty("Accept", "application/octet-stream, */*")
            }
            val code = conn.responseCode
            if (code in 200..299) return conn
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) error("下载重定向缺少目标地址 (HTTP $code)")
                current = URL(URL(current), loc).toString()
            } else {
                conn.disconnect()
                error("下载失败 (HTTP $code)")
            }
        }
        error("下载重定向次数过多")
    }
}
