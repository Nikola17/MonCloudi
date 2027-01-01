use reqwest::Client;
use serde_json::{json, Value};
use std::collections::HashSet;
use std::sync::Arc;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use crate::storage::TrackerAccount;
use crate::stremio::StremioEngine;

const TRAKT_API: &str = "https://api.trakt.tv";
const SIMKL_API: &str = "https://api.simkl.com";

pub struct TrackerEngine {
    http: Client,
}

impl TrackerEngine {
    pub fn new(http: Client) -> Arc<Self> {
        Arc::new(Self { http })
    }

    pub fn resolve_trakt_client_id(override_id: Option<&str>, saved_id: Option<&str>) -> Result<String, String> {
        if let Some(id) = override_id.map(|s| s.trim()).filter(|s| !s.is_empty()) {
            return Ok(id.to_string());
        }
        if let Some(id) = saved_id.map(|s| s.trim()).filter(|s| !s.is_empty()) {
            return Ok(id.to_string());
        }
        if let Ok(id) = std::env::var("TRAKT_CLIENT_ID") {
            let clean = id.trim();
            if !clean.is_empty() {
                return Ok(clean.to_string());
            }
        }
        Err("Client ID Trakt manquant : créez une application gratuite sur https://trakt.tv/oauth/applications et saisissez votre Client ID (et Client Secret) dans la fenêtre d'association.".into())
    }

    pub fn resolve_trakt_client_secret(override_secret: Option<&str>, saved_secret: Option<&str>) -> Result<String, String> {
        if let Some(sec) = override_secret.map(|s| s.trim()).filter(|s| !s.is_empty()) {
            return Ok(sec.to_string());
        }
        if let Some(sec) = saved_secret.map(|s| s.trim()).filter(|s| !s.is_empty()) {
            return Ok(sec.to_string());
        }
        if let Ok(sec) = std::env::var("TRAKT_CLIENT_SECRET") {
            let clean = sec.trim();
            if !clean.is_empty() {
                return Ok(clean.to_string());
            }
        }
        Err("Client Secret Trakt manquant : renseignez le Client Secret de votre application Trakt (https://trakt.tv/oauth/applications).".into())
    }

    pub fn resolve_simkl_client_id(override_id: Option<&str>, saved_id: Option<&str>) -> Result<String, String> {
        if let Some(id) = override_id.map(|s| s.trim()).filter(|s| !s.is_empty()) {
            return Ok(id.to_string());
        }
        if let Some(id) = saved_id.map(|s| s.trim()).filter(|s| !s.is_empty()) {
            return Ok(id.to_string());
        }
        if let Ok(id) = std::env::var("SIMKL_CLIENT_ID") {
            let clean = id.trim();
            if !clean.is_empty() {
                return Ok(clean.to_string());
            }
        }
        Err("Client ID Simkl manquant : créez une application gratuite sur https://simkl.com/settings/developer et saisissez votre Client ID dans la fenêtre d'association.".into())
    }

    pub async fn trakt_create_device_code(&self, custom_client_id: Option<&str>) -> Result<Value, String> {
        let client_id = Self::resolve_trakt_client_id(custom_client_id, None)?;
        let resp = self
            .http
            .post(format!("{TRAKT_API}/oauth/device/code"))
            .header("Content-Type", "application/json")
            .header("trakt-api-version", "2")
            .header("trakt-api-key", &client_id)
            .json(&json!({ "client_id": client_id }))
            .timeout(Duration::from_secs(15))
            .send()
            .await
            .map_err(|e| format!("Trakt injoignable : {e}"))?;

        if !resp.status().is_success() {
            let status = resp.status();
            let txt = resp.text().await.unwrap_or_default();
            return Err(format!("Trakt ({status}) : vérifiez votre Client ID Trakt ({txt})"));
        }
        let body: Value = resp.json().await.map_err(|e| e.to_string())?;
        let device_code = body["device_code"].as_str().ok_or("device_code absent")?.to_string();
        let user_code = body["user_code"].as_str().ok_or("user_code absent")?.to_string();
        let verification_url = body["verification_url"]
            .as_str()
            .unwrap_or("https://trakt.tv/activate")
            .to_string();
        let expires_in = body["expires_in"].as_u64().unwrap_or(600);
        let interval = body["interval"].as_u64().unwrap_or(5);
        let qr_svg = StremioEngine::render_qr_svg(&verification_url)?;

        Ok(json!({
            "provider": "trakt",
            "deviceCode": device_code,
            "userCode": user_code,
            "verificationUrl": verification_url,
            "expiresIn": expires_in,
            "interval": interval,
            "qrSvg": qr_svg
        }))
    }

