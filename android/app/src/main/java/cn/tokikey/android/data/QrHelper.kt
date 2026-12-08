package cn.tokikey.android.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.util.Base64
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import java.io.ByteArrayOutputStream

object QrHelper {
    fun renderQrBitmap(content: String, sizePx: Int = 560): Bitmap {
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
        val pixels = IntArray(sizePx * sizePx)
        for (y in 0 until sizePx) {
            val off = y * sizePx
            for (x in 0 until sizePx) {
                pixels[off + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
            }
        }
        return Bitmap.createBitmap(pixels, sizePx, sizePx, Bitmap.Config.ARGB_8888)
    }

    /**
     * Hardened QR bitmap decoder: composites transparent PNGs onto white,
     * pads quiet zone, tries Hybrid + GlobalHistogram + multi-scale + TryHarder/AlsoInverted.
     */
    fun decodeQrFromBitmap(src: Bitmap): String? {
        val padded = padOnWhite(src, 28)

        // Pass 1: Bundled offline ML Kit barcode scanner (handles logos, skew, blur, Moire)
        runCatching {
            val client = BarcodeScanning.getClient(
                BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
            )
            try {
                val res = Tasks.await(client.process(InputImage.fromBitmap(padded, 0)))
                val mlText = res.firstNotNullOfOrNull { it.rawValue?.takeIf(String::isNotBlank) }
                if (mlText != null) return mlText
            } finally {
                client.close()
            }
        }

        // Pass 2: Hardened multi-scale ZXing fallback
        val candidates = mutableListOf(padded)
        val maxSide = maxOf(src.width, src.height)
        if (maxSide > 1200) {
            val scale = 960f / maxSide
            val scaled = Bitmap.createScaledBitmap(
                src,
                (src.width * scale).toInt().coerceAtLeast(64),
                (src.height * scale).toInt().coerceAtLeast(64),
                true,
            )
            candidates += padOnWhite(scaled, 24)
        } else if (maxSide < 360) {
            val scaled = Bitmap.createScaledBitmap(src, src.width * 2, src.height * 2, false)
            candidates += padOnWhite(scaled, 24)
        }

        val hints = mapOf(
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.ALSO_INVERTED to true,
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        )
        val reader = MultiFormatReader().apply { setHints(hints) }

        for (bmp in candidates) {
            val w = bmp.width
            val h = bmp.height
            val pixels = IntArray(w * h)
            bmp.getPixels(pixels, 0, w, 0, 0, w, h)
            val source = RGBLuminanceSource(w, h, pixels)
            for (binarizer in listOf(HybridBinarizer(source), GlobalHistogramBinarizer(source))) {
                val res = runCatching { reader.decodeWithState(BinaryBitmap(binarizer)).text }.getOrNull()
                if (!res.isNullOrBlank()) return res
            }
        }
        return null
    }

    private fun padOnWhite(src: Bitmap, pad: Int): Bitmap {
        val out = Bitmap.createBitmap(src.width + pad * 2, src.height + pad * 2, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(src, pad.toFloat(), pad.toFloat(), null)
        return out
    }

    fun encodeAvatarDataUrl(src: Bitmap, targetSize: Int = 128): String {
        val side = minOf(src.width, src.height)
        val sx = (src.width - side) / 2
        val sy = (src.height - side) / 2
        val cropped = Bitmap.createBitmap(src, sx, sy, side, side)
        val scaled = Bitmap.createScaledBitmap(cropped, targetSize, targetSize, true)
        val baos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 86, baos)
        val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
        return "data:image/jpeg;base64,$b64"
    }

    fun decodeDataUrlBitmap(dataUrl: String?): Bitmap? {
        if (dataUrl.isNullOrBlank() || !dataUrl.startsWith("data:image/")) return null
        val comma = dataUrl.indexOf(',')
        if (comma < 0) return null
        return runCatching {
            val raw = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT)
            BitmapFactory.decodeByteArray(raw, 0, raw.size)
        }.getOrNull()
    }
}
