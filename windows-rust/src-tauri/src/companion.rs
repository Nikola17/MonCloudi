use aes_gcm::aead::rand_core::RngCore;
use aes_gcm::aead::{Aead, KeyInit, OsRng};
use aes_gcm::{Aes256Gcm, Nonce};
use base64::engine::general_purpose::STANDARD as BASE64;
use base64::Engine;
use pbkdf2::pbkdf2_hmac;
use reqwest::Client;
use serde_json::{json, Value};
use sha2::Sha256;
use std::collections::HashMap;
use std::net::{IpAddr, UdpSocket};
use std::sync::atomic::{AtomicBool, AtomicU16, AtomicU32, AtomicU64, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream};
use tokio::sync::RwLock;

use crate::storage::Storage;
use crate::stremio::StremioEngine;

const SYNC_CODE_TTL_SECS: u64 = 600;
pub const PBKDF2_ITERATIONS: u32 = 65_536;
const MAX_FAILED_CODE_ATTEMPTS: u32 = 5;
const FAILED_CODE_WINDOW_MS: u64 = 60_000;

#[derive(Debug, Clone)]
pub struct EncryptedSyncEnvelope {
    pub iterations: u32,
    pub salt_b64: String,
    pub iv_b64: String,
    pub ciphertext_b64: String,
    pub expires_at: Instant,
}

pub struct CompanionServer {
    storage: Arc<Storage>,
    codes: RwLock<HashMap<String, EncryptedSyncEnvelope>>,
    running: AtomicBool,
    bound_port: AtomicU16,
    failed_code_attempts: AtomicU32,
    last_failed_attempt_ms: AtomicU64,
}

