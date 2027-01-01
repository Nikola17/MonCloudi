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
        self.authenticate_jellyfin_or_emby(server_url, username, password, "JELLYFIN").await
    }

    pub async fn emby_login(&self, server_url: &str, username: &str, password: &str) -> Result<Value, String> {
        self.authenticate_jellyfin_or_emby(server_url, username, password, "EMBY").await
    }

    async fn authenticate_jellyfin_or_emby(
        &self,
        server_url: &str,
        username: &str,
        password: &str,
        kind: &str,
    ) -> Result<Value, String> {
        let is_emby = kind.eq_ignore_ascii_case("EMBY");
        let label = if is_emby { "Emby" } else { "Jellyfin" };
        let base = server_url.trim().trim_end_matches('/');
        let auth_hdr = "MediaBrowser Client=\"MonCloudi\", Device=\"Windows\", DeviceId=\"moncloudi-rust\", Version=\"5.0.1\"";

        // Emby supports /emby/Users/AuthenticateByName and /Users/AuthenticateByName
        let endpoints: Vec<String> = if is_emby && !base.to_lowercase().ends_with("/emby") {
            vec![
                format!("{base}/emby/Users/AuthenticateByName"),
                format!("{base}/Users/AuthenticateByName"),
            ]
        } else {
            vec![format!("{base}/Users/AuthenticateByName")]
        };

        let mut last_err = format!("Identifiants {label} incorrects");
        for ep in endpoints {
            let res = self
                .http
                .post(&ep)
                .header("X-Emby-Authorization", auth_hdr)
                .json(&json!({ "Username": username.trim(), "Pw": password }))
                .timeout(Duration::from_secs(15))
                .send()
                .await;
            match res {
                Ok(r) if r.status().is_success() => {
                    if let Ok(resp) = r.json::<Value>().await {
                        if let Some(token) = resp["AccessToken"].as_str().filter(|s| !s.is_empty()) {
                            let uid = resp["User"]["Id"].as_str().unwrap_or("");
                            let uname = resp["User"]["Name"].as_str().unwrap_or(username);
                            let prefix = if is_emby { "emby" } else { "jf" };
                            let resolved_base = resolve_emby_or_jellyfin_base(base, &ep);
                            return Ok(json!({
                                "id": format!("{prefix}_{}", uid.chars().take(8).collect::<String>()),
                                "name": format!("{label} · {uname}"),
                                "kind": if is_emby { "EMBY" } else { "JELLYFIN" },
                                "serverUrl": resolved_base,
                                "accessToken": token,
                                "userId": uid,
                                "userName": uname,
                                "enabled": true
                            }));
                        }
                    }
                }
                Ok(r) => {
                    last_err = format!("{label} HTTP {}", r.status());
                }
                Err(e) => {
                    last_err = e.to_string();
                }
            }
        }
        Err(last_err)
    }

    pub async fn load_home(&self, account: &MediaServerAccount) -> Result<Vec<Value>, String> {
        if account.is_jellyfin_or_emby() {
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
        if account.is_jellyfin_or_emby() {
            let direct = build_emby_or_jellyfin_stream_url(account, item_id);
            let label = if account.is_emby() { "Emby" } else { "Jellyfin" };
            return Ok(json!({
                "streams": [{
                    "addonName": format!("{label} · {}", account.name),
                    "name": "Direct Play",
                    "label": format!("{label} · {} · Direct Play", account.name),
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

pub fn resolve_emby_or_jellyfin_base(base: &str, auth_endpoint: &str) -> String {
    let clean = base.trim().trim_end_matches('/');
    if auth_endpoint.contains("/emby/Users/") && !clean.to_ascii_lowercase().ends_with("/emby") {
        format!("{clean}/emby")
    } else {
        clean.to_string()
    }
}

pub fn build_emby_or_jellyfin_stream_url(account: &MediaServerAccount, item_id: &str) -> String {
    let base = account.server_url.trim().trim_end_matches('/');
    let tok = urlencoding::encode(account.access_token.trim());
    format!("{base}/Videos/{item_id}/stream?static=true&api_key={tok}")
}

fn jf_to_item(account: &MediaServerAccount, m: &Value) -> Option<Value> {
    let base = account.server_url.trim().trim_end_matches('/');
    let id = m["Id"].as_str()?;
    let name = m["Name"].as_str()?;
    let jtype = m["Type"].as_str().unwrap_or("Movie");
    let media_type = if jtype.eq_ignore_ascii_case("Series") { "series" } else { "movie" };
    let poster = format!("{base}/Items/{id}/Images/Primary?maxHeight=500");
    let backdrop = format!("{base}/Items/{id}/Images/Backdrop/0?maxWidth=1280");
    let is_emby = account.is_emby();
    let label = if is_emby { "Emby" } else { "Jellyfin" };
    let scheme = if is_emby { "emby" } else { "jellyfin" };
    let kind_str = if is_emby { "EMBY" } else { "JELLYFIN" };
    Some(json!({
        "id": id,
        "type": media_type,
        "name": name,
        "posterUrl": poster,
        "backdropUrl": backdrop,
        "year": m["ProductionYear"].as_i64(),
        "rating": m["CommunityRating"].as_f64(),
        "description": m["Overview"].as_str().unwrap_or(""),
        "apiName": format!("{label} · {}", account.name),
        "accountId": account.id,
        "mediaKind": kind_str,
        "url": format!("{scheme}://{}/{id}", account.id)
    }))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::HashMap;

    #[test]
    fn emby_item_and_stream_url_generation() {
        let acc = MediaServerAccount {
            id: "emby_1".into(),
            name: "Salon".into(),
            kind: "EMBY".into(),
            server_url: "http://192.168.1.50:8096/emby/".into(),
            access_token: "tok123".into(),
            user_id: "u1".into(),
            user_name: "Nico".into(),
            enabled: true,
            extra: HashMap::new(),
        };
        let item = jf_to_item(&acc, &json!({
            "Id": "42",
            "Name": "Interstellar",
            "Type": "Movie",
            "ProductionYear": 2014
        })).unwrap();
        assert_eq!(item["mediaKind"], "EMBY");
        assert_eq!(item["url"], "emby://emby_1/42");
        assert_eq!(item["apiName"], "Emby · Salon");
        assert_eq!(
            build_emby_or_jellyfin_stream_url(&acc, "42"),
            "http://192.168.1.50:8096/emby/Videos/42/stream?static=true&api_key=tok123"
        );
        // Never double-suffix /emby when user already provided /emby
        assert_eq!(
            resolve_emby_or_jellyfin_base("http://192.168.1.50:8096/emby", "http://192.168.1.50:8096/emby/Users/AuthenticateByName"),
            "http://192.168.1.50:8096/emby"
        );
        assert_eq!(
            resolve_emby_or_jellyfin_base("http://192.168.1.50:8096", "http://192.168.1.50:8096/emby/Users/AuthenticateByName"),
            "http://192.168.1.50:8096/emby"
        );
    }
}
