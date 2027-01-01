use serde::{Deserialize, Serialize};
use serde_json::{json, Map, Value};
use std::collections::HashMap;
use std::fs;
use std::path::PathBuf;
use std::sync::Arc;
use std::time::{Instant, SystemTime, UNIX_EPOCH};
use tokio::sync::RwLock;

pub const APP_VERSION: &str = "5.0.1";

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct StremioAccount {
    #[serde(default)]
    pub email: String,
    #[serde(default)]
    pub auth_key: String,
    #[serde(default)]
    pub user_id: String,
    #[serde(default)]
    pub last_sync_at: i64,
    #[serde(flatten)]
    pub extra: HashMap<String, Value>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct StremioAddonEntry {
    pub manifest_url: String,
    #[serde(default)]
    pub name: String,
    #[serde(default = "default_true")]
    pub enabled: bool,
    #[serde(default)]
    pub from_account: bool,
    #[serde(flatten)]
    pub extra: HashMap<String, Value>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct IptvAccount {
    pub id: String,
    pub name: String,
    #[serde(default = "default_xtream")]
    pub kind: String,
    #[serde(alias = "type", default)]
    pub legacy_type: Option<String>,
    pub url: String,
    #[serde(default)]
    pub username: String,
    #[serde(default)]
    pub password: String,
    #[serde(default, alias = "mac")]
    pub mac_address: String,
    #[serde(default)]
    pub epg_url: String,
    #[serde(default)]
    pub hidden_keywords: String,
    #[serde(default = "default_true")]
    pub enabled: bool,
    #[serde(flatten)]
    pub extra: HashMap<String, Value>,
}

impl IptvAccount {
    pub fn effective_type(&self) -> &str {
        if let Some(ref lt) = self.legacy_type {
            if !lt.is_empty() {
                return lt.as_str();
            }
        }
        if !self.kind.is_empty() {
            return self.kind.as_str();
        }
        if !self.mac_address.trim().is_empty() {
            return "STALKER";
        }
        "XTREAM"
    }

    pub fn is_stalker(&self) -> bool {
        let t = self.effective_type();
        t.eq_ignore_ascii_case("STALKER") || t.eq_ignore_ascii_case("MINISTRA") || t.eq_ignore_ascii_case("MAG")
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq, Eq)]
#[serde(rename_all = "camelCase", default)]
pub struct ProgramReminder {
    pub id: String,
    pub title: String,
    pub channel_name: String,
    pub channel_url: String,
    pub start_ms: i64,
    pub stop_ms: i64,
    pub sport_event_id: Option<String>,
    pub notified: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq, Eq)]
#[serde(rename_all = "camelCase", default)]
pub struct TrackerAccount {
    pub provider: String,
    pub access_token: String,
    pub refresh_token: String,
    pub expires_at: i64,
    pub username: String,
    #[serde(default = "default_true")]
    pub enabled: bool,
    pub last_sync_at: i64,
    #[serde(default)]
    pub client_id: String,
    #[serde(default)]
    pub client_secret: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct AppSettingsV5 {
    #[serde(default = "default_stable")]
    pub update_channel: String,
    #[serde(default = "default_home")]
    pub startup_screen: String,
    #[serde(default = "default_true")]
    pub prefer_binge_group: bool,
    #[serde(default)]
    pub still_watching_episodes: u32,
    #[serde(default = "default_balanced")]
    pub network_buffer_preset: String,
    #[serde(default)]
    pub audio_delay_sec: f64,
    #[serde(default)]
    pub favorite_teams: Vec<String>,
    #[serde(default)]
    pub sports_anti_spoiler: bool,
    #[serde(default)]
    pub pinned_iptv_categories: Vec<String>,
    #[serde(default)]
    pub hidden_iptv_categories: Vec<String>,
    #[serde(default)]
    pub custom_channel_groups: HashMap<String, Vec<String>>,
    #[serde(default)]
    pub program_reminders: Vec<ProgramReminder>,
    #[serde(default)]
    pub trakt_account: Option<TrackerAccount>,
    #[serde(default)]
    pub simkl_account: Option<TrackerAccount>,
    #[serde(flatten)]
    pub extra: HashMap<String, Value>,
}

impl Default for AppSettingsV5 {
    fn default() -> Self {
        Self {
            update_channel: default_stable(),
            startup_screen: default_home(),
            prefer_binge_group: true,
            still_watching_episodes: 0,
            network_buffer_preset: default_balanced(),
            audio_delay_sec: 0.0,
            favorite_teams: Vec::new(),
            sports_anti_spoiler: false,
            pinned_iptv_categories: Vec::new(),
            hidden_iptv_categories: Vec::new(),
            custom_channel_groups: HashMap::new(),
            program_reminders: Vec::new(),
            trakt_account: None,
            simkl_account: None,
            extra: HashMap::new(),
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MediaServerAccount {
    pub id: String,
    pub name: String,
    #[serde(default = "default_plex")]
    pub kind: String,
    pub server_url: String,
    #[serde(default)]
    pub access_token: String,
    #[serde(default)]
    pub user_id: String,
    #[serde(default)]
    pub user_name: String,
    #[serde(default = "default_true")]
    pub enabled: bool,
    #[serde(flatten)]
    pub extra: HashMap<String, Value>,
}

impl MediaServerAccount {
    pub fn is_emby(&self) -> bool {
        self.kind.eq_ignore_ascii_case("EMBY")
    }

    pub fn is_jellyfin(&self) -> bool {
        self.kind.eq_ignore_ascii_case("JELLYFIN")
    }

    pub fn is_jellyfin_or_emby(&self) -> bool {
        self.is_jellyfin() || self.is_emby()
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct InstalledPluginEntry {
    pub internal_name: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub version: i32,
    #[serde(default)]
    pub url: String,
    #[serde(default)]
    pub description: Option<String>,
    #[serde(default)]
    pub language: Option<String>,
    #[serde(flatten)]
    pub extra: HashMap<String, Value>,
}

fn default_true() -> bool {
    true
}
fn default_xtream() -> String {
    "XTREAM".to_string()
}
fn default_plex() -> String {
    "PLEX".to_string()
}
fn default_stable() -> String {
    "stable".to_string()
}
fn default_home() -> String {
    "home".to_string()
}
fn default_balanced() -> String {
    "balanced".to_string()
}

pub fn app_data_dir() -> PathBuf {
    if let Ok(custom) = std::env::var("MONCLOUDI_HOME") {
        if !custom.trim().is_empty() {
            return PathBuf::from(custom);
        }
    }
    let base = dirs::data_dir().unwrap_or_else(|| PathBuf::from("."));
    base.join("MonCloudi")
}

pub fn default_settings_value() -> Value {
    json!({
        "stremioAddons": [],
        "stremioAccount": null,
        "iptvAccounts": [],
        "mediaServerAccounts": [],
        "nuvioRepos": [],
        "disabledNuvioPlugins": [],
        "installedPlugins": [],
        "repositories": [],
        "companionEnabled": false,
        "companionPort": 8787,
        "companionToken": "",
        "homeProvider": null,
        "language": "fr",
        "searchHistoryEnabled": true,
        "checkAppUpdates": true,
        "updateChannel": "stable",
        "startupScreen": "home",
        "preferBingeGroup": true,
        "stillWatchingEpisodes": 0,
        "networkBufferPreset": "balanced",
        "audioDelaySec": 0.0,
        "favoriteTeams": [],
        "sportsAntiSpoiler": false,
        "pinnedIptvCategories": [],
        "hiddenIptvCategories": [],
        "customChannelGroups": {},
        "programReminders": [],
        "traktAccount": null,
        "simklAccount": null,
        "traktClientId": "",
        "traktClientSecret": "",
        "simklClientId": "",
        "preferredQuality": null,
        "sourcePreferences": {
            "preferLocalServers": true,
            "preferredLanguages": ["VF", "VFF", "MULTI", "VOSTFR"],
            "excludeCamTs": true,
            "maxFileSizeGb": 0,
            "prefetchOnDetailsOpen": true
        },
        "autoPlayBestSource": true,
        "autoPlayNextEpisode": true,
        "resumePlayback": true,
        "fullscreen": false,
        "playerInWindow": true,
        "playbackSpeed": 1.0,
        "nightAudioMode": false,
        "autoFrameRate": false,
        "statsForNerds": false,
        "videoShaderPreset": "none",
        "skipIntroButton": true,
        "autoSkipIntro": false,
        "skip85Button": false,
        "liveBuffer": 8,
        "onlineSubtitles": true,
        "audioLanguages": "fr,fre,fra,french",
        "subtitleLanguages": "fr,fre,fra,french",
        "subtitleSize": 55,
        "subtitleColor": "#FFFFFF",
        "subtitleOutlineColor": "#000000",
        "subtitleOutlineSize": 3.0,
        "subtitleBackground": 0,
        "subtitlePosition": 100,
        "subtitleBold": false,
        "subtitleDelay": 0.0,
        "nsfw": false,
        "theme": "black",
        "primaryColor": "#3D50FA",
        "posterSize": 1,
        "showQualityBadge": true,
        "showScoreBadge": true,
        "showHero": true,
        "showCast": true,
        "ambientGlow": true,
        "showSourceSwitcher": false,
        "showClock": false,
        "randomButton": false,
        "confirmExit": false,
        "tmdbApiKey": "",
        "parentalPin": null,
        "profiles": [{
            "id": "default",
            "name": "Défaut",
            "color": "#3D50FA",
            "avatar": "classic_smile",
            "pin": null,
            "kids": false,
            "maxAge": 12,
            "blockUnrated": false
        }],
        "currentProfile": "default",
        "askProfileAtStartup": true,
        "firstLaunchDone": false
    })
}

pub fn default_library_value() -> Value {
    json!({
        "favorites": [],
        "history": [],
        "watched": {},
        "progress": {},
        "statuses": {},
        "collections": [],
        "playQueue": [],
        "channelFavorites": [],
        "searchHistory": [],
        "watchSecondsTotal": 0,
        "dailyWatchSeconds": {}
    })
}

fn merge_defaults(defaults: Value, loaded: Value) -> Value {
    match (defaults, loaded) {
        (Value::Object(mut def_map), Value::Object(loaded_map)) => {
            for (k, v) in loaded_map {
                def_map.insert(k, v);
            }
            // Ensure profiles is a non-empty array
            let need_default_profile = def_map
                .get("profiles")
                .and_then(|v| v.as_array())
                .map(|a| a.is_empty())
                .unwrap_or(true);
            if need_default_profile {
                if let Some(p) = default_settings_value().get("profiles").cloned() {
                    def_map.insert("profiles".to_string(), p);
                }
            }
            Value::Object(def_map)
        }
        (def, _) => def,
    }
}

pub struct Storage {
    pub root: PathBuf,
    pub settings: RwLock<Value>,
    pub started_at: Instant,
}

impl Storage {
    pub fn load() -> Arc<Self> {
        let root = app_data_dir();
        let _ = fs::create_dir_all(&root);
        let _ = fs::create_dir_all(root.join("profiles"));
        let settings_path = root.join("settings.json");
        let loaded = fs::read_to_string(&settings_path)
            .ok()
            .and_then(|txt| serde_json::from_str::<Value>(&txt).ok())
            .unwrap_or_else(|| Value::Object(Map::new()));
        let merged = merge_defaults(default_settings_value(), loaded);
        Arc::new(Self {
            root,
            settings: RwLock::new(merged),
            started_at: Instant::now(),
        })
    }

    pub async fn get_settings(&self) -> Value {
        self.settings.read().await.clone()
    }

    pub async fn save_settings(&self, patch_or_full: Value, is_patch: bool) -> Result<Value, String> {
        let next = {
            let mut guard = self.settings.write().await;
            if is_patch {
                if let (Value::Object(cur), Value::Object(patch)) = (&mut *guard, patch_or_full) {
                    for (k, v) in patch {
                        cur.insert(k, v);
                    }
                }
            } else {
                *guard = merge_defaults(default_settings_value(), patch_or_full);
            }
            guard.clone()
        };
        self.write_json_atomic(&self.root.join("settings.json"), &next)?;
        Ok(next)
    }

    fn library_path(&self, profile_id: &str) -> PathBuf {
        let clean: String = profile_id
            .chars()
            .map(|c| if c.is_ascii_alphanumeric() || c == '_' || c == '-' { c } else { '_' })
            .collect();
        if clean.is_empty() || clean == "default" {
            self.root.join("library.json")
        } else {
            self.root.join("profiles").join(format!("{clean}.json"))
        }
    }

    pub fn load_library(&self, profile_id: &str) -> Value {
        let path = self.library_path(profile_id);
        let raw = fs::read_to_string(&path)
            .ok()
            .and_then(|t| serde_json::from_str::<Value>(&t).ok())
            .unwrap_or_else(|| Value::Object(Map::new()));
        merge_defaults(default_library_value(), raw)
    }

    pub fn save_library(&self, profile_id: &str, lib: &Value) -> Result<(), String> {
        let path = self.library_path(profile_id);
        if let Some(parent) = path.parent() {
            let _ = fs::create_dir_all(parent);
        }
        self.write_json_atomic(&path, lib)
    }

    pub async fn export_backup(&self) -> Result<String, String> {
        let settings = self.get_settings().await;
        let mut libs = Map::new();
        if let Some(profiles) = settings.get("profiles").and_then(|v| v.as_array()) {
            for p in profiles {
                if let Some(pid) = p.get("id").and_then(|v| v.as_str()) {
                    libs.insert(pid.to_string(), self.load_library(pid));
                }
            }
        }
        let now_ms = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_millis() as i64)
            .unwrap_or(0);
        let payload = json!({
            "app": "MonCloudi",
            "version": APP_VERSION,
            "exportedAt": now_ms,
            "settings": settings,
            "libraries": Value::Object(libs)
        });
        serde_json::to_string_pretty(&payload).map_err(|e| e.to_string())
    }

    pub async fn import_backup(&self, raw_json: &str) -> Result<Value, String> {
        let parsed: Value = serde_json::from_str(raw_json).map_err(|e| format!("JSON invalide : {e}"))?;
        let settings = parsed
            .get("settings")
            .cloned()
            .ok_or_else(|| "Format de sauvegarde invalide (champ settings absent)".to_string())?;
        let saved = self.save_settings(settings, false).await?;
        if let Some(libs) = parsed.get("libraries").and_then(|v| v.as_object()) {
            for (pid, lib_val) in libs {
                self.save_library(pid, lib_val)?;
            }
        }
        Ok(saved)
    }

    fn write_json_atomic(&self, path: &PathBuf, value: &Value) -> Result<(), String> {
        let tmp = path.with_extension("json.tmp");
        let text = serde_json::to_string_pretty(value).map_err(|e| e.to_string())?;
        fs::write(&tmp, text.as_bytes()).map_err(|e| format!("Écriture échouée : {e}"))?;
        if path.exists() {
            let _ = fs::remove_file(path);
        }
        fs::rename(&tmp, path).map_err(|e| format!("Renommage échoué : {e}"))?;
        Ok(())
    }

    pub fn system_stats(&self) -> Value {
        let ram_mb = current_process_ram_mb();
        let uptime_ms = self.started_at.elapsed().as_millis() as u64;
        json!({
            "version": APP_VERSION,
            "engine": "Rust + Tauri v2 (WebView2)",
            "ramMb": ram_mb,
            "uptimeMs": uptime_ms,
            "dataDir": self.root.to_string_lossy()
        })
    }
}

#[cfg(windows)]
pub fn current_process_ram_mb() -> f64 {
    use std::mem::size_of;
    use windows_sys::Win32::System::ProcessStatus::{GetProcessMemoryInfo, PROCESS_MEMORY_COUNTERS};
    use windows_sys::Win32::System::Threading::GetCurrentProcess;
    unsafe {
        let mut pmc: PROCESS_MEMORY_COUNTERS = std::mem::zeroed();
        pmc.cb = size_of::<PROCESS_MEMORY_COUNTERS>() as u32;
        if GetProcessMemoryInfo(GetCurrentProcess(), &mut pmc, pmc.cb) != 0 {
            let mb = (pmc.WorkingSetSize as f64) / (1024.0 * 1024.0);
            return (mb * 10.0).round() / 10.0;
        }
    }
    0.0
}

#[cfg(not(windows))]
pub fn current_process_ram_mb() -> f64 {
    0.0
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn merges_defaults_while_preserving_unknown_fields() {
        let loaded = json!({
            "theme": "navy",
            "customKotlinField": 42,
            "profiles": []
        });
        let merged = merge_defaults(default_settings_value(), loaded);
        assert_eq!(merged["theme"], "navy");
        assert_eq!(merged["customKotlinField"], 42);
        assert_eq!(merged["profiles"].as_array().unwrap().len(), 1);
        assert_eq!(merged["updateChannel"], "stable");
        assert_eq!(merged["startupScreen"], "home");
        assert_eq!(merged["preferBingeGroup"], true);
        assert_eq!(merged["stillWatchingEpisodes"], 0);
        assert_eq!(merged["networkBufferPreset"], "balanced");
        assert_eq!(merged["audioDelaySec"], 0.0);
        assert_eq!(merged["sportsAntiSpoiler"], false);
    }

    #[test]
    fn v5_settings_and_stalker_account_backward_compatible() {
        let legacy_settings = json!({ "theme": "black", "language": "fr" });
        let parsed: AppSettingsV5 = serde_json::from_value(legacy_settings).unwrap();
        assert_eq!(parsed.update_channel, "stable");
        assert_eq!(parsed.startup_screen, "home");
        assert!(parsed.prefer_binge_group);
        assert_eq!(parsed.still_watching_episodes, 0);
        assert_eq!(parsed.network_buffer_preset, "balanced");
        assert!((parsed.audio_delay_sec - 0.0).abs() < f64::EPSILON);
        assert!(parsed.favorite_teams.is_empty());
        assert!(!parsed.sports_anti_spoiler);
        assert!(parsed.pinned_iptv_categories.is_empty());
        assert!(parsed.hidden_iptv_categories.is_empty());
        assert!(parsed.custom_channel_groups.is_empty());
        assert!(parsed.program_reminders.is_empty());
        assert!(parsed.trakt_account.is_none());
        assert!(parsed.simkl_account.is_none());

        let stalker_json = json!({
            "id": "st1",
            "name": "Portal MAG",
            "kind": "STALKER",
            "url": "http://portal.example.com/c/",
            "macAddress": "00:1A:79:12:34:56"
        });
        let st_acc: IptvAccount = serde_json::from_value(stalker_json).unwrap();
        assert!(st_acc.is_stalker());
        assert_eq!(st_acc.mac_address, "00:1A:79:12:34:56");

        let emby_json = json!({
            "id": "emby1",
            "name": "Mon Emby",
            "kind": "EMBY",
            "serverUrl": "http://192.168.1.10:8096"
        });
        let emby_acc: MediaServerAccount = serde_json::from_value(emby_json).unwrap();
        assert!(emby_acc.is_emby());
        assert!(emby_acc.is_jellyfin_or_emby());
    }
}
