use chrono::{DateTime, NaiveDate, Utc};
use reqwest::Client;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::{HashMap, HashSet};
use std::sync::Arc;
use std::time::{Duration, Instant};
use tokio::sync::{RwLock, Semaphore};

use crate::stremio::CINEMETA_BASE;

const META_CACHE_TTL_SECS: u64 = 1800;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FollowedSeries {
    pub imdb_id: String,
    pub name: String,
    pub media_type: String,
    pub poster_url: Option<String>,
    pub backdrop_url: Option<String>,
    pub item: Value,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CalendarEpisode {
    pub id: String,
    pub series_id: String,
    pub series_name: String,
    pub poster_url: Option<String>,
    pub backdrop_url: Option<String>,
    pub season: i32,
    pub episode: i32,
    pub episode_title: String,
    pub overview: String,
    pub thumbnail: Option<String>,
    pub release_date: String,
    pub date_key: String, // YYYY-MM-DD
    pub release_ms: i64,
    pub is_season_premiere: bool,
    pub is_today: bool,
    pub is_past: bool,
    pub days_until: i64,
    pub watched: bool,
    pub item: Value,
}

struct CachedSeriesMeta {
    fetched_at: Instant,
    meta: Value,
}

pub struct CalendarEngine {
    http: Client,
    cache: RwLock<HashMap<String, CachedSeriesMeta>>,
}

impl CalendarEngine {
    pub fn new(http: Client) -> Arc<Self> {
        Arc::new(Self {
            http,
            cache: RwLock::new(HashMap::new()),
        })
    }

    pub async fn get_upcoming_calendar(
        &self,
        library: &Value,
        days_back: i64,
        days_ahead: i64,
        force: bool,
    ) -> Value {
        let followed = extract_followed_series(library);
        let now_ms = Utc::now().timestamp_millis();
        let sem = Arc::new(Semaphore::new(6));
        let mut handles = Vec::new();

        for series in followed.iter().take(40).cloned() {
            if !force {
                if let Some(entry) = self.cache.read().await.get(&series.imdb_id) {
                    if entry.fetched_at.elapsed() < Duration::from_secs(META_CACHE_TTL_SECS) {
                        let meta = entry.meta.clone();
                        handles.push(tokio::spawn(async move { (series, Some(meta), true) }));
                        continue;
                    }
                }
            }
            let http = self.http.clone();
            let permit_sem = sem.clone();
            handles.push(tokio::spawn(async move {
                let _permit = permit_sem.acquire_owned().await.ok();
                let url = format!(
                    "{CINEMETA_BASE}/meta/series/{}.json",
                    urlencoding::encode(&series.imdb_id)
                );
                let meta = match http.get(&url).timeout(Duration::from_secs(12)).send().await {
                    Ok(resp) => resp
                        .json::<Value>()
                        .await
                        .ok()
                        .and_then(|j| j.get("meta").cloned())
                        .filter(|m| m.is_object()),
                    Err(_) => None,
                };
                (series, meta, false)
            }));
        }

        let mut episodes = Vec::new();
        for h in handles {
            if let Ok((series, Some(meta), from_cache)) = h.await {
                if !from_cache {
                    self.cache.write().await.insert(
                        series.imdb_id.clone(),
                        CachedSeriesMeta {
                            fetched_at: Instant::now(),
                            meta: meta.clone(),
                        },
                    );
                }
                let extracted = extract_calendar_episodes(
                    &series,
                    &meta,
                    library,
                    now_ms,
                    days_back,
                    days_ahead,
                );
                episodes.extend(extracted);
            }
        }

        episodes.sort_by(|a, b| {
            a.release_ms
                .cmp(&b.release_ms)
                .then_with(|| a.series_name.cmp(&b.series_name))
                .then_with(|| a.season.cmp(&b.season))
                .then_with(|| a.episode.cmp(&b.episode))
        });

        json!({
            "followedCount": followed.len(),
            "episodes": episodes,
            "generatedAt": now_ms
        })
    }
}

/// Collects followed/watching series from library (favorites, statuses, history)
/// while strictly excluding series marked `on_hold` or `dropped`.
pub fn extract_followed_series(library: &Value) -> Vec<FollowedSeries> {
    let mut excluded_keys = HashSet::new();
    let mut excluded_imdb = HashSet::new();

    if let Some(statuses) = library["statuses"].as_object() {
        for (k, v) in statuses {
            let status_str = v
                .as_str()
                .or_else(|| v["status"].as_str())
                .unwrap_or("")
                .trim()
                .to_lowercase();
            if status_str == "on_hold" || status_str == "dropped" {
                excluded_keys.insert(k.to_lowercase());
                if let Some(id) = v["item"]["id"].as_str().filter(|s| s.starts_with("tt")) {
                    excluded_imdb.insert(id.to_lowercase());
                }
            }
        }
    }

    let mut candidates: Vec<Value> = Vec::new();
    if let Some(statuses) = library["statuses"].as_object() {
        for (_, v) in statuses {
            let status_str = v["status"].as_str().unwrap_or("").trim().to_lowercase();
            if matches!(status_str.as_str(), "watching" | "plan_to_watch" | "completed") {
                if v["item"].is_object() {
                    candidates.push(v["item"].clone());
                }
            }
        }
    }
    if let Some(favs) = library["favorites"].as_array() {
        for item in favs {
            if item.is_object() {
                candidates.push(item.clone());
            }
        }
    }
    if let Some(hist) = library["history"].as_array() {
        for h in hist {
            if h["item"].is_object() {
                candidates.push(h["item"].clone());
            }
        }
    }

    let mut seen_imdb = HashSet::new();
    let mut out = Vec::new();
    for item in candidates {
        let mtype = item["type"].as_str().unwrap_or("").to_lowercase();
        if mtype != "series" && mtype != "anime" {
            continue;
        }
        let api_name = item["apiName"].as_str().unwrap_or("");
        let url = item["url"].as_str().unwrap_or("");
        let item_key = format!("{}|{}", api_name, url).to_lowercase();
        if excluded_keys.contains(&item_key) {
            continue;
        }
        let Some(imdb_id) = extract_imdb_id(&item) else {
            continue;
        };
        let imdb_low = imdb_id.to_lowercase();
        if excluded_imdb.contains(&imdb_low) || !seen_imdb.insert(imdb_low) {
            continue;
        }
        let name = item["name"].as_str().unwrap_or(&imdb_id).trim().to_string();
        out.push(FollowedSeries {
            imdb_id,
            name,
            media_type: mtype,
            poster_url: item["posterUrl"].as_str().map(|s| s.to_string()),
            backdrop_url: item["backdropUrl"].as_str().map(|s| s.to_string()),
            item,
        });
    }
    out
}

fn extract_imdb_id(item: &Value) -> Option<String> {
    if let Some(id) = item["id"].as_str() {
        let base = id.split(':').next().unwrap_or(id).trim();
        if base.starts_with("tt") && base.len() >= 5 {
            return Some(base.to_string());
        }
    }
    if let Some(url) = item["url"].as_str() {
        for seg in url.split('/') {
            let clean = seg.split(':').next().unwrap_or(seg);
            if clean.starts_with("tt") && clean.len() >= 5 {
                return Some(clean.to_string());
            }
        }
    }
    None
}

pub fn parse_release_ms(raw: &str) -> Option<(i64, String)> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    if let Ok(dt) = DateTime::parse_from_rfc3339(trimmed) {
        let utc = dt.with_timezone(&Utc);
        return Some((utc.timestamp_millis(), utc.format("%Y-%m-%d").to_string()));
    }
    let date_part: String = trimmed.chars().take(10).collect();
    if let Ok(d) = NaiveDate::parse_from_str(&date_part, "%Y-%m-%d") {
        let dt = d.and_hms_opt(0, 0, 0)?;
        let utc = DateTime::<Utc>::from_naive_utc_and_offset(dt, Utc);
        return Some((utc.timestamp_millis(), d.format("%Y-%m-%d").to_string()));
    }
    None
}

