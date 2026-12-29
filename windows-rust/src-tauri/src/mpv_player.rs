use serde_json::{json, Value};
use std::collections::HashMap;
use std::fs::OpenOptions;
use std::io::{BufRead, BufReader, Write};
use std::path::PathBuf;
use std::process::{Child, Command, Stdio};
use std::sync::Arc;
use tokio::sync::Mutex;

#[derive(Debug, Default)]
struct MpvSession {
    child: Option<Child>,
    pipe_name: String,
    title: String,
    url: String,
}

pub struct MpvController {
    state: Mutex<MpvSession>,
}

impl MpvController {
    pub fn new() -> Arc<Self> {
        Arc::new(Self {
            state: Mutex::new(MpvSession::default()),
        })
    }

    pub fn find_mpv_executable() -> Option<PathBuf> {
        let mut candidates = Vec::new();
        if let Ok(exe) = std::env::current_exe() {
            if let Some(dir) = exe.parent() {
                candidates.push(dir.join("mpv").join("mpv.exe"));
                candidates.push(dir.join("mpv.exe"));
                // Dev workspace sibling (when running from windows-rust/src-tauri/target/release)
                for anc in dir.ancestors().take(6) {
                    candidates.push(anc.join("app-resources").join("windows").join("mpv").join("mpv.exe"));
                }
            }
        }
        if let Ok(cwd) = std::env::current_dir() {
            for anc in cwd.ancestors().take(5) {
                candidates.push(anc.join("app-resources").join("windows").join("mpv").join("mpv.exe"));
            }
        }
        for c in candidates {
            if c.is_file() {
                return Some(c);
            }
        }
        // Fallback to PATH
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
        &self,
        url: &str,
        title: &str,
        headers: &HashMap<String, String>,
        subtitles: &[String],
        resume_sec: f64,
        fullscreen: bool,
    ) -> Result<Value, String> {
        self.stop().await;
        let mpv_bin = Self::find_mpv_executable()
            .ok_or_else(|| "mpv.exe introuvable (placez mpv dans app-resources/windows/mpv/ ou le PATH)".to_string())?;
        let pid = std::process::id();
        let ts = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.as_millis())
            .unwrap_or(0);
        let pipe_name = format!(r"\\.\pipe\moncloudi-mpv-{pid}-{ts}");

        let mut cmd = Command::new(&mpv_bin);
        cmd.arg(format!("--input-ipc-server={pipe_name}"))
            .arg(format!("--force-media-title={title}"))
            .arg("--hwdec=auto-safe")
            .arg("--force-window=yes")
            .arg("--osc=yes")
            .arg("--cursor-autohide=5000")
            .arg("--osd-duration=2500")
            .arg("--keep-open=no");

        if fullscreen {
            cmd.arg("--fs=yes");
        }
        if resume_sec > 5.0 {
            cmd.arg(format!("--start={:.1}", resume_sec));
        }
        if let Some(ua) = headers.get("User-Agent").or_else(|| headers.get("user-agent")) {
            cmd.arg(format!("--user-agent={ua}"));
        }
        if let Some(ref_hdr) = headers.get("Referer").or_else(|| headers.get("referer")) {
            cmd.arg(format!("--referrer={ref_hdr}"));
        }
        let extra_hdrs: Vec<String> = headers
            .iter()
            .filter(|(k, _)| !k.eq_ignore_ascii_case("user-agent") && !k.eq_ignore_ascii_case("referer"))
            .map(|(k, v)| format!("{k}: {v}"))
            .collect();
        if !extra_hdrs.is_empty() {
            cmd.arg(format!("--http-header-fields={}", extra_hdrs.join(",")));
        }
        for sub in subtitles.iter().take(6) {
            if !sub.trim().is_empty() {
                cmd.arg(format!("--sub-file={}", sub.trim()));
            }
        }
        cmd.arg(url)
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null());

        let child = cmd.spawn().map_err(|e| format!("Échec lancement mpv : {e}"))?;
        let mut guard = self.state.lock().await;
        guard.child = Some(child);
        guard.pipe_name = pipe_name.clone();
        guard.title = title.to_string();
        guard.url = url.to_string();

        Ok(json!({
            "ok": true,
            "engine": "mpv",
            "pipe": pipe_name,
            "binary": mpv_bin.to_string_lossy()
        }))
    }

    pub async fn command(&self, cmd_args: Vec<Value>) -> Result<Value, String> {
        let pipe = {
            let guard = self.state.lock().await;
            if guard.pipe_name.is_empty() {
                return Err("mpv n'est pas actif".to_string());
            }
            guard.pipe_name.clone()
        };
        let payload = format!("{}\n", json!({ "command": cmd_args }));
        tokio::task::spawn_blocking(move || send_pipe_ipc(&pipe, &payload))
            .await
            .map_err(|e| e.to_string())?
    }

    pub async fn status(&self) -> Value {
        let mut guard = self.state.lock().await;
        let running = match guard.child.as_mut() {
            Some(c) => matches!(c.try_wait(), Ok(None)),
            None => false,
        };
        if !running {
            guard.child = None;
            return json!({ "active": false });
        }
        let pipe = guard.pipe_name.clone();
        let title = guard.title.clone();
        drop(guard);

        let pos = tokio::task::spawn_blocking({
            let p = pipe.clone();
            move || send_pipe_ipc(&p, "{\"command\":[\"get_property\",\"time-pos\"]}\n").ok()
        })
        .await
        .ok()
        .flatten()
        .and_then(|v| v["data"].as_f64())
        .unwrap_or(0.0);

        let dur = tokio::task::spawn_blocking({
            let p = pipe.clone();
            move || send_pipe_ipc(&p, "{\"command\":[\"get_property\",\"duration\"]}\n").ok()
        })
        .await
        .ok()
        .flatten()
        .and_then(|v| v["data"].as_f64())
        .unwrap_or(0.0);

        let paused = tokio::task::spawn_blocking(move || {
            send_pipe_ipc(&pipe, "{\"command\":[\"get_property\",\"pause\"]}\n").ok()
        })
        .await
        .ok()
        .flatten()
        .and_then(|v| v["data"].as_bool())
        .unwrap_or(false);

        json!({
            "active": true,
            "title": title,
            "positionSec": pos,
            "durationSec": dur,
            "paused": paused
        })
    }

    pub async fn stop(&self) {
        let mut guard = self.state.lock().await;
        if let Some(mut child) = guard.child.take() {
            let _ = child.kill();
            let _ = child.wait();
        }
        guard.pipe_name.clear();
        guard.title.clear();
        guard.url.clear();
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
