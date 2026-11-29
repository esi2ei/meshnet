//! MeshNet's narrow JNI bridge to the audited vodozemac Olm/Megolm implementation.
//!
//! The account/session pickle strings contain private cryptographic state. Callers MUST
//! encrypt them with Android Keystore before persistence and MUST NOT log them.

use base64::{engine::general_purpose::URL_SAFE_NO_PAD, Engine as _};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::collections::HashSet;
use vodozemac::{
    Curve25519PublicKey,
    megolm::{GroupSession, InboundGroupSession, MegolmMessage, SessionConfig as MegolmConfig, SessionKey},
    olm::{Account, AccountPickle, OlmMessage, PreKeyMessage, Session, SessionConfig as OlmConfig, SessionPickle},
};

fn decode_url(value: &str) -> Result<Vec<u8>, String> {
    URL_SAFE_NO_PAD.decode(value).map_err(|_| "invalid base64url input".to_owned())
}

fn encode_url(value: &[u8]) -> String { URL_SAFE_NO_PAD.encode(value) }

fn account_from_pickle(value: &str) -> Result<Account, String> {
    let pickle: AccountPickle = serde_json::from_str(value).map_err(|_| "invalid account pickle".to_owned())?;
    Ok(Account::from_pickle(pickle))
}

fn session_from_pickle(value: &str) -> Result<Session, String> {
    let pickle: SessionPickle = serde_json::from_str(value).map_err(|_| "invalid Olm session pickle".to_owned())?;
    Ok(Session::from_pickle(pickle))
}

fn curve_key(value: &str) -> Result<Curve25519PublicKey, String> {
    let raw = decode_url(value)?;
    Curve25519PublicKey::from_slice(&raw).map_err(|_| "invalid Curve25519 public key".to_owned())
}

fn pickle_json<T: serde::Serialize>(value: &T) -> Result<String, String> {
    serde_json::to_string(value).map_err(|_| "could not serialize cryptographic state".to_owned())
}

fn external_otk_id(public_key: &Curve25519PublicKey) -> i32 {
    let digest = Sha256::digest(public_key.to_bytes());
    (u32::from_be_bytes([digest[0], digest[1], digest[2], digest[3]]) & 0x7fff_ffff).max(1) as i32
}

fn public_bundle(account: &Account) -> Result<Value, String> {
    let mut seen = HashSet::new();
    let mut keys = Vec::new();
    for public in account.one_time_keys().values() {
        let key_id = external_otk_id(public);
        if !seen.insert(key_id) { return Err("one-time prekey ID collision; regenerate account".to_owned()); }
        keys.push(json!({"keyId": key_id, "publicKey": encode_url(public.as_bytes())}));
    }
    keys.sort_by_key(|item| item["keyId"].as_i64().unwrap_or_default());
    Ok(json!({
        "curve25519IdentityKey": encode_url(account.curve25519_key().as_bytes()),
        "ed25519Fingerprint": encode_url(account.ed25519_key().as_bytes()),
        "oneTimePreKeys": keys,
        "maxOneTimePreKeys": account.max_number_of_one_time_keys(),
    }))
}

fn envelope(kind: &str, message: &Value) -> Result<String, String> {
    let raw = serde_json::to_vec(&json!({"v":1,"algorithm":kind,"message":message}))
        .map_err(|_| "could not encode message envelope".to_owned())?;
    Ok(encode_url(&raw))
}

fn parse_envelope(value: &str, expected_algorithm: &str) -> Result<Value, String> {
    if value.len() > 512 * 1024 { return Err("message envelope exceeds 512 KiB".to_owned()); }
    let raw = decode_url(value)?;
    let parsed: Value = serde_json::from_slice(&raw).map_err(|_| "invalid message envelope".to_owned())?;
    if parsed["v"] != 1 || parsed["algorithm"] != expected_algorithm || !parsed["message"].is_object() {
        return Err("unsupported message envelope".to_owned());
    }
    Ok(parsed["message"].clone())
}

