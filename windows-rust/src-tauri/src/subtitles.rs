use reqwest::Client;
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::{HashMap, HashSet};
use std::fs;
use std::path::PathBuf;
use std::time::Duration;

use crate::storage::app_data_dir;

const OPENSUBTITLES_BASE: &str = "https://opensubtitles-v3.strem.io";
const WYZIE_BASE: &str = "https://sub.wyzie.ru";
const SUBDL_BASE: &str = "https://subdl.strem.top";

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OnlineSubtitle {
    pub url: String,
    pub lang: String,
    pub title: String,
}

pub fn infer_lang_code(raw: &str) -> &'static str {
    let clean = raw.trim().to_lowercase();
    if clean.is_empty() {
        return "und";
    }
    let map = |tok: &str| -> Option<&'static str> {
        match tok {
            "fr" | "fre" | "fra" | "french" | "français" | "francais" | "vf" | "vff" | "vfq" | "vostfr" => Some("fre"),
            "en" | "eng" | "english" | "anglais" | "vo" => Some("eng"),
            "es" | "spa" | "spanish" | "espagnol" => Some("spa"),
            "de" | "ger" | "deu" | "german" | "allemand" => Some("ger"),
            "it" | "ita" | "italian" | "italien" => Some("ita"),
            "pt" | "por" | "portuguese" | "portugais" => Some("por"),
            "nl" | "nld" | "dut" | "dutch" => Some("nld"),
            "ar" | "ara" | "arabic" | "arabe" => Some("ara"),
            "tr" | "tur" | "turkish" => Some("tur"),
            "pl" | "pol" | "polish" => Some("pol"),
            "ja" | "jpn" | "japanese" | "japonais" => Some("jpn"),
            _ => None,
        }
    };
    if let Some(code) = map(&clean) {
        return code;
    }
    for tok in clean.split(|c: char| !c.is_alphabetic()) {
        if !tok.is_empty() {
            if let Some(code) = map(tok) {
                return code;
            }
        }
    }
    "und"
}

pub fn display_language(code: &str) -> String {
    match infer_lang_code(code) {
        "fre" => "Français".to_string(),
        "eng" => "Anglais".to_string(),
        "spa" => "Espagnol".to_string(),
        "ger" => "Allemand".to_string(),
        "ita" => "Italien".to_string(),
        "por" => "Portugais".to_string(),
        "ara" => "Arabe".to_string(),
        "nld" => "Néerlandais".to_string(),
        "tur" => "Turc".to_string(),
        "pol" => "Polonais".to_string(),
        "jpn" => "Japonais".to_string(),
        _ => {
            let trimmed = code.trim();
            if trimmed.is_empty() || trimmed.eq_ignore_ascii_case("und") {
                "Inconnu".to_string()
            } else {
                trimmed.to_string()
            }
        }
    }
}

fn iso2_from_iso3(iso3: &str) -> Option<&'static str> {
    match iso3 {
        "fre" => Some("fr"),
        "eng" => Some("en"),
        "spa" => Some("es"),
        "ger" => Some("de"),
        "ita" => Some("it"),
        "por" => Some("pt"),
        "ara" => Some("ar"),
        "nld" => Some("nl"),
        "tur" => Some("tr"),
        "pol" => Some("pl"),
        "jpn" => Some("ja"),
        _ => None,
    }
}

pub fn wanted_languages(setting: &str, include_english_fallback: bool) -> Vec<String> {
    let mut out = Vec::new();
    for raw in setting.split([',', ';', ' ']) {
        let trimmed = raw.trim().to_lowercase();
        if trimmed.is_empty() {
            continue;
        }
        let code = infer_lang_code(&trimmed);
        let val = if code != "und" {
            code.to_string()
        } else if trimmed.len() == 3 && trimmed.chars().all(|c| c.is_ascii_alphabetic()) {
            trimmed
        } else {
            continue;
        };
        if !out.contains(&val) {
            out.push(val);
        }
    }
    if out.is_empty() {
        out.push("fre".to_string());
        out.push("eng".to_string());
    }
    if include_english_fallback && !out.iter().any(|l| l == "eng") {
        out.push("eng".to_string());
    }
    out
}

