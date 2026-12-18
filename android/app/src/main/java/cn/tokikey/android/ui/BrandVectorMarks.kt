package cn.tokikey.android.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import cn.tokikey.android.core.BrandMark
import kotlin.math.cos
import kotlin.math.sin

internal fun hasVectorMark(mark: BrandMark): Boolean = mark in VECTOR_MARKS

private val VECTOR_MARKS = setOf(
    BrandMark.GITHUB, BrandMark.GOOGLE, BrandMark.YOUTUBE, BrandMark.MICROSOFT,
    BrandMark.APPLE, BrandMark.CLOUDFLARE, BrandMark.STEAM, BrandMark.DISCORD,
    BrandMark.TELEGRAM, BrandMark.BILIBILI, BrandMark.X_TWITTER, BrandMark.GITLAB,
    BrandMark.AWS, BrandMark.BINANCE, BrandMark.OKX, BrandMark.COINBASE,
    BrandMark.PROTON, BrandMark.INSTAGRAM, BrandMark.REDDIT, BrandMark.TWITCH,
    BrandMark.NINTENDO, BrandMark.XBOX, BrandMark.VERCEL, BrandMark.DROPBOX,
    BrandMark.FIGMA, BrandMark.OPENAI, BrandMark.WECHAT, BrandMark.BITWARDEN,
    BrandMark.ONEPASSWORD, BrandMark.TAILSCALE, BrandMark.ROBLOX, BrandMark.FNOS,
)

