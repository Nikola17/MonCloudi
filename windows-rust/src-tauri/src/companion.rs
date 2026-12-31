use reqwest::Client;
use serde_json::{json, Value};
use std::collections::HashMap;
use std::net::{IpAddr, UdpSocket};
use std::sync::atomic::{AtomicBool, AtomicU16, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream};
use tokio::sync::RwLock;

use crate::storage::Storage;
use crate::stremio::StremioEngine;

const SYNC_CODE_TTL_SECS: u64 = 600;

#[derive(Debug, Clone)]
pub struct EncryptedSyncEnvelope {
    pub code: String,
    pub salt_hex: String,
    pub ciphertext_hex: String,
    pub mac_hex: String,
    pub expires_at: Instant,
}

pub struct CompanionServer {
    storage: Arc<Storage>,
    codes: RwLock<HashMap<String, EncryptedSyncEnvelope>>,
    running: AtomicBool,
    bound_port: AtomicU16,
}

impl CompanionServer {
    pub fn new(storage: Arc<Storage>) -> Arc<Self> {
        Arc::new(Self {
            storage,
            codes: RwLock::new(HashMap::new()),
            running: AtomicBool::new(false),
            bound_port: AtomicU16::new(0),
        })
    }

    pub fn spawn_if_enabled(self: &Arc<Self>) {
        let this = self.clone();
        tauri::async_runtime::spawn(async move {
            let settings = this.storage.get_settings().await;
            if settings["companionEnabled"].as_bool().unwrap_or(false) {
                let _ = this.ensure_started().await;
            }
        });
    }

    pub async fn ensure_started(self: &Arc<Self>) -> Result<(String, u16, String), String> {
        let mut settings = self.storage.get_settings().await;
        let mut token = settings["companionToken"].as_str().unwrap_or("").trim().to_string();
        if token.is_empty() {
            token = generate_random_hex(12);
            settings = self
                .storage
                .save_settings(json!({ "companionToken": token, "companionEnabled": true }), true)
                .await?;
        }
        let wanted_port = settings["companionPort"].as_u64().unwrap_or(8787) as u16;
        let lan_ip = detect_local_ipv4();

        if self.running.load(Ordering::SeqCst) {
            let port = self.bound_port.load(Ordering::SeqCst);
            return Ok((lan_ip, if port > 0 { port } else { wanted_port }, token));
        }

        let listener = match TcpListener::bind(("0.0.0.0", wanted_port)).await {
            Ok(l) => l,
            Err(_) => TcpListener::bind(("0.0.0.0", 0))
                .await
                .map_err(|e| format!("Serveur LAN indisponible : {e}"))?,
        };
        let actual_port = listener.local_addr().map(|a| a.port()).unwrap_or(wanted_port);
        self.bound_port.store(actual_port, Ordering::SeqCst);
        self.running.store(true, Ordering::SeqCst);

        let this = self.clone();
        tauri::async_runtime::spawn(async move {
            loop {
                let Ok((stream, addr)) = listener.accept().await else {
                    continue;
                };
                if !is_local_ip(addr.ip()) {
                    continue;
                }
                let srv = this.clone();
                tauri::async_runtime::spawn(async move {
                    let _ = srv.handle_client(stream).await;
                });
            }
        });

        Ok((lan_ip, actual_port, token))
    }

    pub async fn info_json(self: &Arc<Self>) -> Result<Value, String> {
        let (lan_ip, port, token) = self.ensure_started().await?;
        let setup_url = format!("http://{lan_ip}:{port}/setup?token={}", urlencoding::encode(&token));
        let setup_qr = StremioEngine::render_qr_svg(&setup_url).unwrap_or_default();
        Ok(json!({
            "running": true,
            "lanIp": lan_ip,
            "port": port,
            "token": token,
            "setupUrl": setup_url,
            "setupQrSvg": setup_qr
        }))
    }

    pub async fn create_sync_code(self: &Arc<Self>) -> Result<Value, String> {
        let (lan_ip, port, _token) = self.ensure_started().await?;
        self.create_sync_code_inner(lan_ip, port).await
    }