/// Searches OpenSubtitles v3, Wyzie Subs and SubDL (zero-config, matching OnlineSubtitles.kt).
pub async fn find_online_subtitles(
    http: &Client,
    imdb_id: &str,
    media_type: &str,
    season: Option<i32>,
    episode: Option<i32>,
    lang_setting: &str,
) -> Vec<OnlineSubtitle> {
    let imdb = imdb_id.trim();
    if !imdb.starts_with("tt") {
        return Vec::new();
    }
    let cin_type = if media_type == "series" || media_type == "anime" || season.is_some() {
        "series"
    } else {
        "movie"
    };
    let id = if cin_type == "series" {
        format!("{imdb}:{}:{}", season.unwrap_or(1), episode.unwrap_or(1))
    } else {
        imdb.to_string()
    };
    let langs = wanted_languages(lang_setting, true);
    let mut results = Vec::new();
    let mut seen_urls = HashSet::new();

    // 1. OpenSubtitles v3
    let os_url = format!("{OPENSUBTITLES_BASE}/subtitles/{cin_type}/{id}.json");
    if let Ok(resp) = http.get(&os_url).timeout(Duration::from_secs(12)).send().await {
        if let Ok(json) = resp.json::<Value>().await {
            let subs = json["subtitles"].as_array().cloned().unwrap_or_default();
            for (li, lang) in langs.iter().enumerate() {
                let limit = if li == 0 { 5 } else { 3 };
                let mut count = 0usize;
                for sub in &subs {
                    let sl = infer_lang_code(sub["lang"].as_str().unwrap_or(""));
                    if sl != lang.as_str() {
                        continue;
                    }
                    let u = sub["url"].as_str().unwrap_or("");
                    if u.starts_with("http") && seen_urls.insert(u.to_string()) {
                        count += 1;
                        results.push(OnlineSubtitle {
                            url: u.to_string(),
                            lang: lang.clone(),
                            title: format!("OpenSubtitles · {} {count}", display_language(lang)),
                        });
                        if count >= limit {
                            break;
                        }
                    }
                }
            }
        }
    }

    // 2. Wyzie Subs + 3. SubDL in parallel
    let subdl_url = format!("{SUBDL_BASE}/subtitles/{cin_type}/{id}.json");
    let subdl_fut = async {
        http.get(&subdl_url)
            .timeout(Duration::from_secs(8))
            .send()
            .await
            .ok()?
            .json::<Value>()
            .await
            .ok()
    };

    let wyzie_langs: Vec<(String, &'static str)> = langs
        .iter()
        .take(2)
        .filter_map(|l| iso2_from_iso3(l).map(|i2| (l.clone(), i2)))
        .collect();
    let wyzie_fut = async {
        let mut out = Vec::new();
        for (lang, iso2) in wyzie_langs {
            let mut q = format!("{WYZIE_BASE}/search?id={imdb}&language={iso2}");
            if cin_type == "series" {
                q.push_str(&format!("&season={}&episode={}", season.unwrap_or(1), episode.unwrap_or(1)));
            }
            if let Ok(r) = http.get(&q).timeout(Duration::from_secs(8)).send().await {
                if let Ok(Value::Array(arr)) = r.json::<Value>().await {
                    for (idx, item) in arr.into_iter().take(3).enumerate() {
                        if let Some(u) = item["url"].as_str().filter(|s| s.starts_with("http")) {
                            out.push(OnlineSubtitle {
                                url: u.to_string(),
                                lang: lang.clone(),
                                title: format!("Wyzie · {} {}", display_language(&lang), idx + 1),
                            });
                        }
                    }
                }
            }
        }
        out
    };

    let (subdl_res, wyzie_res) = tokio::join!(subdl_fut, wyzie_fut);
    for s in wyzie_res {
        if seen_urls.insert(s.url.clone()) {
            results.push(s);
        }
    }
    if let Some(sj) = subdl_res {
        let subs = sj["subtitles"].as_array().cloned().unwrap_or_default();
        for lang in langs.iter().take(2) {
            let mut count = 0usize;
            for sub in &subs {
                let sl = infer_lang_code(sub["lang"].as_str().unwrap_or(""));
                if sl != lang.as_str() {
                    continue;
                }
                let u = sub["url"].as_str().unwrap_or("");
                if u.starts_with("http") && seen_urls.insert(u.to_string()) {
                    count += 1;
                    results.push(OnlineSubtitle {
                        url: u.to_string(),
                        lang: lang.clone(),
                        title: format!("SubDL · {} {count}", display_language(lang)),
                    });
                    if count >= 2 {
                        break;
                    }
                }
            }
        }
    }

    results
}

/// Downloads a remote subtitle file into `%APPDATA%/MonCloudi/cache/subtitles` so mpv switches
/// instantaneously without leaking video-host Referer/Origin headers to subtitle CDNs.
pub async fn cache_subtitle_file(http: &Client, url: &str) -> String {
    if !url.starts_with("http://") && !url.starts_with("https://") {
        return url.to_string();
    }
    let dir = app_data_dir().join("cache").join("subtitles");
    let _ = fs::create_dir_all(&dir);

    let ext = extract_sub_ext(url);
    let hash = stable_fnv64(url);
    let path = dir.join(format!("{hash:016x}.{ext}"));
    if path.is_file() && fs::metadata(&path).map(|m| m.len() > 16).unwrap_or(false) {
        return path.to_string_lossy().to_string();
    }

    let Ok(resp) = http.get(url).timeout(Duration::from_secs(12)).send().await else {
        return url.to_string();
    };
    if !resp.status().is_success() {
        return url.to_string();
    }
    let Ok(bytes) = resp.bytes().await else {
        return url.to_string();
    };
    if bytes.len() < 10 {
        return url.to_string();
    }
    let head = String::from_utf8_lossy(&bytes[..bytes.len().min(32)]);
    let final_path = if head.contains("WEBVTT") && ext != "vtt" {
        dir.join(format!("{hash:016x}.vtt"))
    } else {
        path
    };
    if fs::write(&final_path, &bytes).is_ok() {
        prune_sub_cache(&dir);
        return final_path.to_string_lossy().to_string();
    }
    url.to_string()
}

fn extract_sub_ext(url: &str) -> &'static str {
    let base = url.split(['?', '#']).next().unwrap_or(url).to_lowercase();
    for e in ["srt", "vtt", "ass", "ssa", "sub"] {
        if base.ends_with(&format!(".{e}")) {
            return e;
        }
    }
    "srt"
}

