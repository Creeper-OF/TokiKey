package cn.tokikey.android.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean

data class SyncConfig(
    val serverUrl: String = "",
    val spaceId: String = "personal",
    val authMode: String = "token", // "token" | "account"
    val syncToken: String = "",
    val authUsername: String = "",
    val authPassword: String = "",
    val mode: String = "e2ee", // "e2ee" | "plain"
    val syncPassphrase: String = "",
    val autoSyncSilent: Boolean = false,
    val lastServerRev: Long = 0L,
    val lastSyncMs: Long = 0L,
    val syncSaltB64: String = "",
    val deviceName: String = "Android",
    val syncedFingerprints: Map<String, String> = emptyMap(),
)

data class RemoteUpdateStatus(
    val configured: Boolean,
    val hasUpdate: Boolean,
    val remoteRev: Long,
    val localRev: Long,
    val clockSkewMs: Long,
)

data class SyncOutcome(
    val mergedItems: List<TokenItem>,
    val updatedConfig: SyncConfig,
    val accepted: Int,
    val pulled: Int,
    val deduped: Int = 0,
    val skippedNoop: Boolean = false,
    val latestRev: Long,
    val clockSkewMs: Long,
    val summary: String = "",
)

object SyncClient {
    private val inFlight = AtomicBoolean(false)
    fun parsePairUri(raw: String): SyncConfig? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("tokikey-sync://", ignoreCase = true)) return null
        return runCatching {
            val uri = URI(trimmed)
            val params = LinkedHashMap<String, String>()
            for (pair in (uri.rawQuery ?: "").split('&')) {
                val idx = pair.indexOf('=')
                if (idx > 0) {
                    val k = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8.name()).lowercase()
                    val v = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8.name())
                    params[k] = v
                }
            }
            SyncConfig(
                serverUrl = params["server"] ?: "",
                spaceId = params["space"]?.ifBlank { "personal" } ?: "personal",
                authMode = if (params["auth"] == "account") "account" else "token",
                syncToken = params["token"] ?: "",
                authUsername = params["user"] ?: "",
            )
        }.getOrNull()
    }

    private fun buildAuthHeader(cfg: SyncConfig): String {
        return if (cfg.authMode == "account") {
            require(cfg.authUsername.isNotBlank() && cfg.authPassword.isNotEmpty()) {
                "账号密码模式下请填写同步账号和密码"
            }
            val raw = "${cfg.authUsername.trim()}:${cfg.authPassword}".toByteArray(StandardCharsets.UTF_8)
            "Basic ${Base64.getEncoder().encodeToString(raw)}"
        } else {
            require(cfg.syncToken.isNotBlank()) { "未配置同步访问密钥 (Sync Token)" }
            "Bearer ${cfg.syncToken.trim()}"
        }
    }

    fun checkTimeSkewMs(serverUrl: String): Long {
        val base = serverUrl.trim().trimEnd('/')
        require(base.isNotEmpty()) { "请先填写自建同步服务端地址" }
        val conn = (URL("$base/api/v1/time").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
        }
        try {
            val code = conn.responseCode
            val text = readStream(if (code in 200..299) conn.inputStream else conn.errorStream)
            require(code in 200..299) { "服务端响应 HTTP $code: $text" }
            val unixMs = JSONObject(text).getLong("unix_ms")
            return unixMs - System.currentTimeMillis()
        } finally {
            conn.disconnect()
        }
    }

    fun checkRemoteUpdate(cfg: SyncConfig): RemoteUpdateStatus {
        val base = cfg.serverUrl.trim().trimEnd('/')
        if (base.isEmpty() || cfg.spaceId.isBlank()) {
            return RemoteUpdateStatus(false, false, 0L, cfg.lastServerRev, 0L)
        }
        val auth = buildAuthHeader(cfg)
        val conn = (URL("$base/api/v1/spaces/${cfg.spaceId.trim()}/status").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 6000
            readTimeout = 6000
            setRequestProperty("Authorization", auth)
        }
        try {
            val code = conn.responseCode
            val text = readStream(if (code in 200..299) conn.inputStream else conn.errorStream)
            require(code in 200..299) { "检查更新失败 HTTP $code" }
            val o = JSONObject(text)
            val remoteRev = o.optLong("latest_rev", 0L)
            val serverMs = o.optLong("server_ms", System.currentTimeMillis())
            return RemoteUpdateStatus(
                configured = true,
                hasUpdate = remoteRev > cfg.lastServerRev,
                remoteRev = remoteRev,
                localRev = cfg.lastServerRev,
                clockSkewMs = serverMs - System.currentTimeMillis(),
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun postSync(base: String, space: String, auth: String, reqBody: String): JSONObject {
        val conn = (URL("$base/api/v1/spaces/$space/sync").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 10000
            readTimeout = 12000
            setRequestProperty("Authorization", auth)
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        try {
            OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { it.write(reqBody) }
            val code = conn.responseCode
            val text = readStream(if (code in 200..299) conn.inputStream else conn.errorStream)
            require(code in 200..299) { "同步失败 HTTP $code: $text" }
            return JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }

    private fun getItemsSince(base: String, space: String, sinceRev: Long, auth: String): JSONObject {
        val conn = (URL("$base/api/v1/spaces/$space/items?since=$sinceRev").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = 12000
            setRequestProperty("Authorization", auth)
        }
        try {
            val code = conn.responseCode
            val text = readStream(if (code in 200..299) conn.inputStream else conn.errorStream)
            require(code in 200..299) { "拉取云端变更失败 HTTP $code: $text" }
            return JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }

    fun runSync(cfg: SyncConfig, localItems: List<TokenItem>, passphrase: String?): SyncOutcome {
        require(inFlight.compareAndSet(false, true)) { "已有同步任务正在进行中，请稍候" }
        try {
            val base = cfg.serverUrl.trim().trimEnd('/')
            val space = cfg.spaceId.trim()
            require(base.isNotEmpty()) { "未配置服务端地址" }
            require(space.isNotEmpty()) { "未配置同步空间 ID" }
            val auth = buildAuthHeader(cfg)

            val (cleanedLocal, preDedup) = MergeEngine.dedupItems(localItems)
            val dirty = cleanedLocal.filter {
                cfg.syncedFingerprints[it.id] != MergeEngine.itemStateFingerprint(it)
            }

            // Fast path: zero local changes -> lightweight /status check first (zero upload/download!)
            if (dirty.isEmpty()) {
                val st = checkRemoteUpdate(cfg)
                if (!st.hasUpdate) {
                    val now = System.currentTimeMillis()
                    return SyncOutcome(
                        mergedItems = cleanedLocal,
                        updatedConfig = cfg.copy(lastSyncMs = now),
                        accepted = 0,
                        pulled = 0,
                        deduped = preDedup.size,
                        skippedNoop = true,
                        latestRev = st.remoteRev,
                        clockSkewMs = st.clockSkewMs,
                        summary = "本地与云端内容一致，跳过上下行",
                    )
                }
            }

            val effPass = passphrase?.takeIf { it.isNotEmpty() } ?: cfg.syncPassphrase.takeIf { it.isNotEmpty() }
            val useE2ee = cfg.mode != "plain"
            var saltB64 = cfg.syncSaltB64
            var kdf: KdfParams? = null
            var key: ByteArray? = null
            if (useE2ee) {
                require(!effPass.isNullOrEmpty()) { "端到端加密同步需要输入同步口令" }
                val baseKdf = VaultCrypto.defaultKdfParams()
                val effectiveKdf = if (saltB64.isNotEmpty()) baseKdf.copy(saltB64 = saltB64) else baseKdf
                saltB64 = effectiveKdf.saltB64
                kdf = effectiveKdf
                key = VaultCrypto.deriveKey(effPass, effectiveKdf)
            }

            var totalAccepted = 0
            var pushSummary = ""
            val resp = if (dirty.isEmpty()) {
                getItemsSince(base, space, cfg.lastServerRev, auth)
            } else {
                pushSummary = SyncDeltaHelper.summarizeDirty(dirty, cfg.syncedFingerprints, useE2ee)
                val reqBody = JSONObject().apply {
                    put("since_rev", cfg.lastServerRev)
                    put("device_name", cfg.deviceName.ifBlank { "Android" })
                    put("change_summary", pushSummary)
                    put("items", SyncDeltaHelper.sealBatch(dirty, kdf, key))
                }.toString()
                postSync(base, space, auth, reqBody).also { totalAccepted = it.optInt("accepted", 0) }
            }

            val arr = resp.optJSONArray("items") ?: JSONArray()
            val remote = mutableListOf<TokenItem>()
            for (i in 0 until arr.length()) {
                remote += VaultCrypto.openSyncItem(SyncEnvelope.fromJson(arr.getJSONObject(i)), effPass)
            }

            var latestRev = resp.optLong("latest_rev", cfg.lastServerRev)
            var serverMs = resp.optLong("server_ms", System.currentTimeMillis())

            val (merged, postDedup) = MergeEngine.mergeAndDedup(cleanedLocal, remote)
            val totalDeduped = preDedup.size + postDedup.size

            // Push deterministic dedup tombstones once if cross-device dedup occurred
            if (postDedup.isNotEmpty()) {
                val beforeFps = SyncDeltaHelper.computeFingerprints(cleanedLocal)
                val tombstones = merged.filter {
                    it.deleted && beforeFps[it.id] != MergeEngine.itemStateFingerprint(it)
                }
                if (tombstones.isNotEmpty()) {
                    val req2 = JSONObject().apply {
                        put("since_rev", latestRev)
                        put("device_name", cfg.deviceName.ifBlank { "Android" })
                        put("change_summary", "自动去重合并 ${tombstones.size} 条重复令牌")
                        put("items", SyncDeltaHelper.sealBatch(tombstones, kdf, key))
                    }.toString()
                    runCatching { postSync(base, space, auth, req2) }.onSuccess { r2 ->
                        totalAccepted += r2.optInt("accepted", 0)
                        latestRev = r2.optLong("latest_rev", latestRev)
                        serverMs = r2.optLong("server_ms", serverMs)
                    }
                }
            }

            val summary = SyncDeltaHelper.buildLocalDiffSummary(
                pushSummary, totalAccepted, cleanedLocal, remote, totalDeduped
            )
            val now = System.currentTimeMillis()
            return SyncOutcome(
                mergedItems = merged,
                updatedConfig = cfg.copy(
                    lastServerRev = latestRev,
                    lastSyncMs = now,
                    syncSaltB64 = saltB64,
                    syncedFingerprints = SyncDeltaHelper.computeFingerprints(merged),
                ),
                accepted = totalAccepted,
                pulled = remote.size,
                deduped = totalDeduped,
                skippedNoop = false,
                latestRev = latestRev,
                clockSkewMs = serverMs - now,
                summary = summary,
            )
        } finally {
            inFlight.set(false)
        }
    }

    private fun readStream(stream: java.io.InputStream?): String {
        if (stream == null) return ""
        return BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { it.readText() }
    }
}
