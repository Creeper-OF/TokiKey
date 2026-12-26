package cn.tokikey.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.tokikey.android.BuildConfig
import cn.tokikey.android.core.AppUpdateInfo
import cn.tokikey.android.core.SyncConfig
import cn.tokikey.android.core.UpdateChannel
import cn.tokikey.android.core.UpdateChecker
import cn.tokikey.android.data.AndroidSettings
import cn.tokikey.android.data.ChangeLogEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AppearanceDialog(
    settings: AndroidSettings,
    maxColumns: Int = 3,
    onUpdate: (AndroidSettings) -> Unit,
    onPickWallpaper: () -> Unit,
    onClearWallpaper: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("外观与背景壁纸", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("深浅外观", fontSize = 12.sp, color = Color.Gray)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("system" to "跟随系统", "dark" to "深色", "light" to "浅色").forEach { (k, lbl) ->
                        FilterChip(
                            selected = settings.colorMode == k,
                            onClick = { onUpdate(settings.copy(colorMode = k)) },
                            label = { Text(lbl, fontSize = 12.sp) },
                        )
                    }
                }

                Text("强调色（Blink 同款 5 色）", fontSize = 12.sp, color = Color.Gray)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BLINK_ACCENTS.forEach { sw ->
                        val active = settings.accentHex.equals(sw.hex, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(sw.color)
                                .border(if (active) 2.5.dp else 0.dp, Color.White, CircleShape)
                                .clickable { onUpdate(settings.copy(accentHex = sw.hex)) },
                        )
                    }
                }

                Text("列表列数与展示形式", fontSize = 12.sp, color = Color.Gray)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (1..maxColumns.coerceIn(3, 5)).forEach { col ->
                        FilterChip(
                            selected = settings.columns == col,
                            onClick = { onUpdate(settings.copy(columns = col)) },
                            label = { Text("${col}列", fontSize = 12.sp) },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = settings.displayMode == "avatar_name_code",
                        onClick = { onUpdate(settings.copy(displayMode = "avatar_name_code")) },
                        label = { Text("头像+昵称+令牌", fontSize = 12.sp) },
                    )
                    FilterChip(
                        selected = settings.displayMode == "avatar_code",
                        onClick = { onUpdate(settings.copy(displayMode = "avatar_code")) },
                        label = { Text("仅头像+令牌", fontSize = 12.sp) },
                    )
                }

                HorizontalDivider()
                Text("自定义背景壁纸", fontSize = 12.sp, color = Color.Gray)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onPickWallpaper) { Text(if (settings.hasWallpaper) "更换壁纸" else "选择壁纸") }
                    if (settings.hasWallpaper) {
                        TextButton(onClick = onClearWallpaper) { Text("清除壁纸") }
                    }
                }
                if (settings.hasWallpaper) {
                    Text("壁纸不透明度：${(settings.wallpaperOpacity * 100).toInt()}%", fontSize = 12.sp)
                    Slider(
                        value = settings.wallpaperOpacity,
                        onValueChange = { onUpdate(settings.copy(wallpaperOpacity = it)) },
                        valueRange = 0.08f..0.95f,
                    )
                    Text("壁纸清晰度：${(settings.wallpaperClarity * 100).toInt()}%", fontSize = 12.sp)
                    Slider(
                        value = settings.wallpaperClarity,
                        onValueChange = { onUpdate(settings.copy(wallpaperClarity = it)) },
                        valueRange = 0f..1f,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
    )
}

