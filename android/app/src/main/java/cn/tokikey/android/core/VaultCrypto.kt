package cn.tokikey.android.core

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object VaultCrypto {
    const val VAULT_FORMAT = "tokikey-vault"
    const val VAULT_VERSION = 1
    const val ENC_NONE = "none"
    const val ENC_ARGON2_AESGCM = "argon2id-aes256gcm"
    private val VAULT_AAD = "tokikey-vault-v1".toByteArray(StandardCharsets.US_ASCII)
    private val rng = SecureRandom()

    fun defaultKdfParams(): KdfParams {
        val salt = ByteArray(16).also { rng.nextBytes(it) }
        return KdfParams(
            algorithm = "argon2id",
            saltB64 = Base64.getEncoder().encodeToString(salt),
            memoryKib = 19456,
            iterations = 2,
            parallelism = 1,
        )
    }

    fun deriveKey(passphrase: String, kdf: KdfParams): ByteArray {
        val salt = Base64.getDecoder().decode(kdf.saltB64)
        val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withSalt(salt)
            .withMemoryAsKB(kdf.memoryKib)
            .withIterations(kdf.iterations)
            .withParallelism(kdf.parallelism)
            .build()
        val gen = Argon2BytesGenerator()
        gen.init(params)
        val key = ByteArray(32)
        gen.generateBytes(passphrase.toByteArray(StandardCharsets.UTF_8), key)
        return key
    }

    private fun aesGcmEncrypt(key: ByteArray, nonce: ByteArray, plaintext: ByteArray, aad: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad)
        return cipher.doFinal(plaintext)
    }

    private fun aesGcmDecrypt(key: ByteArray, nonce: ByteArray, ciphertext: ByteArray, aad: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad)
        return cipher.doFinal(ciphertext)
    }

    fun makePlaintextVault(items: List<TokenItem>, nowMs: Long = System.currentTimeMillis()): VaultFile =
        VaultFile(
            format = VAULT_FORMAT,
            version = VAULT_VERSION,
            encryption = ENC_NONE,
            updatedAtMs = nowMs,
            items = items,
        )

    fun makeEncryptedVault(
        items: List<TokenItem>,
        passphrase: String,
        nowMs: Long = System.currentTimeMillis(),
    ): VaultFile {
        require(passphrase.isNotEmpty()) { "加密需要填写主密码" }
        val kdf = defaultKdfParams()
        val key = deriveKey(passphrase, kdf)
        val nonce = ByteArray(12).also { rng.nextBytes(it) }
        val arr = JSONArray().apply { items.forEach { put(it.toJson()) } }
        val bodyBytes = JSONObject().put("items", arr).toString().toByteArray(StandardCharsets.UTF_8)
        val ct = aesGcmEncrypt(key, nonce, bodyBytes, VAULT_AAD)
        return VaultFile(
            format = VAULT_FORMAT,
            version = VAULT_VERSION,
            encryption = ENC_ARGON2_AESGCM,
            updatedAtMs = nowMs,
            items = null,
            kdf = kdf,
            cipher = CipherPayload(
                algorithm = "aes-256-gcm",
                nonceB64 = Base64.getEncoder().encodeToString(nonce),
                ciphertextB64 = Base64.getEncoder().encodeToString(ct),
            ),
        )
    }

    fun openVault(vault: VaultFile, passphrase: String?): List<TokenItem> {
        require(vault.format == VAULT_FORMAT && vault.version == VAULT_VERSION) {
            "不支持的保险库格式或版本"
        }
        return when (vault.encryption) {
            ENC_NONE -> vault.items ?: emptyList()
            ENC_ARGON2_AESGCM -> {
                require(!passphrase.isNullOrEmpty()) { "需要输入主密码才能解锁" }
                val kdf = requireNotNull(vault.kdf) { "缺少 KDF 参数" }
                val cp = requireNotNull(vault.cipher) { "缺少密文数据" }
                val key = deriveKey(passphrase, kdf)
                val nonce = Base64.getDecoder().decode(cp.nonceB64)
                val ct = Base64.getDecoder().decode(cp.ciphertextB64)
                val plain = try {
                    aesGcmDecrypt(key, nonce, ct, VAULT_AAD)
                } catch (_: Exception) {
                    throw IllegalArgumentException("解密失败：密码错误或文件已损坏")
                }
                val root = JSONObject(String(plain, StandardCharsets.UTF_8))
                val arr = root.optJSONArray("items") ?: JSONArray()
                List(arr.length()) { TokenItem.fromJson(arr.getJSONObject(it)) }
            }
            else -> throw IllegalArgumentException("未知的加密模式: ${vault.encryption}")
        }
    }

    fun sealSyncItemPlain(item: TokenItem): SyncEnvelope = SyncEnvelope(
        id = item.id,
        updatedAtMs = item.updatedAtMs,
        deleted = item.deleted,
        mode = "plain",
        payload = item.toJson().toString(),
    )

    fun sealSyncItemE2ee(item: TokenItem, kdf: KdfParams, derivedKey: ByteArray): SyncEnvelope {
        val nonce = ByteArray(12).also { rng.nextBytes(it) }
        val aad = "tokikey-sync-item-v1:${item.id}".toByteArray(StandardCharsets.US_ASCII)
        val plain = item.toJson().toString().toByteArray(StandardCharsets.UTF_8)
        val ct = aesGcmEncrypt(derivedKey, nonce, plain, aad)
        val wrapped = JSONObject().apply {
            put("kdf", kdf.toJson())
            put("nonce_b64", Base64.getEncoder().encodeToString(nonce))
            put("ciphertext_b64", Base64.getEncoder().encodeToString(ct))
        }
        return SyncEnvelope(
            id = item.id,
            updatedAtMs = item.updatedAtMs,
            deleted = item.deleted,
            mode = "e2ee",
            payload = wrapped.toString(),
        )
    }

    fun openSyncItem(env: SyncEnvelope, passphrase: String?): TokenItem {
        return when (env.mode) {
            "plain" -> TokenItem.fromJson(JSONObject(env.payload))
            "e2ee" -> {
                require(!passphrase.isNullOrEmpty()) { "端到端同步解密需要同步口令" }
                val wrapped = JSONObject(env.payload)
                val kdf = KdfParams.fromJson(wrapped.getJSONObject("kdf"))
                val key = deriveKey(passphrase, kdf)
                val nonce = Base64.getDecoder().decode(wrapped.getString("nonce_b64"))
                val ct = Base64.getDecoder().decode(wrapped.getString("ciphertext_b64"))
                val aad = "tokikey-sync-item-v1:${env.id}".toByteArray(StandardCharsets.US_ASCII)
                val plain = try {
                    aesGcmDecrypt(key, nonce, ct, aad)
                } catch (_: Exception) {
                    throw IllegalArgumentException("解密同步条目失败（口令错误）")
                }
                TokenItem.fromJson(JSONObject(String(plain, StandardCharsets.UTF_8)))
            }
            else -> throw IllegalArgumentException("未知的同步模式: ${env.mode}")
        }
    }
}
