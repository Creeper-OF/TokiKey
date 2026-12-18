package cn.tokikey.android.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.tokikey.android.core.BrandIconResolver
import cn.tokikey.android.core.HashAlgorithm
import cn.tokikey.android.core.OtpEngine
import cn.tokikey.android.core.TokenItem
import cn.tokikey.android.core.TokenType

@Composable
fun TokenEditDialog(
    existing: TokenItem?,
    pendingAvatarDataUrl: String?,
    onPickAvatar: () -> Unit,
    onClearPendingAvatar: () -> Unit,
    onSave: (TokenItem) -> Unit,
    onImportUriText: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val isEdit = existing != null
    var tab by remember { mutableStateOf(0) } // 0=Manual, 1=Paste URI
    var issuer by remember { mutableStateOf(existing?.issuer ?: "") }
    var account by remember { mutableStateOf(existing?.account ?: "") }
    var secret by remember { mutableStateOf(existing?.secret ?: "") }
    var group by remember { mutableStateOf(existing?.group ?: "") }
    var type by remember { mutableStateOf(existing?.tokenType ?: TokenType.TOTP) }
    var algo by remember { mutableStateOf(existing?.algorithm ?: HashAlgorithm.SHA1) }
    var digits by remember { mutableStateOf((existing?.digits ?: 6).toString()) }
    var period by remember { mutableStateOf((existing?.period ?: 30L).toString()) }
    var counter by remember { mutableStateOf((existing?.counter ?: 0L).toString()) }
    var showAdvanced by remember { mutableStateOf(false) }
    var uriText by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val effectiveIcon = pendingAvatarDataUrl ?: existing?.icon ?: ""
    val hasCustomIcon = BrandIconResolver.hasCustomAvatar(effectiveIcon)
    val matchedBrand = remember(issuer, account, group, type, hasCustomIcon) {
        if (hasCustomIcon) null else BrandIconResolver.resolve(issuer, account, group, type)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isEdit) "修改令牌" else "添加令牌", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!isEdit) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text("手动填写") })
                        FilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text("粘贴链接") })
                    }
                }

                if (!isEdit && tab == 1) {
                    OutlinedTextField(
                        value = uriText,
                        onValueChange = { uriText = it },
                        label = { Text("otpauth:// 或 otpauth-migration://") },
                        minLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    // Custom Avatar Row (auto-matches brand icon unless user uploads custom avatar)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TokenAvatar(
                            issuer = issuer.ifBlank { "头" },
                            account = account,
                            group = group,
                            tokenType = type,
                            customIconDataUrl = effectiveIcon,
                            size = 52.dp,
                            cornerRadius = 12.dp,
                            fallbackFontSize = 16.sp,
                            modifier = Modifier
                                .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(12.dp))
                                .clickable(onClick = onPickAvatar),
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = onPickAvatar) { Text("上传头像", fontSize = 12.sp) }
                                if (hasCustomIcon) {
                                    TextButton(onClick = onClearPendingAvatar) { Text("恢复自动", fontSize = 12.sp) }
                                }
                            }
                            Text(
                                when {
                                    hasCustomIcon -> "已使用自定义头像（随备份和同步保存）"
                                    matchedBrand != null -> "已自动匹配「${matchedBrand.displayName}」图标 · 可上传自定义"
                                    else -> "未上传时按服务名/账号自动匹配内置品牌图标"
                                },
                                fontSize = 11.sp,
                                color = Color.Gray,
                            )
                        }
                    }

                    OutlinedTextField(value = issuer, onValueChange = { issuer = it }, label = { Text("昵称 / 服务名") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = account, onValueChange = { account = it }, label = { Text("账号（可选）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = secret, onValueChange = { secret = it }, label = { Text("Base32 密钥") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = group, onValueChange = { group = it }, label = { Text("分组（可选）") }, singleLine = true, modifier = Modifier.fillMaxWidth())

                    TextButton(onClick = { showAdvanced = !showAdvanced }) {
                        Text(if (showAdvanced) "收起高级参数 ▲" else "高级参数（默认 TOTP/SHA1/6位/30s）▼", fontSize = 12.sp)
                    }
                    if (showAdvanced) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TokenType.entries.forEach { t ->
                                FilterChip(selected = type == t, onClick = { type = t }, label = { Text(t.wire.uppercase(), fontSize = 11.sp) })
                            }
                        }
                        if (type != TokenType.STEAM) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                HashAlgorithm.entries.forEach { a ->
                                    FilterChip(selected = algo == a, onClick = { algo = a }, label = { Text(a.wire, fontSize = 11.sp) })
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(value = digits, onValueChange = { digits = it }, label = { Text("位数") }, singleLine = true, modifier = Modifier.weight(1f))
                                OutlinedTextField(
                                    value = if (type == TokenType.HOTP) counter else period,
                                    onValueChange = { if (type == TokenType.HOTP) counter = it else period = it },
                                    label = { Text(if (type == TokenType.HOTP) "计数器" else "周期(秒)") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
                if (errorMsg != null) {
                    Text(errorMsg!!, color = Color(0xFFE84545), fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (!isEdit && tab == 1) {
                    if (uriText.isBlank()) {
                        errorMsg = "请粘贴链接"
                        return@Button
                    }
                    onImportUriText(uriText)
                    return@Button
                }
                val cleanSecret = OtpEngine.normalizeBase32(secret)
                val valid = runCatching { OtpEngine.decodeBase32(cleanSecret) }.isSuccess
                if (!valid) {
                    errorMsg = "Base32 密钥格式无效"
                    return@Button
                }
                val base = existing ?: TokenItem()
                onSave(
                    base.copy(
                        issuer = issuer.trim(),
                        account = account.trim(),
                        secret = cleanSecret,
                        tokenType = type,
                        algorithm = if (type == TokenType.STEAM) HashAlgorithm.SHA1 else algo,
                        digits = if (type == TokenType.STEAM) 5 else (digits.toIntOrNull()?.coerceIn(4, 10) ?: 6),
                        period = if (type == TokenType.STEAM) 30L else (period.toLongOrNull()?.coerceAtLeast(5L) ?: 30L),
                        counter = counter.toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
                        group = group.trim(),
                        icon = effectiveIcon,
                    )
                )
            }) { Text(if (isEdit) "保存" else "添加") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
fun TokenActionDialog(
    item: TokenItem,
    onCopy: () -> Unit,
    onNextHotp: () -> Unit,
    onTogglePin: () -> Unit,
    onEdit: () -> Unit,
    onSaveSingleBackup: () -> Unit,
    onShowQr: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(item.issuer.ifBlank { item.account.ifBlank { "令牌操作" } }, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ActionMenuItem("复制当前验证码", onClick = { onDismiss(); onCopy() })
                if (item.tokenType == TokenType.HOTP) {
                    ActionMenuItem("刷新下一码 (#${item.counter + 1})", onClick = { onDismiss(); onNextHotp() })
                }
                ActionMenuItem(if (item.pinned) "取消星标置顶" else "星标置顶", onClick = { onDismiss(); onTogglePin() })
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                ActionMenuItem("修改令牌（昵称 / 头像 / 密钥）", onClick = { onDismiss(); onEdit() })
                ActionMenuItem("保存此令牌备份 (.json)", onClick = { onDismiss(); onSaveSingleBackup() })
                ActionMenuItem("查看二维码 / 复制链接", onClick = { onDismiss(); onShowQr() })
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                ActionMenuItem("删除令牌", danger = true, onClick = { onDismiss(); onDelete() })
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
private fun ActionMenuItem(label: String, danger: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 11.dp),
    ) {
        Text(label, color = if (danger) Color(0xFFE84545) else Color.Unspecified, fontSize = 14.sp)
    }
}

@Composable
fun QrDisplayDialog(
    title: String,
    entries: List<Pair<String, Bitmap>>,
    onCopyUri: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var index by remember { mutableStateOf(0) }
    val safeIdx = index.coerceIn(0, (entries.size - 1).coerceAtLeast(0))
    val current = entries.getOrNull(safeIdx)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (entries.size > 1) "$title (${safeIdx + 1}/${entries.size})" else title,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                if (current != null) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White)
                            .padding(10.dp),
                    ) {
                        Image(current.second.asImageBitmap(), contentDescription = "QR", modifier = Modifier.size(220.dp))
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("任意支持 otpauth 协议的验证器均可扫描，绝不捆绑", fontSize = 12.sp, color = Color.Gray)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (entries.size > 1) {
                            OutlinedButton(onClick = { index = (safeIdx - 1 + entries.size) % entries.size }) { Text("上一批") }
                            OutlinedButton(onClick = { index = (safeIdx + 1) % entries.size }) { Text("下一批") }
                        }
                        OutlinedButton(onClick = { onCopyUri(current.first) }) { Text("复制链接") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
    )
}
