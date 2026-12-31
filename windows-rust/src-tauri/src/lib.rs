#![recursion_limit = "256"]

pub mod companion;
pub mod cs3_bridge;
pub mod enrichment;
pub mod iptv;
pub mod media_servers;
pub mod mpv_player;
pub mod shaders;
pub mod storage;
pub mod stremio;
pub mod subtitles;

use reqwest::Client;
use serde_json::{json, Value};
use std::collections::HashMap;
use std::sync::Arc;
use std::time::{Duration, SystemTime, UNIX_EPOCH};
use tauri::{AppHandle, Manager, State, WebviewWindow};

use crate::cs3_bridge::Cs3Bridge;
use crate::enrichment::EnrichmentEngine;
use crate::iptv::IptvEngine;
use crate::media_servers::MediaServerEngine;
use crate::mpv_player::{MpvController, MpvLaunchRequest};
use crate::storage::{IptvAccount, MediaServerAccount, Storage, StremioAccount, StremioAddonEntry};
use crate::stremio::{StremioCatalog, StremioEngine};

pub struct AppState {
    pub storage: Arc<Storage>,
    pub stremio: Arc<StremioEngine>,
    pub enrichment: Arc<EnrichmentEngine>,
    pub iptv: Arc<IptvEngine>,
    pub media_servers: Arc<MediaServerEngine>,
    pub mpv: Arc<MpvController>,
    pub cs3: Arc<Cs3Bridge>,
}

#[tauri::command]
async fn get_settings(state: State<'_, AppState>) -> Result<Value, String> {
    Ok(state.storage.get_settings().await)
}

#[tauri::command]
async fn update_settings(state: State<'_, AppState>, patch: Value) -> Result<Value, String> {
    let saved = state.storage.save_settings(patch, true).await?;
    // Live-apply subtitle style changes if mpv is active
    let _ = state.mpv.apply_subtitle_style(&saved).await;
    Ok(saved)
}

#[tauri::command]
async fn get_library(state: State<'_, AppState>, profile_id: String) -> Result<Value, String> {
    Ok(state.storage.load_library(&profile_id))
}

#[tauri::command]
async fn save_library(state: State<'_, AppState>, profile_id: String, library: Value) -> Result<(), String> {
    state.storage.save_library(&profile_id, &library)
}

#[tauri::command]
async fn export_backup(state: State<'_, AppState>) -> Result<String, String> {
    state.storage.export_backup().await
}

#[tauri::command]
async fn import_backup(state: State<'_, AppState>, raw_json: String) -> Result<Value, String> {
    state.storage.import_backup(&raw_json).await
}

#[tauri::command]
async fn get_system_stats(state: State<'_, AppState>) -> Result<Value, String> {
    let mut stats = state.storage.system_stats();
    let cs3_status = state.cs3.status().await;
    if let Some(obj) = stats.as_object_mut() {
        let mpv_path = MpvController::find_mpv_executable();
        obj.insert("mpvAvailable".into(), Value::Bool(mpv_path.is_some()));
        obj.insert(
            "mpvPath".into(),
            Value::String(mpv_path.map(|p| p.to_string_lossy().to_string()).unwrap_or_default()),
        );
        obj.insert("cs3".into(), cs3_status);
    }
    Ok(stats)
}

#[tauri::command]
async fn clear_caches(state: State<'_, AppState>) -> Result<(), String> {
    state.iptv.clear_cache().await;
    state.stremio.meta_cache.write().await.clear();
    let sub_cache = storage::app_data_dir().join("cache").join("subtitles");
    let _ = std::fs::remove_dir_all(&sub_cache);
    Ok(())
}

#[tauri::command]
async fn read_logs() -> Result<String, String> {
    let root = storage::app_data_dir();
    let mut sections = Vec::new();
    for (label, path) in [
        ("crash.log", root.join("crash.log")),
        ("logs/player.log", root.join("logs").join("player.log")),
    ] {
        if let Ok(content) = std::fs::read_to_string(&path) {
            let tail: Vec<&str> = content.lines().rev().take(200).collect::<Vec<_>>().into_iter().rev().collect();
            if !tail.is_empty() {
                sections.push(format!("=== {label} ===\n{}", tail.join("\n")));
            }
        }
    }
    if sections.is_empty() {
        Ok("Journal vide (aucune erreur enregistrée).".to_string())
    } else {
        Ok(sections.join("\n\n"))
    }
}