pub fn extract_calendar_episodes(
    series: &FollowedSeries,
    meta: &Value,
    library: &Value,
    now_ms: i64,
    days_back: i64,
    days_ahead: i64,
) -> Vec<CalendarEpisode> {
    let Some(videos) = meta["videos"].as_array() else {
        return Vec::new();
    };
    let day_ms: i64 = 86_400_000;
    let window_start = now_ms - days_back.max(0) * day_ms;
    let window_end = now_ms + days_ahead.max(1) * day_ms;
    let today_key = DateTime::from_timestamp_millis(now_ms)
        .map(|dt| dt.format("%Y-%m-%d").to_string())
        .unwrap_or_default();

    let api_name = series.item["apiName"].as_str().unwrap_or("");
    let poster = series
        .poster_url
        .clone()
        .or_else(|| meta["poster"].as_str().map(|s| s.to_string()));
    let backdrop = series
        .backdrop_url
        .clone()
        .or_else(|| meta["background"].as_str().map(|s| s.to_string()))
        .or_else(|| poster.clone());

    let mut out = Vec::new();
    for v in videos {
        let raw_date = v["released"]
            .as_str()
            .or_else(|| v["firstAired"].as_str())
            .unwrap_or("");
        let Some((rel_ms, date_key)) = parse_release_ms(raw_date) else {
            continue;
        };
        if rel_ms < window_start || rel_ms > window_end {
            continue;
        }
        let season = v["season"].as_i64().unwrap_or(1) as i32;
        let episode = v["episode"]
            .as_i64()
            .or_else(|| v["number"].as_i64())
            .unwrap_or(1) as i32;
        let ep_id = v["id"]
            .as_str()
            .map(|s| s.to_string())
            .unwrap_or_else(|| format!("{}:{}:{}", series.imdb_id, season, episode));
        let ep_title = v["title"]
            .as_str()
            .or_else(|| v["name"].as_str())
            .unwrap_or("")
            .trim()
            .to_string();
        let overview = v["overview"]
            .as_str()
            .or_else(|| v["description"].as_str())
            .unwrap_or("")
            .trim()
            .to_string();
        let is_today = date_key == today_key;
        let days_until = ((rel_ms - now_ms) as f64 / day_ms as f64).floor() as i64;
        let is_past = rel_ms < now_ms && !is_today;
        let is_season_premiere = season >= 1 && episode == 1;
        let watched = is_episode_watched(library, api_name, &ep_id);

        out.push(CalendarEpisode {
            id: ep_id,
            series_id: series.imdb_id.clone(),
            series_name: meta["name"]
                .as_str()
                .filter(|s| !s.is_empty())
                .unwrap_or(&series.name)
                .to_string(),
            poster_url: poster.clone(),
            backdrop_url: backdrop.clone(),
            season,
            episode,
            episode_title: ep_title,
            overview,
            thumbnail: v["thumbnail"].as_str().map(|s| s.to_string()),
            release_date: raw_date.to_string(),
            date_key,
            release_ms: rel_ms,
            is_season_premiere,
            is_today,
            is_past,
            days_until,
            watched,
            item: series.item.clone(),
        });
    }
    out
}