fn stable_fnv64(s: &str) -> u64 {
    let mut h: u64 = 0xcbf29ce484222325;
    for b in s.as_bytes() {
        h ^= *b as u64;
        h = h.wrapping_mul(0x100000001b3);
    }
    h
}

fn prune_sub_cache(dir: &PathBuf) {
    if let Ok(rd) = fs::read_dir(dir) {
        let mut entries: Vec<(PathBuf, std::time::SystemTime)> = rd
            .flatten()
            .filter_map(|e| {
                let p = e.path();
                let m = e.metadata().ok()?.modified().ok()?;
                Some((p, m))
            })
            .collect();
        if entries.len() > 120 {
            entries.sort_by_key(|(_, m)| *m);
            for (p, _) in entries.into_iter().take(40) {
                let _ = fs::remove_file(p);
            }
        }
    }
}

/// Native Windows file picker for `.srt`, `.vtt`, `.ass`, `.ssa`, `.sub` subtitle files.
#[cfg(windows)]
pub fn pick_local_subtitle_file() -> Option<String> {
    use std::ffi::OsString;
    use std::os::windows::ffi::OsStringExt;
    use windows_sys::Win32::UI::Controls::Dialogs::{
        GetOpenFileNameW, OFN_FILEMUSTEXIST, OFN_NOCHANGEDIR, OFN_PATHMUSTEXIST, OPENFILENAMEW,
    };

    let filter: Vec<u16> = "Sous-titres (*.srt, *.vtt, *.ass, *.ssa, *.sub)\0*.srt;*.vtt;*.ass;*.ssa;*.sub\0Tous les fichiers (*.*)\0*.*\0\0"
        .encode_utf16()
        .collect();
    let title: Vec<u16> = "Charger un fichier de sous-titres\0".encode_utf16().collect();
    let mut buf = vec![0u16; 1024];

    let mut ofn: OPENFILENAMEW = unsafe { std::mem::zeroed() };
    ofn.lStructSize = std::mem::size_of::<OPENFILENAMEW>() as u32;
    ofn.lpstrFilter = filter.as_ptr();
    ofn.lpstrFile = buf.as_mut_ptr();
    ofn.nMaxFile = buf.len() as u32;
    ofn.lpstrTitle = title.as_ptr();
    ofn.Flags = OFN_FILEMUSTEXIST | OFN_PATHMUSTEXIST | OFN_NOCHANGEDIR;

    let ok = unsafe { GetOpenFileNameW(&mut ofn) };
    if ok == 0 {
        return None;
    }
    let len = buf.iter().position(|&c| c == 0).unwrap_or(buf.len());
    let path = OsString::from_wide(&buf[..len]).to_string_lossy().to_string();
    if path.is_empty() { None } else { Some(path) }
}

