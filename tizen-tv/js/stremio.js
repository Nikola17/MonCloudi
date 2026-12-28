/* Stremio Account Sync + Stremio Protocol Engine (Catalogs, Meta, Streams, Subtitles, TMDB Enrichment) */
(function (root) {
  'use strict';

  var API_BASE = 'https://api.strem.io/api';
  var LINK_BASE = 'https://link.stremio.com/api/v2';
  var CINEMETA_BASE = 'https://v3-cinemeta.strem.io';

  function normalizeManifestUrl(raw) {
    var trimmed = String(raw || '').trim().replace(/^stremio:\/\//i, 'https://');
    if (!trimmed) return '';
    return /\/manifest\.json$/i.test(trimmed) ? trimmed : trimmed.replace(/\/+$/, '') + '/manifest.json';
  }

  function isSyncableAddon(transportUrl, addonId) {
    var url = String(transportUrl || '').trim();
    if (!url) return false;
    var lower = url.toLowerCase();
    if (lower.indexOf('http://') !== 0 && lower.indexOf('https://') !== 0 && lower.indexOf('stremio://') !== 0) return false;
    if (lower.indexOf('://127.0.0.1') >= 0 || lower.indexOf('://localhost') >= 0 || lower.indexOf('://[::1]') >= 0) return false;
    if (String(addonId || '').toLowerCase() === 'org.stremio.local') return false;
    return true;
  }

  function parseAddonCollection(rootJson) {
    var addons = (rootJson && rootJson.result && Array.isArray(rootJson.result.addons)) ? rootJson.result.addons : [];
    var seen = {};
    var out = [];
    for (var i = 0; i < addons.length; i++) {
      var item = addons[i] || {};
      var transport = String(item.transportUrl || '').trim();
      var manifest = item.manifest || {};
      var id = String(manifest.id || '').trim();
      if (!isSyncableAddon(transport, id)) continue;
      var normalized = normalizeManifestUrl(transport);
      var key = normalized.toLowerCase();
      if (seen[key]) continue;
      seen[key] = true;
      var name = String(manifest.name || '').trim() || id || normalized;
      out.push({ manifestUrl: normalized, id: id, name: name });
    }
    return out;
  }

  function mergeAddons(existing, remote) {
    var exList = Array.isArray(existing) ? existing : [];
    var remList = Array.isArray(remote) ? remote : [];
    var existingByKey = {};
    for (var i = 0; i < exList.length; i++) {
      existingByKey[normalizeManifestUrl(exList[i].manifestUrl).toLowerCase()] = exList[i];
    }
    var remoteByKey = {};
    for (var j = 0; j < remList.length; j++) {
      remoteByKey[remList[j].manifestUrl.toLowerCase()] = remList[j];
    }

    var added = 0;
    var updated = 0;
    var removed = 0;
    var out = [];
    var emitted = {};

    for (var k = 0; k < exList.length; k++) {
      var entry = exList[k];
      var key = normalizeManifestUrl(entry.manifestUrl).toLowerCase();
      if (remoteByKey[key]) {
        var r = remoteByKey[key];
        if (!emitted[key]) {
          emitted[key] = true;
          var upgraded = {
            manifestUrl: r.manifestUrl,
            name: r.name || entry.name,
            enabled: entry.enabled !== false,
            fromAccount: true
          };
          if (upgraded.name !== entry.name || !entry.fromAccount || upgraded.manifestUrl !== entry.manifestUrl) updated++;
          out.push(upgraded);
        }
      } else if (!entry.fromAccount) {
        if (!emitted[key]) {
          emitted[key] = true;
          out.push(entry);
        }
      } else {
        removed++;
      }
    }

    for (var m = 0; m < remList.length; m++) {
      var r2 = remList[m];
      var k2 = r2.manifestUrl.toLowerCase();
      if (!emitted[k2]) {
        emitted[k2] = true;
        var prev = existingByKey[k2];
        out.push({
          manifestUrl: r2.manifestUrl,
          name: r2.name,
          enabled: prev ? prev.enabled !== false : true,
          fromAccount: true
        });
        added++;
      }
    }

    return { merged: out, added: added, updated: updated, removed: removed, totalRemote: remList.length };
  }

  function extractApiError(json) {
    if (!json || !json.error) return null;
    var code = json.error.code || 0;
    var msg = String(json.error.message || '').trim();
    if (code === 1) return 'Session Stremio expirée — reconnectez-vous.';
    if (code === 2) return "Compte Stremio introuvable (vérifiez l'adresse e-mail).";
    if (code === 3) return 'Mot de passe Stremio incorrect.';
    return msg || ('Erreur API Stremio (code ' + code + ')');
  }

  function fetchJson(url, opts) {
    var options = opts || {};
    // Timeout basé sur Promise.race : AbortController n'existe pas sur Tizen <= 5 (Chromium < 66),
    // l'ancienne approche désactivait silencieusement le timeout sur ces TV (requêtes pendantes à l'infini).
    var timeoutMs = options.timeout || 22000;
    var timer = null;
    var timeoutPromise = new Promise(function (_, reject) {
      timer = setTimeout(function () {
        reject(new Error('Délai dépassé (' + (timeoutMs >= 1000 ? Math.round(timeoutMs / 1000) + ' s' : timeoutMs + ' ms') + ')'));
      }, timeoutMs);
    });
    var fetchOpts = {
      method: options.method || 'GET',
      headers: options.headers || {}
    };
    if (options.body) fetchOpts.body = options.body;
    return Promise.race([fetch(url, fetchOpts), timeoutPromise]).then(function (resp) {
      if (timer) clearTimeout(timer);
      return resp.text().then(function (txt) {
        try { return JSON.parse(txt); } catch (e) { return {}; }
      });
    }, function (err) {
      if (timer) clearTimeout(timer);
      throw err;
    });
  }

  var AccountClient = {
    normalizeManifestUrl: normalizeManifestUrl,
    isSyncableAddon: isSyncableAddon,
    parseAddonCollection: parseAddonCollection,
    mergeAddons: mergeAddons,

    login: function (email, password) {
      var clean = String(email || '').trim();
      if (!clean || !password) return Promise.reject(new Error('Veuillez saisir votre e-mail et votre mot de passe Stremio.'));
      return fetchJson(API_BASE + '/login', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ type: 'Login', email: clean, password: password, facebook: false })
      }).then(function (body) {
        var err = extractApiError(body);
        if (err) throw new Error(err);
        var res = body.result || {};
        var authKey = String(res.authKey || '').trim();
        if (!authKey) throw new Error('Réponse Stremio invalide (clé de session absente).');
        var user = res.user || {};
        return {
          email: String(user.email || clean),
          authKey: authKey,
          userId: String(user._id || ''),
          lastSyncAt: 0
        };
      });
    },

    createLinkCode: function () {
      return fetchJson(LINK_BASE + '/create?type=Create').then(function (body) {
        var err = extractApiError(body);
        if (err) throw new Error(err);
        var res = body.result || {};
        if (!res.code || !res.link) throw new Error('Impossible de générer le code de liaison Stremio.');
        return { code: String(res.code), link: String(res.link), qrcodeUrl: String(res.qrcode || '') };
      });
    },

    pollLinkCode: function (code) {
      return fetchJson(LINK_BASE + '/read?type=Read&code=' + encodeURIComponent(String(code || '').trim())).then(function (body) {
        if (body && body.error) {
          var c = body.error.code || 0;
          if (c === 101 || c === 102) return null;
          throw new Error(body.error.message || 'Erreur de liaison Stremio');
        }
        var key = body && body.result && body.result.authKey ? String(body.result.authKey).trim() : '';
        return key || null;
      });
    },

    fetchUser: function (authKey) {
      return fetchJson(API_BASE + '/getUser', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ type: 'GetUser', authKey: authKey })
      }).then(function (body) {
        var err = extractApiError(body);
        if (err) throw new Error(err);
        var res = body.result || {};
        return {
          email: String(res.email || 'Compte Stremio'),
          authKey: authKey,
          userId: String(res._id || ''),
          lastSyncAt: 0
        };
      });
    },

    fetchAddonCollection: function (authKey) {
      return fetchJson(API_BASE + '/addonCollectionGet', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ type: 'AddonCollectionGet', authKey: authKey, update: true })
      }).then(function (body) {
        var err = extractApiError(body);
        if (err) throw new Error(err);
        return parseAddonCollection(body);
      });
    },

    syncAccount: function (account) {
      var Store = root.MonCloudiCore.Store;
      return AccountClient.fetchAddonCollection(account.authKey).then(function (remote) {
        var res = mergeAddons(Store.settings.stremioAddons, remote);
        var syncedAcc = Object.assign({}, account, { lastSyncAt: Date.now() });
        Store.updateSettings({
          stremioAccount: syncedAcc,
          stremioAddons: res.merged
        });
        return Hub.syncFromStore().then(function () { return res; });
      });
    },

    logout: function (removeSyncedAddons) {
      var Store = root.MonCloudiCore.Store;
      var cur = Store.settings.stremioAccount;
      var p = (cur && cur.authKey)
        ? fetchJson(API_BASE + '/logout', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ type: 'Logout', authKey: cur.authKey })
          }).catch(function () {})
        : Promise.resolve();
      return p.then(function () {
        var nextAddons = removeSyncedAddons
          ? Store.settings.stremioAddons.filter(function (a) { return !a.fromAccount; })
          : Store.settings.stremioAddons.map(function (a) { return Object.assign({}, a, { fromAccount: false }); });
        Store.updateSettings({ stremioAccount: null, stremioAddons: nextAddons });
        return Hub.syncFromStore();
      });
    }
  };

  function parseQuality(text) {
    var s = String(text || '').toLowerCase();
    if (/\b(2160p|4k|uhd)\b/.test(s)) return 2160;
    if (/\b(1080p|fhd|full\s*hd)\b/.test(s)) return 1080;
    if (/\b(720p|hd)\b/.test(s)) return 720;
    if (/\b(480p|sd)\b/.test(s)) return 480;
    return 0;
  }

  function parseStreamBadges(text) {
    var s = String(text || '');
    var badges = [];
    var q = parseQuality(s);
    if (q === 2160) badges.push({ label: '4K', cls: 'badge-4k' });
    else if (q === 1080) badges.push({ label: '1080p', cls: 'badge-hd' });
    else if (q === 720) badges.push({ label: '720p', cls: 'badge-hd' });
    if (/\b(HDR10\+?|DV|Dolby\s*Vision)\b/i.test(s)) badges.push({ label: 'HDR', cls: 'badge-hdr' });
    if (/\b(MULTI)\b/i.test(s)) badges.push({ label: 'MULTI', cls: 'badge-lang' });
    else if (/\b(TRUEFRENCH|VFF|VFQ|FRENCH|VF)\b/i.test(s)) badges.push({ label: 'VF', cls: 'badge-lang' });
    else if (/\b(VOSTFR|SUBFRENCH)\b/i.test(s)) badges.push({ label: 'VOSTFR', cls: 'badge-lang' });
    var sizeMatch = s.match(/\b(\d+(?:[.,]\d+)?\s*(?:GB|Go|MB|Mo))\b/i);
    if (sizeMatch) badges.push({ label: sizeMatch[1], cls: 'badge-size' });
    return badges;
  }

  function parseManifest(manifestUrl, json) {
    var resources = [];
    var rawRes = Array.isArray(json.resources) ? json.resources : [];
    for (var i = 0; i < rawRes.length; i++) {
      var r = rawRes[i];
      if (typeof r === 'string') {
        resources.push({ name: r, types: json.types || [], idPrefixes: json.idPrefixes || [] });
      } else if (r && r.name) {
        resources.push({
          name: r.name,
          types: r.types || json.types || [],
          idPrefixes: r.idPrefixes || json.idPrefixes || []
        });
      }
    }
    var catalogs = [];
    var rawCats = Array.isArray(json.catalogs) ? json.catalogs : [];
    for (var j = 0; j < rawCats.length; j++) {
      var c = rawCats[j];
      if (!c || !c.type || !c.id) continue;
      var extra = Array.isArray(c.extra) ? c.extra : [];
      var extraSupported = Array.isArray(c.extraSupported) ? c.extraSupported : [];
      var extraRequired = Array.isArray(c.extraRequired) ? c.extraRequired : [];
      var searchExtra = null;
      var requiresExtra = extraRequired.length > 0;
      for (var k = 0; k < extra.length; k++) {
        if (extra[k].name === 'search') searchExtra = extra[k];
        if (extra[k].isRequired) requiresExtra = true;
      }
      var searchable = !!searchExtra || extraSupported.indexOf('search') >= 0;
      catalogs.push({
        type: c.type,
        id: c.id,
        name: c.name || (c.type + ' · ' + c.id),
        searchable: searchable,
        requiresExtra: requiresExtra
      });
    }
    var baseUrl = manifestUrl.replace(/\/manifest\.json$/i, '').replace(/\/+$/, '');
    return {
      manifestUrl: manifestUrl,
      baseUrl: baseUrl,
      key: manifestUrl.toLowerCase(),
      id: String(json.id || manifestUrl),
      name: String(json.name || json.id || 'Addon Stremio'),
      version: String(json.version || ''),
      description: String(json.description || ''),
      logo: json.logo || null,
      types: Array.isArray(json.types) ? json.types : [],
      resources: resources,
      catalogs: catalogs
    };
  }

  function addonSupports(addon, resourceName, type, id) {
    for (var i = 0; i < addon.resources.length; i++) {
      var r = addon.resources[i];
      if (r.name !== resourceName) continue;
      var typeOk = !type || !r.types || r.types.length === 0 || r.types.indexOf(type) >= 0;
      var idOk = !id || !r.idPrefixes || r.idPrefixes.length === 0 || r.idPrefixes.some(function (p) { return String(id).indexOf(p) === 0; });
      if (typeOk && idOk) return true;
    }
    return false;
  }

  function mapMetaItem(meta, addon, fallbackType) {
    if (!meta || !meta.id || !meta.name) return null;
    var type = meta.type || fallbackType || 'movie';
    var yearStr = String(meta.releaseInfo || meta.year || '').slice(0, 4);
    var yearNum = parseInt(yearStr, 10);
    return {
      id: String(meta.id),
      type: type,
      name: String(meta.name),
      posterUrl: meta.poster || null,
      backdropUrl: meta.background || meta.poster || null,
      logo: meta.logo || null,
      description: meta.description || '',
      rating: meta.imdbRating ? parseFloat(meta.imdbRating) : null,
      year: isNaN(yearNum) ? null : yearNum,
      genres: Array.isArray(meta.genres) ? meta.genres : [],
      apiName: addon.name,
      addonKey: addon.key,
      url: 'stremio://' + encodeURIComponent(addon.key) + '/' + encodeURIComponent(type) + '/' + encodeURIComponent(String(meta.id))
    };
  }

  function normalizeTitleKey(title) {
    return String(title || '').toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '').replace(/[^a-z0-9]+/g, ' ').trim();
  }

  function mergeSearchResults(items) {
    var groups = {};
    var order = [];
    for (var i = 0; i < items.length; i++) {
      var it = items[i];
      var key = normalizeTitleKey(it.name) + '|' + (it.year || '') + '|' + (it.type || '');
      if (!groups[key]) {
        groups[key] = [];
        order.push(key);
      }
      var dup = groups[key].some(function (x) { return x.apiName === it.apiName && x.url === it.url; });
      if (!dup) groups[key].push(it);
    }
    var list = order.map(function (k) { return groups[k]; });
    // Rank multi-source matches first (exact PC behavior)
    list.sort(function (a, b) { return b.length - a.length; });
    return list;
  }

  var Hub = {
    addons: [],
    metaCache: {},

    fetchManifest: function (rawUrl) {
      var normalized = normalizeManifestUrl(rawUrl);
      if (!normalized) return Promise.reject(new Error('URL manifest.json vide'));
      return fetchJson(normalized).then(function (json) {
        if (!json || (!json.id && !json.name)) throw new Error('Manifest Stremio invalide');
        return parseManifest(normalized, json);
      });
    },

    syncFromStore: function () {
      var Store = root.MonCloudiCore.Store;
      var entries = (Store.settings.stremioAddons || []).filter(function (a) { return a.enabled !== false; });
      var promises = entries.map(function (entry) {
        return Hub.fetchManifest(entry.manifestUrl).catch(function () { return null; });
      });
      return Promise.all(promises).then(function (list) {
        Hub.addons = list.filter(function (x) { return !!x; });
        return Hub.addons;
      });
    },

    findAddon: function (keyOrName) {
      for (var i = 0; i < Hub.addons.length; i++) {
        if (Hub.addons[i].key === keyOrName || Hub.addons[i].name === keyOrName || Hub.addons[i].id === keyOrName) {
          return Hub.addons[i];
        }
      }
      return null;
    },

    fetchCatalog: function (addon, catalog, opts) {
      var o = opts || {};
      var extras = [];
      if (o.search) extras.push('search=' + encodeURIComponent(o.search));
      if (o.skip && o.skip > 0) extras.push('skip=' + o.skip);
      var suffix = extras.length ? ('/' + extras.join('&') + '.json') : '.json';
      var url = addon.baseUrl + '/catalog/' + encodeURIComponent(catalog.type) + '/' + encodeURIComponent(catalog.id) + suffix;
      return fetchJson(url, { timeout: 18000 }).then(function (json) {
        var metas = Array.isArray(json.metas) ? json.metas : [];
        var out = [];
        for (var i = 0; i < metas.length; i++) {
          var mapped = mapMetaItem(metas[i], addon, catalog.type);
          if (mapped) out.push(mapped);
        }
        return out;
      });
    },

    fetchMeta: function (addonKey, type, id) {
      var cacheKey = type + '|' + id;
      if (Hub.metaCache[cacheKey]) return Promise.resolve(Hub.metaCache[cacheKey]);
      var primary = Hub.findAddon(addonKey);
      var candidates = [];
      if (primary && addonSupports(primary, 'meta', type, id)) candidates.push(primary);
      for (var i = 0; i < Hub.addons.length; i++) {
        var a = Hub.addons[i];
        if (a !== primary && addonSupports(a, 'meta', type, id)) candidates.push(a);
      }

      function tryNext(idx) {
        if (idx >= candidates.length) {
          if (String(id).indexOf('tt') === 0) {
            return fetchJson(CINEMETA_BASE + '/meta/' + encodeURIComponent(type) + '/' + encodeURIComponent(id) + '.json', { timeout: 15000 })
              .then(function (j) { return j && j.meta ? j.meta : null; })
              .catch(function () { return null; });
          }
          return Promise.resolve(null);
        }
        var ad = candidates[idx];
        return fetchJson(ad.baseUrl + '/meta/' + encodeURIComponent(type) + '/' + encodeURIComponent(id) + '.json', { timeout: 15000 })
          .then(function (j) { return (j && j.meta) ? j.meta : tryNext(idx + 1); })
          .catch(function () { return tryNext(idx + 1); });
      }

      return tryNext(0).then(function (meta) {
        if (!meta) return null;
        return Hub.enrichMetaWithTmdb(meta, type).then(function (enriched) {
          Hub.metaCache[cacheKey] = enriched;
          return enriched;
        });
      });
    },

    enrichMetaWithTmdb: function (meta, type) {
      var Store = root.MonCloudiCore.Store;
      var tmdbKey = (Store.settings.tmdbApiKey || '').trim();
      if (!tmdbKey || !meta || !meta.id || String(meta.id).indexOf('tt') !== 0) {
        return Promise.resolve(meta);
      }
      var lang = Store.settings.language === 'fr' ? 'fr-FR' : (Store.settings.language || 'en-US');
      return fetchJson('https://api.themoviedb.org/3/find/' + encodeURIComponent(meta.id) + '?api_key=' + encodeURIComponent(tmdbKey) + '&external_source=imdb_id&language=' + encodeURIComponent(lang), { timeout: 10000 })
        .then(function (findRes) {
          var isSeries = type === 'series';
          var arr = isSeries ? (findRes.tv_results || []) : (findRes.movie_results || []);
          var hit = arr[0];
          if (!hit || !hit.id) return meta;
          var tmdbType = isSeries ? 'tv' : 'movie';
          return fetchJson('https://api.themoviedb.org/3/' + tmdbType + '/' + hit.id + '?api_key=' + encodeURIComponent(tmdbKey) + '&language=' + encodeURIComponent(lang) + '&append_to_response=credits,recommendations', { timeout: 10000 })
            .then(function (det) {
              var merged = Object.assign({}, meta);
              if (det.overview && !merged.description) merged.description = det.overview;
              if (det.backdrop_path && !merged.background) merged.background = 'https://image.tmdb.org/t/p/w1280' + det.backdrop_path;
              if (det.credits && Array.isArray(det.credits.cast)) {
                merged.castProfiles = det.credits.cast.slice(0, 14).map(function (c) {
                  return {
                    id: c.id,
                    name: c.name,
                    character: c.character || '',
                    photo: c.profile_path ? ('https://image.tmdb.org/t/p/w185' + c.profile_path) : null
                  };
                });
              }
              if (det.recommendations && Array.isArray(det.recommendations.results)) {
                merged.similarItems = det.recommendations.results.slice(0, 12).map(function (r) {
                  return {
                    name: r.title || r.name || '',
                    posterUrl: r.poster_path ? ('https://image.tmdb.org/t/p/w342' + r.poster_path) : null,
                    year: parseInt(String(r.release_date || r.first_air_date || '').slice(0, 4), 10) || null,
                    rating: r.vote_average ? Math.round(r.vote_average * 10) / 10 : null,
                    type: type
                  };
                });
              }
              return merged;
            });
        }).catch(function () { return meta; });
    },

    fetchAllStreams: function (type, id) {
      var streamAddons = Hub.addons.filter(function (a) { return addonSupports(a, 'stream', type, id); });
      var promises = streamAddons.map(function (ad) {
        var url = ad.baseUrl + '/stream/' + encodeURIComponent(type) + '/' + encodeURIComponent(id) + '.json';
        return fetchJson(url, { timeout: 22000 }).then(function (json) {
          var list = Array.isArray(json.streams) ? json.streams : [];
          return list.map(function (st) {
            var directUrl = st.url || null;
            var isTorrentOnly = !directUrl && !!st.infoHash;
            var label = [st.name, st.title || st.description].filter(Boolean).join(' · ');
            if (root.MonCloudiV4 && root.MonCloudiV4.SmartPicker && root.MonCloudiV4.SmartPicker.isErrorPlaceholder(label, directUrl)) {
              return null;
            }
            var headers = {};
            if (st.behaviorHints && st.behaviorHints.proxyHeaders && st.behaviorHints.proxyHeaders.request) {
              headers = st.behaviorHints.proxyHeaders.request;
            }
            return {
              addonName: ad.name,
              name: st.name || ad.name,
              description: st.title || st.description || '',
              label: label || ad.name,
              url: directUrl,
              infoHash: st.infoHash || null,
              isTorrentOnly: isTorrentOnly,
              quality: parseQuality(label),
              badges: parseStreamBadges(label),
              headers: headers,
              subtitles: Array.isArray(st.subtitles) ? st.subtitles : []
            };
          }).filter(Boolean);
        }).catch(function () { return []; });
      });
      return Promise.all(promises).then(function (groups) {
        var flat = [];
        for (var i = 0; i < groups.length; i++) flat = flat.concat(groups[i]);
        // Direct HTTP/HTTPS streams first, sorted by quality desc; torrent-only streams clearly shown at bottom
        flat.sort(function (a, b) {
          if (a.isTorrentOnly !== b.isTorrentOnly) return a.isTorrentOnly ? 1 : -1;
          return (b.quality || 0) - (a.quality || 0);
        });
        return flat;
      });
    },

    fetchAllSubtitles: function (type, id) {
      var subAddons = Hub.addons.filter(function (a) { return addonSupports(a, 'subtitles', type, id); });
      var promises = subAddons.map(function (ad) {
        var url = ad.baseUrl + '/subtitles/' + encodeURIComponent(type) + '/' + encodeURIComponent(id) + '.json';
        return fetchJson(url, { timeout: 14000 }).then(function (json) {
          return Array.isArray(json.subtitles) ? json.subtitles : [];
        }).catch(function () { return []; });
      });
      return Promise.all(promises).then(function (groups) {
        var flat = [];
        for (var i = 0; i < groups.length; i++) flat = flat.concat(groups[i]);
        return flat.filter(function (s) { return s && s.url; });
      });
    },

    searchAll: function (query) {
      var q = String(query || '').trim();
      if (!q) return Promise.resolve([]);
      var tasks = [];
      for (var i = 0; i < Hub.addons.length; i++) {
        var ad = Hub.addons[i];
        var searchCats = ad.catalogs.filter(function (c) { return c.searchable; }).slice(0, 4);
        for (var j = 0; j < searchCats.length; j++) {
          tasks.push(Hub.fetchCatalog(ad, searchCats[j], { search: q }).catch(function () { return []; }));
        }
      }
      return Promise.all(tasks).then(function (groups) {
        var flat = [];
        for (var k = 0; k < groups.length; k++) flat = flat.concat(groups[k]);
        return flat;
      });
    }
  };

  var api = {
    AccountClient: AccountClient,
    Hub: Hub,
    parseQuality: parseQuality,
    parseStreamBadges: parseStreamBadges,
    mergeSearchResults: mergeSearchResults
  };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  root.MonCloudiStremio = api;
})(typeof window !== 'undefined' ? window : globalThis);