fn dispatch_inner(request: &Value) -> Result<Value, String> {
    let op = request["op"].as_str().ok_or_else(|| "operation is required".to_owned())?;
    match op {
        "account_create" => {
            let count = request["oneTimeKeyCount"].as_u64().unwrap_or(32).clamp(1, 100) as usize;
            let mut account = Account::new();
            account.generate_one_time_keys(count);
            let bundle = public_bundle(&account)?;
            let pickle = pickle_json(&account.pickle())?;
            Ok(json!({"accountPickle":pickle,"bundle":bundle,"pickleVersion":1}))
        }
        "account_public_bundle" => {
            let account = account_from_pickle(request["accountPickle"].as_str().ok_or_else(|| "accountPickle required".to_owned())?)?;
            Ok(public_bundle(&account)?)
        }
        "account_generate_one_time_keys" => {
            let mut account = account_from_pickle(request["accountPickle"].as_str().ok_or_else(|| "accountPickle required".to_owned())?)?;
            let count = request["count"].as_u64().unwrap_or(32).clamp(1, 100) as usize;
            account.generate_one_time_keys(count);
            Ok(json!({"accountPickle":pickle_json(&account.pickle())?,"bundle":public_bundle(&account)?}))
        }
        "account_mark_prekeys_published" => {
            let mut account = account_from_pickle(request["accountPickle"].as_str().ok_or_else(|| "accountPickle required".to_owned())?)?;
            account.mark_keys_as_published();
            Ok(json!({"accountPickle":pickle_json(&account.pickle())?}))
        }
        "olm_start" => {
            let account = account_from_pickle(request["accountPickle"].as_str().ok_or_else(|| "accountPickle required".to_owned())?)?;
            let identity = curve_key(request["peerIdentityKey"].as_str().ok_or_else(|| "peerIdentityKey required".to_owned())?)?;
            let one_time = curve_key(request["peerOneTimeKey"].as_str().ok_or_else(|| "peerOneTimeKey required".to_owned())?)?;
            let plaintext = decode_url(request["plaintextBase64Url"].as_str().ok_or_else(|| "plaintextBase64Url required".to_owned())?)?;
            if plaintext.len() > 256 * 1024 { return Err("plaintext exceeds 256 KiB".to_owned()); }
            let mut session = account.create_outbound_session(OlmConfig::version_1(), identity, one_time)
                .map_err(|_| "could not establish Olm session".to_owned())?;
            let message = session.encrypt(&plaintext).map_err(|_| "Olm encryption failed".to_owned())?;
            let wire = serde_json::to_value(message).map_err(|_| "could not encode Olm message".to_owned())?;
            Ok(json!({"sessionId":session.session_id(),"sessionPickle":pickle_json(&session.pickle())?,"ciphertext":envelope("olm",&wire)?}))
        }
        "olm_receive_prekey" => {
            let mut account = account_from_pickle(request["accountPickle"].as_str().ok_or_else(|| "accountPickle required".to_owned())?)?;
            let peer_identity = curve_key(request["peerIdentityKey"].as_str().ok_or_else(|| "peerIdentityKey required".to_owned())?)?;
            let envelope_message = parse_envelope(request["ciphertext"].as_str().ok_or_else(|| "ciphertext required".to_owned())?, "olm")?;
            let message: OlmMessage = serde_json::from_value(envelope_message).map_err(|_| "invalid Olm message".to_owned())?;
            let prekey = match message { OlmMessage::PreKey(value) => value, OlmMessage::Normal(_) => return Err("first Olm message must be a pre-key message".to_owned()) };
            let result = account.create_inbound_session(OlmConfig::version_1(), peer_identity, &prekey)
                .map_err(|_| "Olm pre-key session authentication failed".to_owned())?;
            Ok(json!({"sessionId":result.session.session_id(),"sessionPickle":pickle_json(&result.session.pickle())?,"accountPickle":pickle_json(&account.pickle())?,"plaintextBase64Url":encode_url(&result.plaintext)}))
        }
        "olm_encrypt" => {
            let mut session = session_from_pickle(request["sessionPickle"].as_str().ok_or_else(|| "sessionPickle required".to_owned())?)?;
            let plaintext = decode_url(request["plaintextBase64Url"].as_str().ok_or_else(|| "plaintextBase64Url required".to_owned())?)?;
            if plaintext.len() > 256 * 1024 { return Err("plaintext exceeds 256 KiB".to_owned()); }
            let message = session.encrypt(&plaintext).map_err(|_| "Olm encryption failed".to_owned())?;
            let wire = serde_json::to_value(message).map_err(|_| "could not encode Olm message".to_owned())?;
            Ok(json!({"sessionId":session.session_id(),"sessionPickle":pickle_json(&session.pickle())?,"ciphertext":envelope("olm",&wire)?}))
        }
        "olm_decrypt" => {
            let mut session = session_from_pickle(request["sessionPickle"].as_str().ok_or_else(|| "sessionPickle required".to_owned())?)?;
            let envelope_message = parse_envelope(request["ciphertext"].as_str().ok_or_else(|| "ciphertext required".to_owned())?, "olm")?;
            let message: OlmMessage = serde_json::from_value(envelope_message).map_err(|_| "invalid Olm message".to_owned())?;
            let plaintext = session.decrypt(&message).map_err(|_| "Olm authentication/decryption failed".to_owned())?;
            Ok(json!({"sessionPickle":pickle_json(&session.pickle())?,"plaintextBase64Url":encode_url(&plaintext)}))
        }
        "megolm_create" => {
            let session = GroupSession::new(MegolmConfig::version_1());
            Ok(json!({"sessionId":session.session_id(),"sessionKey":session.session_key().to_base64(),"sessionPickle":pickle_json(&session.pickle())?}))
        }
        "megolm_export_session_key" => {
            let pickle: vodozemac::megolm::GroupSessionPickle = serde_json::from_str(request["sessionPickle"].as_str().ok_or_else(|| "sessionPickle required".to_owned())?)
                .map_err(|_| "invalid Megolm outbound pickle".to_owned())?;
            let session = GroupSession::from_pickle(pickle);
            Ok(json!({"sessionId":session.session_id(),"sessionKey":session.session_key().to_base64()}))
        }
        "megolm_encrypt" => {
            let pickle: vodozemac::megolm::GroupSessionPickle = serde_json::from_str(request["sessionPickle"].as_str().ok_or_else(|| "sessionPickle required".to_owned())?)
                .map_err(|_| "invalid Megolm outbound pickle".to_owned())?;
            let mut session = GroupSession::from_pickle(pickle);
            let plaintext = decode_url(request["plaintextBase64Url"].as_str().ok_or_else(|| "plaintextBase64Url required".to_owned())?)?;
            if plaintext.len() > 256 * 1024 { return Err("plaintext exceeds 256 KiB".to_owned()); }
            let message = session.encrypt(&plaintext);
            Ok(json!({"sessionId":session.session_id(),"messageIndex":session.message_index(),"sessionPickle":pickle_json(&session.pickle())?,"ciphertext":envelope("megolm",&json!({"body":message.to_base64()}))?}))
        }
        "megolm_import" => {
            let encoded = request["sessionKey"].as_str().ok_or_else(|| "sessionKey required".to_owned())?;
            let key = SessionKey::from_base64(encoded).map_err(|_| "invalid Megolm session key".to_owned())?;
            let inbound = InboundGroupSession::new(&key, MegolmConfig::version_1());
            Ok(json!({"sessionId":inbound.session_id(),"sessionPickle":pickle_json(&inbound.pickle())?}))
        }
        "megolm_decrypt" => {
            let pickle: vodozemac::megolm::InboundGroupSessionPickle = serde_json::from_str(request["sessionPickle"].as_str().ok_or_else(|| "sessionPickle required".to_owned())?)
                .map_err(|_| "invalid Megolm inbound pickle".to_owned())?;
            let mut session = InboundGroupSession::from_pickle(pickle);
            let envelope_message = parse_envelope(request["ciphertext"].as_str().ok_or_else(|| "ciphertext required".to_owned())?, "megolm")?;
            let body = envelope_message["body"].as_str().ok_or_else(|| "Megolm body is missing".to_owned())?;
            let message = MegolmMessage::from_base64(body).map_err(|_| "invalid Megolm message".to_owned())?;
            let decrypted = session.decrypt(&message).map_err(|_| "Megolm authentication/decryption failed".to_owned())?;
            Ok(json!({"sessionPickle":pickle_json(&session.pickle())?,"messageIndex":decrypted.message_index,"plaintextBase64Url":encode_url(&decrypted.plaintext)}))
        }
        _ => Err("unsupported E2EE operation".to_owned()),
    }
}

