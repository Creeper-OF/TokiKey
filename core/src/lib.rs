pub mod crypto;
pub mod merge;
pub mod migration;
pub mod model;
pub mod otp;
pub mod uri;

#[cfg(test)]
mod tests {
    use super::*;
    use crate::model::{HashAlgorithm, TokenItem, TokenType};
    use serde_json::Value;

    fn load_vectors() -> Value {
        let raw = include_str!("../../spec/test-vectors.json");
        serde_json::from_str(raw).expect("valid test-vectors.json")
    }

    #[test]
    fn test_rfc4226_hotp_vectors() {
        let v = load_vectors();
        let secret = v["hotp_rfc4226"]["secret_base32"].as_str().unwrap();
        for case in v["hotp_rfc4226"]["cases"].as_array().unwrap() {
            let counter = case["counter"].as_u64().unwrap();
            let expected = case["expected"].as_str().unwrap();
            let got = otp::generate_hotp(secret, counter, HashAlgorithm::Sha1, 6).unwrap();
            assert_eq!(got, expected, "HOTP counter={counter}");
        }
    }

    #[test]
    fn test_rfc6238_totp_vectors() {
        let v = load_vectors();
        for suite in v["totp_rfc6238"].as_array().unwrap() {
            let secret = suite["secret_base32"].as_str().unwrap();
            let algo = match suite["algorithm"].as_str().unwrap() {
                "SHA256" => HashAlgorithm::Sha256,
                "SHA512" => HashAlgorithm::Sha512,
                _ => HashAlgorithm::Sha1,
            };
            let digits = suite["digits"].as_u64().unwrap() as u32;
            let period = suite["period"].as_u64().unwrap();
            for case in suite["cases"].as_array().unwrap() {
                let ts = case["timestamp_sec"].as_u64().unwrap();
                let expected = case["expected"].as_str().unwrap();
                let got = otp::generate_totp(secret, ts, period, algo, digits).unwrap();
                assert_eq!(got, expected, "TOTP suite={} ts={ts}", suite["name"]);
            }
        }
    }

    #[test]
    fn test_steam_guard_vectors() {
        let v = load_vectors();
        let secret = v["steam_guard"]["secret_base32"].as_str().unwrap();
        for case in v["steam_guard"]["cases"].as_array().unwrap() {
            let ts = case["timestamp_sec"].as_u64().unwrap();
            let expected = case["expected"].as_str().unwrap();
            let got = otp::generate_steam(secret, ts).unwrap();
            assert_eq!(got, expected, "Steam ts={ts}");
        }
    }

    #[test]
    fn test_otpauth_uri_vectors_and_roundtrip() {
        let v = load_vectors();
        for case in v["otpauth_uris"].as_array().unwrap() {
            let raw = case["uri"].as_str().unwrap();
            let exp = &case["expected"];
            let item = uri::parse_otpauth_uri(raw, 1700000000000).unwrap();
            assert_eq!(item.issuer, exp["issuer"].as_str().unwrap());
            assert_eq!(item.account, exp["account"].as_str().unwrap());
            assert_eq!(item.secret, exp["secret"].as_str().unwrap());
            assert_eq!(item.digits, exp["digits"].as_u64().unwrap() as u32);

            let formatted = uri::format_otpauth_uri(&item);
            let reparsed = uri::parse_otpauth_uri(&formatted, 1700000000000).unwrap();
            assert_eq!(reparsed.secret, item.secret);
            assert_eq!(reparsed.token_type, item.token_type);
            assert_eq!(reparsed.issuer, item.issuer);
            assert_eq!(reparsed.account, item.account);
        }
    }

    #[test]
    fn test_google_migration_roundtrip() {
        let mut a = TokenItem::new("GitHub".into(), "alice".into(), "JBSWY3DPEHPK3PXP".into(), 1000);
        a.digits = 6;
        let mut b = TokenItem::new("Corp".into(), "ops".into(), "GEZDGNBVGY3TQOJQ".into(), 1000);
        b.token_type = TokenType::Hotp;
        b.algorithm = HashAlgorithm::Sha256;
        b.digits = 8;
        b.counter = 7;

        let uris = migration::export_google_migration_uris(&[a.clone(), b.clone()], 10);
        assert_eq!(uris.len(), 1);
        let decoded = migration::parse_google_migration_uri(&uris[0], 2000).unwrap();
        assert_eq!(decoded.len(), 2);
        assert_eq!(decoded[0].issuer, "GitHub");
        assert_eq!(decoded[0].secret, "JBSWY3DPEHPK3PXP");
        assert_eq!(decoded[1].token_type, TokenType::Hotp);
        assert_eq!(decoded[1].counter, 7);
        assert_eq!(decoded[1].digits, 8);
    }

    #[test]
    fn test_optional_encryption_vault_and_sync_envelopes() {
        let item = TokenItem::new("Bilibili".into(), "toki".into(), "JBSWY3DPEHPK3PXP".into(), 1000);

        // Plaintext vault (user chose no encryption)
        let pv = crypto::make_plaintext_vault(vec![item.clone()], 1000);
        let opened_plain = crypto::open_vault(&pv, None).unwrap();
        assert_eq!(opened_plain.len(), 1);
        assert_eq!(opened_plain[0].secret, item.secret);

        // Encrypted vault (user chose master password)
        let ev = crypto::make_encrypted_vault(vec![item.clone()], "astral-pass-2026", 1000).unwrap();
        assert!(crypto::open_vault(&ev, Some("wrong")).is_err());
        let opened_enc = crypto::open_vault(&ev, Some("astral-pass-2026")).unwrap();
        assert_eq!(opened_enc[0].secret, item.secret);

        // Sync envelope both e2ee & plain
        let kdf = crypto::default_kdf_params();
        let key = crypto::derive_key("sync-pass", &kdf).unwrap();
        let env_e2ee = crypto::seal_sync_item_e2ee(&item, &kdf, &key).unwrap();
        assert_eq!(crypto::open_sync_item(&env_e2ee, Some("sync-pass")).unwrap().secret, item.secret);
        let env_plain = crypto::seal_sync_item_plain(&item).unwrap();
        assert_eq!(crypto::open_sync_item(&env_plain, None).unwrap().secret, item.secret);
    }
}