#[tauri::command]
async fn open_data_dir() -> Result<(), String> {
    let dir = storage::app_data_dir();
    let _ = std::fs::create_dir_all(&dir);
    #[cfg(windows)]
    {
        let _ = std::process::Command::new("explorer").arg(&dir).spawn();
    }
    Ok(())
}

#[tauri::command]
async fn stremio_sync_from_store(state: State<'_, AppState>) -> Result<Value, String> {
    let settings = state.storage.get_settings().await;
    let entries: Vec<StremioAddonEntry> = serde_json::from_value(settings["stremioAddons"].clone()).unwrap_or_default();
    let account: Option<StremioAccount> = serde_json::from_value(settings["stremioAccount"].clone()).ok();
    let loaded = state.stremio.sync_entries(&entries).await;
    let catalog_count = StremioEngine::collect_home_catalogs(&loaded).len();
    let provider_name = StremioEngine::display_name_for(account.as_ref());
    Ok(json!({
        "providerName": provider_name,
        "addonCount": loaded.len(),
        "catalogCount": catalog_count,
        "addons": loaded
    }))
}

#[tauri::command]
async fn stremio_load_home(state: State<'_, AppState>) -> Result<Vec<Value>, String> {
    Ok(state.stremio.load_home_all().await)
}

#[tauri::command]
async fn stremio_load_catalog_page(
    state: State<'_, AppState>,
    addon_key: String,
    catalog: StremioCatalog,
    skip: u32,
) -> Result<Vec<Value>, String> {
    let addons = state.stremio.addons.read().await.clone();
    let ad = addons
        .iter()
        .find(|a| a.key == addon_key || a.id == addon_key)
        .ok_or("Addon Stremio introuvable")?;
    state.stremio.fetch_catalog(ad, &catalog, None, skip).await
}

#[tauri::command]
async fn stremio_search(state: State<'_, AppState>, query: String) -> Result<Vec<Value>, String> {
    Ok(state.stremio.search_all(&query).await)
}

#[tauri::command]
async fn stremio_fetch_meta(state: State<'_, AppState>, addon_key: String, media_type: String, id: String) -> Result<Value, String> {
    Ok(state.stremio.fetch_meta(&addon_key, &media_type, &id).await.unwrap_or(Value::Null))
}

#[tauri::command]
async fn enrich_meta(state: State<'_, AppState>, meta: Value, media_type: String) -> Result<Value, String> {
    let settings = state.storage.get_settings().await;
    let tmdb_key = settings["tmdbApiKey"].as_str().unwrap_or("");
    let lang = settings["language"].as_str().unwrap_or("fr");
    Ok(state.enrichment.enrich_meta(meta, &media_type, tmdb_key, lang).await)
}

#[tauri::command]
async fn stremio_fetch_streams(state: State<'_, AppState>, media_type: String, id: String) -> Result<Value, String> {
    let settings = state.storage.get_settings().await;
    let prefs = settings.get("sourcePreferences").cloned().unwrap_or(json!({}));
    let pref_q = settings["preferredQuality"].as_u64().map(|v| v as u32);
    let (streams, subs) = tokio::join!(
        state.stremio.fetch_all_streams(&media_type, &id, &prefs, pref_q),
        state.stremio.fetch_all_subtitles(&media_type, &id)
    );
    Ok(json!({ "streams": streams, "subtitles": subs }))
}

#[tauri::command]
async fn stremio_qr_create(state: State<'_, AppState>) -> Result<Value, String> {
    state.stremio.qr_create().await
}

#[tauri::command]
async fn stremio_qr_poll(state: State<'_, AppState>, code: String) -> Result<Value, String> {
    match state.stremio.qr_poll(&code).await? {
        Some(acc) => Ok(serde_json::to_value(acc).unwrap_or(Value::Null)),
        None => Ok(Value::Null),
    }
}

#[tauri::command]
async fn stremio_login_email(state: State<'_, AppState>, email: String, password: String) -> Result<Value, String> {
    let acc = state.stremio.login_email(&email, &password).await?;
    serde_json::to_value(acc).map_err(|e| e.to_string())
}

