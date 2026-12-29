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
        let bundle = if account.effective_type().eq_ignore_ascii_case("M3U") {
            self.load_m3u(account).await?
        } else {
            self.load_xtream(account).await?
        };
        self.account_cache.write().await.insert(account.id.clone(), bundle.clone());
        Ok(bundle)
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
                    channels.push(json!({
                        "id": sid,
                        "type": "live",
                        "apiName": account.name,
                        "accountId": account.id,
                        "name": name,
                        "group": group,
                        "logo": ch["stream_icon"].as_str().filter(|s| s.starts_with("http")),
                        "posterUrl": ch["stream_icon"].as_str().filter(|s| s.starts_with("http")),
                        "epgId": ch["epg_channel_id"].as_str().unwrap_or(""),
                        "url": stream_url,
                        "fallbackUrl": fallback_url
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
    let mut pending_meta: Option<(String, String, String, String)> = None;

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
            for cap in RE_ATTR.captures_iter(line) {
                match cap[1].to_lowercase().as_str() {
                    "tvg-id" => tvg_id = cap[2].to_string(),
                    "tvg-logo" => tvg_logo = cap[2].to_string(),
                    "group-title" => {
                        if !cap[2].trim().is_empty() {
                            group = cap[2].trim().to_string();
                        }
                    }
                    _ => {}
                }
            }
            let title = line.rsplit(',').next().unwrap_or("").trim().to_string();
            pending_meta = Some((title, group, tvg_id, tvg_logo));
            continue;
        }
        if line.starts_with('#') {
            continue;
        }
        if let Some((title, group, tvg_id, tvg_logo)) = pending_meta.take() {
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
                "url": line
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

pub fn parse_xmltv_time_ms(raw: &str) -> Option<i64> {
    let trimmed = raw.trim();
    if trimmed.len() < 14 {
        return None;
    }
    let dt = NaiveDateTime::parse_from_str(&trimmed[..14], "%Y%m%d%H%M%S").ok()?;
    let rest = trimmed[14..].trim();
    if rest.len() >= 5 && (rest.starts_with('+') || rest.starts_with('-')) {
        let sign = if rest.starts_with('-') { -1 } else { 1 };
        let hh: i32 = rest[1..3].parse().ok()?;
        let mm: i32 = rest[3..5].parse().ok()?;
        let offset = FixedOffset::east_opt(sign * (hh * 3600 + mm * 60))?;
        let local_dt: DateTime<FixedOffset> = offset.from_local_datetime(&dt).single()?;
        return Some(local_dt.timestamp_millis());
    }
    Some(Utc.from_utc_datetime(&dt).timestamp_millis())
}

pub fn parse_xmltv(xml: &str) -> Value {
    let mut map: HashMap<String, Vec<Value>> = HashMap::new();
    let now_ms = Utc::now().timestamp_millis();
    let window_start = now_ms - 3 * 3600 * 1000;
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
            epg_url: String::new(),
            hidden_keywords: "Allemand, DE".into(),
            enabled: true,
            extra: HashMap::new(),
        };
        let m3u = "#EXTM3U url-tvg=\"https://ex/epg.xml\"\n#EXTINF:-1 tvg-id=\"arte.fr\" group-title=\"France\",Arte HD\nhttps://ex/arte.m3u8\n#EXTINF:-1 group-title=\"Allemand\",DE 1\nhttps://ex/de.m3u8\n";
        let res = parse_m3u(m3u, &acc);
        assert_eq!(res["epgUrl"], "https://ex/epg.xml");
        assert_eq!(res["channels"].as_array().unwrap().len(), 1);
        assert_eq!(parse_xmltv_time_ms("20261206183000 +0100"), parse_xmltv_time_ms("20261206173000"));
    }
}
