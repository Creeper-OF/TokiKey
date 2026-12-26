package cn.tokikey.android.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CoreSpecTest {
    private fun loadVectors(): JSONObject {
        val candidates = listOf(
            File("../../spec/test-vectors.json"),
            File("../spec/test-vectors.json"),
            File("spec/test-vectors.json"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Cannot locate spec/test-vectors.json from ${File(".").absolutePath}")
        return JSONObject(file.readText())
    }

    @Test
    fun testRfc4226HotpVectors() {
        val v = loadVectors().getJSONObject("hotp_rfc4226")
        val secret = v.getString("secret_base32")
        val cases = v.getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val got = OtpEngine.generateHotp(secret, c.getLong("counter"), HashAlgorithm.SHA1, 6)
            assertEquals("HOTP counter=${c.getLong("counter")}", c.getString("expected"), got)
        }
    }

    @Test
    fun testRfc6238TotpVectors() {
        val suites = loadVectors().getJSONArray("totp_rfc6238")
        for (s in 0 until suites.length()) {
            val suite = suites.getJSONObject(s)
            val secret = suite.getString("secret_base32")
            val algo = HashAlgorithm.fromWire(suite.getString("algorithm"))
            val digits = suite.getInt("digits")
            val period = suite.getLong("period")
            val cases = suite.getJSONArray("cases")
            for (i in 0 until cases.length()) {
                val c = cases.getJSONObject(i)
                val got = OtpEngine.generateTotp(secret, c.getLong("timestamp_sec"), period, algo, digits)
                assertEquals("${suite.getString("name")} ts=${c.getLong("timestamp_sec")}", c.getString("expected"), got)
            }
        }
    }

    @Test
    fun testSteamGuardVectors() {
        val s = loadVectors().getJSONObject("steam_guard")
        val secret = s.getString("secret_base32")
        val cases = s.getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val got = OtpEngine.generateSteam(secret, c.getLong("timestamp_sec"))
            assertEquals("Steam ts=${c.getLong("timestamp_sec")}", c.getString("expected"), got)
        }
    }

    @Test
    fun testOtpAuthUriAndGoogleMigrationRoundtrip() {
        val uris = loadVectors().getJSONArray("otpauth_uris")
        for (i in 0 until uris.length()) {
            val c = uris.getJSONObject(i)
            val exp = c.getJSONObject("expected")
            val item = UriCodec.parseOtpAuthUri(c.getString("uri"), 1700000000000L)
            assertEquals(exp.getString("issuer"), item.issuer)
            assertEquals(exp.getString("account"), item.account)
            assertEquals(exp.getString("secret"), item.secret)
            assertEquals(exp.getInt("digits"), item.digits)
            val reparsed = UriCodec.parseOtpAuthUri(UriCodec.formatOtpAuthUri(item), 1700000000000L)
            assertEquals(item.secret, reparsed.secret)
            assertEquals(item.tokenType, reparsed.tokenType)
        }

        val a = TokenItem(issuer = "GitHub", account = "toki", secret = "JBSWY3DPEHPK3PXP")
        val b = TokenItem(issuer = "Corp", account = "ops", secret = "GEZDGNBVGY3TQOJQ", tokenType = TokenType.HOTP, algorithm = HashAlgorithm.SHA256, digits = 8, counter = 7)
        val exported = UriCodec.exportGoogleMigrationUris(listOf(a, b), 10)
        assertEquals(1, exported.size)
        val decoded = UriCodec.parseGoogleMigrationUri(exported[0])
        assertEquals(2, decoded.size)
        assertEquals("GitHub", decoded[0].issuer)
        assertEquals(TokenType.HOTP, decoded[1].tokenType)
        assertEquals(7L, decoded[1].counter)
    }

    @Test
    fun testOptionalEncryptionVaultSyncAndMerge() {
        val item = TokenItem(id = "u-1", issuer = "Bilibili", account = "kanade", secret = "JBSWY3DPEHPK3PXP", updatedAtMs = 1000L)

        // Plaintext vault
        val pv = VaultCrypto.makePlaintextVault(listOf(item), 1000L)
        val reparsedPlain = VaultFile.fromJsonString(pv.toJsonString())
        assertEquals(item.secret, VaultCrypto.openVault(reparsedPlain, null).first().secret)

        // Encrypted vault (Argon2id + AES-256-GCM)
        val ev = VaultCrypto.makeEncryptedVault(listOf(item), "tokikey-pass", 1000L)
        val reparsedEnc = VaultFile.fromJsonString(ev.toJsonString())
        assertTrue(runCatching { VaultCrypto.openVault(reparsedEnc, "wrong") }.isFailure)
        assertEquals(item.secret, VaultCrypto.openVault(reparsedEnc, "tokikey-pass").first().secret)

        // Sync envelopes both e2ee & plain
        val kdf = VaultCrypto.defaultKdfParams()
        val key = VaultCrypto.deriveKey("sync-pass", kdf)
        val envE2ee = VaultCrypto.sealSyncItemE2ee(item, kdf, key)
        assertEquals(item.secret, VaultCrypto.openSyncItem(envE2ee, "sync-pass").secret)
        val envPlain = VaultCrypto.sealSyncItemPlain(item)
        assertEquals(item.secret, VaultCrypto.openSyncItem(envPlain, null).secret)

        // LWW Merge & Tombstone
        val older = item.copy(issuer = "Old", updatedAtMs = 900L)
        val deleted = item.copy(deleted = true, updatedAtMs = 2000L)
        val merged = MergeEngine.mergeItems(listOf(older), listOf(deleted))
        assertTrue(merged.first().deleted)
    }

    @Test
    fun testUpdateCheckerVersionCompareAndParsing() {
        assertTrue(UpdateChecker.isNewerVersion("v1.5.0", "1.4.0"))
        assertTrue(UpdateChecker.isNewerVersion("2.0.0", "1.9.9"))
        assertTrue(!UpdateChecker.isNewerVersion("1.5.0", "1.5.0"))
        assertTrue(!UpdateChecker.isNewerVersion("1.4.9", "1.5.0"))

        val sample = """
            {
              "tag_name": "v1.6.0",
              "html_url": "https://github.com/Creeper-OF/TokiKey/releases/tag/v1.6.0",
              "body": "Release notes test",
              "published_at": "2026-12-09T00:00:00Z",
              "assets": [
                {"name": "tokikey-android-full-v1.6.0.apk", "browser_download_url": "https://github.com/Creeper-OF/TokiKey/releases/download/v1.6.0/tokikey-android-full-v1.6.0.apk"}
              ]
            }
        """.trimIndent()
        val info = UpdateChecker.parseReleaseJson(sample, "1.5.0", "tokikey-android-full")
        assertTrue(info.hasUpdate)
        assertEquals("1.6.0", info.latestVersion)
        assertTrue(info.downloadUrl.endsWith("tokikey-android-full-v1.6.0.apk"))

        // Mirror channel prefixing & releases.atom fallback parsing
        assertEquals(UpdateChannel.MIRROR_1, UpdateChannel.fromId("mirror1"))
        assertEquals(UpdateChannel.MIRROR_2, UpdateChannel.fromId("mirror2"))
        assertEquals(UpdateChannel.DIRECT, UpdateChannel.fromId("unknown"))
        val mirroredInfo = UpdateChecker.parseReleaseJson(sample, "1.5.0", "tokikey-android-full", UpdateChannel.MIRROR_1)
        assertTrue(mirroredInfo.downloadUrl.startsWith("https://gh-proxy.com/https://github.com/"))

        val atomXml = """
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <title>TokiKey v1.6.0</title>
                <updated>2026-12-18T00:00:00Z</updated>
                <link rel="alternate" type="text/html" href="https://github.com/Creeper-OF/TokiKey/releases/tag/v1.6.0"/>
              </entry>
            </feed>
        """.trimIndent()
        val atomInfo = UpdateChecker.parseReleasesAtom(atomXml, "1.5.1", "tokikey-android-full", UpdateChannel.MIRROR_2)
        assertTrue(atomInfo.hasUpdate)
        assertEquals("1.6.0", atomInfo.latestVersion)
        assertEquals("https://hk.gh-proxy.com/https://github.com/Creeper-OF/TokiKey/releases/download/v1.6.0/tokikey-android-full-v1.6.0.apk", atomInfo.downloadUrl)

        val notesWithSha = """
            ### SHA-256 校验值
            0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef  tokikey-android-full-v1.7.0.apk
        """.trimIndent()
        assertEquals(
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            cn.tokikey.android.data.ApkUpdateInstaller.extractExpectedSha256(notesWithSha, "tokikey-android-full-v1.7.0.apk"),
        )
    }

    @Test
    fun testBrandIconResolverMatchingAndPrecedence() {
        // Direct issuer match (English & Chinese)
        assertEquals(BrandMark.GITHUB, BrandIconResolver.resolve("GitHub", "alice")?.mark)
        assertEquals(BrandMark.GITHUB, BrandIconResolver.resolve("我的 github 小号")?.mark)
        assertEquals(BrandMark.GOOGLE, BrandIconResolver.resolve("Google Workspace")?.mark)
        assertEquals(BrandMark.GOOGLE, BrandIconResolver.resolve("谷歌主号")?.mark)
        assertEquals(BrandMark.BILIBILI, BrandIconResolver.resolve("B站大会员")?.mark)
        assertEquals(BrandMark.FNOS, BrandIconResolver.resolve("飞牛NAS")?.mark)
        assertEquals(BrandMark.BINANCE, BrandIconResolver.resolve("币安交易所")?.mark)
        assertEquals(BrandMark.CLOUDFLARE, BrandIconResolver.resolve("Cloudflare DNS")?.mark)

        // Email domain & account fallback
        assertEquals(BrandMark.GOOGLE, BrandIconResolver.resolve("主邮箱", "alice@gmail.com")?.mark)
        assertEquals(BrandMark.MICROSOFT, BrandIconResolver.resolve("工作号", "bob@outlook.com")?.mark)
        assertEquals(BrandMark.PROTON, BrandIconResolver.resolve("隐私邮", "u@proton.me")?.mark)
        assertEquals(BrandMark.TENCENT, BrandIconResolver.resolve("个人号", "12345@qq.com")?.mark)

        // Group & Steam token type fallback
        assertEquals(BrandMark.GITHUB, BrandIconResolver.resolve("主号", "", "GitHub")?.mark)
        assertEquals(BrandMark.STEAM, BrandIconResolver.resolve("港区大号", "", "", TokenType.STEAM)?.mark)

        // Short-token boundary safety: no false positives on ordinary words
        assertEquals(null, BrandIconResolver.resolve("ExampleCorp", "user@corp.local"))
        assertEquals(null, BrandIconResolver.resolve("Admin", "root"))
        assertEquals(BrandMark.X_TWITTER, BrandIconResolver.resolve("X", "handle")?.mark)

        // Custom uploaded avatar takes priority over auto-matching
        assertTrue(BrandIconResolver.hasCustomAvatar("data:image/jpeg;base64,/9j/4AAQ"))
        assertTrue(!BrandIconResolver.hasCustomAvatar(""))
        assertTrue(!BrandIconResolver.hasCustomAvatar(null))
    }
}
