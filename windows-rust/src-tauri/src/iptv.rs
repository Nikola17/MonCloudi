use chrono::{DateTime, FixedOffset, NaiveDateTime, TimeZone, Utc};
use once_cell::sync::Lazy;
use regex::Regex;
use reqwest::Client;
use serde_json::{json, Value};
use std::collections::HashMap;
use std::sync::Arc;
use std::time::Duration;
use tokio::sync::RwLock;

use crate::storage::IptvAccount;

static RE_TVG_URL: Lazy<Regex> = Lazy::new(|| Regex::new(r#"(?i)(?:url-tvg|x-tvg-url)="([^"]+)""#).unwrap());
static RE_ATTR: Lazy<Regex> = Lazy::new(|| Regex::new(r#"([a-zA-Z0-9_-]+)="([^"]*)""#).unwrap());
static RE_PROG: Lazy<Regex> = Lazy::new(|| {
    Regex::new(r#"(?is)<programme\s+([^>]+)>(.*?)</programme>"#).unwrap()
});
static RE_TITLE: Lazy<Regex> = Lazy::new(|| Regex::new(r"(?is)<title[^>]*>(.*?)</title>").unwrap());
static RE_DESC: Lazy<Regex> = Lazy::new(|| Regex::new(r"(?is)<desc[^>]*>(.*?)</desc>").unwrap());

pub struct IptvEngine {
    http: Client,
    account_cache: RwLock<HashMap<String, Value>>,
    epg_cache: RwLock<HashMap<String, Value>>,
}

impl IptvEngine {
    pub fn new(http: Client) -> Arc<Self> {
        Arc::new(Self {
            http,
            account_cache: RwLock::new(HashMap::new()),
            epg_cache: RwLock::new(HashMap::new()),
        })
    }

    pub async fn clear_cache(&self) {
        self.account_cache.write().await.clear();
        self.epg_cache.write().await.clear();
    }

    pub async fn load_account(&self, account: &IptvAccount, force: bool) -> Result<Value, String> {
        if !force {
            if let Some(cached) = self.account_cache.read().await.get(&account.id) {
                return Ok(cached.clone());
            }
        }
        let bundle = if account.is_stalker() {
            self.load_stalker(account).await?
        } else if account.effective_type().eq_ignore_ascii_case("M3U") {
            self.load_m3u(account).await?
        } else {
            self.load_xtream(account).await?
        };
        self.account_cache.write().await.insert(account.id.clone(), bundle.clone());
        Ok(bundle)
    }

    pub async fn get_cached_channels_for_accounts(&self, accounts: &[IptvAccount]) -> Vec<Value> {
        let mut all = Vec::new();
        for acc in accounts.iter().filter(|a| a.enabled) {
            if let Ok(bundle) = self.load_account(acc, false).await {
                if let Some(arr) = bundle["channels"].as_array() {
                    all.extend(arr.iter().cloned());
                }
            }
        }
        all
    }

    async fn stalker_handshake(&self, account: &IptvAccount) -> Result<(String, String, String), String> {
        let portal = normalize_stalker_portal_url(&account.url);
        let mac = normalize_mac(&account.mac_address);
        if mac.is_empty() {
            return Err("Adresse MAC requise pour un portail Stalker / Ministra".into());
        }
        let cookie = format!("mac={}; stb_lang=en; timezone=Europe/Paris", urlencoding::encode(&mac));
        let hs_url = format!("{portal}?type=stb&action=handshake&token=&JsHttpRequest=1-xml");
        let resp = self
            .http
            .get(&hs_url)
            .header("Cookie", &cookie)
            .header("User-Agent", STALKER_USER_AGENT)
            .header("X-User-Agent", "Model: MAG250; Link: WiFi")
            .timeout(Duration::from_secs(18))
            .send()
            .await
            .map_err(|e| format!("Handshake Stalker échoué : {e}"))?;
        let text = resp.text().await.map_err(|e| e.to_string())?;
        let json: Value = serde_json::from_str(&text)
            .map_err(|_| "Réponse handshake Stalker invalide (vérifiez l'URL du portail et la MAC)".to_string())?;
        let token = json["js"]["token"]
            .as_str()
            .filter(|s| !s.is_empty())
            .ok_or("Jeton Stalker absent dans la réponse handshake")?
            .to_string();

        // Optional get_profile to activate token on stricter Ministra portals
        let prof_url = format!("{portal}?type=stb&action=get_profile&JsHttpRequest=1-xml");
        let _ = self
            .http
            .get(&prof_url)
            .header("Cookie", &cookie)
            .header("Authorization", format!("Bearer {token}"))
            .header("User-Agent", STALKER_USER_AGENT)
            .header("X-User-Agent", "Model: MAG250; Link: WiFi")
            .timeout(Duration::from_secs(12))
            .send()
            .await;

        Ok((portal, cookie, token))
    }

    async fn load_stalker(&self, account: &IptvAccount) -> Result<Value, String> {
        let (portal, cookie, token) = self.stalker_handshake(account).await?;
        let auth = format!("Bearer {token}");

        let genres_url = format!("{portal}?type=itv&action=get_genres&JsHttpRequest=1-xml");
        let channels_url = format!("{portal}?type=itv&action=get_all_channels&JsHttpRequest=1-xml");

        let (genres_res, ch_res) = tokio::join!(
            self.http
                .get(&genres_url)
                .header("Cookie", &cookie)
                .header("Authorization", &auth)
                .header("User-Agent", STALKER_USER_AGENT)
                .header("X-User-Agent", "Model: MAG250; Link: WiFi")
                .timeout(Duration::from_secs(15))
                .send(),
            self.http
                .get(&channels_url)
                .header("Cookie", &cookie)
                .header("Authorization", &auth)
                .header("User-Agent", STALKER_USER_AGENT)
                .header("X-User-Agent", "Model: MAG250; Link: WiFi")
                .timeout(Duration::from_secs(25))
                .send()
        );

        let mut genre_map: HashMap<String, String> = HashMap::new();
        if let Ok(r) = genres_res {
            if let Ok(j) = r.json::<Value>().await {
                if let Some(arr) = j["js"].as_array() {
                    for g in arr {
                        let id = g["id"]
                            .as_str()
                            .map(|s| s.to_string())
                            .or_else(|| g["id"].as_i64().map(|n| n.to_string()))
                            .unwrap_or_default();
                        let title = g["title"].as_str().unwrap_or("").trim().to_string();
                        if !id.is_empty() && !title.is_empty() {
                            genre_map.insert(id, title);
                        }
                    }
                }
            }
        }

        let ch_json: Value = match ch_res {
            Ok(r) => r.json::<Value>().await.unwrap_or(Value::Null),
            Err(e) => return Err(format!("Erreur chargement chaînes Stalker : {e}")),
        };

        let channels = parse_stalker_channels(&ch_json, &genre_map, account);
        Ok(json!({
            "channels": channels,
            "movies": [],
            "series": [],
            "epgUrl": account.epg_url.trim()
        }))
    }

    pub async fn resolve_stalker_link(&self, account: &IptvAccount, cmd: &str) -> Result<String, String> {
        let trimmed = cmd.trim();
        if trimmed.is_empty() {
            return Err("Commande Stalker vide".into());
        }
        // Try official create_link on portal to obtain fresh auth token
        if let Ok((portal, cookie, token)) = self.stalker_handshake(account).await {
            let link_url = format!(
                "{portal}?type=itv&action=create_link&cmd={}&series=&forced_storage=undefined&disable_ad=0&download=0&JsHttpRequest=1-xml",
                urlencoding::encode(trimmed)
            );
            if let Ok(resp) = self
                .http
                .get(&link_url)
                .header("Cookie", &cookie)
                .header("Authorization", format!("Bearer {token}"))
                .header("User-Agent", STALKER_USER_AGENT)
                .header("X-User-Agent", "Model: MAG250; Link: WiFi")
                .timeout(Duration::from_secs(12))
                .send()
                .await
            {
                if let Ok(j) = resp.json::<Value>().await {
                    if let Some(raw_cmd) = j["js"]["cmd"].as_str() {
                        if let Some(url) = extract_stalker_stream_url(raw_cmd) {
                            return Ok(url);
                        }
                    }
                }
            }
        }
        // Fallback: extract direct URL embedded in `ffmpeg http://...`
        extract_stalker_stream_url(trimmed)
            .ok_or_else(|| "Impossible de résoudre le flux Stalker".to_string())
    }

    async fn load_m3u(&self, account: &IptvAccount) -> Result<Value, String> {
        let text = self
            .http
            .get(account.url.trim())
            .timeout(Duration::from_secs(30))
            .send()
            .await
            .map_err(|e| e.to_string())?
            .text()
            .await
            .map_err(|e| e.to_string())?;
        Ok(parse_m3u(&text, account))
    }

    async fn load_xtream(&self, account: &IptvAccount) -> Result<Value, String> {
        let base = account.url.trim().trim_end_matches('/');
        let user = urlencoding::encode(account.username.trim());
        let pass = urlencoding::encode(account.password.trim());
        let api = format!("{base}/player_api.php?username={user}&password={pass}");

        let (live_res, vod_res, series_res, live_cats_res) = tokio::join!(
            self.http.get(format!("{api}&action=get_live_streams")).timeout(Duration::from_secs(25)).send(),
            self.http.get(format!("{api}&action=get_vod_streams")).timeout(Duration::from_secs(25)).send(),
            self.http.get(format!("{api}&action=get_series")).timeout(Duration::from_secs(25)).send(),
            self.http.get(format!("{api}&action=get_live_categories")).timeout(Duration::from_secs(15)).send(),
        );

        let cat_map: HashMap<String, String> = match live_cats_res {
            Ok(r) => r
                .json::<Value>()
                .await
                .ok()
                .and_then(|v| v.as_array().cloned())
                .unwrap_or_default()
                .into_iter()
                .filter_map(|c| {
                    let id = c["category_id"].as_str().map(|s| s.to_string())
                        .or_else(|| c["category_id"].as_i64().map(|n| n.to_string()))?;
                    let name = c["category_name"].as_str()?.to_string();
                    Some((id, name))
                })
                .collect(),
            Err(_) => HashMap::new(),
        };

        let hidden = hidden_keywords(&account.hidden_keywords);

        let mut channels = Vec::new();
        if let Ok(r) = live_res {
            if let Ok(Value::Array(arr)) = r.json::<Value>().await {
                for ch in arr.into_iter().take(2500) {
                    let name = ch["name"].as_str().unwrap_or("").trim().to_string();
                    if name.is_empty() {
                        continue;
                    }
                    let cid = ch["category_id"].as_str().map(|s| s.to_string())
                        .or_else(|| ch["category_id"].as_i64().map(|n| n.to_string()))
                        .unwrap_or_default();
                    let group = cat_map.get(&cid).cloned().unwrap_or_else(|| "Direct".to_string());
                    if is_hidden(&name, &group, &hidden) {
                        continue;
                    }
                    let sid = ch["stream_id"].as_i64().map(|n| n.to_string())
                        .or_else(|| ch["stream_id"].as_str().map(|s| s.to_string()))
                        .unwrap_or_default();
                    if sid.is_empty() {
                        continue;
                    }
                    let stream_url = format!("{base}/live/{user}/{pass}/{sid}.m3u8");
                    let fallback_url = format!("{base}/live/{user}/{pass}/{sid}.ts");
                    let tv_archive = ch["tv_archive"].as_i64().unwrap_or(0) == 1
                        || ch["tv_archive"].as_str() == Some("1");
                    let tv_archive_duration = ch["tv_archive_duration"]
                        .as_i64()
                        .or_else(|| ch["tv_archive_duration"].as_str().and_then(|s| s.parse().ok()))
                        .unwrap_or(0);
                    let radio = is_radio_channel(&name, &group, None);
                    channels.push(json!({
                        "id": sid,
                        "streamId": sid,
                        "type": "live",
                        "apiName": account.name,
                        "accountId": account.id,
                        "name": name,
                        "group": group,
                        "logo": ch["stream_icon"].as_str().filter(|s| s.starts_with("http")),
                        "posterUrl": ch["stream_icon"].as_str().filter(|s| s.starts_with("http")),
                        "epgId": ch["epg_channel_id"].as_str().unwrap_or(""),
                        "url": stream_url,
                        "fallbackUrl": fallback_url,
                        "tvArchive": tv_archive,
                        "tvArchiveDuration": tv_archive_duration,
                        "isRadio": radio
                    }));
                }
            }
        }

        let mut movies = Vec::new();
        if let Ok(r) = vod_res {
            if let Ok(Value::Array(arr)) = r.json::<Value>().await {
                for m in arr.into_iter().take(400) {
                    let name = m["name"].as_str().unwrap_or("").trim().to_string();
                    if name.is_empty() || is_hidden(&name, "", &hidden) {
                        continue;
                    }
                    let sid = m["stream_id"].as_i64().map(|n| n.to_string())
                        .or_else(|| m["stream_id"].as_str().map(|s| s.to_string()))
                        .unwrap_or_default();
                    if sid.is_empty() {
                        continue;
                    }
                    let ext = m["container_extension"].as_str().filter(|s| !s.is_empty()).unwrap_or("mp4");
                    let direct = format!("{base}/movie/{user}/{pass}/{sid}.{ext}");
                    movies.push(json!({
                        "id": sid,
                        "type": "movie",
                        "apiName": account.name,
                        "accountId": account.id,
                        "name": name,
                        "posterUrl": m["stream_icon"].as_str().filter(|s| s.starts_with("http")),
                        "backdropUrl": m["stream_icon"].as_str().filter(|s| s.starts_with("http")),
                        "rating": m["rating_5based"].as_f64().map(|v| (v * 20.0).round() / 10.0),
                        "url": format!("iptv://{}/movie/{sid}", account.id),
                        "directStreamUrl": direct
                    }));
                }
            }
        }

        let mut series = Vec::new();
        if let Ok(r) = series_res {
            if let Ok(Value::Array(arr)) = r.json::<Value>().await {
                for s in arr.into_iter().take(400) {
                    let name = s["name"].as_str().unwrap_or("").trim().to_string();
                    if name.is_empty() || is_hidden(&name, "", &hidden) {
                        continue;
                    }
                    let sid = s["series_id"].as_i64().map(|n| n.to_string())
                        .or_else(|| s["series_id"].as_str().map(|s| s.to_string()))
                        .unwrap_or_default();
                    if sid.is_empty() {
                        continue;
                    }
                    series.push(json!({
                        "id": sid,
                        "seriesId": sid,
                        "type": "series",
                        "apiName": account.name,
                        "accountId": account.id,
                        "name": name,
                        "posterUrl": s["cover"].as_str().filter(|u| u.starts_with("http")),
                        "backdropUrl": s["backdrop_path"][0].as_str().or_else(|| s["cover"].as_str()),
                        "description": s["plot"].as_str().unwrap_or(""),
                        "rating": s["rating_5based"].as_f64().map(|v| (v * 20.0).round() / 10.0),
                        "url": format!("iptv://{}/series/{sid}", account.id)
                    }));
                }
            }
        }

        let epg_url = if !account.epg_url.trim().is_empty() {
            account.epg_url.trim().to_string()
        } else {
            format!("{base}/xmltv.php?username={user}&password={pass}")
        };

        Ok(json!({
            "channels": channels,
            "movies": movies,
            "series": series,
            "epgUrl": epg_url
        }))
    }

    pub async fn load_series_episodes(&self, account: &IptvAccount, series_id: &str) -> Result<Value, String> {
        let base = account.url.trim().trim_end_matches('/');
        let user = urlencoding::encode(account.username.trim());
        let pass = urlencoding::encode(account.password.trim());
        let url = format!(
            "{base}/player_api.php?username={user}&password={pass}&action=get_series_info&series_id={}",
            urlencoding::encode(series_id)
        );
        let json: Value = self
            .http
            .get(&url)
            .timeout(Duration::from_secs(20))
            .send()
            .await
            .map_err(|e| e.to_string())?
            .json()
            .await
            .map_err(|e| e.to_string())?;
        let mut videos = Vec::new();
        if let Some(eps_obj) = json["episodes"].as_object() {
            for (season_key, list) in eps_obj {
                let s_num = season_key.parse::<i32>().unwrap_or(1);
                if let Some(arr) = list.as_array() {
                    for ep in arr {
                        let id = ep["id"].as_str().map(|s| s.to_string())
                            .or_else(|| ep["id"].as_i64().map(|n| n.to_string()))
                            .unwrap_or_default();
                        if id.is_empty() {
                            continue;
                        }
                        let ext = ep["container_extension"].as_str().filter(|s| !s.is_empty()).unwrap_or("mp4");
                        let stream_url = format!("{base}/series/{user}/{pass}/{id}.{ext}");
                        videos.push(json!({
                            "id": stream_url,
                            "directStreamUrl": stream_url,
                            "season": s_num,
                            "episode": ep["episode_num"].as_i64().or_else(|| ep["episode_num"].as_str().and_then(|s| s.parse().ok())).unwrap_or(1),
                            "title": ep["title"].as_str().unwrap_or(""),
                            "overview": ep["info"]["plot"].as_str().unwrap_or(""),
                            "thumbnail": ep["info"]["movie_image"].as_str()
                        }));
                    }
                }
            }
        }
        Ok(json!({
            "info": json["info"],
            "videos": videos
        }))
    }

    pub async fn load_epg(&self, account_id: &str, epg_url: &str, force: bool) -> Result<Value, String> {
        if epg_url.trim().is_empty() {
            return Ok(json!({}));
        }
        if !force {
            if let Some(cached) = self.epg_cache.read().await.get(account_id) {
                return Ok(cached.clone());
            }
        }
        let xml = self
            .http
            .get(epg_url.trim())
            .timeout(Duration::from_secs(30))
            .send()
            .await
            .map_err(|e| e.to_string())?
            .text()
            .await
            .map_err(|e| e.to_string())?;
        let parsed = parse_xmltv(&xml);
        self.epg_cache.write().await.insert(account_id.to_string(), parsed.clone());
        Ok(parsed)
    }

    pub async fn test_account(&self, account: &IptvAccount) -> Result<String, String> {
        let bundle = self.load_account(account, true).await?;
        let ch = bundle["channels"].as_array().map(|a| a.len()).unwrap_or(0);
        let mv = bundle["movies"].as_array().map(|a| a.len()).unwrap_or(0);
        let sr = bundle["series"].as_array().map(|a| a.len()).unwrap_or(0);
        Ok(format!("Connexion OK : {ch} chaînes, {mv} films, {sr} séries"))
    }
}

fn hidden_keywords(raw: &str) -> Vec<String> {
    raw.split([',', ';', '\n'])
        .map(|s| s.trim().to_lowercase())
        .filter(|s| !s.is_empty())
        .collect()
}

fn is_hidden(name: &str, group: &str, keywords: &[String]) -> bool {
    if keywords.is_empty() {
        return false;
    }
    let hay = format!("{} {}", name.to_lowercase(), group.to_lowercase());
    keywords.iter().any(|kw| hay.contains(kw))
}

pub fn parse_m3u(text: &str, account: &IptvAccount) -> Value {
    let hidden = hidden_keywords(&account.hidden_keywords);
    let mut epg_url = account.epg_url.clone();
    let mut channels = Vec::new();
    let mut pending_meta: Option<(String, String, String, String, bool)> = None;

    for raw_line in text.lines() {
        let line = raw_line.trim();
        if line.is_empty() {
            continue;
        }
        if line.starts_with("#EXTM3U") {
            if epg_url.trim().is_empty() {
                if let Some(cap) = RE_TVG_URL.captures(line) {
                    epg_url = cap[1].to_string();
                }
            }
            continue;
        }
        if line.starts_with("#EXTINF:") {
            let mut tvg_id = String::new();
            let mut tvg_logo = String::new();
            let mut group = "Direct".to_string();
            let mut explicit_radio = false;
            for cap in RE_ATTR.captures_iter(line) {
                match cap[1].to_lowercase().as_str() {
                    "tvg-id" => tvg_id = cap[2].to_string(),
                    "tvg-logo" => tvg_logo = cap[2].to_string(),
                    "radio" => explicit_radio = cap[2].eq_ignore_ascii_case("true") || &cap[2] == "1",
                    "group-title" => {
                        if !cap[2].trim().is_empty() {
                            group = cap[2].trim().to_string();
                        }
                    }
                    _ => {}
                }
            }
            let title = extract_extinf_title(line);
            let radio = explicit_radio || is_radio_channel(&title, &group, Some(line));
            pending_meta = Some((title, group, tvg_id, tvg_logo, radio));
            continue;
        }
        if line.starts_with('#') {
            continue;
        }
        if let Some((title, group, tvg_id, tvg_logo, radio)) = pending_meta.take() {
            if title.is_empty() || is_hidden(&title, &group, &hidden) {
                continue;
            }
            channels.push(json!({
                "id": line,
                "type": "live",
                "apiName": account.name,
                "accountId": account.id,
                "name": title,
                "group": group,
                "logo": if tvg_logo.starts_with("http") { Some(tvg_logo.clone()) } else { None },
                "posterUrl": if tvg_logo.starts_with("http") { Some(tvg_logo) } else { None },
                "epgId": tvg_id,
                "url": line,
                "isRadio": radio
            }));
        }
    }
    json!({
        "channels": channels,
        "movies": [],
        "series": [],
        "epgUrl": epg_url
    })
}

pub fn extract_extinf_title(line: &str) -> String {
    let mut in_quotes = false;
    for (idx, ch) in line.char_indices() {
        match ch {
            '"' => in_quotes = !in_quotes,
            ',' if !in_quotes => return line[idx + 1..].trim().to_string(),
            _ => {}
        }
    }
    String::new()
}

pub fn parse_xmltv_time_ms(raw: &str) -> Option<i64> {
    let trimmed = raw.trim();
    if !trimmed.is_ascii() || trimmed.len() < 14 {
        return None;
    }
    let dt = NaiveDateTime::parse_from_str(trimmed.get(..14)?, "%Y%m%d%H%M%S").ok()?;
    let rest = trimmed.get(14..)?.trim();
    if rest.len() >= 5 && (rest.starts_with('+') || rest.starts_with('-')) {
        let sign = if rest.starts_with('-') { -1 } else { 1 };
        let hh: i32 = rest.get(1..3)?.parse().ok()?;
        let mm: i32 = rest.get(3..5)?.parse().ok()?;
        let offset = FixedOffset::east_opt(sign * (hh * 3600 + mm * 60))?;
        let local_dt: DateTime<FixedOffset> = offset.from_local_datetime(&dt).single()?;
        return Some(local_dt.timestamp_millis());
    }
    Some(Utc.from_utc_datetime(&dt).timestamp_millis())
}

pub fn parse_xmltv(xml: &str) -> Value {
    let mut map: HashMap<String, Vec<Value>> = HashMap::new();
    let now_ms = Utc::now().timestamp_millis();
    // Keep 48h of past programs for Xtream Catch-up / Replay + 24h upcoming
    let window_start = now_ms - 48 * 3600 * 1000;
    let window_end = now_ms + 24 * 3600 * 1000;

    for cap in RE_PROG.captures_iter(xml) {
        let attrs = &cap[1];
        let body = &cap[2];
        let mut start_s = "";
        let mut stop_s = "";
        let mut chan = "";
        for a in RE_ATTR.captures_iter(attrs) {
            match a.get(1).map(|m| m.as_str()).unwrap_or("") {
                "start" => start_s = a.get(2).map(|m| m.as_str()).unwrap_or(""),
                "stop" => stop_s = a.get(2).map(|m| m.as_str()).unwrap_or(""),
                "channel" => chan = a.get(2).map(|m| m.as_str()).unwrap_or(""),
                _ => {}
            }
        }
        if chan.is_empty() {
            continue;
        }
        let (Some(start), Some(stop)) = (parse_xmltv_time_ms(start_s), parse_xmltv_time_ms(stop_s)) else {
            continue;
        };
        if stop < window_start || start > window_end {
            continue;
        }
        let title = RE_TITLE
            .captures(body)
            .map(|c| decode_xml_entities(c[1].trim()))
            .unwrap_or_default();
        if title.is_empty() {
            continue;
        }
        let desc = RE_DESC
            .captures(body)
            .map(|c| decode_xml_entities(c[1].trim()))
            .unwrap_or_default();
        map.entry(chan.to_lowercase()).or_default().push(json!({
            "start": start,
            "stop": stop,
            "title": title,
            "description": desc
        }));
    }
    json!(map)
}

fn decode_xml_entities(s: &str) -> String {
    s.replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
}

const STALKER_USER_AGENT: &str = "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3";

fn find_ascii_ci(haystack: &str, needle_lower: &str) -> Option<usize> {
    let h = haystack.as_bytes();
    let n = needle_lower.as_bytes();
    if n.is_empty() || h.len() < n.len() {
        return None;
    }
    for i in 0..=h.len() - n.len() {
        if h[i..i + n.len()].eq_ignore_ascii_case(n) {
            if haystack.is_char_boundary(i) && haystack.is_char_boundary(i + n.len()) {
                return Some(i);
            }
        }
    }
    None
}

pub fn normalize_stalker_portal_url(raw: &str) -> String {
    let trimmed = raw.trim().trim_end_matches('/');
    let bytes = trimmed.as_bytes();
    if bytes.len() >= 4 && bytes[bytes.len() - 4..].eq_ignore_ascii_case(b".php") {
        return trimmed.to_string();
    }
    if let Some(idx) = find_ascii_ci(trimmed, "/stalker_portal") {
        let base = &trimmed[..idx + "/stalker_portal".len()];
        return format!("{base}/server/load.php");
    }
    if bytes.len() >= 2 && bytes[bytes.len() - 2..].eq_ignore_ascii_case(b"/c") {
        let without_c = &trimmed[..trimmed.len() - 2];
        return format!("{without_c}/portal.php");
    }
    format!("{trimmed}/portal.php")
}

pub fn normalize_mac(raw: &str) -> String {
    let hex: String = raw
        .trim()
        .chars()
        .filter(|c| c.is_ascii_hexdigit())
        .map(|c| c.to_ascii_uppercase())
        .collect();
    if hex.len() == 12 {
        return format!(
            "{}:{}:{}:{}:{}:{}",
            &hex[0..2],
            &hex[2..4],
            &hex[4..6],
            &hex[6..8],
            &hex[8..10],
            &hex[10..12]
        );
    }
    raw.trim().to_ascii_uppercase()
}

pub fn extract_stalker_stream_url(cmd: &str) -> Option<String> {
    let trimmed = cmd.trim();
    if trimmed.is_empty() {
        return None;
    }
    for token in trimmed.split_whitespace() {
        let low = token.to_lowercase();
        if low.starts_with("http://") || low.starts_with("https://") || low.starts_with("rtmp://") || low.starts_with("rtsp://") {
            return Some(token.to_string());
        }
    }
    if let Some(pos) = trimmed.find("http://").or_else(|| trimmed.find("https://")) {
        return Some(trimmed[pos..].split_whitespace().next().unwrap_or("").to_string());
    }
    None
}

pub fn parse_stalker_channels(ch_json: &Value, genre_map: &HashMap<String, String>, account: &IptvAccount) -> Vec<Value> {
    let hidden = hidden_keywords(&account.hidden_keywords);
    let list = ch_json["js"]["data"]
        .as_array()
        .or_else(|| ch_json["js"].as_array())
        .cloned()
        .unwrap_or_default();
    let mut channels = Vec::new();
    for ch in list.into_iter().take(2500) {
        let name = ch["name"].as_str().unwrap_or("").trim().to_string();
        if name.is_empty() {
            continue;
        }
        let gid = ch["tv_genre_id"]
            .as_str()
            .map(|s| s.to_string())
            .or_else(|| ch["tv_genre_id"].as_i64().map(|n| n.to_string()))
            .unwrap_or_default();
        let group = genre_map.get(&gid).cloned().unwrap_or_else(|| "Stalker".to_string());
        if is_hidden(&name, &group, &hidden) {
            continue;
        }
        let sid = ch["id"]
            .as_str()
            .map(|s| s.to_string())
            .or_else(|| ch["id"].as_i64().map(|n| n.to_string()))
            .unwrap_or_default();
        let cmd = ch["cmd"].as_str().unwrap_or("").trim().to_string();
        let direct_url = extract_stalker_stream_url(&cmd).unwrap_or_else(|| format!("stalker://{}/{sid}", account.id));
        let logo = ch["logo"].as_str().filter(|s| s.starts_with("http"));
        let radio = is_radio_channel(&name, &group, None);
        channels.push(json!({
            "id": if sid.is_empty() { direct_url.clone() } else { sid },
            "type": "live",
            "apiName": account.name,
            "accountId": account.id,
            "name": name,
            "group": group,
            "logo": logo,
            "posterUrl": logo,
            "epgId": ch["xmltv_id"].as_str().unwrap_or(""),
            "url": direct_url,
            "stalkerCmd": cmd,
            "isStalker": true,
            "isRadio": radio
        }));
    }
    channels
}

/// Builds a standard Xtream Codes Catch-up / Timeshift replay URL for past EPG programs.
/// Format: `{base}/timeshift/{user}/{pass}/{duration_min}/{YYYY-MM-DD:HH-MM}/{stream_id}.ts`
pub fn build_xtream_catchup_url(
    account: &IptvAccount,
    stream_id: &str,
    start_ms: i64,
    duration_min: i64,
) -> Option<String> {
    if !account.effective_type().eq_ignore_ascii_case("XTREAM") {
        return None;
    }
    let sid = stream_id.trim();
    if sid.is_empty() || account.url.trim().is_empty() || account.username.trim().is_empty() {
        return None;
    }
    let dt = DateTime::from_timestamp_millis(start_ms)?;
    let start_fmt = dt.format("%Y-%m-%d:%H-%M").to_string();
    let dur = duration_min.clamp(5, 360);
    let base = account.url.trim().trim_end_matches('/');
    let user = urlencoding::encode(account.username.trim());
    let pass = urlencoding::encode(account.password.trim());
    Some(format!("{base}/timeshift/{user}/{pass}/{dur}/{start_fmt}/{sid}.ts"))
}

/// Detects whether an IPTV channel is a radio/audio station.
pub fn is_radio_channel(name: &str, group: &str, extinf_line: Option<&str>) -> bool {
    if let Some(line) = extinf_line {
        let low = line.to_lowercase();
        if low.contains("radio=\"true\"") || low.contains("radio=\"1\"") {
            return true;
        }
    }
    let g = group.to_lowercase();
    let n = name.to_lowercase();
    let group_radio = g.contains("radio")
        || g.contains("webradio")
        || g.contains("dab")
        || g.contains("audio")
        || g.contains("fm ");
    if group_radio {
        return true;
    }
    // Check known radio markers as word-ish tokens (avoiding false positives like "Radioactive")
    let tokens: Vec<&str> = n
        .split(|c: char| !c.is_alphanumeric())
        .filter(|t| !t.is_empty())
        .collect();
    if tokens.iter().any(|t| matches!(*t, "radio" | "webradio" | "fm" | "dab" | "nrj" | "skyrock" | "rtl2" | "rfm" | "fip" | "nostalgie" | "cherie")) {
        return true;
    }
    let phrases = [
        "france inter",
        "france culture",
        "france musique",
        "france bleu",
        "fun radio",
        "virgin radio",
        "europe 1",
        "europe 2",
        "bbc radio",
        "kiss fm",
        "radio france",
        "radio nova",
    ];
    phrases.iter().any(|p| n.contains(p))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_m3u_and_xmltv_timestamps() {
        let acc = IptvAccount {
            id: "i1".into(),
            name: "TestIPTV".into(),
            kind: "M3U".into(),
            legacy_type: None,
            url: "https://example.com/list.m3u".into(),
            username: String::new(),
            password: String::new(),
            mac_address: String::new(),
            epg_url: String::new(),
            hidden_keywords: "Allemand, DE".into(),
            enabled: true,
            extra: HashMap::new(),
        };
        let m3u = "#EXTM3U url-tvg=\"https://ex/epg.xml\"\n#EXTINF:-1 tvg-id=\"arte.fr\" group-title=\"France, HD\",Arte HD, Direct\nhttps://ex/arte.m3u8\n#EXTINF:-1 radio=\"true\" group-title=\"Musique\",France Inter\nhttps://ex/inter.mp3\n#EXTINF:-1 group-title=\"Allemand\",DE 1\nhttps://ex/de.m3u8\n";
        let res = parse_m3u(m3u, &acc);
        assert_eq!(res["epgUrl"], "https://ex/epg.xml");
        let chs = res["channels"].as_array().unwrap();
        assert_eq!(chs.len(), 2);
        assert_eq!(chs[0]["name"], "Arte HD, Direct");
        assert_eq!(chs[0]["isRadio"], false);
        assert_eq!(chs[1]["isRadio"], true);
        assert_eq!(parse_xmltv_time_ms("20261206183000 +0100"), parse_xmltv_time_ms("20261206173000"));
        assert_eq!(parse_xmltv_time_ms("éééééééééééééé +0100"), None);
        assert_eq!(parse_xmltv_time_ms("20261206183000 +éé00"), None);
    }

    #[test]
    fn stalker_portal_parsing_and_link_extraction() {
        assert_eq!(normalize_stalker_portal_url("http://box.tv/c/"), "http://box.tv/portal.php");
        assert_eq!(normalize_stalker_portal_url("http://box.tv/stalker_portal"), "http://box.tv/stalker_portal/server/load.php");
        assert_eq!(normalize_stalker_portal_url("http://box.tv/stalker_portal/c/"), "http://box.tv/stalker_portal/server/load.php");
        assert_eq!(normalize_stalker_portal_url("http://box.tv/stalker_portal/c"), "http://box.tv/stalker_portal/server/load.php");
        assert_eq!(normalize_mac("001a79aabbcc"), "00:1A:79:AA:BB:CC");
        assert_eq!(
            extract_stalker_stream_url("ffmpeg http://stream.box.tv/live/123.ts").as_deref(),
            Some("http://stream.box.tv/live/123.ts")
        );

        let acc = IptvAccount {
            id: "st1".into(),
            name: "MagBox".into(),
            kind: "STALKER".into(),
            legacy_type: None,
            url: "http://box.tv/c/".into(),
            username: String::new(),
            password: String::new(),
            mac_address: "00:1A:79:AA:BB:CC".into(),
            epg_url: String::new(),
            hidden_keywords: String::new(),
            enabled: true,
            extra: HashMap::new(),
        };
        let mut gmap = HashMap::new();
        gmap.insert("10".into(), "FR Sports".into());
        let ch_json = json!({
            "js": {
                "data": [
                    { "id": "501", "name": "Canal+ Foot FHD", "tv_genre_id": "10", "cmd": "ffrt http://box.tv/ch/501", "xmltv_id": "cplusfoot.fr" }
                ]
            }
        });
        let channels = parse_stalker_channels(&ch_json, &gmap, &acc);
        assert_eq!(channels.len(), 1);
        assert_eq!(channels[0]["group"], "FR Sports");
        assert_eq!(channels[0]["url"], "http://box.tv/ch/501");
        assert_eq!(channels[0]["isStalker"], true);
    }

    #[test]
    fn builds_xtream_catchup_url_and_detects_radio() {
        let acc = IptvAccount {
            id: "x1".into(),
            name: "MyXtream".into(),
            kind: "XTREAM".into(),
            legacy_type: None,
            url: "http://iptv.host:8080/".into(),
            username: "alice".into(),
            password: "secret".into(),
            mac_address: String::new(),
            epg_url: String::new(),
            hidden_keywords: String::new(),
            enabled: true,
            extra: HashMap::new(),
        };
        let start_ms = parse_xmltv_time_ms("20260514203000 +0000").unwrap();
        let url = build_xtream_catchup_url(&acc, "9876", start_ms, 90).unwrap();
        assert_eq!(url, "http://iptv.host:8080/timeshift/alice/secret/90/2026-05-14:20-30/9876.ts");

        assert!(is_radio_channel("NRJ Hits", "Direct", None));
        assert!(is_radio_channel("RTL2", "France", None));
        assert!(is_radio_channel("Jazz Lounge", "Radios FR", None));
        assert!(!is_radio_channel("Radioactive (2019)", "Cinéma", None));
        assert!(!is_radio_channel("TF1 4K", "France", None));
    }
}
