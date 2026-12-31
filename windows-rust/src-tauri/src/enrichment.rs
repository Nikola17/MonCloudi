use reqwest::Client;
use serde_json::{json, Value};
use std::collections::{HashMap, HashSet};
use std::sync::Arc;
use std::time::Duration;
use tokio::sync::RwLock;

use crate::stremio::CINEMETA_BASE;

const IMDB_SUGGEST_BASE: &str = "https://v3.sg.media-imdb.com/suggestion/x/";

pub struct EnrichmentEngine {
    http: Client,
    actor_cache: RwLock<HashMap<String, Option<String>>>,
    genre_cache: RwLock<HashMap<String, Vec<Value>>>,
}

impl EnrichmentEngine {
    pub fn new(http: Client) -> Arc<Self> {
        Arc::new(Self {
            http,
            actor_cache: RwLock::new(HashMap::new()),
            genre_cache: RwLock::new(HashMap::new()),
        })
    }

    pub async fn resolve_actor_photo(&self, actor_name: &str) -> Option<String> {
        let clean = actor_name.trim();
        if clean.is_empty() {
            return None;
        }
        let key = clean.to_lowercase();
        if let Some(cached) = self.actor_cache.read().await.get(&key) {
            return cached.clone();
        }
        let url = format!("{IMDB_SUGGEST_BASE}{}.json", urlencoding::encode(clean));
        let found = match self.http.get(&url).timeout(Duration::from_secs(7)).send().await {
            Ok(resp) => match resp.json::<Value>().await {
                Ok(json) => {
                    let list = json["d"].as_array().cloned().unwrap_or_default();
                    let target_key = norm_key(clean);
                    let mut exact = None;
                    let mut fallback = None;
                    for row in list {
                        let id = row["id"].as_str().unwrap_or("");
                        if !id.starts_with("nm") {
                            continue;
                        }
                        if let Some(img) = row["i"]["imageUrl"].as_str() {
                            let resized = img.replace("._V1_.", "._V1_UX320_.");
                            if fallback.is_none() {
                                fallback = Some(resized.clone());
                            }
                            if norm_key(row["l"].as_str().unwrap_or("")) == target_key {
                                exact = Some(resized);
                                break;
                            }
                        }
                    }
                    exact.or(fallback)
                }
                Err(_) => None,
            },
            Err(_) => None,
        };
        self.actor_cache.write().await.insert(key, found.clone());
        found
    }

    async fn fetch_cinemeta_genre(&self, cin_type: &str, genre: Option<&str>) -> Vec<Value> {
        let key = format!("{cin_type}|{}", genre.unwrap_or("__top__"));
        if let Some(cached) = self.genre_cache.read().await.get(&key) {
            return cached.clone();
        }
        let url = match genre {
            Some(g) => format!("{CINEMETA_BASE}/catalog/{cin_type}/top/genre={}.json", urlencoding::encode(g)),
            None => format!("{CINEMETA_BASE}/catalog/{cin_type}/top.json"),
        };
        let metas = match self.http.get(&url).timeout(Duration::from_secs(10)).send().await {
            Ok(r) => r
                .json::<Value>()
                .await
                .ok()
                .and_then(|j| j["metas"].as_array().cloned())
                .unwrap_or_default(),
            Err(_) => Vec::new(),
        };
        self.genre_cache.write().await.insert(key, metas.clone());
        metas
    }