#[tauri::command]
async fn stremio_sync_account(state: State<'_, AppState>, account: StremioAccount) -> Result<Value, String> {
    let remote = state.stremio.fetch_addon_collection(&account.auth_key).await?;
    let settings = state.storage.get_settings().await;
    let existing: Vec<StremioAddonEntry> = serde_json::from_value(settings["stremioAddons"].clone()).unwrap_or_default();

    let remote_map: HashMap<String, &StremioAddonEntry> = remote
        .iter()
        .map(|r| (StremioEngine::normalize_manifest_url(&r.manifest_url).to_lowercase(), r))
        .collect();
    let existing_map: HashMap<String, &StremioAddonEntry> = existing
        .iter()
        .map(|e| (StremioEngine::normalize_manifest_url(&e.manifest_url).to_lowercase(), e))
        .collect();

    let mut merged = Vec::new();
    let mut emitted = std::collections::HashSet::new();
    for e in &existing {
        let k = StremioEngine::normalize_manifest_url(&e.manifest_url).to_lowercase();
        if let Some(r) = remote_map.get(&k) {
            if emitted.insert(k) {
                merged.push(StremioAddonEntry {
                    manifest_url: r.manifest_url.clone(),
                    name: if r.name.is_empty() { e.name.clone() } else { r.name.clone() },
                    enabled: e.enabled,
                    from_account: true,
                    extra: HashMap::new(),
                });
            }
        } else if !e.from_account && emitted.insert(k) {
            merged.push(e.clone());
        }
    }
    for r in &remote {
        let k = StremioEngine::normalize_manifest_url(&r.manifest_url).to_lowercase();
        if emitted.insert(k.clone()) {
            let prev_enabled = existing_map.get(&k).map(|e| e.enabled).unwrap_or(true);
            merged.push(StremioAddonEntry {
                manifest_url: r.manifest_url.clone(),
                name: r.name.clone(),
                enabled: prev_enabled,
                from_account: true,
                extra: HashMap::new(),
            });
        }
    }

    let now_ms = SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_millis() as i64).unwrap_or(0);
    let mut synced_acc = account;
    synced_acc.last_sync_at = now_ms;

    let saved = state
        .storage
        .save_settings(
            json!({
                "stremioAccount": synced_acc,
                "stremioAddons": merged
            }),
            true,
        )
        .await?;
    let loaded = state.stremio.sync_entries(&merged).await;
    Ok(json!({
        "totalRemote": remote.len(),
        "loadedAddons": loaded.len(),
        "providerName": StremioEngine::display_name_for(Some(&synced_acc)),
        "settings": saved
    }))
}

#[tauri::command]
async fn stremio_add_manual(state: State<'_, AppState>, manifest_url: String) -> Result<Value, String> {
    let loaded = state.stremio.fetch_manifest(&manifest_url).await?;
    let settings = state.storage.get_settings().await;
    let mut list: Vec<StremioAddonEntry> = serde_json::from_value(settings["stremioAddons"].clone()).unwrap_or_default();
    let key = loaded.manifest_url.to_lowercase();
    if !list.iter().any(|a| StremioEngine::normalize_manifest_url(&a.manifest_url).to_lowercase() == key) {
        list.push(StremioAddonEntry {
            manifest_url: loaded.manifest_url.clone(),
            name: loaded.name.clone(),
            enabled: true,
            from_account: false,
            extra: HashMap::new(),
        });
    }
    let saved = state.storage.save_settings(json!({ "stremioAddons": list }), true).await?;
    state.stremio.sync_entries(&list).await;
    Ok(json!({ "addon": loaded, "settings": saved }))
}

#[tauri::command]
async fn iptv_load_account(state: State<'_, AppState>, account: IptvAccount, force: bool) -> Result<Value, String> {
    state.iptv.load_account(&account, force).await
}

#[tauri::command]
async fn iptv_load_series_episodes(state: State<'_, AppState>, account: IptvAccount, series_id: String) -> Result<Value, String> {
    state.iptv.load_series_episodes(&account, &series_id).await
}

#[tauri::command]
async fn iptv_load_epg(state: State<'_, AppState>, account_id: String, epg_url: String, force: bool) -> Result<Value, String> {
    state.iptv.load_epg(&account_id, &epg_url, force).await
}

