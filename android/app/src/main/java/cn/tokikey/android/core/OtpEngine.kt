package cn.tokikey.android.core

import java.nio.ByteBuffer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object OtpEngine {
    private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    private const val STEAM_ALPHABET = "23456789BCDFGHJKMNPQRTVWXY"

    fun normalizeBase32(input: String): String =
        input.filter { !it.isWhitespace() && it != '-' && it != '=' }.uppercase()

    fun decodeBase32(input: String): ByteArray {
        val cleaned = normalizeBase32(input)
        require(cleaned.isNotEmpty()) { "密钥不能为空" }
        val out = ByteArray((cleaned.length * 5) / 8)
        var buffer = 0
        var bitsLeft = 0
        var outIdx = 0
        for (ch in cleaned) {
            val v = BASE32_ALPHABET.indexOf(ch)
            require(v >= 0) { "无效的 Base32 字符: $ch" }
            buffer = (buffer shl 5) or v
            bitsLeft += 5
            if (bitsLeft >= 8) {
                bitsLeft -= 8
                out[outIdx++] = ((buffer shr bitsLeft) and 0xFF).toByte()
            }
        }
        return if (outIdx == out.size) out else out.copyOf(outIdx)
    }

    fun encodeBase32(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val sb = StringBuilder((bytes.size * 8 + 4) / 5)
        var buffer = 0
        var bitsLeft = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF)
            bitsLeft += 8
            while (bitsLeft >= 5) {
                bitsLeft -= 5
                sb.append(BASE32_ALPHABET[(buffer shr bitsLeft) and 0x1F])
            }
        }
        if (bitsLeft > 0) {
            sb.append(BASE32_ALPHABET[(buffer shl (5 - bitsLeft)) and 0x1F])
        }
        return sb.toString()
    }

    private fun hmacDigest(secret: ByteArray, counter: Long, algo: HashAlgorithm): ByteArray {
        val mac = Mac.getInstance(algo.jceName)
        mac.init(SecretKeySpec(secret, algo.jceName))
        val msg = ByteBuffer.allocate(8).putLong(counter).array()
        return mac.doFinal(msg)
    }

    private fun dynamicTruncate(digest: ByteArray): Int {
        val offset = digest.last().toInt() and 0x0F
        return ((digest[offset].toInt() and 0x7F) shl 24) or
            ((digest[offset + 1].toInt() and 0xFF) shl 16) or
            ((digest[offset + 2].toInt() and 0xFF) shl 8) or
            (digest[offset + 3].toInt() and 0xFF)
    }

    fun generateHotp(secretB32: String, counter: Long, algo: HashAlgorithm, digits: Int): String {
        require(digits in 4..10) { "不支持的位数: $digits" }
        val key = decodeBase32(secretB32)
        val digest = hmacDigest(key, counter, algo)
        val bin = dynamicTruncate(digest).toLong() and 0x7FFFFFFFL
        var mod = 1L
        repeat(digits) { mod *= 10L }
        return (bin % mod).toString().padStart(digits, '0')
    }

    fun generateTotp(
        secretB32: String,
        timestampSec: Long,
        period: Long,
        algo: HashAlgorithm,
        digits: Int,
    ): String {
        require(period > 0L) { "周期必须大于 0" }
        return generateHotp(secretB32, timestampSec / period, algo, digits)
    }

    fun generateSteam(secretB32: String, timestampSec: Long): String {
        val key = decodeBase32(secretB32)
        val digest = hmacDigest(key, timestampSec / 30L, HashAlgorithm.SHA1)
        var codePoint = dynamicTruncate(digest)
        val sb = StringBuilder(5)
        repeat(5) {
            sb.append(STEAM_ALPHABET[codePoint % 26])
            codePoint /= 26
        }
        return sb.toString()
    }

    fun computeSnapshot(item: TokenItem, timestampSec: Long): CodeSnapshot {
        return when (item.tokenType) {
            TokenType.HOTP -> CodeSnapshot(
                id = item.id,
                code = generateHotp(item.secret, item.counter, item.algorithm, item.digits),
                nextCode = null,
                remainingSec = 0L,
                period = 0L,
            )
            TokenType.STEAM -> {
                val period = 30L
                CodeSnapshot(
                    id = item.id,
                    code = generateSteam(item.secret, timestampSec),
                    nextCode = generateSteam(item.secret, timestampSec + period),
                    remainingSec = period - (timestampSec % period),
                    period = period,
                )
            }
            TokenType.TOTP -> {
                val period = if (item.period <= 0L) 30L else item.period
                CodeSnapshot(
                    id = item.id,
                    code = generateTotp(item.secret, timestampSec, period, item.algorithm, item.digits),
                    nextCode = generateTotp(item.secret, timestampSec + period, period, item.algorithm, item.digits),
                    remainingSec = period - (timestampSec % period),
                    period = period,
                )
            }
        }
    }

    fun formatCodeDisplay(code: String, type: TokenType): String {
        if (type == TokenType.STEAM) return code
        return when (code.length) {
            6 -> "${code.substring(0, 3)} ${code.substring(3)}"
            8 -> "${code.substring(0, 4)} ${code.substring(4)}"
            else -> code
        }
    }
}
