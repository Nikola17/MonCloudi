use serde_json::json;
use std::net::IpAddr;
use std::sync::Arc;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream};

use crate::storage::Storage;

/// Ultra-lightweight native Rust LAN Companion HTTP server (zero framework overhead).
/// Allows LAN clients to synchronize settings/accounts/library over the local network only.
pub fn spawn_if_enabled(storage: Arc<Storage>) {
    tauri::async_runtime::spawn(async move {
        let settings = storage.get_settings().await;
        if !settings["companionEnabled"].as_bool().unwrap_or(false) {
            return;
        }
        let port = settings["companionPort"].as_u64().unwrap_or(8787) as u16;
        let listener = match TcpListener::bind(("0.0.0.0", port)).await {
            Ok(l) => l,
            Err(_) => return, // Port already bound (e.g. another instance) — stay silent
        };
        loop {
            let Ok((stream, addr)) = listener.accept().await else {
                continue;
            };
            if !is_local_ip(addr.ip()) {
                continue;
            }
            let st = storage.clone();
            tauri::async_runtime::spawn(async move {
                let _ = handle_client(stream, st).await;
            });
        }
    });
}

fn is_local_ip(ip: IpAddr) -> bool {
    match ip {
        IpAddr::V4(v4) => v4.is_loopback() || v4.is_private() || v4.is_link_local(),
        IpAddr::V6(v6) => v6.is_loopback(),
    }
}

async fn handle_client(mut stream: TcpStream, storage: Arc<Storage>) -> std::io::Result<()> {
    let mut buf = vec![0u8; 8192];
    let n = stream.read(&mut buf).await?;
    if n == 0 {
        return Ok(());
    }
    let req = String::from_utf8_lossy(&buf[..n]);
    let mut lines = req.lines();
    let first = lines.next().unwrap_or("");
    let mut parts = first.split_whitespace();
    let method = parts.next().unwrap_or("GET");
    let raw_path = parts.next().unwrap_or("/");
    let path = raw_path.split('?').next().unwrap_or("/");

    if method.eq_ignore_ascii_case("OPTIONS") {
        return write_http(&mut stream, 204, "text/plain", "").await;
    }

    let mut token_hdr = "";
    for line in lines {
        if line.is_empty() {
            break;
        }
        if let Some((k, v)) = line.split_once(':') {
            if k.trim().eq_ignore_ascii_case("X-MonCloudi-Token") {
                token_hdr = v.trim();
            }
        }
    }

    let settings = storage.get_settings().await;
    let expected = settings["companionToken"].as_str().unwrap_or("");
    if expected.is_empty() || token_hdr != expected {
        return write_http(&mut stream, 401, "application/json", r#"{"error":"token"}"#).await;
    }

    match (method, path) {
        ("GET", "/api/sync/accounts") => {
            let body = json!({
                "profiles": settings["profiles"],
                "currentProfile": settings["currentProfile"],
                "theme": settings["theme"],
                "primaryColor": settings["primaryColor"],
                "stremioAccount": settings["stremioAccount"],
                "stremioAddons": settings["stremioAddons"],
                "iptvAccounts": settings["iptvAccounts"],
                "mediaServerAccounts": settings["mediaServerAccounts"],
                "sourcePreferences": settings["sourcePreferences"]
            })
            .to_string();
            write_http(&mut stream, 200, "application/json", &body).await
        }
        ("GET", "/api/sync/bundle") => {
            let pid = settings["currentProfile"].as_str().unwrap_or("default");
            let lib = storage.load_library(pid);
            let body = json!({ "library": lib }).to_string();
            write_http(&mut stream, 200, "application/json", &body).await
        }
        _ => write_http(&mut stream, 404, "application/json", r#"{"error":"not_found"}"#).await,
    }
}

async fn write_http(stream: &mut TcpStream, status: u16, content_type: &str, body: &str) -> std::io::Result<()> {
    let reason = match status {
        200 => "OK",
        204 => "No Content",
        401 => "Unauthorized",
        _ => "Not Found",
    };
    let resp = format!(
        "HTTP/1.1 {status} {reason}\r\nContent-Type: {content_type}; charset=utf-8\r\nAccess-Control-Allow-Origin: *\r\nAccess-Control-Allow-Headers: X-MonCloudi-Token, Content-Type\r\nAccess-Control-Allow-Methods: GET, POST, OPTIONS\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}",
        body.len()
    );
    stream.write_all(resp.as_bytes()).await?;
    stream.flush().await
}
