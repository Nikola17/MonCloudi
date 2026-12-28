#!/usr/bin/env node
/**
 * Generates gitignored `tizen-tv/js/local-preset.js` from the local PC MonCloudi settings.json
 * so typing the hidden code `999999999` on Samsung Tizen TV installs all PC Stremio addons +
 * pairs the local PC Companion Bridge (exposing all PC CloudStream .cs3 extensions like
 * FrenchStreamProvider, Movix, FSTV) without EVER committing personal tokens to GitHub.
 */
import crypto from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const tizenDir = path.resolve(__dirname, '..');
const outPath = path.join(tizenDir, 'js', 'local-preset.js');

function defaultSettingsPath() {
  if (process.platform === 'win32') {
    const appData = process.env.APPDATA || path.join(os.homedir(), 'AppData', 'Roaming');
    return path.join(appData, 'MonCloudi', 'settings.json');
  }
  if (process.platform === 'darwin') {
    return path.join(os.homedir(), 'Library', 'Application Support', 'MonCloudi', 'settings.json');
  }
  return path.join(os.homedir(), '.config', 'MonCloudi', 'settings.json');
}

function detectLanIp() {
  const nets = os.networkInterfaces();
  const candidates = [];
  for (const [name, addrs] of Object.entries(nets)) {
    for (const a of addrs || []) {
      if (a.family !== 'IPv4' || a.internal) continue;
      if (a.address.startsWith('169.254.')) continue;
      const isPrivate = a.address.startsWith('192.168.') || a.address.startsWith('10.') || /^172\.(1[6-9]|2\d|3[01])\./.test(a.address);
      if (isPrivate) candidates.push({ name, address: a.address, prio: /wi-?fi|eth|wlan|en\d/i.test(name) ? 0 : 1 });
    }
  }
  candidates.sort((a, b) => a.prio - b.prio);
  return candidates[0]?.address || '127.0.0.1';
}

const settingsPath = process.argv[2] || defaultSettingsPath();
if (!fs.existsSync(settingsPath)) {
  console.error(`settings.json introuvable : ${settingsPath}`);
  process.exit(1);
}

const settings = JSON.parse(fs.readFileSync(settingsPath, 'utf8'));

// Ensure PC Companion Bridge is enabled with a secure token so Samsung TV can also use PC CloudStream extensions.
let settingsChanged = false;
if (!settings.companionToken || !String(settings.companionToken).trim()) {
  settings.companionToken = crypto.randomBytes(16).toString('hex');
  settingsChanged = true;
}
if (settings.companionEnabled !== true) {
  settings.companionEnabled = true;
  settingsChanged = true;
}
const port = Number(settings.companionPort) || 8787;
if (settingsChanged) {
  fs.writeFileSync(settingsPath, JSON.stringify(settings, null, 2) + '\n', 'utf8');
}

// Deduplicate Stremio addons by manifestUrl (preserving enabled state)
const seenStremio = new Set();
const stremioAddons = [];
for (const a of settings.stremioAddons || []) {
  const url = String(a?.manifestUrl || '').trim();
  if (!url) continue;
  const key = url.toLowerCase();
  if (seenStremio.has(key)) continue;
  seenStremio.add(key);
  stremioAddons.push({
    manifestUrl: url,
    name: String(a.name || '').trim() || 'Addon Stremio',
    enabled: a.enabled !== false
  });
}

const lanIp = detectLanIp();
const preset = {
  generatedAt: new Date().toISOString(),
  companionHostUrl: `http://${lanIp}:${port}`,
  companionToken: settings.companionToken,
  stremioAddons,
  iptvAccounts: (settings.iptvAccounts || []).filter((x) => x && x.enabled !== false),
  nuvioRepos: (settings.nuvioRepos || []).filter((x) => x && x.enabled !== false),
  mediaServerAccounts: (settings.mediaServerAccounts || []).filter((x) => x && x.enabled !== false),
  cloudstreamPlugins: (settings.installedPlugins || []).map((p) => p.name || p.internalName).filter(Boolean)
};

const js =
  '/* Auto-generated local TV preset (GITIGNORED — contains private PC addon tokens, never commit!) */\n' +
  'window.MonCloudiLocalPreset = ' + JSON.stringify(preset, null, 2) + ';\n';
fs.writeFileSync(outPath, js, 'utf8');

console.log(
  `Generated ${path.relative(path.resolve(tizenDir, '..'), outPath)}: ` +
  `${stremioAddons.length} Stremio addon(s), PC Bridge http://${lanIp}:${port} ` +
  `(${preset.cloudstreamPlugins.length} CloudStream extension(s): ${preset.cloudstreamPlugins.join(', ')})`
);