impl CompanionServer {
    pub fn new(storage: Arc<Storage>) -> Arc<Self> {
        Arc::new(Self {
            storage,
            codes: RwLock::new(HashMap::new()),
            running: AtomicBool::new(false),
            bound_port: AtomicU16::new(0),
            failed_code_attempts: AtomicU32::new(0),
            last_failed_attempt_ms: AtomicU64::new(0),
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
            token = generate_random_hex(16);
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
        let envelope = encrypt_sync_payload(&code, &payload_bytes, Duration::from_secs(SYNC_CODE_TTL_SECS))?;

        {
            let mut map = self.codes.write().await;
            let now = Instant::now();
            map.retain(|_, v| v.expires_at > now);
            map.insert(code.clone(), envelope);
        }
        self.failed_code_attempts.store(0, Ordering::SeqCst);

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

    /// Consumes a one-time 6-digit LAN sync code and returns ONLY the AES-256-GCM encrypted
    /// envelope (never plaintext!). Enforces brute-force rate limiting (5 failures / 60s).
    pub async fn consume_sync_code_local(&self, code: &str) -> Result<Value, (u16, String)> {
        let now_ms = current_epoch_ms();
        let last_fail = self.last_failed_attempt_ms.load(Ordering::SeqCst);
        if now_ms.saturating_sub(last_fail) > FAILED_CODE_WINDOW_MS {
            self.failed_code_attempts.store(0, Ordering::SeqCst);
        }
        if self.failed_code_attempts.load(Ordering::SeqCst) >= MAX_FAILED_CODE_ATTEMPTS {
            return Err((429, "Trop de tentatives. Réessayez dans 1 minute.".to_string()));
        }

        let clean = code.trim();
        let valid_format = clean.len() == 6 && clean.chars().all(|c| c.is_ascii_digit());
        let entry = if valid_format {
            let mut map = self.codes.write().await;
            let now = Instant::now();
            map.retain(|_, v| v.expires_at > now);
            map.remove(clean)
        } else {
            None
        };

        let Some(entry) = entry else {
            self.last_failed_attempt_ms.store(now_ms, Ordering::SeqCst);
            let count = self.failed_code_attempts.fetch_add(1, Ordering::SeqCst) + 1;
            if count >= MAX_FAILED_CODE_ATTEMPTS {
                self.codes.write().await.clear();
            }
            return Err((404, "Code de synchronisation invalide ou expiré".to_string()));
        };

        self.failed_code_attempts.store(0, Ordering::SeqCst);
        Ok(json!({
            "alg": "AES-256-GCM",
            "kdf": "PBKDF2-SHA256",
            "iterations": entry.iterations,
            "salt": entry.salt_b64,
            "iv": entry.iv_b64,
            "ciphertext": entry.ciphertext_b64
        }))
    }

    pub async fn redeem_remote_sync_code(&self, http: &Client, host: &str, code: &str) -> Result<Value, String> {
        let clean_code = code.trim();
        if clean_code.len() != 6 || !clean_code.chars().all(|c| c.is_ascii_digit()) {
            return Err("Le code de synchronisation doit contenir 6 chiffres".into());
        }
        let clean_host = host
            .trim()
            .trim_start_matches("http://")
            .trim_start_matches("https://")
            .trim_end_matches('/');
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

        // Strictly require an AES-256-GCM encrypted envelope (never accept plaintext payloads)
        let enc_obj = if body.get("ciphertext").is_some() && body.get("iv").is_some() && body.get("salt").is_some() {
            &body
        } else if let Some(nested) = body.get("encrypted").filter(|e| e.is_object()) {
            nested
        } else {
            return Err("Réponse LAN non chiffrée refusée par sécurité".into());
        };

        let env = EncryptedSyncEnvelope {
            iterations: enc_obj["iterations"]
                .as_u64()
                .map(|n| n.clamp(1, 500_000) as u32)
                .unwrap_or(PBKDF2_ITERATIONS),
            salt_b64: enc_obj["salt"].as_str().unwrap_or("").to_string(),
            iv_b64: enc_obj["iv"].as_str().unwrap_or("").to_string(),
            ciphertext_b64: enc_obj["ciphertext"].as_str().unwrap_or("").to_string(),
            expires_at: Instant::now() + Duration::from_secs(60),
        };
        let plain = decrypt_sync_payload(clean_code, &env)?;
        let decoded: Value = serde_json::from_slice::<Value>(&plain).map_err(|e| e.to_string())?;
        let patch = normalize_imported_sync_payload(&decoded);
        let saved = self.storage.save_settings(patch, true).await?;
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

        // 1. One-time 6-digit encrypted LAN sync code consumption: GET /api/sync/code/:code
        // Returns ONLY AES-256-GCM ciphertext (rate-limited, never plaintext).
        if method.eq_ignore_ascii_case("GET") && path.starts_with("/api/sync/code/") {
            let code = path.trim_start_matches("/api/sync/code/").trim_matches('/');
            return match self.consume_sync_code_local(code).await {
                Ok(val) => write_http(&mut stream, 200, "application/json", &val.to_string()).await,
                Err((status, msg)) => {
                    write_http(&mut stream, status, "application/json", &json!({ "error": msg }).to_string()).await
                }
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

fn normalize_imported_sync_payload(raw: &Value) -> Value {
    let source = raw
        .get("accounts")
        .filter(|v| v.is_object())
        .or_else(|| raw.get("settings").filter(|v| v.is_object()))
        .unwrap_or(raw);
    let allowed = [
        "profiles",
        "currentProfile",
        "theme",
        "primaryColor",
        "language",
        "startupScreen",
        "updateChannel",
        "networkBufferPreset",
        "preferBingeGroup",
        "stillWatchingEpisodes",
        "favoriteTeams",
        "sportsAntiSpoiler",
        "stremioAccount",
        "stremioAddons",
        "iptvAccounts",
        "mediaServerAccounts",
        "sourcePreferences",
        "tmdbApiKey",
    ];
    let mut out = serde_json::Map::new();
    if let Some(obj) = source.as_object() {
        for key in allowed {
            if let Some(v) = obj.get(key) {
                if !v.is_null() {
                    out.insert(key.to_string(), v.clone());
                }
            }
        }
    }
    Value::Object(out)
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

fn current_epoch_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

async fn write_http(stream: &mut TcpStream, status: u16, content_type: &str, body: &str) -> std::io::Result<()> {
    let reason = match status {
        200 => "OK",
        204 => "No Content",
        400 => "Bad Request",
        401 => "Unauthorized",
        403 => "Forbidden",
        429 => "Too Many Requests",
        500 => "Internal Server Error",
        _ => "Not Found",
    };
    let resp = format!(
        "HTTP/1.1 {status} {reason}\r\nContent-Type: {content_type}; charset=utf-8\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}",
        body.len()
    );
    stream.write_all(resp.as_bytes()).await?;
    stream.flush().await
}

// =========================================================================
// Authenticated LAN Sync Code Encryption (AES-256-GCM + PBKDF2-HMAC-SHA256)
// Wire-compatible with Desktop Kotlin CompanionServer, Android TV & TizenOS
// =========================================================================

fn generate_six_digit_code() -> String {
    let mut bytes = [0u8; 4];
    OsRng.fill_bytes(&mut bytes);
    let n = u32::from_be_bytes(bytes) % 1_000_000;
    format!("{n:06}")
}

fn generate_random_hex(byte_len: usize) -> String {
    let mut buf = vec![0u8; byte_len.min(64)];
    OsRng.fill_bytes(&mut buf);
    let mut out = String::with_capacity(buf.len() * 2);
    for b in buf {
        out.push_str(&format!("{b:02x}"));
    }
    out
}

fn derive_aes256_key(code: &str, salt: &[u8], iterations: u32) -> Result<[u8; 32], String> {
    let clean = code.trim();
    if clean.len() != 6 || !clean.chars().all(|c| c.is_ascii_digit()) {
        return Err("Le code de synchronisation doit contenir exactement 6 chiffres".into());
    }
    let mut key = [0u8; 32];
    pbkdf2_hmac::<Sha256>(clean.as_bytes(), salt, iterations.max(1), &mut key);
    Ok(key)
}

pub fn encrypt_sync_payload(code: &str, plaintext: &[u8], ttl: Duration) -> Result<EncryptedSyncEnvelope, String> {
    let mut salt = [0u8; 16];
    let mut iv = [0u8; 12];
    OsRng.fill_bytes(&mut salt);
    OsRng.fill_bytes(&mut iv);
    let key = derive_aes256_key(code, &salt, PBKDF2_ITERATIONS)?;
    let cipher = Aes256Gcm::new(&key.into());
    let ciphertext = cipher
        .encrypt(Nonce::from_slice(&iv), plaintext)
        .map_err(|_| "Échec du chiffrement AES-256-GCM".to_string())?;
    Ok(EncryptedSyncEnvelope {
        iterations: PBKDF2_ITERATIONS,
        salt_b64: BASE64.encode(salt),
        iv_b64: BASE64.encode(iv),
        ciphertext_b64: BASE64.encode(ciphertext),
        expires_at: Instant::now() + ttl,
    })
}

pub fn decrypt_sync_payload(code: &str, env: &EncryptedSyncEnvelope) -> Result<Vec<u8>, String> {
    if Instant::now() > env.expires_at {
        return Err("Code de synchronisation expiré".into());
    }
    let salt = BASE64.decode(env.salt_b64.trim()).map_err(|_| "Sel base64 invalide")?;
    let iv = BASE64.decode(env.iv_b64.trim()).map_err(|_| "IV base64 invalide")?;
    if iv.len() != 12 {
        return Err("IV AES-GCM invalide (12 octets requis)".into());
    }
    let ciphertext = BASE64
        .decode(env.ciphertext_b64.trim())
        .map_err(|_| "Charge chiffrée base64 invalide")?;
    let key = derive_aes256_key(code, &salt, env.iterations)?;
    let cipher = Aes256Gcm::new(&key.into());
    cipher
        .decrypt(Nonce::from_slice(&iv), ciphertext.as_ref())
        .map_err(|_| "Code incorrect ou données altérées (échec vérification AES-GCM)".into())
}

fn escape_html_attr(raw: &str) -> String {
    raw.replace('&', "&amp;")
        .replace('"', "&quot;")
        .replace('<', "&lt;")
        .replace('>', "&gt;")
        .replace('\'', "&#39;")
}

// =========================================================================
// Mobile-Friendly Browser Web Config & Playlist Editor (`GET /setup`)
// =========================================================================

pub fn render_web_setup_html(expected_token: &str, provided_token: &str) -> String {
    let prefilled = if !provided_token.is_empty() && provided_token == expected_token {
        escape_html_attr(provided_token)
    } else {
        String::new()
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
function escH(s) {{ return String(s == null ? '' : s).replace(/[&<>"']/g, c => ({{'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}}[c])); }}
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
  il.innerHTML = (state.iptvAccounts || []).map((a, i) => `<div class="item"><div><div class="item-t">${{escH(a.name)}} (${{escH(a.kind || 'XTREAM')}})</div><div class="item-s">${{escH(a.url)}}</div></div><button class="del" onclick="delIptv(${{i}})">Suppr.</button></div>`).join('') || '<p class="sub">Aucun compte IPTV</p>';
  const sl = document.getElementById('stremio-list');
  sl.innerHTML = (state.stremioAddons || []).map((a, i) => `<div class="item"><div><div class="item-t">${{escH(a.name || a.manifestUrl)}}</div><div class="item-s">${{escH(a.manifestUrl)}}</div></div><button class="del" onclick="delStremio(${{i}})">Suppr.</button></div>`).join('') || '<p class="sub">Aucun addon Stremio</p>';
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
        let payload = br#"{"iptvAccounts":[{"name":"Salon","password":"secret"}],"favoriteTeams":["PSG"]}"#;
        let code = "482915";
        let env = encrypt_sync_payload(code, payload, Duration::from_secs(60)).unwrap();
        assert_eq!(env.iterations, PBKDF2_ITERATIONS);
        assert!(!env.ciphertext_b64.contains("Salon"));
        assert!(!env.ciphertext_b64.contains("secret"));

        // Correct code decrypts cleanly
        let dec = decrypt_sync_payload(code, &env).unwrap();
        assert_eq!(dec, payload);

        // Wrong 6-digit code rejected by AES-256-GCM tag verification
        assert!(decrypt_sync_payload("000000", &env).is_err());

        // Tampered ciphertext rejected via GCM authentication tag
        let mut raw_ct = BASE64.decode(&env.ciphertext_b64).unwrap();
        raw_ct[0] ^= 0xFF;
        let mut tampered = env.clone();
        tampered.ciphertext_b64 = BASE64.encode(raw_ct);
        assert!(decrypt_sync_payload(code, &tampered).is_err());
    }

    #[tokio::test]
    async fn consume_sync_code_never_returns_plaintext_and_rate_limits() {
        let tmp = std::env::temp_dir().join(format!("moncloudi_sync_test_{}", current_epoch_ms()));
        std::env::set_var("MONCLOUDI_HOME", &tmp);
        let storage = Storage::load();
        let _ = storage
            .save_settings(
                json!({
                    "tmdbApiKey": "SUPER_SECRET_TMDB_KEY_999",
                    "favoriteTeams": ["PSG"]
                }),
                true,
            )
            .await;
        let srv = CompanionServer::new(storage);
        let created = srv.create_sync_code_inner("127.0.0.1".into(), 8787).await.unwrap();
        let code = created["code"].as_str().unwrap().to_string();

        // Consuming valid code returns ONLY encrypted AES-GCM envelope, never plaintext!
        let res = srv.consume_sync_code_local(&code).await.unwrap();
        let serialized = res.to_string();
        assert!(res.get("payload").is_none(), "Plaintext payload MUST NOT be returned");
        assert!(!serialized.contains("SUPER_SECRET_TMDB_KEY_999"));
        assert_eq!(res["alg"], "AES-256-GCM");
        assert_eq!(res["iterations"], PBKDF2_ITERATIONS);

        // Decrypting with the 6-digit code recovers the settings
        let env = EncryptedSyncEnvelope {
            iterations: res["iterations"].as_u64().unwrap() as u32,
            salt_b64: res["salt"].as_str().unwrap().into(),
            iv_b64: res["iv"].as_str().unwrap().into(),
            ciphertext_b64: res["ciphertext"].as_str().unwrap().into(),
            expires_at: Instant::now() + Duration::from_secs(60),
        };
        let decrypted: Value = serde_json::from_slice(&decrypt_sync_payload(&code, &env).unwrap()).unwrap();
        assert_eq!(decrypted["tmdbApiKey"], "SUPER_SECRET_TMDB_KEY_999");

        // Code is single-use: second attempt fails
        assert_eq!(srv.consume_sync_code_local(&code).await.unwrap_err().0, 404);

        // 5 wrong attempts trigger HTTP 429 rate-limit lockout
        for _ in 0..4 {
            assert_eq!(srv.consume_sync_code_local("000000").await.unwrap_err().0, 404);
        }
        assert_eq!(srv.consume_sync_code_local("000000").await.unwrap_err().0, 429);
        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn generates_valid_6_digit_codes_and_setup_html() {
        let code = generate_six_digit_code();
        assert_eq!(code.len(), 6);
        assert!(code.chars().all(|c| c.is_ascii_digit()));
        let html = render_web_setup_html("tok123", "tok123");
        assert!(html.contains("MonCloudi · Configuration Web"));
        assert!(html.contains("STALKER"));
        assert!(html.contains("escH("));
    }
}
