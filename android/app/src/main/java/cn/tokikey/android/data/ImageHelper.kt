package cn.tokikey.android.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.File
import java.io.FileOutputStream

/**
 * Memory-safe, HWUI-safe bitmap loader for wallpapers, avatars, and gallery QR photos.
 * Prevents OutOfMemoryError and RecordingCanvas (>100MB bitmap / >4096px texture) crashes on tablets.
 */
object ImageHelper {
    const val WALLPAPER_MAX_EDGE = 1920
    const val QR_MAX_EDGE = 2048
    const val AVATAR_SRC_MAX_EDGE = 512

    fun decodeSampledFromUri(context: Context, uri: Uri, maxEdge: Int): Bitmap? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val orientation = runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val opts = BitmapFactory.Options().apply {
            inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        return finalizeBitmap(raw, maxEdge, orientation)
    }

    fun decodeSampledFromFile(file: File, maxEdge: Int = WALLPAPER_MAX_EDGE): Bitmap? {
        if (!file.exists() || file.length() <= 0L) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val opts = BitmapFactory.Options().apply {
            inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        return finalizeBitmap(raw, maxEdge, orientation)
    }

    fun saveWallpaperSafely(context: Context, uri: Uri, destFile: File): Bitmap {
        val bmp = decodeSampledFromUri(context, uri, WALLPAPER_MAX_EDGE)
            ?: error("无法解码该图片，请选择常见 JPG/PNG/WebP 图片")
        writeWallpaperAtomic(bmp, destFile)
        return bmp
    }

    fun loadExistingWallpaperSafely(file: File): Bitmap? {
        if (!file.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val bmp = decodeSampledFromFile(file, WALLPAPER_MAX_EDGE) ?: return null
        // Auto-migrate oversized wallpaper files saved by earlier versions
        if (maxOf(bounds.outWidth, bounds.outHeight) > WALLPAPER_MAX_EDGE) {
            runCatching { writeWallpaperAtomic(bmp, file) }
        }
        return bmp
    }

    private fun writeWallpaperAtomic(bmp: Bitmap, destFile: File) {
        val tmp = File(destFile.parentFile, "${destFile.name}.tmp")
        FileOutputStream(tmp).use { out ->
            if (!bmp.compress(Bitmap.CompressFormat.JPEG, 86, out)) {
                error("压缩壁纸失败")
            }
            out.flush()
        }
        if (destFile.exists()) destFile.delete()
        if (!tmp.renameTo(destFile)) {
            tmp.copyTo(destFile, overwrite = true)
            tmp.delete()
        }
    }

    private fun computeSampleSize(width: Int, height: Int, maxEdge: Int): Int {
        var sample = 1
        val longest = maxOf(width, height)
        while (longest / (sample * 2) >= maxEdge) {
            sample *= 2
        }
        return sample.coerceAtLeast(1)
    }

    private fun finalizeBitmap(src: Bitmap, maxEdge: Int, orientation: Int): Bitmap {
        var current = src
        val longest = maxOf(current.width, current.height)
        if (longest > maxEdge) {
            val scale = maxEdge.toFloat() / longest.toFloat()
            val nw = (current.width * scale).toInt().coerceAtLeast(1)
            val nh = (current.height * scale).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(current, nw, nh, true)
            if (scaled !== current) current.recycle()
            current = scaled
        }

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
            else -> return current
        }
        val rotated = Bitmap.createBitmap(current, 0, 0, current.width, current.height, matrix, true)
        if (rotated !== current) current.recycle()
        return rotated
    }
}