#[tauri::command]
async fn iptv_test_account(state: State<'_, AppState>, account: IptvAccount) -> Result<String, String> {
    state.iptv.test_account(&account).await
}

#[tauri::command]
async fn iptv_clear_cache(state: State<'_, AppState>) -> Result<(), String> {
    state.iptv.clear_cache().await;
    Ok(())
}

#[tauri::command]
async fn plex_create_pin(state: State<'_, AppState>) -> Result<Value, String> {
    state.media_servers.plex_create_pin().await
}

#[tauri::command]
async fn plex_poll_pin(state: State<'_, AppState>, pin_id: i64) -> Result<Value, String> {
    Ok(state.media_servers.plex_poll_pin(pin_id).await?.unwrap_or(Value::Null))
}

#[tauri::command]
async fn jellyfin_login(state: State<'_, AppState>, server_url: String, username: String, password: String) -> Result<Value, String> {
    state.media_servers.jellyfin_login(&server_url, &username, &password).await
}

#[tauri::command]
async fn media_server_load_home(state: State<'_, AppState>, account: MediaServerAccount) -> Result<Vec<Value>, String> {
    state.media_servers.load_home(&account).await
}

#[tauri::command]
async fn media_server_load_streams(state: State<'_, AppState>, account: MediaServerAccount, item_id: String) -> Result<Value, String> {
    state.media_servers.load_streams(&account, &item_id).await
}

#[tauri::command]
async fn cs3_status(state: State<'_, AppState>) -> Result<Value, String> {
    Ok(state.cs3.status().await)
}

#[tauri::command]
async fn cs3_providers(state: State<'_, AppState>) -> Result<Value, String> {
    state.cs3.get_json("/api/bridge/providers").await
}

#[tauri::command]
async fn cs3_home(state: State<'_, AppState>, provider: String) -> Result<Value, String> {
    state.cs3.get_json(&format!("/api/bridge/home?provider={}", urlencoding::encode(&provider))).await
}

#[tauri::command]
async fn cs3_search(state: State<'_, AppState>, provider: String, query: String) -> Result<Value, String> {
    state.cs3.get_json(&format!("/api/bridge/search?provider={}&q={}", urlencoding::encode(&provider), urlencoding::encode(&query))).await
}

#[tauri::command]
async fn cs3_details(state: State<'_, AppState>, provider: String, url: String) -> Result<Value, String> {
    state.cs3.get_json(&format!("/api/bridge/details?provider={}&url={}", urlencoding::encode(&provider), urlencoding::encode(&url))).await
}

#[tauri::command]
async fn cs3_streams(state: State<'_, AppState>, provider: String, data: String) -> Result<Value, String> {
    state.cs3.get_json(&format!("/api/bridge/streams?provider={}&data={}", urlencoding::encode(&provider), urlencoding::encode(&data))).await
}

// =========================================================================
// Embedded Native mpv Player Commands (Full 1:1 Parity with EmbeddedPlayer.kt)
// =========================================================================

#[tauri::command]
async fn mpv_launch(
    app: AppHandle,
    win: WebviewWindow,
    state: State<'_, AppState>,
    req: MpvLaunchRequest,
) -> Result<Value, String> {
    let settings = state.storage.get_settings().await;
    state.mpv.launch(&app, &win, req, &settings).await
}

#[tauri::command]
async fn mpv_set_bounds(
    win: WebviewWindow,
    state: State<'_, AppState>,
    x: i32,
    y: i32,
    w: i32,
    h: i32,
    visible: bool,
) -> Result<(), String> {
    state.mpv.set_bounds(&win, x, y, w, h, visible).await
}

#[tauri::command]
async fn mpv_set_cursor_hidden(state: State<'_, AppState>, hidden: bool) -> Result<(), String> {
    state.mpv.set_cursor_hidden(hidden);
    Ok(())
}

#[tauri::command]
async fn mpv_switch_source(
    state: State<'_, AppState>,
    url: String,
    headers: HashMap<String, String>,
    resume_sec: f64,
) -> Result<Value, String> {
    state.mpv.switch_source(&url, &headers, resume_sec).await
}

#[tauri::command]
async fn mpv_select_audio(state: State<'_, AppState>, track_id: i64) -> Result<(), String> {
    state.mpv.select_audio(track_id).await
}