@Composable
fun ImportExportDialog(
    onImportFile: () -> Unit,
    onExportPlainUris: () -> Unit,
    onExportPlainJson: () -> Unit,
    onExportEncryptedVault: (String) -> Unit,
    onExportGoogleMigration: () -> Unit,
    onDismiss: () -> Unit,
) {
    var encPass by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导入与自由导出（零捆绑）", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("令牌完全属于你，可随时明文或加密导出并无痛迁移。", fontSize = 12.sp, color = Color.Gray)
                OutlinedButton(onClick = onImportFile, modifier = Modifier.fillMaxWidth()) {
                    Text("导入 .tokivault / JSON / otpauth 文本")
                }
                HorizontalDivider()
                OutlinedButton(onClick = onExportPlainUris, modifier = Modifier.fillMaxWidth()) {
                    Text("导出明文 otpauth:// 列表 (.txt)")
                }
                OutlinedButton(onClick = onExportPlainJson, modifier = Modifier.fillMaxWidth()) {
                    Text("导出明文 JSON 备份（含头像与分组）")
                }
                OutlinedButton(onClick = onExportGoogleMigration, modifier = Modifier.fillMaxWidth()) {
                    Text("生成 Google 迁移二维码")
                }
                HorizontalDivider()
                OutlinedTextField(
                    value = encPass,
                    onValueChange = { encPass = it; err = null },
                    label = { Text("可选：加密备份密码") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (err != null) Text(err!!, color = Color(0xFFE84545), fontSize = 12.sp)
                Button(
                    onClick = {
                        if (encPass.length < 4) err = "备份密码至少 4 位" else onExportEncryptedVault(encPass)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("导出加密 .tokivault 备份") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
fun PrivacyAndPrefsDialog(
    settings: AndroidSettings,
    encryptedOnDisk: Boolean,
    onUpdateSettings: (AndroidSettings) -> Unit,
    onSetEncryption: (Boolean, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var masterPass by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("隐私与安全开关", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("防截屏 / 后台隐私遮罩", fontSize = 13.5.sp)
                    Switch(checked = settings.flagSecure, onCheckedChange = { onUpdateSettings(settings.copy(flagSecure = it)) })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("启动时指纹 / 系统锁验证", fontSize = 13.5.sp)
                    Switch(checked = settings.biometricLock, onCheckedChange = { onUpdateSettings(settings.copy(biometricLock = it)) })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("临期 5 秒内预览下一码", fontSize = 13.5.sp)
                    Switch(checked = settings.showNextCode, onCheckedChange = { onUpdateSettings(settings.copy(showNextCode = it)) })
                }

                HorizontalDivider()
                Text(
                    if (encryptedOnDisk) "本地保险库：已启用 Argon2id + AES-256-GCM 加密"
                    else "本地保险库：免密极速模式（可随时开启加密）",
                    fontSize = 12.sp,
                    color = Color.Gray,
                )
                OutlinedTextField(
                    value = masterPass,
                    onValueChange = { masterPass = it },
                    label = { Text(if (encryptedOnDisk) "更换主密码（至少4位）" else "设置主密码开启加密") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onSetEncryption(true, masterPass) }) {
                        Text(if (encryptedOnDisk) "更新主密码" else "开启加密", fontSize = 12.sp)
                    }
                    if (encryptedOnDisk) {
                        OutlinedButton(onClick = { onSetEncryption(false, null) }) {
                            Text("切回免密", fontSize = 12.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
fun CloudSyncDialog(
    settings: AndroidSettings,
    pairOverride: SyncConfig?,
    syncStatusText: String?,
    onUpdateSettings: (AndroidSettings) -> Unit,
    onTestServer: (String) -> Unit,
    onSyncNow: (SyncConfig, String?) -> Unit,
    onOpenChangeLogs: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    val initSync = pairOverride ?: settings.sync
    var serverUrl by remember(initSync) { mutableStateOf(initSync.serverUrl) }
    var spaceId by remember(initSync) { mutableStateOf(initSync.spaceId.ifBlank { "personal" }) }
    var authMode by remember(initSync) { mutableStateOf(initSync.authMode.ifBlank { "token" }) }
    var syncToken by remember(initSync) { mutableStateOf(initSync.syncToken) }
    var authUser by remember(initSync) { mutableStateOf(initSync.authUsername) }
    var authPass by remember(initSync) { mutableStateOf(initSync.authPassword) }
    var syncMode by remember(initSync) { mutableStateOf(initSync.mode.ifBlank { "e2ee" }) }
    var syncPass by remember(initSync) { mutableStateOf(initSync.syncPassphrase) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("自建同步服务端", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!BuildConfig.ALLOW_NETWORK) {
                    Text("当前为「纯离线构建变体」：清单已移除 INTERNET 权限，系统级零联网。", fontSize = 12.5.sp, color = Color.Gray)
                    OutlinedButton(onClick = onOpenChangeLogs) { Text("查看本机变更记录", fontSize = 12.sp) }
                } else {
                    Text("可直接扫码配对，留空服务端地址即保持纯离线", fontSize = 12.sp, color = Color.Gray)
                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = { serverUrl = it },
                        label = { Text("服务端地址（如 http://192.168.1.10:18720）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = spaceId,
                        onValueChange = { spaceId = it },
                        label = { Text("同步空间 ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = authMode != "account", onClick = { authMode = "token" }, label = { Text("访问密钥鉴权", fontSize = 11.sp) })
                        FilterChip(selected = authMode == "account", onClick = { authMode = "account" }, label = { Text("账号密码鉴权", fontSize = 11.sp) })
                    }
                    if (authMode != "account") {
                        OutlinedTextField(
                            value = syncToken,
                            onValueChange = { syncToken = it },
                            label = { Text("空间访问密钥 (Bearer Token)") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = authUser, onValueChange = { authUser = it }, label = { Text("同步账号") }, singleLine = true, modifier = Modifier.weight(1f))
                            OutlinedTextField(
                                value = authPass,
                                onValueChange = { authPass = it },
                                label = { Text("密码") },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = syncMode != "plain", onClick = { syncMode = "e2ee" }, label = { Text("端到端加密(推荐)", fontSize = 11.sp) })
                        FilterChip(selected = syncMode == "plain", onClick = { syncMode = "plain" }, label = { Text("明文(仅信任内网)", fontSize = 11.sp) })
                    }
                    if (syncMode != "plain") {
                        OutlinedTextField(
                            value = syncPass,
                            onValueChange = { syncPass = it },
                            label = { Text("端到端同步加密口令（保存后可自动同步）") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Text(
                        "启动与增删改时自动增量同步；所有记录均可在「变更记录」查看，误删可在「最近删除」或服务端快照恢复。",
                        fontSize = 11.5.sp,
                        color = Color.Gray,
                    )
                    if (!syncStatusText.isNullOrBlank()) {
                        Text(syncStatusText, fontSize = 12.sp, color = Color.Gray)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onOpenChangeLogs) { Text("变更记录", fontSize = 12.sp) }
                        OutlinedButton(onClick = { onTestServer(serverUrl) }) { Text("测速/对时", fontSize = 12.sp) }
                        if (settings.sync.serverUrl.isNotBlank() || serverUrl.isNotBlank()) {
                            OutlinedButton(onClick = {
                                serverUrl = ""
                                spaceId = "personal"
                                syncToken = ""
                                authUser = ""
                                authPass = ""
                                syncPass = ""
                                onUpdateSettings(settings.copy(sync = SyncConfig(deviceName = settings.sync.deviceName)))
                            }) { Text("清除配置", fontSize = 12.sp, color = Color(0xFFE84545)) }
                        }
                    }
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            val newUrl = serverUrl.trim()
                            val newSpace = spaceId.trim().ifBlank { "personal" }
                            val epChanged = newUrl != settings.sync.serverUrl || newSpace != settings.sync.spaceId
                            val cfg = settings.sync.copy(
                                serverUrl = newUrl,
                                spaceId = newSpace,
                                authMode = authMode,
                                syncToken = syncToken.trim(),
                                authUsername = authUser.trim(),
                                authPassword = authPass,
                                mode = syncMode,
                                syncPassphrase = syncPass,
                                autoSyncSilent = true,
                                lastServerRev = if (epChanged) 0L else settings.sync.lastServerRev,
                                syncedFingerprints = if (epChanged) emptyMap() else settings.sync.syncedFingerprints,
                            )
                            onUpdateSettings(settings.copy(sync = cfg))
                            onSyncNow(cfg, syncPass.ifBlank { null })
                        },
                    ) { Text("保存并立即同步", fontSize = 12.5.sp) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
fun RemoteUpdatePromptDialog(
    remoteRev: Long,
    localRev: Long,
    onConfirm: (neverAskAgain: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var neverAsk by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("发现云端新版本配置", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("检测到自建同步服务端已有更新（云端版本 #$remoteRev，本地 #$localRev），是否立即拉取并更新到本地？", fontSize = 13.sp)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { neverAsk = !neverAsk },
                ) {
                    Checkbox(checked = neverAsk, onCheckedChange = { neverAsk = it })
                    Text("以后启动自动更新最新配置，不再提示", fontSize = 13.sp)
                }
            }
        },
        confirmButton = { Button(onClick = { onConfirm(neverAsk) }) { Text("确认更新") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("暂不更新") } },
    )
}

@Composable
fun TrashRecoveryDialog(
    deletedItems: List<cn.tokikey.android.core.TokenItem>,
    onRestore: (String) -> Unit,
    onPurge: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("最近删除（误删恢复）", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            if (deletedItems.isEmpty()) {
                Text("最近删除列表为空。如已彻底清除，也可登录自建服务端 Web 控制台回滚历史快照。", fontSize = 13.sp, color = Color.Gray)
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (it in deletedItems) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(it.issuer.ifBlank { it.account.ifBlank { "未命名" } }, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                                if (it.account.isNotBlank()) Text(it.account, fontSize = 11.5.sp, color = Color.Gray)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(onClick = { onRestore(it.id) }) { Text("恢复", fontSize = 12.sp) }
                                TextButton(onClick = { onPurge(it.id) }) { Text("彻底删", fontSize = 12.sp, color = Color(0xFFE84545)) }
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
fun ChangeLogsDialog(
    logs: List<ChangeLogEntry>,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()) }
    val actMap = mapOf(
        "add" to "新增", "edit" to "修改", "delete" to "删除",
        "restore" to "恢复", "sync_push" to "同步上行", "sync_pull" to "同步下行",
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("本机增删改与同步记录（最近 100 条）", fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            if (logs.isEmpty()) {
                Text("暂无本地变更或云端同步记录。", fontSize = 13.sp, color = Color.Gray)
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (it in logs.asReversed()) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text("[${actMap[it.action] ?: it.action}] ${it.detail}", fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                            Text("${fmt.format(Date(it.timeMs))} · ${it.device}", fontSize = 11.sp, color = Color.Gray)
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        dismissButton = if (logs.isNotEmpty()) {
            { TextButton(onClick = onClear) { Text("清空记录", color = Color(0xFFE84545)) } }
        } else null,
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
fun AppUpdateDialog(
    checking: Boolean,
    selectedChannel: UpdateChannel,
    info: AppUpdateInfo?,
    errorMessage: String?,
    downloading: Boolean = false,
    downloadedBytes: Long = 0L,
    downloadTotalBytes: Long = -1L,
    downloadedReady: Boolean = false,
    downloadStatusText: String? = null,
    onSelectChannel: (UpdateChannel) -> Unit,
    onDownloadAndInstall: (AppUpdateInfo) -> Unit,
    onCancelDownload: () -> Unit,
    onInstallReadyApk: () -> Unit,
    onRetry: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!downloading) onDismiss() },
        title = {
            Text(
                when {
                    !BuildConfig.ALLOW_NETWORK -> "版本与更新（纯离线版）"
                    downloading -> "正在下载更新…"
                    checking -> "正在检查更新…"
                    info?.hasUpdate == true -> "发现新版本 v${info.latestVersion}"
                    else -> "检查更新"
                },
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("当前版本：v${BuildConfig.VERSION_NAME}", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                if (BuildConfig.ALLOW_NETWORK) {
                    Text("更新方式（国内网络推荐切换镜像站）", fontSize = 11.5.sp, color = Color.Gray)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        UpdateChannel.entries.forEach { ch ->
                            FilterChip(
                                selected = selectedChannel == ch,
                                enabled = !downloading,
                                onClick = { onSelectChannel(ch) },
                                label = { Text(ch.shortLabel, fontSize = 11.5.sp) },
                            )
                        }
                    }
                    Text(
                        if (selectedChannel.isMirror) "当前线路：${selectedChannel.label}"
                        else "当前线路：直连 GitHub (${UpdateChecker.REPO_SLUG})",
                        fontSize = 11.sp,
                        color = Color.Gray,
                    )
                    HorizontalDivider()
                }
                when {
                    !BuildConfig.ALLOW_NETWORK -> {
                        Text(
                            "当前安装的是纯离线零联网版（清单无 INTERNET 权限），无法在应用内联网检查更新。\n如需升级，请手动用浏览器访问 GitHub Releases 页面下载新安装包。",
                            fontSize = 12.5.sp,
                            color = Color.Gray,
                        )
                    }
                    checking -> {
                        Text("正在通过「${selectedChannel.label}」获取最新发布版本…", fontSize = 12.5.sp, color = Color.Gray)
                    }
                    errorMessage != null -> {
                        Text("检查失败：$errorMessage", fontSize = 12.5.sp, color = Color(0xFFE84545))
                        Text("若直连超时，可点击上方切换「镜像站 1」或「镜像站 2」重试。", fontSize = 12.sp, color = Color.Gray)
                    }
                    info != null && info.hasUpdate -> {
                        Text("最新正式版：v${info.latestVersion}", fontSize = 13.sp, color = Color(0xFF2FA866), fontWeight = FontWeight.SemiBold)
                        if (downloading) {
                            val mbDown = downloadedBytes.toDouble() / (1024.0 * 1024.0)
                            if (downloadTotalBytes > 0L) {
                                val pct = (downloadedBytes.toFloat() / downloadTotalBytes.toFloat()).coerceIn(0f, 1f)
                                val mbTot = downloadTotalBytes.toDouble() / (1024.0 * 1024.0)
                                LinearProgressIndicator(progress = { pct }, modifier = Modifier.fillMaxWidth())
                                Text(
                                    "已下载 ${"%.2f".format(mbDown)} MB / ${"%.2f".format(mbTot)} MB (${(pct * 100).toInt()}%)",
                                    fontSize = 12.sp,
                                    color = Color.Gray,
                                )
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                Text("已下载 ${"%.2f".format(mbDown)} MB…", fontSize = 12.sp, color = Color.Gray)
                            }
                        }
                        if (!downloadStatusText.isNullOrBlank()) {
                            Text(downloadStatusText, fontSize = 12.sp, color = if (downloadedReady) Color(0xFF2FA866) else Color(0xFFE84545))
                        }
                        if (info.releaseNotes.isNotBlank() && !downloading) {
                            HorizontalDivider()
                            Text(info.releaseNotes.take(900), fontSize = 12.sp, color = Color.Gray)
                        }
                    }
                    info != null -> {
                        Text("当前已是最新正式版（v${info.latestVersion}），无需更新。", fontSize = 12.5.sp, color = Color(0xFF2FA866))
                    }
                }
            }
        },
        confirmButton = {
            when {
                !BuildConfig.ALLOW_NETWORK -> {
                    Button(onClick = { onOpenUrl(UpdateChecker.RELEASES_PAGE_URL) }) { Text("打开 GitHub") }
                }
                downloading -> {
                    OutlinedButton(onClick = onCancelDownload) { Text("取消下载", color = Color(0xFFE84545)) }
                }
                info?.hasUpdate == true && downloadedReady -> {
                    Button(onClick = onInstallReadyApk) { Text("立即调起安装器") }
                }
                info?.hasUpdate == true -> {
                    Button(onClick = { onDownloadAndInstall(info) }) {
                        Text(if (selectedChannel.isMirror) "镜像下载并安装" else "应用内下载并安装")
                    }
                }
                errorMessage != null -> {
                    Button(onClick = onRetry) { Text("重试") }
                }
                else -> {
                    TextButton(onClick = onDismiss) { Text("关闭") }
                }
            }
        },
        dismissButton = {
            when {
                downloading -> null
                info?.hasUpdate == true -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { onOpenUrl(info.downloadUrl) }) { Text("浏览器下载") }
                        TextButton(onClick = onDismiss) { Text("稍后") }
                    }
                }
                errorMessage != null -> {
                    TextButton(onClick = { onOpenUrl(UpdateChecker.RELEASES_PAGE_URL) }) { Text("打开 GitHub") }
                }
                !BuildConfig.ALLOW_NETWORK -> {
                    TextButton(onClick = onDismiss) { Text("关闭") }
                }
                else -> null
            }
        },
    )
}
