package cn.tokikey.android.core

import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64

object UriCodec {
    private fun urlDecode(s: String): String =
        URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8.name())

    private fun urlEncode(s: String): String =
        URLEncoder.encode(s, StandardCharsets.UTF_8.name()).replace("+", "%20")

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            val idx = pair.indexOf('=')
            val k = if (idx >= 0) pair.substring(0, idx) else pair
            val v = if (idx >= 0) pair.substring(idx + 1) else ""
            if (k.isNotEmpty()) map[urlDecode(k).lowercase()] = urlDecode(v)
        }
        return map
    }

    fun parseOtpAuthUri(raw: String, nowMs: Long = System.currentTimeMillis()): TokenItem {
        val uri = URI(raw.trim())
        require(uri.scheme.equals("otpauth", ignoreCase = true)) { "不是有效的 otpauth:// 链接" }
        val host = (uri.host ?: "").lowercase()
        var type = when (host) {
            "totp" -> TokenType.TOTP
            "hotp" -> TokenType.HOTP
            "steam" -> TokenType.STEAM
            else -> throw IllegalArgumentException("不支持的令牌类型: $host")
        }
        val params = parseQuery(uri.rawQuery)
        if (params["encoder"].equals("steam", ignoreCase = true)) {
            type = TokenType.STEAM
        }
        val secretRaw = params["secret"] ?: throw IllegalArgumentException("缺少 secret 参数")
        val secret = OtpEngine.normalizeBase32(secretRaw)
        OtpEngine.decodeBase32(secret)

        val label = urlDecode((uri.rawPath ?: "").trimStart('/'))
        val colon = label.indexOf(':')
        val labelIssuer = if (colon >= 0) label.substring(0, colon).trim() else ""
        val account = if (colon >= 0) label.substring(colon + 1).trim() else label.trim()
        val issuer = params["issuer"]?.trim()?.takeIf { it.isNotEmpty() } ?: labelIssuer

        val algo = if (type == TokenType.STEAM) HashAlgorithm.SHA1 else HashAlgorithm.fromWire(params["algorithm"])
        val digits = if (type == TokenType.STEAM) 5 else (params["digits"]?.toIntOrNull()?.takeIf { it in 4..10 } ?: 6)
        val period = if (type == TokenType.STEAM) 30L else (params["period"]?.toLongOrNull()?.takeIf { it > 0L } ?: 30L)
        val counter = params["counter"]?.toLongOrNull() ?: 0L

        return TokenItem(
            issuer = issuer,
            account = account,
            secret = secret,
            tokenType = type,
            algorithm = algo,
            digits = digits,
            period = period,
            counter = counter,
            createdAtMs = nowMs,
            updatedAtMs = nowMs,
        )
    }

    fun formatOtpAuthUri(item: TokenItem): String {
        val kind = if (item.tokenType == TokenType.HOTP) "hotp" else "totp"
        val label = when {
            item.issuer.isNotEmpty() && item.account.isNotEmpty() -> "${urlEncode(item.issuer)}:${urlEncode(item.account)}"
            item.account.isNotEmpty() -> urlEncode(item.account)
            else -> urlEncode(item.issuer)
        }
        val q = mutableListOf("secret=${OtpEngine.normalizeBase32(item.secret)}")
        if (item.issuer.isNotEmpty()) q += "issuer=${urlEncode(item.issuer)}"
        q += "algorithm=${item.algorithm.wire}"
        q += "digits=${item.digits}"
        when (item.tokenType) {
            TokenType.HOTP -> q += "counter=${item.counter}"
            TokenType.TOTP -> q += "period=${item.period}"
            TokenType.STEAM -> {
                q += "period=30"
                q += "encoder=steam"
            }
        }
        return "otpauth://$kind/$label?${q.joinToString("&")}"
    }

    // --- Google Authenticator otpauth-migration:// Protobuf codec ---
    private class Reader(private val buf: ByteArray) {
        var pos = 0
        fun hasMore() = pos < buf.size
        fun readVarint(): Long {
            var res = 0L
            var shift = 0
            while (pos < buf.size) {
                val b = buf[pos++].toInt() and 0xFF
                res = res or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return res
                shift += 7
            }
            throw IllegalArgumentException("Protobuf varint 截断")
        }
        fun readBytes(): ByteArray {
            val len = readVarint().toInt()
            require(len >= 0 && pos + len <= buf.size) { "Protobuf 长度越界" }
            val slice = buf.copyOfRange(pos, pos + len)
            pos += len
            return slice
        }
        fun skip(wire: Int) {
            when (wire) {
                0 -> readVarint()
                1 -> pos += 8
                2 -> readBytes()
                5 -> pos += 4
                else -> throw IllegalArgumentException("未知 Protobuf wire type: $wire")
            }
        }
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while (true) {
            var b = (v and 0x7FL).toInt()
            v = v ushr 7
            if (v != 0L) b = b or 0x80
            out.write(b)
            if (v == 0L) break
        }
    }

    private fun writeBytesField(out: ByteArrayOutputStream, field: Int, data: ByteArray) {
        if (data.isEmpty()) return
        writeVarint(out, ((field shl 3) or 2).toLong())
        writeVarint(out, data.size.toLong())
        out.write(data)
    }

    private fun writeVarintField(out: ByteArrayOutputStream, field: Int, value: Long) {
        if (value == 0L) return
        writeVarint(out, (field shl 3).toLong())
        writeVarint(out, value)
    }

    private fun decodeFlexibleBase64(raw: String): ByteArray {
        val clean = raw.filter { !it.isWhitespace() }.replace('-', '+').replace('_', '/')
        val padded = when (clean.length % 4) {
            2 -> "$clean=="
            3 -> "$clean="
            else -> clean
        }
        return Base64.getDecoder().decode(padded)
    }

    fun parseGoogleMigrationUri(raw: String, nowMs: Long = System.currentTimeMillis()): List<TokenItem> {
        val uri = URI(raw.trim())
        require(uri.scheme.equals("otpauth-migration", ignoreCase = true)) { "不是有效的 Google 迁移链接" }
        val data = parseQuery(uri.rawQuery)["data"] ?: throw IllegalArgumentException("缺少 data 参数")
        val bytes = decodeFlexibleBase64(data)
        val r = Reader(bytes)
        val out = mutableListOf<TokenItem>()
        while (r.hasMore()) {
            val tag = r.readVarint()
            val field = (tag ushr 3).toInt()
            val wire = (tag and 7L).toInt()
            if (field == 1 && wire == 2) {
                out += decodeOtpParam(r.readBytes(), nowMs)
            } else {
                r.skip(wire)
            }
        }
        return out
    }

    private fun decodeOtpParam(entry: ByteArray, nowMs: Long): TokenItem {
        val r = Reader(entry)
        var secret = ByteArray(0)
        var name = ""
        var issuer = ""
        var algo = HashAlgorithm.SHA1
        var digits = 6
        var type = TokenType.TOTP
        var counter = 0L
        while (r.hasMore()) {
            val tag = r.readVarint()
            val field = (tag ushr 3).toInt()
            val wire = (tag and 7L).toInt()
            when {
                field == 1 && wire == 2 -> secret = r.readBytes()
                field == 2 && wire == 2 -> name = String(r.readBytes(), StandardCharsets.UTF_8)
                field == 3 && wire == 2 -> issuer = String(r.readBytes(), StandardCharsets.UTF_8)
                field == 4 && wire == 0 -> algo = when (r.readVarint().toInt()) {
                    2 -> HashAlgorithm.SHA256
                    3 -> HashAlgorithm.SHA512
                    else -> HashAlgorithm.SHA1
                }
                field == 5 && wire == 0 -> digits = if (r.readVarint().toInt() == 2) 8 else 6
                field == 6 && wire == 0 -> type = if (r.readVarint().toInt() == 1) TokenType.HOTP else TokenType.TOTP
                field == 7 && wire == 0 -> counter = r.readVarint()
                else -> r.skip(wire)
            }
        }
        require(secret.isNotEmpty()) { "迁移条目缺少密钥" }
        val colon = name.indexOf(':')
        val parsedIssuer = if (colon >= 0 && issuer.isEmpty()) name.substring(0, colon).trim() else issuer
        val account = if (colon >= 0) name.substring(colon + 1).trim() else name.trim()
        return TokenItem(
            issuer = parsedIssuer,
            account = account,
            secret = OtpEngine.encodeBase32(secret),
            tokenType = type,
            algorithm = algo,
            digits = digits,
            counter = counter,
            createdAtMs = nowMs,
            updatedAtMs = nowMs,
        )
    }

    fun exportGoogleMigrationUris(items: List<TokenItem>, batchSize: Int = 8): List<String> {
        val active = items.filter { !it.deleted && it.tokenType != TokenType.STEAM }
        if (active.isEmpty()) return emptyList()
        val chunks = active.chunked(batchSize.coerceAtLeast(1))
        return chunks.mapIndexed { idx, chunk ->
            val payload = ByteArrayOutputStream()
            for (item in chunk) {
                val secretBytes = runCatching { OtpEngine.decodeBase32(item.secret) }.getOrNull() ?: continue
                val param = ByteArrayOutputStream()
                writeBytesField(param, 1, secretBytes)
                val label = when {
                    item.issuer.isNotEmpty() && item.account.isNotEmpty() -> "${item.issuer}:${item.account}"
                    item.account.isNotEmpty() -> item.account
                    else -> item.issuer
                }
                writeBytesField(param, 2, label.toByteArray(StandardCharsets.UTF_8))
                writeBytesField(param, 3, item.issuer.toByteArray(StandardCharsets.UTF_8))
                val algoId = when (item.algorithm) {
                    HashAlgorithm.SHA1 -> 1L
                    HashAlgorithm.SHA256 -> 2L
                    HashAlgorithm.SHA512 -> 3L
                }
                writeVarintField(param, 4, algoId)
                writeVarintField(param, 5, if (item.digits == 8) 2L else 1L)
                writeVarintField(param, 6, if (item.tokenType == TokenType.HOTP) 1L else 2L)
                writeVarintField(param, 7, item.counter)
                writeBytesField(payload, 1, param.toByteArray())
            }
            writeVarintField(payload, 2, 1L)
            writeVarintField(payload, 3, chunks.size.toLong())
            writeVarintField(payload, 4, idx.toLong())
            writeVarintField(payload, 5, 1L)
            val b64 = Base64.getEncoder().encodeToString(payload.toByteArray())
            "otpauth-migration://offline?data=${URLEncoder.encode(b64, StandardCharsets.UTF_8.name())}"
        }
    }
}