#[tauri::command]
async fn mpv_select_subtitle(state: State<'_, AppState>, track_id: Option<i64>) -> Result<(), String> {
    state.mpv.select_subtitle(track_id).await
}

#[tauri::command]
async fn mpv_load_local_subtitle(state: State<'_, AppState>) -> Result<Value, String> {
    let picked = tokio::task::spawn_blocking(subtitles::pick_local_subtitle_file)
        .await
        .map_err(|e| e.to_string())?;
    if let Some(path) = picked {
        state.mpv.add_local_subtitle(&path).await?;
        Ok(json!({ "loaded": true, "path": path }))
    } else {
        Ok(json!({ "loaded": false }))
    }
}

#[tauri::command]
async fn mpv_fetch_online_subtitles(state: State<'_, AppState>) -> Result<Value, String> {
    let settings = state.storage.get_settings().await;
    let count = state.mpv.load_online_subtitles(&settings, true).await?;
    Ok(json!({ "count": count }))
}

#[tauri::command]
async fn mpv_set_aspect(state: State<'_, AppState>, mode: String) -> Result<(), String> {
    state.mpv.set_aspect(&mode).await
}

#[tauri::command]
async fn mpv_set_night_mode(state: State<'_, AppState>, enabled: bool) -> Result<(), String> {
    let _ = state.storage.save_settings(json!({ "nightAudioMode": enabled }), true).await;
    state.mpv.set_night_mode(enabled).await
}

#[tauri::command]
async fn mpv_set_afr(state: State<'_, AppState>, enabled: bool) -> Result<(), String> {
    let _ = state.storage.save_settings(json!({ "autoFrameRate": enabled }), true).await;
    state.mpv.set_afr(enabled).await
}

#[tauri::command]
async fn mpv_set_shader(state: State<'_, AppState>, preset_id: String) -> Result<(), String> {
    let _ = state.storage.save_settings(json!({ "videoShaderPreset": preset_id }), true).await;
    state.mpv.set_shader_preset(&preset_id).await
}

#[tauri::command]
async fn mpv_set_fullscreen(win: WebviewWindow, state: State<'_, AppState>, on: bool) -> Result<bool, String> {
    state.mpv.set_fullscreen(&win, on).await
}

#[tauri::command]
async fn mpv_set_pip(win: WebviewWindow, state: State<'_, AppState>, on: bool) -> Result<bool, String> {
    state.mpv.set_pip(&win, on).await
}

#[tauri::command]
async fn mpv_command(state: State<'_, AppState>, args: Vec<Value>) -> Result<Value, String> {
    state.mpv.command(args).await
}

#[tauri::command]
async fn mpv_status(state: State<'_, AppState>) -> Result<Value, String> {
    Ok(state.mpv.status().await)
}

#[tauri::command]
async fn mpv_stop(win: WebviewWindow, state: State<'_, AppState>) -> Result<(), String> {
    state.mpv.stop_with_window(&win).await;
    Ok(())
}

#[tauri::command]
async fn fetch_skip_segments(
    state: State<'_, AppState>,
    title: String,
    season: Option<i32>,
    episode: Option<i32>,
) -> Result<Vec<Value>, String> {
    Ok(shaders::fetch_aniskip_segments(&state.stremio.http, &title, season, episode).await)
}

#[tauri::command]
async fn check_github_update(state: State<'_, AppState>) -> Result<Value, String> {
    let resp: Value = state
        .stremio
        .http
        .get("https://api.github.com/repos/Nikola17/MonCloudi/releases/latest")
        .header("Accept", "application/vnd.github+json")
        .timeout(Duration::from_secs(12))
        .send()
        .await
        .map_err(|e| e.to_string())?
        .json()
        .await
        .map_err(|e| e.to_string())?;
    let latest = resp["tag_name"].as_str().unwrap_or("").trim_start_matches(['v', 'V']).to_string();
    let release_url = resp["html_url"].as_str().unwrap_or("https://github.com/Nikola17/MonCloudi/releases/latest");
    Ok(json!({
        "currentVersion": storage::APP_VERSION,
        "latestVersion": latest,
        "hasUpdate": is_newer_version(&latest, storage::APP_VERSION),
        "releaseUrl": release_url
    }))
}

