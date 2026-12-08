package cn.tokikey.android.core

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class TokenType(val wire: String) {
    TOTP("totp"),
    HOTP("hotp"),
    STEAM("steam");

    companion object {
        fun fromWire(s: String?): TokenType = when (s?.lowercase()) {
            "hotp" -> HOTP
            "steam" -> STEAM
            else -> TOTP
        }
    }
}

enum class HashAlgorithm(val wire: String, val jceName: String) {
    SHA1("SHA1", "HmacSHA1"),
    SHA256("SHA256", "HmacSHA256"),
    SHA512("SHA512", "HmacSHA512");

    companion object {
        fun fromWire(s: String?): HashAlgorithm = when (s?.uppercase()) {
            "SHA256" -> SHA256
            "SHA512" -> SHA512
            else -> SHA1
        }
    }
}

data class TokenItem(
    val id: String = UUID.randomUUID().toString(),
    val issuer: String = "",
    val account: String = "",
    val secret: String = "",
    val tokenType: TokenType = TokenType.TOTP,
    val algorithm: HashAlgorithm = HashAlgorithm.SHA1,
    val digits: Int = 6,
    val period: Long = 30L,
    val counter: Long = 0L,
    val group: String = "",
    val icon: String = "",
    val color: String = "",
    val pinned: Boolean = false,
    val note: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val deleted: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("issuer", issuer)
        put("account", account)
        put("secret", secret)
        put("token_type", tokenType.wire)
        put("algorithm", algorithm.wire)
        put("digits", digits)
        put("period", period)
        put("counter", counter)
        put("group", group)
        put("icon", icon)
        put("color", color)
        put("pinned", pinned)
        put("note", note)
        put("created_at_ms", createdAtMs)
        put("updated_at_ms", updatedAtMs)
        put("deleted", deleted)
    }

    companion object {
        fun fromJson(o: JSONObject): TokenItem = TokenItem(
            id = o.optString("id", UUID.randomUUID().toString()),
            issuer = o.optString("issuer", ""),
            account = o.optString("account", ""),
            secret = o.optString("secret", ""),
            tokenType = TokenType.fromWire(o.optString("token_type", "totp")),
            algorithm = HashAlgorithm.fromWire(o.optString("algorithm", "SHA1")),
            digits = o.optInt("digits", 6),
            period = o.optLong("period", 30L).coerceAtLeast(1L),
            counter = o.optLong("counter", 0L),
            group = o.optString("group", ""),
            icon = o.optString("icon", ""),
            color = o.optString("color", ""),
            pinned = o.optBoolean("pinned", false),
            note = o.optString("note", ""),
            createdAtMs = o.optLong("created_at_ms", 0L),
            updatedAtMs = o.optLong("updated_at_ms", 0L),
            deleted = o.optBoolean("deleted", false),
        )
    }
}

data class CodeSnapshot(
    val id: String,
    val code: String,
    val nextCode: String?,
    val remainingSec: Long,
    val period: Long,
)

data class KdfParams(
    val algorithm: String,
    val saltB64: String,
    val memoryKib: Int,
    val iterations: Int,
    val parallelism: Int,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("algorithm", algorithm)
        put("salt_b64", saltB64)
        put("memory_kib", memoryKib)
        put("iterations", iterations)
        put("parallelism", parallelism)
    }

    companion object {
        fun fromJson(o: JSONObject): KdfParams = KdfParams(
            algorithm = o.optString("algorithm", "argon2id"),
            saltB64 = o.getString("salt_b64"),
            memoryKib = o.optInt("memory_kib", 19456),
            iterations = o.optInt("iterations", 2),
            parallelism = o.optInt("parallelism", 1),
        )
    }
}

data class CipherPayload(
    val algorithm: String,
    val nonceB64: String,
    val ciphertextB64: String,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("algorithm", algorithm)
        put("nonce_b64", nonceB64)
        put("ciphertext_b64", ciphertextB64)
    }

    companion object {
        fun fromJson(o: JSONObject): CipherPayload = CipherPayload(
            algorithm = o.optString("algorithm", "aes-256-gcm"),
            nonceB64 = o.getString("nonce_b64"),
            ciphertextB64 = o.getString("ciphertext_b64"),
        )
    }
}

data class VaultFile(
    val format: String = VaultCrypto.VAULT_FORMAT,
    val version: Int = VaultCrypto.VAULT_VERSION,
    val encryption: String = VaultCrypto.ENC_NONE,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val items: List<TokenItem>? = null,
    val kdf: KdfParams? = null,
    val cipher: CipherPayload? = null,
) {
    fun toJsonString(): String {
        val o = JSONObject()
        o.put("format", format)
        o.put("version", version)
        o.put("encryption", encryption)
        o.put("updated_at_ms", updatedAtMs)
        if (items != null) {
            val arr = JSONArray()
            items.forEach { arr.put(it.toJson()) }
            o.put("items", arr)
        }
        if (kdf != null) o.put("kdf", kdf.toJson())
        if (cipher != null) o.put("cipher", cipher.toJson())
        return o.toString(2)
    }

    companion object {
        fun fromJsonString(raw: String): VaultFile {
            val o = JSONObject(raw)
            val items = if (o.has("items") && !o.isNull("items")) {
                val arr = o.getJSONArray("items")
                List(arr.length()) { TokenItem.fromJson(arr.getJSONObject(it)) }
            } else null
            val kdf = o.optJSONObject("kdf")?.let { KdfParams.fromJson(it) }
            val cipher = o.optJSONObject("cipher")?.let { CipherPayload.fromJson(it) }
            return VaultFile(
                format = o.optString("format", ""),
                version = o.optInt("version", 0),
                encryption = o.optString("encryption", ""),
                updatedAtMs = o.optLong("updated_at_ms", 0L),
                items = items,
                kdf = kdf,
                cipher = cipher,
            )
        }
    }
}

data class SyncEnvelope(
    val id: String,
    val updatedAtMs: Long,
    val deleted: Boolean,
    val mode: String, // "e2ee" | "plain"
    val payload: String,
    val serverRev: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("updated_at_ms", updatedAtMs)
        put("deleted", deleted)
        put("mode", mode)
        put("payload", payload)
        put("server_rev", serverRev)
    }

    companion object {
        fun fromJson(o: JSONObject): SyncEnvelope = SyncEnvelope(
            id = o.getString("id"),
            updatedAtMs = o.optLong("updated_at_ms", 0L),
            deleted = o.optBoolean("deleted", false),
            mode = o.optString("mode", "e2ee"),
            payload = o.optString("payload", ""),
            serverRev = o.optLong("server_rev", 0L),
        )
    }
}