    async fn create_sync_code_inner(&self, lan_ip: String, port: u16) -> Result<Value, String> {
        let settings = self.storage.get_settings().await;
        let bundle = build_sync_payload(&settings);
        let payload_bytes = serde_json::to_vec(&bundle).map_err(|e| e.to_string())?;
        let code = generate_six_digit_code();
        let envelope = encrypt_sync_payload(&code, &payload_bytes, Duration::from_secs(SYNC_CODE_TTL_SECS));

        {
            let mut map = self.codes.write().await;
            let now = Instant::now();
            map.retain(|_, v| v.expires_at > now);
            map.insert(code.clone(), envelope);
        }

        let sync_url = format!("http://{lan_ip}:{port}/api/sync/code/{code}");
        let qr_svg = StremioEngine::render_qr_svg(&format!("moncloudi-sync://{lan_ip}:{port}/{code}"))
            .unwrap_or_default();
        Ok(json!({
            "code": code,
            "expiresInSec": SYNC_CODE_TTL_SECS,
            "lanIp": lan_ip,
            "port": port,
            "host": format!("{lan_ip}:{port}"),
            "url": sync_url,
            "qrSvg": qr_svg
        }))
    }

    pub async fn consume_sync_code_local(&self, code: &str) -> Result<Value, String> {
        let clean = code.trim();
        let entry = {
            let mut map = self.codes.write().await;
            let now = Instant::now();
            map.retain(|_, v| v.expires_at > now);
            map.remove(clean)
        }
        .ok_or_else(|| "Code de synchronisation invalide ou expiré".to_string())?;

        let plain = decrypt_sync_payload(clean, &entry)?;
        let payload: Value = serde_json::from_slice(&plain).map_err(|e| format!("Déchiffrement invalide : {e}"))?;
        Ok(json!({
            "ok": true,
            "code": clean,
            "encrypted": {
                "salt": entry.salt_hex,
                "ciphertext": entry.ciphertext_hex,
                "mac": entry.mac_hex
            },
            "payload": payload
        }))
    }

    pub async fn redeem_remote_sync_code(&self, http: &Client, host: &str, code: &str) -> Result<Value, String> {
        let clean_code = code.trim();
        if clean_code.len() != 6 || !clean_code.chars().all(|c| c.is_ascii_digit()) {
            return Err("Le code de synchronisation doit contenir 6 chiffres".into());
        }
        let clean_host = host.trim().trim_start_matches("http://").trim_start_matches("https://").trim_end_matches('/');
        if clean_host.is_empty() {
            return Err("Indiquez l'adresse IP:port de l'appareil MonCloudi sur votre réseau local".into());
        }
        let url = format!("http://{clean_host}/api/sync/code/{clean_code}");
        let resp = http
            .get(&url)
            .timeout(Duration::from_secs(12))
            .send()
            .await
            .map_err(|e| format!("Connexion LAN impossible ({url}) : {e}"))?;
        if !resp.status().is_success() {
            return Err(format!("Code refusé ou expiré (HTTP {})", resp.status()));
        }
        let body: Value = resp.json().await.map_err(|e| e.to_string())?;

        // Verify encrypted envelope if provided, otherwise fall back to payload
        let payload = if let Some(enc) = body.get("encrypted").filter(|e| e.is_object()) {
            let env = EncryptedSyncEnvelope {
                code: clean_code.to_string(),
                salt_hex: enc["salt"].as_str().unwrap_or("").to_string(),
                ciphertext_hex: enc["ciphertext"].as_str().unwrap_or("").to_string(),
                mac_hex: enc["mac"].as_str().unwrap_or("").to_string(),
                expires_at: Instant::now() + Duration::from_secs(60),
            };
            let plain = decrypt_sync_payload(clean_code, &env)?;
            serde_json::from_slice::<Value>(&plain).map_err(|e| e.to_string())?
        } else {
            body.get("payload")
                .cloned()
                .ok_or("Réponse de synchronisation LAN invalide")?
        };

        let saved = self.storage.save_settings(payload, true).await?;
        Ok(json!({ "ok": true, "settings": saved }))
    }