internal fun DrawScope.drawBrandVectorMark(mark: BrandMark, fg: Color, bg: Color) {
    val w = size.width
    val h = size.height
    when (mark) {
        BrandMark.GITHUB -> {
            // Iconic Octocat head + cat ears + shoulders silhouette
            val head = Path().apply {
                moveTo(w * 0.25f, h * 0.44f)
                lineTo(w * 0.23f, h * 0.23f)
                lineTo(w * 0.37f, h * 0.32f)
                cubicTo(w * 0.45f, h * 0.29f, w * 0.55f, h * 0.29f, w * 0.63f, h * 0.32f)
                lineTo(w * 0.77f, h * 0.23f)
                lineTo(w * 0.75f, h * 0.44f)
                cubicTo(w * 0.81f, h * 0.53f, w * 0.77f, h * 0.69f, w * 0.61f, h * 0.72f)
                lineTo(w * 0.63f, h * 0.86f)
                lineTo(w * 0.37f, h * 0.86f)
                lineTo(w * 0.39f, h * 0.72f)
                cubicTo(w * 0.23f, h * 0.69f, w * 0.19f, h * 0.53f, w * 0.25f, h * 0.44f)
                close()
            }
            drawPath(head, fg)
            // Subtle tail accent
            val tail = Path().apply {
                moveTo(w * 0.38f, h * 0.78f)
                cubicTo(w * 0.27f, h * 0.81f, w * 0.26f, h * 0.72f, w * 0.20f, h * 0.71f)
            }
            drawPath(tail, fg, style = Stroke(width = w * 0.065f, cap = StrokeCap.Round))
        }

        BrandMark.GOOGLE -> {
            val st = w * 0.135f
            val inset = w * 0.23f
            val arcSize = Size(w - inset * 2, h - inset * 2)
            val tl = Offset(inset, inset)
            drawArc(Color(0xFFEA4335), -145f, 105f, false, tl, arcSize, style = Stroke(st, cap = StrokeCap.Butt))
            drawArc(Color(0xFFFBBC05), 145f, 70f, false, tl, arcSize, style = Stroke(st, cap = StrokeCap.Butt))
            drawArc(Color(0xFF34A853), 42f, 105f, false, tl, arcSize, style = Stroke(st, cap = StrokeCap.Butt))
            drawArc(Color(0xFF4285F4), -8f, 52f, false, tl, arcSize, style = Stroke(st, cap = StrokeCap.Butt))
            drawLine(Color(0xFF4285F4), Offset(w * 0.50f, h * 0.50f), Offset(w * 0.78f, h * 0.50f), strokeWidth = st)
        }

        BrandMark.YOUTUBE -> {
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(w * 0.16f, h * 0.26f),
                size = Size(w * 0.68f, h * 0.48f),
                cornerRadius = CornerRadius(w * 0.12f, w * 0.12f),
            )
            val tri = Path().apply {
                moveTo(w * 0.43f, h * 0.38f)
                lineTo(w * 0.63f, h * 0.50f)
                lineTo(w * 0.43f, h * 0.62f)
                close()
            }
            drawPath(tri, bg)
        }

        BrandMark.MICROSOFT -> {
            val g = w * 0.05f
            val s = w * 0.25f
            val x0 = w * 0.225f
            val y0 = h * 0.225f
            drawRect(Color(0xFFF25022), Offset(x0, y0), Size(s, s))
            drawRect(Color(0xFF7FBA00), Offset(x0 + s + g, y0), Size(s, s))
            drawRect(Color(0xFF00A4EF), Offset(x0, y0 + s + g), Size(s, s))
            drawRect(Color(0xFFFFB900), Offset(x0 + s + g, y0 + s + g), Size(s, s))
        }

        BrandMark.APPLE -> {
            val leaf = Path().apply {
                moveTo(w * 0.50f, h * 0.30f)
                quadraticTo(w * 0.52f, h * 0.18f, w * 0.62f, h * 0.17f)
                quadraticTo(w * 0.61f, h * 0.28f, w * 0.50f, h * 0.30f)
                close()
            }
            drawPath(leaf, fg)
            val body = Path().apply {
                moveTo(w * 0.50f, h * 0.35f)
                cubicTo(w * 0.35f, h * 0.30f, w * 0.22f, h * 0.42f, w * 0.24f, h * 0.58f)
                cubicTo(w * 0.26f, h * 0.72f, w * 0.37f, h * 0.83f, w * 0.45f, h * 0.82f)
                quadraticTo(w * 0.50f, h * 0.79f, w * 0.55f, h * 0.82f)
                cubicTo(w * 0.63f, h * 0.83f, w * 0.74f, h * 0.72f, w * 0.76f, h * 0.58f)
                cubicTo(w * 0.78f, h * 0.42f, w * 0.65f, h * 0.30f, w * 0.50f, h * 0.35f)
                close()
            }
            drawPath(body, fg)
            drawCircle(bg, radius = w * 0.11f, center = Offset(w * 0.77f, h * 0.51f))
        }

        BrandMark.CLOUDFLARE -> {
            drawCircle(fg, w * 0.16f, Offset(w * 0.50f, h * 0.45f))
            drawCircle(fg, w * 0.13f, Offset(w * 0.34f, h * 0.53f))
            drawCircle(fg, w * 0.13f, Offset(w * 0.66f, h * 0.54f))
            drawRoundRect(fg, Offset(w * 0.23f, h * 0.52f), Size(w * 0.54f, h * 0.15f), CornerRadius(w * 0.08f, w * 0.08f))
        }

        BrandMark.STEAM -> {
            drawCircle(fg, w * 0.15f, Offset(w * 0.63f, h * 0.38f), style = Stroke(w * 0.06f))
            drawCircle(fg, w * 0.06f, Offset(w * 0.63f, h * 0.38f))
            drawCircle(fg, w * 0.11f, Offset(w * 0.40f, h * 0.65f), style = Stroke(w * 0.055f))
            drawLine(fg, Offset(w * 0.56f, h * 0.45f), Offset(w * 0.45f, h * 0.58f), strokeWidth = w * 0.095f, cap = StrokeCap.Round)
            drawLine(fg, Offset(w * 0.18f, h * 0.55f), Offset(w * 0.38f, h * 0.64f), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
        }

        BrandMark.DISCORD -> {
            val head = Path().apply {
                moveTo(w * 0.27f, h * 0.31f)
                quadraticTo(w * 0.50f, h * 0.24f, w * 0.73f, h * 0.31f)
                cubicTo(w * 0.80f, h * 0.45f, w * 0.81f, h * 0.61f, w * 0.74f, h * 0.72f)
                lineTo(w * 0.62f, h * 0.68f)
                quadraticTo(w * 0.50f, h * 0.72f, w * 0.38f, h * 0.68f)
                lineTo(w * 0.26f, h * 0.72f)
                cubicTo(w * 0.19f, h * 0.61f, w * 0.20f, h * 0.45f, w * 0.27f, h * 0.31f)
                close()
            }
            drawPath(head, fg)
            drawCircle(bg, w * 0.065f, Offset(w * 0.39f, h * 0.52f))
            drawCircle(bg, w * 0.065f, Offset(w * 0.61f, h * 0.52f))
        }

        BrandMark.TELEGRAM -> {
            val plane = Path().apply {
                moveTo(w * 0.78f, h * 0.24f)
                lineTo(w * 0.19f, h * 0.48f)
                lineTo(w * 0.41f, h * 0.56f)
                lineTo(w * 0.68f, h * 0.35f)
                lineTo(w * 0.48f, h * 0.60f)
                lineTo(w * 0.66f, h * 0.76f)
                close()
            }
            drawPath(plane, fg)
        }

        BrandMark.BILIBILI -> {
            drawLine(fg, Offset(w * 0.34f, h * 0.20f), Offset(w * 0.43f, h * 0.31f), strokeWidth = w * 0.06f, cap = StrokeCap.Round)
            drawLine(fg, Offset(w * 0.66f, h * 0.20f), Offset(w * 0.57f, h * 0.31f), strokeWidth = w * 0.06f, cap = StrokeCap.Round)
            drawRoundRect(
                color = fg,
                topLeft = Offset(w * 0.19f, h * 0.31f),
                size = Size(w * 0.62f, h * 0.47f),
                cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
                style = Stroke(w * 0.065f),
            )
            drawLine(fg, Offset(w * 0.35f, h * 0.49f), Offset(w * 0.42f, h * 0.54f), strokeWidth = w * 0.065f, cap = StrokeCap.Round)
            drawLine(fg, Offset(w * 0.65f, h * 0.49f), Offset(w * 0.58f, h * 0.54f), strokeWidth = w * 0.065f, cap = StrokeCap.Round)
        }

        else -> drawBrandVectorMarkMore(mark, fg, bg)
    }
}

