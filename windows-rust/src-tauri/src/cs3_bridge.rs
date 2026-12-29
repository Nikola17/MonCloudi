use reqwest::Client;
use serde_json::{json, Value};
use std::io::{BufRead, BufReader};
use std::path::PathBuf;
use std::process::{Child, Command, Stdio};
use std::sync::Arc;
use std::time::Duration;
use tokio::sync::Mutex;

use crate::storage::Storage;

/// On-demand lightweight CloudStream (.cs3) JVM worker bridge.
/// NEVER starts Java at startup — only spawns when the user has installed .cs3 plugins
/// and explicitly browses/searches/plays a CloudStream extension.
pub struct Cs3Bridge {
    http: Client,
    storage: Arc<Storage>,
    inner: Mutex<WorkerState>,
}

#[derive(Default)]
struct WorkerState {
    child: Option<Child>,
    base_url: Option<String>,
    token: Option<String>,
}

impl Cs3Bridge {
    pub fn new(http: Client, storage: Arc<Storage>) -> Arc<Self> {
        Arc::new(Self {
            http,
            storage,
            inner: Mutex::new(WorkerState::default()),
        })
    }

    pub async fn status(&self) -> Value {
        let settings = self.storage.get_settings().await;
        let installed = settings["installedPlugins"].as_array().cloned().unwrap_or_default();
        let guard = self.inner.lock().await;
        let running = guard.base_url.is_some();
        json!({
            "installedCount": installed.len(),
            "plugins": installed,
            "workerRunning": running,
            "baseUrl": guard.base_url
        })
    }

    async fn ensure_endpoint(&self) -> Result<(String, String), String> {
        let mut guard = self.inner.lock().await;
        if let (Some(url), Some(tok)) = (guard.base_url.clone(), guard.token.clone()) {
            // Verify alive
            let alive = match guard.child.as_mut() {
                Some(c) => matches!(c.try_wait(), Ok(None)),
                None => true,
            };
            if alive {
                return Ok((url, tok));
            }
            guard.child = None;
            guard.base_url = None;
            guard.token = None;
        }

        // 1. Reuse existing local Companion server on port 8787 if already running
        let settings = self.storage.get_settings().await;
        let comp_port = settings["companionPort"].as_u64().unwrap_or(8787);
        let comp_tok = settings["companionToken"].as_str().unwrap_or("").to_string();
        if !comp_tok.is_empty() {
            let candidate = format!("http://127.0.0.1:{comp_port}");
            if let Ok(r) = self
                .http
                .get(format!("{candidate}/api/bridge/providers"))
                .header("X-MonCloudi-Token", &comp_tok)
                .timeout(Duration::from_millis(800))
                .send()
                .await
            {
                if r.status().is_success() {
                    guard.base_url = Some(candidate.clone());
                    guard.token = Some(comp_tok.clone());
                    return Ok((candidate, comp_tok));
                }
            }
        }

        // 2. Otherwise spawn lightweight headless --cs3-worker on demand (only if installed .cs3 plugins exist)
        let installed = settings["installedPlugins"].as_array().map(|a| a.len()).unwrap_or(0);
        if installed == 0 {
            return Err("Aucune extension CloudStream (.cs3) installée".to_string());
        }

        let worker_exe = find_cs3_worker_exe()
            .ok_or_else(|| "Worker .cs3 non trouvé (lancez MonCloudi.exe --cs3-worker ou placez le worker à côté de l'app)".to_string())?;

        let mut cmd = Command::new(&worker_exe);
        cmd.arg("--cs3-worker")
            .arg("--port=8799")
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::null());
        #[cfg(windows)]
        {
            use std::os::windows::process::CommandExt;
            cmd.creation_flags(0x08000000);
        }
        let mut child = cmd
            .spawn()
            .map_err(|e| format!("Échec démarrage worker .cs3 : {e}"))?;

        let stdout = child.stdout.take().ok_or("stdout worker indisponible")?;
        let ready = tokio::task::spawn_blocking(move || {
            let mut reader = BufReader::new(stdout);
            let mut line = String::new();
            for _ in 0..40 {
                line.clear();
                match reader.read_line(&mut line) {
                    Ok(0) => break,
                    Ok(_) => {
                        let trimmed = line.trim();
                        if let Some(rest) = trimmed.strip_prefix("MONCLOUDI_CS3_READY ") {
                            let mut parts = rest.split_whitespace();
                            if let (Some(p), Some(t)) = (parts.next(), parts.next()) {
                                return Some((format!("http://127.0.0.1:{p}"), t.to_string()));
                            }
                        }
                    }
                    Err(_) => break,
                }
            }
            None
        })
        .await
        .ok()
        .flatten();

        match ready {
            Some((url, tok)) => {
                guard.child = Some(child);
                guard.base_url = Some(url.clone());
                guard.token = Some(tok.clone());
                Ok((url, tok))
            }
            None => {
                let _ = child.kill();
                Err("Le worker .cs3 n'a pas démarré à temps".to_string())
            }
        }
    }

    pub async fn get_json(&self, path_and_query: &str) -> Result<Value, String> {
        let (base, tok) = self.ensure_endpoint().await?;
        let url = format!("{base}{path_and_query}");
        let resp = self
            .http
            .get(&url)
            .header("X-MonCloudi-Token", &tok)
            .timeout(Duration::from_secs(28))
            .send()
            .await
            .map_err(|e| e.to_string())?;
        if !resp.status().is_success() {
            return Err(format!("Worker .cs3 HTTP {}", resp.status()));
        }
        resp.json::<Value>().await.map_err(|e| e.to_string())
    }

    pub async fn stop(&self) {
        let mut guard = self.inner.lock().await;
        if let Some(mut c) = guard.child.take() {
            let _ = c.kill();
            let _ = c.wait();
        }
        guard.base_url = None;
        guard.token = None;
    }
}

fn find_cs3_worker_exe() -> Option<PathBuf> {
    let mut candidates = Vec::new();
    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            candidates.push(dir.join("cs3-worker").join("MonCloudi.exe"));
            for anc in dir.ancestors().take(6) {
                candidates.push(anc.join("build").join("compose").join("binaries").join("main-release").join("app").join("MonCloudi").join("MonCloudi.exe"));
            }
        }
    }
    if let Ok(cwd) = std::env::current_dir() {
        for anc in cwd.ancestors().take(5) {
            candidates.push(anc.join("build").join("compose").join("binaries").join("main-release").join("app").join("MonCloudi").join("MonCloudi.exe"));
        }
    }
    candidates.into_iter().find(|p| p.is_file())
}