    pub async fn fetch_similar_zero_config(&self, meta: &Value, media_type: &str) -> Vec<Value> {
        let cin_type = normalize_media_type(media_type, meta);
        let raw_genres: Vec<String> = meta["genres"]
            .as_array()
            .map(|a| a.iter().filter_map(|v| v.as_str().map(|s| s.to_string())).collect())
            .unwrap_or_default();
        let mut mapped = Vec::new();
        for g in &raw_genres {
            if let Some(mg) = map_genre_to_cinemeta(g) {
                if !mapped.contains(&mg) {
                    mapped.push(mg);
                }
            }
        }
        let query_genres: Vec<Option<String>> = if mapped.is_empty() {
            vec![None]
        } else {
            mapped.iter().take(2).cloned().map(Some).collect()
        };

        let mut groups = Vec::new();
        for qg in query_genres {
            groups.push(self.fetch_cinemeta_genre(cin_type, qg.as_deref()).await);
        }

        let cur_id = meta["imdb_id"]
            .as_str()
            .or_else(|| meta["id"].as_str())
            .unwrap_or("")
            .to_lowercase();
        let cur_title_key = norm_key(meta["name"].as_str().unwrap_or(""));
        let genre_set: HashSet<String> = mapped.iter().map(|g| g.to_lowercase()).collect();

        let mut seen = HashSet::new();
        let mut scored: Vec<(f64, Value)> = Vec::new();
        for arr in groups {
            for m in arr {
                let name = match m["name"].as_str().filter(|s| !s.is_empty()) {
                    Some(n) => n,
                    None => continue,
                };
                let poster = match m["poster"].as_str().filter(|s| !s.is_empty()) {
                    Some(p) => p,
                    None => continue,
                };
                let mid = m["imdb_id"].as_str().or_else(|| m["id"].as_str()).unwrap_or("");
                let tkey = norm_key(name);
                if (!cur_id.is_empty() && mid.to_lowercase() == cur_id) || (!cur_title_key.is_empty() && tkey == cur_title_key) {
                    continue;
                }
                let dedup = if !mid.is_empty() { mid.to_string() } else { tkey };
                if !seen.insert(dedup) {
                    continue;
                }
                let m_genres: Vec<String> = m["genres"]
                    .as_array()
                    .map(|a| a.iter().filter_map(|v| v.as_str().map(|s| s.to_string())).collect())
                    .unwrap_or_default();
                let shared = m_genres.iter().filter(|g| genre_set.contains(&g.to_lowercase())).count() as f64;
                let rating = m["imdbRating"].as_str().and_then(|s| s.parse::<f64>().ok()).unwrap_or(0.0);
                let score = shared * 3.0 + rating * 0.4;
                let year: Option<i32> = m["releaseInfo"]
                    .as_str()
                    .or_else(|| m["year"].as_str())
                    .and_then(|s| s.chars().take(4).collect::<String>().parse::<i32>().ok());
                scored.push((
                    score,
                    json!({
                        "id": mid,
                        "type": cin_type,
                        "apiName": "Cinemeta",
                        "addonKey": "",
                        "name": name,
                        "url": if !mid.is_empty() { format!("stremio://cinemeta/{cin_type}/{mid}") } else { String::new() },
                        "posterUrl": poster,
                        "backdropUrl": m["background"].as_str().unwrap_or(poster),
                        "year": year,
                        "rating": if rating > 0.0 { Some(rating) } else { None },
                        "genres": m_genres,
                        "description": m["description"].as_str().unwrap_or("")
                    }),
                ));
            }
        }
        scored.sort_by(|a, b| b.0.partial_cmp(&a.0).unwrap_or(std::cmp::Ordering::Equal));
        scored.into_iter().take(14).map(|(_, v)| v).collect()
    }