    async fn handle_client(self: &Arc<Self>, mut stream: TcpStream) -> std::io::Result<()> {
        let mut buf = Vec::with_capacity(8192);
        let mut chunk = [0u8; 4096];
        let mut content_length: usize = 0;
        let mut header_end: Option<usize> = None;

        loop {
            let n = match tokio::time::timeout(Duration::from_secs(5), stream.read(&mut chunk)).await {
                Ok(Ok(n)) => n,
                _ => break,
            };
            if n == 0 {
                break;
            }
            buf.extend_from_slice(&chunk[..n]);
            if header_end.is_none() {
                if let Some(pos) = find_subsequence(&buf, b"\r\n\r\n") {
                    header_end = Some(pos + 4);
                    let hdr_str = String::from_utf8_lossy(&buf[..pos]);
                    for line in hdr_str.lines() {
                        if let Some((k, v)) = line.split_once(':') {
                            if k.trim().eq_ignore_ascii_case("Content-Length") {
                                content_length = v.trim().parse().unwrap_or(0);
                            }
                        }
                    }
                }
            }
            if let Some(he) = header_end {
                if buf.len() >= he + content_length {
                    break;
                }
            }
            if buf.len() > 2 * 1024 * 1024 {
                break;
            }
        }
        if buf.is_empty() {
            return Ok(());
        }

        let split_at = header_end.unwrap_or(buf.len());
        let head_str = String::from_utf8_lossy(&buf[..split_at]);
        let body_bytes = if split_at < buf.len() { &buf[split_at..] } else { &[] };
        let mut lines = head_str.lines();
        let first = lines.next().unwrap_or("");
        let mut parts = first.split_whitespace();
        let method = parts.next().unwrap_or("GET");
        let raw_target = parts.next().unwrap_or("/");
        let (path, query_str) = raw_target.split_once('?').unwrap_or((raw_target, ""));

        if method.eq_ignore_ascii_case("OPTIONS") {
            return write_http(&mut stream, 204, "text/plain", "").await;
        }

        let mut token_hdr = String::new();
        for line in lines {
            if line.is_empty() {
                break;
            }
            if let Some((k, v)) = line.split_once(':') {
                if k.trim().eq_ignore_ascii_case("X-MonCloudi-Token") {
                    token_hdr = v.trim().to_string();
                }
            }
        }
        let query_token = parse_query_param(query_str, "token").unwrap_or_default();
        let provided_token = if !token_hdr.is_empty() { token_hdr } else { query_token };

        // 1. Public LAN one-time 6-digit sync code consumption: GET /api/sync/code/:code
        if method.eq_ignore_ascii_case("GET") && path.starts_with("/api/sync/code/") {
            let code = path.trim_start_matches("/api/sync/code/").trim_matches('/');
            return match self.consume_sync_code_local(code).await {
                Ok(val) => write_http(&mut stream, 200, "application/json", &val.to_string()).await,
                Err(msg) => write_http(&mut stream, 404, "application/json", &json!({ "error": msg }).to_string()).await,
            };
        }

        // 2. Browser Web Config & Playlist Editor: GET /setup (or GET /)
        if method.eq_ignore_ascii_case("GET") && (path == "/setup" || path == "/") {
            let settings = self.storage.get_settings().await;
            let expected = settings["companionToken"].as_str().unwrap_or("");
            let html = render_web_setup_html(expected, &provided_token);
            return write_http(&mut stream, 200, "text/html", &html).await;
        }

        // Token-authenticated endpoints
        let settings = self.storage.get_settings().await;
        let expected = settings["companionToken"].as_str().unwrap_or("");
        if expected.is_empty() || provided_token != expected {
            return write_http(&mut stream, 401, "application/json", r#"{"error":"token"}"#).await;
        }

        match (method, path) {
            ("POST", "/api/sync/code/create") => {
                let port = self.bound_port.load(Ordering::SeqCst);
                match self.create_sync_code_inner(detect_local_ipv4(), port).await {
                    Ok(val) => write_http(&mut stream, 200, "application/json", &val.to_string()).await,
                    Err(e) => write_http(&mut stream, 500, "application/json", &json!({ "error": e }).to_string()).await,
                }
            }
            ("GET", "/api/sync/accounts") | ("GET", "/api/setup/state") => {
                let body = build_sync_payload(&settings).to_string();
                write_http(&mut stream, 200, "application/json", &body).await
            }
            ("POST", "/api/setup/save") => {
                let parsed = serde_json::from_slice::<Value>(body_bytes);
                match parsed {
                    Ok(patch) if patch.is_object() => {
                        let safe_patch = filter_web_setup_patch(&patch);
                        match self.storage.save_settings(safe_patch, true).await {
                            Ok(saved) => {
                                let out = json!({ "ok": true, "state": build_sync_payload(&saved) }).to_string();
                                write_http(&mut stream, 200, "application/json", &out).await
                            }
                            Err(e) => write_http(&mut stream, 500, "application/json", &json!({ "error": e }).to_string()).await,
                        }
                    }
                    _ => write_http(&mut stream, 400, "application/json", r#"{"error":"invalid_json"}"#).await,
                }
            }
            ("GET", "/api/sync/bundle") => {
                let pid = settings["currentProfile"].as_str().unwrap_or("default");
                let lib = self.storage.load_library(pid);
                let body = json!({ "library": lib }).to_string();
                write_http(&mut stream, 200, "application/json", &body).await
            }
            _ => write_http(&mut stream, 404, "application/json", r#"{"error":"not_found"}"#).await,
        }
    }
}

fn build_sync_payload(settings: &Value) -> Value {
    json!({
        "profiles": settings["profiles"],
        "currentProfile": settings["currentProfile"],
        "theme": settings["theme"],
        "primaryColor": settings["primaryColor"],
        "language": settings["language"],
        "startupScreen": settings["startupScreen"],
        "updateChannel": settings["updateChannel"],
        "networkBufferPreset": settings["networkBufferPreset"],
        "preferBingeGroup": settings["preferBingeGroup"],
        "stillWatchingEpisodes": settings["stillWatchingEpisodes"],
        "favoriteTeams": settings["favoriteTeams"],
        "sportsAntiSpoiler": settings["sportsAntiSpoiler"],
        "stremioAccount": settings["stremioAccount"],
        "stremioAddons": settings["stremioAddons"],
        "iptvAccounts": settings["iptvAccounts"],
        "mediaServerAccounts": settings["mediaServerAccounts"],
        "sourcePreferences": settings["sourcePreferences"],
        "tmdbApiKey": settings["tmdbApiKey"]
    })
}

fn filter_web_setup_patch(raw: &Value) -> Value {
    let allowed = [
        "stremioAddons",
        "iptvAccounts",
        "mediaServerAccounts",
        "tmdbApiKey",
        "favoriteTeams",
        "sportsAntiSpoiler",
        "startupScreen",
        "updateChannel",
        "networkBufferPreset",
        "theme",
        "primaryColor",
    ];
    let mut out = serde_json::Map::new();
    if let Some(obj) = raw.as_object() {
        for key in allowed {
            if let Some(v) = obj.get(key) {
                out.insert(key.to_string(), v.clone());
            }
        }
    }
    Value::Object(out)
}

fn is_local_ip(ip: IpAddr) -> bool {
    match ip {
        IpAddr::V4(v4) => v4.is_loopback() || v4.is_private() || v4.is_link_local(),
        IpAddr::V6(v6) => v6.is_loopback(),
    }
}

pub fn detect_local_ipv4() -> String {
    if let Ok(sock) = UdpSocket::bind("0.0.0.0:0") {
        if sock.connect("8.8.8.8:80").is_ok() {
            if let Ok(local) = sock.local_addr() {
                if let IpAddr::V4(v4) = local.ip() {
                    if !v4.is_loopback() {
                        return v4.to_string();
                    }
                }
            }
        }
    }
    "127.0.0.1".to_string()
}

fn parse_query_param(query: &str, name: &str) -> Option<String> {
    for pair in query.split('&') {
        if let Some((k, v)) = pair.split_once('=') {
            if k == name {
                return Some(urlencoding::decode(v).map(|c| c.into_owned()).unwrap_or_else(|_| v.to_string()));
            }
        }
    }
    None
}

fn find_subsequence(haystack: &[u8], needle: &[u8]) -> Option<usize> {
    haystack.windows(needle.len()).position(|w| w == needle)
}

async fn write_http(stream: &mut TcpStream, status: u16, content_type: &str, body: &str) -> std::io::Result<()> {
    let reason = match status {
        200 => "OK",
        204 => "No Content",
        400 => "Bad Request",
        401 => "Unauthorized",
        500 => "Internal Server Error",
        _ => "Not Found",
    };
    let resp = format!(
        "HTTP/1.1 {status} {reason}\r\nContent-Type: {content_type}; charset=utf-8\r\nAccess-Control-Allow-Origin: *\r\nAccess-Control-Allow-Headers: X-MonCloudi-Token, Content-Type\r\nAccess-Control-Allow-Methods: GET, POST, OPTIONS\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}",
        body.len()
    );
    stream.write_all(resp.as_bytes()).await?;
    stream.flush().await
}

// =========================================================================
// Authenticated LAN Sync Code Encryption (SHA-256 + CTR Stream + HMAC-SHA256)
// Zero extra crate dependencies, constant-time MAC verify
// =========================================================================

fn generate_six_digit_code() -> String {
    let mut entropy = [0u8; 32];
    fill_entropy(&mut entropy);
    let digest = sha256(&entropy);
    let n = u32::from_be_bytes([digest[0], digest[1], digest[2], digest[3]]) % 1_000_000;
    format!("{n:06}")
}

fn generate_random_hex(byte_len: usize) -> String {
    let mut entropy = [0u8; 32];
    fill_entropy(&mut entropy);
    let digest = sha256(&entropy);
    to_hex(&digest[..byte_len.min(32)])
}

fn fill_entropy(out: &mut [u8; 32]) {
    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0);
    let pid = std::process::id();
    let ptr = out.as_ptr() as usize;
    let mut seed = Vec::with_capacity(48);
    seed.extend_from_slice(&nanos.to_le_bytes());
    seed.extend_from_slice(&pid.to_le_bytes());
    seed.extend_from_slice(&ptr.to_le_bytes());
    static COUNTER: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(1);
    let c = COUNTER.fetch_add(1, Ordering::Relaxed);
    seed.extend_from_slice(&c.to_le_bytes());
    *out = sha256(&seed);
}

pub fn encrypt_sync_payload(code: &str, plaintext: &[u8], ttl: Duration) -> EncryptedSyncEnvelope {
    let mut ent = [0u8; 32];
    fill_entropy(&mut ent);
    let salt = &ent[..16];
    let (enc_key, mac_key) = derive_keys(code, salt);
    let ciphertext = ctr_xor(&enc_key, salt, plaintext);
    let mut mac_input = Vec::with_capacity(salt.len() + ciphertext.len());
    mac_input.extend_from_slice(salt);
    mac_input.extend_from_slice(&ciphertext);
    let mac = hmac_sha256(&mac_key, &mac_input);
    EncryptedSyncEnvelope {
        code: code.to_string(),
        salt_hex: to_hex(salt),
        ciphertext_hex: to_hex(&ciphertext),
        mac_hex: to_hex(&mac),
        expires_at: Instant::now() + ttl,
    }
}

pub fn decrypt_sync_payload(code: &str, env: &EncryptedSyncEnvelope) -> Result<Vec<u8>, String> {
    if Instant::now() > env.expires_at {
        return Err("Code de synchronisation expiré".into());
    }
    let salt = from_hex(&env.salt_hex).ok_or("Sel hex invalide")?;
    let ciphertext = from_hex(&env.ciphertext_hex).ok_or("Chiffre hex invalide")?;
    let expected_mac = from_hex(&env.mac_hex).ok_or("MAC hex invalide")?;
    let (enc_key, mac_key) = derive_keys(code, &salt);

    let mut mac_input = Vec::with_capacity(salt.len() + ciphertext.len());
    mac_input.extend_from_slice(&salt);
    mac_input.extend_from_slice(&ciphertext);
    let computed_mac = hmac_sha256(&mac_key, &mac_input);

    if !ct_eq(&computed_mac, &expected_mac) {
        return Err("Code incorrect ou données altérées (échec vérification HMAC)".into());
    }
    Ok(ctr_xor(&enc_key, &salt, &ciphertext))
}

fn derive_keys(code: &str, salt: &[u8]) -> ([u8; 32], [u8; 32]) {
    let mut state = hmac_sha256(code.as_bytes(), salt);
    for round in 0u32..256 {
        let mut buf = Vec::with_capacity(36);
        buf.extend_from_slice(&state);
        buf.extend_from_slice(&round.to_be_bytes());
        state = hmac_sha256(code.as_bytes(), &buf);
    }
    let enc_key = hmac_sha256(&state, b"moncloudi-sync-enc-v5");
    let mac_key = hmac_sha256(&state, b"moncloudi-sync-mac-v5");
    (enc_key, mac_key)
}

fn ctr_xor(key: &[u8; 32], salt: &[u8], data: &[u8]) -> Vec<u8> {
    let mut out = vec![0u8; data.len()];
    let mut counter: u64 = 0;
    let mut offset = 0;
    while offset < data.len() {
        let mut blk_in = Vec::with_capacity(salt.len() + 8);
        blk_in.extend_from_slice(salt);
        blk_in.extend_from_slice(&counter.to_be_bytes());
        let ks = hmac_sha256(key, &blk_in);
        let take = (data.len() - offset).min(32);
        for i in 0..take {
            out[offset + i] = data[offset + i] ^ ks[i];
        }
        offset += take;
        counter += 1;
    }
    out
}

fn ct_eq(a: &[u8], b: &[u8]) -> bool {
    if a.len() != b.len() {
        return false;
    }
    let mut diff = 0u8;
    for (&x, &y) in a.iter().zip(b.iter()) {
        diff |= x ^ y;
    }
    diff == 0
}

fn to_hex(bytes: &[u8]) -> String {
    let mut s = String::with_capacity(bytes.len() * 2);
    for b in bytes {
        s.push_str(&format!("{b:02x}"));
    }
    s
}

fn from_hex(s: &str) -> Option<Vec<u8>> {
    if s.len() % 2 != 0 {
        return None;
    }
    let mut out = Vec::with_capacity(s.len() / 2);
    let bytes = s.as_bytes();
    for i in (0..bytes.len()).step_by(2) {
        let hi = (bytes[i] as char).to_digit(16)? as u8;
        let lo = (bytes[i + 1] as char).to_digit(16)? as u8;
        out.push((hi << 4) | lo);
    }
    Some(out)
}

fn hmac_sha256(key: &[u8], data: &[u8]) -> [u8; 32] {
    let mut k_block = [0u8; 64];
    if key.len() > 64 {
        let h = sha256(key);
        k_block[..32].copy_from_slice(&h);
    } else {
        k_block[..key.len()].copy_from_slice(key);
    }
    let mut ipad = [0x36u8; 64];
    let mut opad = [0x5cu8; 64];
    for i in 0..64 {
        ipad[i] ^= k_block[i];
        opad[i] ^= k_block[i];
    }
    let mut inner = Vec::with_capacity(64 + data.len());
    inner.extend_from_slice(&ipad);
    inner.extend_from_slice(data);
    let inner_hash = sha256(&inner);
    let mut outer = Vec::with_capacity(96);
    outer.extend_from_slice(&opad);
    outer.extend_from_slice(&inner_hash);
    sha256(&outer)
}

fn sha256(data: &[u8]) -> [u8; 32] {
    const K: [u32; 64] = [
        0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
        0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
        0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
        0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
    ];
    let mut h: [u32; 8] = [
        0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19,
    ];
    let bit_len = (data.len() as u64) * 8;
    let mut msg = data.to_vec();
    msg.push(0x80);
    while (msg.len() % 64) != 56 {
        msg.push(0);
    }
    msg.extend_from_slice(&bit_len.to_be_bytes());

    for chunk in msg.chunks_exact(64) {
        let mut w = [0u32; 64];
        for i in 0..16 {
            w[i] = u32::from_be_bytes([chunk[i * 4], chunk[i * 4 + 1], chunk[i * 4 + 2], chunk[i * 4 + 3]]);
        }
        for i in 16..64 {
            let s0 = w[i - 15].rotate_right(7) ^ w[i - 15].rotate_right(18) ^ (w[i - 15] >> 3);
            let s1 = w[i - 2].rotate_right(17) ^ w[i - 2].rotate_right(19) ^ (w[i - 2] >> 10);
            w[i] = w[i - 16].wrapping_add(s0).wrapping_add(w[i - 7]).wrapping_add(s1);
        }
        let [mut a, mut b, mut c, mut d, mut e, mut f, mut g, mut hh] = h;
        for i in 0..64 {
            let s1 = e.rotate_right(6) ^ e.rotate_right(11) ^ e.rotate_right(25);
            let ch = (e & f) ^ ((!e) & g);
            let t1 = hh.wrapping_add(s1).wrapping_add(ch).wrapping_add(K[i]).wrapping_add(w[i]);
            let s0 = a.rotate_right(2) ^ a.rotate_right(13) ^ a.rotate_right(22);
            let maj = (a & b) ^ (a & c) ^ (b & c);
            let t2 = s0.wrapping_add(maj);
            hh = g;
            g = f;
            f = e;
            e = d.wrapping_add(t1);
            d = c;
            c = b;
            b = a;
            a = t1.wrapping_add(t2);
        }
        h[0] = h[0].wrapping_add(a);
        h[1] = h[1].wrapping_add(b);
        h[2] = h[2].wrapping_add(c);
        h[3] = h[3].wrapping_add(d);
        h[4] = h[4].wrapping_add(e);
        h[5] = h[5].wrapping_add(f);
        h[6] = h[6].wrapping_add(g);
        h[7] = h[7].wrapping_add(hh);
    }
    let mut out = [0u8; 32];
    for (i, word) in h.iter().enumerate() {
        out[i * 4..i * 4 + 4].copy_from_slice(&word.to_be_bytes());
    }
    out
}

// =========================================================================
// Mobile-Friendly Browser Web Config & Playlist Editor (`GET /setup`)
// =========================================================================

pub fn render_web_setup_html(expected_token: &str, provided_token: &str) -> String {
    let prefilled = if !provided_token.is_empty() && provided_token == expected_token {
        provided_token
    } else {
        ""
    };
    format!(
        r##"<!DOCTYPE html>
<html lang="fr">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width, initial-scale=1" />
<title>MonCloudi — Configuration Web LAN</title>
<style>
  :root {{ --bg:#08090e; --card:#141621; --hi:#1d2030; --accent:#3D50FA; --txt:#fff; --mut:#9ba1b6; --bad:#e5484d; --ok:#4caf50; }}
  * {{ box-sizing:border-box; margin:0; padding:0; }}
  body {{ background:var(--bg); color:var(--txt); font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif; padding:18px; max-width:720px; margin:0 auto; }}
  h1 {{ font-size:24px; margin-bottom:4px; }}
  .sub {{ color:var(--mut); font-size:13.5px; margin-bottom:18px; }}
  .card {{ background:var(--card); border:1px solid rgba(255,255,255,0.08); border-radius:14px; padding:16px; margin-bottom:14px; }}
  h2 {{ font-size:16.5px; margin-bottom:10px; }}
  input, select {{ width:100%; background:var(--hi); border:1px solid rgba(255,255,255,0.14); color:#fff; border-radius:9px; padding:10px 12px; font-size:14px; margin-bottom:8px; }}
  button {{ background:var(--accent); color:#fff; border:none; border-radius:9px; padding:10px 16px; font-weight:600; font-size:14px; cursor:pointer; }}
  button.sec {{ background:var(--hi); }}
  button.del {{ background:rgba(229,72,77,0.2); color:#ff8086; padding:6px 10px; font-size:12px; }}
  .row {{ display:flex; gap:8px; flex-wrap:wrap; align-items:center; }}
  .item {{ display:flex; align-items:center; justify-content:space-between; background:var(--hi); padding:10px 12px; border-radius:9px; margin-bottom:7px; gap:8px; }}
  .item-t {{ font-weight:600; font-size:14px; }}
  .item-s {{ font-size:12px; color:var(--mut); word-break:break-all; }}
  #toast {{ position:fixed; bottom:18px; left:50%; transform:translateX(-50%); background:#1d2030; border:1px solid var(--accent); padding:10px 18px; border-radius:999px; display:none; }}
</style>
</head>
<body>
  <h1>MonCloudi · Configuration Web</h1>
  <p class="sub">Éditeur de playlists & comptes en direct sur votre réseau local Wi-Fi.</p>
  <div id="auth-box" class="card">
    <h2>Jeton LAN</h2>
    <input id="tok" value="{prefilled}" placeholder="Jeton Companion (scanné via QR)" />
    <button onclick="loadState()">Charger la configuration</button>
  </div>
  <div id="editor" style="display:none;">
    <div class="card">
      <h2>Comptes IPTV (Xtream / M3U / Stalker)</h2>
      <div id="iptv-list"></div>
      <select id="ip-kind">
        <option value="XTREAM">Xtream Codes</option>
        <option value="M3U">Playlist M3U</option>
        <option value="STALKER">Stalker / Ministra (MAC)</option>
      </select>
      <input id="ip-name" placeholder="Nom (ex. Mon IPTV)" />
      <input id="ip-url" placeholder="URL serveur / M3U / Portail Stalker" />
      <input id="ip-user" placeholder="Utilisateur (Xtream)" />
      <input id="ip-pass" type="password" placeholder="Mot de passe (Xtream)" />
      <input id="ip-mac" placeholder="Adresse MAC (Stalker, ex. 00:1A:79:...)" />
      <button onclick="addIptv()">+ Ajouter IPTV</button>
    </div>
    <div class="card">
      <h2>Addons Stremio</h2>
      <div id="stremio-list"></div>
      <input id="st-url" placeholder="https://.../manifest.json" />
      <input id="st-name" placeholder="Nom (optionnel)" />
      <button onclick="addStremio()">+ Ajouter Addon Stremio</button>
    </div>
    <div class="card">
      <h2>Équipes Favorites (Sports) & Clé TMDB</h2>
      <input id="fav-teams" placeholder="Équipes séparées par virgule (ex. PSG, Real Madrid, Lakers)" />
      <input id="tmdb-key" placeholder="Clé API TMDB v3 (optionnelle)" />
      <button onclick="saveAll()">Enregistrer sur MonCloudi</button>
    </div>
  </div>
  <div id="toast"></div>
<script>
let state = {{ iptvAccounts: [], stremioAddons: [], favoriteTeams: [], tmdbApiKey: "" }};
function toast(m) {{ const t = document.getElementById('toast'); t.textContent = m; t.style.display = 'block'; setTimeout(() => t.style.display = 'none', 2800); }}
function tok() {{ return document.getElementById('tok').value.trim(); }}
async function loadState() {{
  try {{
    const r = await fetch('/api/setup/state', {{ headers: {{ 'X-MonCloudi-Token': tok() }} }});
    if (!r.ok) {{ toast('Jeton invalide'); return; }}
    state = await r.json();
    document.getElementById('editor').style.display = 'block';
    document.getElementById('auth-box').style.display = 'none';
    render();
    toast('Configuration chargée !');
  }} catch (e) {{ toast('Erreur réseau'); }}
}}
function render() {{
  const il = document.getElementById('iptv-list');
  il.innerHTML = (state.iptvAccounts || []).map((a, i) => `<div class="item"><div><div class="item-t">${{a.name}} (${{a.kind || 'XTREAM'}})</div><div class="item-s">${{a.url}}</div></div><button class="del" onclick="delIptv(${{i}})">Suppr.</button></div>`).join('') || '<p class="sub">Aucun compte IPTV</p>';
  const sl = document.getElementById('stremio-list');
  sl.innerHTML = (state.stremioAddons || []).map((a, i) => `<div class="item"><div><div class="item-t">${{a.name || a.manifestUrl}}</div><div class="item-s">${{a.manifestUrl}}</div></div><button class="del" onclick="delStremio(${{i}})">Suppr.</button></div>`).join('') || '<p class="sub">Aucun addon Stremio</p>';
  document.getElementById('fav-teams').value = (state.favoriteTeams || []).join(', ');
  document.getElementById('tmdb-key').value = state.tmdbApiKey || '';
}}
async function saveAll() {{
  state.favoriteTeams = document.getElementById('fav-teams').value.split(',').map(s => s.trim()).filter(Boolean);
  state.tmdbApiKey = document.getElementById('tmdb-key').value.trim();
  const r = await fetch('/api/setup/save', {{
    method: 'POST',
    headers: {{ 'Content-Type': 'application/json', 'X-MonCloudi-Token': tok() }},
    body: JSON.stringify({{
      iptvAccounts: state.iptvAccounts || [],
      stremioAddons: state.stremioAddons || [],
      favoriteTeams: state.favoriteTeams,
      tmdbApiKey: state.tmdbApiKey
    }})
  }});
  if (r.ok) {{ toast('Enregistré sur MonCloudi !'); render(); }} else {{ toast('Échec de sauvegarde'); }}
}}
function addIptv() {{
  const url = document.getElementById('ip-url').value.trim();
  if (!url) return;
  const kind = document.getElementById('ip-kind').value;
  state.iptvAccounts = state.iptvAccounts || [];
  state.iptvAccounts.push({{
    id: 'iptv_' + Date.now(),
    name: document.getElementById('ip-name').value.trim() || ('IPTV ' + kind),
    kind: kind,
    url: url,
    username: document.getElementById('ip-user').value.trim(),
    password: document.getElementById('ip-pass').value.trim(),
    macAddress: document.getElementById('ip-mac').value.trim(),
    epgUrl: '',
    hiddenKeywords: '',
    enabled: true
  }});
  document.getElementById('ip-name').value = '';
  document.getElementById('ip-url').value = '';
  saveAll();
}}
function delIptv(i) {{ state.iptvAccounts.splice(i, 1); saveAll(); }}
function addStremio() {{
  const url = document.getElementById('st-url').value.trim();
  if (!url) return;
  state.stremioAddons = state.stremioAddons || [];
  state.stremioAddons.push({{ manifestUrl: url, name: document.getElementById('st-name').value.trim() || url, enabled: true, fromAccount: false }});
  document.getElementById('st-url').value = '';
  document.getElementById('st-name').value = '';
  saveAll();
}}
function delStremio(i) {{ state.stremioAddons.splice(i, 1); saveAll(); }}
if (tok()) loadState();
</script>
</body>
</html>"##
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sync_code_encryption_roundtrip_and_tamper_detection() {
        let payload = br#"{"iptvAccounts":[{"name":"Salon"}],"favoriteTeams":["PSG"]}"#;
        let code = "482915";
        let env = encrypt_sync_payload(code, payload, Duration::from_secs(60));
        assert_ne!(env.ciphertext_hex, to_hex(payload));

        // Correct code decrypts cleanly
        let dec = decrypt_sync_payload(code, &env).unwrap();
        assert_eq!(dec, payload);

        // Wrong 6-digit code rejected
        assert!(decrypt_sync_payload("000000", &env).is_err());

        // Tampered ciphertext rejected via HMAC-SHA256
        let mut tampered = env.clone();
        tampered.ciphertext_hex.replace_range(0..2, if &env.ciphertext_hex[0..2] == "ff" { "00" } else { "ff" });
        assert!(decrypt_sync_payload(code, &tampered).is_err());
    }

    #[test]
    fn generates_valid_6_digit_codes_and_setup_html() {
        let code = generate_six_digit_code();
        assert_eq!(code.len(), 6);
        assert!(code.chars().all(|c| c.is_ascii_digit()));
        let html = render_web_setup_html("tok123", "tok123");
        assert!(html.contains("MonCloudi · Configuration Web"));
        assert!(html.contains("STALKER"));
    }
}
