package cn.tokikey.android

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import cn.tokikey.android.core.AppUpdateInfo
import cn.tokikey.android.core.OtpEngine
import cn.tokikey.android.core.SyncClient
import cn.tokikey.android.core.SyncConfig
import cn.tokikey.android.core.TokenItem
import cn.tokikey.android.core.UpdateChannel
import cn.tokikey.android.core.UpdateChecker
import cn.tokikey.android.core.UriCodec
import cn.tokikey.android.core.VaultCrypto
import cn.tokikey.android.core.VaultFile
import cn.tokikey.android.data.ApkUpdateInstaller
import cn.tokikey.android.data.ImageHelper
import cn.tokikey.android.data.InstallLaunchStatus
import cn.tokikey.android.data.QrHelper
import cn.tokikey.android.data.VaultRepository
import cn.tokikey.android.ui.AppDrawerSheet
import cn.tokikey.android.ui.AppUpdateDialog
import java.io.File
import kotlinx.coroutines.CancellationException
import cn.tokikey.android.ui.AppearanceDialog
import cn.tokikey.android.ui.ChangeLogsDialog
import cn.tokikey.android.ui.CloudSyncDialog
import cn.tokikey.android.ui.ImportExportDialog
import cn.tokikey.android.ui.PrivacyAndPrefsDialog
import cn.tokikey.android.ui.QrDisplayDialog
import cn.tokikey.android.ui.QrScannerScreen
import cn.tokikey.android.ui.RemoteUpdatePromptDialog
import cn.tokikey.android.ui.TabletSidebar
import cn.tokikey.android.ui.TokenActionDialog
import cn.tokikey.android.ui.TokenEditDialog
import cn.tokikey.android.ui.TokenGrid
import cn.tokikey.android.ui.TokiKeyTheme
import cn.tokikey.android.ui.TrashRecoveryDialog
import cn.tokikey.android.ui.rememberBlinkPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : FragmentActivity() {
    private lateinit var repo: VaultRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ApkUpdateInstaller.cleanupStaleApks(applicationContext)
        repo = VaultRepository(applicationContext)
        applyFlagSecure(repo.settings.flagSecure)

        setContent {
            TokiKeyApp(
                activity = this,
                repo = repo,
                onFlagSecureChanged = { applyFlagSecure(it) },
            )
        }
    }

    private fun applyFlagSecure(enabled: Boolean) {
        if (enabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    fun promptBiometric(onSuccess: () -> Unit, onError: (String) -> Unit) {
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onSuccess()
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    onError(errString.toString())
                }
            },
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("验证身份以解锁时之钥")
            .setAllowedAuthenticators(authenticators)
            .build()
        runCatching { prompt.authenticate(info) }.onFailure { onError(it.message ?: "无法调用生物识别") }
    }
}

