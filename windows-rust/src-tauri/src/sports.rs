use chrono::{DateTime, Utc};
use reqwest::Client;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::{HashMap, HashSet};
use std::sync::Arc;
use std::time::{Duration, Instant};
use tokio::sync::{RwLock, Semaphore};

const ESPN_SCOREBOARD_BASE: &str = "https://site.api.espn.com/apis/site/v2/sports";
const CACHE_TTL_SECS: u64 = 120;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SportLeague {
    pub id: String,
    pub label: String,
    pub short_label: String,
    pub sport_path: String,
    pub league_slug: String,
    pub icon: String,
    pub default_broadcasters: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MatchedSportChannel {
    pub id: String,
    pub name: String,
    pub group: String,
    pub url: String,
    pub fallback_url: Option<String>,
    pub logo: Option<String>,
    pub account_id: Option<String>,
    pub api_name: Option<String>,
    pub match_reason: String,
    pub score: i32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SportEvent {
    pub id: String,
    pub league_id: String,
    pub league_name: String,
    pub sport: String,
    pub name: String,
    pub short_name: String,
    pub date: String,
    pub start_ms: i64,
    pub status: String, // "live" | "scheduled" | "finished"
    pub status_detail: String,
    pub home_team: String,
    pub home_logo: Option<String>,
    pub home_score: Option<String>,
    pub away_team: String,
    pub away_logo: Option<String>,
    pub away_score: Option<String>,
    pub broadcasts: Vec<String>,
    pub venue: Option<String>,
    pub matched_channels: Vec<MatchedSportChannel>,
}

pub fn supported_leagues() -> Vec<SportLeague> {
    vec![
        SportLeague {
            id: "ligue1".into(),
            label: "Ligue 1".into(),
            short_label: "L1".into(),
            sport_path: "soccer".into(),
            league_slug: "fra.1".into(),
            icon: "⚽".into(),
            default_broadcasters: vec!["dazn".into(), "ligue 1".into(), "bein sports".into(), "canal+".into()],
        },
        SportLeague {
            id: "ucl".into(),
            label: "Ligue des Champions".into(),
            short_label: "LDC".into(),
            sport_path: "soccer".into(),
            league_slug: "uefa.champions".into(),
            icon: "🏆".into(),
            default_broadcasters: vec!["canal+ foot".into(), "canal+ live".into(), "canal+".into(), "bein sports".into(), "tnt sports".into()],
        },
        SportLeague {
            id: "epl".into(),
            label: "Premier League".into(),
            short_label: "PL".into(),
            sport_path: "soccer".into(),
            league_slug: "eng.1".into(),
            icon: "⚽".into(),
            default_broadcasters: vec!["canal+ foot".into(), "canal+".into(), "sky sports premier".into(), "sky sports".into(), "tnt sports".into()],
        },
        SportLeague {
            id: "laliga".into(),
            label: "LaLiga".into(),
            short_label: "LaLiga".into(),
            sport_path: "soccer".into(),
            league_slug: "esp.1".into(),
            icon: "⚽".into(),
            default_broadcasters: vec!["bein sports".into(), "movistar laliga".into(), "dazn laliga".into()],
        },
        SportLeague {
            id: "seriea".into(),
            label: "Serie A".into(),
            short_label: "Serie A".into(),
            sport_path: "soccer".into(),
            league_slug: "ita.1".into(),
            icon: "⚽".into(),
            default_broadcasters: vec!["dazn".into(), "bein sports".into(), "sky sport calcio".into(), "l'equipe".into()],
        },
        SportLeague {
            id: "bundesliga".into(),
            label: "Bundesliga".into(),
            short_label: "BL".into(),
            sport_path: "soccer".into(),
            league_slug: "ger.1".into(),
            icon: "⚽".into(),
            default_broadcasters: vec!["bein sports".into(), "sky sport bundesliga".into(), "dazn".into()],
        },
        SportLeague {
            id: "nba".into(),
            label: "NBA".into(),
            short_label: "NBA".into(),
            sport_path: "basketball".into(),
            league_slug: "nba".into(),
            icon: "🏀".into(),
            default_broadcasters: vec!["bein sports".into(), "nba tv".into(), "espn".into(), "tnt".into()],
        },
        SportLeague {
            id: "nhl".into(),
            label: "NHL".into(),
            short_label: "NHL".into(),
            sport_path: "hockey".into(),
            league_slug: "nhl".into(),
            icon: "🏒".into(),
            default_broadcasters: vec!["bein sports".into(), "nhl network".into(), "espn".into(), "sportsnet".into()],
        },
        SportLeague {
            id: "nfl".into(),
            label: "NFL".into(),
            short_label: "NFL".into(),
            sport_path: "football".into(),
            league_slug: "nfl".into(),
            icon: "🏈".into(),
            default_broadcasters: vec!["bein sports".into(), "dazn".into(), "nfl network".into(), "espn".into(), "l'equipe".into()],
        },
        SportLeague {
            id: "ufc".into(),
            label: "UFC".into(),
            short_label: "UFC".into(),
            sport_path: "mma".into(),
            league_slug: "ufc".into(),
            icon: "🥊".into(),
            default_broadcasters: vec!["rmc sport".into(), "ufc".into(), "tnt sports".into(), "espn".into()],
        },
        SportLeague {
            id: "f1".into(),
            label: "Formule 1".into(),
            short_label: "F1".into(),
            sport_path: "racing".into(),
            league_slug: "f1".into(),
            icon: "🏎️".into(),
            default_broadcasters: vec!["canal+ sport".into(), "canal+".into(), "sky sports f1".into(), "f1 tv".into(), "rtbf".into()],
        },
        SportLeague {
            id: "atp".into(),
            label: "Tennis ATP".into(),
            short_label: "ATP".into(),
            sport_path: "tennis".into(),
            league_slug: "atp".into(),
            icon: "🎾".into(),
            default_broadcasters: vec!["eurosport".into(), "bein sports".into(), "tennis channel".into(), "sky sports tennis".into()],
        },
    ]
}

struct CachedLeagueEvents {
    fetched_at: Instant,
    events: Vec<SportEvent>,
}

pub struct SportsEngine {
    http: Client,
    cache: RwLock<HashMap<String, CachedLeagueEvents>>,
}

impl SportsEngine {
    pub fn new(http: Client) -> Arc<Self> {
        Arc::new(Self {
            http,
            cache: RwLock::new(HashMap::new()),
        })
    }

    pub fn leagues_json() -> Value {
        serde_json::to_value(supported_leagues()).unwrap_or_else(|_| json!([]))
    }

    pub async fn fetch_scoreboard(
        &self,
        league_filter: Option<&str>,
        channels: &[Value],
        force: bool,
    ) -> Vec<SportEvent> {
        let all = supported_leagues();
        let target_leagues: Vec<SportLeague> = match league_filter.map(|s| s.trim().to_lowercase()) {
            Some(ref f) if !f.is_empty() && f != "all" && f != "favorites" => all
                .into_iter()
                .filter(|l| l.id.eq_ignore_ascii_case(f) || l.league_slug.eq_ignore_ascii_case(f))
                .collect(),
            _ => all,
        };

        let sem = Arc::new(Semaphore::new(6));
        let mut handles = Vec::new();
        for league in target_leagues {
            if !force {
                if let Some(entry) = self.cache.read().await.get(&league.id) {
                    if entry.fetched_at.elapsed() < Duration::from_secs(CACHE_TTL_SECS) {
                        let evs = entry.events.clone();
                        handles.push(tokio::spawn(async move { (league, evs, true) }));
                        continue;
                    }
                }
            }
            let http = self.http.clone();
            let permit_sem = sem.clone();
            handles.push(tokio::spawn(async move {
                let _permit = permit_sem.acquire_owned().await.ok();
                let url = format!(
                    "{ESPN_SCOREBOARD_BASE}/{}/{}/scoreboard",
                    league.sport_path, league.league_slug
                );
                let parsed = match http.get(&url).timeout(Duration::from_secs(12)).send().await {
                    Ok(resp) => match resp.json::<Value>().await {
                        Ok(json) => parse_espn_scoreboard(&json, &league),
                        Err(_) => Vec::new(),
                    },
                    Err(_) => Vec::new(),
                };
                (league, parsed, false)
            }));
        }

        let mut out = Vec::new();
        for h in handles {
            if let Ok((league, mut events, from_cache)) = h.await {
                if !from_cache {
                    self.cache.write().await.insert(
                        league.id.clone(),
                        CachedLeagueEvents {
                            fetched_at: Instant::now(),
                            events: events.clone(),
                        },
                    );
                }
                if !channels.is_empty() {
                    for ev in &mut events {
                        ev.matched_channels = match_channels_for_event(ev, &league, channels);
                    }
                }
                out.extend(events);
            }
        }

        // Live first, then upcoming (soonest first), then finished (most recent first)
        out.sort_by(|a, b| {
            let rank = |s: &str| match s {
                "live" => 0,
                "scheduled" => 1,
                _ => 2,
            };
            rank(&a.status)
                .cmp(&rank(&b.status))
                .then_with(|| {
                    if a.status == "finished" {
                        b.start_ms.cmp(&a.start_ms)
                    } else {
                        a.start_ms.cmp(&b.start_ms)
                    }
                })
        });
        out
    }
}

pub fn parse_espn_scoreboard(json: &Value, league: &SportLeague) -> Vec<SportEvent> {
    let mut events = Vec::new();
    let Some(arr) = json["events"].as_array() else {
        return events;
    };

    for ev in arr {
        let ev_id = ev["id"].as_str().unwrap_or("").to_string();
        let ev_name = ev["name"].as_str().unwrap_or("").to_string();
        let ev_short = ev["shortName"].as_str().unwrap_or(&ev_name).to_string();
        let ev_date = ev["date"].as_str().unwrap_or("").to_string();

        // Tennis / multi-grouping sports sometimes store matches inside groupings[].competitions
        let mut comps: Vec<&Value> = Vec::new();
        if let Some(c_arr) = ev["competitions"].as_array() {
            for c in c_arr {
                comps.push(c);
            }
        }
        if comps.is_empty() {
            if let Some(grps) = ev["groupings"].as_array() {
                for g in grps {
                    if let Some(gc) = g["competitions"].as_array() {
                        for c in gc.iter().take(12) {
                            comps.push(c);
                        }
                    }
                }
            }
        }

        if comps.is_empty() {
            continue;
        }

        // For UFC / F1 / single-card events, keep primary/main competitions (up to 6 for tennis/UFC, 1 for team sports)
        let max_comps = if league.sport_path == "tennis" || league.sport_path == "mma" {
            6
        } else {
            1
        };

        for (c_idx, comp) in comps.into_iter().take(max_comps).enumerate() {
            let comp_id = comp["id"]
                .as_str()
                .map(|s| format!("{}_{}", league.id, s))
                .unwrap_or_else(|| format!("{}_{}_{}", league.id, ev_id, c_idx));
            let date_str = comp["date"].as_str().unwrap_or(&ev_date).to_string();
            let start_ms = parse_iso_ms(&date_str).unwrap_or(0);

            let status_obj = if comp["status"].is_object() {
                &comp["status"]
            } else {
                &ev["status"]
            };
            let state = status_obj["type"]["state"].as_str().unwrap_or("pre");
            let status = match state {
                "in" => "live",
                "post" => "finished",
                _ => "scheduled",
            }
            .to_string();
            let status_detail = status_obj["type"]["shortDetail"]
                .as_str()
                .or_else(|| status_obj["type"]["detail"].as_str())
                .or_else(|| status_obj["type"]["description"].as_str())
                .unwrap_or("")
                .to_string();

            let broadcasts = extract_broadcasts(comp);
            let venue = comp["venue"]["fullName"]
                .as_str()
                .or_else(|| ev["venue"]["fullName"].as_str())
                .map(|s| s.to_string());

            let competitors = comp["competitors"].as_array().cloned().unwrap_or_default();
            let (home_team, home_logo, home_score, away_team, away_logo, away_score, display_name) =
                if competitors.len() >= 2 && league.sport_path != "racing" {
                    let home = competitors
                        .iter()
                        .find(|c| c["homeAway"].as_str() == Some("home"))
                        .unwrap_or(&competitors[0]);
                    let away = competitors
                        .iter()
                        .find(|c| c["homeAway"].as_str() == Some("away"))
                        .unwrap_or(&competitors[1]);
                    let (hn, hl) = extract_competitor_identity(home);
                    let (an, al) = extract_competitor_identity(away);
                    let hs = extract_score(home);
                    let a_sc = extract_score(away);
                    let name = if !hn.is_empty() && !an.is_empty() {
                        format!("{hn} vs {an}")
                    } else {
                        ev_name.clone()
                    };
                    (hn, hl, hs, an, al, a_sc, name)
                } else {
                    // F1 Grand Prix or individual event
                    let sess = comp["type"]["text"].as_str().unwrap_or("");
                    let label = if !sess.is_empty() && !ev_name.to_lowercase().contains(&sess.to_lowercase()) {
                        format!("{ev_name} · {sess}")
                    } else {
                        ev_name.clone()
                    };
                    let leader = competitors
                        .first()
                        .map(|c| extract_competitor_identity(c).0)
                        .unwrap_or_default();
                    let second = competitors
                        .get(1)
                        .map(|c| extract_competitor_identity(c).0)
                        .unwrap_or_default();
                    (
                        if !leader.is_empty() { leader } else { ev_short.clone() },
                        None,
                        None,
                        second,
                        None,
                        None,
                        label,
                    )
                };

            if display_name.trim().is_empty() {
                continue;
            }

            events.push(SportEvent {
                id: comp_id,
                league_id: league.id.clone(),
                league_name: league.label.clone(),
                sport: league.sport_path.clone(),
                name: display_name,
                short_name: ev_short.clone(),
                date: date_str,
                start_ms,
                status,
                status_detail,
                home_team,
                home_logo,
                home_score,
                away_team,
                away_logo,
                away_score,
                broadcasts,
                venue,
                matched_channels: Vec::new(),
            });
        }
    }

    events
}

fn extract_competitor_identity(comp: &Value) -> (String, Option<String>) {
    if comp["team"].is_object() {
        let name = comp["team"]["shortDisplayName"]
            .as_str()
            .or_else(|| comp["team"]["displayName"].as_str())
            .or_else(|| comp["team"]["name"].as_str())
            .unwrap_or("")
            .trim()
            .to_string();
        let logo = comp["team"]["logo"]
            .as_str()
            .filter(|s| s.starts_with("http"))
            .map(|s| s.to_string());
        return (name, logo);
    }
    if comp["athlete"].is_object() {
        let name = comp["athlete"]["shortName"]
            .as_str()
            .or_else(|| comp["athlete"]["displayName"].as_str())
            .or_else(|| comp["athlete"]["fullName"].as_str())
            .unwrap_or("")
            .trim()
            .to_string();
        let logo = comp["athlete"]["flag"]["href"]
            .as_str()
            .or_else(|| comp["athlete"]["headshot"]["href"].as_str())
            .filter(|s| s.starts_with("http"))
            .map(|s| s.to_string());
        return (name, logo);
    }
    (String::new(), None)
}

fn extract_score(comp: &Value) -> Option<String> {
    if let Some(s) = comp["score"].as_str().filter(|s| !s.trim().is_empty()) {
        return Some(s.trim().to_string());
    }
    if let Some(n) = comp["score"].as_i64() {
        return Some(n.to_string());
    }
    if let Some(dv) = comp["score"]["displayValue"].as_str().filter(|s| !s.trim().is_empty()) {
        return Some(dv.trim().to_string());
    }
    None
}

fn extract_broadcasts(comp: &Value) -> Vec<String> {
    let mut set = HashSet::new();
    let mut out = Vec::new();
    if let Some(arr) = comp["broadcasts"].as_array() {
        for b in arr {
            if let Some(names) = b["names"].as_array() {
                for n in names {
                    if let Some(s) = n.as_str().map(|s| s.trim()).filter(|s| !s.is_empty()) {
                        if set.insert(s.to_lowercase()) {
                            out.push(s.to_string());
                        }
                    }
                }
            }
        }
    }
    if let Some(arr) = comp["geoBroadcasts"].as_array() {
        for b in arr {
            if let Some(s) = b["media"]["shortName"].as_str().map(|s| s.trim()).filter(|s| !s.is_empty()) {
                if set.insert(s.to_lowercase()) {
                    out.push(s.to_string());
                }
            }
        }
    }
    out
}

pub fn parse_iso_ms(raw: &str) -> Option<i64> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    if let Ok(dt) = DateTime::parse_from_rfc3339(trimmed) {
        return Some(dt.timestamp_millis());
    }
    // ESPN sometimes omits seconds: "2026-05-14T19:00Z"
    if trimmed.len() == 17 && trimmed.ends_with('Z') {
        let with_secs = format!("{}:00Z", &trimmed[..16]);
        if let Ok(dt) = DateTime::parse_from_rfc3339(&with_secs) {
            return Some(dt.timestamp_millis());
        }
    }
    if let Ok(d) = chrono::NaiveDate::parse_from_str(&trimmed[..trimmed.len().min(10)], "%Y-%m-%d") {
        return d
            .and_hms_opt(12, 0, 0)
            .map(|ndt| DateTime::<Utc>::from_naive_utc_and_offset(ndt, Utc).timestamp_millis());
    }
    None
}

fn norm(s: &str) -> String {
    s.to_lowercase()
        .replace(['é', 'è', 'ê', 'ë'], "e")
        .replace(['à', 'â', 'ä'], "a")
        .replace(['î', 'ï'], "i")
        .replace(['ô', 'ö'], "o")
        .replace(['ù', 'û', 'ü'], "u")
        .replace('ç', "c")
}

/// Automatically matches an ESPN sport event to the best live IPTV channels in the user's playlists.
pub fn match_channels_for_event(
    event: &SportEvent,
    league: &SportLeague,
    channels: &[Value],
) -> Vec<MatchedSportChannel> {
    let home_norm = norm(&event.home_team);
    let away_norm = norm(&event.away_team);
    let league_norm = norm(&league.label);
    let broadcast_norms: Vec<String> = event.broadcasts.iter().map(|b| norm(b)).collect();
    let default_bc_norms: Vec<String> = league.default_broadcasters.iter().map(|b| norm(b)).collect();

    let mut matches: Vec<MatchedSportChannel> = Vec::new();
    let mut seen_urls = HashSet::new();

    for ch in channels {
        if ch["isRadio"].as_bool().unwrap_or(false) {
            continue;
        }
        let name = ch["name"].as_str().unwrap_or("").trim();
        let url = ch["url"].as_str().unwrap_or("").trim();
        if name.is_empty() || url.is_empty() {
            continue;
        }
        let group = ch["group"].as_str().unwrap_or("").trim();
        let ch_norm = norm(name);
        let grp_norm = norm(group);
        let combined = format!("{ch_norm} {grp_norm}");

        let mut score = 0i32;
        let mut reason = String::new();

        // 1. Direct event/team match (e.g. dedicated event/PPV channel "DAZN Live - PSG vs OM")
        let home_hit = home_norm.len() >= 3 && ch_norm.contains(&home_norm);
        let away_hit = away_norm.len() >= 3 && ch_norm.contains(&away_norm);
        if home_hit && away_hit {
            score += 140;
            reason = "Match direct".to_string();
        } else if home_hit || away_hit {
            score += 75;
            reason = "Équipe détectée".to_string();
        }

        // 2. Exact ESPN broadcast network match
        for bc in &broadcast_norms {
            if bc.len() >= 3 && ch_norm.contains(bc) {
                score += 95;
                if reason.is_empty() {
                    reason = format!("Diffuseur {}", bc.to_uppercase());
                }
                break;
            }
        }

        // 3. League name or default broadcaster heuristic
        if score == 0 {
            if ch_norm.contains(&league_norm) || (league.id == "f1" && ch_norm.contains("f1")) {
                score += 70;
                reason = league.label.clone();
            } else {
                for (idx, bc) in default_bc_norms.iter().enumerate() {
                    if ch_norm.contains(bc) {
                        score += 65 - (idx as i32 * 5).min(20);
                        reason = format!("Chaîne {}", bc.to_uppercase());
                        break;
                    }
                }
            }
        }

        if score <= 0 {
            continue;
        }

        // Language & quality preferences
        if combined.contains("fr") || combined.contains("france") || combined.contains("canal") || combined.contains("rmc") {
            score += 18;
        }
        if ch_norm.contains("4k") || ch_norm.contains("uhd") {
            score += 12;
        } else if ch_norm.contains("fhd") || ch_norm.contains("1080") {
            score += 8;
        } else if ch_norm.contains("hd") {
            score += 4;
        }
        if ch_norm.contains("sd") || ch_norm.contains("low") {
            score -= 8;
        }

        if seen_urls.insert(url.to_string()) {
            matches.push(MatchedSportChannel {
                id: ch["id"].as_str().unwrap_or(url).to_string(),
                name: name.to_string(),
                group: group.to_string(),
                url: url.to_string(),
                fallback_url: ch["fallbackUrl"].as_str().map(|s| s.to_string()),
                logo: ch["logo"].as_str().map(|s| s.to_string()),
                account_id: ch["accountId"].as_str().map(|s| s.to_string()),
                api_name: ch["apiName"].as_str().map(|s| s.to_string()),
                match_reason: reason,
                score,
            });
        }
    }

    matches.sort_by(|a, b| b.score.cmp(&a.score).then_with(|| a.name.cmp(&b.name)));
    matches.truncate(4);
    matches
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_espn_team_scoreboard_and_matches_iptv_channels() {
        let leagues = supported_leagues();
        assert_eq!(leagues.len(), 12);
        let l1 = leagues.iter().find(|l| l.id == "ligue1").unwrap();

        let sample = json!({
            "events": [{
                "id": "701234",
                "date": "2026-05-14T19:00Z",
                "name": "Paris Saint-Germain vs Olympique de Marseille",
                "shortName": "PSG vs OM",
                "competitions": [{
                    "id": "701234",
                    "date": "2026-05-14T19:00Z",
                    "status": {
                        "type": { "state": "in", "shortDetail": "64'" }
                    },
                    "broadcasts": [{ "names": ["DAZN 1", "beIN SPORTS 1"] }],
                    "venue": { "fullName": "Parc des Princes" },
                    "competitors": [
                        {
                            "homeAway": "home",
                            "score": "2",
                            "team": { "displayName": "Paris Saint-Germain", "shortDisplayName": "PSG", "logo": "https://a.espncdn.com/psg.png" }
                        },
                        {
                            "homeAway": "away",
                            "score": "1",
                            "team": { "displayName": "Olympique de Marseille", "shortDisplayName": "Marseille", "logo": "https://a.espncdn.com/om.png" }
                        }
                    ]
                }]
            }]
        });

        let mut events = parse_espn_scoreboard(&sample, l1);
        assert_eq!(events.len(), 1);
        let ev = &mut events[0];
        assert_eq!(ev.status, "live");
        assert_eq!(ev.home_team, "PSG");
        assert_eq!(ev.home_score.as_deref(), Some("2"));
        assert_eq!(ev.away_team, "Marseille");
        assert_eq!(ev.away_score.as_deref(), Some("1"));
        assert_eq!(ev.status_detail, "64'");
        assert!(ev.start_ms > 0);

        let channels = vec![
            json!({"id": "1", "name": "FR | TF1 FHD", "group": "France", "url": "http://ex/tf1.m3u8"}),
            json!({"id": "2", "name": "FR | DAZN 1 FHD", "group": "FR Sports", "url": "http://ex/dazn1.m3u8"}),
            json!({"id": "3", "name": "FR | PPV PSG vs Marseille 4K", "group": "Events", "url": "http://ex/ppv.m3u8"}),
            json!({"id": "4", "name": "FR | beIN SPORTS 1 HD", "group": "FR Sports", "url": "http://ex/bein1.m3u8"}),
            json!({"id": "5", "name": "RMC Radio", "group": "Radio", "url": "http://ex/radio.mp3", "isRadio": true}),
        ];

        ev.matched_channels = match_channels_for_event(ev, l1, &channels);
        assert_eq!(ev.matched_channels.len(), 3);
        assert_eq!(ev.matched_channels[0].name, "FR | PPV PSG vs Marseille 4K");
        assert_eq!(ev.matched_channels[1].name, "FR | DAZN 1 FHD");
        assert!(!ev.matched_channels.iter().any(|c| c.name.contains("TF1")));
        assert!(!ev.matched_channels.iter().any(|c| c.name.contains("Radio")));
    }

    #[test]
    fn parses_f1_event_without_home_away_scores() {
        let leagues = supported_leagues();
        let f1 = leagues.iter().find(|l| l.id == "f1").unwrap();
        let sample = json!({
            "events": [{
                "id": "6001",
                "date": "2026-05-24T13:00:00Z",
                "name": "Monaco Grand Prix",
                "shortName": "Monaco GP",
                "competitions": [{
                    "id": "6001-race",
                    "type": { "text": "Race" },
                    "date": "2026-05-24T13:00:00Z",
                    "status": { "type": { "state": "pre", "shortDetail": "Dim 15:00" } },
                    "broadcasts": [{ "names": ["Canal+"] }],
                    "competitors": []
                }]
            }]
        });
        let events = parse_espn_scoreboard(&sample, f1);
        assert_eq!(events.len(), 1);
        assert_eq!(events[0].status, "scheduled");
        assert!(events[0].name.contains("Monaco Grand Prix"));
        assert!(events[0].name.contains("Race"));
    }
}