pub fn is_newer_version(remote: &str, current: &str) -> bool {
    let a: Vec<u32> = remote.trim_start_matches(['v', 'V']).split('.').map(|s| s.parse().unwrap_or(0)).collect();
    let b: Vec<u32> = current.trim_start_matches(['v', 'V']).split('.').map(|s| s.parse().unwrap_or(0)).collect();
    for i in 0..a.len().max(b.len()) {
        let x = *a.get(i).unwrap_or(&0);
        let y = *b.get(i).unwrap_or(&0);
        if x != y {
            return x > y;
        }
    }
    false
}

pub fn run() {
    std::panic::set_hook(Box::new(|info| {
        let log_path = storage::app_data_dir().join("crash.log");
        let _ = std::fs::create_dir_all(storage::app_data_dir());
        let ts = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_secs())
            .unwrap_or(0);
        let msg = format!("[{ts}] PANIC: {info}\n");
        let _ = std::fs::OpenOptions::new()
            .create(true)
            .append(true)
            .open(&log_path)
            .and_then(|mut f| std::io::Write::write_all(&mut f, msg.as_bytes()));
    }));

    let http = Client::builder()
        .user_agent("MonCloudi-Rust/4.6.7")
        .pool_max_idle_per_host(12)
        .timeout(Duration::from_secs(25))
        .build()
        .expect("HTTP client init");

    let storage = Storage::load();
    let stremio = StremioEngine::new(http.clone());
    let enrichment = EnrichmentEngine::new(http.clone());
    let iptv = IptvEngine::new(http.clone());
    let media_servers = MediaServerEngine::new(http.clone());
    let mpv = MpvController::new(http.clone());
    let cs3 = Cs3Bridge::new(http, storage.clone());

    let app_state = AppState {
        storage: storage.clone(),
        stremio,
        enrichment,
        iptv,
        media_servers,
        mpv: mpv.clone(),
        cs3: cs3.clone(),
    };

    tauri::Builder::default()
        .manage(app_state)
        .setup(move |app| {
            mpv.register_app(app.handle().clone());
            companion::spawn_if_enabled(storage.clone());
            if let Some(win) = app.get_webview_window("main") {
                let mpv_c = mpv.clone();
                let cs3_c = cs3.clone();
                win.on_window_event(move |ev| {
                    if let tauri::WindowEvent::Destroyed = ev {
                        let m = mpv_c.clone();
                        let c = cs3_c.clone();
                        tauri::async_runtime::spawn(async move {
                            m.stop().await;
                            c.stop().await;
                        });
                    }
                });
            }
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            get_settings,
            update_settings,
            get_library,
            save_library,
            export_backup,
            import_backup,
            get_system_stats,
            clear_caches,
            read_logs,
            open_data_dir,
            stremio_sync_from_store,
            stremio_load_home,
            stremio_load_catalog_page,
            stremio_search,
            stremio_fetch_meta,
            enrich_meta,
            stremio_fetch_streams,
            stremio_qr_create,
            stremio_qr_poll,
            stremio_login_email,
            stremio_sync_account,
            stremio_add_manual,
            iptv_load_account,
            iptv_load_series_episodes,
            iptv_load_epg,
            iptv_test_account,
            iptv_clear_cache,
            plex_create_pin,
            plex_poll_pin,
            jellyfin_login,
            media_server_load_home,
            media_server_load_streams,
            cs3_status,
            cs3_providers,
            cs3_home,
            cs3_search,
            cs3_details,
            cs3_streams,
            mpv_launch,
            mpv_set_bounds,
            mpv_set_cursor_hidden,
            mpv_switch_source,
            mpv_select_audio,
            mpv_select_subtitle,
            mpv_load_local_subtitle,
            mpv_fetch_online_subtitles,
            mpv_set_aspect,
            mpv_set_night_mode,
            mpv_set_afr,
            mpv_set_shader,
            mpv_set_fullscreen,
            mpv_set_pip,
            mpv_command,
            mpv_status,
            mpv_stop,
            fetch_skip_segments,
            check_github_update
        ])
        .run(tauri::generate_context!())
        .expect("Erreur au lancement de MonCloudi (Rust/Tauri)");
}