@Composable
private fun TokiKeyApp(
    activity: MainActivity,
    repo: VaultRepository,
    onFlagSecureChanged: (Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    fun toast(msg: String) {
        scope.launch { snackbar.showSnackbar(msg) }
    }

    var settings by remember { mutableStateOf(repo.settings) }
    var unlocked by remember { mutableStateOf(repo.unlocked) }
    var encryptedOnDisk by remember { mutableStateOf(repo.encryptedOnDisk) }
    var biometricPassed by remember { mutableStateOf(!repo.settings.biometricLock) }
    var items by remember { mutableStateOf(repo.items) }
    var nowSec by remember { mutableLongStateOf(System.currentTimeMillis() / 1000L) }
    var wallpaperBmp by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(Unit) {
        if (repo.settings.hasWallpaper && repo.wallpaperFile.exists()) {
            val loaded = withContext(Dispatchers.IO) {
                runCatching { ImageHelper.loadExistingWallpaperSafely(repo.wallpaperFile) }.getOrNull()
            }
            if (loaded != null) {
                wallpaperBmp = loaded
            } else {
                // Corrupt or unreadable legacy wallpaper: safely disable instead of crashing
                repo.wallpaperFile.delete()
                repo.updateSettings(repo.settings.copy(hasWallpaper = false))
                settings = repo.settings
            }
        }
    }

    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var filterTag by remember { mutableStateOf("all") } // "all" | "pinned" | "group:<name>"
    var copiedId by remember { mutableStateOf<String?>(null) }

    var showScanner by remember { mutableStateOf(false) }
    var editingItem by remember { mutableStateOf<TokenItem?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var pendingAvatar by remember { mutableStateOf<String?>(null) }
    var actionTarget by remember { mutableStateOf<TokenItem?>(null) }
    var qrPreview by remember { mutableStateOf<Pair<String, List<Pair<String, Bitmap>>>?>(null) }
    var showAppearance by remember { mutableStateOf(false) }
    var showIo by remember { mutableStateOf(false) }
    var showPrivacyPrefs by remember { mutableStateOf(false) }
    var showCloudSync by remember { mutableStateOf(false) }
    var showTrash by remember { mutableStateOf(false) }
    var showChangeLogs by remember { mutableStateOf(false) }
    var bgPushJob by remember { mutableStateOf<Job?>(null) }
    var pairOverride by remember { mutableStateOf<SyncConfig?>(null) }
    var pendingRemoteUpdate by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    var startupChecked by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var syncStatus by remember { mutableStateOf<String?>(null) }

    // GitHub App Update check & in-app APK download/install state
    var showUpdateDialog by remember { mutableStateOf(false) }
    var checkingUpdate by remember { mutableStateOf(false) }
    var updateInfo by remember { mutableStateOf<AppUpdateInfo?>(null) }
    var updateError by remember { mutableStateOf<String?>(null) }
    var appUpdateAutoChecked by remember { mutableStateOf(false) }
    var updateCheckJob by remember { mutableStateOf<Job?>(null) }
    var apkDownloadJob by remember { mutableStateOf<Job?>(null) }
    var downloadingApk by remember { mutableStateOf(false) }
    var downloadedBytes by remember { mutableLongStateOf(0L) }
    var downloadTotalBytes by remember { mutableLongStateOf(-1L) }
    var downloadedApkFile by remember { mutableStateOf<File?>(null) }
    var downloadStatusNote by remember { mutableStateOf<String?>(null) }
    var waitingInstallPermission by remember { mutableStateOf(false) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    fun triggerApkInstall(file: File) {
        runCatching { ApkUpdateInstaller.launchInstaller(activity, file) }
            .onSuccess { st ->
                if (st == InstallLaunchStatus.NEEDS_UNKNOWN_SOURCE_PERMISSION) {
                    waitingInstallPermission = true
                    downloadStatusNote = "安装包已就绪，请开启「允许来自此来源的应用」后返回即可自动安装"
                } else {
                    waitingInstallPermission = false
                    downloadStatusNote = "已调起系统安装器"
                }
            }
            .onFailure { err ->
                downloadStatusNote = "调起安装器失败：${err.message}"
            }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, waitingInstallPermission, downloadedApkFile) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && waitingInstallPermission) {
                val f = downloadedApkFile
                if (f != null && f.exists() && (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || activity.packageManager.canRequestPackageInstalls())) {
                    waitingInstallPermission = false
                    triggerApkInstall(f)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun startInAppApkDownload(targetInfo: AppUpdateInfo) {
        if (!BuildConfig.ALLOW_NETWORK || downloadingApk) return
        apkDownloadJob?.cancel()
        downloadingApk = true
        downloadedBytes = 0L
        downloadTotalBytes = -1L
        downloadedApkFile = null
        downloadStatusNote = null
        apkDownloadJob = scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    ApkUpdateInstaller.downloadApk(
                        context = activity,
                        downloadUrl = targetInfo.downloadUrl,
                        latestVersion = targetInfo.latestVersion,
                        releaseNotes = targetInfo.releaseNotes,
                        onProgress = { got, tot ->
                            downloadedBytes = got
                            downloadTotalBytes = tot
                        },
                    )
                }
            }
            downloadingApk = false
            res.onSuccess { file ->
                downloadedApkFile = file
                downloadStatusNote = "下载完成并通过校验，正在调起系统安装器…"
                triggerApkInstall(file)
            }.onFailure { err ->
                if (err is CancellationException) {
                    downloadStatusNote = "已取消下载"
                } else {
                    downloadStatusNote = "下载失败：${err.message}"
                }
            }
        }
    }

    fun openExternalUrl(url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
        }.onFailure { toast("无法打开浏览器：${it.message}") }
    }

    fun runGitHubUpdateCheck(manual: Boolean, channelOverride: UpdateChannel? = null) {
        if (!BuildConfig.ALLOW_NETWORK) {
            if (manual) showUpdateDialog = true
            return
        }
        val ch = channelOverride ?: UpdateChannel.fromId(repo.settings.updateChannel)
        updateCheckJob?.cancel()
        checkingUpdate = true
        updateError = null
        if (manual) showUpdateDialog = true
        updateCheckJob = scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching { UpdateChecker.checkLatestFromGitHub(BuildConfig.VERSION_NAME, "tokikey-android-full", ch) }
            }
            checkingUpdate = false
            res.onSuccess { info ->
                updateInfo = info
                if (info.hasUpdate) {
                    showUpdateDialog = true
                }
            }.onFailure { err ->
                if (manual) {
                    updateError = err.message ?: "无法连接更新源"
                }
            }
        }
    }

    // Pending export content for Android SAF CreateDocument
    var pendingExportText by remember { mutableStateOf<String?>(null) }
    var pendingImportEncrypted by remember { mutableStateOf<String?>(null) }

    fun refreshState() {
        settings = repo.settings
        unlocked = repo.unlocked
        encryptedOnDisk = repo.encryptedOnDisk
        items = repo.items
    }

    fun copyToClipboard(label: String, value: String, sensitive: Boolean = true) {
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText(label, value)
        if (sensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        cm.setPrimaryClip(clip)
    }

    fun triggerBackgroundPush() {
        if (!BuildConfig.ALLOW_NETWORK) return
        val cfg = repo.settings.sync
        if (cfg.serverUrl.isBlank() || !repo.unlocked) return
        bgPushJob?.cancel()
        bgPushJob = scope.launch {
            delay(1500L) // 1.5s debounce prevents multi-edit / multi-device broadcast storms
            val curCfg = repo.settings.sync
            if (curCfg.serverUrl.isBlank() || !repo.unlocked) return@launch
            val res = withContext(Dispatchers.IO) {
                runCatching { SyncClient.runSync(curCfg, repo.items, repo.currentPassphrase()) }
            }
            res.onSuccess { out ->
                if (!out.skippedNoop) {
                    repo.saveItems(out.mergedItems)
                    val act = if (out.accepted > 0) "sync_push" else "sync_pull"
                    repo.recordChange(act, out.summary)
                }
                repo.updateSettings(repo.settings.copy(sync = out.updatedConfig))
                refreshState()
            }
        }
    }

    fun ingestUriText(raw: String) {
        val pair = SyncClient.parsePairUri(raw)
        if (pair != null) {
            if (!BuildConfig.ALLOW_NETWORK) {
                toast("当前为纯离线版（无网络权限），如需同步请安装完整版")
            } else {
                pairOverride = repo.settings.sync.copy(
                    serverUrl = pair.serverUrl,
                    spaceId = pair.spaceId,
                    authMode = pair.authMode,
                    syncToken = pair.syncToken.ifBlank { repo.settings.sync.syncToken },
                    authUsername = pair.authUsername.ifBlank { repo.settings.sync.authUsername },
                )
                showCloudSync = true
                toast("已扫码识别同步服务端配对信息")
            }
            return
        }
        var added = 0
        var skipped = 0
        val errors = mutableListOf<String>()
        val active = repo.items.filter { !it.deleted }.toMutableList()
        val toAdd = mutableListOf<TokenItem>()
        for (line in raw.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }) {
            val res = runCatching {
                when {
                    line.startsWith("otpauth-migration://") -> UriCodec.parseGoogleMigrationUri(line)
                    line.startsWith("otpauth://") -> listOf(UriCodec.parseOtpAuthUri(line))
                    else -> throw IllegalArgumentException("非令牌链接: ${line.take(30)}")
                }
            }
            res.onSuccess { batch ->
                for (it in batch) {
                    val dup = (active + toAdd).any { e -> e.secret == it.secret && e.issuer == it.issuer && e.account == it.account }
                    if (dup) skipped++ else { toAdd += it; added++ }
                }
            }.onFailure { errors += (it.message ?: "解析失败") }
        }
        if (toAdd.isNotEmpty()) {
            repo.saveItems(repo.items + toAdd)
            refreshState()
            triggerBackgroundPush()
        }
        if (added == 0 && errors.isNotEmpty()) {
            toast(errors.first())
        } else {
            toast("导入完成：新增 $added 条，跳过 $skipped 条")
        }
    }

    // Activity Result Launchers (Gallery / SAF)
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        val bmp = ImageHelper.decodeSampledFromUri(activity, uri, ImageHelper.AVATAR_SRC_MAX_EDGE)
                            ?: error("无法解码头像图片")
                        try {
                            QrHelper.encodeAvatarDataUrl(bmp)
                        } finally {
                            bmp.recycle()
                        }
                    }
                }
                res.onSuccess { pendingAvatar = it }
                    .onFailure { toast("读取头像失败: ${it.message}") }
            }
        }
    }

    val wallpaperPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            toast("正在处理壁纸…")
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching { ImageHelper.saveWallpaperSafely(activity, uri, repo.wallpaperFile) }
                }
                res.onSuccess { bmp ->
                    wallpaperBmp = bmp
                    repo.updateSettings(repo.settings.copy(hasWallpaper = true))
                    refreshState()
                    toast("已应用自定义背景壁纸")
                }.onFailure { toast("设置壁纸失败: ${it.message}") }
            }
        }
    }

    val qrImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val decoded = withContext(Dispatchers.Default) {
                    runCatching {
                        val bmp = ImageHelper.decodeSampledFromUri(activity, uri, ImageHelper.QR_MAX_EDGE)
                            ?: return@runCatching null
                        try {
                            QrHelper.decodeQrFromBitmap(bmp)
                        } finally {
                            bmp.recycle()
                        }
                    }.getOrNull()
                }
                showScanner = false
                if (!decoded.isNullOrBlank()) {
                    ingestUriText(decoded)
                } else {
                    toast("未能从相册图片中识别到有效二维码")
                }
            }
        }
    }

    val saveFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri: Uri? ->
        val content = pendingExportText
        pendingExportText = null
        if (uri != null && content != null) {
            runCatching {
                activity.contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray()) }
                toast("已保存导出文件")
            }.onFailure { toast("保存失败: ${it.message}") }
        }
    }

    val openFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val text = activity.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                if (text.trimStart().startsWith("{")) {
                    val vf = VaultFile.fromJsonString(text)
                    if (vf.encryption == VaultCrypto.ENC_ARGON2_AESGCM) {
                        pendingImportEncrypted = text
                    } else {
                        val added = repo.mergeIncoming(VaultCrypto.openVault(vf, null))
                        refreshState()
                        toast("备份导入合并完成（新增 $added 条）")
                    }
                } else {
                    ingestUriText(text)
                }
            }.onFailure { toast("导入失败: ${it.message}") }
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            nowSec = System.currentTimeMillis() / 1000L
            delay(500L)
        }
    }

    LaunchedEffect(settings.biometricLock) {
        if (settings.biometricLock && !biometricPassed) {
            activity.promptBiometric(
                onSuccess = { biometricPassed = true },
                onError = { toast(it) },
            )
        }
    }

    // Auto-sync cloud server updates on startup without confirmation dialog (full flavor only)
    LaunchedEffect(unlocked, biometricPassed) {
        if (!BuildConfig.ALLOW_NETWORK || !unlocked || !biometricPassed || startupChecked) return@LaunchedEffect
        val cfg = repo.settings.sync
        if (cfg.serverUrl.isBlank()) return@LaunchedEffect
        startupChecked = true
        val status = withContext(Dispatchers.IO) { runCatching { SyncClient.checkRemoteUpdate(cfg) }.getOrNull() }
        if (status != null && status.configured && status.hasUpdate) {
            val res = withContext(Dispatchers.IO) {
                runCatching { SyncClient.runSync(cfg, repo.items, repo.currentPassphrase()) }
            }
            res.onSuccess { out ->
                if (!out.skippedNoop) {
                    repo.saveItems(out.mergedItems)
                    val act = if (out.accepted > 0) "sync_push" else "sync_pull"
                    repo.recordChange(act, out.summary)
                }
                repo.updateSettings(repo.settings.copy(sync = out.updatedConfig))
                refreshState()
                if (!out.skippedNoop) {
                    toast("已自动同步云端最新配置（版本 #${out.latestRev}）")
                }
            }
        }
    }

    // Silent GitHub release update check on startup (full flavor only)
    LaunchedEffect(unlocked, biometricPassed) {
        if (!BuildConfig.ALLOW_NETWORK || !unlocked || !biometricPassed || appUpdateAutoChecked) return@LaunchedEffect
        appUpdateAutoChecked = true
        delay(1200L)
        runGitHubUpdateCheck(manual = false)
    }

    val palette = rememberBlinkPalette(settings.colorMode, settings.accentHex, wallpaperBmp != null)
    val wallpaperImage = remember(wallpaperBmp) { wallpaperBmp?.asImageBitmap() }

    TokiKeyTheme(palette) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize().background(palette.bg)) {
            val isExpandedTablet = maxWidth >= 840.dp
            val isMediumTablet = maxWidth >= 600.dp
            val maxCols = when {
                isExpandedTablet -> 5
                isMediumTablet -> 4
                else -> 3
            }
            val effectiveCols = settings.columns.coerceIn(1, maxCols)

            // Optional custom background wallpaper (HWUI-safe downsampled + memoized ImageBitmap)
            if (wallpaperImage != null) {
                val blurDp = ((1f - settings.wallpaperClarity) * 18f).dp
                Image(
                    bitmap = wallpaperImage,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(settings.wallpaperOpacity)
                        .then(if (blurDp > 0.5.dp && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.blur(blurDp) else Modifier),
                )
            }

            if (!unlocked || !biometricPassed) {
                UnlockGate(
                    needsPassword = !unlocked,
                    needsBiometric = !biometricPassed,
                    palette = palette,
                    onUnlockPassword = { pass ->
                        runCatching { repo.unlock(pass); refreshState() }
                            .onFailure { toast(it.message ?: "密码错误") }
                    },
                    onPromptBiometric = {
                        activity.promptBiometric(
                            onSuccess = { biometricPassed = true },
                            onError = { toast(it) },
                        )
                    },
                )
            } else {
                val activeItems = remember(items) {
                    items.filter { !it.deleted }.sortedWith(
                        compareByDescending<TokenItem> { it.pinned }
                            .thenBy { it.issuer.lowercase() }
                            .thenBy { it.account.lowercase() }
                    )
                }
                val groups = remember(activeItems) { activeItems.map { it.group.trim() }.filter { it.isNotEmpty() }.distinct().sorted() }
                val filtered = remember(activeItems, filterTag, searchQuery) {
                    val q = searchQuery.trim().lowercase()
                    activeItems.filter { it ->
                        val passFilter = when {
                            filterTag == "pinned" -> it.pinned
                            filterTag.startsWith("group:") -> it.group.trim() == filterTag.removePrefix("group:")
                            else -> true
                        }
                        passFilter && (q.isEmpty() || it.issuer.lowercase().contains(q) || it.account.lowercase().contains(q) || it.group.lowercase().contains(q))
                    }
                }
                val snapshots = remember(filtered, nowSec) {
                    filtered.map { it to runCatching { OtpEngine.computeSnapshot(it, nowSec) }.getOrElse { _ -> cn.tokikey.android.core.CodeSnapshot(it.id, "------", null, 0, it.period) } }
                }

                val curUpdateCh = UpdateChannel.fromId(settings.updateChannel)
                fun closeDrawerAnd(action: () -> Unit) {
                    scope.launch { drawerState.close() }
                    action()
                }

                ModalNavigationDrawer(
                    drawerState = drawerState,
                    gesturesEnabled = !isExpandedTablet && !showScanner,
                    drawerContent = {
                        if (!isExpandedTablet) {
                            AppDrawerSheet(
                                palette = palette,
                                totalCount = activeItems.size,
                                pinnedCount = activeItems.count { it.pinned },
                                trashCount = items.count { it.deleted },
                                groups = groups,
                                filterTag = filterTag,
                                hasUpdateBadge = updateInfo?.hasUpdate == true,
                                updateChannelTag = curUpdateCh.shortLabel,
                                onSelectFilter = { closeDrawerAnd { filterTag = it } },
                                onOpenQrGallery = { closeDrawerAnd { qrImagePicker.launch("image/*") } },
                                onOpenAppearance = { closeDrawerAnd { showAppearance = true } },
                                onOpenIo = { closeDrawerAnd { showIo = true } },
                                onOpenPrivacy = { closeDrawerAnd { showPrivacyPrefs = true } },
                                onOpenSync = { closeDrawerAnd { pairOverride = null; showCloudSync = true } },
                                onOpenTrash = { closeDrawerAnd { showTrash = true } },
                                onCheckUpdate = { closeDrawerAnd { runGitHubUpdateCheck(manual = true) } },
                            )
                        }
                    },
                ) {
                Scaffold(
                    containerColor = Color.Transparent,
                    snackbarHost = { SnackbarHost(snackbar) },
                    floatingActionButton = {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            FloatingActionButton(
                                onClick = { showScanner = true },
                                containerColor = palette.card,
                                contentColor = palette.textPrimary,
                                modifier = Modifier.size(48.dp).border(1.dp, palette.cardBorder, RoundedCornerShape(16.dp)),
                            ) { Icon(Icons.Rounded.QrCodeScanner, contentDescription = "扫码添加") }
                            FloatingActionButton(
                                onClick = { editingItem = null; pendingAvatar = null; showAddDialog = true },
                                containerColor = palette.accent,
                                contentColor = Color.White,
                            ) { Icon(Icons.Rounded.Add, contentDescription = "添加令牌") }
                        }
                    },
                ) { pad ->
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .padding(bottom = pad.calculateBottomPadding()),
                    ) {
                        if (isExpandedTablet) {
                            TabletSidebar(
                                palette = palette,
                                totalCount = activeItems.size,
                                pinnedCount = activeItems.count { it.pinned },
                                trashCount = items.count { it.deleted },
                                groups = groups,
                                filterTag = filterTag,
                                hasUpdateBadge = updateInfo?.hasUpdate == true,
                                updateChannelTag = curUpdateCh.shortLabel,
                                onSelectFilter = { filterTag = it },
                                onOpenQrGallery = { qrImagePicker.launch("image/*") },
                                onOpenAppearance = { showAppearance = true },
                                onOpenIo = { showIo = true },
                                onOpenPrivacy = { showPrivacyPrefs = true },
                                onOpenSync = { pairOverride = null; showCloudSync = true },
                                onOpenTrash = { showTrash = true },
                                onCheckUpdate = { runGitHubUpdateCheck(manual = true) },
                            )
                        }

                        Column(modifier = Modifier.weight(1f).fillMaxSize()) {
                            // Responsive top bar (top-left logo + title acts as left-drawer trigger button)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = if (isMediumTablet) 18.dp else 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (!isExpandedTablet && (isMediumTablet || !searchOpen)) {
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { scope.launch { drawerState.open() } }
                                            .padding(horizontal = 6.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box {
                                            Image(
                                                painterResource(R.drawable.tokikey_logo),
                                                contentDescription = "打开侧边栏",
                                                modifier = Modifier.size(28.dp),
                                            )
                                            if (updateInfo?.hasUpdate == true) {
                                                Box(
                                                    Modifier
                                                        .size(8.dp)
                                                        .align(Alignment.TopEnd)
                                                        .clip(CircleShape)
                                                        .background(palette.danger)
                                                )
                                            }
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            "时之钥",
                                            color = palette.textPrimary,
                                            fontSize = if (isMediumTablet) 18.sp else 17.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                    Spacer(Modifier.width(if (isMediumTablet) 10.dp else 4.dp))
                                } else if (!isExpandedTablet && searchOpen) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { scope.launch { drawerState.open() } }
                                            .padding(4.dp),
                                    ) {
                                        Image(
                                            painterResource(R.drawable.tokikey_logo),
                                            contentDescription = "打开侧边栏",
                                            modifier = Modifier.size(28.dp),
                                        )
                                    }
                                    Spacer(Modifier.width(6.dp))
                                }
                                if (isMediumTablet) {
                                    OutlinedTextField(
                                        value = searchQuery,
                                        onValueChange = { searchQuery = it },
                                        placeholder = { Text("搜索令牌 / 账号 / 分组…", fontSize = 13.sp) },
                                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                        trailingIcon = if (searchQuery.isNotEmpty()) {
                                            {
                                                IconButton(onClick = { searchQuery = "" }) {
                                                    Icon(Icons.Rounded.Close, contentDescription = "清空", modifier = Modifier.size(16.dp))
                                                }
                                            }
                                        } else null,
                                        singleLine = true,
                                        modifier = Modifier.weight(1f).widthIn(max = 380.dp),
                                    )
                                    Spacer(Modifier.weight(1f))
                                    TextButton(onClick = {
                                        val nextCols = (effectiveCols % maxCols) + 1
                                        repo.updateSettings(settings.copy(columns = nextCols))
                                        refreshState()
                                    }) { Text("${effectiveCols}列", color = palette.textSecondary, fontSize = 13.sp) }
                                    TextButton(onClick = {
                                        val nextMode = if (settings.displayMode == "avatar_code") "avatar_name_code" else "avatar_code"
                                        repo.updateSettings(settings.copy(displayMode = nextMode))
                                        refreshState()
                                    }) { Text(if (settings.displayMode == "avatar_code") "仅头像" else "含昵称", color = palette.textSecondary, fontSize = 13.sp) }
                                    if (!isExpandedTablet) {
                                        IconButton(onClick = { showAppearance = true }) {
                                            Icon(Icons.Rounded.Palette, contentDescription = "外观与壁纸", tint = palette.textPrimary)
                                        }
                                    }
                                    if (encryptedOnDisk) {
                                        IconButton(onClick = { repo.lock(); refreshState() }) {
                                            Icon(Icons.Rounded.Lock, contentDescription = "锁定", tint = palette.textPrimary)
                                        }
                                    }
                                    if (!isExpandedTablet) {
                                        Box {
                                            IconButton(onClick = { showMoreMenu = true }) {
                                                Icon(Icons.Rounded.MoreVert, contentDescription = "更多", tint = palette.textPrimary)
                                            }
                                            DropdownMenu(expanded = showMoreMenu, onDismissRequest = { showMoreMenu = false }) {
                                                DropdownMenuItem(text = { Text("从相册识码添加") }, onClick = { showMoreMenu = false; qrImagePicker.launch("image/*") })
                                                DropdownMenuItem(text = { Text("最近删除（${items.count { it.deleted }}）") }, onClick = { showMoreMenu = false; showTrash = true })
                                                DropdownMenuItem(text = { Text("导入与自由导出") }, onClick = { showMoreMenu = false; showIo = true })
                                                DropdownMenuItem(text = { Text("隐私与安全开关") }, onClick = { showMoreMenu = false; showPrivacyPrefs = true })
                                                DropdownMenuItem(text = { Text("自建同步服务端") }, onClick = { showMoreMenu = false; pairOverride = null; showCloudSync = true })
                                                DropdownMenuItem(
                                                    text = { Text(if (updateInfo?.hasUpdate == true) "检查更新 · 有新版本" else "检查更新 (v${BuildConfig.VERSION_NAME})") },
                                                    onClick = { showMoreMenu = false; runGitHubUpdateCheck(manual = true) },
                                                )
                                            }
                                        }
                                    }
                                } else if (searchOpen) {
                                    OutlinedTextField(
                                        value = searchQuery,
                                        onValueChange = { searchQuery = it },
                                        placeholder = { Text("搜索令牌…", fontSize = 13.sp) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(onClick = { searchQuery = ""; searchOpen = false }) {
                                        Icon(Icons.Rounded.Close, contentDescription = "关闭搜索", tint = palette.textPrimary)
                                    }
                                } else {
                                    Spacer(Modifier.weight(1f))
                                    IconButton(onClick = { searchOpen = true }) {
                                        Icon(Icons.Rounded.Search, contentDescription = "搜索", tint = palette.textPrimary)
                                    }
                                    TextButton(onClick = {
                                        val nextCols = (effectiveCols % maxCols) + 1
                                        repo.updateSettings(settings.copy(columns = nextCols))
                                        refreshState()
                                    }) { Text("${effectiveCols}列", color = palette.textSecondary, fontSize = 12.sp) }
                                    TextButton(onClick = {
                                        val nextMode = if (settings.displayMode == "avatar_code") "avatar_name_code" else "avatar_code"
                                        repo.updateSettings(settings.copy(displayMode = nextMode))
                                        refreshState()
                                    }) { Text(if (settings.displayMode == "avatar_code") "仅头像" else "含昵称", color = palette.textSecondary, fontSize = 12.sp) }
                                    IconButton(onClick = { showAppearance = true }) {
                                        Icon(Icons.Rounded.Palette, contentDescription = "外观与壁纸", tint = palette.textPrimary)
                                    }
                                    if (encryptedOnDisk) {
                                        IconButton(onClick = { repo.lock(); refreshState() }) {
                                            Icon(Icons.Rounded.Lock, contentDescription = "锁定", tint = palette.textPrimary)
                                        }
                                    }
                                    Box {
                                        IconButton(onClick = { showMoreMenu = true }) {
                                            Icon(Icons.Rounded.MoreVert, contentDescription = "更多", tint = palette.textPrimary)
                                        }
                                        DropdownMenu(expanded = showMoreMenu, onDismissRequest = { showMoreMenu = false }) {
                                            DropdownMenuItem(text = { Text("从相册识码添加") }, onClick = { showMoreMenu = false; qrImagePicker.launch("image/*") })
                                            DropdownMenuItem(text = { Text("最近删除（${items.count { it.deleted }}）") }, onClick = { showMoreMenu = false; showTrash = true })
                                            DropdownMenuItem(text = { Text("导入与自由导出") }, onClick = { showMoreMenu = false; showIo = true })
                                            DropdownMenuItem(text = { Text("隐私与安全开关") }, onClick = { showMoreMenu = false; showPrivacyPrefs = true })
                                            DropdownMenuItem(text = { Text("自建同步服务端") }, onClick = { showMoreMenu = false; pairOverride = null; showCloudSync = true })
                                            DropdownMenuItem(
                                                text = { Text(if (updateInfo?.hasUpdate == true) "检查更新 · 有新版本" else "检查更新 (v${BuildConfig.VERSION_NAME})") },
                                                onClick = { showMoreMenu = false; runGitHubUpdateCheck(manual = true) },
                                            )
                                        }
                                    }
                                }
                            }

                            // Compact filter chips (hidden on expanded tablets since TabletSidebar handles navigation)
                            if (activeItems.isNotEmpty() && !isExpandedTablet) {
                                LazyRow(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = if (isMediumTablet) 18.dp else 12.dp, vertical = 2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    item { FilterChip(selected = filterTag == "all", onClick = { filterTag = "all" }, label = { Text("全部 (${activeItems.size})", fontSize = 12.sp) }) }
                                    item { FilterChip(selected = filterTag == "pinned", onClick = { filterTag = "pinned" }, label = { Text("置顶", fontSize = 12.sp) }) }
                                    items(groups) { g ->
                                        FilterChip(selected = filterTag == "group:$g", onClick = { filterTag = "group:$g" }, label = { Text(g, fontSize = 12.sp) })
                                    }
                                }
                            }

                            if (snapshots.isEmpty()) {
                                Column(
                                    modifier = Modifier.fillMaxSize().padding(32.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Image(painterResource(R.drawable.tokikey_logo), contentDescription = null, modifier = Modifier.size(76.dp))
                                    Spacer(Modifier.height(10.dp))
                                    Text("还没有收录令牌", color = palette.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    Spacer(Modifier.height(4.dp))
                                    Text("点右下角扫码、选相册二维码或手动添加；长按任意令牌可修改与保存", color = palette.textSecondary, fontSize = 12.sp)
                                }
                            } else {
                                TokenGrid(
                                    items = snapshots,
                                    columns = effectiveCols,
                                    avatarOnly = settings.displayMode == "avatar_code",
                                    showNextCode = settings.showNextCode,
                                    copiedId = copiedId,
                                    palette = palette,
                                    onTapCopy = { item, snap ->
                                        copyToClipboard("TokiKey", snap.code, sensitive = true)
                                        copiedId = item.id
                                        toast("已复制 ${OtpEngine.formatCodeDisplay(snap.code, item.tokenType)}")
                                        scope.launch { delay(850); if (copiedId == item.id) copiedId = null }
                                    },
                                    onLongPress = { actionTarget = it },
                                    onHotpStep = { repo.incrementHotp(it.id); refreshState() },
                                )
                            }
                        }
                    }
                }
                }
            }

            // Fullscreen CameraX Scanner Overlay
            if (showScanner) {
                QrScannerScreen(
                    accent = palette.accent,
                    onResult = { text -> showScanner = false; ingestUriText(text) },
                    onPickGallery = { qrImagePicker.launch("image/*") },
                    onClose = { showScanner = false },
                )
            }
        }

        // Dialogs
        if (showAddDialog) {
            TokenEditDialog(
                existing = editingItem,
                pendingAvatarDataUrl = pendingAvatar,
                onPickAvatar = { avatarPicker.launch("image/*") },
                onClearPendingAvatar = { pendingAvatar = "" },
                onSave = { token ->
                    runCatching {
                        repo.upsertToken(token)
                        refreshState()
                        triggerBackgroundPush()
                        showAddDialog = false
                        toast(if (editingItem != null) "已保存修改" else "已添加新令牌")
                    }.onFailure { toast(it.message ?: "保存失败") }
                },
                onImportUriText = { txt -> showAddDialog = false; ingestUriText(txt) },
                onDismiss = { showAddDialog = false },
            )
        }

        actionTarget?.let { target ->
            val snap = runCatching { OtpEngine.computeSnapshot(target, nowSec) }.getOrNull()
            TokenActionDialog(
                item = target,
                onCopy = { if (snap != null) { copyToClipboard("TokiKey", snap.code); toast("已复制 ${snap.code}") } },
                onNextHotp = { repo.incrementHotp(target.id); refreshState(); triggerBackgroundPush() },
                onTogglePin = { repo.togglePin(target.id); refreshState(); triggerBackgroundPush() },
                onEdit = { editingItem = target; pendingAvatar = null; showAddDialog = true },
                onSaveSingleBackup = {
                    val safe = target.issuer.ifBlank { target.account.ifBlank { "token" } }.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                    pendingExportText = VaultCrypto.makePlaintextVault(listOf(target)).toJsonString()
                    saveFileLauncher.launch("tokikey-$safe.tokivault.json")
                },
                onShowQr = {
                    val uri = UriCodec.formatOtpAuthUri(target)
                    qrPreview = (target.issuer.ifBlank { "令牌二维码" }) to listOf(uri to QrHelper.renderQrBitmap(uri))
                },
                onDelete = { repo.softDelete(target.id); refreshState(); triggerBackgroundPush(); toast("已移入最近删除，可随时恢复") },
                onDismiss = { actionTarget = null },
            )
        }

        qrPreview?.let { (title, list) ->
            QrDisplayDialog(
                title = title,
                entries = list,
                onCopyUri = { copyToClipboard("otpauth", it, sensitive = true); toast("已复制链接") },
                onDismiss = { qrPreview = null },
            )
        }

        if (showAppearance) {
            val screenW = LocalConfiguration.current.screenWidthDp
            val dialogMaxCols = when {
                screenW >= 840 -> 5
                screenW >= 600 -> 4
                else -> 3
            }
            AppearanceDialog(
                settings = settings,
                maxColumns = dialogMaxCols,
                onUpdate = { repo.updateSettings(it); refreshState() },
                onPickWallpaper = { wallpaperPicker.launch("image/*") },
                onClearWallpaper = {
                    repo.wallpaperFile.delete()
                    wallpaperBmp = null
                    repo.updateSettings(settings.copy(hasWallpaper = false))
                    refreshState()
                    toast("已清除壁纸")
                },
                onDismiss = { showAppearance = false },
            )
        }

        if (showIo) {
            ImportExportDialog(
                onImportFile = { showIo = false; openFileLauncher.launch(arrayOf("*/*")) },
                onExportPlainUris = {
                    showIo = false
                    pendingExportText = repo.items.filter { !it.deleted }.joinToString("\n") { UriCodec.formatOtpAuthUri(it) }
                    saveFileLauncher.launch("tokikey-plain-uris.txt")
                },
                onExportPlainJson = {
                    showIo = false
                    pendingExportText = VaultCrypto.makePlaintextVault(repo.items.filter { !it.deleted }).toJsonString()
                    saveFileLauncher.launch("tokikey-plain-backup.tokivault.json")
                },
                onExportEncryptedVault = { pass ->
                    showIo = false
                    pendingExportText = VaultCrypto.makeEncryptedVault(repo.items.filter { !it.deleted }, pass).toJsonString()
                    saveFileLauncher.launch("tokikey-encrypted-backup.tokivault")
                },
                onExportGoogleMigration = {
                    showIo = false
                    val uris = UriCodec.exportGoogleMigrationUris(repo.items, 8)
                    if (uris.isEmpty()) toast("没有可导出为 Google 迁移码的条目")
                    else qrPreview = "Google 迁移二维码" to uris.map { it to QrHelper.renderQrBitmap(it) }
                },
                onDismiss = { showIo = false },
            )
        }

        if (showPrivacyPrefs) {
            PrivacyAndPrefsDialog(
                settings = settings,
                encryptedOnDisk = encryptedOnDisk,
                onUpdateSettings = { next ->
                    repo.updateSettings(next)
                    onFlagSecureChanged(next.flagSecure)
                    refreshState()
                },
                onSetEncryption = { enable, pass ->
                    runCatching { repo.setEncryptionMode(enable, pass); refreshState() }
                        .onSuccess { toast(if (enable) "已启用本地主密码加密" else "已切换为本地免密模式") }
                        .onFailure { toast(it.message ?: "切换失败") }
                },
                onDismiss = { showPrivacyPrefs = false },
            )
        }

        if (showCloudSync) {
            CloudSyncDialog(
                settings = settings,
                pairOverride = pairOverride,
                syncStatusText = syncStatus,
                onUpdateSettings = { next ->
                    repo.updateSettings(next)
                    refreshState()
                },
                onTestServer = { url ->
                    syncStatus = "正在连接服务端…"
                    scope.launch {
                        val res = withContext(Dispatchers.IO) { runCatching { SyncClient.checkTimeSkewMs(url) } }
                        res.onSuccess { skew ->
                            syncStatus = "连接成功，本机与服务端时间差 ${"%.2f".format(skew / 1000.0)} 秒"
                        }.onFailure { syncStatus = "连接失败：${it.message}" }
                    }
                },
                onSyncNow = { cfg, pass ->
                    syncStatus = "正在同步…"
                    scope.launch {
                        val effPass = pass ?: repo.currentPassphrase()
                        val res = withContext(Dispatchers.IO) { runCatching { SyncClient.runSync(cfg, repo.items, effPass) } }
                        res.onSuccess { out ->
                            if (!out.skippedNoop) {
                                repo.saveItems(out.mergedItems)
                                val act = if (out.accepted > 0) "sync_push" else "sync_pull"
                                repo.recordChange(act, out.summary)
                            }
                            repo.updateSettings(repo.settings.copy(sync = out.updatedConfig))
                            refreshState()
                            syncStatus = if (out.skippedNoop) {
                                "已是最新（版本 #${out.latestRev}），内容一致已跳过上下行"
                            } else {
                                "${out.summary}（版本 #${out.latestRev}）"
                            }
                            toast(if (out.skippedNoop) "内容一致，无需同步" else "同步成功（版本 #${out.latestRev}）")
                        }.onFailure {
                            syncStatus = "同步失败：${it.message}"
                            toast("同步失败：${it.message}")
                        }
                    }
                },
                onOpenChangeLogs = { showChangeLogs = true },
                onDismiss = { showCloudSync = false; pairOverride = null },
            )
        }

        if (showChangeLogs) {
            ChangeLogsDialog(
                logs = repo.changeLogs,
                onClear = { repo.clearChangeLogs(); showChangeLogs = false; toast("已清空本机变更记录") },
                onDismiss = { showChangeLogs = false },
            )
        }

        if (showTrash) {
            TrashRecoveryDialog(
                deletedItems = items.filter { it.deleted }.sortedByDescending { it.updatedAtMs },
                onRestore = { id ->
                    repo.restoreDeleted(id)
                    refreshState()
                    triggerBackgroundPush()
                    toast("已恢复该令牌")
                },
                onPurge = { id ->
                    repo.purgeDeleted(id)
                    refreshState()
                },
                onDismiss = { showTrash = false },
            )
        }

        pendingRemoteUpdate?.let { (remoteRev, localRev) ->
            RemoteUpdatePromptDialog(
                remoteRev = remoteRev,
                localRev = localRev,
                onConfirm = { neverAsk ->
                    pendingRemoteUpdate = null
                    scope.launch {
                        val baseCfg = if (neverAsk) repo.settings.sync.copy(autoSyncSilent = true) else repo.settings.sync
                        if (neverAsk) {
                            repo.updateSettings(repo.settings.copy(sync = baseCfg))
                            refreshState()
                        }
                        val res = withContext(Dispatchers.IO) {
                            runCatching { SyncClient.runSync(baseCfg, repo.items, repo.currentPassphrase()) }
                        }
                        res.onSuccess { out ->
                            repo.saveItems(out.mergedItems)
                            repo.updateSettings(repo.settings.copy(sync = out.updatedConfig))
                            refreshState()
                            toast("已更新到云端最新版本 #${out.latestRev}")
                        }.onFailure { toast("更新失败：${it.message}") }
                    }
                },
                onDismiss = { pendingRemoteUpdate = null },
            )
        }

        if (showUpdateDialog) {
            val selectedCh = UpdateChannel.fromId(settings.updateChannel)
            val readyFile = downloadedApkFile?.takeIf { it.exists() }
            AppUpdateDialog(
                checking = checkingUpdate,
                selectedChannel = selectedCh,
                info = updateInfo,
                errorMessage = updateError,
                downloading = downloadingApk,
                downloadedBytes = downloadedBytes,
                downloadTotalBytes = downloadTotalBytes,
                downloadedReady = readyFile != null,
                downloadStatusText = downloadStatusNote,
                onSelectChannel = { nextCh ->
                    downloadedApkFile = null
                    downloadStatusNote = null
                    repo.updateSettings(repo.settings.copy(updateChannel = nextCh.id))
                    refreshState()
                    runGitHubUpdateCheck(manual = true, channelOverride = nextCh)
                },
                onDownloadAndInstall = { info -> startInAppApkDownload(info) },
                onCancelDownload = { apkDownloadJob?.cancel(); downloadingApk = false },
                onInstallReadyApk = { if (readyFile != null) triggerApkInstall(readyFile) },
                onRetry = { runGitHubUpdateCheck(manual = true) },
                onOpenUrl = { url -> openExternalUrl(url) },
                onDismiss = { showUpdateDialog = false },
            )
        }

        pendingImportEncrypted?.let { raw ->
            var pass by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { pendingImportEncrypted = null },
                title = { Text("输入加密备份密码", fontSize = 16.sp) },
                text = {
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it },
                        label = { Text("备份密码") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                },
                confirmButton = {
                    Button(onClick = {
                        runCatching {
                            val vf = VaultFile.fromJsonString(raw)
                            val added = repo.mergeIncoming(VaultCrypto.openVault(vf, pass))
                            refreshState()
                            pendingImportEncrypted = null
                            toast("解密并导入完成（新增 $added 条）")
                        }.onFailure { toast(it.message ?: "密码错误") }
                    }) { Text("解密导入") }
                },
                dismissButton = { TextButton(onClick = { pendingImportEncrypted = null }) { Text("取消") } },
            )
        }
    }
}

@Composable
private fun UnlockGate(
    needsPassword: Boolean,
    needsBiometric: Boolean,
    palette: cn.tokikey.android.ui.BlinkPalette,
    onUnlockPassword: (String) -> Unit,
    onPromptBiometric: () -> Unit,
) {
    var pass by remember { mutableStateOf("") }
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(painterResource(R.drawable.tokikey_logo), contentDescription = "时之钥", modifier = Modifier.size(80.dp))
            Spacer(Modifier.height(12.dp))
            Text("解锁时之钥", color = palette.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(14.dp))
            if (needsPassword) {
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = { Text("输入主密码") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                Button(onClick = { onUnlockPassword(pass) }, modifier = Modifier.fillMaxWidth()) { Text("解锁保险库") }
            }
            if (needsBiometric) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onPromptBiometric, modifier = Modifier.fillMaxWidth()) { Text("指纹 / 面容验证") }
            }
        }
    }
}