    pub async fn trakt_poll_device_code(
        &self,
        device_code: &str,
        custom_client_id: Option<&str>,
        custom_client_secret: Option<&str>,
    ) -> Result<Option<TrackerAccount>, String> {
        let client_id = Self::resolve_trakt_client_id(custom_client_id, None)?;
        let client_secret = Self::resolve_trakt_client_secret(custom_client_secret, None)?;
        let resp = self
            .http
            .post(format!("{TRAKT_API}/oauth/device/token"))
            .header("Content-Type", "application/json")
            .header("trakt-api-version", "2")
            .header("trakt-api-key", &client_id)
            .json(&json!({
                "code": device_code,
                "client_id": client_id,
                "client_secret": client_secret
            }))
            .timeout(Duration::from_secs(12))
            .send()
            .await
            .map_err(|e| e.to_string())?;

        match resp.status().as_u16() {
            200 => {
                let body: Value = resp.json().await.map_err(|e| e.to_string())?;
                let access_token = body["access_token"].as_str().unwrap_or("").to_string();
                let refresh_token = body["refresh_token"].as_str().unwrap_or("").to_string();
                let expires_in = body["expires_in"].as_i64().unwrap_or(7776000);
                let now_sec = now_epoch_secs();
                let username = self.fetch_trakt_username(&access_token, &client_id).await;
                Ok(Some(TrackerAccount {
                    provider: "trakt".into(),
                    access_token,
                    refresh_token,
                    expires_at: now_sec + expires_in,
                    username,
                    enabled: true,
                    last_sync_at: now_epoch_ms(),
                    client_id,
                    client_secret,
                }))
            }
            400 | 429 => Ok(None), // Pending authorization or slow down
            404 => Err("Code Trakt introuvable".into()),
            409 => Err("Code Trakt déjà utilisé".into()),
            410 => Err("Code Trakt expiré — veuillez recommencer".into()),
            418 => Err("Autorisation Trakt refusée".into()),
            code => Err(format!("Erreur Trakt HTTP {code}")),
        }
    }

    async fn fetch_trakt_username(&self, token: &str, client_id: &str) -> String {
        let resp = self
            .http
            .get(format!("{TRAKT_API}/users/settings"))
            .header("Authorization", format!("Bearer {token}"))
            .header("trakt-api-version", "2")
            .header("trakt-api-key", client_id)
            .timeout(Duration::from_secs(10))
            .send()
            .await;
        if let Ok(r) = resp {
            if let Ok(j) = r.json::<Value>().await {
                if let Some(u) = j["user"]["username"].as_str().filter(|s| !s.is_empty()) {
                    return u.to_string();
                }
            }
        }
        "Trakt".to_string()
    }

    pub async fn simkl_create_device_code(&self, custom_client_id: Option<&str>) -> Result<Value, String> {
        let client_id = Self::resolve_simkl_client_id(custom_client_id, None)?;
        let url = format!("{SIMKL_API}/oauth/pin?client_id={}", urlencoding::encode(&client_id));
        let resp = self
            .http
            .get(&url)
            .timeout(Duration::from_secs(15))
            .send()
            .await
            .map_err(|e| format!("Simkl injoignable : {e}"))?;

        if !resp.status().is_success() {
            let status = resp.status();
            let txt = resp.text().await.unwrap_or_default();
            return Err(format!("Simkl ({status}) : vérifiez votre Client ID Simkl ({txt})"));
        }
        let body: Value = resp.json().await.map_err(|e| e.to_string())?;
        let user_code = body["user_code"].as_str().ok_or("user_code Simkl absent")?.to_string();
        let verification_url = body["verification_url"]
            .as_str()
            .unwrap_or("https://simkl.com/pin")
            .to_string();
        let expires_in = body["expires_in"].as_u64().unwrap_or(900);
        let interval = body["interval"].as_u64().unwrap_or(5);
        let qr_svg = StremioEngine::render_qr_svg(&verification_url)?;

        Ok(json!({
            "provider": "simkl",
            "deviceCode": user_code,
            "userCode": user_code,
            "verificationUrl": verification_url,
            "expiresIn": expires_in,
            "interval": interval,
            "qrSvg": qr_svg
        }))
    }

