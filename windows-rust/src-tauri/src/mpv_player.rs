use reqwest::Client;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::fs::{File, OpenOptions};
use std::io::{BufRead, BufReader, Write};
use std::path::PathBuf;
use std::process::{Child, Command, Stdio};
use std::sync::atomic::{AtomicBool, AtomicIsize, AtomicU64, Ordering};
use std::sync::{Arc, Mutex as StdMutex, RwLock as StdRwLock};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};
use tauri::{AppHandle, Emitter, Manager, WebviewWindow};
use tokio::sync::Mutex;

use crate::shaders::{shader_cli_value, NIGHT_AUDIO_FILTER};
use crate::storage::app_data_dir;
use crate::subtitles::{
    cache_subtitle_file, find_online_subtitles, format_track_label, infer_lang_code, to_mpv_argb,
    wanted_languages,
};

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct MpvTrackDto {
    pub id: i64,
    #[serde(rename = "type")]
    pub track_type: String,
    pub label: String,
    pub title: Option<String>,
    pub lang: Option<String>,
    pub codec: Option<String>,
    pub channels: Option<i64>,
    pub external: bool,
    pub selected: bool,
    pub forced: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct MpvStatsDto {
    pub fps: Option<String>,
    pub display_fps: Option<String>,
    pub cache_speed: Option<String>,
    pub avsync: Option<String>,
    pub hwdec: Option<String>,
    pub video_bitrate: Option<String>,
    pub audio_bitrate: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MpvLiveState {
    pub active: bool,
    pub embedded: bool,
    pub title: String,
    pub position_sec: f64,
    pub duration_sec: f64,
    pub paused: bool,
    pub buffering: bool,
    pub eof_reached: bool,
    pub volume: i32,
    pub muted: bool,
    pub speed: f64,
    pub aspect_mode: String,
    pub night_mode: bool,
    pub active_audio_id: Option<i64>,
    pub active_sub_id: Option<i64>,
    pub sub_visible: bool,
    pub sub_delay: f64,
    pub sub_scale: f64,
    pub audio_delay: f64,
    pub recording: bool,
    pub recording_path: Option<String>,
    pub recording_started_at: Option<i64>,
    pub audio_tracks: Vec<MpvTrackDto>,
    pub subtitle_tracks: Vec<MpvTrackDto>,
    pub chapters: Vec<Value>,
    pub stats: MpvStatsDto,
    pub loading_online_subs: bool,
}

impl Default for MpvLiveState {
    fn default() -> Self {
        Self {
            active: false,
            embedded: false,
            title: String::new(),
            position_sec: 0.0,
            duration_sec: 0.0,
            paused: false,
            buffering: false,
            eof_reached: false,
            volume: 100,
            muted: false,
            speed: 1.0,
            aspect_mode: "auto".to_string(),
            night_mode: false,
            active_audio_id: None,
            active_sub_id: None,
            sub_visible: true,
            sub_delay: 0.0,
            sub_scale: 1.0,
            audio_delay: 0.0,
            recording: false,
            recording_path: None,
            recording_started_at: None,
            audio_tracks: Vec::new(),
            subtitle_tracks: Vec::new(),
            chapters: Vec::new(),
            stats: MpvStatsDto::default(),
            loading_online_subs: false,
        }
    }
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LaunchSubtitleInput {
    pub url: String,
    #[serde(default)]
    pub lang: String,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MpvLaunchRequest {
    pub url: String,
    pub title: String,
    #[serde(default)]
    pub headers: HashMap<String, String>,
    #[serde(default)]
    pub subtitles: Vec<LaunchSubtitleInput>,
    #[serde(default)]
    pub resume_sec: f64,
    #[serde(default)]
    pub is_live: bool,
    #[serde(default)]
    pub embedded: bool,
    #[serde(default)]
    pub imdb_id: Option<String>,
    #[serde(default)]
    pub media_type: Option<String>,
    #[serde(default)]
    pub season: Option<i32>,
    #[serde(default)]
    pub episode: Option<i32>,
    #[serde(default)]
    pub bounds_x: i32,
    #[serde(default)]
    pub bounds_y: i32,
    #[serde(default)]
    pub bounds_w: i32,
    #[serde(default)]
    pub bounds_h: i32,
}

#[derive(Default)]
struct MpvSession {
    session_id: u64,
    child: Option<Child>,
    pipe_name: String,
    host_hwnd: isize,
    mpv_child_hwnds: Vec<isize>,
    title: String,
    imdb_id: Option<String>,
    media_type: String,
    season: Option<i32>,
    episode: Option<i32>,
    is_live: bool,
    fullscreen: bool,
    pip: bool,
    recording: bool,
    recording_path: Option<String>,
    recording_started_at: Option<i64>,
}

#[cfg(windows)]
#[derive(Clone, Copy)]
struct WinSavedRect {
    style: i32,
    ex_style: i32,
    left: i32,
    top: i32,
    width: i32,
    height: i32,
    was_maximized: bool,
}

static GLOBAL_APP: StdMutex<Option<AppHandle>> = StdMutex::new(None);
static CURSOR_HIDDEN: AtomicBool = AtomicBool::new(false);
static ACTIVE_SESSION_ID: AtomicU64 = AtomicU64::new(0);
static ACTIVE_HOST_HWND: AtomicIsize = AtomicIsize::new(0);
static ACTIVE_MAIN_HWND: AtomicIsize = AtomicIsize::new(0);

#[cfg(windows)]
static SAVED_WINDOW_STATE: StdMutex<Option<WinSavedRect>> = StdMutex::new(None);

pub struct MpvController {
    state: Mutex<MpvSession>,
    pub live: Arc<StdRwLock<MpvLiveState>>,
    http: Client,
}

impl MpvController {
    pub fn new(http: Client) -> Arc<Self> {
        Arc::new(Self {
            state: Mutex::new(MpvSession::default()),
            live: Arc::new(StdRwLock::new(MpvLiveState::default())),
            http,
        })
    }

    pub fn register_app(&self, app: AppHandle) {
        if let Ok(mut g) = GLOBAL_APP.lock() {
            *g = Some(app);
        }
    }

    pub fn find_mpv_executable() -> Option<PathBuf> {
        let mut candidates = Vec::new();
        if let Ok(exe) = std::env::current_exe() {
            if let Some(dir) = exe.parent() {
                candidates.push(dir.join("mpv").join("mpv.exe"));
                candidates.push(dir.join("mpv.exe"));
                for anc in dir.ancestors().take(7) {
                    candidates.push(anc.join("app-resources").join("windows").join("mpv").join("mpv.exe"));
                }
            }
        }
        if let Ok(cwd) = std::env::current_dir() {
            for anc in cwd.ancestors().take(6) {
                candidates.push(anc.join("app-resources").join("windows").join("mpv").join("mpv.exe"));
            }
        }
        if let Ok(pf) = std::env::var("ProgramFiles") {
            candidates.push(PathBuf::from(pf).join("mpv").join("mpv.exe"));
        }
        if let Ok(la) = std::env::var("LOCALAPPDATA") {
            candidates.push(PathBuf::from(la).join("Programs").join("mpv").join("mpv.exe"));
        }
        for c in candidates {
            if c.is_file() {
                return Some(c);
            }
        }
        let mut probe = Command::new("mpv");
        probe.arg("--version").stdout(Stdio::null()).stderr(Stdio::null());
        #[cfg(windows)]
        {
            use std::os::windows::process::CommandExt;
            probe.creation_flags(0x08000000);
        }
        if probe.status().is_ok() {
            return Some(PathBuf::from("mpv"));
        }
        None
    }

    pub async fn launch(
        self: &Arc<Self>,
        app: &AppHandle,
        win: &WebviewWindow,
        req: MpvLaunchRequest,
        settings: &Value,
    ) -> Result<Value, String> {
        self.register_app(app.clone());
        self.stop_internal(Some(win)).await;

        let mpv_bin = Self::find_mpv_executable()
            .ok_or_else(|| "mpv.exe introuvable".to_string())?;

        let session_id = ACTIVE_SESSION_ID.fetch_add(1, Ordering::SeqCst) + 1;
        let pid = std::process::id();
        let ts = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_millis())
            .unwrap_or(0);
        let pipe_name = format!(r"\\.\pipe\moncloudi-mpv-{pid}-{ts}");

        let mut host_hwnd: isize = 0;
        let want_embedded = req.embedded && cfg!(windows);
        #[cfg(windows)]
        if want_embedded {
            let parent_opt = win.hwnd().ok().map(|h| h.0 as isize);
            if let Some(p_val) = parent_opt {
                ACTIVE_MAIN_HWND.store(p_val, Ordering::SeqCst);
                let bx = req.bounds_x;
                let by = req.bounds_y;
                let bw = req.bounds_w.max(320);
                let bh = req.bounds_h.max(180);
                host_hwnd = create_host_window_on_main(win, p_val, bx, by, bw, bh).await?;
                ACTIVE_HOST_HWND.store(host_hwnd, Ordering::SeqCst);
            }
        }
        let embedded = host_hwnd != 0;

        let mut cmd = Command::new(&mpv_bin);
        cmd.arg("--load-scripts=no")
            .arg(format!("--force-media-title={}", req.title))
            .arg(format!("--input-ipc-server={pipe_name}"))
            .arg("--hwdec=auto-safe")
            .arg("--video-sync=audio")
            .arg("--framedrop=vo")
            .arg("--vd-lavc-threads=0")
            .arg("--audio-pitch-correction=yes");

        if embedded {
            cmd.arg(format!("--wid={host_hwnd}"))
                .arg("--force-window=immediate")
                .arg("--vo=gpu")
                .arg("--gpu-context=d3d11")
                .arg("--d3d11-flip=no")
                .arg("--osc=no")
                .arg("--osd-bar=no")
                .arg("--keep-open=yes");
        } else {
            cmd.arg("--force-window=immediate")
                .arg("--vo=gpu-next,gpu")
                .arg("--osc=yes")
                .arg("--cursor-autohide=5000")
                .arg("--keep-open=no");
            if settings["fullscreen"].as_bool().unwrap_or(false) {
                cmd.arg("--fs=yes");
            }
        }

        // Cache & network buffer preset (low / balanced / large)
        let buffer_preset = settings["networkBufferPreset"].as_str().unwrap_or("balanced");
        let live_buf = settings["liveBuffer"].as_i64().unwrap_or(8).clamp(2, 60);
        for arg in network_buffer_args(buffer_preset, req.is_live, live_buf) {
            cmd.arg(arg);
        }

        if req.resume_sec > 5.0 && !req.is_live {
            cmd.arg(format!("--start=+{:.0}", req.resume_sec));
        }

        let audio_delay = settings["audioDelaySec"].as_f64().unwrap_or(0.0).clamp(-5.0, 5.0);
        if audio_delay.abs() > 0.001 {
            cmd.arg(format!("--audio-delay={audio_delay:.3}"));
        }

        // Audio / Subtitle languages & style from settings
        if let Some(alang) = settings["audioLanguages"].as_str().filter(|s| !s.trim().is_empty()) {
            cmd.arg(format!("--alang={}", alang.trim()));
        }
        if let Some(slang) = settings["subtitleLanguages"].as_str().filter(|s| !s.trim().is_empty()) {
            cmd.arg(format!("--slang={}", slang.trim()));
        }
        let sub_size = settings["subtitleSize"].as_i64().unwrap_or(55).clamp(20, 120);
        let sub_color = to_mpv_argb(&settings["subtitleColor"], "#FFFFFFFF");
        let sub_pos = settings["subtitlePosition"].as_i64().unwrap_or(100).clamp(0, 150);
        let sub_bold = settings["subtitleBold"].as_bool().unwrap_or(false);
        let sub_delay = settings["subtitleDelay"].as_f64().unwrap_or(0.0);
        cmd.arg(format!("--sub-font-size={sub_size}"))
            .arg(format!("--sub-color={sub_color}"))
            .arg(format!("--sub-pos={sub_pos}"));
        if sub_bold {
            cmd.arg("--sub-bold=yes");
        }
        if sub_delay.abs() > 0.001 {
            cmd.arg(format!("--sub-delay={sub_delay:.2}"));
        }

        let speed = settings["playbackSpeed"].as_f64().unwrap_or(1.0);
        if !req.is_live && (speed - 1.0).abs() > 0.01 {
            cmd.arg(format!("--speed={speed:.2}"));
        }
        if settings["nightAudioMode"].as_bool().unwrap_or(false) {
            cmd.arg(format!("--af={NIGHT_AUDIO_FILTER}"));
        }
        if let Some(preset) = settings["videoShaderPreset"].as_str() {
            if let Some(cli) = shader_cli_value(preset) {
                cmd.arg(format!("--glsl-shaders={cli}"));
            }
        }

        // HTTP headers
        let ua = req
            .headers
            .iter()
            .find(|(k, _)| k.eq_ignore_ascii_case("user-agent"))
            .map(|(_, v)| v.as_str())
            .unwrap_or("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36");
        cmd.arg(format!("--user-agent={ua}"));
        if let Some((_, ref_hdr)) = req.headers.iter().find(|(k, _)| k.eq_ignore_ascii_case("referer")) {
            cmd.arg(format!("--referrer={ref_hdr}"));
        }
        for (k, v) in &req.headers {
            if !k.eq_ignore_ascii_case("user-agent") && !k.eq_ignore_ascii_case("referer") {
                cmd.arg(format!("--http-header-fields-append={k}: {v}"));
            }
        }

        cmd.arg("--").arg(&req.url);

        let log_dir = app_data_dir().join("logs");
        let _ = std::fs::create_dir_all(&log_dir);
        let log_file = File::create(log_dir.join("player.log")).ok();
        if let Some(f) = log_file {
            if let Ok(f2) = f.try_clone() {
                cmd.stdout(Stdio::from(f)).stderr(Stdio::from(f2));
            } else {
                cmd.stdout(Stdio::null()).stderr(Stdio::null());
            }
        } else {
            cmd.stdout(Stdio::null()).stderr(Stdio::null());
        }
        cmd.stdin(Stdio::null());

        #[cfg(windows)]
        {
            use std::os::windows::process::CommandExt;
            cmd.creation_flags(0x08000000);
        }

        let child = cmd.spawn().map_err(|e| format!("Échec lancement mpv : {e}"))?;
        let mpv_pid = child.id();

        {
            let mut live = self.live.write().unwrap();
            *live = MpvLiveState {
                active: true,
                embedded,
                title: req.title.clone(),
                buffering: true,
                speed: if req.is_live { 1.0 } else { speed },
                night_mode: settings["nightAudioMode"].as_bool().unwrap_or(false),
                sub_delay,
                audio_delay,
                ..Default::default()
            };
        }

        {
            let mut guard = self.state.lock().await;
            guard.session_id = session_id;
            guard.child = Some(child);
            guard.pipe_name = pipe_name.clone();
            guard.host_hwnd = host_hwnd;
            guard.mpv_child_hwnds.clear();
            guard.title = req.title.clone();
            guard.imdb_id = req.imdb_id.clone();
            guard.media_type = req.media_type.clone().unwrap_or_else(|| "movie".to_string());
            guard.season = req.season;
            guard.episode = req.episode;
            guard.is_live = req.is_live;
            guard.fullscreen = false;
            guard.pip = false;
            guard.recording = false;
            guard.recording_path = None;
            guard.recording_started_at = None;
        }

        // 1. Enable click-through on mpv's inner D3D11 HWND so clicks/double-clicks/wheel hit our WndProc
        #[cfg(windows)]
        if embedded {
            let this = self.clone();
            tauri::async_runtime::spawn(async move {
                for _ in 0..25 {
                    if ACTIVE_SESSION_ID.load(Ordering::SeqCst) != session_id {
                        return;
                    }
                    let found = disable_mpv_inner_children(host_hwnd, mpv_pid);
                    if !found.is_empty() {
                        let mut g = this.state.lock().await;
                        if g.session_id == session_id {
                            g.mpv_child_hwnds = found;
                        }
                        return;
                    }
                    tokio::time::sleep(Duration::from_millis(180)).await;
                }
            });
            // Physical OS cursor movement poller (100ms, >= 12px threshold) just like EmbeddedPlayer.kt
            spawn_cursor_poller(app.clone(), session_id);
        }

        // 2. Persistent IPC observer thread (tracks, audio, subs, time-pos, duration, stats, eof)
        let watcher_live = self.live.clone();
        let watcher_app = app.clone();
        let watcher_pipe = pipe_name.clone();
        std::thread::Builder::new()
            .name("mpv-ipc-watch".into())
            .spawn(move || {
                watch_mpv_ipc(watcher_pipe, session_id, watcher_live, watcher_app);
            })
            .ok();

        // 3. Apply subtitle outline/background style + extension subtitles + online subtitles once pipe is ready
        let this_post = self.clone();
        let settings_clone = settings.clone();
        let ext_subs = req.subtitles.clone();
        let is_live = req.is_live;
        let pipe_post = pipe_name.clone();
        tauri::async_runtime::spawn(async move {
            // Wait up to 8s for mpv IPC to respond
            for _ in 0..32 {
                if ACTIVE_SESSION_ID.load(Ordering::SeqCst) != session_id {
                    return;
                }
                if send_pipe_commands(&pipe_post, &[json!(["get_property", "pid"])]).is_ok() {
                    break;
                }
                tokio::time::sleep(Duration::from_millis(250)).await;
            }
            if ACTIVE_SESSION_ID.load(Ordering::SeqCst) != session_id {
                return;
            }
            let _ = this_post.apply_subtitle_style_internal(&pipe_post, &settings_clone).await;

            // Add extension subtitles (cached locally)
            if !ext_subs.is_empty() && !is_live {
                this_post.add_remote_subtitles_internal(&pipe_post, session_id, &ext_subs, &settings_clone).await;
            }
            // Online subtitles (OpenSubtitles + Wyzie + SubDL) when enabled
            if !is_live && settings_clone["onlineSubtitles"].as_bool().unwrap_or(true) {
                let _ = this_post.load_online_subtitles(&settings_clone, false).await;
            }
        });

        Ok(json!({
            "ok": true,
            "engine": "mpv",
            "embedded": embedded,
            "pipe": pipe_name,
            "binary": mpv_bin.to_string_lossy()
        }))
    }

    pub async fn switch_source(
        &self,
        url: &str,
        headers: &HashMap<String, String>,
        resume_sec: f64,
    ) -> Result<Value, String> {
        let pipe = {
            let g = self.state.lock().await;
            if g.pipe_name.is_empty() {
                return Err("mpv n'est pas actif".to_string());
            }
            g.pipe_name.clone()
        };
        let ua = headers
            .iter()
            .find(|(k, _)| k.eq_ignore_ascii_case("user-agent"))
            .map(|(_, v)| v.as_str())
            .unwrap_or("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36");
        let referer = headers
            .iter()
            .find(|(k, _)| k.eq_ignore_ascii_case("referer"))
            .map(|(_, v)| v.as_str())
            .unwrap_or("");
        let extra: Vec<String> = headers
            .iter()
            .filter(|(k, _)| !k.eq_ignore_ascii_case("user-agent") && !k.eq_ignore_ascii_case("referer"))
            .map(|(k, v)| format!("{k}: {v}"))
            .collect();

        let mut cmds = vec![
            json!(["set_property", "user-agent", ua]),
            json!(["set_property", "referrer", referer]),
            json!(["set_property", "http-header-fields", extra]),
        ];
        if resume_sec > 5.0 {
            cmds.push(json!(["loadfile", url, "replace", -1, format!("start=+{:.0}", resume_sec)]));
        } else {
            cmds.push(json!(["loadfile", url, "replace"]));
        }
        cmds.push(json!(["set_property", "pause", false]));

        tokio::task::spawn_blocking(move || send_pipe_commands(&pipe, &cmds))
            .await
            .map_err(|e| e.to_string())??;
        Ok(json!({ "ok": true }))
    }

    async fn add_remote_subtitles_internal(
        &self,
        pipe: &str,
        session_id: u64,
        subs: &[LaunchSubtitleInput],
        settings: &Value,
    ) {
        let wanted = wanted_languages(settings["subtitleLanguages"].as_str().unwrap_or("fr,en"), false);
        let mut cached = Vec::new();
        for s in subs.iter().take(12) {
            if s.url.trim().is_empty() {
                continue;
            }
            let local = cache_subtitle_file(&self.http, &s.url).await;
            let code = infer_lang_code(&s.lang);
            let title = if s.lang.trim().is_empty() {
                crate::subtitles::display_language(code)
            } else {
                s.lang.clone()
            };
            cached.push((local, title, code.to_string()));
        }
        if ACTIVE_SESSION_ID.load(Ordering::SeqCst) != session_id || cached.is_empty() {
            return;
        }
        // Wait briefly for initial tracks so we don't clobber embedded French audio/subs
        tokio::time::sleep(Duration::from_millis(600)).await;
        let (has_sub, audio_is_fr) = {
            let live = self.live.read().unwrap();
            let has_s = live.active_sub_id.is_some();
            let a_fr = live
                .audio_tracks
                .iter()
                .find(|t| Some(t.id) == live.active_audio_id || t.selected)
                .and_then(|t| t.lang.as_deref())
                .map(|l| infer_lang_code(l) == "fre")
                .unwrap_or(false);
            (has_s, a_fr)
        };
        let mut selected_one = has_sub || audio_is_fr;
        let mut cmds = Vec::new();
        for (path, title, code) in cached {
            let flag = if !selected_one && wanted.iter().any(|w| w == &code) {
                selected_one = true;
                "select"
            } else {
                "auto"
            };
            cmds.push(json!(["sub-add", path, flag, title, code]));
        }
        let p = pipe.to_string();
        let _ = tokio::task::spawn_blocking(move || send_pipe_commands(&p, &cmds)).await;
    }

    pub async fn load_online_subtitles(&self, settings: &Value, force_notify: bool) -> Result<usize, String> {
        let (pipe, session_id, imdb_id, media_type, season, episode, is_live) = {
            let g = self.state.lock().await;
            if g.pipe_name.is_empty() {
                return Err("mpv n'est pas actif".to_string());
            }
            (
                g.pipe_name.clone(),
                g.session_id,
                g.imdb_id.clone(),
                g.media_type.clone(),
                g.season,
                g.episode,
                g.is_live,
            )
        };
        if is_live {
            return Ok(0);
        }
        let Some(imdb) = imdb_id.filter(|s| s.starts_with("tt")) else {
            return Ok(0);
        };
        {
            if let Ok(mut l) = self.live.write() {
                l.loading_online_subs = true;
            }
            emit_live_state(&self.live);
        }
        let lang_setting = settings["subtitleLanguages"].as_str().unwrap_or("fr,en");
        let found = find_online_subtitles(&self.http, &imdb, &media_type, season, episode, lang_setting).await;
        let mut count = 0usize;
        if !found.is_empty() && ACTIVE_SESSION_ID.load(Ordering::SeqCst) == session_id {
            let inputs: Vec<LaunchSubtitleInput> = found
                .into_iter()
                .map(|s| LaunchSubtitleInput { url: s.url, lang: s.title })
                .collect();
            count = inputs.len();
            self.add_remote_subtitles_internal(&pipe, session_id, &inputs, settings).await;
        }
        {
            if let Ok(mut l) = self.live.write() {
                l.loading_online_subs = false;
            }
            emit_live_state(&self.live);
        }
        if force_notify && count == 0 {
            return Ok(0);
        }
        Ok(count)
    }

    pub async fn apply_subtitle_style(&self, settings: &Value) -> Result<(), String> {
        let pipe = {
            let g = self.state.lock().await;
            if g.pipe_name.is_empty() {
                return Ok(());
            }
            g.pipe_name.clone()
        };
        self.apply_subtitle_style_internal(&pipe, settings).await
    }

    async fn apply_subtitle_style_internal(&self, pipe: &str, settings: &Value) -> Result<(), String> {
        let size = settings["subtitleSize"].as_i64().unwrap_or(55).clamp(20, 120);
        let color = to_mpv_argb(&settings["subtitleColor"], "#FFFFFFFF");
        let outline_color = to_mpv_argb(&settings["subtitleOutlineColor"], "#FF000000");
        let outline_size = settings["subtitleOutlineSize"].as_f64().unwrap_or(3.0);
        let pos = settings["subtitlePosition"].as_i64().unwrap_or(100).clamp(0, 150);
        let bold = settings["subtitleBold"].as_bool().unwrap_or(false);
        let box_pct = settings["subtitleBackground"].as_i64().unwrap_or(0).clamp(0, 100);

        let mut cmds = vec![
            json!(["set_property", "sub-font-size", size]),
            json!(["set_property", "sub-color", color]),
            json!(["set_property", "sub-pos", pos]),
            json!(["set_property", "sub-bold", bold]),
            json!(["set_property", "sub-outline-color", outline_color]),
            json!(["set_property", "sub-border-color", outline_color]),
            json!(["set_property", "sub-outline-size", outline_size]),
            json!(["set_property", "sub-border-size", outline_size]),
        ];
        if box_pct > 0 {
            let alpha = ((box_pct * 255) / 100).clamp(0, 255);
            cmds.push(json!(["set_property", "sub-back-color", format!("#{alpha:02X}000000")]));
            cmds.push(json!(["set_property", "sub-border-style", "background-box"]));
        } else {
            cmds.push(json!(["set_property", "sub-back-color", "#00000000"]));
            cmds.push(json!(["set_property", "sub-border-style", "outline-and-shadow"]));
        }
        let p = pipe.to_string();
        let _ = tokio::task::spawn_blocking(move || send_pipe_commands(&p, &cmds)).await;
        Ok(())
    }

    pub async fn set_bounds(&self, win: &WebviewWindow, x: i32, y: i32, w: i32, h: i32, visible: bool) -> Result<(), String> {
        let host = {
            let g = self.state.lock().await;
            g.host_hwnd
        };
        if host == 0 {
            return Ok(());
        }
        #[cfg(windows)]
        {
            let _ = win.run_on_main_thread(move || {
                position_host_window(host, x, y, w, h, visible);
            });
        }
        let _ = (win, x, y, w, h, visible);
        Ok(())
    }

    pub fn set_cursor_hidden(&self, hidden: bool) {
        CURSOR_HIDDEN.store(hidden, Ordering::Relaxed);
    }

    pub async fn set_fullscreen(&self, win: &WebviewWindow, on: bool) -> Result<bool, String> {
        #[cfg(windows)]
        {
            let (child_hwnds, was_pip) = {
                let mut g = self.state.lock().await;
                let wp = g.pip;
                g.fullscreen = on;
                if on {
                    g.pip = false;
                }
                (g.mpv_child_hwnds.clone(), wp)
            };
            suspend_click_through_temporarily(child_hwnds);
            let hwnd_opt = win.hwnd().ok().map(|h| h.0 as isize);
            if let Some(hval) = hwnd_opt {
                let (tx, rx) = tokio::sync::oneshot::channel();
                let _ = win.run_on_main_thread(move || {
                    if was_pip && on {
                        win32_restore_window(hval);
                    }
                    if on {
                        win32_enter_fullscreen(hval);
                    } else {
                        win32_restore_window(hval);
                    }
                    let _ = tx.send(());
                });
                let _ = rx.await;
            }
            return Ok(on);
        }
        #[cfg(not(windows))]
        {
            let _ = win.set_fullscreen(on);
            Ok(on)
        }
    }

    pub async fn set_pip(&self, win: &WebviewWindow, on: bool) -> Result<bool, String> {
        #[cfg(windows)]
        {
            let (child_hwnds, was_fs) = {
                let mut g = self.state.lock().await;
                let wf = g.fullscreen;
                g.pip = on;
                if on {
                    g.fullscreen = false;
                }
                (g.mpv_child_hwnds.clone(), wf)
            };
            suspend_click_through_temporarily(child_hwnds);
            let hwnd_opt = win.hwnd().ok().map(|h| h.0 as isize);
            if let Some(hval) = hwnd_opt {
                let (tx, rx) = tokio::sync::oneshot::channel();
                let _ = win.run_on_main_thread(move || {
                    if was_fs && on {
                        win32_restore_window(hval);
                    }
                    if on {
                        win32_enter_pip(hval);
                    } else {
                        win32_restore_window(hval);
                    }
                    let _ = tx.send(());
                });
                let _ = rx.await;
            }
            return Ok(on);
        }
        #[cfg(not(windows))]
        {
            let _ = win.set_always_on_top(on);
            Ok(on)
        }
    }

    pub async fn select_audio(&self, track_id: i64) -> Result<(), String> {
        self.command(vec![json!("set_property"), json!("aid"), json!(track_id)]).await?;
        Ok(())
    }

    pub async fn select_subtitle(&self, track_id: Option<i64>) -> Result<(), String> {
        match track_id {
            None => {
                self.command(vec![json!("set_property"), json!("sid"), json!("no")]).await?;
            }
            Some(id) => {
                let pipe = self.active_pipe().await?;
                let cmds = vec![
                    json!(["set_property", "sid", id]),
                    json!(["set_property", "sub-visibility", true]),
                ];
                tokio::task::spawn_blocking(move || send_pipe_commands(&pipe, &cmds))
                    .await
                    .map_err(|e| e.to_string())??;
            }
        }
        Ok(())
    }

    pub async fn add_local_subtitle(&self, path: &str) -> Result<(), String> {
        let pipe = self.active_pipe().await?;
        let title = PathBuf::from(path)
            .file_stem()
            .map(|s| s.to_string_lossy().to_string())
            .unwrap_or_else(|| "Externe".to_string());
        let cmds = vec![
            json!(["sub-add", path, "select", title]),
            json!(["set_property", "sub-visibility", true]),
        ];
        tokio::task::spawn_blocking(move || send_pipe_commands(&pipe, &cmds))
            .await
            .map_err(|e| e.to_string())??;
        Ok(())
    }

    pub async fn set_aspect(&self, mode: &str) -> Result<(), String> {
        let pipe = self.active_pipe().await?;
        let (ar, panscan) = match mode {
            "fill" => ("-1", 1.0),
            "16:9" => ("16:9", 0.0),
            "4:3" => ("4:3", 0.0),
            _ => ("-1", 0.0),
        };
        let cmds = vec![
            json!(["set_property", "video-aspect-override", ar]),
            json!(["set_property", "panscan", panscan]),
        ];
        tokio::task::spawn_blocking(move || send_pipe_commands(&pipe, &cmds))
            .await
            .map_err(|e| e.to_string())??;
        if let Ok(mut l) = self.live.write() {
            l.aspect_mode = mode.to_string();
        }
        emit_live_state(&self.live);
        Ok(())
    }

    pub async fn set_night_mode(&self, enabled: bool) -> Result<(), String> {
        let val = if enabled { NIGHT_AUDIO_FILTER } else { "" };
        self.command(vec![json!("set_property"), json!("af"), json!(val)]).await?;
        if let Ok(mut l) = self.live.write() {
            l.night_mode = enabled;
        }
        emit_live_state(&self.live);
        Ok(())
    }

    pub async fn set_shader_preset(&self, preset_id: &str) -> Result<(), String> {
        match shader_cli_value(preset_id) {
            None => {
                self.command(vec![json!("change-list"), json!("glsl-shaders"), json!("clr"), json!("")])
                    .await?;
            }
            Some(cli) => {
                self.command(vec![json!("change-list"), json!("glsl-shaders"), json!("set"), json!(cli)])
                    .await?;
            }
        }
        Ok(())
    }

    pub async fn set_afr(&self, enabled: bool) -> Result<(), String> {
        let fps: i32 = if enabled { current_monitor_hz().unwrap_or(60) } else { 0 };
        self.command(vec![json!("set_property"), json!("display-fps"), json!(fps)]).await?;
        Ok(())
    }

    pub async fn set_audio_delay(&self, delay_sec: f64) -> Result<f64, String> {
        let clamped = ((delay_sec.clamp(-5.0, 5.0)) * 1000.0).round() / 1000.0;
        self.command(vec![json!("set_property"), json!("audio-delay"), json!(clamped)]).await?;
        if let Ok(mut l) = self.live.write() {
            l.audio_delay = clamped;
        }
        emit_live_state(&self.live);
        Ok(clamped)
    }

    pub async fn toggle_record(&self, label_hint: Option<String>) -> Result<Value, String> {
        let (pipe, currently_recording, prev_path, fallback_title) = {
            let g = self.state.lock().await;
            if g.pipe_name.is_empty() {
                return Err("mpv n'est pas actif".to_string());
            }
            (g.pipe_name.clone(), g.recording, g.recording_path.clone(), g.title.clone())
        };

        if currently_recording {
            let p_clone = pipe.clone();
            let cmds = vec![json!(["set_property", "stream-record", ""])];
            tokio::task::spawn_blocking(move || send_pipe_commands(&p_clone, &cmds))
                .await
                .map_err(|e| e.to_string())??;
            {
                let mut g = self.state.lock().await;
                g.recording = false;
                g.recording_path = None;
                g.recording_started_at = None;
            }
            if let Ok(mut l) = self.live.write() {
                l.recording = false;
                l.recording_path = None;
                l.recording_started_at = None;
            }
            emit_live_state(&self.live);
            return Ok(json!({
                "recording": false,
                "path": prev_path
            }));
        }

        let dir = recordings_dir();
        std::fs::create_dir_all(&dir).map_err(|e| format!("Dossier d'enregistrement inaccessible : {e}"))?;
        let base_title = label_hint
            .filter(|s| !s.trim().is_empty())
            .unwrap_or_else(|| if fallback_title.is_empty() { "MonCloudi_Live".into() } else { fallback_title });
        let filename = build_recording_filename(&base_title);
        let full_path = dir.join(filename);
        let path_str = full_path.to_string_lossy().to_string();

        let p_clone = pipe.clone();
        let path_for_ipc = path_str.clone();
        let cmds = vec![json!(["set_property", "stream-record", path_for_ipc])];
        tokio::task::spawn_blocking(move || send_pipe_commands(&p_clone, &cmds))
            .await
            .map_err(|e| e.to_string())??;

        let started_at = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_millis() as i64)
            .unwrap_or(0);
        {
            let mut g = self.state.lock().await;
            g.recording = true;
            g.recording_path = Some(path_str.clone());
            g.recording_started_at = Some(started_at);
        }
        if let Ok(mut l) = self.live.write() {
            l.recording = true;
            l.recording_path = Some(path_str.clone());
            l.recording_started_at = Some(started_at);
        }
        emit_live_state(&self.live);
        Ok(json!({
            "recording": true,
            "path": path_str,
            "startedAt": started_at
        }))
    }

    async fn active_pipe(&self) -> Result<String, String> {
        let g = self.state.lock().await;
        if g.pipe_name.is_empty() {
            return Err("mpv n'est pas actif".to_string());
        }
        Ok(g.pipe_name.clone())
    }

    pub async fn command(&self, cmd_args: Vec<Value>) -> Result<Value, String> {
        let pipe = self.active_pipe().await?;
        let payload = format!("{}\n", json!({ "command": cmd_args }));
        tokio::task::spawn_blocking(move || send_pipe_ipc(&pipe, &payload))
            .await
            .map_err(|e| e.to_string())?
    }

    pub async fn status(&self) -> Value {
        let alive = {
            let mut guard = self.state.lock().await;
            match guard.child.as_mut() {
                Some(c) => matches!(c.try_wait(), Ok(None)),
                None => false,
            }
        };
        if !alive {
            if let Ok(mut l) = self.live.write() {
                l.active = false;
            }
        }
        let snapshot = self.live.read().unwrap().clone();
        serde_json::to_value(snapshot).unwrap_or_else(|_| json!({ "active": false }))
    }

    pub async fn stop(&self) {
        self.stop_internal(None).await;
    }

    pub async fn stop_with_window(&self, win: &WebviewWindow) {
        self.stop_internal(Some(win)).await;
    }

    async fn stop_internal(&self, win: Option<&WebviewWindow>) {
        ACTIVE_SESSION_ID.fetch_add(1, Ordering::SeqCst);
        CURSOR_HIDDEN.store(false, Ordering::Relaxed);
        ACTIVE_HOST_HWND.store(0, Ordering::SeqCst);

        let (child, pipe, host_hwnd, mpv_children, was_fs_or_pip) = {
            let mut guard = self.state.lock().await;
            let fs_pip = guard.fullscreen || guard.pip;
            guard.fullscreen = false;
            guard.pip = false;
            let children = std::mem::take(&mut guard.mpv_child_hwnds);
            let h = guard.host_hwnd;
            guard.host_hwnd = 0;
            let p = std::mem::take(&mut guard.pipe_name);
            let c = guard.child.take();
            (c, p, h, children, fs_pip)
        };

        #[cfg(windows)]
        {
            set_hwnds_enabled(&mpv_children, true);
        }
        #[cfg(not(windows))]
        let _ = mpv_children;

        if !pipe.is_empty() {
            let p_clone = pipe.clone();
            let _ = tokio::task::spawn_blocking(move || {
                let _ = send_pipe_commands(
                    &p_clone,
                    &[json!(["set_property", "stream-record", ""]), json!(["quit", 0])],
                );
            })
            .await;
        }
        if let Some(mut c) = child {
            let _ = tokio::task::spawn_blocking(move || {
                for _ in 0..10 {
                    if matches!(c.try_wait(), Ok(Some(_))) {
                        return;
                    }
                    std::thread::sleep(Duration::from_millis(80));
                }
                let _ = c.kill();
                let _ = c.wait();
            })
            .await;
        }

        #[cfg(windows)]
        {
            if let Some(w) = win {
                if was_fs_or_pip {
                    if let Ok(hwnd) = w.hwnd() {
                        let hval = hwnd.0 as isize;
                        let _ = w.run_on_main_thread(move || win32_restore_window(hval));
                    }
                }
                if host_hwnd != 0 {
                    let _ = w.run_on_main_thread(move || destroy_host_window(host_hwnd));
                }
            } else if host_hwnd != 0 {
                destroy_host_window(host_hwnd);
            }
        }
        #[cfg(not(windows))]
        let _ = (win, host_hwnd, was_fs_or_pip);

        if let Ok(mut l) = self.live.write() {
            *l = MpvLiveState::default();
        }
        emit_live_state(&self.live);
    }
}

fn emit_live_state(live: &Arc<StdRwLock<MpvLiveState>>) {
    let app = GLOBAL_APP.lock().ok().and_then(|g| g.clone());
    if let Some(a) = app {
        if let Ok(snap) = live.read() {
            let _ = a.emit("mpv-state", &*snap);
        }
    }
}

fn send_pipe_ipc(pipe_path: &str, line: &str) -> Result<Value, String> {
    let mut file = OpenOptions::new()
        .read(true)
        .write(true)
        .open(pipe_path)
        .map_err(|e| format!("IPC mpv indisponible : {e}"))?;
    file.write_all(line.as_bytes()).map_err(|e| e.to_string())?;
    file.flush().map_err(|e| e.to_string())?;
    let mut reader = BufReader::new(file);
    let mut resp = String::new();
    reader.read_line(&mut resp).map_err(|e| e.to_string())?;
    serde_json::from_str(&resp).map_err(|e| e.to_string())
}

fn send_pipe_commands(pipe_path: &str, cmds: &[Value]) -> Result<(), String> {
    let mut file = OpenOptions::new()
        .read(true)
        .write(true)
        .open(pipe_path)
        .map_err(|e| format!("IPC mpv indisponible : {e}"))?;
    for (idx, cmd) in cmds.iter().enumerate() {
        let line = format!("{}\n", json!({ "command": cmd, "request_id": 5000 + idx }));
        file.write_all(line.as_bytes()).map_err(|e| e.to_string())?;
    }
    file.flush().map_err(|e| e.to_string())?;
    Ok(())
}

fn watch_mpv_ipc(pipe_path: String, session_id: u64, live: Arc<StdRwLock<MpvLiveState>>, app: AppHandle) {
    let mut conn = None;
    for _ in 0..80 {
        if ACTIVE_SESSION_ID.load(Ordering::SeqCst) != session_id {
            return;
        }
        if let Ok(f) = OpenOptions::new().read(true).write(true).open(&pipe_path) {
            conn = Some(f);
            break;
        }
        std::thread::sleep(Duration::from_millis(150));
    }
    let Some(mut file) = conn else {
        return;
    };

    let props = [
        "track-list",
        "aid",
        "sid",
        "sub-visibility",
        "sub-delay",
        "sub-scale",
        "audio-delay",
        "stream-record",
        "speed",
        "volume",
        "mute",
        "pause",
        "time-pos",
        "duration",
        "core-idle",
        "eof-reached",
        "video-aspect-override",
        "panscan",
        "af",
        "chapter-list",
        "estimated-vf-fps",
        "display-fps",
        "cache-speed",
        "avsync",
        "hwdec-current",
        "video-bitrate",
        "audio-bitrate",
    ];
    let mut init_buf = String::new();
    for (i, p) in props.iter().enumerate() {
        init_buf.push_str(&format!("{}\n", json!({ "command": ["observe_property", 100 + i, p] })));
    }
    if file.write_all(init_buf.as_bytes()).is_err() || file.flush().is_err() {
        return;
    }

    let reader = BufReader::new(file);
    let mut last_emit = Instant::now() - Duration::from_secs(1);

    for line_res in reader.lines() {
        if ACTIVE_SESSION_ID.load(Ordering::SeqCst) != session_id {
            break;
        }
        let Ok(line) = line_res else { break };
        let Ok(node) = serde_json::from_str::<Value>(&line) else { continue };
        let event = node["event"].as_str().unwrap_or("");
        if event == "shutdown" {
            break;
        }
        if event != "property-change" {
            continue;
        }
        let name = node["name"].as_str().unwrap_or("");
        let data = &node["data"];
        let mut important = true;

        if let Ok(mut st) = live.write() {
            match name {
                "time-pos" => {
                    if let Some(v) = data.as_f64() {
                        st.position_sec = v;
                        important = false;
                    }
                }
                "duration" => {
                    if let Some(v) = data.as_f64() {
                        st.duration_sec = v;
                    }
                }
                "pause" => {
                    st.paused = data.as_bool().unwrap_or(false);
                }
                "core-idle" => {
                    let idle = data.as_bool().unwrap_or(false);
                    st.buffering = idle && !st.paused && !st.eof_reached;
                }
                "eof-reached" => {
                    st.eof_reached = data.as_bool().unwrap_or(false);
                    if st.eof_reached {
                        st.buffering = false;
                    }
                }
                "volume" => {
                    st.volume = data.as_f64().unwrap_or(100.0).round().clamp(0.0, 150.0) as i32;
                }
                "mute" => {
                    st.muted = data.as_bool().unwrap_or(false);
                }
                "speed" => {
                    st.speed = (data.as_f64().unwrap_or(1.0) * 100.0).round() / 100.0;
                }
                "aid" => {
                    st.active_audio_id = data.as_i64();
                }
                "sid" => {
                    st.active_sub_id = data.as_i64();
                }
                "sub-visibility" => {
                    st.sub_visible = data.as_bool().unwrap_or(true);
                }
                "sub-delay" => {
                    st.sub_delay = (data.as_f64().unwrap_or(0.0) * 100.0).round() / 100.0;
                }
                "sub-scale" => {
                    st.sub_scale = (data.as_f64().unwrap_or(1.0) * 100.0).round() / 100.0;
                }
                "audio-delay" => {
                    st.audio_delay = (data.as_f64().unwrap_or(0.0) * 1000.0).round() / 1000.0;
                }
                "stream-record" => {
                    let rec_path = data.as_str().map(|s| s.trim().to_string()).filter(|s| !s.is_empty());
                    st.recording = rec_path.is_some();
                    st.recording_path = rec_path;
                    if !st.recording {
                        st.recording_started_at = None;
                    }
                }
                "af" => {
                    let s = data.as_str().unwrap_or("");
                    st.night_mode = s.contains("dynaudnorm") || data.to_string().contains("dynaudnorm");
                }
                "panscan" => {
                    if data.as_f64().unwrap_or(0.0) > 0.5 {
                        st.aspect_mode = "fill".to_string();
                    } else if st.aspect_mode == "fill" {
                        st.aspect_mode = "auto".to_string();
                    }
                }
                "video-aspect-override" => {
                    let ar = data.as_str().unwrap_or("-1");
                    if ar == "16:9" || ar == "1.777778" {
                        st.aspect_mode = "16:9".to_string();
                    } else if ar == "4:3" || ar == "1.333333" {
                        st.aspect_mode = "4:3".to_string();
                    } else if st.aspect_mode != "fill" {
                        st.aspect_mode = "auto".to_string();
                    }
                }
                "track-list" => {
                    let (aud, sub) = parse_track_list(data);
                    st.audio_tracks = aud;
                    st.subtitle_tracks = sub;
                }
                "chapter-list" => {
                    st.chapters = data.as_array().cloned().unwrap_or_default();
                }
                "estimated-vf-fps" => {
                    st.stats.fps = format_fps_opt(data);
                    important = false;
                }
                "display-fps" => {
                    st.stats.display_fps = format_fps_opt(data);
                    important = false;
                }
                "cache-speed" => {
                    st.stats.cache_speed = format_cache_speed(data);
                    important = false;
                }
                "avsync" => {
                    st.stats.avsync = data.as_f64().map(|v| format!("{v:+.3} s"));
                    important = false;
                }
                "hwdec-current" => {
                    st.stats.hwdec = data.as_str().filter(|s| !s.is_empty()).map(|s| s.to_string());
                    important = false;
                }
                "video-bitrate" => {
                    st.stats.video_bitrate = format_bitrate_opt(data);
                    important = false;
                }
                "audio-bitrate" => {
                    st.stats.audio_bitrate = format_bitrate_opt(data);
                    important = false;
                }
                _ => {
                    important = false;
                }
            }
        }

        if important || last_emit.elapsed() >= Duration::from_millis(250) {
            last_emit = Instant::now();
            if let Ok(snap) = live.read() {
                let _ = app.emit("mpv-state", &*snap);
            }
        }
    }

    if ACTIVE_SESSION_ID.load(Ordering::SeqCst) == session_id {
        if let Ok(mut st) = live.write() {
            st.active = false;
        }
        let _ = app.emit("mpv-exited", json!({ "sessionId": session_id }));
    }
}

fn parse_track_list(data: &Value) -> (Vec<MpvTrackDto>, Vec<MpvTrackDto>) {
    let mut audio = Vec::new();
    let mut subs = Vec::new();
    let Some(arr) = data.as_array() else {
        return (audio, subs);
    };
    for item in arr {
        let Some(id) = item["id"].as_i64() else { continue };
        let Some(ttype) = item["type"].as_str() else { continue };
        if ttype != "audio" && ttype != "sub" {
            continue;
        }
        let title = item["title"].as_str().map(|s| s.to_string());
        let lang = item["lang"].as_str().map(|s| s.to_string());
        let codec = item["codec"].as_str().map(|s| s.to_string());
        let channels = item["audio-channels"].as_i64().or_else(|| item["demux-channel-count"].as_i64());
        let external = item["external"].as_bool().unwrap_or(false);
        let selected = item["selected"].as_bool().unwrap_or(false);
        let forced = item["forced"].as_bool().unwrap_or(false);
        let label = format_track_label(id, title.as_deref(), lang.as_deref(), channels, external, forced);
        let dto = MpvTrackDto {
            id,
            track_type: ttype.to_string(),
            label,
            title,
            lang,
            codec,
            channels,
            external,
            selected,
            forced,
        };
        if ttype == "audio" {
            audio.push(dto);
        } else {
            subs.push(dto);
        }
    }
    (audio, subs)
}

fn format_fps_opt(v: &Value) -> Option<String> {
    let f = v.as_f64()?;
    if f <= 0.0 {
        return None;
    }
    Some(format!("{f:.2} fps").replace(".00 fps", " fps"))
}

fn format_bitrate_opt(v: &Value) -> Option<String> {
    let bits = v.as_f64()?;
    if bits <= 0.0 {
        return None;
    }
    if bits >= 1_000_000.0 {
        Some(format!("{:.1} Mbit/s", bits / 1_000_000.0))
    } else {
        Some(format!("{:.0} kbit/s", bits / 1_000.0))
    }
}

fn format_cache_speed(v: &Value) -> Option<String> {
    let bps = v.as_f64()?;
    if bps <= 0.0 {
        return None;
    }
    if bps >= 1_048_576.0 {
        Some(format!("{:.1} Mo/s", bps / 1_048_576.0))
    } else {
        Some(format!("{:.0} Ko/s", bps / 1024.0))
    }
}

#[cfg(windows)]
fn current_monitor_hz() -> Option<i32> {
    use windows_sys::Win32::Graphics::Gdi::{EnumDisplaySettingsW, DEVMODEW, ENUM_CURRENT_SETTINGS};
    unsafe {
        let mut dm: DEVMODEW = std::mem::zeroed();
        dm.dmSize = std::mem::size_of::<DEVMODEW>() as u16;
        if EnumDisplaySettingsW(std::ptr::null(), ENUM_CURRENT_SETTINGS, &mut dm) != 0 {
            let hz = dm.dmDisplayFrequency as i32;
            if (23..=360).contains(&hz) {
                return Some(hz);
            }
        }
    }
    None
}

#[cfg(not(windows))]
fn current_monitor_hz() -> Option<i32> {
    None
}

// =========================================================================
// Win32 Embedded Video Host Window (--wid), Click-Through, Fullscreen & PiP
// =========================================================================

#[cfg(windows)]
const MPV_HOST_CLASS: &str = "MonCloudiMpvHostClass\0";

#[cfg(windows)]
unsafe extern "system" fn mpv_host_wndproc(
    hwnd: windows_sys::Win32::Foundation::HWND,
    msg: u32,
    wparam: windows_sys::Win32::Foundation::WPARAM,
    lparam: windows_sys::Win32::Foundation::LPARAM,
) -> windows_sys::Win32::Foundation::LRESULT {
    use windows_sys::Win32::UI::WindowsAndMessaging::{
        DefWindowProcW, SetCursor, WM_LBUTTONDBLCLK, WM_LBUTTONDOWN, WM_MOUSEWHEEL, WM_SETCURSOR,
    };
    match msg {
        WM_SETCURSOR => {
            if CURSOR_HIDDEN.load(Ordering::Relaxed) {
                SetCursor(std::ptr::null_mut());
                return 1;
            }
            DefWindowProcW(hwnd, msg, wparam, lparam)
        }
        WM_LBUTTONDOWN => {
            if let Some(app) = GLOBAL_APP.lock().ok().and_then(|g| g.clone()) {
                let _ = app.emit("mpv-video-click", json!({}));
                if let Some(win) = app.get_webview_window("main") {
                    let _ = win.set_focus();
                }
            }
            0
        }
        WM_LBUTTONDBLCLK => {
            if let Some(app) = GLOBAL_APP.lock().ok().and_then(|g| g.clone()) {
                let _ = app.emit("mpv-video-dblclick", json!({}));
            }
            0
        }
        WM_MOUSEWHEEL => {
            let delta = ((wparam >> 16) as u16) as i16;
            let step = if delta > 0 { 5 } else { -5 };
            if let Some(app) = GLOBAL_APP.lock().ok().and_then(|g| g.clone()) {
                let _ = app.emit("mpv-video-wheel", json!({ "delta": step }));
            }
            0
        }
        _ => DefWindowProcW(hwnd, msg, wparam, lparam),
    }
}

#[cfg(windows)]
fn ensure_host_class_registered() {
    use std::sync::Once;
    use windows_sys::Win32::Graphics::Gdi::{GetStockObject, BLACK_BRUSH};
    use windows_sys::Win32::System::LibraryLoader::GetModuleHandleW;
    use windows_sys::Win32::UI::WindowsAndMessaging::{
        LoadCursorW, RegisterClassW, CS_DBLCLKS, IDC_ARROW, WNDCLASSW,
    };
    static REG: Once = Once::new();
    REG.call_once(|| unsafe {
        let class_w: Vec<u16> = MPV_HOST_CLASS.encode_utf16().collect();
        let wc = WNDCLASSW {
            style: CS_DBLCLKS,
            lpfnWndProc: Some(mpv_host_wndproc),
            cbClsExtra: 0,
            cbWndExtra: 0,
            hInstance: GetModuleHandleW(std::ptr::null()),
            hIcon: std::ptr::null_mut(),
            hCursor: LoadCursorW(std::ptr::null_mut(), IDC_ARROW),
            hbrBackground: GetStockObject(BLACK_BRUSH),
            lpszMenuName: std::ptr::null(),
            lpszClassName: class_w.as_ptr(),
        };
        RegisterClassW(&wc);
    });
}

#[cfg(windows)]
async fn create_host_window_on_main(
    win: &WebviewWindow,
    parent_hwnd: isize,
    x: i32,
    y: i32,
    w: i32,
    h: i32,
) -> Result<isize, String> {
    let (tx, rx) = tokio::sync::oneshot::channel::<isize>();
    win.run_on_main_thread(move || {
        use windows_sys::Win32::System::LibraryLoader::GetModuleHandleW;
        use windows_sys::Win32::UI::WindowsAndMessaging::{
            CreateWindowExW, SetWindowPos, HWND_TOP, SWP_NOACTIVATE, SWP_SHOWWINDOW,
            WS_CHILD, WS_CLIPCHILDREN, WS_CLIPSIBLINGS, WS_VISIBLE,
        };
        ensure_host_class_registered();
        let class_w: Vec<u16> = MPV_HOST_CLASS.encode_utf16().collect();
        let hwnd = unsafe {
            CreateWindowExW(
                0,
                class_w.as_ptr(),
                std::ptr::null(),
                WS_CHILD | WS_VISIBLE | WS_CLIPCHILDREN | WS_CLIPSIBLINGS,
                x,
                y,
                w,
                h,
                parent_hwnd as _,
                std::ptr::null_mut(),
                GetModuleHandleW(std::ptr::null()),
                std::ptr::null(),
            )
        };
        if !hwnd.is_null() {
            unsafe {
                SetWindowPos(hwnd, HWND_TOP, x, y, w, h, SWP_NOACTIVATE | SWP_SHOWWINDOW);
            }
        }
        let _ = tx.send(hwnd as isize);
    })
    .map_err(|e| e.to_string())?;
    let hval = rx.await.map_err(|e| e.to_string())?;
    if hval == 0 {
        return Err("Impossible de créer le conteneur vidéo Win32".to_string());
    }
    Ok(hval)
}

#[cfg(windows)]
fn position_host_window(host_hwnd: isize, x: i32, y: i32, w: i32, h: i32, visible: bool) {
    use windows_sys::Win32::UI::WindowsAndMessaging::{
        SetWindowPos, ShowWindow, HWND_TOP, SWP_NOACTIVATE, SWP_SHOWWINDOW, SW_HIDE,
    };
    if host_hwnd == 0 {
        return;
    }
    unsafe {
        if !visible || w <= 2 || h <= 2 {
            ShowWindow(host_hwnd as _, SW_HIDE);
        } else {
            SetWindowPos(host_hwnd as _, HWND_TOP, x, y, w, h, SWP_NOACTIVATE | SWP_SHOWWINDOW);
        }
    }
}

#[cfg(windows)]
fn destroy_host_window(host_hwnd: isize) {
    use windows_sys::Win32::UI::WindowsAndMessaging::DestroyWindow;
    if host_hwnd != 0 {
        unsafe {
            DestroyWindow(host_hwnd as _);
        }
    }
}

#[cfg(windows)]
fn disable_mpv_inner_children(host_hwnd: isize, mpv_pid: u32) -> Vec<isize> {
    use windows_sys::Win32::Foundation::{BOOL, HWND, LPARAM};
    use windows_sys::Win32::UI::Input::KeyboardAndMouse::EnableWindow;
    use windows_sys::Win32::UI::WindowsAndMessaging::{EnumChildWindows, GetWindowThreadProcessId};

    struct Ctx {
        pid: u32,
        found: Vec<isize>,
    }
    unsafe extern "system" fn cb(hwnd: HWND, lparam: LPARAM) -> BOOL {
        let ctx = &mut *(lparam as *mut Ctx);
        let mut p: u32 = 0;
        GetWindowThreadProcessId(hwnd, &mut p);
        if p == ctx.pid {
            EnableWindow(hwnd, 0);
            let hv = hwnd as isize;
            if !ctx.found.contains(&hv) {
                ctx.found.push(hv);
            }
        }
        1
    }
    let mut ctx = Ctx {
        pid: mpv_pid,
        found: Vec::new(),
    };
    unsafe {
        EnumChildWindows(host_hwnd as _, Some(cb), (&mut ctx as *mut Ctx) as LPARAM);
    }
    ctx.found
}

#[cfg(windows)]
fn set_hwnds_enabled(hwnds: &[isize], enabled: bool) {
    use windows_sys::Win32::UI::Input::KeyboardAndMouse::EnableWindow;
    for &h in hwnds {
        if h != 0 {
            unsafe {
                EnableWindow(h as _, if enabled { 1 } else { 0 });
            }
        }
    }
}

#[cfg(windows)]
fn suspend_click_through_temporarily(hwnds: Vec<isize>) {
    if hwnds.is_empty() {
        return;
    }
    set_hwnds_enabled(&hwnds, true);
    tauri::async_runtime::spawn(async move {
        tokio::time::sleep(Duration::from_millis(450)).await;
        if ACTIVE_HOST_HWND.load(Ordering::SeqCst) != 0 {
            set_hwnds_enabled(&hwnds, false);
        }
    });
}

#[cfg(windows)]
fn spawn_cursor_poller(app: AppHandle, session_id: u64) {
    use windows_sys::Win32::Foundation::{POINT, RECT};
    use windows_sys::Win32::UI::WindowsAndMessaging::{GetCursorPos, GetForegroundWindow, GetWindowRect};

    tauri::async_runtime::spawn(async move {
        let mut last_x: i32 = i32::MIN;
        let mut last_y: i32 = i32::MIN;
        loop {
            tokio::time::sleep(Duration::from_millis(100)).await;
            if ACTIVE_SESSION_ID.load(Ordering::SeqCst) != session_id {
                break;
            }
            let main_h = ACTIVE_MAIN_HWND.load(Ordering::SeqCst);
            if main_h == 0 {
                continue;
            }
            let mut pt = POINT { x: 0, y: 0 };
            let mut rect = RECT { left: 0, top: 0, right: 0, bottom: 0 };
            let inside = unsafe {
                let fg = GetForegroundWindow() as isize;
                if fg != main_h {
                    false
                } else if GetCursorPos(&mut pt) != 0 && GetWindowRect(main_h as _, &mut rect) != 0 {
                    pt.x >= rect.left && pt.x <= rect.right && pt.y >= rect.top && pt.y <= rect.bottom
                } else {
                    false
                }
            };
            if !inside {
                continue;
            }
            if last_x == i32::MIN {
                last_x = pt.x;
                last_y = pt.y;
                continue;
            }
            let delta = (pt.x - last_x).abs() + (pt.y - last_y).abs();
            if delta >= 12 {
                last_x = pt.x;
                last_y = pt.y;
                let _ = app.emit("mpv-mouse-activity", json!({ "x": pt.x, "y": pt.y }));
            }
        }
    });
}

#[cfg(windows)]
fn save_win_state_if_needed(hwnd: isize) {
    use windows_sys::Win32::Foundation::RECT;
    use windows_sys::Win32::UI::WindowsAndMessaging::{
        GetWindowLongW, GetWindowRect, GWL_EXSTYLE, GWL_STYLE, WS_MAXIMIZE,
    };
    let Ok(mut guard) = SAVED_WINDOW_STATE.lock() else { return };
    if guard.is_some() {
        return;
    }
    unsafe {
        let style = GetWindowLongW(hwnd as _, GWL_STYLE);
        let ex_style = GetWindowLongW(hwnd as _, GWL_EXSTYLE);
        let mut rect = RECT { left: 0, top: 0, right: 0, bottom: 0 };
        GetWindowRect(hwnd as _, &mut rect);
        *guard = Some(WinSavedRect {
            style,
            ex_style,
            left: rect.left,
            top: rect.top,
            width: (rect.right - rect.left).max(640),
            height: (rect.bottom - rect.top).max(360),
            was_maximized: (style as u32 & WS_MAXIMIZE) != 0,
        });
    }
}

#[cfg(windows)]
fn win32_enter_fullscreen(hwnd: isize) {
    use windows_sys::Win32::Graphics::Gdi::{
        GetMonitorInfoW, MonitorFromWindow, MONITORINFO, MONITOR_DEFAULTTONEAREST,
    };
    use windows_sys::Win32::UI::WindowsAndMessaging::{
        GetWindowLongW, SetWindowLongW, SetWindowPos, GWL_EXSTYLE, GWL_STYLE, HWND_TOP,
        SWP_FRAMECHANGED, SWP_NOOWNERZORDER, SWP_SHOWWINDOW, WS_BORDER, WS_CAPTION, WS_DLGFRAME,
        WS_EX_CLIENTEDGE, WS_EX_DLGMODALFRAME, WS_EX_STATICEDGE, WS_EX_WINDOWEDGE, WS_MAXIMIZE,
        WS_MAXIMIZEBOX, WS_MINIMIZEBOX, WS_SYSMENU, WS_THICKFRAME,
    };
    save_win_state_if_needed(hwnd);
    unsafe {
        let style = GetWindowLongW(hwnd as _, GWL_STYLE) as u32;
        let ex_style = GetWindowLongW(hwnd as _, GWL_EXSTYLE) as u32;
        let hmon = MonitorFromWindow(hwnd as _, MONITOR_DEFAULTTONEAREST);
        let mut mi: MONITORINFO = std::mem::zeroed();
        mi.cbSize = std::mem::size_of::<MONITORINFO>() as u32;
        if GetMonitorInfoW(hmon, &mut mi) == 0 {
            return;
        }
        let rc = mi.rcMonitor;
        let fs_style = style
            & !(WS_CAPTION
                | WS_THICKFRAME
                | WS_MINIMIZEBOX
                | WS_MAXIMIZEBOX
                | WS_SYSMENU
                | WS_MAXIMIZE
                | WS_DLGFRAME
                | WS_BORDER);
        let fs_ex = ex_style
            & !(WS_EX_DLGMODALFRAME | WS_EX_CLIENTEDGE | WS_EX_STATICEDGE | WS_EX_WINDOWEDGE);
        SetWindowLongW(hwnd as _, GWL_STYLE, fs_style as i32);
        SetWindowLongW(hwnd as _, GWL_EXSTYLE, fs_ex as i32);
        SetWindowPos(
            hwnd as _,
            HWND_TOP,
            rc.left,
            rc.top,
            rc.right - rc.left,
            rc.bottom - rc.top,
            SWP_NOOWNERZORDER | SWP_FRAMECHANGED | SWP_SHOWWINDOW,
        );
    }
}

#[cfg(windows)]
fn win32_enter_pip(hwnd: isize) {
    use windows_sys::Win32::Graphics::Gdi::{
        GetMonitorInfoW, MonitorFromWindow, MONITORINFO, MONITOR_DEFAULTTONEAREST,
    };
    use windows_sys::Win32::UI::WindowsAndMessaging::{
        GetWindowLongW, SetWindowLongW, SetWindowPos, GWL_STYLE, HWND_TOPMOST, SWP_FRAMECHANGED,
        SWP_SHOWWINDOW, WS_CAPTION, WS_MAXIMIZE, WS_MAXIMIZEBOX, WS_MINIMIZEBOX, WS_SYSMENU,
        WS_THICKFRAME,
    };
    save_win_state_if_needed(hwnd);
    unsafe {
        let style = GetWindowLongW(hwnd as _, GWL_STYLE) as u32;
        let hmon = MonitorFromWindow(hwnd as _, MONITOR_DEFAULTTONEAREST);
        let mut mi: MONITORINFO = std::mem::zeroed();
        mi.cbSize = std::mem::size_of::<MONITORINFO>() as u32;
        if GetMonitorInfoW(hmon, &mut mi) == 0 {
            return;
        }
        let work = mi.rcWork;
        let pip_w = 500;
        let pip_h = 310;
        let pip_x = (work.right - pip_w - 24).max(work.left);
        let pip_y = (work.bottom - pip_h - 24).max(work.top);
        let pip_style = (style & !(WS_CAPTION | WS_MAXIMIZE | WS_MINIMIZEBOX | WS_MAXIMIZEBOX | WS_SYSMENU)) | WS_THICKFRAME;
        SetWindowLongW(hwnd as _, GWL_STYLE, pip_style as i32);
        SetWindowPos(
            hwnd as _,
            HWND_TOPMOST,
            pip_x,
            pip_y,
            pip_w,
            pip_h,
            SWP_FRAMECHANGED | SWP_SHOWWINDOW,
        );
    }
}

#[cfg(windows)]
fn win32_restore_window(hwnd: isize) {
    use windows_sys::Win32::UI::WindowsAndMessaging::{
        SetWindowLongW, SetWindowPos, ShowWindow, GWL_EXSTYLE, GWL_STYLE, HWND_NOTOPMOST,
        SWP_FRAMECHANGED, SWP_NOOWNERZORDER, SWP_SHOWWINDOW, SW_MAXIMIZE, WS_MAXIMIZE,
    };
    let prev = SAVED_WINDOW_STATE.lock().ok().and_then(|mut g| g.take());
    let Some(p) = prev else { return };
    unsafe {
        let restore_style = (p.style as u32) & !WS_MAXIMIZE;
        SetWindowLongW(hwnd as _, GWL_STYLE, restore_style as i32);
        SetWindowLongW(hwnd as _, GWL_EXSTYLE, p.ex_style);
        SetWindowPos(
            hwnd as _,
            HWND_NOTOPMOST,
            p.left,
            p.top,
            p.width,
            p.height,
            SWP_NOOWNERZORDER | SWP_FRAMECHANGED | SWP_SHOWWINDOW,
        );
        if p.was_maximized {
            ShowWindow(hwnd as _, SW_MAXIMIZE);
        }
    }
}

pub fn network_buffer_args(preset: &str, is_live: bool, live_buf: i64) -> Vec<String> {
    let lb = live_buf.clamp(2, 60);
    let mode = preset.trim().to_lowercase();
    let mut args = vec![
        "--cache=yes".to_string(),
        "--cache-pause=yes".to_string(),
        "--cache-pause-initial=yes".to_string(),
        "--network-timeout=20".to_string(),
        "--hls-bitrate=max".to_string(),
        "--demuxer-lavf-o-append=fflags=+discardcorrupt".to_string(),
        "--stream-lavf-o-append=reconnect=1".to_string(),
        "--stream-lavf-o-append=reconnect_streamed=1".to_string(),
        "--stream-lavf-o-append=reconnect_on_network_error=1".to_string(),
    ];

    if is_live {
        match mode.as_str() {
            "low" => {
                args.push(format!("--cache-pause-wait={}", lb.min(3)));
                args.push("--demuxer-max-bytes=48MiB".into());
                args.push("--demuxer-max-back-bytes=16MiB".into());
                args.push("--demuxer-readahead-secs=15".into());
                args.push("--demuxer-lavf-analyzeduration=0.5".into());
                args.push("--demuxer-lavf-probesize=500000".into());
                args.push("--stream-lavf-o-append=reconnect_delay_max=2".into());
            }
            "large" => {
                args.push(format!("--cache-pause-wait={}", lb.max(12)));
                args.push("--demuxer-max-bytes=512MiB".into());
                args.push("--demuxer-max-back-bytes=128MiB".into());
                args.push(format!("--demuxer-readahead-secs={}", (lb * 6).max(180)));
                args.push("--demuxer-lavf-analyzeduration=1.5".into());
                args.push("--demuxer-lavf-probesize=1500000".into());
                args.push("--stream-lavf-o-append=reconnect_delay_max=6".into());
            }
            _ => {
                args.push(format!("--cache-pause-wait={lb}"));
                args.push("--demuxer-max-bytes=256MiB".into());
                args.push("--demuxer-max-back-bytes=64MiB".into());
                args.push(format!("--demuxer-readahead-secs={}", (lb * 4).max(60)));
                args.push("--demuxer-lavf-analyzeduration=1.0".into());
                args.push("--demuxer-lavf-probesize=1000000".into());
                args.push("--stream-lavf-o-append=reconnect_delay_max=4".into());
            }
        }
    } else {
        match mode.as_str() {
            "low" => {
                args.push("--cache-secs=20".into());
                args.push("--cache-pause-wait=0.8".into());
                args.push("--demuxer-max-bytes=48MiB".into());
                args.push("--demuxer-max-back-bytes=16MiB".into());
                args.push("--demuxer-readahead-secs=15".into());
                args.push("--stream-lavf-o-append=reconnect_delay_max=2".into());
            }
            "large" => {
                args.push("--cache-secs=120".into());
                args.push("--cache-pause-wait=2.5".into());
                args.push("--demuxer-max-bytes=512MiB".into());
                args.push("--demuxer-max-back-bytes=128MiB".into());
                args.push("--demuxer-readahead-secs=120".into());
                args.push("--stream-lavf-o-append=reconnect_delay_max=5".into());
            }
            _ => {
                args.push("--cache-secs=45".into());
                args.push("--cache-pause-wait=1.5".into());
                args.push("--demuxer-max-bytes=128MiB".into());
                args.push("--demuxer-max-back-bytes=32MiB".into());
                args.push("--demuxer-readahead-secs=30".into());
                args.push("--stream-lavf-o-append=reconnect_delay_max=3".into());
            }
        }
        args.push("--stream-lavf-o-append=rw_timeout=15000000".into());
    }
    args
}

pub fn recordings_dir() -> PathBuf {
    if let Some(vid) = dirs::video_dir() {
        let target = vid.join("MonCloudi Recordings");
        if std::fs::create_dir_all(&target).is_ok() {
            return target;
        }
    }
    app_data_dir().join("recordings")
}

pub fn build_recording_filename(title: &str) -> String {
    let clean: String = title
        .chars()
        .map(|c| if c.is_alphanumeric() || c == '-' || c == '_' || c == ' ' { c } else { '_' })
        .collect::<String>()
        .trim()
        .replace(' ', "_");
    let stem = if clean.is_empty() {
        "MonCloudi_DVR".to_string()
    } else {
        clean.chars().take(48).collect()
    };
    let stamp = chrono::Local::now().format("%Y%m%d_%H%M%S");
    format!("{stem}_{stamp}.ts")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn generates_distinct_network_buffer_preset_args() {
        let low = network_buffer_args("low", true, 8);
        assert!(low.iter().any(|a| a == "--demuxer-max-bytes=48MiB"));
        assert!(low.iter().any(|a| a == "--cache-pause-wait=3"));

        let balanced = network_buffer_args("balanced", false, 8);
        assert!(balanced.iter().any(|a| a == "--demuxer-max-bytes=128MiB"));
        assert!(balanced.iter().any(|a| a == "--cache-secs=45"));

        let large = network_buffer_args("large", false, 8);
        assert!(large.iter().any(|a| a == "--demuxer-max-bytes=512MiB"));
        assert!(large.iter().any(|a| a == "--cache-secs=120"));
    }

    #[test]
    fn sanitizes_dvr_recording_filename() {
        let f = build_recording_filename("FR | Canal+ Foot: PSG / OM!");
        assert!(f.ends_with(".ts"));
        assert!(!f.contains(':'));
        assert!(!f.contains('/'));
        assert!(!f.contains('|'));
    }
}