private fun DrawScope.drawBrandVectorMarkMore(mark: BrandMark, fg: Color, bg: Color) {
    val w = size.width
    val h = size.height
    when (mark) {
        BrandMark.X_TWITTER -> {
            drawLine(fg, Offset(w * 0.26f, h * 0.24f), Offset(w * 0.74f, h * 0.76f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
            drawLine(fg, Offset(w * 0.74f, h * 0.24f), Offset(w * 0.26f, h * 0.76f), strokeWidth = w * 0.085f, cap = StrokeCap.Round)
        }

        BrandMark.GITLAB -> {
            val fox = Path().apply {
                moveTo(w * 0.50f, h * 0.78f)
                lineTo(w * 0.20f, h * 0.48f)
                lineTo(w * 0.30f, h * 0.22f)
                lineTo(w * 0.40f, h * 0.46f)
                lineTo(w * 0.60f, h * 0.46f)
                lineTo(w * 0.70f, h * 0.22f)
                lineTo(w * 0.80f, h * 0.48f)
                close()
            }
            drawPath(fox, Color(0xFFFC6D26))
            val chin = Path().apply {
                moveTo(w * 0.50f, h * 0.78f)
                lineTo(w * 0.38f, h * 0.46f)
                lineTo(w * 0.62f, h * 0.46f)
                close()
            }
            drawPath(chin, Color(0xFFE24329))
        }

        BrandMark.AWS -> {
            val smile = Path().apply {
                moveTo(w * 0.22f, h * 0.56f)
                quadraticTo(w * 0.50f, h * 0.74f, w * 0.76f, h * 0.56f)
            }
            drawPath(smile, fg, style = Stroke(w * 0.08f, cap = StrokeCap.Round))
            drawLine(fg, Offset(w * 0.68f, h * 0.53f), Offset(w * 0.78f, h * 0.55f), strokeWidth = w * 0.07f, cap = StrokeCap.Round)
            drawLine(fg, Offset(w * 0.78f, h * 0.55f), Offset(w * 0.74f, h * 0.66f), strokeWidth = w * 0.07f, cap = StrokeCap.Round)
            val cube = Path().apply {
                moveTo(w * 0.50f, h * 0.24f)
                lineTo(w * 0.68f, h * 0.34f)
                lineTo(w * 0.50f, h * 0.44f)
                lineTo(w * 0.32f, h * 0.34f)
                close()
            }
            drawPath(cube, Color.White)
        }

        BrandMark.BINANCE -> {
            fun diamond(cx: Float, cy: Float, r: Float) {
                val p = Path().apply {
                    moveTo(cx, cy - r); lineTo(cx + r, cy); lineTo(cx, cy + r); lineTo(cx - r, cy); close()
                }
                drawPath(p, fg)
            }
            diamond(w * 0.50f, h * 0.50f, w * 0.11f)
            diamond(w * 0.24f, h * 0.50f, w * 0.08f)
            diamond(w * 0.76f, h * 0.50f, w * 0.08f)
            val top = Path().apply {
                moveTo(w * 0.34f, h * 0.38f); lineTo(w * 0.50f, h * 0.22f); lineTo(w * 0.66f, h * 0.38f)
            }
            val bot = Path().apply {
                moveTo(w * 0.34f, h * 0.62f); lineTo(w * 0.50f, h * 0.78f); lineTo(w * 0.66f, h * 0.62f)
            }
            drawPath(top, fg, style = Stroke(w * 0.08f, cap = StrokeCap.Square, join = StrokeJoin.Miter))
            drawPath(bot, fg, style = Stroke(w * 0.08f, cap = StrokeCap.Square, join = StrokeJoin.Miter))
        }

        BrandMark.OKX -> {
            val s = w * 0.18f
            val x0 = w * 0.23f
            val y0 = h * 0.23f
            drawRect(fg, Offset(x0, y0), Size(s, s))
            drawRect(fg, Offset(x0 + s * 2, y0), Size(s, s))
            drawRect(fg, Offset(x0 + s, y0 + s), Size(s, s))
            drawRect(fg, Offset(x0, y0 + s * 2), Size(s, s))
            drawRect(fg, Offset(x0 + s * 2, y0 + s * 2), Size(s, s))
        }

        BrandMark.COINBASE -> {
            drawArc(fg, 40f, 280f, false, Offset(w * 0.24f, h * 0.24f), Size(w * 0.52f, h * 0.52f), style = Stroke(w * 0.13f, cap = StrokeCap.Round))
        }

        BrandMark.PROTON -> {
            val shield = Path().apply {
                moveTo(w * 0.24f, h * 0.26f); lineTo(w * 0.76f, h * 0.26f); lineTo(w * 0.76f, h * 0.74f)
                lineTo(w * 0.24f, h * 0.74f); close()
            }
            drawPath(shield, fg.copy(alpha = 0.28f))
            val env = Path().apply {
                moveTo(w * 0.24f, h * 0.30f); lineTo(w * 0.52f, h * 0.54f); lineTo(w * 0.76f, h * 0.30f)
                lineTo(w * 0.76f, h * 0.74f); lineTo(w * 0.24f, h * 0.74f); close()
            }
            drawPath(env, fg)
        }

        BrandMark.INSTAGRAM -> {
            drawRoundRect(fg, Offset(w * 0.21f, h * 0.21f), Size(w * 0.58f, h * 0.58f), CornerRadius(w * 0.16f, w * 0.16f), style = Stroke(w * 0.075f))
            drawCircle(fg, w * 0.135f, Offset(w * 0.50f, h * 0.50f), style = Stroke(w * 0.075f))
            drawCircle(fg, w * 0.045f, Offset(w * 0.67f, h * 0.33f))
        }

        BrandMark.REDDIT -> {
            drawOval(fg, Offset(w * 0.22f, h * 0.38f), Size(w * 0.56f, h * 0.40f))
            drawLine(fg, Offset(w * 0.50f, h * 0.38f), Offset(w * 0.58f, h * 0.22f), strokeWidth = w * 0.055f, cap = StrokeCap.Round)
            drawLine(fg, Offset(w * 0.58f, h * 0.22f), Offset(w * 0.70f, h * 0.26f), strokeWidth = w * 0.055f, cap = StrokeCap.Round)
            drawCircle(fg, w * 0.06f, Offset(w * 0.73f, h * 0.27f))
            drawCircle(bg, w * 0.055f, Offset(w * 0.40f, h * 0.56f))
            drawCircle(bg, w * 0.055f, Offset(w * 0.60f, h * 0.56f))
        }

        BrandMark.TWITCH -> {
            val bubble = Path().apply {
                moveTo(w * 0.24f, h * 0.22f); lineTo(w * 0.78f, h * 0.22f); lineTo(w * 0.78f, h * 0.58f)
                lineTo(w * 0.64f, h * 0.72f); lineTo(w * 0.48f, h * 0.72f); lineTo(w * 0.36f, h * 0.82f)
                lineTo(w * 0.36f, h * 0.72f); lineTo(w * 0.24f, h * 0.72f); close()
            }
            drawPath(bubble, fg)
            drawRect(bg, Offset(w * 0.44f, h * 0.36f), Size(w * 0.07f, h * 0.18f))
            drawRect(bg, Offset(w * 0.59f, h * 0.36f), Size(w * 0.07f, h * 0.18f))
        }

        BrandMark.NINTENDO -> {
            drawRoundRect(fg, Offset(w * 0.22f, h * 0.22f), Size(w * 0.24f, h * 0.56f), CornerRadius(w * 0.11f, w * 0.11f), style = Stroke(w * 0.07f))
            drawCircle(fg, w * 0.055f, Offset(w * 0.34f, h * 0.39f))
            drawRoundRect(fg, Offset(w * 0.54f, h * 0.22f), Size(w * 0.24f, h * 0.56f), CornerRadius(w * 0.11f, w * 0.11f))
            drawCircle(bg, w * 0.055f, Offset(w * 0.66f, h * 0.56f))
        }

        BrandMark.XBOX -> {
            drawCircle(fg, w * 0.30f, Offset(w * 0.50f, h * 0.50f), style = Stroke(w * 0.07f))
            drawLine(fg, Offset(w * 0.30f, h * 0.30f), Offset(w * 0.70f, h * 0.70f), strokeWidth = w * 0.085f, cap = StrokeCap.Round)
            drawLine(fg, Offset(w * 0.70f, h * 0.30f), Offset(w * 0.30f, h * 0.70f), strokeWidth = w * 0.085f, cap = StrokeCap.Round)
        }

        BrandMark.VERCEL -> {
            val tri = Path().apply {
                moveTo(w * 0.50f, h * 0.23f); lineTo(w * 0.78f, h * 0.73f); lineTo(w * 0.22f, h * 0.73f); close()
            }
            drawPath(tri, fg)
        }

        BrandMark.DROPBOX -> {
            fun d(cx: Float, cy: Float) {
                val p = Path().apply {
                    moveTo(cx, cy - h * 0.10f); lineTo(cx + w * 0.15f, cy); lineTo(cx, cy + h * 0.10f); lineTo(cx - w * 0.15f, cy); close()
                }
                drawPath(p, fg)
            }
            d(w * 0.35f, h * 0.36f); d(w * 0.65f, h * 0.36f); d(w * 0.35f, h * 0.58f); d(w * 0.65f, h * 0.58f)
        }

        BrandMark.FIGMA -> {
            val r = w * 0.105f
            drawCircle(Color(0xFFF24E1E), r, Offset(w * 0.395f, h * 0.29f))
            drawCircle(Color(0xFFFF7262), r, Offset(w * 0.605f, h * 0.29f))
            drawCircle(Color(0xFFA259FF), r, Offset(w * 0.395f, h * 0.50f))
            drawCircle(Color(0xFF1ABCFE), r, Offset(w * 0.605f, h * 0.50f))
            drawCircle(Color(0xFF0ACF83), r, Offset(w * 0.395f, h * 0.71f))
        }

        BrandMark.OPENAI -> {
            val cx = w * 0.50f; val cy = h * 0.50f; val rad = w * 0.135f; val dist = w * 0.15f
            for (i in 0 until 6) {
                val ang = Math.toRadians((i * 60).toDouble())
                drawCircle(fg, rad, Offset((cx + cos(ang) * dist).toFloat(), (cy + sin(ang) * dist).toFloat()), style = Stroke(w * 0.055f))
            }
        }

        BrandMark.WECHAT -> {
            drawOval(fg, Offset(w * 0.18f, h * 0.25f), Size(w * 0.46f, h * 0.36f))
            drawOval(fg.copy(alpha = 0.88f), Offset(w * 0.38f, h * 0.44f), Size(w * 0.44f, h * 0.33f))
            drawCircle(bg, w * 0.038f, Offset(w * 0.34f, h * 0.40f))
            drawCircle(bg, w * 0.038f, Offset(w * 0.48f, h * 0.40f))
            drawCircle(bg, w * 0.035f, Offset(w * 0.54f, h * 0.58f))
            drawCircle(bg, w * 0.035f, Offset(w * 0.66f, h * 0.58f))
        }

        BrandMark.BITWARDEN -> {
            val sh = Path().apply {
                moveTo(w * 0.25f, h * 0.23f); lineTo(w * 0.75f, h * 0.23f); lineTo(w * 0.75f, h * 0.54f)
                cubicTo(w * 0.75f, h * 0.70f, w * 0.50f, h * 0.80f, w * 0.50f, h * 0.80f)
                cubicTo(w * 0.50f, h * 0.80f, w * 0.25f, h * 0.70f, w * 0.25f, h * 0.54f); close()
            }
            drawPath(sh, fg, style = Stroke(w * 0.07f))
            val half = Path().apply {
                moveTo(w * 0.50f, h * 0.25f); lineTo(w * 0.73f, h * 0.25f); lineTo(w * 0.73f, h * 0.53f)
                cubicTo(w * 0.73f, h * 0.67f, w * 0.50f, h * 0.77f, w * 0.50f, h * 0.77f); close()
            }
            drawPath(half, fg)
        }

        BrandMark.ONEPASSWORD -> {
            drawCircle(fg, w * 0.28f, Offset(w * 0.50f, h * 0.50f), style = Stroke(w * 0.09f))
            drawRoundRect(fg, Offset(w * 0.45f, h * 0.34f), Size(w * 0.10f, h * 0.32f), CornerRadius(w * 0.04f, w * 0.04f))
        }

        BrandMark.TAILSCALE -> {
            val r = w * 0.068f
            val coords = listOf(0.28f, 0.50f, 0.72f)
            for (row in 0..2) {
                for (col in 0..2) {
                    val bright = row == 1 || (row == 2 && col == 1)
                    drawCircle(fg.copy(alpha = if (bright) 1f else 0.30f), r, Offset(w * coords[col], h * coords[row]))
                }
            }
        }

        BrandMark.ROBLOX -> {
            rotate(15f) {
                drawRoundRect(fg, Offset(w * 0.25f, h * 0.25f), Size(w * 0.50f, h * 0.50f), CornerRadius(w * 0.05f, w * 0.05f))
                drawRect(bg, Offset(w * 0.43f, h * 0.43f), Size(w * 0.14f, h * 0.14f))
            }
        }

        BrandMark.FNOS -> {
            // Stylised bull horns + NAS center mark
            val horns = Path().apply {
                moveTo(w * 0.22f, h * 0.30f)
                quadraticTo(w * 0.28f, h * 0.52f, w * 0.50f, h * 0.48f)
                quadraticTo(w * 0.72f, h * 0.52f, w * 0.78f, h * 0.30f)
            }
            drawPath(horns, fg, style = Stroke(w * 0.09f, cap = StrokeCap.Round))
            drawRoundRect(fg, Offset(w * 0.30f, h * 0.50f), Size(w * 0.40f, h * 0.26f), CornerRadius(w * 0.08f, w * 0.08f))
            drawCircle(bg, w * 0.045f, Offset(w * 0.42f, h * 0.63f))
            drawCircle(bg, w * 0.045f, Offset(w * 0.58f, h * 0.63f))
        }

        else -> Unit
    }
}
