/* Native V8 Nuvio JS Engine, Smart Source Picker, TechBadges, Hubs/Moods, HomeCache SWR & PC Bridge LAN Client for Samsung TizenOS */
(function (root) {
  'use strict';

  /* ---- 1. Smart Source Picker & TechBadges (1:1 PC parity) ---- */
  var CAM_TS_RX = /\b(cam|camrip|hdcam|hdts|hdtc|telesync|telecine|tc|dvdscr|scr|workprint)\b/i;
  var SIZE_RX = /\b(\d+(?:[.,]\d+)?)\s*(gb|go|mb|mo)\b/i;
  var ERR_PLACEHOLDER_URL_RX = /(\/static\/videos\/error|\/error\.(mp4|mkv|webm|m3u8)|no[_-]?result|not[_-]?found\.(mp4|m3u8)|placeholder\.(mp4|m3u8))/i;
  var ERR_PLACEHOLDER_TITLE_RX = /(aucun r[ée]sultat|no results? found|no streams? found|aucune source|invalid api key|api key invalid|cl[ée] api invalide|abonnement expir[ée]|subscription expired|rate limit|erreur de configuration|compte non configur[ée]|error\.mp4)/i;

  function isErrorPlaceholder(label, url) {
    return ERR_PLACEHOLDER_URL_RX.test(String(url || '')) || ERR_PLACEHOLDER_TITLE_RX.test(String(label || ''));
  }

  function parseQuality(val, fallbackText) {
    if (typeof val === 'number' && val > 0) return val;
    var text = (String(val || '') + ' ' + String(fallbackText || '')).toLowerCase();
    if (/2160|4k|uhd/.test(text)) return 2160;
    if (/1440|2k/.test(text)) return 1440;
    if (/1080|fhd/.test(text)) return 1080;
    if (/720/.test(text)) return 720;
    if (/480/.test(text)) return 480;
    return 0;
  }

  function fileSizeGb(text) {
    var m = String(text || '').match(SIZE_RX);
    if (!m) return null;
    var v = parseFloat(m[1].replace(',', '.'));
    if (isNaN(v)) return null;
    return /^g/i.test(m[2]) ? v : v / 1024;
  }

  function extractTechBadges(text) {
    var s = String(text || '');
    var defs = [
      [/\b(2160p?|4k|uhd)\b/i, '4K UHD', 'tag-gold'],
      [/\b(dolby[ ._-]?vision|dovi|dv)\b/i, 'DOLBY VISION', 'tag-gold'],
      [/\b(hdr10\+|hdr10|hdr)\b/i, 'HDR', 'tag-gold'],
      [/\b(atmos)\b/i, 'ATMOS', 'tag-stremio'],
      [/\b(5\.1|dd\+|eac3|truehd|dts)\b/i, '5.1', 'tag-stremio'],
      [/\b(direct[ ._-]?play)\b/i, 'DIRECT PLAY', 'tag-ok'],
      [/\b(multi)\b/i, 'MULTI', 'tag-stremio'],
      [/\b(vff|vfq|vf|truefrench)\b/i, 'VF', 'tag-ok'],
      [/\b(vostfr|vost)\b/i, 'VOSTFR', 'tag-iptv']
    ];
    var out = [];
    for (var i = 0; i < defs.length && out.length < 5; i++) {
      if (defs[i][0].test(s)) out.push({ label: defs[i][1], cls: defs[i][2] });
    }
    return out;
  }

  var SmartPicker = {
    parseQuality: parseQuality,
    fileSizeGb: fileSizeGb,
    extractTechBadges: extractTechBadges,
    isErrorPlaceholder: isErrorPlaceholder,

    isLocalServer: function (s) {
      var n = String((s && (s.label || s.name || s.addonName)) || '');
      return !!(s && s.isLocalServer) || /^Plex ·|^Jellyfin ·/.test(n);
    },

    score: function (stream, prefs, qualityCap) {
      var p = prefs || { preferLocalServers: true, preferredLanguages: ['VF', 'VFF', 'MULTI', 'VOSTFR'], excludeCamTs: true, maxFileSizeGb: 0 };
      var label = String((stream && (stream.label || stream.name || '')) + ' ' + ((stream && stream.description) || ''));
      if (isErrorPlaceholder(label, stream && stream.url)) return -500;
      var sc = 0;
      if (stream && stream.isTorrentOnly) sc -= 200;
      if (p.preferLocalServers !== false && this.isLocalServer(stream)) sc += 100;
      var langs = p.preferredLanguages || ['VF', 'VFF', 'MULTI', 'VOSTFR'];
      for (var i = 0; i < langs.length; i++) {
        if (langs[i] && new RegExp('\\b' + langs[i].replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + '\\b', 'i').test(label)) {
          sc += Math.max(25, 40 - i * 5);
          break;
        }
      }
      var rank = (stream && stream.quality > 0) ? stream.quality : (parseQuality(null, label) || 719);
      var target = Math.max(144, qualityCap || 2160);
      sc += rank >= target ? 30 : Math.min(29, Math.floor((rank * 30) / target));
      if (p.excludeCamTs !== false && CAM_TS_RX.test(label)) sc -= 100;
      if (p.maxFileSizeGb && p.maxFileSizeGb > 0) {
        var gb = fileSizeGb(label);
        if (gb !== null && gb > p.maxFileSizeGb) sc -= 80;
      }
      sc += Math.floor(rank / 100);
      return sc;
    },

    sort: function (streams, prefs, qualityCap) {
      var self = this;
      var seen = {};
      return (streams || []).filter(function (s) {
        if (!s) return false;
        var lbl = String((s.label || s.name || '') + ' ' + (s.description || ''));
        if (isErrorPlaceholder(lbl, s.url)) return false;
        var k = s.url || (s.addonName + '|' + s.name);
        if (seen[k]) return false;
        seen[k] = true;
        return true;
      }).sort(function (a, b) {
        var aOk = !qualityCap || ((a.quality || 719) <= qualityCap) ? 1 : 0;
        var bOk = !qualityCap || ((b.quality || 719) <= qualityCap) ? 1 : 0;
        if (aOk !== bOk) return bOk - aOk;
        return self.score(b, prefs, qualityCap) - self.score(a, prefs, qualityCap);
      });
    }
  };

  /* ---- 2. Native V8 Nuvio JS Plugins Engine ---- */
  var NuvioHub = {
    cache: {},
    errors: {},

    normalize: function (url) {
      var t = String(url || '').trim().replace(/\/+$/, '');
      return /\.json$/i.test(t) ? t : (t + '/manifest.json');
    },

    fetchRepo: function (repoUrl) {
      var self = this;
      var manifestUrl = this.normalize(repoUrl);
      return fetch(manifestUrl).then(function (r) {
        if (!r.ok) throw new Error('HTTP ' + r.status);
        return r.json();
      }).then(function (rootObj) {
        var entries = Array.isArray(rootObj) ? rootObj : (rootObj.providers || rootObj.plugins || rootObj.scrapers || []);
        if (!entries.length) throw new Error('Aucun plugin trouvé dans ce dépôt');
        return Promise.all(entries.map(function (e) {
          var ep = e.entry || e.url || e.file || e.script;
          if (!ep) return null;
          var entryUrl;
          try { entryUrl = new URL(ep, manifestUrl).href; } catch (err) { entryUrl = ep; }
          return fetch(entryUrl).then(function (sr) { return sr.ok ? sr.text() : ''; }).then(function (script) {
            if (!script || !script.trim()) return null;
            var types = Array.isArray(e.types) ? e.types : (e.type ? [e.type] : []);
            return {
              repoUrl: manifestUrl,
              id: String(e.id || e.name || ep),
              key: manifestUrl + '|' + String(e.id || e.name || ep),
              name: String(e.name || e.id || ep),
              entryUrl: entryUrl,
              types: types.map(function (x) { return String(x).toLowerCase(); }),
              script: script
            };
          }).catch(function () { return null; });
        })).then(function (plugins) {
          var valid = plugins.filter(Boolean);
          if (!valid.length) throw new Error('Aucun script téléchargé');
          self.cache[manifestUrl] = valid;
          delete self.errors[manifestUrl];
          return valid;
        });
      });
    },

    syncAll: function (repos) {
      var self = this;
      var list = (repos || []).filter(function (r) { return r && r.enabled !== false && r.url; });
      return Promise.all(list.map(function (r) {
        return self.fetchRepo(r.url).catch(function (e) { self.errors[self.normalize(r.url)] = e.message; return []; });
      }));
    },

    /** Executes a Nuvio JS scraper natively in V8 (supports async/await, CommonJS module.exports, string quality). */
    runScript: function (script, tmdbId, mediaType, season, episode, fetchImpl) {
      var customFetch = fetchImpl || (typeof fetch !== 'undefined' ? fetch : null);
      return new Promise(function (resolve) {
        var settled = false;
        var timer = setTimeout(function () { if (!settled) { settled = true; resolve([]); } }, 14000);
        try {
          var mod = { exports: {} };
          var wrapper = new Function(
            'module', 'exports', 'fetch', 'console',
            script + '\n;return (typeof getStreams === "function") ? getStreams : ' +
            '(module && module.exports && typeof module.exports.getStreams === "function") ? module.exports.getStreams : ' +
            '(module && typeof module.exports === "function") ? module.exports : ' +
            '(exports && typeof exports.getStreams === "function") ? exports.getStreams : null;'
          );
          var safeConsole = { log: function () {}, warn: function () {}, error: function () {} };
          var fn = wrapper(mod, mod.exports, customFetch, safeConsole);
          if (typeof fn !== 'function') { clearTimeout(timer); settled = true; resolve([]); return; }
          Promise.resolve(fn(String(tmdbId), String(mediaType), season || null, episode || null)).then(function (res) {
            clearTimeout(timer);
            if (settled) return;
            settled = true;
            var arr = Array.isArray(res) ? res : (res && Array.isArray(res.streams) ? res.streams : []);
            var mapped = arr.filter(function (s) { return s && s.url && /^https?:/i.test(s.url); }).map(function (s) {
              var combined = [s.name, s.title || s.description].filter(Boolean).join(' · ').replace(/\n/g, ' ');
              var q = parseQuality(s.quality, combined);
              return {
                addonName: 'Nuvio',
                name: combined || 'Nuvio',
                label: 'Nuvio · ' + (combined || 'Stream'),
                description: combined,
                url: s.url,
                quality: q,
                headers: s.headers || (s.behaviorHints && s.behaviorHints.proxyHeaders && s.behaviorHints.proxyHeaders.request) || {},
                badges: extractTechBadges(combined)
              };
            });
            resolve(mapped);
          }).catch(function () { clearTimeout(timer); if (!settled) { settled = true; resolve([]); } });
        } catch (e) {
          clearTimeout(timer);
          if (!settled) { settled = true; resolve([]); }
        }
      });
    },

    resolveFor: function (item, season, episode) {
      var Store = root.MonCloudiCore.Store;
      var repos = (Store.settings.nuvioRepos || []).filter(function (r) { return r.enabled !== false; });
      if (!repos.length) return Promise.resolve([]);
      var disabled = Store.settings.disabledNuvioPlugins || [];
      var plugins = [];
      repos.forEach(function (r) {
        (NuvioHub.cache[NuvioHub.normalize(r.url)] || []).forEach(function (p) {
          if (disabled.indexOf(p.key) < 0) plugins.push(p);
        });
      });
      if (!plugins.length) return Promise.resolve([]);
      var isSeries = item.type === 'series' || item.type === 'anime' || season != null;
      var mediaType = isSeries ? 'tv' : 'movie';
      var cinType = isSeries ? 'series' : 'movie';
      var imdbMatch = String(item.id || item.url || '').match(/tt\d{5,}/);
      var imdbP = imdbMatch
        ? Promise.resolve(imdbMatch[0])
        : fetch('https://v3-cinemeta.strem.io/catalog/' + cinType + '/top/search=' + encodeURIComponent(item.name || '') + '.json')
            .then(function (r) { return r.ok ? r.json() : null; })
            .then(function (d) { return d && d.metas && d.metas[0] && /^tt/.test(d.metas[0].id) ? d.metas[0].id : null; })
            .catch(function () { return null; });
      return imdbP.then(function (imdb) {
        if (!imdb) return [];
        return fetch('https://v3-cinemeta.strem.io/meta/' + cinType + '/' + imdb + '.json')
          .then(function (r) { return r.ok ? r.json() : null; })
          .then(function (d) {
            var tmdb = d && d.meta && d.meta.moviedb_id;
            if (!tmdb) return [];
            var matching = plugins.filter(function (p) {
              return !p.types.length || p.types.indexOf(mediaType) >= 0 || (mediaType === 'tv' && p.types.indexOf('series') >= 0);
            });
            return Promise.all(matching.map(function (p) {
              return NuvioHub.runScript(p.script, tmdb, mediaType, season, episode).then(function (list) {
                return list.map(function (st) {
                  return Object.assign({}, st, { addonName: 'Nuvio · ' + p.name, label: 'Nuvio · ' + p.name + ' · ' + st.name });
                });
              });
            })).then(function (nested) {
              return nested.reduce(function (acc, a) { return acc.concat(a); }, []);
            });
          }).catch(function () { return []; });
      });
    }
  };

  /* ---- 3. Companion PC Bridge (.cs3 & torrents) + 1-click LAN Sync ---- */
  var CompanionBridge = {
    providers: [],

    headers: function (token) {
      return { 'X-MonCloudi-Token': token || (root.MonCloudiCore.Store.settings.companionToken || '') };
    },

    baseUrl: function (host) {
      return String(host || (root.MonCloudiCore.Store.settings.companionHostUrl || '')).trim().replace(/\/+$/, '');
    },

    loadProviders: function () {
      var self = this;
      var base = this.baseUrl();
      var tok = root.MonCloudiCore.Store.settings.companionToken;
      if (!base || !tok) { this.providers = []; return Promise.resolve([]); }
      return fetch(base + '/api/bridge/providers', { headers: this.headers(tok) }).then(function (r) {
        return r.ok ? r.json() : [];
      }).then(function (list) {
        self.providers = Array.isArray(list) ? list : [];
        return self.providers;
      }).catch(function () { self.providers = []; return []; });
    },

    syncFromPc: function (hostUrl, token) {
      var Store = root.MonCloudiCore.Store;
      var base = this.baseUrl(hostUrl);
      var tok = String(token || '').trim();
      if (!/^https?:/i.test(base)) return Promise.reject(new Error('Adresse du PC invalide (ex : http://192.168.1.10:8787)'));
      if (!tok) return Promise.reject(new Error('Jeton d’appairage manquant'));
      var hdrs = this.headers(tok);
      return fetch(base + '/api/sync/accounts', { headers: hdrs }).then(function (r) {
        if (r.status === 401) throw new Error('Jeton refusé par le PC (HTTP 401)');
        if (!r.ok) throw new Error('PC HTTP ' + r.status);
        return r.json();
      }).then(function (acc) {
        var s = Store.settings;
        var mergeBy = function (a, b, keyFn) {
          var seen = {};
          var out = [];
          (a || []).concat(b || []).forEach(function (x) {
            if (!x) return;
            var k = keyFn(x);
            if (!k || seen[k]) return;
            seen[k] = true;
            out.push(x);
          });
          return out;
        };
        var remoteProfiles = (acc.profiles || []).map(function (p) {
          var color = typeof p.color === 'number' ? ('#' + (p.color & 0xFFFFFF).toString(16).padStart(6, '0')) : (p.color || '#3D50FA');
          return Object.assign({}, p, { color: color });
        });
        var patch = {
          companionHostUrl: base,
          companionToken: tok,
          profiles: remoteProfiles.length ? mergeBy(s.profiles, remoteProfiles, function (x) { return x.id; }) : s.profiles,
          iptvAccounts: mergeBy(s.iptvAccounts, acc.iptvAccounts, function (x) { return x.id; }),
          mediaServerAccounts: mergeBy(s.mediaServerAccounts, acc.mediaServerAccounts, function (x) { return x.id; }),
          stremioAddons: mergeBy(s.stremioAddons, acc.stremioAddons, function (x) { return String(x.manifestUrl || '').toLowerCase(); }),
          stremioAccount: acc.stremioAccount || s.stremioAccount,
          nuvioRepos: mergeBy(s.nuvioRepos, acc.nuvioRepos, function (x) { return String(x.url || '').toLowerCase(); }),
          theme: acc.theme || s.theme
        };
        if (typeof acc.primaryColor === 'number') {
          patch.primaryColor = '#' + (acc.primaryColor & 0xFFFFFF).toString(16).padStart(6, '0');
        }
        Store.updateSettings(patch);
        return fetch(base + '/api/sync/bundle', { headers: hdrs }).then(function (br) { return br.ok ? br.json() : null; }).then(function (snap) {
          if (snap && snap.library && Store.mergeLibraryFromRemote) {
            Store.mergeLibraryFromRemote(snap.library);
          }
          return CompanionBridge.loadProviders().then(function (provs) {
            return 'Synchronisé avec MonCloudi PC (' + provs.length + ' fournisseur(s) Pont PC disponibles)';
          });
        });
      });
    },

    loadHome: function (providerName) {
      var base = this.baseUrl();
      return fetch(base + '/api/bridge/home?provider=' + encodeURIComponent(providerName), { headers: this.headers() })
        .then(function (r) { return r.ok ? r.json() : []; })
        .then(function (pages) {
          var out = [];
          (pages || []).forEach(function (p) {
            (p.rows || []).forEach(function (row) {
              var items = (row.items || []).map(function (it) {
                return {
                  apiName: 'Pont PC · ' + providerName,
                  bridgeProvider: providerName,
                  name: it.name,
                  url: it.url,
                  posterUrl: it.poster || null,
                  type: /series|anime|cartoon/i.test(it.type || '') ? 'series' : (/live/i.test(it.type || '') ? 'live' : 'movie'),
                  year: it.year || null
                };
              });
              if (items.length) out.push({ title: row.name, type: items[0].type, items: items });
            });
          });
          return out;
        });
    },

    search: function (providerName, q) {
      var base = this.baseUrl();
      return fetch(base + '/api/bridge/search?provider=' + encodeURIComponent(providerName) + '&q=' + encodeURIComponent(q), { headers: this.headers() })
        .then(function (r) { return r.ok ? r.json() : []; })
        .then(function (list) {
          return (list || []).map(function (it) {
            return {
              apiName: 'Pont PC · ' + providerName,
              bridgeProvider: providerName,
              name: it.name,
              url: it.url,
              posterUrl: it.poster || null,
              type: /series|anime|cartoon/i.test(it.type || '') ? 'series' : (/live/i.test(it.type || '') ? 'live' : 'movie'),
              year: it.year || null
            };
          });
        }).catch(function () { return []; });
    },

    loadDetails: function (providerName, url) {
      var base = this.baseUrl();
      return fetch(base + '/api/bridge/details?provider=' + encodeURIComponent(providerName) + '&url=' + encodeURIComponent(url), { headers: this.headers() })
        .then(function (r) { return r.json(); })
        .then(function (d) {
          return {
            name: d.name,
            poster: d.poster,
            background: d.background,
            description: d.plot || '',
            year: d.year,
            imdbRating: d.score || null,
            genres: d.tags || [],
            directData: d.data || null,
            videos: (d.episodes || []).map(function (ep, i) {
              return {
                id: ep.data,
                season: ep.season || 1,
                episode: ep.episode || (i + 1),
                title: (ep.dub ? '[' + ep.dub + '] ' : '') + (ep.name || ''),
                overview: ep.description || '',
                thumbnail: ep.poster || null
              };
            })
          };
        });
    },

    loadStreams: function (providerName, data) {
      var base = this.baseUrl();
      return fetch(base + '/api/bridge/streams?provider=' + encodeURIComponent(providerName) + '&data=' + encodeURIComponent(data) + '&proxy=1', { headers: this.headers() })
        .then(function (r) { return r.ok ? r.json() : []; })
        .then(function (arr) {
          var subs = [];
          var streams = (arr || []).map(function (l) {
            (l.subtitles || []).forEach(function (s) { if (s.url) subs.push(s); });
            return {
              addonName: 'Pont PC · ' + providerName,
              name: l.name || 'Stream',
              label: 'Pont PC · ' + (l.name || 'Stream'),
              description: providerName + ' (via Pont PC)',
              url: l.url,
              quality: l.quality || parseQuality(null, l.name) || 1080,
              badges: extractTechBadges(l.name)
            };
          });
          return { streams: streams, subtitles: subs };
        });
    }
  };

  /* ---- 4. HomeCache SWR (instant launch on Samsung TV, preserves real apiName!) ---- */
  var HomeCache = {
    key: function (providerKey) { return 'moncloudi_tizen_homecache_v1_' + String(providerKey || ''); },
    write: function (providerKey, sections) {
      try {
        if (typeof localStorage === 'undefined') return;
        var slim = (sections || []).slice(0, 8).map(function (s) {
          return { title: s.title, type: s.type, items: (s.items || []).slice(0, 20) };
        });
        localStorage.setItem(this.key(providerKey), JSON.stringify({ savedAt: Date.now(), sections: slim }));
      } catch (e) {}
    },
    read: function (providerKey) {
      try {
        if (typeof localStorage === 'undefined') return null;
        var raw = localStorage.getItem(this.key(providerKey));
        if (!raw) return null;
        var d = JSON.parse(raw);
        if (!d || !Array.isArray(d.sections) || Date.now() - (d.savedAt || 0) > 7 * 86400000) return null;
        return d.sections;
      } catch (e) { return null; }
    }
  };

  /* ---- 5. Disney+ Hubs & Netflix Moods (1:1 PC parity with studio aliases!) ---- */
  var HUBS = [
    { id: 'servers', label: 'Mes Serveurs', subtitle: 'Plex · Jellyfin', providerKind: 'server' },
    { id: 'tv', label: 'Direct TV', subtitle: 'Chaînes IPTV', providerKind: 'iptv' },
    { id: 'cinema', label: 'Cinéma', subtitle: 'Tous les films', filter: 'movie' },
    { id: 'series', label: 'Séries', subtitle: 'Toutes les séries', filter: 'series' },
    { id: 'anime', label: 'Animation', subtitle: 'Animés & cartoons', filter: 'anime' },
    { id: 'documentaires', label: 'Documentaires', subtitle: 'Docs & nature', keyword: 'documentaire', aliases: ['doc', 'nature', 'histoire'] },
    { id: 'marvel', label: 'Marvel', subtitle: 'Univers Marvel', keyword: 'marvel', aliases: ['avengers', 'spider-man', 'spiderman', 'iron man', 'thor', 'deadpool', 'x-men', 'gardiens', 'loki', 'daredevil'] },
    { id: 'starwars', label: 'Star Wars', subtitle: 'Saga Star Wars', keyword: 'star wars', aliases: ['mandalorian', 'andor', 'ahsoka', 'obi-wan', 'rogue one', 'jedi'] },
    { id: 'pixar', label: 'Pixar', subtitle: 'Films Pixar', keyword: 'pixar', aliases: ['toy story', 'vice-versa', 'inside out', 'coco', 'ratatouille', 'wall-e', 'indestructibles', 'nemo', 'cars', 'soul', 'luca'] },
    { id: 'ghibli', label: 'Ghibli', subtitle: 'Studio Ghibli', keyword: 'ghibli', aliases: ['chihiro', 'totoro', 'mononoké', 'mononoke', 'château', 'kiki', 'ponyo', 'héron'] },
    { id: 'a24', label: 'A24', subtitle: 'Studio A24', keyword: 'a24', aliases: ['everything everywhere', 'midsommar', 'hereditary', 'civil war', 'moonlight', 'past lives', 'whale'] },
    { id: 'hbo', label: 'HBO', subtitle: 'Séries HBO', keyword: 'hbo', aliases: ['game of thrones', 'house of the dragon', 'last of us', 'succession', 'euphoria', 'sopranos', 'white lotus', 'true detective', 'penguin'] }
  ];

  function hubMatches(hub, title, sectionTitle) {
    if (!hub || !hub.keyword) return true;
    var hay = (String(title || '') + ' ' + String(sectionTitle || '')).toLowerCase();
    if (hay.indexOf(hub.keyword) >= 0) return true;
    var aliases = hub.aliases || [];
    for (var i = 0; i < aliases.length; i++) if (hay.indexOf(aliases[i]) >= 0) return true;
    return false;
  }

  var curYear = new Date().getFullYear();
  var MOODS = [
    { id: 'recent', label: 'Sorties ' + (curYear - 1) + '–' + curYear },
    { id: 'masterpiece', label: 'Chefs-d’œuvre > 8.0' },
    { id: 'vf', label: 'En VF' },
    { id: 'vostfr', label: 'En VOSTFR' }
  ];

  function moodMatches(moodId, item) {
    if (!moodId || !item) return true;
    var name = String(item.name || '');
    if (moodId === 'recent') return Number(item.year) >= (curYear - 1);
    if (moodId === 'masterpiece') return Number(item.rating) >= 8.0;
    if (moodId === 'vf') return !/\b(vostfr|vost)\b/i.test(name) && /\b(vf|vff|french|truefrench|multi)\b/i.test(name);
    if (moodId === 'vostfr') return /\b(vostfr|vost|sub[ .]?fr)\b/i.test(name);
    return true;
  }

  /* ---- 6. Secret Preset Installer (hidden code 999999999, loads gitignored local-preset.js) ---- */
  var SecretPreset = {
    CODE: '999999999',

    applyToStore: function (preset) {
      var Store = root.MonCloudiCore.Store;
      if (!preset || typeof preset !== 'object') {
        return { ok: false, stremioCount: 0, hasBridge: false };
      }
      var s = Store.settings;
      var mergeBy = function (a, b, keyFn) {
        var seen = {};
        var out = [];
        (a || []).concat(b || []).forEach(function (x) {
          if (!x) return;
          var k = keyFn(x);
          if (!k || seen[k]) return;
          seen[k] = true;
          out.push(x);
        });
        return out;
      };
      var presetStremio = Array.isArray(preset.stremioAddons) ? preset.stremioAddons.map(function (a) {
        return {
          manifestUrl: String(a.manifestUrl || '').trim(),
          name: String(a.name || '').trim() || 'Addon Stremio',
          enabled: a.enabled !== false,
          fromAccount: false
        };
      }).filter(function (a) { return a.manifestUrl; }) : [];

      var patch = {
        stremioAddons: mergeBy(presetStremio, s.stremioAddons, function (x) { return String(x.manifestUrl || '').toLowerCase(); }),
        iptvAccounts: mergeBy(s.iptvAccounts, preset.iptvAccounts, function (x) { return x.id || x.url; }),
        nuvioRepos: mergeBy(s.nuvioRepos, preset.nuvioRepos, function (x) { return String(x.url || '').toLowerCase(); }),
        mediaServerAccounts: mergeBy(s.mediaServerAccounts, preset.mediaServerAccounts, function (x) { return x.id || x.serverUrl; })
      };
      var hasBridge = !!(preset.companionHostUrl && preset.companionToken);
      if (hasBridge) {
        patch.companionHostUrl = String(preset.companionHostUrl).trim().replace(/\/+$/, '');
        patch.companionToken = String(preset.companionToken).trim();
      }
      Store.updateSettings(patch);
      return {
        ok: true,
        stremioCount: presetStremio.length,
        hasBridge: hasBridge,
        companionHostUrl: patch.companionHostUrl || '',
        companionToken: patch.companionToken || ''
      };
    }
  };

  var api = {
    SmartPicker: SmartPicker,
    NuvioHub: NuvioHub,
    CompanionBridge: CompanionBridge,
    HomeCache: HomeCache,
    SecretPreset: SecretPreset,
    HUBS: HUBS,
    MOODS: MOODS,
    hubMatches: hubMatches,
    moodMatches: moodMatches
  };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  root.MonCloudiV4 = api;
})(typeof window !== 'undefined' ? window : globalThis);
