import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const tizenDir = path.resolve(__dirname, '..');
const require = createRequire(import.meta.url);

const QR = require('../js/qrcode.js');
const Avatars = require('../js/avatars.js');
const Core = require('../js/core.js');
const Stremio = require('../js/stremio.js');
const Iptv = require('../js/iptv.js');
const PlayerMod = require('../js/player.js');

test('has 1:1 Desktop PC parity constants (32 avatars, 6 themes, 10 accents, 7 languages)', () => {
  assert.equal(Avatars.all.length, 32);
  assert.equal(new Set(Avatars.all.map((a) => a.id)).size, 32);
  assert.equal(Core.Store.THEMES.length, 6);
  assert.equal(Core.Store.PRIMARY_CHOICES.length, 10);
  assert.equal(Core.Store.LANGUAGES.length, 7);
  assert.equal(Core.Store.LANGUAGES.find((l) => l.code === 'ar').rtl, true);
  assert.ok(Avatars.renderAvatarHtml('classic_smile', '#3D50FA', 'Alex', 64, 18).includes('<svg'));
});

test('generates valid QR code SVG for link.stremio.com pairing URLs', () => {
  const qr = QR.encode('https://link.stremio.com/ABCD');
  assert.ok(qr.size >= 21);
  assert.equal(qr.modules.length, qr.size);
  const svg = QR.renderSvg('https://link.stremio.com/ABCD', 220);
  assert.ok(svg.startsWith('<svg'));
  assert.ok(svg.includes('<rect'));
});

test('parses and merges Stremio account addon collection cleanly', () => {
  const sample = {
    result: {
      addons: [
        { transportUrl: 'https://v3-cinemeta.strem.io/manifest.json', manifest: { id: 'com.linvo.cinemeta', name: 'Cinemeta' } },
        { transportUrl: 'stremio://v3-cinemeta.strem.io/manifest.json', manifest: { id: 'com.linvo.cinemeta', name: 'Cinemeta Dup' } },
        { transportUrl: 'http://127.0.0.1:11470/local-addon/manifest.json', manifest: { id: 'org.stremio.local', name: 'Local' } },
        { transportUrl: 'stremio://open.example.com/addon', manifest: { id: 'org.open', name: 'Open Addon' } }
      ]
    }
  };
  const remote = Stremio.AccountClient.parseAddonCollection(sample);
  assert.equal(remote.length, 2);
  assert.equal(remote[1].manifestUrl, 'https://open.example.com/addon/manifest.json');

  const existing = [
    { manifestUrl: 'https://manual.example.com/manifest.json', name: 'Manual', enabled: true, fromAccount: false },
    { manifestUrl: 'https://v3-cinemeta.strem.io/manifest.json', name: 'Cinemeta', enabled: false, fromAccount: true },
    { manifestUrl: 'https://removed.example.com/manifest.json', name: 'Old', enabled: true, fromAccount: true }
  ];
  const merged = Stremio.AccountClient.mergeAddons(existing, remote);
  assert.equal(merged.merged.length, 3);
  assert.equal(merged.added, 1);
  assert.equal(merged.removed, 1);
  assert.equal(merged.merged.find((a) => a.name === 'Cinemeta').enabled, false);
  assert.equal(merged.merged.find((a) => a.name === 'Manual').fromAccount, false);
});

test('parses stream quality/badges and merges duplicate search results', () => {
  assert.equal(Stremio.parseQuality('Big Buck Bunny 2160p HDR10 MULTI 8.4 GB'), 2160);
  const badges = Stremio.parseStreamBadges('Sintel 1080p TRUEFRENCH 2.1 Go').map((b) => b.label);
  assert.ok(badges.includes('1080p'));
  assert.ok(badges.includes('VF'));

  const groups = Stremio.mergeSearchResults([
    { name: 'Sintel', year: 2010, type: 'movie', apiName: 'A', url: 'u1' },
    { name: 'Tears of Steel', year: 2012, type: 'movie', apiName: 'A', url: 'u2' },
    { name: 'Tears of Steel', year: 2012, type: 'movie', apiName: 'B', url: 'u3' }
  ]);
  assert.equal(groups.length, 2);
  assert.equal(groups[0][0].name, 'Tears of Steel');
  assert.equal(groups[0].length, 2);
});

test('parses M3U playlists, hidden keywords, XMLTV EPG timestamps, and SRT subtitles', () => {
  const m3u = [
    '#EXTM3U url-tvg="https://example.com/epg.xml"',
    '#EXTINF:-1 tvg-id="arte.fr" tvg-logo="https://ex/logo.png" group-title="France",Arte HD',
    'https://example.com/live/arte.m3u8',
    '#EXTINF:-1 tvg-id="de.1" group-title="Allemand",Test DE',
    'https://example.com/live/de.m3u8'
  ].join('\n');
  const parsed = Iptv.parseM3u(m3u, { name: 'IPTV', hiddenKeywords: 'DE, Allemand' });
  assert.equal(parsed.epgUrl, 'https://example.com/epg.xml');
  assert.equal(parsed.channels.length, 1);
  assert.equal(parsed.channels[0].name, 'Arte HD');

  const msTz = Iptv.parseXmlTvTimeMs('20261206183000 +0100');
  const msUtc = Iptv.parseXmlTvTimeMs('20261206173000');
  assert.equal(msTz, msUtc);

  const epg = Iptv.parseXmlTv('<tv><programme start="20261206180000 +0000" stop="20261206190000 +0000" channel="arte.fr"><title>Journal</title></programme></tv>');
  assert.equal(epg['arte.fr'].length, 1);
  assert.equal(epg['arte.fr'][0].title, 'Journal');

  const cues = PlayerMod.parseSrtOrVtt('1\n00:00:01,000 --> 00:00:04,500\nBonjour MonCloudi\n\n');
  assert.equal(cues.length, 1);
  assert.equal(cues[0].text, 'Bonjour MonCloudi');
});

test('validates Samsung Tizen config.xml manifest and semver comparison', () => {
  const cfg = fs.readFileSync(path.join(tizenDir, 'config.xml'), 'utf8');
  assert.ok(cfg.includes('<tizen:profile name="tv-samsung"/>'));
  assert.ok(cfg.includes('http://tizen.org/privilege/internet'));
  assert.ok(cfg.includes('http://tizen.org/privilege/tv.inputdevice'));
  assert.ok(cfg.includes('<access origin="*" subdomains="true"/>'));
  assert.equal(Core.isNewerVersion('3.9.0', '3.8.0'), true);
  assert.equal(Core.isNewerVersion('3.9.0', '3.9.0'), false);
});
