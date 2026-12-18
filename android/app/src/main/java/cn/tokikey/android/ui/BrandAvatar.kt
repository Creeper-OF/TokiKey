package cn.tokikey.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.tokikey.android.core.BrandIconResolver
import cn.tokikey.android.core.TokenType
import cn.tokikey.android.data.QrHelper
import kotlin.math.abs

private val FALLBACK_COLORS = listOf(
    Color(0xFF4A7BD9), Color(0xFF7C62D6), Color(0xFF2C9B84), Color(0xFFC97D32),
    Color(0xFFC75A7E), Color(0xFF4886A8), Color(0xFF6C7A96), Color(0xFF558B5B),
)

/**
 * Unified token avatar renderer:
 * 1. User-uploaded custom image (`data:image/...`) always takes top priority.
 * 2. Otherwise automatically matches a crisp offline brand emblem from issuer / account / group.
 * 3. Falls back to a deterministic colored monogram tile.
 */
@Composable
fun TokenAvatar(
    issuer: String,
    account: String,
    group: String = "",
    tokenType: TokenType = TokenType.TOTP,
    customIconDataUrl: String? = null,
    size: Dp = 38.dp,
    cornerRadius: Dp = 10.dp,
    fallbackFontSize: TextUnit = 14.sp,
    modifier: Modifier = Modifier,
) {
    val customImage = remember(customIconDataUrl) {
        if (BrandIconResolver.hasCustomAvatar(customIconDataUrl)) {
            QrHelper.decodeDataUrlBitmap(customIconDataUrl)?.asImageBitmap()
        } else null
    }
    val brand = remember(issuer, account, group, tokenType, customImage) {
        if (customImage != null) null else BrandIconResolver.resolve(issuer, account, group, tokenType)
    }
    val fallbackLabel = issuer.ifBlank { account.ifBlank { "T" } }
    val fallbackBg = remember(fallbackLabel) {
        FALLBACK_COLORS[abs(fallbackLabel.hashCode()) % FALLBACK_COLORS.size]
    }
    val shape = RoundedCornerShape(cornerRadius)

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(
                when {
                    customImage != null -> Color.Transparent
                    brand != null -> Color(brand.bgHex)
                    else -> fallbackBg
                }
            )
            .then(
                if (customImage == null && brand != null && brand.bgHex == 0xFFFFFFFFL) {
                    Modifier.border(1.dp, Color(0x24000000), shape)
                } else Modifier
            ),
        contentAlignment = Alignment.Center,
    ) {
        when {
            customImage != null -> {
                Image(
                    bitmap = customImage,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            brand != null && hasVectorMark(brand.mark) -> {
                val fg = Color(brand.fgHex)
                val bg = Color(brand.bgHex)
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawBrandVectorMark(brand.mark, fg, bg)
                }
            }
            brand != null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.White.copy(alpha = 0.14f), Color.Transparent)
                            )
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    val badge = brand.badgeText.ifBlank { brand.displayName.take(2).uppercase() }
                    val fontSp = when {
                        badge.length >= 3 -> (fallbackFontSize.value * 0.72f).sp
                        badge.length == 2 -> (fallbackFontSize.value * 0.88f).sp
                        else -> (fallbackFontSize.value * 1.15f).sp
                    }
                    Text(
                        text = badge,
                        color = Color(brand.fgHex),
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = fontSp,
                        maxLines = 1,
                    )
                }
            }
            else -> {
                Text(
                    text = fallbackLabel.take(2).uppercase(),
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = fallbackFontSize,
                    maxLines = 1,
                )
            }
        }
    }
}
