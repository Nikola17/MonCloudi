use reqwest::Client;
use serde_json::{json, Value};
use std::sync::Arc;
use std::time::Duration;

use crate::storage::MediaServerAccount;
use crate::stremio::StremioEngine;

const PLEX_CLIENT_ID: &str = "moncloudi-rust-desktop-v1";

pub struct MediaServerEngine {
    http: Client,
}

impl MediaServerEngine {
    pub fn new(http: Client) -> Arc<Self> {
        Arc::new(Self { http })
    }

    pub async fn plex_create_pin(&self) -> Result<Value, String> {
        let resp: Value = self
            .http
            .post("https://plex.tv/api/v2/pins?strong=true")
            .header("Accept", "application/json")
            .header("X-Plex-Product", "MonCloudi")
            .header("X-Plex-Client-Identifier", PLEX_CLIENT_ID)
            .timeout(Duration::from_secs(15))
            .send()
            .await
            .map_err(|e| e.to_string())?
            .json()
            .await
            .map_err(|e| e.to_string())?;
        let id = resp["id"].as_i64().ok_or("PIN Plex invalide")?;
        let code = resp["code"].as_str().unwrap_or("").to_string();
        let link = format!("https://plex.tv/link/?pin={code}");
        let qr_svg = StremioEngine::render_qr_svg(&link)?;
        Ok(json!({ "id": id, "code": code, "link": link, "qrSvg": qr_svg }))
    }

    pub async fn plex_poll_pin(&self, pin_id: i64) -> Result<Option<Value>, String> {
        let resp: Value = self
            .http
            .get(format!("https://plex.tv/api/v2/pins/{pin_id}"))
            .header("Accept", "application/json")
            .header("X-Plex-Product", "MonCloudi")
            .header("X-Plex-Client-Identifier", PLEX_CLIENT_ID)
            .timeout(Duration::from_secs(12))
            .send()
            .await
            .map_err(|e| e.to_string())?
            .json()
            .await
            .map_err(|e| e.to_string())?;
        let token = resp["authToken"].as_str().unwrap_or("");
        if token.is_empty() {
            return Ok(None);
        }
        // Discover first reachable Plex server
        let servers: Value = self
            .http
            .get("https://plex.tv/api/v2/resources?includeHttps=1&includeRelay=1")
            .header("Accept", "application/json")
            .header("X-Plex-Token", token)
            .header("X-Plex-Client-Identifier", PLEX_CLIENT_ID)
            .timeout(Duration::from_secs(15))
            .send()
            .await
            .map_err(|e| e.to_string())?
            .json()
            .await
            .map_err(|e| e.to_string())?;
        let mut best_name = "Plex".to_string();
        let mut best_url = String::new();
        let mut best_tok = token.to_string();
        if let Some(arr) = servers.as_array() {
            for srv in arr {
                if srv["provides"].as_str().unwrap_or("").contains("server") {
                    best_name = srv["name"].as_str().unwrap_or("Plex").to_string();
                    if let Some(t) = srv["accessToken"].as_str().filter(|s| !s.is_empty()) {
                        best_tok = t.to_string();
                    }
                    if let Some(conns) = srv["connections"].as_array() {
                        if let Some(c) = conns.iter().find(|c| c["local"].as_bool() == Some(true)).or_else(|| conns.first()) {
                            best_url = c["uri"].as_str().unwrap_or("").to_string();
                        }
                    }
                    if !best_url.is_empty() {
                        break;
                    }
                }
            }
        }
        Ok(Some(json!({
            "id": format!("plex_{pin_id}"),
            "name": best_name,
            "kind": "PLEX",
            "serverUrl": best_url,
            "accessToken": best_tok,
            "enabled": true
        })))
    }

    pub async fn jellyfin_login(&self, server_url: &str, username: &str, password: &str) -> Result<Value, String> {
        let base = server_url.trim().trim_end_matches('/');
        let auth_hdr = "MediaBrowser Client=\"MonCloudi\", Device=\"Windows\", DeviceId=\"moncloudi-rust\", Version=\"4.6.7\"";
        let resp: Value = self
            .http
            .post(format!("{base}/Users/AuthenticateByName"))
            .header("X-Emby-Authorization", auth_hdr)
            .json(&json!({ "Username": username.trim(), "Pw": password }))
            .timeout(Duration::from_secs(15))
            .send()
            .await
            .map_err(|e| e.to_string())?
            .json()
            .await
            .map_err(|e| e.to_string())?;
        let token = resp["AccessToken"].as_str().ok_or("Identifiants Jellyfin incorrects")?;
        let uid = resp["User"]["Id"].as_str().unwrap_or("");
        let uname = resp["User"]["Name"].as_str().unwrap_or(username);
        Ok(json!({
            "id": format!("jf_{}", uid.chars().take(8).collect::<String>()),
            "name": format!("Jellyfin · {uname}"),
            "kind": "JELLYFIN",
            "serverUrl": base,
            "accessToken": token,
            "userId": uid,
            "userName": uname,
            "enabled": true
        }))
    }