/// Pure operation dispatcher is also exercised by Rust integration tests.
pub fn dispatch(request_json: &str) -> String {
    let result = std::panic::catch_unwind(|| {
        let request: Value = serde_json::from_str(request_json).map_err(|_| "invalid request JSON".to_owned())?;
        dispatch_inner(&request)
    });
    let response = match result {
        Ok(Ok(value)) => json!({"ok":true,"result":value}),
        Ok(Err(error)) => json!({"ok":false,"error":error}),
        Err(_) => json!({"ok":false,"error":"native E2EE operation failed safely"}),
    };
    serde_json::to_string(&response).unwrap_or_else(|_| "{\"ok\":false,\"error\":\"serialization failed\"}".to_owned())
}

#[cfg(target_os = "android")]
#[allow(non_snake_case)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_meshnet_app_MeshE2eeNative_dispatch(
    mut env: jni::JNIEnv,
    _this: jni::objects::JObject,
    input: jni::objects::JString,
) -> jni::sys::jstring {
    let request = match env.get_string(&input) {
        Ok(value) => value.to_string_lossy().into_owned(),
        Err(_) => "{}".to_owned(),
    };
    let response = dispatch(&request);
    match env.new_string(response) {
        Ok(value) => value.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use vodozemac::olm::OlmMessage;

    fn pickle<T: serde::Serialize>(value: &T) -> String { serde_json::to_string(value).expect("pickle serializes") }
    fn decode_response(value: &str) -> Value { serde_json::from_str(value).expect("response JSON") }

    #[test]
    fn olm_double_ratchet_handshake_and_bidirectional_roundtrip() {
        let mut alice = Account::new();
        let mut bob = Account::new();
        bob.generate_one_time_keys(4);
        let bob_otk = *bob.one_time_keys().values().next().expect("Bob OTK");

        let mut alice_session = alice.create_outbound_session(OlmConfig::version_1(), bob.curve25519_key(), bob_otk).expect("outbound session");
        let first = alice_session.encrypt(b"hello from Alice").expect("encrypt first");
        let prekey = match first { OlmMessage::PreKey(value) => value, _ => panic!("expected pre-key") };
        let received = bob.create_inbound_session(OlmConfig::version_1(), alice.curve25519_key(), &prekey).expect("inbound session");
        assert_eq!(received.plaintext, b"hello from Alice");
        let mut bob_session = received.session;

        let reply = bob_session.encrypt(b"hello from Bob").expect("encrypt reply");
        assert_eq!(alice_session.decrypt(&reply).expect("decrypt reply"), b"hello from Bob");
        let followup = alice_session.encrypt(b"ratchet advanced").expect("encrypt followup");
        assert_eq!(bob_session.decrypt(&followup).expect("decrypt followup"), b"ratchet advanced");

        let restored: Session = Session::from_pickle(serde_json::from_str(&pickle(&alice_session.pickle())).expect("session pickle parse"));
        assert_eq!(restored.session_id(), alice_session.session_id());
    }

    #[test]
    fn megolm_group_ratchet_roundtrip_and_pickle_restore() {
        let mut outbound = GroupSession::new(MegolmConfig::version_1());
        let inbound_key = outbound.session_key();
        let mut inbound = InboundGroupSession::new(&inbound_key, MegolmConfig::version_1());
        let first = outbound.encrypt(b"group message one");
        assert_eq!(inbound.decrypt(&first).expect("first group message").plaintext, b"group message one");
        let second = outbound.encrypt(b"group message two");
        assert_eq!(inbound.decrypt(&second).expect("second group message").plaintext, b"group message two");
        let restored: InboundGroupSession = InboundGroupSession::from_pickle(serde_json::from_str(&pickle(&inbound.pickle())).expect("inbound pickle parse"));
        assert_eq!(restored.session_id(), inbound.session_id());
    }

    #[test]
    fn megolm_export_and_import_produce_matching_session_id() {
        let created = decode_response(&dispatch(r#"{"op":"megolm_create"}"#));
        assert_eq!(created["ok"], true);
        let result = &created["result"];
        let imported = dispatch(&json!({"op":"megolm_import","sessionKey":result["sessionKey"]}).to_string());
        let decoded = decode_response(&imported);
        assert_eq!(decoded["ok"], true);
        assert_eq!(decoded["result"]["sessionId"], result["sessionId"]);
    }

    #[test]
    fn account_key_replenishment_is_bounded() {
        let created = decode_response(&dispatch(r#"{"op":"account_create","oneTimeKeyCount":4}"#));
        let pickle = created["result"]["accountPickle"].as_str().expect("account pickle");
        let replenished = dispatch(&json!({"op":"account_generate_one_time_keys","accountPickle":pickle,"count":8}).to_string());
        let decoded = decode_response(&replenished);
        assert_eq!(decoded["ok"], true);
        assert_eq!(decoded["result"]["bundle"]["oneTimePreKeys"].as_array().unwrap().len(), 12);
    }

    #[test]
    fn dispatcher_rejects_malformed_and_oversize_requests() {
        assert_eq!(decode_response(&dispatch("not-json"))["ok"], false);
        let req = json!({"op":"olm_encrypt","sessionPickle":"bad","plaintextBase64Url":encode_url(&vec![b'x'; 300 * 1024])});
        assert_eq!(decode_response(&dispatch(&req.to_string()))["ok"], false);
    }

    #[test]
    fn account_public_bundle_has_unique_bounded_one_time_key_ids() {
        let response = decode_response(&dispatch(r#"{"op":"account_create","oneTimeKeyCount":64}"#));
        assert_eq!(response["ok"], true);
        let keys = response["result"]["bundle"]["oneTimePreKeys"].as_array().expect("key array");
        assert_eq!(keys.len(), 64);
        let mut ids = HashSet::new();
        for key in keys {
            let id = key["keyId"].as_i64().expect("numeric key ID");
            assert!((1..=i32::MAX as i64).contains(&id));
            assert!(ids.insert(id));
            assert_eq!(decode_url(key["publicKey"].as_str().expect("public key")).expect("base64url key").len(), 32);
        }
    }
}
