use reqwest::Client;
use serde_json::{json, Value};
use std::fs;
use std::path::PathBuf;
use std::time::Duration;

use crate::storage::app_data_dir;

pub const NIGHT_AUDIO_FILTER: &str = "lavfi=[dynaudnorm=f=150:g=15:p=0.9]";

const CAS_GLSL: &str = r#"//!HOOK MAIN
//!BIND HOOKED
//!DESC MonCloudi Contrast Adaptive Sharpening (CAS)

vec4 hook() {
    vec2 pt = HOOKED_pt;
    vec3 c = HOOKED_tex(HOOKED_pos).rgb;
    vec3 n = HOOKED_tex(HOOKED_pos + vec2(0.0, -pt.y)).rgb;
    vec3 s = HOOKED_tex(HOOKED_pos + vec2(0.0, pt.y)).rgb;
    vec3 w = HOOKED_tex(HOOKED_pos + vec2(-pt.x, 0.0)).rgb;
    vec3 e = HOOKED_tex(HOOKED_pos + vec2(pt.x, 0.0)).rgb;
    vec3 mn = min(c, min(min(n, s), min(w, e)));
    vec3 mx = max(c, max(max(n, s), max(w, e)));
    vec3 amp = clamp(min(mn, 1.0 - mx) / max(mx, vec3(1e-4)), 0.0, 1.0);
    vec3 weight = -0.14 * sqrt(amp);
    vec3 outRgb = (c + (n + s + w + e) * weight) / (1.0 + 4.0 * weight);
    return vec4(clamp(outRgb, 0.0, 1.0), 1.0);
}
"#;

const ANIME4K_FAST_GLSL: &str = r#"//!HOOK MAIN
//!BIND HOOKED
//!DESC MonCloudi Anime4K Fast Line Restore & Upscale

float luma(vec3 rgb) {
    return dot(rgb, vec3(0.299, 0.587, 0.114));
}

vec4 hook() {
    vec2 pt = HOOKED_pt;
    vec3 c = HOOKED_tex(HOOKED_pos).rgb;
    vec3 tl = HOOKED_tex(HOOKED_pos + vec2(-pt.x, -pt.y)).rgb;
    vec3 t  = HOOKED_tex(HOOKED_pos + vec2(0.0, -pt.y)).rgb;
    vec3 tr = HOOKED_tex(HOOKED_pos + vec2(pt.x, -pt.y)).rgb;
    vec3 l  = HOOKED_tex(HOOKED_pos + vec2(-pt.x, 0.0)).rgb;
    vec3 r  = HOOKED_tex(HOOKED_pos + vec2(pt.x, 0.0)).rgb;
    vec3 bl = HOOKED_tex(HOOKED_pos + vec2(-pt.x, pt.y)).rgb;
    vec3 b  = HOOKED_tex(HOOKED_pos + vec2(0.0, pt.y)).rgb;
    vec3 br = HOOKED_tex(HOOKED_pos + vec2(pt.x, pt.y)).rgb;

    float gx = -luma(tl) - 2.0 * luma(l) - luma(bl) + luma(tr) + 2.0 * luma(r) + luma(br);
    float gy = -luma(tl) - 2.0 * luma(t) - luma(tr) + luma(bl) + 2.0 * luma(b) + luma(br);
    float grad = clamp(sqrt(gx * gx + gy * gy), 0.0, 1.0);

    vec3 avg = (t + b + l + r) * 0.25;
    vec3 darkened = mix(c, min(c, avg), grad * 0.35);
    vec3 sharpened = darkened + (darkened - avg) * (0.28 + grad * 0.32);
    return vec4(clamp(sharpened, 0.0, 1.0), 1.0);
}
"#;

pub fn shader_cli_value(preset_id: &str) -> Option<String> {
    if preset_id.is_empty() || preset_id == "none" {
        return None;
    }
    let dir = app_data_dir().join("cache").join("shaders");
    let _ = fs::create_dir_all(&dir);
    let ensure = |name: &str, content: &str| -> PathBuf {
        let p = dir.join(name);
        if !p.is_file() || fs::metadata(&p).map(|m| m.len() == 0).unwrap_or(true) {
            let _ = fs::write(&p, content);
        }
        p
    };
    let files: Vec<PathBuf> = match preset_id {
        "cas-sharp" => vec![ensure("moncloudi-cas.glsl", CAS_GLSL)],
        "anime4k-fast" => vec![ensure("moncloudi-anime4k-fast.glsl", ANIME4K_FAST_GLSL)],
        "anime4k-hq" => vec![
            ensure("moncloudi-anime4k-fast.glsl", ANIME4K_FAST_GLSL),
            ensure("moncloudi-cas.glsl", CAS_GLSL),
        ],
        _ => return None,
    };
    let sep = if cfg!(windows) { ";" } else { ":" };
    Some(
        files
            .into_iter()
            .map(|p| p.to_string_lossy().to_string())
            .collect::<Vec<_>>()
            .join(sep),
    )
}

/// Queries AniList + AniSkip for anime opening / ending / recap skip segments.
pub async fn fetch_aniskip_segments(http: &Client, title: &str, season: Option<i32>, episode: Option<i32>) -> Vec<Value> {
    let ep = match episode {
        Some(e) if e > 0 => e,
        _ => return Vec::new(),
    };
    let search_q = if let Some(s) = season.filter(|&s| s > 1) {
        format!("{title} season {s}")
    } else {
        title.to_string()
    };
    let gql = json!({
        "query": "query($s: String) { Page(perPage: 5) { media(search: $s, type: ANIME) { idMal title { romaji english } } } }",
        "variables": { "s": search_q }
    });
    let Ok(r) = http
        .post("https://graphql.anilist.co")
        .json(&gql)
        .timeout(Duration::from_secs(7))
        .send()
        .await
    else {
        return Vec::new();
    };
    let Ok(j) = r.json::<Value>().await else {
        return Vec::new();
    };
    let mal_id = j["data"]["Page"]["media"]
        .as_array()
        .and_then(|arr| arr.iter().find_map(|m| m["idMal"].as_i64().filter(|&id| id > 0)));
    let Some(mid) = mal_id else {
        return Vec::new();
    };

    let url = format!(
        "https://api.aniskip.com/v2/skip-times/{mid}/{ep}?episodeLength=0&types%5B%5D=op&types%5B%5D=ed&types%5B%5D=recap&types%5B%5D=mixed-op&types%5B%5D=mixed-ed"
    );
    let Ok(r2) = http.get(&url).timeout(Duration::from_secs(7)).send().await else {
        return Vec::new();
    };
    let Ok(j2) = r2.json::<Value>().await else {
        return Vec::new();
    };
    if !j2["found"].as_bool().unwrap_or(false) {
        return Vec::new();
    }
    let mut out = Vec::new();
    if let Some(arr) = j2["results"].as_array() {
        for item in arr {
            let kind = match item["skipType"].as_str().unwrap_or("") {
                "op" | "mixed-op" => "op",
                "ed" | "mixed-ed" => "ed",
                "recap" => "recap",
                _ => continue,
            };
            let start = item["interval"]["startTime"].as_f64().unwrap_or(-1.0);
            let stop = item["interval"]["endTime"].as_f64().unwrap_or(-1.0);
            if start >= 0.0 && stop > start {
                out.push(json!({ "kind": kind, "start": start, "stop": stop }));
            }
        }
    }
    out
}
