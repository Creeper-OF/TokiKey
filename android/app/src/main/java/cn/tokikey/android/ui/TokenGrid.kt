package cn.tokikey.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.tokikey.android.core.CodeSnapshot
import cn.tokikey.android.core.OtpEngine
import cn.tokikey.android.core.TokenItem
import cn.tokikey.android.core.TokenType
import cn.tokikey.android.data.QrHelper
import kotlin.math.abs

private val FALLBACK_COLORS = listOf(
    Color(0xFF4A7BD9), Color(0xFF7C62D6), Color(0xFF2C9B84), Color(0xFFC97D32),
    Color(0xFFC75A7E), Color(0xFF4886A8), Color(0xFF6C7A96), Color(0xFF558B5B),
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TokenGrid(
    items: List<Pair<TokenItem, CodeSnapshot>>,
    columns: Int,
    avatarOnly: Boolean,
    showNextCode: Boolean,
    copiedId: String?,
    palette: BlinkPalette,
    onTapCopy: (TokenItem, CodeSnapshot) -> Unit,
    onLongPress: (TokenItem) -> Unit,
    onHotpStep: (TokenItem) -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val effectiveCols = columns.coerceIn(1, 5)
        val isWide = maxWidth >= 600.dp
        val padH = if (isWide) 18.dp else 12.dp
        val gap = if (isWide) 12.dp else 8.dp
        val cardWidthDp = (maxWidth - padH * 2 - gap * (effectiveCols - 1)) / effectiveCols
        val isCompactCard = cardWidthDp < 165.dp
        val isMediumCard = cardWidthDp < 235.dp

        LazyVerticalGrid(
            columns = GridCells.Fixed(effectiveCols),
            contentPadding = PaddingValues(start = padH, end = padH, top = if (isWide) 10.dp else 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(gap),
            horizontalArrangement = Arrangement.spacedBy(gap),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(items, key = { it.first.id }) { (item, snap) ->
                val isTimed = item.tokenType != TokenType.HOTP && snap.period > 0
                val expiring = isTimed && snap.remainingSec <= 5
                val borderColor = when {
                    copiedId == item.id -> palette.ok
                    else -> palette.cardBorder
                }
                val codeColor = if (expiring) palette.danger else palette.textPrimary
                val avatarImage = remember(item.icon) { QrHelper.decodeDataUrlBitmap(item.icon)?.asImageBitmap() }
                val fallbackLabel = item.issuer.ifBlank { item.account.ifBlank { "T" } }
                val fallbackBg = remember(fallbackLabel) {
                    FALLBACK_COLORS[abs(fallbackLabel.hashCode()) % FALLBACK_COLORS.size]
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.card)
                        .border(1.dp, borderColor, RoundedCornerShape(12.dp))
                        .combinedClickable(
                            onClick = { onTapCopy(item, snap) },
                            onLongClick = { onLongPress(item) },
                        )
                        .padding(
                            horizontal = if (isCompactCard) 8.dp else 12.dp,
                            vertical = if (isCompactCard) 9.dp else 11.dp,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Avatar
                    val avatarSize = when {
                        isCompactCard -> 32.dp
                        isMediumCard -> 38.dp
                        else -> 42.dp
                    }
                    Box(
                        modifier = Modifier
                            .size(avatarSize)
                            .clip(RoundedCornerShape(10.dp))
                            .background(fallbackBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (avatarImage != null) {
                            Image(
                                bitmap = avatarImage,
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                        } else {
                            Text(
                                fallbackLabel.take(2).uppercase(),
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = if (isCompactCard) 11.sp else 14.sp,
                            )
                        }
                    }

                    Spacer(Modifier.width(if (isCompactCard) 7.dp else 11.dp))

                    // Nickname (optional) + Code
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                        if (!avatarOnly) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                if (item.pinned) {
                                    Box(Modifier.size(5.dp).clip(CircleShape).background(palette.accent))
                                }
                                Text(
                                    text = item.issuer.ifBlank { item.account.ifBlank { "未命名" } },
                                    color = palette.textSecondary,
                                    fontSize = if (isCompactCard) 10.5.sp else 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Text(
                            text = OtpEngine.formatCodeDisplay(snap.code, item.tokenType),
                            color = codeColor,
                            style = TextStyle(
                                fontSize = when {
                                    isCompactCard -> 15.sp
                                    isMediumCard -> 19.sp
                                    avatarOnly -> 24.sp
                                    else -> 22.sp
                                },
                                fontWeight = FontWeight.Bold,
                                fontFeatureSettings = "tnum",
                                letterSpacing = 0.8.sp,
                            ),
                            maxLines = 1,
                        )
                        if (showNextCode && expiring && snap.nextCode != null && !isCompactCard) {
                            Text(
                                text = "下一码 ${OtpEngine.formatCodeDisplay(snap.nextCode, item.tokenType)}",
                                color = palette.textSecondary,
                                fontSize = 10.5.sp,
                                maxLines = 1,
                            )
                        }
                    }

                    if (!isCompactCard) {
                        if (isTimed) {
                            CountdownRing(
                                remaining = snap.remainingSec,
                                period = snap.period,
                                color = if (expiring) palette.danger else palette.accent,
                                trackColor = palette.cardBorder,
                                textColor = palette.textSecondary,
                            )
                        } else {
                            IconButton(onClick = { onHotpStep(item) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "下一码", tint = palette.accent, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CountdownRing(
    remaining: Long,
    period: Long,
    color: Color,
    trackColor: Color,
    textColor: Color,
) {
    val sweep = (remaining.toFloat() / period.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f) * 360f
    Box(modifier = Modifier.size(32.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(30.dp)) {
            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                style = Stroke(width = 2.6.dp.toPx()),
            )
            drawArc(
                color = color,
                startAngle = -90f,
                sweepAngle = sweep,
                useCenter = false,
                style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round),
            )
        }
        Text(
            text = remaining.toString(),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = textColor,
        )
    }
}