    pub async fn load_home(&self, account: &MediaServerAccount) -> Result<Vec<Value>, String> {
        if account.kind.eq_ignore_ascii_case("JELLYFIN") {
            self.jellyfin_home(account).await
        } else {
            self.plex_home(account).await
        }
    }

    async fn plex_home(&self, account: &MediaServerAccount) -> Result<Vec<Value>, String> {
        let base = account.server_url.trim().trim_end_matches('/');
        let tok = account.access_token.trim();
        let sections_json: Value = self
            .http
            .get(format!("{base}/library/sections?X-Plex-Token={}", urlencoding::encode(tok)))
            .header("Accept", "application/json")
            .timeout(Duration::from_secs(15))
            .send()
            .await
            .map_err(|e| e.to_string())?
            .json()
            .await
            .map_err(|e| e.to_string())?;

        let mut rows = Vec::new();
        let dirs = sections_json["MediaContainer"]["Directory"].as_array().cloned().unwrap_or_default();
        for dir in dirs.into_iter().take(10) {
            let key = dir["key"].as_str().unwrap_or("");
            let title = dir["title"].as_str().unwrap_or("Bibliothèque");
            let stype = dir["type"].as_str().unwrap_or("movie");
            if key.is_empty() || (stype != "movie" && stype != "show") {
                continue;
            }
            let url = format!("{base}/library/sections/{key}/recentlyAdded?X-Plex-Container-Size=25&X-Plex-Token={}", urlencoding::encode(tok));
            if let Ok(r) = self.http.get(&url).header("Accept", "application/json").timeout(Duration::from_secs(15)).send().await {
                if let Ok(j) = r.json::<Value>().await {
                    let meta = j["MediaContainer"]["Metadata"].as_array().cloned().unwrap_or_default();
                    let items: Vec<Value> = meta.iter().filter_map(|m| plex_to_item(account, m)).collect();
                    if !items.is_empty() {
                        rows.push(json!({
                            "title": format!("{title} · {}", account.name),
                            "type": if stype == "show" { "series" } else { "movie" },
                            "items": items
                        }));
                    }
                }
            }
        }
        Ok(rows)
    }

    async fn jellyfin_home(&self, account: &MediaServerAccount) -> Result<Vec<Value>, String> {
        let base = account.server_url.trim().trim_end_matches('/');
        let tok = account.access_token.trim();
        let uid = account.user_id.trim();
        let views_json: Value = self
            .http
            .get(format!("{base}/Users/{uid}/Views"))
            .header("X-Emby-Token", tok)
            .timeout(Duration::from_secs(15))
            .send()
            .await
            .map_err(|e| e.to_string())?
            .json()
            .await
            .map_err(|e| e.to_string())?;
        let mut rows = Vec::new();
        for view in views_json["Items"].as_array().cloned().unwrap_or_default().into_iter().take(10) {
            let vid = view["Id"].as_str().unwrap_or("");
            let name = view["Name"].as_str().unwrap_or("Bibliothèque");
            let ctype = view["CollectionType"].as_str().unwrap_or("");
            if vid.is_empty() || (ctype != "movies" && ctype != "tvshows" && !ctype.is_empty()) {
                continue;
            }
            let url = format!("{base}/Users/{uid}/Items?ParentId={vid}&SortBy=DateCreated&SortOrder=Descending&Limit=25&Recursive=true&IncludeItemTypes=Movie,Series&Fields=Overview,Genres");
            if let Ok(r) = self.http.get(&url).header("X-Emby-Token", tok).timeout(Duration::from_secs(15)).send().await {
                if let Ok(j) = r.json::<Value>().await {
                    let items: Vec<Value> = j["Items"]
                        .as_array()
                        .cloned()
                        .unwrap_or_default()
                        .iter()
                        .filter_map(|m| jf_to_item(account, m))
                        .collect();
                    if !items.is_empty() {
                        rows.push(json!({
                            "title": format!("{name} · {}", account.name),
                            "type": if ctype == "tvshows" { "series" } else { "movie" },
                            "items": items
                        }));
                    }
                }
            }
        }
        Ok(rows)
    }

