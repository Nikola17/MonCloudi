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
const MediaServers = require('../js/media-servers.js');
const V4 = require('../js/nuvio-bridge.js');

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

test('maps Plex and Jellyfin Continue Watching episodes to parent shows and parses Plex markers', () => {
  const plexAcc = { id: 'p1', name: 'Maison', serverUrl: 'http://192.168.1.10:32400', accessToken: 'tok' };
  const plexEp = MediaServers.plexToItem(plexAcc, {
    type: 'episode', ratingKey: '999', grandparentRatingKey: '100', grandparentTitle: 'Andor', title: 'Ep 1', thumb: '/t.jpg'
  }, true);
  assert.equal(plexEp.type, 'series');
  assert.equal(plexEp.id, '100');
  assert.equal(plexEp.name, 'Andor');
  assert.equal(MediaServers.plexToItem(plexAcc, { type: 'episode', ratingKey: '999', grandparentRatingKey: '100' }, false), null);

  const markers = MediaServers.parsePlexMarkers({
    Marker: [
      { type: 'credits', startTimeOffset: 2400000, endTimeOffset: 2520000 },
      { type: 'intro', startTimeOffset: 30000, endTimeOffset: 95000 }
    ]
  });
  assert.equal(markers.length, 2);
  assert.equal(markers[0].kind, 'op');
  assert.equal(markers[0].start, 30);
  assert.equal(markers[1].kind, 'ed');

  const jfAcc = { id: 'j1', name: 'NAS', serverUrl: 'http://192.168.1.20:8096', accessToken: 'tok' };
  const jfEp = MediaServers.jfToItem(jfAcc, {
    Type: 'Episode', Id: 'ep1', SeriesId: 'ser1', SeriesName: 'Silo', Name: 'Pilot', ImageTags: { Primary: 'abc' }
  }, true);
  assert.equal(jfEp.type, 'series');
  assert.equal(jfEp.id, 'ser1');
  assert.equal(jfEp.name, 'Silo');
});

test('runs Nuvio CommonJS async scrapers natively in V8 and scores streams via SmartPicker', async () => {
  const script = `
    module.exports.getStreams = async function(tmdbId, mediaType, season, episode) {
      return {
        streams: [
          { name: 'Alpha', title: '4K Dolby Vision VF 8.5 Go', quality: '4K', url: 'https://cdn.example.com/a.m3u8' },
          { name: 'Beta', description: 'HDCAM VF', quality: 720, url: 'https://cdn.example.com/b.mp4' }
        ]
      };
    };
  `;
  const links = await V4.NuvioHub.runScript(script, '12345', 'movie', null, null);
  assert.equal(links.length, 2);
  assert.equal(links[0].quality, 2160);
  assert.ok(links[0].badges.some((b) => b.label === '4K UHD'));
  assert.ok(links[0].badges.some((b) => b.label === 'DOLBY VISION'));

  const plexLocal = { addonName: 'Plex · Direct Play', label: 'Plex · Direct Play · 1080p · VF · 4 Go', url: 'http://lan/m.mkv', quality: 1080, isLocalServer: true };
  const huge = { addonName: 'Stremio', label: 'Stremio · 2160p · VF · 45 GB', url: 'https://cdn/huge.mkv', quality: 2160 };
  const prefs = { preferLocalServers: true, preferredLanguages: ['VF', 'MULTI'], excludeCamTs: true, maxFileSizeGb: 15 };
  const sorted = V4.SmartPicker.sort([links[1], huge, links[0], plexLocal], prefs, null);
  assert.equal(sorted[0].url, plexLocal.url);
  assert.equal(sorted[1].url, links[0].url);
  assert.equal(sorted[sorted.length - 1].url, links[1].url);
});

test('matches Disney+ Hub studio aliases and Netflix Mood pills on TizenOS', () => {
  const pixar = V4.HUBS.find((h) => h.id === 'pixar');
  assert.equal(V4.hubMatches(pixar, 'Vice-Versa 2', 'Films'), true);
  assert.equal(V4.hubMatches(pixar, 'Dune', 'Films'), false);
  assert.equal(V4.moodMatches('masterpiece', { name: 'Interstellar', rating: 8.7, year: 2014 }), true);
  assert.equal(V4.moodMatches('vf', { name: 'Film Demo [VFF]' }), true);
  assert.equal(V4.moodMatches('vf', { name: 'Film Demo [VOSTFR]' }), false);
  assert.equal(V4.moodMatches('vostfr', { name: 'Anime [VOSTFR]' }), true);
});

test('filters Stremio error placeholder videos (error.mp4) in SmartPicker on TizenOS', () => {
  const errClip = {
    addonName: 'Stream-Fusion',
    label: '🚩 Stream-Fusion · Aucun résultat trouvé pour ce titre.',
    url: 'https://streamfusion.stremio-epsilon.ca/static/videos/error.mp4',
    quality: 1080
  };
  const realClip = {
    addonName: 'RealAddon',
    label: 'RealAddon · 1080p VF',
    url: 'https://cdn.example.com/stream.m3u8',
    quality: 1080
  };
  assert.equal(V4.SmartPicker.isErrorPlaceholder(errClip.label, errClip.url), true);
  assert.equal(V4.SmartPicker.isErrorPlaceholder(realClip.label, realClip.url), false);
  assert.equal(V4.SmartPicker.score(errClip), -500);
  const sorted = V4.SmartPicker.sort([errClip, realClip]);
  assert.equal(sorted.length, 1);
  assert.equal(sorted[0].url, realClip.url);
});

test('applies hidden 999999999 local preset cleanly (deduplicated Stremio addons + PC Bridge)', () => {
  const preset = {
    companionHostUrl: 'http://192.168.1.99:8787/',
    companionToken: 'demo-local-token',
    stremioAddons: [
      { manifestUrl: 'https://addon-a.example/manifest.json', name: 'Addon A', enabled: true },
      { manifestUrl: 'https://addon-b.example/manifest.json', name: 'Addon B', enabled: true }
    ]
  };
  const res = V4.SecretPreset.applyToStore(preset);
  assert.equal(res.ok, true);
  assert.equal(res.stremioCount, 2);
  assert.equal(res.hasBridge, true);
  assert.equal(Core.Store.settings.companionHostUrl, 'http://192.168.1.99:8787');
  assert.equal(Core.Store.settings.companionToken, 'demo-local-token');
  assert.ok(Core.Store.settings.stremioAddons.some((a) => a.manifestUrl === 'https://addon-a.example/manifest.json'));
  assert.ok(Core.Store.settings.stremioAddons.some((a) => a.manifestUrl === 'https://addon-b.example/manifest.json'));
});