#[cfg(not(windows))]
pub fn pick_local_subtitle_file() -> Option<String> {
    None
}

/// Converts a color stored either as Kotlin ARGB integer (`0xFFFFFFFF` / `4294967295`)
/// or CSS hex (`#FFFFFF` / `#FFFFFFFF`) into mpv's `#AARRGGBB` format.
pub fn to_mpv_argb(val: &Value, default_hex: &str) -> String {
    if let Some(n) = val.as_u64() {
        let argb = if n <= 0xFFFFFF { 0xFF000000 | n } else { n & 0xFFFFFFFF };
        return format!("#{argb:08X}");
    }
    if let Some(n) = val.as_i64() {
        let u = (n as u64) & 0xFFFFFFFF;
        let argb = if u <= 0xFFFFFF { 0xFF000000 | u } else { u };
        return format!("#{argb:08X}");
    }
    if let Some(s) = val.as_str() {
        let clean = s.trim().trim_start_matches('#');
        if clean.len() == 6 {
            return format!("#FF{}", clean.to_uppercase());
        }
        if clean.len() == 8 {
            return format!("#{}", clean.to_uppercase());
        }
    }
    default_hex.to_string()
}

pub fn format_track_label(id: i64, title: Option<&str>, lang: Option<&str>, channels: Option<i64>, external: bool, forced: bool) -> String {
    let clean_title = title.map(|t| t.trim()).filter(|t| !t.is_empty() && !t.starts_with("http"));
    let lang_label = lang
        .map(|l| l.trim())
        .filter(|l| !l.is_empty() && !l.eq_ignore_ascii_case("und"))
        .map(display_language);

    let base = match (clean_title, lang_label) {
        (Some(t), Some(l)) if !t.to_lowercase().contains(&l.to_lowercase()) => format!("{t} ({l})"),
        (Some(t), _) => t.to_string(),
        (None, Some(l)) => l,
        (None, None) => format!("Piste {id}"),
    };
    let mut tags = Vec::new();
    if forced {
        tags.push("forcé".to_string());
    }
    if let Some(ch) = channels {
        if ch > 2 {
            tags.push(if ch == 6 { "5.1".to_string() } else { format!("{ch}ch") });
        }
    }
    if external {
        tags.push("externe".to_string());
    }
    if tags.is_empty() {
        base
    } else {
        format!("{base} · {}", tags.join(", "))
    }
}

#[allow(dead_code)]
pub fn cache_dir_map() -> HashMap<String, String> {
    HashMap::new()
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn converts_kotlin_argb_and_css_hex_for_mpv() {
        assert_eq!(to_mpv_argb(&json!(4294967295u64), "#FFFFFFFF"), "#FFFFFFFF");
        assert_eq!(to_mpv_argb(&json!("#FFEB3B"), "#FFFFFFFF"), "#FFFFEB3B");
        assert_eq!(display_language("fre"), "Français");
        assert_eq!(infer_lang_code("VFF"), "fre");
    }
}
