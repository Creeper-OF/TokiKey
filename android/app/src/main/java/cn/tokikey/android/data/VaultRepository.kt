package cn.tokikey.android.data

import android.content.Context
import android.os.Build
import cn.tokikey.android.core.MergeEngine
import cn.tokikey.android.core.SyncConfig
import cn.tokikey.android.core.SyncDeltaHelper
import cn.tokikey.android.core.TokenItem
import cn.tokikey.android.core.VaultCrypto
import cn.tokikey.android.core.VaultFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class ChangeLogEntry(
    val id: String,
    val timeMs: Long,
    val device: String,
    val action: String,
    val detail: String,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("time_ms", timeMs)
        put("device", device)
        put("action", action)
        put("detail", detail)
    }

    companion object {
        fun fromJson(o: JSONObject): ChangeLogEntry = ChangeLogEntry(
            id = o.optString("id", ""),
            timeMs = o.optLong("time_ms", 0L),
            device = o.optString("device", "Android"),
            action = o.optString("action", ""),
            detail = o.optString("detail", ""),
        )
    }
}

private fun defaultAndroidDeviceName(): String {
    val model = Build.MODEL?.trim().orEmpty()
    return if (model.isNotEmpty()) "Android-$model" else "Android"
}

data class AndroidSettings(
    val colorMode: String = "system", // "system" | "dark" | "light"
    val accentHex: String = "#4A9EFF",
    val columns: Int = 1, // 1..5 (1..3 on phone, up to 5 on tablet)
    val displayMode: String = "avatar_name_code", // "avatar_code" | "avatar_name_code"
    val hasWallpaper: Boolean = false,
    val wallpaperOpacity: Float = 0.35f,
    val wallpaperClarity: Float = 0.85f,
    val flagSecure: Boolean = true,
    val biometricLock: Boolean = false,
    val showNextCode: Boolean = true,
    val updateChannel: String = "direct", // "direct" | "mirror1" | "mirror2"
    val sync: SyncConfig = SyncConfig(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("color_mode", colorMode)
        put("accent_hex", accentHex)
        put("columns", columns)
        put("display_mode", displayMode)
        put("has_wallpaper", hasWallpaper)
        put("wallpaper_opacity", wallpaperOpacity.toDouble())
        put("wallpaper_clarity", wallpaperClarity.toDouble())
        put("flag_secure", flagSecure)
        put("biometric_lock", biometricLock)
        put("show_next_code", showNextCode)
        put("update_channel", updateChannel)
        put("sync", JSONObject().apply {
            put("server_url", sync.serverUrl)
            put("space_id", sync.spaceId)
            put("auth_mode", sync.authMode)
            put("sync_token", sync.syncToken)
            put("auth_username", sync.authUsername)
            put("auth_password", sync.authPassword)
            put("mode", sync.mode)
            put("sync_passphrase", sync.syncPassphrase)
            put("auto_sync_silent", sync.autoSyncSilent)
            put("last_server_rev", sync.lastServerRev)
            put("last_sync_ms", sync.lastSyncMs)
            put("sync_salt_b64", sync.syncSaltB64)
            put("device_name", sync.deviceName)
            put("synced_fingerprints", SyncDeltaHelper.fingerprintsToJson(sync.syncedFingerprints))
        })
    }

    companion object {
        fun fromJson(o: JSONObject): AndroidSettings {
            val s = o.optJSONObject("sync")
            return AndroidSettings(
                colorMode = o.optString("color_mode", "system"),
                accentHex = o.optString("accent_hex", "#4A9EFF"),
                columns = o.optInt("columns", 1).coerceIn(1, 5),
                displayMode = o.optString("display_mode", "avatar_name_code"),
                hasWallpaper = o.optBoolean("has_wallpaper", false),
                wallpaperOpacity = o.optDouble("wallpaper_opacity", 0.35).toFloat().coerceIn(0.05f, 1f),
                wallpaperClarity = o.optDouble("wallpaper_clarity", 0.85).toFloat().coerceIn(0f, 1f),
                flagSecure = o.optBoolean("flag_secure", true),
                biometricLock = o.optBoolean("biometric_lock", false),
                showNextCode = o.optBoolean("show_next_code", true),
                updateChannel = o.optString("update_channel", "direct"),
                sync = if (s != null) SyncConfig(
                    serverUrl = s.optString("server_url", ""),
                    spaceId = s.optString("space_id", "personal"),
                    authMode = s.optString("auth_mode", "token"),
                    syncToken = s.optString("sync_token", ""),
                    authUsername = s.optString("auth_username", ""),
                    authPassword = s.optString("auth_password", ""),
                    mode = s.optString("mode", "e2ee"),
                    syncPassphrase = s.optString("sync_passphrase", ""),
                    autoSyncSilent = s.optBoolean("auto_sync_silent", false),
                    lastServerRev = s.optLong("last_server_rev", 0L),
                    lastSyncMs = s.optLong("last_sync_ms", 0L),
                    syncSaltB64 = s.optString("sync_salt_b64", ""),
                    deviceName = s.optString("device_name", "").ifBlank { defaultAndroidDeviceName() },
                    syncedFingerprints = SyncDeltaHelper.fingerprintsFromJson(s.optJSONObject("synced_fingerprints")),
                ) else SyncConfig(deviceName = defaultAndroidDeviceName()),
            )
        }
    }
}

