use once_cell::sync::Lazy;
use qrcode::render::svg;
use qrcode::QrCode;
use regex::Regex;
use reqwest::Client;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::{HashMap, HashSet};
use std::sync::Arc;
use std::time::Duration;
use tokio::sync::{RwLock, Semaphore};

use crate::storage::{StremioAccount, StremioAddonEntry};

const API_BASE: &str = "https://api.strem.io/api";
const LINK_BASE: &str = "https://link.strem.io/api/v2";
pub const CINEMETA_BASE: &str = "https://v3-cinemeta.strem.io";

static RE_4K: Lazy<Regex> = Lazy::new(|| Regex::new(r"(?i)\b(2160p|4k|uhd)\b").unwrap());
static RE_1080: Lazy<Regex> = Lazy::new(|| Regex::new(r"(?i)\b(1080p|fhd|full\s*hd)\b").unwrap());
static RE_720: Lazy<Regex> = Lazy::new(|| Regex::new(r"(?i)\b(720p|hd)\b").unwrap());
static RE_480: Lazy<Regex> = Lazy::new(|| Regex::new(r"(?i)\b(480p|sd)\b").unwrap());
static RE_HDR: Lazy<Regex> = Lazy::new(|| Regex::new(r"(?i)\b(HDR10\+?|DV|Dolby\s*Vision)\b").unwrap());
static RE_MULTI: Lazy<Regex> = Lazy::new(|| Regex::new(r"(?i)\b(MULTI)\b").unwrap());
static RE_VF: Lazy<Regex> = Lazy::new(|| Regex::new(r"(?i)\b(TRUEFRENCH|VFF|VFQ|FRENCH|VF)\b").unwrap());
static RE_VOSTFR: Lazy<Regex> = Lazy::new(|| Regex::new(r"(?i)\b(VOSTFR|SUBFRENCH)\b").unwrap());
static RE_SIZE: Lazy<Regex> = Lazy::new(|| Regex::new(r"(?i)\b(\d+(?:[.,]\d+)?)\s*(GB|Go|MB|Mo)\b").unwrap());
static RE_CAM: Lazy<Regex> = Lazy::new(|| Regex::new(r"(?i)\b(HDCAM|CAM|TS|TELESYNC|TC|TELECINE|SCR|WORKPRINT)\b").unwrap());
static RE_ERROR_TEXT: Lazy<Regex> = Lazy::new(|| {
    Regex::new(r"(?i)(aucun\s+r[ée]sultat|no\s+streams?\s+found|error\.mp4|invalid\s+api\s+key|expired|non\s+disponible)").unwrap()
});

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct StremioResource {
    pub name: String,
    pub types: Vec<String>,
    pub id_prefixes: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct StremioCatalog {
    #[serde(rename = "type")]
    pub media_type: String,
    pub id: String,
    pub name: String,
    pub searchable: bool,
    pub requires_extra: bool,
    pub default_extra: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LoadedAddon {
    pub manifest_url: String,
    pub base_url: String,
    pub key: String,
    pub id: String,
    pub name: String,
    pub description: String,
    pub types: Vec<String>,
    pub resources: Vec<StremioResource>,
    pub catalogs: Vec<StremioCatalog>,
}

impl LoadedAddon {
    pub fn supports(&self, resource: &str, media_type: &str, id: &str) -> bool {
        self.resources.iter().any(|r| {
            if r.name != resource {
                return false;
            }
            let type_ok = media_type.is_empty() || r.types.is_empty() || r.types.iter().any(|t| t == media_type);
            let id_ok = id.is_empty() || r.id_prefixes.is_empty() || r.id_prefixes.iter().any(|p| id.starts_with(p));
            type_ok && id_ok
        })
    }
}

pub struct StremioEngine {
    pub http: Client,
    pub addons: RwLock<Vec<LoadedAddon>>,
    pub meta_cache: RwLock<HashMap<String, Value>>,
}

impl StremioEngine {
    pub fn new(http: Client) -> Arc<Self> {
        Arc::new(Self {
            http,
            addons: RwLock::new(Vec::new()),
            meta_cache: RwLock::new(HashMap::new()),
        })
    }

    pub fn normalize_manifest_url(raw: &str) -> String {
        let trimmed = raw.trim();
        if trimmed.is_empty() {
            return String::new();
        }
        let cleaned = if trimmed.to_lowercase().starts_with("stremio://") {
            format!("https://{}", &trimmed[10..])
        } else {
            trimmed.to_string()
        };
        if cleaned.to_lowercase().ends_with("/manifest.json") {
            cleaned
        } else {
            format!("{}/manifest.json", cleaned.trim_end_matches('/'))
        }
    }

    pub fn display_name_for(account: Option<&StremioAccount>) -> String {
        if let Some(acc) = account {
            if !acc.auth_key.trim().is_empty() && !acc.email.trim().is_empty() {
                let raw = acc.email.trim();
                let user = raw.split('@').next().unwrap_or(raw).trim();
                if !user.is_empty() {
                    return format!("Compte Stremio ({user})");
                }
            }
        }
        "Compte Stremio".to_string()
    }

    pub fn is_syncable_addon(transport_url: &str, addon_id: &str) -> bool {
        let lower = transport_url.trim().to_lowercase();
        if lower.is_empty() {
            return false;
        }
        if !lower.starts_with("http://") && !lower.starts_with("https://") && !lower.starts_with("stremio://") {
            return false;
        }
        if lower.contains("://127.0.0.1") || lower.contains("://localhost") || lower.contains("://[::1]") {
            return false;
        }
        if addon_id.eq_ignore_ascii_case("org.stremio.local") {
            return false;
        }
        true
    }

    pub fn render_qr_svg(content: &str) -> Result<String, String> {
        let code = QrCode::new(content.as_bytes()).map_err(|e| e.to_string())?;
        Ok(code
            .render::<svg::Color>()
            .min_dimensions(210, 210)
            .dark_color(svg::Color("#111111"))
            .light_color(svg::Color("#FFFFFF"))
            .build())
    }

    pub async fn qr_create(&self) -> Result<Value, String> {
        let url = format!("{LINK_BASE}/create?type=Create");
        let json: Value = self
            .http
            .get(&url)
            .timeout(Duration::from_secs(15))
            .send()
            .await
            .map_err(|e| e.to_string())?
            .json()
            .await
            .map_err(|e| e.to_string())?;
        let res = json.get("result").ok_or("Réponse Stremio invalide")?;
        let code = res["code"].as_str().unwrap_or("").to_string();
        let link = res["link"].as_str().unwrap_or("").to_string();
        if code.is_empty() || link.is_empty() {
            return Err("Impossible de créer une session QR Stremio".to_string());
        }
        let svg = Self::render_qr_svg(&link)?;
        Ok(json!({ "code": code, "link": link, "qrSvg": svg }))
    }

    pub async fn qr_poll(&self, code: &str) -> Result<Option<StremioAccount>, String> {
        let url = format!("{LINK_BASE}/read?type=Read&code={}", urlencoding::encode(code));
        let json: Value = self
            .http
            .get(&url)
            .timeout(Duration::from_secs(12))
            .send()
            .await
            .map_err(|e| e.to_string())?
            .json()
            .await
            .map_err(|e| e.to_string())?;
        let res = match json.get("result") {
            Some(r) if r.is_object() => r,
            _ => return Ok(None),
        };
        let auth_key = res["authKey"].as_str().unwrap_or("").to_string();
        if auth_key.is_empty() {
            return Ok(None);
        }
        let user = res.get("user").cloned().unwrap_or(Value::Null);
        let email = user["email"]
            .as_str()
            .or_else(|| res["email"].as_str())
            .unwrap_or("compte@stremio")
            .to_string();
        let user_id = user["_id"].as_str().unwrap_or("").to_string();
        Ok(Some(StremioAccount {
            email,
            auth_key,
            user_id,
            last_sync_at: 0,
            extra: HashMap::new(),
        }))
    }

    pub async fn login_email(&self, email: &str, password: &str) -> Result<StremioAccount, String> {
        let body = json!({
            "type": "Login",
            "email": email.trim(),
            "password": password,
            "facebook": false
        });
        let resp: Value = self
            .http
            .post(format!("{API_BASE}/login"))
            .json(&body)
            .timeout(Duration::from_secs(20))
            .send()
            .await
            .map_err(|e| e.to_string())?
            .json()
            .await
            .map_err(|e| e.to_string())?;
        if let Some(err) = extract_api_error(&resp) {
            return Err(err);
        }
        let res = resp.get("result").ok_or("Réponse Stremio invalide")?;
        let auth_key = res["authKey"].as_str().unwrap_or("").to_string();
        if auth_key.is_empty() {
            return Err("Clé de session Stremio vide".to_string());
        }
        let user = res.get("user").cloned().unwrap_or(Value::Null);
        Ok(StremioAccount {
            email: user["email"].as_str().unwrap_or(email.trim()).to_string(),
            auth_key,
            user_id: user["_id"].as_str().unwrap_or("").to_string(),
            last_sync_at: 0,
            extra: HashMap::new(),
        })
    }

    pub async fn fetch_addon_collection(&self, auth_key: &str) -> Result<Vec<StremioAddonEntry>, String> {
        let body = json!({
            "type": "AddonCollectionGet",
            "authKey": auth_key,
            "update": true
        });
        let resp: Value = self
            .http
            .post(format!("{API_BASE}/addonCollectionGet"))
            .json(&body)
            .timeout(Duration::from_secs(20))
            .send()
            .await
            .map_err(|e| e.to_string())?
            .json()
            .await
            .map_err(|e| e.to_string())?;
        if let Some(err) = extract_api_error(&resp) {
            return Err(err);
        }
        let list = resp["result"]["addons"].as_array().cloned().unwrap_or_default();
        let mut seen = HashSet::new();
        let mut out = Vec::new();
        for item in list {
            let transport = item["transportUrl"].as_str().unwrap_or("").trim();
            let manifest = &item["manifest"];
            let id = manifest["id"].as_str().unwrap_or("").trim();
            if !Self::is_syncable_addon(transport, id) {
                continue;
            }
            let normalized = Self::normalize_manifest_url(transport);
            let key = normalized.to_lowercase();
            if !seen.insert(key) {
                continue;
            }
            let name = manifest["name"]
                .as_str()
                .map(|s| s.trim())
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| if id.is_empty() { &normalized } else { id })
                .to_string();
            out.push(StremioAddonEntry {
                manifest_url: normalized,
                name,
                enabled: true,
                from_account: true,
                extra: HashMap::new(),
            });
        }
        Ok(out)
    }

    pub async fn fetch_manifest(&self, manifest_url: &str) -> Result<LoadedAddon, String> {
        let url = Self::normalize_manifest_url(manifest_url);
        let json: Value = self
            .http
            .get(&url)
            .timeout(Duration::from_secs(18))
            .send()
            .await
            .map_err(|e| e.to_string())?
            .json()
            .await
            .map_err(|e| e.to_string())?;
        Ok(parse_manifest(&url, &json))
    }

    pub async fn sync_entries(&self, entries: &[StremioAddonEntry]) -> Vec<LoadedAddon> {
        let mut handles = Vec::new();
        for entry in entries.iter().filter(|e| e.enabled) {
            let url = entry.manifest_url.clone();
            let http = self.http.clone();
            handles.push(tokio::spawn(async move {
                let norm = StremioEngine::normalize_manifest_url(&url);
                let res = http.get(&norm).timeout(Duration::from_secs(18)).send().await.ok()?;
                let json: Value = res.json().await.ok()?;
                Some(parse_manifest(&norm, &json))
            }));
        }
        let mut loaded = Vec::new();
        for h in handles {
            if let Ok(Some(ad)) = h.await {
                loaded.push(ad);
            }
        }
        *self.addons.write().await = loaded.clone();
        loaded
    }

    pub fn collect_home_catalogs(addons: &[LoadedAddon]) -> Vec<(LoadedAddon, StremioCatalog, String)> {
        let mut seen = HashSet::new();
        let distinct_ids: HashSet<&str> = addons
            .iter()
            .filter(|a| a.catalogs.iter().any(|c| !c.requires_extra))
            .map(|a| a.id.as_str())
            .collect();
        let multi = distinct_ids.len() > 1;
        let mut out = Vec::new();
        for ad in addons {
            for cat in &ad.catalogs {
                if cat.requires_extra {
                    continue;
                }
                let key = format!("{}|{}|{}|{}", ad.id, cat.media_type, cat.id, cat.default_extra.as_deref().unwrap_or(""));
                if !seen.insert(key) {
                    continue;
                }
                let title = if multi {
                    format!("{} ({})", cat.name, ad.name)
                } else {
                    cat.name.clone()
                };
                out.push((ad.clone(), cat.clone(), title));
            }
        }
        out
    }

    pub async fn fetch_catalog(&self, addon: &LoadedAddon, cat: &StremioCatalog, search: Option<&str>, skip: u32) -> Result<Vec<Value>, String> {
        let mut extras = Vec::new();
        if let Some(q) = search {
            extras.push(format!("search={}", urlencoding::encode(q)));
        } else {
            if let Some(ref def_ex) = cat.default_extra {
                extras.push(def_ex.clone());
            }
            if skip > 0 {
                extras.push(format!("skip={skip}"));
            }
        }
        let suffix = if extras.is_empty() {
            ".json".to_string()
        } else {
            format!("/{}.json", extras.join("&"))
        };
        let url = format!(
            "{}/catalog/{}/{}{}",
            addon.base_url,
            urlencoding::encode(&cat.media_type),
            urlencoding::encode(&cat.id),
            suffix
        );
        let json: Value = self
            .http
            .get(&url)
            .timeout(Duration::from_secs(18))
            .send()
            .await
            .map_err(|e| e.to_string())?
            .json()
            .await
            .map_err(|e| e.to_string())?;
        let metas = json["metas"].as_array().cloned().unwrap_or_default();
        Ok(metas
            .iter()
            .filter_map(|m| map_meta_item(m, addon, &cat.media_type))
            .collect())
    }

    pub async fn load_home_all(&self) -> Vec<Value> {
        let addons = self.addons.read().await.clone();
        let catalog_specs = Self::collect_home_catalogs(&addons);
        let sem = Arc::new(Semaphore::new(6));
        let mut handles = Vec::with_capacity(catalog_specs.len());
        for (idx, (ad, cat, title)) in catalog_specs.into_iter().enumerate() {
            let permit_sem = sem.clone();
            let http = self.http.clone();
            handles.push(tokio::spawn(async move {
                let _permit = permit_sem.acquire_owned().await.ok()?;
                let engine = StremioEngine {
                    http,
                    addons: RwLock::new(Vec::new()),
                    meta_cache: RwLock::new(HashMap::new()),
                };
                let items = engine.fetch_catalog(&ad, &cat, None, 0).await.ok()?;
                if items.is_empty() {
                    return None;
                }
                Some((
                    idx,
                    json!({
                        "title": title,
                        "type": cat.media_type,
                        "addonKey": ad.key,
                        "catalog": cat,
                        "items": items
                    }),
                ))
            }));
        }
        let mut rows = Vec::new();
        for h in handles {
            if let Ok(Some(pair)) = h.await {
                rows.push(pair);
            }
        }
        rows.sort_by_key(|(idx, _)| *idx);
        rows.into_iter().map(|(_, v)| v).collect()
    }

    pub async fn search_all(&self, query: &str) -> Vec<Value> {
        let q = query.trim().to_string();
        if q.is_empty() {
            return Vec::new();
        }
        let addons = self.addons.read().await.clone();
        let mut targets = Vec::new();
        let mut seen_cats = HashSet::new();
        for ad in &addons {
            for cat in &ad.catalogs {
                if cat.searchable && seen_cats.insert(format!("{}|{}|{}", ad.id, cat.media_type, cat.id)) {
                    targets.push((ad.clone(), cat.clone()));
                }
            }
        }
        // Always include Cinemeta search fallback like official Stremio
        if !addons.iter().any(|a| a.id == "com.linvo.cinemeta") {
            let cm = LoadedAddon {
                manifest_url: format!("{CINEMETA_BASE}/manifest.json"),
                base_url: CINEMETA_BASE.to_string(),
                key: format!("{CINEMETA_BASE}/manifest.json"),
                id: "com.linvo.cinemeta".to_string(),
                name: "Cinemeta".to_string(),
                description: String::new(),
                types: vec!["movie".into(), "series".into()],
                resources: vec![],
                catalogs: vec![],
            };
            targets.push((
                cm.clone(),
                StremioCatalog {
                    media_type: "movie".into(),
                    id: "top".into(),
                    name: "Top Movies".into(),
                    searchable: true,
                    requires_extra: false,
                    default_extra: None,
                },
            ));
            targets.push((
                cm,
                StremioCatalog {
                    media_type: "series".into(),
                    id: "top".into(),
                    name: "Top Series".into(),
                    searchable: true,
                    requires_extra: false,
                    default_extra: None,
                },
            ));
        }

        let mut handles = Vec::new();
        for (ad, cat) in targets {
            let http = self.http.clone();
            let q_clone = q.clone();
            handles.push(tokio::spawn(async move {
                let eng = StremioEngine {
                    http,
                    addons: RwLock::new(Vec::new()),
                    meta_cache: RwLock::new(HashMap::new()),
                };
                eng.fetch_catalog(&ad, &cat, Some(&q_clone), 0).await.unwrap_or_default()
            }));
        }
        let mut flat = Vec::new();
        for h in handles {
            if let Ok(items) = h.await {
                flat.extend(items);
            }
        }
        flat
    }

    pub async fn fetch_meta(&self, addon_key: &str, media_type: &str, id: &str) -> Option<Value> {
        let cache_key = format!("{media_type}|{id}");
        if let Some(cached) = self.meta_cache.read().await.get(&cache_key).cloned() {
            return Some(cached);
        }
        let addons = self.addons.read().await.clone();
        let mut candidates = Vec::new();
        if let Some(primary) = addons.iter().find(|a| a.key == addon_key || a.name == addon_key || a.id == addon_key) {
            if primary.supports("meta", media_type, id) {
                candidates.push(primary.clone());
            }
        }
        for a in &addons {
            if candidates.iter().all(|c| c.key != a.key) && a.supports("meta", media_type, id) {
                candidates.push(a.clone());
            }
        }
        for ad in candidates {
            let url = format!(
                "{}/meta/{}/{}.json",
                ad.base_url,
                urlencoding::encode(media_type),
                urlencoding::encode(id)
            );
            if let Ok(resp) = self.http.get(&url).timeout(Duration::from_secs(14)).send().await {
                if let Ok(json) = resp.json::<Value>().await {
                    if let Some(meta) = json.get("meta").filter(|m| m.is_object()) {
                        self.meta_cache.write().await.insert(cache_key, meta.clone());
                        return Some(meta.clone());
                    }
                }
            }
        }
        if id.starts_with("tt") {
            let url = format!(
                "{CINEMETA_BASE}/meta/{}/{}.json",
                urlencoding::encode(media_type),
                urlencoding::encode(id)
            );
            if let Ok(resp) = self.http.get(&url).timeout(Duration::from_secs(14)).send().await {
                if let Ok(json) = resp.json::<Value>().await {
                    if let Some(meta) = json.get("meta").filter(|m| m.is_object()) {
                        self.meta_cache.write().await.insert(cache_key, meta.clone());
                        return Some(meta.clone());
                    }
                }
            }
        }
        None
    }

    pub async fn fetch_all_streams(&self, media_type: &str, id: &str, prefs: &Value, preferred_quality: Option<u32>) -> Vec<Value> {
        let addons = self.addons.read().await.clone();
        let mut handles = Vec::new();
        for ad in addons.into_iter().filter(|a| a.supports("stream", media_type, id)) {
            let http = self.http.clone();
            let t = media_type.to_string();
            let i = id.to_string();
            handles.push(tokio::spawn(async move {
                let url = format!(
                    "{}/stream/{}/{}.json",
                    ad.base_url,
                    urlencoding::encode(&t),
                    urlencoding::encode(&i)
                );
                let resp = http.get(&url).timeout(Duration::from_secs(22)).send().await.ok()?;
                let json: Value = resp.json().await.ok()?;
                let list = json["streams"].as_array().cloned().unwrap_or_default();
                let mut out = Vec::new();
                for st in list {
                    let direct_url = st["url"].as_str().map(|s| s.to_string());
                    let info_hash = st["infoHash"].as_str().map(|s| s.to_string());
                    if direct_url.is_none() && info_hash.is_none() {
                        continue;
                    }
                    let name = st["name"].as_str().unwrap_or(&ad.name).to_string();
                    let desc = st["title"]
                        .as_str()
                        .or_else(|| st["description"].as_str())
                        .unwrap_or("")
                        .to_string();
                    let label = if desc.is_empty() {
                        name.clone()
                    } else {
                        format!("{name} · {}", desc.replace('\n', " "))
                    };
                    if is_error_placeholder(&label, direct_url.as_deref()) {
                        continue;
                    }
                    let filename = st["behaviorHints"]["filename"].as_str().unwrap_or("");
                    let binge_group = st["behaviorHints"]["bingeGroup"]
                        .as_str()
                        .map(|s| s.trim().to_string())
                        .filter(|s| !s.is_empty());
                    let full_hint = format!("{label} {filename}");
                    let quality = parse_quality(&full_hint);
                    let badges = parse_stream_badges(&full_hint);
                    let headers = st["behaviorHints"]["proxyHeaders"]["request"]
                        .as_object()
                        .cloned()
                        .unwrap_or_default();
                    let subtitles = st["subtitles"].as_array().cloned().unwrap_or_default();
                    let is_torrent_only = direct_url.is_none() && info_hash.is_some();
                    out.push(json!({
                        "addonName": ad.name,
                        "name": name,
                        "description": desc,
                        "label": label,
                        "url": direct_url,
                        "infoHash": info_hash,
                        "bingeGroup": binge_group,
                        "isTorrentOnly": is_torrent_only,
                        "quality": quality,
                        "badges": badges,
                        "headers": headers,
                        "subtitles": subtitles
                    }));
                }
                Some(out)
            }));
        }
        let mut flat = Vec::new();
        for h in handles {
            if let Ok(Some(group)) = h.await {
                flat.extend(group);
            }
        }
        sort_streams_smart(&mut flat, prefs, preferred_quality);
        flat
    }

    pub async fn fetch_all_subtitles(&self, media_type: &str, id: &str) -> Vec<Value> {
        let addons = self.addons.read().await.clone();
        let mut handles = Vec::new();
        for ad in addons.into_iter().filter(|a| a.supports("subtitles", media_type, id)) {
            let http = self.http.clone();
            let t = media_type.to_string();
            let i = id.to_string();
            handles.push(tokio::spawn(async move {
                let url = format!(
                    "{}/subtitles/{}/{}.json",
                    ad.base_url,
                    urlencoding::encode(&t),
                    urlencoding::encode(&i)
                );
                let resp = http.get(&url).timeout(Duration::from_secs(14)).send().await.ok()?;
                let json: Value = resp.json().await.ok()?;
                Some(json["subtitles"].as_array().cloned().unwrap_or_default())
            }));
        }
        let mut flat = Vec::new();
        for h in handles {
            if let Ok(Some(subs)) = h.await {
                for s in subs {
                    if s["url"].as_str().map(|u| !u.is_empty()).unwrap_or(false) {
                        flat.push(s);
                    }
                }
            }
        }
        flat
    }
}

fn extract_api_error(json: &Value) -> Option<String> {
    let err = json.get("error")?;
    if err.is_null() {
        return None;
    }
    let code = err["code"].as_i64().unwrap_or(0);
    let msg = err["message"].as_str().unwrap_or("").trim();
    Some(match code {
        1 => "Session Stremio expirée — reconnectez-vous.".to_string(),
        2 => "Compte Stremio introuvable (vérifiez l'adresse e-mail).".to_string(),
        3 => "Mot de passe Stremio incorrect.".to_string(),
        _ if !msg.is_empty() => msg.to_string(),
        _ => format!("Erreur API Stremio (code {code})"),
    })
}

pub fn parse_manifest(manifest_url: &str, json: &Value) -> LoadedAddon {
    let default_types: Vec<String> = json["types"]
        .as_array()
        .map(|a| a.iter().filter_map(|v| v.as_str().map(|s| s.to_string())).collect())
        .unwrap_or_default();
    let default_prefixes: Vec<String> = json["idPrefixes"]
        .as_array()
        .map(|a| a.iter().filter_map(|v| v.as_str().map(|s| s.to_string())).collect())
        .unwrap_or_default();

    let mut resources = Vec::new();
    if let Some(arr) = json["resources"].as_array() {
        for r in arr {
            if let Some(name) = r.as_str() {
                resources.push(StremioResource {
                    name: name.to_string(),
                    types: default_types.clone(),
                    id_prefixes: default_prefixes.clone(),
                });
            } else if let Some(name) = r["name"].as_str() {
                let types = r["types"]
                    .as_array()
                    .map(|a| a.iter().filter_map(|v| v.as_str().map(|s| s.to_string())).collect())
                    .unwrap_or_else(|| default_types.clone());
                let prefixes = r["idPrefixes"]
                    .as_array()
                    .map(|a| a.iter().filter_map(|v| v.as_str().map(|s| s.to_string())).collect())
                    .unwrap_or_else(|| default_prefixes.clone());
                resources.push(StremioResource {
                    name: name.to_string(),
                    types,
                    id_prefixes: prefixes,
                });
            }
        }
    }

    let mut catalogs = Vec::new();
    if let Some(arr) = json["catalogs"].as_array() {
        for c in arr {
            let media_type = match c["type"].as_str() {
                Some(s) if !s.is_empty() => s.to_string(),
                _ => continue,
            };
            let id = match c["id"].as_str() {
                Some(s) if !s.is_empty() => s.to_string(),
                _ => continue,
            };
            let extras = c["extra"].as_array().cloned().unwrap_or_default();
            let extra_supported: Vec<&str> = c["extraSupported"]
                .as_array()
                .map(|a| a.iter().filter_map(|v| v.as_str()).collect())
                .unwrap_or_default();
            let extra_required: Vec<&str> = c["extraRequired"]
                .as_array()
                .map(|a| a.iter().filter_map(|v| v.as_str()).collect())
                .unwrap_or_default();

            let mut searchable = extra_supported.contains(&"search");
            let mut search_req = extra_required.contains(&"search");
            let mut req_non_search = Vec::new();
            for ex in &extras {
                let ex_name = ex["name"].as_str().unwrap_or("");
                let is_req = ex["isRequired"].as_bool().unwrap_or(false);
                if ex_name == "search" {
                    searchable = true;
                    if is_req {
                        search_req = true;
                    }
                } else if is_req {
                    req_non_search.push(ex);
                }
            }
            let mut unresolvable = search_req || extra_required.iter().any(|x| *x != "genre" && *x != "skip");
            let mut default_extra = None;
            if !unresolvable && !req_non_search.is_empty() {
                let mut parts = Vec::new();
                for ex in req_non_search {
                    let ex_name = ex["name"].as_str().unwrap_or("");
                    let first_opt = ex["options"].as_array().and_then(|o| o.first()).and_then(|v| v.as_str());
                    if !ex_name.is_empty() {
                        if let Some(opt) = first_opt.filter(|s| !s.is_empty()) {
                            parts.push(format!("{}={}", urlencoding::encode(ex_name), urlencoding::encode(opt)));
                            continue;
                        }
                    }
                    unresolvable = true;
                    break;
                }
                if !unresolvable && !parts.is_empty() {
                    default_extra = Some(parts.join("&"));
                }
            }
            let name = c["name"]
                .as_str()
                .filter(|s| !s.trim().is_empty())
                .map(|s| s.to_string())
                .unwrap_or_else(|| format!("{media_type} · {id}"));
            catalogs.push(StremioCatalog {
                media_type,
                id,
                name,
                searchable,
                requires_extra: unresolvable,
                default_extra,
            });
        }
    }

    let base_url = manifest_url
        .trim_end_matches("/manifest.json")
        .trim_end_matches('/')
        .to_string();
    let id = json["id"].as_str().unwrap_or(manifest_url).to_string();
    let name = json["name"].as_str().unwrap_or(&id).to_string();

    LoadedAddon {
        manifest_url: manifest_url.to_string(),
        base_url,
        key: manifest_url.to_lowercase(),
        id,
        name,
        description: json["description"].as_str().unwrap_or("").to_string(),
        types: default_types,
        resources,
        catalogs,
    }
}

fn map_meta_item(meta: &Value, addon: &LoadedAddon, fallback_type: &str) -> Option<Value> {
    let id = meta["id"].as_str().filter(|s| !s.is_empty())?;
    let name = meta["name"].as_str().filter(|s| !s.is_empty())?;
    let media_type = meta["type"].as_str().unwrap_or(fallback_type);
    let year: Option<i32> = meta["releaseInfo"]
        .as_str()
        .or_else(|| meta["year"].as_str())
        .and_then(|s| s.chars().take(4).collect::<String>().parse::<i32>().ok())
        .or_else(|| meta["year"].as_i64().map(|y| y as i32));
    let rating: Option<f64> = meta["imdbRating"]
        .as_str()
        .and_then(|s| s.parse::<f64>().ok())
        .or_else(|| meta["imdbRating"].as_f64());
    let genres: Vec<String> = meta["genres"]
        .as_array()
        .map(|a| a.iter().filter_map(|v| v.as_str().map(|s| s.to_string())).collect())
        .unwrap_or_default();
    let poster = meta["poster"].as_str();
    let backdrop = meta["background"].as_str().or(poster);
    Some(json!({
        "id": id,
        "type": media_type,
        "name": name,
        "posterUrl": poster,
        "backdropUrl": backdrop,
        "logo": meta["logo"].as_str(),
        "description": meta["description"].as_str().unwrap_or(""),
        "rating": rating,
        "year": year,
        "genres": genres,
        "apiName": addon.name,
        "addonKey": addon.key,
        "url": format!("stremio://{}/{}/{}", urlencoding::encode(&addon.key), urlencoding::encode(media_type), urlencoding::encode(id))
    }))
}

pub fn is_error_placeholder(label: &str, url: Option<&str>) -> bool {
    if let Some(u) = url {
        let low = u.to_lowercase();
        if low.contains("error.mp4") || low.contains("/static/videos/error") {
            return true;
        }
    }
    RE_ERROR_TEXT.is_match(label)
}

pub fn parse_quality(text: &str) -> u32 {
    if RE_4K.is_match(text) {
        2160
    } else if RE_1080.is_match(text) {
        1080
    } else if RE_720.is_match(text) {
        720
    } else if RE_480.is_match(text) {
        480
    } else {
        0
    }
}

pub fn parse_stream_badges(text: &str) -> Vec<Value> {
    let mut badges = Vec::new();
    match parse_quality(text) {
        2160 => badges.push(json!({"label": "4K", "cls": "badge-4k"})),
        1080 => badges.push(json!({"label": "1080p", "cls": "badge-hd"})),
        720 => badges.push(json!({"label": "720p", "cls": "badge-hd"})),
        _ => {}
    }
    if RE_HDR.is_match(text) {
        badges.push(json!({"label": "HDR", "cls": "badge-hdr"}));
    }
    if RE_MULTI.is_match(text) {
        badges.push(json!({"label": "MULTI", "cls": "badge-lang"}));
    } else if RE_VF.is_match(text) {
        badges.push(json!({"label": "VF", "cls": "badge-lang"}));
    } else if RE_VOSTFR.is_match(text) {
        badges.push(json!({"label": "VOSTFR", "cls": "badge-lang"}));
    }
    if let Some(cap) = RE_SIZE.captures(text) {
        badges.push(json!({"label": format!("{} {}", &cap[1], &cap[2]), "cls": "badge-size"}));
    }
    badges
}

pub fn score_stream(stream: &Value, prefs: &Value, preferred_quality: Option<u32>) -> i32 {
    if stream["isTorrentOnly"].as_bool().unwrap_or(false) {
        return -1000;
    }
    let label = stream["label"].as_str().unwrap_or("");
    let mut score: i32 = 0;
    if stream["isLocalServer"].as_bool().unwrap_or(false) && prefs["preferLocalServers"].as_bool().unwrap_or(true) {
        score += 120;
    }
    let q = stream["quality"].as_u64().unwrap_or(0) as u32;
    if let Some(pref_q) = preferred_quality {
        if q == pref_q {
            score += 60;
        }
    }
    score += match q {
        2160 => 50,
        1440 => 40,
        1080 => 35,
        720 => 20,
        _ => 5,
    };
    if RE_VF.is_match(label) || RE_MULTI.is_match(label) {
        score += 30;
    } else if RE_VOSTFR.is_match(label) {
        score += 15;
    }
    if RE_HDR.is_match(label) {
        score += 10;
    }
    if prefs["excludeCamTs"].as_bool().unwrap_or(true) && RE_CAM.is_match(label) {
        score -= 150;
    }
    let max_gb = prefs["maxFileSizeGb"].as_f64().unwrap_or(0.0);
    if max_gb > 0.0 {
        if let Some(cap) = RE_SIZE.captures(label) {
            let num: f64 = cap[1].replace(',', ".").parse().unwrap_or(0.0);
            let unit = cap[2].to_lowercase();
            let gb = if unit.starts_with('m') { num / 1024.0 } else { num };
            if gb > max_gb {
                score -= 90;
            }
        }
    }
    score
}

pub fn sort_streams_smart(streams: &mut [Value], prefs: &Value, preferred_quality: Option<u32>) {
    streams.sort_by(|a, b| {
        score_stream(b, prefs, preferred_quality).cmp(&score_stream(a, prefs, preferred_quality))
    });
}

/// Picks the best playable stream index, prioritizing a matching Stremio `bingeGroup`
/// when `prefer_binge_group` is enabled for seamless multi-episode playback.
pub fn select_stream_with_binge_group(
    streams: &[Value],
    preferred_binge_group: Option<&str>,
    prefer_binge_group: bool,
) -> Option<usize> {
    if prefer_binge_group {
        if let Some(bg) = preferred_binge_group.map(|s| s.trim()).filter(|s| !s.is_empty()) {
            if let Some(idx) = streams.iter().position(|s| {
                s["url"].as_str().map(|u| !u.is_empty()).unwrap_or(false)
                    && s["bingeGroup"]
                        .as_str()
                        .map(|g| g.eq_ignore_ascii_case(bg))
                        .unwrap_or(false)
            }) {
                return Some(idx);
            }
        }
    }
    streams
        .iter()
        .position(|s| s["url"].as_str().map(|u| !u.is_empty()).unwrap_or(false))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn unified_provider_display_name_and_catalog_dedup() {
        assert_eq!(StremioEngine::display_name_for(None), "Compte Stremio");
        let acc = StremioAccount {
            email: "nico@example.com".into(),
            auth_key: "key123".into(),
            user_id: "u1".into(),
            last_sync_at: 0,
            extra: HashMap::new(),
        };
        assert_eq!(StremioEngine::display_name_for(Some(&acc)), "Compte Stremio (nico)");

        let m1 = json!({
            "id": "community.fs",
            "name": "French Stream",
            "catalogs": [
                {"type": "movie", "id": "c1", "name": "Derniers Films"},
                {"type": "movie", "id": "c2", "name": "Action"},
                {"type": "movie", "id": "s", "name": "Search", "extra": [{"name": "search", "isRequired": true}]}
            ]
        });
        let m2 = json!({
            "id": "community.fs",
            "name": "French Stream",
            "catalogs": [
                {"type": "movie", "id": "c2", "name": "Action"},
                {"type": "series", "id": "c3", "name": "Séries Netflix"},
                {"type": "movie", "id": "c4", "name": "Par genre", "extra": [{"name": "genre", "isRequired": true, "options": ["Action", "Drame"]}]}
            ]
        });
        let a1 = parse_manifest("https://ex/1/manifest.json", &m1);
        let a2 = parse_manifest("https://ex/2/manifest.json", &m2);
        let cats = StremioEngine::collect_home_catalogs(&[a1, a2]);
        assert_eq!(cats.len(), 4);
        assert!(cats.iter().any(|(_, c, _)| c.id == "c4" && c.default_extra.as_deref() == Some("genre=Action")));
    }

    #[test]
    fn filters_error_placeholders_and_scores_4k_vf() {
        assert!(is_error_placeholder("DemoAddon · Aucun résultat", Some("https://x/error.mp4")));
        assert!(!is_error_placeholder("Real 2160p VF", Some("https://x/movie.mkv")));
        assert_eq!(parse_quality("Movie 2160p HDR10 VFF 8.5 Go"), 2160);
    }

    #[test]
    fn selects_matching_binge_group_when_preferred() {
        let streams = vec![
            json!({"label": "4K HDR", "url": "https://ex/1.mkv", "bingeGroup": "group-a"}),
            json!({"label": "1080p MULTI", "url": "https://ex/2.mkv", "bingeGroup": "comet|1080p|MULTI"}),
            json!({"label": "720p", "url": "https://ex/3.mkv", "bingeGroup": "group-c"}),
        ];
        assert_eq!(
            select_stream_with_binge_group(&streams, Some("comet|1080p|MULTI"), true),
            Some(1)
        );
        assert_eq!(
            select_stream_with_binge_group(&streams, Some("comet|1080p|MULTI"), false),
            Some(0)
        );
        assert_eq!(
            select_stream_with_binge_group(&streams, Some("missing-group"), true),
            Some(0)
        );
    }
}