    pub async fn enrich_meta(&self, mut meta: Value, media_type: &str, tmdb_api_key: &str, lang: &str) -> Value {
        let cin_type = normalize_media_type(media_type, &meta);

        // 1. Optional TMDB enrichment when API key is configured
        if !tmdb_api_key.trim().is_empty() {
            if let Some(id) = meta["id"].as_str().filter(|i| i.starts_with("tt")) {
                let tmdb_lang = if lang == "fr" { "fr-FR" } else { lang };
                let find_url = format!(
                    "https://api.themoviedb.org/3/find/{}?api_key={}&external_source=imdb_id&language={}",
                    urlencoding::encode(id),
                    urlencoding::encode(tmdb_api_key.trim()),
                    urlencoding::encode(tmdb_lang)
                );
                if let Ok(resp) = self.http.get(&find_url).timeout(Duration::from_secs(9)).send().await {
                    if let Ok(find_json) = resp.json::<Value>().await {
                        let key = if cin_type == "series" { "tv_results" } else { "movie_results" };
                        if let Some(hit_id) = find_json[key][0]["id"].as_i64() {
                            let tt = if cin_type == "series" { "tv" } else { "movie" };
                            let det_url = format!(
                                "https://api.themoviedb.org/3/{tt}/{hit_id}?api_key={}&language={}&append_to_response=credits,recommendations",
                                urlencoding::encode(tmdb_api_key.trim()),
                                urlencoding::encode(tmdb_lang)
                            );
                            if let Ok(r2) = self.http.get(&det_url).timeout(Duration::from_secs(9)).send().await {
                                if let Ok(det) = r2.json::<Value>().await {
                                    if let Some(obj) = meta.as_object_mut() {
                                        if let Some(ov) = det["overview"].as_str().filter(|s| !s.is_empty()) {
                                            if obj.get("description").and_then(|v| v.as_str()).unwrap_or("").is_empty() {
                                                obj.insert("description".into(), Value::String(ov.to_string()));
                                            }
                                        }
                                        if let Some(crew) = det["credits"]["crew"].as_array() {
                                            let directors: Vec<Value> = crew
                                                .iter()
                                                .filter(|c| c["job"].as_str() == Some("Director"))
                                                .filter_map(|c| c["name"].as_str().filter(|s| !s.is_empty()).map(|s| Value::String(s.to_string())))
                                                .take(3)
                                                .collect();
                                            if !directors.is_empty() {
                                                obj.insert("director".into(), Value::Array(directors));
                                            }
                                        }
                                        if let Some(cast) = det["credits"]["cast"].as_array() {
                                            let mapped_cast: Vec<Value> = cast
                                                .iter()
                                                .take(14)
                                                .map(|c| {
                                                    let photo = c["profile_path"]
                                                        .as_str()
                                                        .map(|p| format!("https://image.tmdb.org/t/p/w185{p}"));
                                                    json!({
                                                        "id": c["id"],
                                                        "name": c["name"].as_str().unwrap_or(""),
                                                        "character": c["character"].as_str().unwrap_or(""),
                                                        "photo": photo
                                                    })
                                                })
                                                .collect();
                                            obj.insert("castProfiles".into(), Value::Array(mapped_cast));
                                        }
                                        if let Some(recs) = det["recommendations"]["results"].as_array() {
                                            let mapped_recs: Vec<Value> = recs
                                                .iter()
                                                .take(14)
                                                .map(|r| {
                                                    let poster = r["poster_path"]
                                                        .as_str()
                                                        .map(|p| format!("https://image.tmdb.org/t/p/w342{p}"));
                                                    json!({
                                                        "name": r["title"].as_str().or_else(|| r["name"].as_str()).unwrap_or(""),
                                                        "posterUrl": poster,
                                                        "year": r["release_date"].as_str().or_else(|| r["first_air_date"].as_str()).and_then(|d| d.get(..4)).and_then(|y| y.parse::<i32>().ok()),
                                                        "rating": r["vote_average"].as_f64().map(|v| (v * 10.0).round() / 10.0),
                                                        "type": cin_type
                                                    })
                                                })
                                                .collect();
                                            if !mapped_recs.is_empty() {
                                                obj.insert("similarItems".into(), Value::Array(mapped_recs));
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. If cast, genres, or director missing, fetch Cinemeta meta zero-config
        let has_cast = meta["castProfiles"].as_array().map(|a| !a.is_empty()).unwrap_or(false)
            || meta["cast"].as_array().map(|a| !a.is_empty()).unwrap_or(false);
        let has_genres = meta["genres"].as_array().map(|a| !a.is_empty()).unwrap_or(false);
        let has_director = meta["director"].as_array().map(|a| !a.is_empty()).unwrap_or(false)
            || meta["director"].as_str().map(|s| !s.trim().is_empty()).unwrap_or(false);
        if !has_cast || !has_genres || (!has_director && cin_type == "movie") {
            let cm_id = meta["imdb_id"]
                .as_str()
                .or_else(|| meta["id"].as_str())
                .filter(|id| id.starts_with("tt"))
                .map(|s| s.to_string());
            let lookup_id = if let Some(id) = cm_id {
                Some(id)
            } else if let Some(title) = meta["name"].as_str().filter(|s| !s.is_empty()) {
                let search_url = format!(
                    "{CINEMETA_BASE}/catalog/{cin_type}/top/search={}.json",
                    urlencoding::encode(title)
                );
                match self.http.get(&search_url).timeout(Duration::from_secs(8)).send().await {
                    Ok(r) => r
                        .json::<Value>()
                        .await
                        .ok()
                        .and_then(|j| j["metas"][0]["id"].as_str().map(|s| s.to_string())),
                    Err(_) => None,
                }
            } else {
                None
            };

            if let Some(tt_id) = lookup_id {
                let cm_url = format!("{CINEMETA_BASE}/meta/{cin_type}/{}.json", urlencoding::encode(&tt_id));
                if let Ok(r) = self.http.get(&cm_url).timeout(Duration::from_secs(9)).send().await {
                    if let Ok(j) = r.json::<Value>().await {
                        if let Some(cm) = j.get("meta").filter(|m| m.is_object()) {
                            if let Some(obj) = meta.as_object_mut() {
                                if !has_cast {
                                    if let Some(c) = cm.get("cast").filter(|v| v.as_array().map(|a| !a.is_empty()).unwrap_or(false)) {
                                        obj.insert("cast".into(), c.clone());
                                    }
                                }
                                if !has_genres {
                                    if let Some(g) = cm.get("genres").filter(|v| v.as_array().map(|a| !a.is_empty()).unwrap_or(false)) {
                                        obj.insert("genres".into(), g.clone());
                                    }
                                }
                                if !has_director {
                                    if let Some(d) = cm.get("director").filter(|v| {
                                        v.as_array().map(|a| !a.is_empty()).unwrap_or(false)
                                            || v.as_str().map(|s| !s.trim().is_empty()).unwrap_or(false)
                                    }) {
                                        obj.insert("director".into(), d.clone());
                                    }
                                }
                                if obj.get("description").and_then(|v| v.as_str()).unwrap_or("").is_empty() {
                                    if let Some(d) = cm["description"].as_str() {
                                        obj.insert("description".into(), Value::String(d.to_string()));
                                    }
                                }
                                if obj.get("background").and_then(|v| v.as_str()).unwrap_or("").is_empty() {
                                    if let Some(b) = cm["background"].as_str() {
                                        obj.insert("background".into(), Value::String(b.to_string()));
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. Resolve missing actor portraits in parallel via IMDb Suggestion (zero-config)
        let base_cast: Vec<(String, String, Option<String>)> = if let Some(cp) = meta["castProfiles"].as_array() {
            cp.iter()
                .take(12)
                .map(|c| {
                    (
                        c["name"].as_str().unwrap_or("").to_string(),
                        c["character"].as_str().unwrap_or("").to_string(),
                        c["photo"].as_str().map(|s| s.to_string()),
                    )
                })
                .filter(|(n, _, _)| !n.is_empty())
                .collect()
        } else if let Some(cast) = meta["cast"].as_array() {
            cast.iter()
                .take(10)
                .filter_map(|v| v.as_str().map(|s| (s.to_string(), String::new(), None)))
                .collect()
        } else {
            Vec::new()
        };

        let mut cast_profiles = Vec::with_capacity(base_cast.len());
        let mut actor_futs = Vec::new();
        for (name, role, existing_photo) in base_cast {
            if let Some(photo) = existing_photo {
                actor_futs.push((name, role, Some(photo)));
            } else {
                let photo = self.resolve_actor_photo(&name).await;
                actor_futs.push((name, role, photo));
            }
        }
        for (name, role, photo) in actor_futs {
            cast_profiles.push(json!({
                "name": name,
                "character": role,
                "photo": photo
            }));
        }

        // 4. Zero-config movie/series recommendations if still missing
        let has_similar = meta["similarItems"].as_array().map(|a| !a.is_empty()).unwrap_or(false);
        let similar_items = if has_similar {
            meta["similarItems"].as_array().cloned().unwrap_or_default()
        } else {
            self.fetch_similar_zero_config(&meta, cin_type).await
        };

        if let Some(obj) = meta.as_object_mut() {
            if !cast_profiles.is_empty() {
                obj.insert("castProfiles".into(), Value::Array(cast_profiles));
            }
            if !similar_items.is_empty() {
                obj.insert("similarItems".into(), Value::Array(similar_items));
            }
        }
        meta
    }
}

fn norm_key(s: &str) -> String {
    s.to_lowercase()
        .chars()
        .filter(|c| c.is_ascii_alphanumeric())
        .collect()
}

fn normalize_media_type<'a>(media_type: &str, meta: &Value) -> &'a str {
    if media_type == "series" || media_type == "anime" {
        return "series";
    }
    if meta["type"].as_str() == Some("series")
        || meta["videos"].as_array().map(|v| !v.is_empty()).unwrap_or(false)
    {
        return "series";
    }
    "movie"
}

pub fn map_genre_to_cinemeta(raw: &str) -> Option<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    let low = trimmed.to_lowercase();
    let table: &[(&str, &str)] = &[
        ("action", "Action"),
        ("aventure", "Adventure"),
        ("adventure", "Adventure"),
        ("animation", "Animation"),
        ("animé", "Animation"),
        ("anime", "Animation"),
        ("comédie", "Comedy"),
        ("comedie", "Comedy"),
        ("comedy", "Comedy"),
        ("crime", "Crime"),
        ("policier", "Crime"),
        ("documentaire", "Documentary"),
        ("documentary", "Documentary"),
        ("drame", "Drama"),
        ("drama", "Drama"),
        ("famille", "Family"),
        ("family", "Family"),
        ("fantastique", "Fantasy"),
        ("fantasy", "Fantasy"),
        ("histoire", "History"),
        ("historique", "History"),
        ("history", "History"),
        ("horreur", "Horror"),
        ("épouvante", "Horror"),
        ("horror", "Horror"),
        ("musique", "Music"),
        ("musical", "Music"),
        ("music", "Music"),
        ("mystère", "Mystery"),
        ("mystere", "Mystery"),
        ("mystery", "Mystery"),
        ("romance", "Romance"),
        ("romantique", "Romance"),
        ("science-fiction", "Sci-Fi"),
        ("sci-fi", "Sci-Fi"),
        ("sf", "Sci-Fi"),
        ("thriller", "Thriller"),
        ("guerre", "War"),
        ("war", "War"),
        ("western", "Western"),
        ("biographie", "Biography"),
        ("biography", "Biography"),
    ];
    for (k, v) in table {
        if low == *k || low.contains(k) {
            return Some((*v).to_string());
        }
    }
    Some(trimmed.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn maps_french_genres_to_cinemeta() {
        assert_eq!(map_genre_to_cinemeta("Comédie").as_deref(), Some("Comedy"));
        assert_eq!(map_genre_to_cinemeta("Science-Fiction").as_deref(), Some("Sci-Fi"));
        assert_eq!(map_genre_to_cinemeta("Policier").as_deref(), Some("Crime"));
    }
}