class VaultRepository(context: Context) {
    private val dir: File = context.filesDir
    private val vaultFile = File(dir, "vault.tokivault")
    private val settingsFile = File(dir, "settings.json")
    private val changeLogsFile = File(dir, "change-logs.json")
    val wallpaperFile = File(dir, "wallpaper.jpg")

    var encryptedOnDisk: Boolean = false
        private set
    var unlocked: Boolean = true
        private set
    private var passphrase: String? = null
    var items: List<TokenItem> = emptyList()
        private set
    var settings: AndroidSettings = AndroidSettings(sync = SyncConfig(deviceName = defaultAndroidDeviceName()))
        private set
    var changeLogs: List<ChangeLogEntry> = emptyList()
        private set

    init {
        loadInitial()
    }

    private fun loadInitial() {
        if (settingsFile.exists()) {
            runCatching { settings = AndroidSettings.fromJson(JSONObject(settingsFile.readText())) }
        }
        if (changeLogsFile.exists()) {
            runCatching {
                val arr = JSONArray(changeLogsFile.readText())
                val out = mutableListOf<ChangeLogEntry>()
                for (i in 0 until arr.length()) out += ChangeLogEntry.fromJson(arr.getJSONObject(i))
                changeLogs = out
            }
        }
        if (vaultFile.exists()) {
            runCatching {
                val vf = VaultFile.fromJsonString(vaultFile.readText())
                if (vf.encryption == VaultCrypto.ENC_ARGON2_AESGCM) {
                    encryptedOnDisk = true
                    unlocked = false
                } else {
                    encryptedOnDisk = false
                    unlocked = true
                    items = VaultCrypto.openVault(vf, null)
                }
            }
        }
    }

    fun unlock(pass: String) {
        val vf = VaultFile.fromJsonString(vaultFile.readText())
        items = VaultCrypto.openVault(vf, pass)
        passphrase = pass
        unlocked = true
    }

    fun lock() {
        if (!encryptedOnDisk) return
        items = emptyList()
        passphrase = null
        unlocked = false
    }

    fun currentPassphrase(): String? = passphrase

    fun updateSettings(next: AndroidSettings) {
        settings = next
        atomicWrite(settingsFile, next.toJson().toString(2))
    }

    fun saveItems(nextItems: List<TokenItem>) {
        require(unlocked) { "保险库已锁定" }
        items = nextItems
        persistVault()
    }