    pub async fn load_streams(&self, account: &MediaServerAccount, item_id: &str) -> Result<Value, String> {
        let base = account.server_url.trim().trim_end_matches('/');
        let tok = account.access_token.trim();
        if account.kind.eq_ignore_ascii_case("JELLYFIN") {
            let direct = format!("{base}/Videos/{item_id}/stream?static=true&api_key={}", urlencoding::encode(tok));
            return Ok(json!({
                "streams": [{
                    "addonName": format!("Jellyfin · {}", account.name),
                    "name": "Direct Play",
                    "label": format!("Jellyfin · {} · Direct Play", account.name),
                    "url": direct,
                    "quality": 2160,
                    "isLocalServer": true,
                    "badges": [{"label": "LOCAL", "cls": "badge-lang"}]
                }],
                "subtitles": [],
                "skipSegments": []
            }));
        }
        // Plex metadata + part direct play URL + intro/credits markers
        let url = format!("{base}/library/metadata/{item_id}?includeMarkers=1&X-Plex-Token={}", urlencoding::encode(tok));
        let j: Value = self
            .http
            .get(&url)
            .header("Accept", "application/json")
            .timeout(Duration::from_secs(15))
            .send()
            .await
            .map_err(|e| e.to_string())?
            .json()
            .await
            .map_err(|e| e.to_string())?;
        let m = &j["MediaContainer"]["Metadata"][0];
        let mut streams = Vec::new();
        if let Some(medias) = m["Media"].as_array() {
            for media in medias {
                let h = media["height"].as_u64().unwrap_or(1080) as u32;
                if let Some(parts) = media["Part"].as_array() {
                    for part in parts {
                        if let Some(pkey) = part["key"].as_str() {
                            let direct = format!("{base}{pkey}?X-Plex-Token={}", urlencoding::encode(tok));
                            streams.push(json!({
                                "addonName": format!("Plex · {}", account.name),
                                "name": format!("Direct Play {}p", h),
                                "label": format!("Plex · {} · Direct Play {}p", account.name, h),
                                "url": direct,
                                "quality": h,
                                "isLocalServer": true,
                                "badges": [{"label": format!("{h}p"), "cls": if h >= 2160 { "badge-4k" } else { "badge-hd" }}, {"label": "LOCAL", "cls": "badge-lang"}]
                            }));
                        }
                    }
                }
            }
        }
        let mut skips = Vec::new();
        if let Some(markers) = m["Marker"].as_array() {
            for mk in markers {
                let kind = match mk["type"].as_str().unwrap_or("") {
                    "credits" => "ed",
                    "recap" => "recap",
                    _ => "op",
                };
                let start = mk["startTimeOffset"].as_f64().unwrap_or(0.0) / 1000.0;
                let stop = mk["endTimeOffset"].as_f64().unwrap_or(0.0) / 1000.0;
                if stop > start {
                    skips.push(json!({"kind": kind, "start": start, "stop": stop}));
                }
            }
        }
        Ok(json!({ "streams": streams, "subtitles": [], "skipSegments": skips }))
    }
}

fn plex_to_item(account: &MediaServerAccount, m: &Value) -> Option<Value> {
    let base = account.server_url.trim().trim_end_matches('/');
    let tok = urlencoding::encode(account.access_token.trim());
    let rtype = m["type"].as_str().unwrap_or("movie");
    let (id, title, media_type, thumb) = if rtype == "episode" {
        (
            m["grandparentRatingKey"].as_str()?,
            m["grandparentTitle"].as_str().or_else(|| m["title"].as_str())?,
            "series",
            m["grandparentThumb"].as_str().or_else(|| m["thumb"].as_str()),
        )
    } else {
        (
            m["ratingKey"].as_str()?,
            m["title"].as_str()?,
            if rtype == "show" { "series" } else { "movie" },
            m["thumb"].as_str(),
        )
    };
    let poster = thumb.map(|t| format!("{base}{t}?X-Plex-Token={tok}"));
    let art = m["art"].as_str().map(|a| format!("{base}{a}?X-Plex-Token={tok}")).or_else(|| poster.clone());
    Some(json!({
        "id": id,
        "type": media_type,
        "name": title,
        "posterUrl": poster,
        "backdropUrl": art,
        "year": m["year"].as_i64(),
        "rating": m["audienceRating"].as_f64().or_else(|| m["rating"].as_f64()),
        "description": m["summary"].as_str().unwrap_or(""),
        "apiName": format!("Plex · {}", account.name),
        "accountId": account.id,
        "mediaKind": "PLEX",
        "url": format!("plex://{}/{id}", account.id)
    }))
}

fn jf_to_item(account: &MediaServerAccount, m: &Value) -> Option<Value> {
    let base = account.server_url.trim().trim_end_matches('/');
    let id = m["Id"].as_str()?;
    let name = m["Name"].as_str()?;
    let jtype = m["Type"].as_str().unwrap_or("Movie");
    let media_type = if jtype.eq_ignore_ascii_case("Series") { "series" } else { "movie" };
    let poster = format!("{base}/Items/{id}/Images/Primary?maxHeight=500");
    let backdrop = format!("{base}/Items/{id}/Images/Backdrop/0?maxWidth=1280");
    Some(json!({
        "id": id,
        "type": media_type,
        "name": name,
        "posterUrl": poster,
        "backdropUrl": backdrop,
        "year": m["ProductionYear"].as_i64(),
        "rating": m["CommunityRating"].as_f64(),
        "description": m["Overview"].as_str().unwrap_or(""),
        "apiName": format!("Jellyfin · {}", account.name),
        "accountId": account.id,
        "mediaKind": "JELLYFIN",
        "url": format!("jellyfin://{}/{id}", account.id)
    }))
}