    pub async fn simkl_poll_device_code(
        &self,
        user_code: &str,
        custom_client_id: Option<&str>,
    ) -> Result<Option<TrackerAccount>, String> {
        let client_id = Self::resolve_simkl_client_id(custom_client_id, None)?;
        let url = format!(
            "{SIMKL_API}/oauth/pin/{}?client_id={}",
            urlencoding::encode(user_code),
            urlencoding::encode(&client_id)
        );
        let resp = self
            .http
            .get(&url)
            .timeout(Duration::from_secs(12))
            .send()
            .await
            .map_err(|e| e.to_string())?;
        let body: Value = resp.json().await.map_err(|e| e.to_string())?;
        if body["result"].as_str() != Some("OK") {
            let msg = body["message"].as_str().unwrap_or("");
            if msg.to_lowercase().contains("expired") {
                return Err("Code Simkl expiré".into());
            }
            return Ok(None);
        }
        let access_token = body["access_token"].as_str().unwrap_or("").to_string();
        if access_token.is_empty() {
            return Ok(None);
        }
        let username = self.fetch_simkl_username(&access_token, &client_id).await;
        Ok(Some(TrackerAccount {
            provider: "simkl".into(),
            access_token,
            refresh_token: String::new(),
            expires_at: 0,
            username,
            enabled: true,
            last_sync_at: now_epoch_ms(),
            client_id,
            client_secret: String::new(),
        }))
    }

    async fn fetch_simkl_username(&self, token: &str, client_id: &str) -> String {
        let resp = self
            .http
            .post(format!("{SIMKL_API}/users/settings"))
            .header("Authorization", format!("Bearer {token}"))
            .header("simkl-api-key", client_id)
            .timeout(Duration::from_secs(10))
            .send()
            .await;
        if let Ok(r) = resp {
            if let Ok(j) = r.json::<Value>().await {
                if let Some(u) = j["user"]["name"].as_str().filter(|s| !s.is_empty()) {
                    return u.to_string();
                }
            }
        }
        "Simkl".to_string()
    }

    pub async fn scrobble(
        &self,
        trakt: Option<&TrackerAccount>,
        simkl: Option<&TrackerAccount>,
        trakt_client_id_fallback: Option<&str>,
        simkl_client_id_fallback: Option<&str>,
        action: &str,
        media_type: &str,
        imdb_id: &str,
        title: &str,
        season: Option<i32>,
        episode: Option<i32>,
        progress_pct: f64,
    ) -> Value {
        let clean_action = match action.to_lowercase().as_str() {
            "start" => "start",
            "pause" => "pause",
            _ => "stop",
        };
        let progress = progress_pct.clamp(0.0, 100.0);
        let mut results = json!({});

        if let Some(acc) = trakt.filter(|a| a.enabled && !a.access_token.is_empty()) {
            let payload = build_trakt_scrobble_payload(media_type, imdb_id, title, season, episode, progress);
            if let Ok(client_id) = Self::resolve_trakt_client_id(Some(&acc.client_id), trakt_client_id_fallback) {
                let ok = self
                    .http
                    .post(format!("{TRAKT_API}/scrobble/{clean_action}"))
                    .header("Authorization", format!("Bearer {}", acc.access_token))
                    .header("trakt-api-version", "2")
                    .header("trakt-api-key", &client_id)
                    .json(&payload)
                    .timeout(Duration::from_secs(10))
                    .send()
                    .await
                    .map(|r| r.status().is_success())
                    .unwrap_or(false);
                results["trakt"] = json!(ok);
            }
        }

        if let Some(acc) = simkl.filter(|a| a.enabled && !a.access_token.is_empty()) {
            let payload = build_simkl_scrobble_payload(media_type, imdb_id, title, season, episode, progress);
            if let Ok(client_id) = Self::resolve_simkl_client_id(Some(&acc.client_id), simkl_client_id_fallback) {
                let endpoint = if clean_action == "stop" && progress >= 85.0 {
                    format!("{SIMKL_API}/sync/history")
                } else {
                    format!("{SIMKL_API}/scrobble/{clean_action}")
                };
                let ok = self
                    .http
                    .post(&endpoint)
                    .header("Authorization", format!("Bearer {}", acc.access_token))
                    .header("simkl-api-key", &client_id)
                    .json(&payload)
                    .timeout(Duration::from_secs(10))
                    .send()
                    .await
                    .map(|r| r.status().is_success())
                    .unwrap_or(false);
                results["simkl"] = json!(ok);
            }
        }

        results
    }