    fun recordChange(action: String, detail: String, device: String = settings.sync.deviceName) {
        val next = (changeLogs + ChangeLogEntry(
            id = UUID.randomUUID().toString(),
            timeMs = System.currentTimeMillis(),
            device = device.ifBlank { defaultAndroidDeviceName() },
            action = action,
            detail = detail,
        )).takeLast(100)
        changeLogs = next
        val arr = JSONArray()
        for (e in next) arr.put(e.toJson())
        runCatching { atomicWrite(changeLogsFile, arr.toString()) }
    }

    fun clearChangeLogs() {
        changeLogs = emptyList()
        runCatching { changeLogsFile.delete() }
    }

    fun upsertToken(token: TokenItem) {
        val now = System.currentTimeMillis()
        val list = items.toMutableList()
        val idx = list.indexOfFirst { it.id == token.id }
        val stamped = token.copy(updatedAtMs = now, deleted = false)
        val lbl = MergeEngine.tokenDisplayLabel(stamped)
        if (idx >= 0) {
            list[idx] = stamped
            recordChange("edit", "修改了令牌 $lbl")
        } else {
            val fp = MergeEngine.contentFingerprint(stamped)
            val dup = list.firstOrNull { !it.deleted && MergeEngine.contentFingerprint(it) == fp }
            require(dup == null) { "已存在相同密钥的令牌：${MergeEngine.tokenDisplayLabel(dup!!)}（已自动去重）" }
            list.add(stamped)
            recordChange("add", "新增了令牌 $lbl")
        }
        saveItems(list)
    }

    fun softDelete(id: String) {
        val now = System.currentTimeMillis()
        val target = items.firstOrNull { it.id == id }
        saveItems(items.map { if (it.id == id) it.copy(deleted = true, updatedAtMs = now) else it })
        if (target != null) recordChange("delete", "删除了令牌 ${MergeEngine.tokenDisplayLabel(target)}")
    }

    fun restoreDeleted(id: String) {
        val now = System.currentTimeMillis()
        val target = items.firstOrNull { it.id == id }
        saveItems(items.map { if (it.id == id) it.copy(deleted = false, updatedAtMs = now) else it })
        if (target != null) recordChange("restore", "恢复了令牌 ${MergeEngine.tokenDisplayLabel(target)}")
    }

    fun purgeDeleted(id: String) {
        saveItems(items.filterNot { it.id == id && it.deleted })
    }

    fun togglePin(id: String) {
        val now = System.currentTimeMillis()
        saveItems(items.map { if (it.id == id) it.copy(pinned = !it.pinned, updatedAtMs = now) else it })
    }

    fun incrementHotp(id: String) {
        val now = System.currentTimeMillis()
        saveItems(items.map { if (it.id == id) it.copy(counter = it.counter + 1, updatedAtMs = now) else it })
    }

    fun mergeIncoming(incoming: List<TokenItem>): Int {
        val before = items.count { !it.deleted }
        val (merged, deduped) = MergeEngine.mergeAndDedup(items, incoming)
        saveItems(merged)
        val added = (merged.count { !it.deleted } - before).coerceAtLeast(0)
        if (added > 0 || deduped.isNotEmpty()) {
            recordChange("add", "导入/合并新增 $added 条，自动去重 ${deduped.size} 条")
        }
        return added
    }

    fun setEncryptionMode(enable: Boolean, newPassphrase: String?) {
        require(unlocked) { "请先解锁当前保险库" }
        if (enable) {
            require(!newPassphrase.isNullOrEmpty() && newPassphrase.length >= 4) { "主密码至少需要 4 位" }
            encryptedOnDisk = true
            passphrase = newPassphrase
        } else {
            encryptedOnDisk = false
            passphrase = null
        }
        persistVault()
    }

    private fun persistVault() {
        val now = System.currentTimeMillis()
        val vf = if (encryptedOnDisk) {
            val pass = requireNotNull(passphrase) { "保险库已锁定" }
            VaultCrypto.makeEncryptedVault(items, pass, now)
        } else {
            VaultCrypto.makePlaintextVault(items, now)
        }
        atomicWrite(vaultFile, vf.toJsonString())
    }

    private fun atomicWrite(target: File, content: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(target)) {
            target.writeText(content)
            tmp.delete()
        }
    }
}