fn is_episode_watched(library: &Value, api_name: &str, ep_id: &str) -> bool {
    let key = format!("{api_name}|{ep_id}");
    if let Some(arr) = library["watched"].as_array() {
        return arr.iter().any(|v| v.as_str() == Some(key.as_str()));
    }
    if let Some(map) = library["watched"].as_object() {
        return map.get(&key).and_then(|v| v.as_bool()).unwrap_or(false);
    }
    false
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn excludes_on_hold_and_dropped_series_from_followed_list() {
        let library = json!({
            "favorites": [
                { "id": "tt0944947", "type": "series", "name": "Game of Thrones", "apiName": "Cinemeta", "url": "stremio://cm/series/tt0944947" },
                { "id": "tt11198330", "type": "series", "name": "House of the Dragon", "apiName": "Cinemeta", "url": "stremio://cm/series/tt11198330" },
                { "id": "tt0903747", "type": "series", "name": "Breaking Bad", "apiName": "Cinemeta", "url": "stremio://cm/series/tt0903747" },
                { "id": "tt1375666", "type": "movie", "name": "Inception", "apiName": "Cinemeta", "url": "stremio://cm/movie/tt1375666" }
            ],
            "statuses": {
                "Cinemeta|stremio://cm/series/tt0944947": { "status": "ON_HOLD", "item": { "id": "tt0944947", "type": "series", "name": "Game of Thrones" } },
                "Cinemeta|stremio://cm/series/tt0903747": { "status": "dropped", "item": { "id": "tt0903747", "type": "series", "name": "Breaking Bad" } },
                "Cinemeta|stremio://cm/series/tt11198330": { "status": "WATCHING", "item": { "id": "tt11198330", "type": "series", "name": "House of the Dragon", "apiName": "Cinemeta", "url": "stremio://cm/series/tt11198330" } }
            },
            "history": []
        });

        let followed = extract_followed_series(&library);
        assert_eq!(followed.len(), 1);
        assert_eq!(followed[0].imdb_id, "tt11198330");
    }

    #[test]
    fn extracts_upcoming_episodes_and_marks_season_premieres() {
        let now_ms = parse_release_ms("2026-06-10T12:00:00Z").unwrap().0;
        let series = FollowedSeries {
            imdb_id: "tt11198330".into(),
            name: "House of the Dragon".into(),
            media_type: "series".into(),
            poster_url: Some("https://img/p.jpg".into()),
            backdrop_url: None,
            item: json!({"id": "tt11198330", "type": "series", "name": "House of the Dragon", "apiName": "Cinemeta"}),
        };
        let meta = json!({
            "name": "House of the Dragon",
            "videos": [
                { "id": "tt11198330:0:1", "season": 0, "episode": 1, "title": "Special", "released": "2026-06-11T00:00:00Z" },
                { "id": "tt11198330:3:1", "season": 3, "episode": 1, "title": "A Son for a Son", "released": "2026-06-14T00:00:00Z" },
                { "id": "tt11198330:3:2", "season": 3, "episode": 2, "title": "Rhaenyra the Cruel", "released": "2026-06-21T00:00:00Z" },
                { "id": "tt11198330:1:1", "season": 1, "episode": 1, "title": "Old", "released": "2022-08-21T00:00:00Z" }
            ]
        });
        let library = json!({ "watched": {} });
        let eps = extract_calendar_episodes(&series, &meta, &library, now_ms, 7, 30);
        assert_eq!(eps.len(), 3);
        assert!(!eps[0].is_season_premiere); // season 0 special is not a season premiere
        assert!(eps[1].is_season_premiere); // S3E1 is season premiere!
        assert_eq!(eps[1].date_key, "2026-06-14");
        assert!(!eps[2].is_season_premiere); // S3E2
    }

    #[test]
    fn parse_release_ms_handles_malformed_non_ascii_without_panicking() {
        assert_eq!(parse_release_ms("éééééééééééé"), None);
        assert_eq!(parse_release_ms("2026-é5-10"), None);
        assert_eq!(parse_release_ms("🎬2026-06-10"), None);
        assert_eq!(parse_release_ms("2026-06-10 ééé").unwrap().1, "2026-06-10");
    }
}