    pub async fn sync_account(
        &self,
        account: &TrackerAccount,
        library: &Value,
        fallback_client_id: Option<&str>,
    ) -> Result<Value, String> {
        if account.access_token.trim().is_empty() {
            return Err("Compte tracker non connecté".into());
        }
        if account.provider.eq_ignore_ascii_case("trakt") {
            self.sync_trakt(account, library, fallback_client_id).await
        } else if account.provider.eq_ignore_ascii_case("simkl") {
            self.sync_simkl(account, library, fallback_client_id).await
        } else {
            Err(format!("Fournisseur tracker inconnu : {}", account.provider))
        }
    }

    async fn sync_trakt(
        &self,
        account: &TrackerAccount,
        library: &Value,
        fallback_client_id: Option<&str>,
    ) -> Result<Value, String> {
        let client_id = Self::resolve_trakt_client_id(Some(&account.client_id), fallback_client_id)?;
        let (movies_res, shows_res) = tokio::join!(
            self.http
                .get(format!("{TRAKT_API}/sync/watched/movies"))
                .header("Authorization", format!("Bearer {}", account.access_token))
                .header("trakt-api-version", "2")
                .header("trakt-api-key", &client_id)
                .timeout(Duration::from_secs(15))
                .send(),
            self.http
                .get(format!("{TRAKT_API}/sync/watched/shows"))
                .header("Authorization", format!("Bearer {}", account.access_token))
                .header("trakt-api-version", "2")
                .header("trakt-api-key", &client_id)
                .timeout(Duration::from_secs(15))
                .send()
        );

        let mut pulled_movies = 0usize;
        let mut pulled_episodes = 0usize;
        let mut remote_imdb_ids = HashSet::new();

        if let Ok(r) = movies_res {
            if let Ok(Value::Array(arr)) = r.json::<Value>().await {
                pulled_movies = arr.len();
                for m in arr {
                    if let Some(id) = m["movie"]["ids"]["imdb"].as_str() {
                        remote_imdb_ids.insert(id.to_string());
                    }
                }
            }
        }
        if let Ok(r) = shows_res {
            if let Ok(Value::Array(arr)) = r.json::<Value>().await {
                for s in arr {
                    let show_imdb = s["show"]["ids"]["imdb"].as_str().unwrap_or("");
                    if let Some(seasons) = s["seasons"].as_array() {
                        for sea in seasons {
                            let snum = sea["number"].as_i64().unwrap_or(1);
                            if let Some(eps) = sea["episodes"].as_array() {
                                for ep in eps {
                                    let enum_ = ep["number"].as_i64().unwrap_or(1);
                                    pulled_episodes += 1;
                                    if !show_imdb.is_empty() {
                                        remote_imdb_ids.insert(format!("{show_imdb}:{snum}:{enum_}"));
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        let (local_movies, local_eps) = collect_local_watched_imdb(library);
        let push_movies: Vec<Value> = local_movies
            .into_iter()
            .filter(|id| !remote_imdb_ids.contains(id))
            .map(|id| json!({ "ids": { "imdb": id } }))
            .collect();
        let pushed_count = push_movies.len();
        if !push_movies.is_empty() {
            let _ = self
                .http
                .post(format!("{TRAKT_API}/sync/history"))
                .header("Authorization", format!("Bearer {}", account.access_token))
                .header("trakt-api-version", "2")
                .header("trakt-api-key", &client_id)
                .json(&json!({ "movies": push_movies }))
                .timeout(Duration::from_secs(15))
                .send()
                .await;
        }

        let _ = local_eps;
        Ok(json!({
            "provider": "trakt",
            "pulledMovies": pulled_movies,
            "pulledEpisodes": pulled_episodes,
            "pushedItems": pushed_count,
            "remoteWatchedIds": remote_imdb_ids.into_iter().collect::<Vec<_>>(),
            "lastSyncAt": now_epoch_ms()
        }))
    }

    async fn sync_simkl(
        &self,
        account: &TrackerAccount,
        library: &Value,
        fallback_client_id: Option<&str>,
    ) -> Result<Value, String> {
        let client_id = Self::resolve_simkl_client_id(Some(&account.client_id), fallback_client_id)?;
        let resp = self
            .http
            .get(format!("{SIMKL_API}/sync/all-items/"))
            .header("Authorization", format!("Bearer {}", account.access_token))
            .header("simkl-api-key", &client_id)
            .timeout(Duration::from_secs(15))
            .send()
            .await
            .map_err(|e| e.to_string())?;
        let data: Value = resp.json().await.map_err(|e| e.to_string())?;

        let mut pulled_movies = 0usize;
        let mut pulled_shows = 0usize;
        let mut remote_ids = HashSet::new();
        if let Some(arr) = data["movies"].as_array() {
            pulled_movies = arr.len();
            for m in arr {
                if let Some(id) = m["movie"]["ids"]["imdb"].as_str() {
                    remote_ids.insert(id.to_string());
                }
            }
        }
        if let Some(arr) = data["shows"].as_array() {
            pulled_shows = arr.len();
            for s in arr {
                if let Some(id) = s["show"]["ids"]["imdb"].as_str() {
                    remote_ids.insert(id.to_string());
                }
            }
        }

        let (local_movies, _) = collect_local_watched_imdb(library);
        let to_push: Vec<Value> = local_movies
            .into_iter()
            .filter(|id| !remote_ids.contains(id))
            .map(|id| json!({ "ids": { "imdb": id } }))
            .collect();
        let pushed_count = to_push.len();
        if !to_push.is_empty() {
            let _ = self
                .http
                .post(format!("{SIMKL_API}/sync/history"))
                .header("Authorization", format!("Bearer {}", account.access_token))
                .header("simkl-api-key", &client_id)
                .json(&json!({ "movies": to_push }))
                .timeout(Duration::from_secs(15))
                .send()
                .await;
        }

        Ok(json!({
            "provider": "simkl",
            "pulledMovies": pulled_movies,
            "pulledEpisodes": pulled_shows,
            "pushedItems": pushed_count,
            "remoteWatchedIds": remote_ids.into_iter().collect::<Vec<_>>(),
            "lastSyncAt": now_epoch_ms()
        }))
    }
}

pub fn build_trakt_scrobble_payload(
    media_type: &str,
    imdb_id: &str,
    title: &str,
    season: Option<i32>,
    episode: Option<i32>,
    progress_pct: f64,
) -> Value {
    let progress = (progress_pct.clamp(0.0, 100.0) * 10.0).round() / 10.0;
    let is_show = media_type.eq_ignore_ascii_case("series")
        || media_type.eq_ignore_ascii_case("anime")
        || (season.is_some() && episode.is_some());
    if is_show {
        json!({
            "show": {
                "title": title,
                "ids": { "imdb": imdb_id }
            },
            "episode": {
                "season": season.unwrap_or(1),
                "number": episode.unwrap_or(1)
            },
            "progress": progress
        })
    } else {
        json!({
            "movie": {
                "title": title,
                "ids": { "imdb": imdb_id }
            },
            "progress": progress
        })
    }
}

pub fn build_simkl_scrobble_payload(
    media_type: &str,
    imdb_id: &str,
    title: &str,
    season: Option<i32>,
    episode: Option<i32>,
    progress_pct: f64,
) -> Value {
    let progress = (progress_pct.clamp(0.0, 100.0) * 10.0).round() / 10.0;
    let is_show = media_type.eq_ignore_ascii_case("series")
        || media_type.eq_ignore_ascii_case("anime")
        || (season.is_some() && episode.is_some());
    if is_show {
        json!({
            "shows": [{
                "title": title,
                "ids": { "imdb": imdb_id },
                "seasons": [{
                    "number": season.unwrap_or(1),
                    "episodes": [{ "number": episode.unwrap_or(1) }]
                }]
            }],
            "progress": progress
        })
    } else {
        json!({
            "movies": [{
                "title": title,
                "ids": { "imdb": imdb_id }
            }],
            "progress": progress
        })
    }
}

pub fn collect_local_watched_imdb(library: &Value) -> (Vec<String>, Vec<String>) {
    let mut movies = HashSet::new();
    let mut episodes = HashSet::new();

    let mut inspect_key = |k: &str| {
        let data = k.split('|').nth(1).unwrap_or(k);
        if let Some(tt_pos) = data.find("tt") {
            let slice = &data[tt_pos..];
            let token: String = slice
                .chars()
                .take_while(|c| c.is_ascii_alphanumeric() || *c == ':')
                .collect();
            if token.contains(':') {
                episodes.insert(token);
            } else if token.len() >= 5 {
                movies.insert(token);
            }
        }
    };

    if let Some(obj) = library["watched"].as_object() {
        for (k, v) in obj {
            if v.as_bool().unwrap_or(false) {
                inspect_key(k);
            }
        }
    } else if let Some(arr) = library["watched"].as_array() {
        for v in arr {
            if let Some(k) = v.as_str() {
                inspect_key(k);
            }
        }
    }
    (movies.into_iter().collect(), episodes.into_iter().collect())
}

fn now_epoch_secs() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0)
}

fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn builds_valid_trakt_and_simkl_scrobble_payloads() {
        let trakt_ep = build_trakt_scrobble_payload("series", "tt0944947", "Game of Thrones", Some(2), Some(5), 112.4);
        assert_eq!(trakt_ep["show"]["ids"]["imdb"], "tt0944947");
        assert_eq!(trakt_ep["episode"]["season"], 2);
        assert_eq!(trakt_ep["episode"]["number"], 5);
        assert_eq!(trakt_ep["progress"], 100.0);

        let simkl_mv = build_simkl_scrobble_payload("movie", "tt1375666", "Inception", None, None, 42.36);
        assert_eq!(simkl_mv["movies"][0]["ids"]["imdb"], "tt1375666");
        assert_eq!(simkl_mv["progress"], 42.4);
    }

    #[test]
    fn collects_local_watched_movies_and_episodes() {
        let lib = json!({
            "watched": {
                "Cinemeta|tt1375666": true,
                "Cinemeta|tt0944947:1:2": true,
                "Cinemeta|tt9999999": false
            }
        });
        let (mv, ep) = collect_local_watched_imdb(&lib);
        assert_eq!(mv, vec!["tt1375666".to_string()]);
        assert_eq!(ep, vec!["tt0944947:1:2".to_string()]);
    }

    #[test]
    fn requires_explicit_or_env_tracker_credentials_no_fake_defaults() {
        std::env::remove_var("TRAKT_CLIENT_ID");
        std::env::remove_var("TRAKT_CLIENT_SECRET");
        std::env::remove_var("SIMKL_CLIENT_ID");
        assert!(TrackerEngine::resolve_trakt_client_id(None, None).is_err());
        assert!(TrackerEngine::resolve_trakt_client_secret(None, None).is_err());
        assert!(TrackerEngine::resolve_simkl_client_id(None, None).is_err());
        assert_eq!(TrackerEngine::resolve_trakt_client_id(Some("real_id"), None).unwrap(), "real_id");
        assert_eq!(TrackerEngine::resolve_simkl_client_id(None, Some("saved_simkl")).unwrap(), "saved_simkl");
    }
}
