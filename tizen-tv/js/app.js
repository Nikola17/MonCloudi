/* MonCloudi Samsung TizenOS — Main Controller, Router, Modals (Stremio QR/Email Sync, Sources, IPTV, 32-Avatar Profiles) */
(function (root) {
  'use strict';

  var Store = root.MonCloudiCore.Store;
  var Stremio = root.MonCloudiStremio;
  var Iptv = root.MonCloudiIptv;
  var Avatars = root.MonCloudiAvatars;
  var UI = root.MonCloudiUI;
  var esc = UI.esc;

  // NodeList.forEach n'existe pas sur Tizen <= 4.0 (Chromium 47) : boucle for classique obligatoire.
  function forEachNode(list, fn) {
    if (!list) return;
    for (var i = 0; i < list.length; i++) fn(list[i], i);
  }

  var App = {
    tab: 'home',
    stack: [],
    homeFilter: 'all',
    activeHubId: null,
    activeMoodId: null,
    tonightCards: [],
    homeSections: [],
    homeLoading: false,
    homeLoadedFor: null,
    heroIndex: 0,
    heroMetaMap: {},
    cinemaMode: false,
    heroTimer: null,
    searchQuery: '',
    searchFilter: 'all',
    searchGroups: [],
    searching: false,
    libraryTab: 'favorites',
    addonsTab: 'all',
    guideState: { accountId: null, channels: [], epg: {}, group: '', onlyFavs: false, loading: false },
    qrPollTimer: null,
    plexPollTimer: null,
    jfPollTimer: null,
    exitArmedUntil: 0,
    gateMandatory: false,

    init: function () {
      Store.init();
      root.MonCloudiRemote.init();

      if (Store.settings.askProfileAtStartup && Store.settings.profiles.length >= 2) {
        this.openProfilesGate(false);
      }

      this.render();
      this.startHeroTimer();
      this.bootstrapData();
    },

    bootstrapData: function () {
      var self = this;
      var V4 = root.MonCloudiV4;
      var syncP = (Store.settings.stremioAccount && Store.settings.stremioAccount.authKey)
        ? Stremio.AccountClient.syncAccount(Store.settings.stremioAccount).catch(function () { return Stremio.Hub.syncFromStore(); })
        : Stremio.Hub.syncFromStore();
      var nuvioP = (V4 && V4.NuvioHub) ? V4.NuvioHub.syncAll(Store.settings.nuvioRepos || []).catch(function () {}) : Promise.resolve();
      var bridgeP = (V4 && V4.CompanionBridge) ? V4.CompanionBridge.loadProviders().catch(function () {}) : Promise.resolve();

      Promise.all([syncP, nuvioP, bridgeP]).then(function () {
        self.loadHome(true);
        self.loadTonightTv();
      });
    },

    loadTonightTv: function () {
      var self = this;
      var accounts = (Store.settings.iptvAccounts || []).filter(function (a) { return a.enabled !== false; });
      if (!accounts.length) { this.tonightCards = []; return; }
      var acc = accounts[0];
      Iptv.IptvHub.loadAccount(acc, false).then(function (bundle) {
        if (!bundle || !bundle.channels || !bundle.channels.length) return;
        return Iptv.IptvHub.loadEpg(acc, bundle.epgUrl).then(function (epg) {
          var now = Date.now();
          var fmt = function (ms) {
            var d = new Date(ms);
            var p = function (n) { return n < 10 ? '0' + n : String(n); };
            return p(d.getHours()) + ':' + p(d.getMinutes());
          };
          var out = [];
          for (var i = 0; i < bundle.channels.length && out.length < 14; i++) {
            var ch = bundle.channels[i];
            var key = (ch.epgId || ch.name || '').toLowerCase();
            var progs = (epg && epg[key]) || [];
            var cur = null;
            for (var j = 0; j < progs.length; j++) {
              if (progs[j].start <= now && progs[j].stop > now) { cur = progs[j]; break; }
            }
            if (!cur) continue;
            var dur = Math.max(1, cur.stop - cur.start);
            out.push({
              channel: ch,
              programTitle: cur.title,
              timeLabel: fmt(cur.start) + ' – ' + fmt(cur.stop),
              progress: Math.max(0, Math.min(1, (now - cur.start) / dur))
            });
          }
          self.tonightCards = out;
          if (self.tab === 'home' && self.stack.length === 0 && out.length) self.render();
        });
      }).catch(function () {});
    },

    startHeroTimer: function () {
      var self = this;
      if (this.heroTimer) clearInterval(this.heroTimer);
      this.heroTimer = setInterval(function () {
        if (self.tab === 'home' && self.stack.length === 0 && !root.MonCloudiPlayer.active && document.getElementById('modal-root').classList.contains('hidden')) {
          self.heroIndex++;
          self.prefetchActiveHeroMeta();
          self.refreshHero(); // ne re-rend que la section hero, pas tout le DOM
        }
      }, 10000);
    },

    getHeroPool: function (visibleRows) {
      var maxCount = this.cinemaMode ? 10 : 6;
      var pool = [];
      for (var i = 0; i < (visibleRows || []).length && pool.length < maxCount; i++) {
        var list = visibleRows[i].items || [];
        for (var j = 0; j < list.length && pool.length < maxCount; j++) {
          if (list[j].backdropUrl || list[j].posterUrl) pool.push(list[j]);
        }
      }
      return pool;
    },

    prefetchActiveHeroMeta: function () {
      var self = this;
      var rows = (this.homeSections || []).filter(function (r) {
        if (!self.homeFilter || self.homeFilter === 'all') return true;
        if (self.homeFilter === 'live') return r.type === 'live' || r.type === 'tv';
        return r.type === self.homeFilter;
      });
      var pool = this.getHeroPool(rows);
      if (!pool.length) return;
      var idx = ((this.heroIndex % pool.length) + pool.length) % pool.length;
      [pool[idx], pool[(idx + 1) % pool.length]].forEach(function (it) {
        if (!it || !it.url || self.heroMetaMap[it.url] || (it.url.indexOf('iptv://') === 0)) return;
        self.heroMetaMap[it.url] = { _loading: true };
        Stremio.Hub.fetchMeta(it.addonKey, it.type || 'movie', it.id).then(function (meta) {
          if (meta) {
            self.heroMetaMap[it.url] = meta;
            if (self.tab === 'home' && self.stack.length === 0) self.refreshHero();
          } else {
            delete self.heroMetaMap[it.url]; // meta absent : permettre une nouvelle tentative plus tard
          }
        }).catch(function () {
          delete self.heroMetaMap[it.url]; // erreur transitoire : ne pas bloquer le prefetch pour toute la session
        });
      });
    },

    openProviderPickerModal: function () {
      var self = this;
      var providers = this.getHomeProviders();
      var selected = this.getSelectedProvider(providers);
      var html = '<h2>Fournisseur</h2>' +
        providers.map(function (pr) {
          var isSel = selected && pr.key === selected.key;
          var tagCls = pr.kind === 'iptv' ? 'tag-iptv' : (pr.kind === 'plex' ? 'tag-plex' : (pr.kind === 'jellyfin' ? 'tag-jf' : (pr.kind === 'bridge' ? 'tag-bridge' : 'tag-stremio')));
          var tagLbl = pr.kind === 'iptv' ? 'IPTV' : (pr.kind === 'plex' ? 'Plex' : (pr.kind === 'jellyfin' ? 'Jellyfin' : (pr.kind === 'bridge' ? 'Pont PC' : 'Stremio')));
          return '<button class="focusable stream-item" style="' + (isSel ? 'border-color:var(--primary);background:var(--primary-soft);' : '') + '" data-pick-prov="' + esc(pr.key) + '">' +
            '<span style="font-weight:' + (isSel ? '700' : '500') + ';">' + esc(pr.name) + '</span>' +
            '<span class="tag-pill ' + tagCls + '">' + tagLbl + '</span>' +
          '</button>';
        }).join('') +
        '<div style="text-align:right;margin-top:12px;"><button class="focusable btn-tonal btn-sm" data-modal-close="1">Fermer</button></div>';
      this.openModal(html, function (m) {
        forEachNode(m.querySelectorAll('[data-pick-prov]'), function (b) {
          b.onclick = function () {
            Store.updateSettings({ homeProvider: this.getAttribute('data-pick-prov') });
            self.homeFilter = 'all';
            self.closeModal();
            self.loadHome(true);
          };
        });
      });
    },

    toast: function (msg) {
      var box = document.getElementById('toast-root');
      if (!box) return;
      box.innerHTML = '<div class="toast-pill">' + esc(msg) + '</div>';
      clearTimeout(this._toastTimer);
      this._toastTimer = setTimeout(function () { box.innerHTML = ''; }, 3400);
    },

    getHomeProviders: function () {
      var list = [];
      (Store.settings.mediaServerAccounts || []).filter(function (a) { return a.enabled !== false && a.accessToken; }).forEach(function (ms) {
        var k = ms.kind === 'JELLYFIN' ? 'jellyfin' : 'plex';
        list.push({ key: k + ':' + ms.id, kind: k, name: (k === 'plex' ? 'Plex · ' : 'Jellyfin · ') + ms.name, account: ms });
      });
      Stremio.Hub.addons.forEach(function (ad) {
        if (ad.catalogs.some(function (c) { return !c.requiresExtra; })) {
          list.push({ key: 'stremio:' + ad.key, kind: 'stremio', name: ad.name, addon: ad });
        }
      });
      (Store.settings.iptvAccounts || []).filter(function (a) { return a.enabled !== false; }).forEach(function (ip) {
        list.push({ key: 'iptv:' + ip.id, kind: 'iptv', name: ip.name, account: ip });
      });
      var V4 = root.MonCloudiV4;
      if (V4 && V4.CompanionBridge && Array.isArray(V4.CompanionBridge.providers)) {
        V4.CompanionBridge.providers.forEach(function (bp) {
          if (bp && bp.name) list.push({ key: 'bridge:' + bp.name, kind: 'bridge', name: 'Pont PC · ' + bp.name, bridgeName: bp.name });
        });
      }
      return list;
    },

    getSelectedProvider: function (providers) {
      var chosen = Store.settings.homeProvider;
      for (var i = 0; i < providers.length; i++) {
        if (providers[i].key === chosen || providers[i].name === chosen) return providers[i];
      }
      return providers[0] || null;
    },

    loadHome: function (force) {
      var self = this;
      var V4 = root.MonCloudiV4;
      var MS = root.MonCloudiMediaServers;
      var providers = this.getHomeProviders();
      var selected = this.getSelectedProvider(providers);
      if (!selected) {
        this.homeSections = [];
        this.homeLoadedFor = null;
        this.homeLoading = false;
        this.render();
        return;
      }
      if (!force && this.homeLoadedFor === selected.key && this.homeSections.length > 0) return;

      this.homeLoadedFor = selected.key;
      this.homeLoading = true;
      this.heroIndex = 0;
      var cached = (V4 && V4.HomeCache) ? V4.HomeCache.read(selected.key) : null;
      this.homeSections = cached || [];
      this.render();

      var finish = function (secs) {
        self.homeSections = secs || [];
        self.homeLoading = false;
        if (V4 && V4.HomeCache && self.homeSections.length) V4.HomeCache.write(selected.key, self.homeSections);
        self.prefetchActiveHeroMeta();
        self.render();
      };

      if (selected.kind === 'stremio') {
        var ad = selected.addon;
        var cats = ad.catalogs.filter(function (c) { return !c.requiresExtra; }).slice(0, 10);
        Promise.all(cats.map(function (cat) {
          return Stremio.Hub.fetchCatalog(ad, cat).then(function (items) {
            return items.length ? { title: cat.name, type: cat.type, items: items, addon: ad, catalog: cat } : null;
          }).catch(function () { return null; });
        })).then(function (secs) { finish(secs.filter(Boolean)); });
      } else if (selected.kind === 'plex' && MS) {
        MS.PlexHub.loadHome(selected.account).then(finish).catch(function () { self.homeLoading = false; self.render(); });
      } else if (selected.kind === 'jellyfin' && MS) {
        MS.JellyfinHub.loadHome(selected.account).then(finish).catch(function () { self.homeLoading = false; self.render(); });
      } else if (selected.kind === 'bridge' && V4) {
        V4.CompanionBridge.loadHome(selected.bridgeName).then(finish).catch(function () { self.homeLoading = false; self.render(); });
      } else {
        Iptv.IptvHub.loadAccount(selected.account, force).then(function (bundle) {
          var secs = [];
          if (bundle.movies.length) secs.push({ title: 'Films · ' + selected.name, type: 'movie', items: bundle.movies.slice(0, 30) });
          if (bundle.series.length) secs.push({ title: 'Séries · ' + selected.name, type: 'series', items: bundle.series.slice(0, 30) });
          if (bundle.channels.length) secs.push({ title: 'TV en direct · ' + selected.name, type: 'live', items: bundle.channels.slice(0, 30) });
          finish(secs);
        }).catch(function () {
          self.homeLoading = false;
          self.render();
        });
      }
    },

    openItem: function (item) {
      var self = this;
      if (item.type === 'live') {
        // Liste des chaînes de la même catégorie (sections live de l'accueil, sinon guide chargé)
        // pour que CH+/CH- et le flux .ts de secours fonctionnent aussi hors du guide TV.
        var siblings = [];
        (this.homeSections || []).forEach(function (sec) {
          if (sec.type === 'live' || sec.type === 'tv') {
            (sec.items || []).forEach(function (it) { if (it && it.url) siblings.push(it); });
          }
        });
        if (!siblings.length && this.guideState && this.guideState.channels && this.guideState.channels.length) {
          siblings = this.guideState.channels.slice(0, 80);
        }
        var seenUrls = {};
        siblings = siblings.filter(function (c) {
          if (seenUrls[c.url]) return false;
          seenUrls[c.url] = true;
          return true;
        });
        var chIdx = -1;
        for (var ci = 0; ci < siblings.length; ci++) {
          if (siblings[ci].url === item.url) { chIdx = ci; break; }
        }
        if (chIdx < 0) { siblings.unshift(item); chIdx = 0; }
        var liveSrcs = [{ name: item.name, url: item.url }];
        if (item.fallbackUrl) liveSrcs.push({ name: item.name + ' (TS)', url: item.fallbackUrl });
        root.MonCloudiPlayer.open({
          title: item.name,
          subtitle: item.group || item.apiName || 'Direct',
          isLive: true,
          sources: liveSrcs,
          channels: siblings,
          channelIndex: chIdx
        });
        return;
      }
      var route = {
        kind: 'details', item: item, meta: null, loading: true, selectedSeason: null,
        activeTab: null, prefetchedSources: [], prefetchedSubs: [], prefetchedSkips: [], prefetchedFor: null, prefetching: false
      };
      this.stack.push(route);
      this.render();

      var onMetaReady = function (meta) {
        route.meta = meta || { name: item.name, poster: item.posterUrl, background: item.backdropUrl, description: item.description || '' };
        route.loading = false;
        self.render();
        var sp = Store.settings.sourcePreferences || {};
        if (sp.prefetchOnDetailsOpen !== false) self.prefetchRouteSources(route);
      };

      var MS = root.MonCloudiMediaServers;
      var V4 = root.MonCloudiV4;
      if ((item.mediaKind === 'PLEX' || (item.url && item.url.indexOf('plex://') === 0)) && MS) {
        var pAcc = (Store.settings.mediaServerAccounts || []).filter(function (a) { return a.id === item.accountId; })[0];
        if (pAcc) {
          MS.PlexHub.loadDetails(pAcc, item).then(onMetaReady).catch(function () { onMetaReady(null); });
          return;
        }
      }
      if ((item.mediaKind === 'JELLYFIN' || (item.url && item.url.indexOf('jellyfin://') === 0)) && MS) {
        var jAcc = (Store.settings.mediaServerAccounts || []).filter(function (a) { return a.id === item.accountId; })[0];
        if (jAcc) {
          MS.JellyfinHub.loadDetails(jAcc, item).then(onMetaReady).catch(function () { onMetaReady(null); });
          return;
        }
      }
      if (item.bridgeProvider && V4 && V4.CompanionBridge) {
        V4.CompanionBridge.loadDetails(item.bridgeProvider, item.url).then(onMetaReady).catch(function () { onMetaReady(null); });
        return;
      }
      if (item.url && item.url.indexOf('iptv://') === 0) {
        var acc = (Store.settings.iptvAccounts || []).filter(function (a) { return a.id === item.accountId; })[0];
        if (item.type === 'series' && acc && item.seriesId) {
          Iptv.IptvHub.loadSeriesEpisodes(acc, item.seriesId).then(function (data) {
            onMetaReady({
              name: (data.info && data.info.name) || item.name,
              description: (data.info && data.info.plot) || item.description || '',
              poster: (data.info && data.info.cover) || item.posterUrl,
              background: item.backdropUrl || item.posterUrl,
              videos: data.videos
            });
          }).catch(function () { onMetaReady(null); });
        } else {
          onMetaReady({ name: item.name, poster: item.posterUrl, background: item.backdropUrl, description: item.description || '' });
        }
        return;
      }

      Stremio.Hub.fetchMeta(item.addonKey, item.type || 'movie', item.id).then(onMetaReady).catch(function () { onMetaReady(null); });
    },

    prefetchRouteSources: function (route) {
      var self = this;
      var item = route.item;
      var meta = route.meta || {};
      var firstEp = (meta.videos && meta.videos.length) ? meta.videos[0] : null;
      var epData = firstEp ? (firstEp.id || firstEp.directStreamUrl) : (meta.directData || item.directStreamUrl || item.id);
      var season = firstEp ? (firstEp.season || 1) : null;
      var episode = firstEp ? (firstEp.episode || 1) : null;
      route.prefetching = true;
      route.prefetchedFor = epData;
      this.resolveSuperAggregator(item, meta, epData, season, episode).then(function (bundle) {
        route.prefetchedSources = bundle.streams;
        route.prefetchedSubs = bundle.subtitles;
        route.prefetchedSkips = bundle.skipSegments;
        route.prefetching = false;
        if (self.stack[self.stack.length - 1] === route) self.render();
      }).catch(function () {
        route.prefetching = false;
        if (self.stack[self.stack.length - 1] === route) self.render();
      });
    },

    resolveSuperAggregator: function (item, meta, episodeData, season, episode) {
      var MS = root.MonCloudiMediaServers;
      var V4 = root.MonCloudiV4;
      var isSeries = item.type === 'series' || item.type === 'anime' || season != null;
      var tasks = [];
      var title = (meta && meta.name) || item.name;
      var year = (meta && (meta.year || meta.releaseInfo)) ? parseInt(String(meta.year || meta.releaseInfo).slice(0, 4), 10) : (item.year || null);

      var primaryAccountId = item.accountId || null;
      if ((item.mediaKind === 'PLEX' || (item.url && item.url.indexOf('plex://') === 0)) && MS) {
        var pAcc = (Store.settings.mediaServerAccounts || []).filter(function (a) { return a.id === item.accountId; })[0];
        if (pAcc) tasks.push(MS.PlexHub.loadStreams(pAcc, episodeData || item.id));
      } else if ((item.mediaKind === 'JELLYFIN' || (item.url && item.url.indexOf('jellyfin://') === 0)) && MS) {
        var jAcc = (Store.settings.mediaServerAccounts || []).filter(function (a) { return a.id === item.accountId; })[0];
        if (jAcc) tasks.push(MS.JellyfinHub.loadStreams(jAcc, episodeData || item.id));
      } else if (item.bridgeProvider && V4 && V4.CompanionBridge) {
        var bData = episodeData || (meta && meta.directData) || item.url;
        tasks.push(V4.CompanionBridge.loadStreams(item.bridgeProvider, bData));
      } else if (item.url && item.url.indexOf('iptv://') === 0) {
        var u = episodeData && /^https?:/i.test(episodeData) ? episodeData : item.directStreamUrl;
        if (u) tasks.push(Promise.resolve({ streams: [{ addonName: item.apiName, name: item.name, label: item.apiName + ' · ' + item.name, url: u, quality: 1080 }], subtitles: [], skipSegments: [] }));
      } else {
        var stType = item.type || 'movie';
        var stId = episodeData || item.id;
        tasks.push(
          Promise.all([
            Stremio.Hub.fetchAllStreams(stType, stId).catch(function () { return []; }),
            Stremio.Hub.fetchAllSubtitles(stType, stId).catch(function () { return []; })
          ]).then(function (r) { return { streams: r[0], subtitles: r[1], skipSegments: [] }; })
        );
      }

      if (MS) {
        (Store.settings.mediaServerAccounts || []).filter(function (a) { return a.enabled !== false && a.accessToken && a.id !== primaryAccountId; }).forEach(function (ms) {
          if (ms.kind === 'PLEX') tasks.push(MS.PlexHub.findLinksFor(ms, title, year, isSeries, season, episode));
          else if (ms.kind === 'JELLYFIN') tasks.push(MS.JellyfinHub.findLinksFor(ms, title, year, isSeries, season, episode));
        });
      }

      if (V4 && V4.NuvioHub) {
        tasks.push(V4.NuvioHub.resolveFor(item, season, episode).then(function (arr) { return { streams: arr, subtitles: [], skipSegments: [] }; }).catch(function () { return { streams: [], subtitles: [], skipSegments: [] }; }));
      }

      return Promise.all(tasks).then(function (bundles) {
        var allStreams = [];
        var allSubs = [];
        var allSkips = [];
        bundles.forEach(function (b) {
          if (!b) return;
          if (Array.isArray(b.streams)) allStreams = allStreams.concat(b.streams);
          if (Array.isArray(b.subtitles)) allSubs = allSubs.concat(b.subtitles);
          if (Array.isArray(b.skipSegments)) allSkips = allSkips.concat(b.skipSegments);
        });
        var sorted = (V4 && V4.SmartPicker)
          ? V4.SmartPicker.sort(allStreams, Store.settings.sourcePreferences, Store.settings.preferredQuality)
          : allStreams;
        return { streams: sorted, subtitles: allSubs, skipSegments: allSkips };
      });
    },

    playFromDetails: function (route, mode, episodeData, episodeLabel, forcedIdx) {
      var self = this;
      var item = route.item;
      var meta = route.meta || {};

      var targetData = episodeData || (meta.directData || item.directStreamUrl || item.id);
      var season = null;
      var episode = null;
      var nextFn = null;

      if (meta.videos && meta.videos.length) {
        var epIdx = 0;
        if (episodeData) {
          for (var j = 0; j < meta.videos.length; j++) {
            if (meta.videos[j].id === episodeData || meta.videos[j].directStreamUrl === episodeData) { epIdx = j; break; }
          }
        }
        var ep = meta.videos[epIdx];
        targetData = ep.directStreamUrl || ep.id;
        season = ep.season || 1;
        episode = ep.episode || (epIdx + 1);
        if (!episodeLabel) episodeLabel = 'S' + season + 'E' + episode + (ep.title || ep.name ? (' · ' + (ep.title || ep.name)) : '');
        if (epIdx + 1 < meta.videos.length) {
          var nxt = meta.videos[epIdx + 1];
          nextFn = function () {
            var nData = nxt.directStreamUrl || nxt.id;
            var nLabel = 'S' + (nxt.season || 1) + 'E' + (nxt.episode || 1) + (nxt.title || nxt.name ? (' · ' + (nxt.title || nxt.name)) : '');
            self.playFromDetails(route, 'auto', nData, nLabel);
          };
        }
      }

      var openWith = function (bundle) {
        var streams = bundle.streams || [];
        var subs = bundle.subtitles || [];
        var skips = bundle.skipSegments || [];
        if (!streams.length) {
          self.toast('Aucune source trouvée dans vos addons et serveurs.');
          return;
        }
        if (typeof forcedIdx === 'number' && streams[forcedIdx] && streams[forcedIdx].url) {
          root.MonCloudiPlayer.open({
            title: meta.name || item.name,
            subtitle: episodeLabel || item.apiName,
            item: item,
            episodeData: targetData,
            isLive: false,
            sources: streams,
            initialSourceIndex: forcedIdx,
            subtitles: subs,
            skipSegments: skips,
            onNextEpisode: nextFn
          });
          return;
        }
        var playable = streams.filter(function (s) { return !!s.url; });
        if (mode === 'pick' || !Store.settings.autoPlayBestSource || playable.length === 0) {
          self.openSourcesModal(meta.name || item.name, episodeLabel, item, targetData, streams, subs, nextFn, skips);
        } else {
          var bestIdx = 0;
          for (var k = 0; k < streams.length; k++) {
            if (streams[k].url) { bestIdx = k; break; }
          }
          root.MonCloudiPlayer.open({
            title: meta.name || item.name,
            subtitle: episodeLabel || item.apiName,
            item: item,
            episodeData: targetData,
            isLive: false,
            sources: streams,
            initialSourceIndex: bestIdx,
            subtitles: subs,
            skipSegments: skips,
            onNextEpisode: nextFn
          });
        }
      };

      if (route.prefetchedSources && route.prefetchedSources.length && route.prefetchedFor === targetData) {
        openWith({ streams: route.prefetchedSources, subtitles: route.prefetchedSubs || [], skipSegments: route.prefetchedSkips || [] });
        return;
      }

      this.toast('Agrégation des sources (Plex, Jellyfin, Stremio, Nuvio)…');
      this.resolveSuperAggregator(item, meta, targetData, season, episode).then(openWith);
    },

    openSourcesModal: function (title, subtitle, item, episodeData, streams, subs, onNext, skipSegments) {
      var self = this;
      var V4 = root.MonCloudiV4;
      var html = '<h2>Sources · ' + esc(title) + '</h2>' +
        (subtitle ? '<p class="muted" style="margin-bottom:14px;">' + esc(subtitle) + '</p>' : '') +
        streams.map(function (st, idx) {
          var rawBadges = (st.badges && st.badges.length) ? st.badges : (V4 ? V4.SmartPicker.extractTechBadges(st.label || st.name || '') : []);
          var badges = rawBadges.map(function (b) { return '<span class="tag-pill ' + b.cls + '">' + esc(b.label) + '</span>'; }).join('');
          var warn = st.isTorrentOnly ? '<span class="tag-pill tag-warn">Torrent P2P (Debrid requis sur TV Samsung)</span>' : '';
          return '<button class="focusable stream-item' + (st.isTorrentOnly ? ' disabled-stream' : '') + '" data-pick-stream="' + idx + '">' +
            '<div style="flex:1;min-width:0;padding-right:10px;">' +
              '<div style="font-weight:600;font-size:15px;">' + esc(st.addonName || st.name) + badges + warn + '</div>' +
              '<div class="muted" style="font-size:13px;margin-top:4px;white-space:pre-line;">' + esc(st.description || st.label || st.name) + '</div>' +
            '</div>' +
            '<span>' + (st.url ? '▶' : '⚠') + '</span>' +
          '</button>';
        }).join('') +
        '<div style="margin-top:14px;text-align:right;"><button class="focusable btn-tonal btn-sm" data-modal-close="1">Fermer</button></div>';

      this.openModal(html, function (modalEl) {
        var btns = modalEl.querySelectorAll('[data-pick-stream]');
        for (var i = 0; i < btns.length; i++) {
          btns[i].onclick = function () {
            var idx = parseInt(this.getAttribute('data-pick-stream'), 10);
            if (!streams[idx] || !streams[idx].url) {
              self.toast('Ce lien est un torrent P2P brut : utilisez le Pont PC ou un addon HTTPS/Debrid.');
              return;
            }
            self.closeModal();
            root.MonCloudiPlayer.open({
              title: title,
              subtitle: subtitle || item.apiName,
              item: item,
              episodeData: episodeData,
              isLive: false,
              sources: streams,
              initialSourceIndex: idx,
              subtitles: subs,
              skipSegments: skipSegments || [],
              onNextEpisode: onNext
            });
          };
        }
      });
    },

    openStremioQrModal: function () {
      var self = this;
      this.stopQrPoll();
      this.openModal(
        '<h2>Connexion rapide Stremio</h2>' +
        '<div style="text-align:center;padding:24px 0;"><div class="spinner" style="margin:0 auto 14px auto;"></div><p class="muted">Génération du code sur link.stremio.com…</p></div>' +
        '<div style="text-align:right;"><button class="focusable btn-tonal btn-sm" data-modal-close="1">Annuler</button></div>'
      );

      Stremio.AccountClient.createLinkCode().then(function (session) {
        var qrSvg = root.MonCloudiQR.renderSvg(session.link, 220);
        var html = '<h2>Connexion rapide Stremio</h2>' +
          '<div style="text-align:center;">' +
            '<p class="muted" style="font-size:14px;margin-bottom:8px;">1. Scannez ce QR code avec votre téléphone ou ouvrez <strong style="color:#B4A5FF;">' + esc(session.link) + '</strong><br/>2. Connectez-vous à votre compte Stremio et validez.</p>' +
            '<div class="qr-code-box">' + qrSvg + '</div><br/>' +
            '<div class="link-code-big">' + esc(session.code) + '</div>' +
            '<p id="qr-status" class="muted" style="font-size:13px;margin-top:8px;">● En attente de validation sur votre téléphone…</p>' +
          '</div>' +
          '<div style="margin-top:16px;text-align:right;"><button class="focusable btn-tonal btn-sm" data-modal-close="1">Fermer</button></div>';
        self.openModal(html);

        var polls = 0;
        self.qrPollTimer = setInterval(function () {
          polls++;
          if (polls > 75) {
            self.stopQrPoll();
            var stEl = document.getElementById('qr-status');
            if (stEl) stEl.textContent = 'Code expiré — fermez et recommencez.';
            return;
          }
          Stremio.AccountClient.pollLinkCode(session.code).then(function (authKey) {
            if (!authKey) return;
            self.stopQrPoll();
            var stEl = document.getElementById('qr-status');
            if (stEl) stEl.textContent = '✓ Connecté ! Synchronisation de vos addons Stremio…';
            return Stremio.AccountClient.fetchUser(authKey).then(function (acc) {
              return Stremio.AccountClient.syncAccount(acc).then(function (res) {
                self.closeModal();
                self.toast('Connecté à ' + acc.email + ' · ' + res.totalRemote + ' addon(s) synchronisé(s)');
                self.loadHome(true);
              });
            });
          }).catch(function () {});
        }, 4000);
      }).catch(function (err) {
        self.openModal('<h2>Connexion rapide Stremio</h2><p style="color:var(--error);margin:16px 0;">' + esc(err.message) + '</p><div style="text-align:right;"><button class="focusable btn-tonal btn-sm" data-modal-close="1">Fermer</button></div>');
      });
    },

    stopQrPoll: function () {
      if (this.qrPollTimer) { clearInterval(this.qrPollTimer); this.qrPollTimer = null; }
      if (this.plexPollTimer) { clearInterval(this.plexPollTimer); this.plexPollTimer = null; }
      if (this.jfPollTimer) { clearInterval(this.jfPollTimer); this.jfPollTimer = null; }
    },

    openPlexQrModal: function () {
      var self = this;
      var MS = root.MonCloudiMediaServers;
      if (!MS) return;
      this.stopQrPoll();
      var clientId = 'mc-tizen-' + Date.now().toString(36);
      this.openModal('<h2>Connecter un serveur Plex</h2><div style="text-align:center;padding:24px 0;"><div class="spinner" style="margin:0 auto 14px auto;"></div><p class="muted">Génération du code PIN sur plex.tv…</p></div><div style="text-align:right;"><button class="focusable btn-tonal btn-sm" data-modal-close="1">Annuler</button></div>');

      MS.PlexClient.createPin(clientId).then(function (pin) {
        var qrSvg = root.MonCloudiQR.renderSvg(pin.link, 220);
        self.openModal(
          '<h2>Connecter un serveur Plex</h2><div style="text-align:center;">' +
            '<p class="muted" style="font-size:14px;margin-bottom:8px;">Scannez ce QR code ou ouvrez <strong style="color:#FBBF24;">plex.tv/link</strong> et entrez ce code :</p>' +
            '<div class="qr-code-box">' + qrSvg + '</div><br/>' +
            '<div class="link-code-big">' + esc(pin.code) + '</div>' +
            '<p id="plex-st" class="muted" style="font-size:13px;margin-top:8px;">● En attente de validation…</p>' +
          '</div><div style="text-align:right;margin-top:14px;"><button class="focusable btn-tonal btn-sm" data-modal-close="1">Fermer</button></div>'
        );
        var tries = 0;
        self.plexPollTimer = setInterval(function () {
          if (++tries > 75) { self.stopQrPoll(); return; }
          MS.PlexClient.pollPin(clientId, pin.id).then(function (token) {
            if (!token) return;
            self.stopQrPoll();
            var st = document.getElementById('plex-st');
            if (st) st.textContent = '✓ Connecté ! Découverte de vos serveurs Plex…';
            return Promise.all([
              MS.PlexClient.listServers(token, clientId),
              MS.PlexClient.fetchUserName(token, clientId)
            ]).then(function (res) {
              var servers = res[0] || [];
              var userName = res[1] || '';
              if (!servers.length) { self.closeModal(); self.toast('Aucun serveur Plex actif trouvé sur ce compte.'); return; }
              var saveServer = function (srv) {
                var acc = {
                  id: 'plex_' + Date.now().toString(36),
                  kind: 'PLEX',
                  name: srv.name,
                  serverUrl: srv.url,
                  alternateUrls: srv.alternateUrls || [],
                  accessToken: token,
                  userId: '',
                  userName: userName,
                  clientId: clientId,
                  enabled: true
                };
                Store.updateSettings({ mediaServerAccounts: (Store.settings.mediaServerAccounts || []).concat([acc]) });
                self.closeModal();
                self.toast('Serveur Plex « ' + srv.name + ' » connecté !');
                self.loadHome(true);
                self.render();
              };
              if (servers.length === 1) { saveServer(servers[0]); return; }
              var pickHtml = '<h2>Choisir un serveur Plex</h2>' +
                servers.map(function (s, idx) {
                  return '<button class="focusable stream-item" data-pick-plex="' + idx + '"><span>' + esc(s.name) + ' <small class="muted">(' + esc(s.url) + ')</small></span><span>' + (s.local ? 'LAN' : 'Distant') + '</span></button>';
                }).join('');
              self.openModal(pickHtml, function (m) {
                forEachNode(m.querySelectorAll('[data-pick-plex]'), function (b) {
                  b.onclick = function () { saveServer(servers[parseInt(this.getAttribute('data-pick-plex'), 10)]); };
                });
              });
            });
          }).catch(function () {});
        }, 4000);
      }).catch(function (e) {
        self.openModal('<h2>Connexion Plex</h2><p style="color:var(--error);margin:14px 0;">' + esc(e.message) + '</p><div style="text-align:right;"><button class="focusable btn-tonal btn-sm" data-modal-close="1">Fermer</button></div>');
      });
    },

    openJellyfinModal: function () {
      var self = this;
      var MS = root.MonCloudiMediaServers;
      if (!MS) return;
      var clientId = 'mc-tizen-' + Date.now().toString(36);
      var html = '<h2>Connecter Jellyfin / Emby</h2>' +
        '<input id="jf-url" class="tv-input focusable" style="width:100%;margin-bottom:10px;" placeholder="http://192.168.1.10:8096"/>' +
        '<div style="display:flex;margin-bottom:10px;">' +
          '<input id="jf-user" class="tv-input focusable" style="margin-right:10px;" placeholder="Utilisateur (ou utilisez Quick Connect)"/>' +
          '<input id="jf-pass" class="tv-input focusable" type="password" placeholder="Mot de passe"/>' +
        '</div>' +
        '<div id="jf-qc-box" style="text-align:center;"></div>' +
        '<p id="jf-err" style="color:var(--error);font-size:13px;min-height:18px;"></p>' +
        '<div class="row-gap" style="justify-content:flex-end;margin-top:8px;">' +
          '<button class="focusable btn-tonal btn-sm" data-modal-close="1">Annuler</button>' +
          '<button id="jf-qc" class="focusable btn-tonal btn-sm">⚡ Quick Connect</button>' +
          '<button id="jf-go" class="focusable btn-primary btn-sm">Connexion</button>' +
        '</div>';
      this.openModal(html, function (m) {
        var saveAuth = function (url, auth) {
          var acc = {
            id: 'jf_' + Date.now().toString(36),
            kind: 'JELLYFIN',
            name: auth.serverName || 'Jellyfin',
            serverUrl: url.replace(/\/+$/, ''),
            alternateUrls: [],
            accessToken: auth.token,
            userId: auth.userId,
            userName: auth.userName || '',
            clientId: clientId,
            enabled: true
          };
          Store.updateSettings({ mediaServerAccounts: (Store.settings.mediaServerAccounts || []).concat([acc]) });
          self.closeModal();
          self.toast('Serveur Jellyfin « ' + acc.name + ' » connecté !');
          self.loadHome(true);
          self.render();
        };
        m.querySelector('#jf-go').onclick = function () {
          var url = m.querySelector('#jf-url').value.trim();
          var user = m.querySelector('#jf-user').value.trim();
          var pass = m.querySelector('#jf-pass').value;
          if (!url || !user) return;
          m.querySelector('#jf-err').textContent = '';
          MS.JellyfinClient.authenticate(url, clientId, user, pass).then(function (auth) {
            saveAuth(url, auth);
          }).catch(function (e) { m.querySelector('#jf-err').textContent = e.message; });
        };
        m.querySelector('#jf-qc').onclick = function () {
          var url = m.querySelector('#jf-url').value.trim();
          if (!url) { m.querySelector('#jf-err').textContent = 'Entrez d’abord l’adresse de votre serveur Jellyfin.'; return; }
          m.querySelector('#jf-err').textContent = '';
          MS.JellyfinClient.quickConnectInitiate(url, clientId).then(function (qc) {
            m.querySelector('#jf-qc-box').innerHTML = '<div class="link-code-big">' + esc(qc.code) + '</div><p class="muted" style="font-size:13px;">Entrez ce code dans Jellyfin → Profil → Quick Connect</p>';
            self.stopQrPoll();
            var tries = 0;
            self.jfPollTimer = setInterval(function () {
              if (++tries > 75) { self.stopQrPoll(); return; }
              MS.JellyfinClient.pollQuickConnect(url, clientId, qc.secret).then(function (auth) {
                if (!auth) return;
                self.stopQrPoll();
                saveAuth(url, auth);
              }).catch(function () {});
            }, 3000);
          }).catch(function (e) { m.querySelector('#jf-err').textContent = e.message; });
        };
      });
    },

    openNuvioRepoModal: function () {
      var self = this;
      var V4 = root.MonCloudiV4;
      var html = '<h2>Ajouter un dépôt Nuvio JS</h2>' +
        '<p class="muted" style="font-size:13px;margin-bottom:12px;">URL du manifest.json Nuvio (exécuté nativement dans le moteur V8 de votre TV Samsung).</p>' +
        '<input id="nv-url" class="tv-input focusable" style="width:100%;margin-bottom:10px;" placeholder="https://…/manifest.json"/>' +
        '<p id="nv-err" style="color:var(--error);font-size:13px;min-height:18px;"></p>' +
        '<div class="row-gap" style="justify-content:flex-end;">' +
          '<button class="focusable btn-tonal btn-sm" data-modal-close="1">Annuler</button>' +
          '<button id="nv-add" class="focusable btn-primary btn-sm">Installer le dépôt</button>' +
        '</div>';
      this.openModal(html, function (m) {
        m.querySelector('#nv-add').onclick = function () {
          var raw = m.querySelector('#nv-url').value.trim();
          if (!raw || !V4) return;
          var btn = this;
          btn.textContent = 'Téléchargement…';
          V4.NuvioHub.fetchRepo(raw).then(function (plugins) {
            var norm = V4.NuvioHub.normalize(raw);
            var next = (Store.settings.nuvioRepos || []).filter(function (r) { return V4.NuvioHub.normalize(r.url) !== norm; });
            next.push({ url: norm, name: norm.replace(/^https?:\/\//i, '').split('/')[0], enabled: true });
            Store.updateSettings({ nuvioRepos: next });
            self.closeModal();
            self.toast('Dépôt Nuvio ajouté : ' + plugins.length + ' plugin(s) JS prêt(s)');
            self.render();
          }).catch(function (e) {
            m.querySelector('#nv-err').textContent = e.message;
            btn.textContent = 'Installer le dépôt';
          });
        };
      });
    },

    openPcBridgeModal: function () {
      var self = this;
      var V4 = root.MonCloudiV4;
      var html = '<h2>Pont PC & Synchronisation LAN</h2>' +
        '<p class="muted" style="font-size:13px;margin-bottom:12px;">Sur MonCloudi PC, ouvrez Paramètres → Télécommande / Pont PC pour voir l’adresse IP et le jeton d’appairage.</p>' +
        '<input id="pc-host" class="tv-input focusable" style="width:100%;margin-bottom:10px;" placeholder="http://192.168.1.10:8787" value="' + esc(Store.settings.companionHostUrl || '') + '"/>' +
        '<input id="pc-tok" class="tv-input focusable" style="width:100%;margin-bottom:10px;" placeholder="Jeton d’appairage (Token)" value="' + esc(Store.settings.companionToken || '') + '"/>' +
        '<p id="pc-err" style="color:var(--error);font-size:13px;min-height:18px;"></p>' +
        '<div class="row-gap" style="justify-content:flex-end;">' +
          '<button class="focusable btn-tonal btn-sm" data-modal-close="1">Annuler</button>' +
          '<button id="pc-sync" class="focusable btn-primary btn-sm">Synchroniser tout en 1 clic</button>' +
        '</div>';
      this.openModal(html, function (m) {
        m.querySelector('#pc-sync').onclick = function () {
          var host = m.querySelector('#pc-host').value.trim();
          var tok = m.querySelector('#pc-tok').value.trim();
          if (host === '999999999' || tok === '999999999') {
            self.closeModal();
            self.applySecretCode('999999999');
            return;
          }
          var btn = this;
          btn.textContent = 'Synchronisation…';
          m.querySelector('#pc-err').textContent = '';
          V4.CompanionBridge.syncFromPc(host, tok).then(function (msg) {
            self.closeModal();
            self.toast(msg);
            self.bootstrapData();
          }).catch(function (e) {
            m.querySelector('#pc-err').textContent = e.message;
            btn.textContent = 'Synchroniser tout en 1 clic';
          });
        };
      });
    },

    openStremioEmailModal: function () {
      var self = this;
      var html = '<h2>Connexion au compte Stremio</h2>' +
        '<p class="muted" style="font-size:13px;margin-bottom:14px;">Votre mot de passe n’est jamais enregistré : seul le jeton de session Stremio est conservé pour synchroniser vos addons.</p>' +
        '<div style="display:flex;flex-direction:column;">' +
          '<input id="st-email" class="tv-input focusable" type="email" placeholder="Adresse e-mail Stremio" style="margin-bottom:12px;"/>' +
          '<input id="st-pass" class="tv-input focusable" type="password" placeholder="Mot de passe" style="margin-bottom:12px;"/>' +
          '<p id="st-err" style="color:var(--error);font-size:13px;min-height:20px;"></p>' +
        '</div>' +
        '<div class="row-gap" style="justify-content:flex-end;margin-top:10px;">' +
          '<button class="focusable btn-tonal btn-sm" data-modal-close="1">Annuler</button>' +
          '<button id="st-submit" class="focusable btn-primary btn-sm">Se connecter & synchroniser</button>' +
        '</div>';
      this.openModal(html, function (modalEl) {
        modalEl.querySelector('#st-submit').onclick = function () {
          var email = modalEl.querySelector('#st-email').value.trim();
          var pass = modalEl.querySelector('#st-pass').value;
          var errEl = modalEl.querySelector('#st-err');
          var btn = this;
          btn.textContent = 'Synchronisation…';
          btn.disabled = true;
          errEl.textContent = '';
          Stremio.AccountClient.login(email, pass).then(function (acc) {
            return Stremio.AccountClient.syncAccount(acc).then(function (res) {
              self.closeModal();
              self.toast('Connecté à ' + acc.email + ' · ' + res.totalRemote + ' addon(s) synchronisé(s)');
              self.loadHome(true);
            });
          }).catch(function (err) {
            errEl.textContent = err.message || 'Connexion impossible';
            btn.textContent = 'Se connecter & synchroniser';
            btn.disabled = false;
          });
        };
      });
    },

    openManualStremioModal: function () {
      var self = this;
      var html = '<h2>Ajouter un addon Stremio</h2>' +
        '<p class="muted" style="font-size:13px;margin-bottom:12px;">Collez l’URL du manifest (https://…/manifest.json ou stremio://…)</p>' +
        '<input id="st-url" class="tv-input focusable" style="width:100%;margin-bottom:12px;" placeholder="https://…/manifest.json"/>' +
        '<p id="st-url-err" style="color:var(--error);font-size:13px;min-height:18px;"></p>' +
        '<div class="row-gap" style="justify-content:flex-end;margin-top:10px;">' +
          '<button class="focusable btn-tonal btn-sm" data-modal-close="1">Annuler</button>' +
          '<button id="st-url-add" class="focusable btn-primary btn-sm">Ajouter</button>' +
        '</div>';
      this.openModal(html, function (modalEl) {
        modalEl.querySelector('#st-url-add').onclick = function () {
          var raw = modalEl.querySelector('#st-url').value.trim();
          if (!raw) return;
          if (raw === '999999999') {
            self.closeModal();
            self.applySecretCode('999999999');
            return;
          }
          this.textContent = 'Vérification…';
          var btn = this;
          Stremio.Hub.fetchManifest(raw).then(function (manifest) {
            var next = Store.settings.stremioAddons.filter(function (a) { return a.manifestUrl.toLowerCase() !== manifest.manifestUrl.toLowerCase(); });
            next.push({ manifestUrl: manifest.manifestUrl, name: manifest.name, enabled: true, fromAccount: false });
            Store.updateSettings({ stremioAddons: next });
            return Stremio.Hub.syncFromStore().then(function () {
              self.closeModal();
              self.toast('Addon « ' + manifest.name + ' » ajouté');
              self.loadHome(true);
            });
          }).catch(function (err) {
            modalEl.querySelector('#st-url-err').textContent = 'Addon invalide : ' + err.message;
            btn.textContent = 'Ajouter';
          });
        };
      });
    },

    openIptvModal: function (existingAcc) {
      var self = this;
      var acc = existingAcc || { id: 'ip_' + Date.now().toString(36), name: '', type: 'XTREAM', url: '', username: '', password: '', enabled: true, showLive: true, showMovies: true, showSeries: true, hiddenKeywords: '' };
      var curType = acc.type || 'XTREAM';
      var html = '<h2>' + (existingAcc ? 'Modifier ' + esc(acc.name) : 'Ajouter un compte IPTV') + '</h2>' +
        '<div style="margin-bottom:12px;">' +
          '<button id="ip-type-xt" class="focusable pill' + (curType === 'XTREAM' ? ' active' : '') + '">Xtream Codes</button>' +
          '<button id="ip-type-m3u" class="focusable pill' + (curType === 'M3U' ? ' active' : '') + '">Playlist M3U</button>' +
        '</div>' +
        '<input id="ip-name" class="tv-input focusable" style="width:100%;margin-bottom:10px;" placeholder="Nom (ex : Mon IPTV)" value="' + esc(acc.name) + '"/>' +
        '<input id="ip-url" class="tv-input focusable" style="width:100%;margin-bottom:10px;" placeholder="Serveur (http://serveur:port) ou URL .m3u" value="' + esc(acc.url) + '"/>' +
        '<div id="ip-xt-creds" style="' + (curType === 'M3U' ? 'display:none;' : 'display:flex;margin-bottom:10px;') + '">' +
          '<input id="ip-user" class="tv-input focusable" style="margin-right:10px;" placeholder="Identifiant" value="' + esc(acc.username) + '"/>' +
          '<input id="ip-pass" class="tv-input focusable" type="password" placeholder="Mot de passe" value="' + esc(acc.password) + '"/>' +
        '</div>' +
        '<input id="ip-kw" class="tv-input focusable" style="width:100%;margin-bottom:14px;" placeholder="Mots-clés masqués (ex : DE, IT, SD)" value="' + esc(acc.hiddenKeywords || '') + '"/>' +
        '<div class="row-gap" style="justify-content:flex-end;">' +
          '<button class="focusable btn-tonal btn-sm" data-modal-close="1">Annuler</button>' +
          '<button id="ip-save" class="focusable btn-primary btn-sm">Enregistrer</button>' +
        '</div>';
      this.openModal(html, function (modalEl) {
        modalEl.querySelector('#ip-type-xt').onclick = function () { curType = 'XTREAM'; this.classList.add('active'); modalEl.querySelector('#ip-type-m3u').classList.remove('active'); modalEl.querySelector('#ip-xt-creds').style.display = 'flex'; };
        modalEl.querySelector('#ip-type-m3u').onclick = function () { curType = 'M3U'; this.classList.add('active'); modalEl.querySelector('#ip-type-xt').classList.remove('active'); modalEl.querySelector('#ip-xt-creds').style.display = 'none'; };
        modalEl.querySelector('#ip-save').onclick = function () {
          var url = modalEl.querySelector('#ip-url').value.trim();
          if (!url) return;
          var saved = Object.assign({}, acc, {
            name: modalEl.querySelector('#ip-name').value.trim() || 'IPTV',
            type: curType,
            url: url,
            username: modalEl.querySelector('#ip-user').value.trim(),
            password: modalEl.querySelector('#ip-pass').value.trim(),
            hiddenKeywords: modalEl.querySelector('#ip-kw').value.trim()
          });
          var list = existingAcc
            ? Store.settings.iptvAccounts.map(function (x) { return x.id === saved.id ? saved : x; })
            : Store.settings.iptvAccounts.concat([saved]);
          Store.updateSettings({ iptvAccounts: list });
          Iptv.IptvHub.clearCache();
          self.closeModal();
          self.toast('Compte IPTV « ' + saved.name + ' » enregistré');
          self.loadHome(true);
        };
      });
    },

    openProfilesGate: function (canClose) {
      var self = this;
      var gate = document.getElementById('profile-gate');
      var profiles = Store.settings.profiles;
      gate.classList.remove('hidden');
      this.gateMandatory = (canClose === false); // gate de démarrage : fermeture interdite tant qu'aucun profil n'est choisi
      gate.innerHTML = '<h1 class="profile-gate-title">Qui regarde ?</h1>' +
        '<div class="profile-grid">' +
          profiles.map(function (p) {
            return '<button class="focusable profile-card" data-pick-profile="' + esc(p.id) + '">' +
              Avatars.renderAvatarHtml(p.avatar, p.color, p.name, 126, 18) +
              '<span class="profile-card-name">' + esc(p.name) + (p.kids ? ' · Enfant' : '') + '</span>' +
            '</button>';
          }).join('') +
          '<button class="focusable profile-card" data-add-profile="1">' +
            '<div class="avatar-tile" style="width:126px;height:126px;border-radius:18%;background:var(--surface-high);font-size:48px;">+</div>' +
            '<span class="profile-card-name">Ajouter</span>' +
          '</button>' +
        '</div>' +
        (canClose !== false ? '<button class="focusable btn-tonal" style="margin-top:28px;" data-close-gate="1">Fermer</button>' : '');

      var cards = gate.querySelectorAll('[data-pick-profile]');
      for (var i = 0; i < cards.length; i++) {
        cards[i].onclick = function () {
          var pid = this.getAttribute('data-pick-profile');
          var target = Store.settings.profiles.filter(function (x) { return x.id === pid; })[0];
          if (!target) return;
          var reqPin = Store.pinRequiredFor(target);
          if (reqPin) {
            self.promptPin('Code PIN pour ' + target.name, reqPin, function () {
              Store.switchProfile(target.id);
              gate.classList.add('hidden');
              self.gateMandatory = false;
              self.render();
            });
          } else {
            Store.switchProfile(target.id);
            gate.classList.add('hidden');
            self.gateMandatory = false;
            self.render();
          }
        };
      }
      var addBtn = gate.querySelector('[data-add-profile]');
      if (addBtn) addBtn.onclick = function () { self.openCreateProfileModal(); };
      var closeBtn = gate.querySelector('[data-close-gate]');
      if (closeBtn) closeBtn.onclick = function () { gate.classList.add('hidden'); self.gateMandatory = false; self.render(); };
      root.MonCloudiRemote.focusFirstIn(gate);
    },

    openCreateProfileModal: function () {
      var self = this;
      var chosen = Avatars.pickUnused(Store.settings.profiles).id;
      var kids = false;
      var html = '<h2>Nouveau profil</h2>' +
        '<input id="pr-name" class="tv-input focusable" style="width:100%;margin-bottom:12px;" placeholder="Prénom (ex : Alex, Enfants…)"/>' +
        '<div style="margin-bottom:12px;"><button id="pr-kids" class="focusable pill">Profil Enfant : Non</button></div>' +
        '<p class="muted" style="font-size:13px;margin-bottom:8px;">Choisir parmi les 32 avatars :</p>' +
        '<div style="display:flex;flex-wrap:wrap;max-height:240px;overflow-y:auto;padding:4px;">' +
          Avatars.all.map(function (av) {
            return '<button class="focusable" data-pick-av="' + av.id + '" style="background:transparent;border:2px solid ' + (av.id === chosen ? '#fff' : 'transparent') + ';border-radius:14px;padding:3px;margin:4px;">' +
              Avatars.renderAvatarHtml(av.id, av.bgTop, av.label, 54, 18) +
            '</button>';
          }).join('') +
        '</div>' +
        '<div class="row-gap" style="justify-content:flex-end;margin-top:14px;">' +
          '<button class="focusable btn-tonal btn-sm" data-modal-close="1">Annuler</button>' +
          '<button id="pr-save" class="focusable btn-primary btn-sm">Créer le profil</button>' +
        '</div>';
      this.openModal(html, function (modalEl) {
        var avBtns = modalEl.querySelectorAll('[data-pick-av]');
        for (var i = 0; i < avBtns.length; i++) {
          avBtns[i].onclick = function () {
            chosen = this.getAttribute('data-pick-av');
            for (var j = 0; j < avBtns.length; j++) avBtns[j].style.borderColor = 'transparent';
            this.style.borderColor = '#FFFFFF';
          };
        }
        modalEl.querySelector('#pr-kids').onclick = function () {
          kids = !kids;
          this.textContent = 'Profil Enfant : ' + (kids ? 'Oui' : 'Non');
          this.classList.toggle('active', kids);
        };
        modalEl.querySelector('#pr-save').onclick = function () {
          var name = modalEl.querySelector('#pr-name').value.trim();
          if (!name) return;
          var av = Avatars.find(chosen) || Avatars.all[0];
          var next = Store.settings.profiles.concat([{
            id: 'p_' + Date.now().toString(36),
            name: name,
            color: av.bgTop,
            avatar: av.id,
            pin: null,
            kids: kids,
            maxAge: 12,
            blockUnrated: false
          }]);
          Store.updateSettings({ profiles: next, askProfileAtStartup: next.length >= 2 });
          self.closeModal();
          self.openProfilesGate(true);
        };
      });
    },

    promptPin: function (title, expected, onSuccess) {
      var html = '<h2>' + esc(title) + '</h2>' +
        '<input id="pin-in" class="tv-input focusable" type="password" maxlength="6" style="width:100%;margin-bottom:10px;" placeholder="Code PIN"/>' +
        '<p id="pin-err" style="color:var(--error);font-size:13px;min-height:18px;"></p>' +
        '<div class="row-gap" style="justify-content:flex-end;">' +
          '<button class="focusable btn-tonal btn-sm" data-modal-close="1">Annuler</button>' +
          '<button id="pin-ok" class="focusable btn-primary btn-sm">Valider</button>' +
        '</div>';
      var self = this;
      this.openModal(html, function (modalEl) {
        modalEl.querySelector('#pin-ok').onclick = function () {
          if (modalEl.querySelector('#pin-in').value === expected) { self.closeModal(); onSuccess(); }
          else modalEl.querySelector('#pin-err').textContent = 'Code incorrect';
        };
      });
    },

    openModal: function (innerHtml, bindFn) {
      var modal = document.getElementById('modal-root');
      modal.classList.remove('hidden');
      modal.innerHTML = '<div class="modal-box">' + innerHtml + '</div>';
      var closeBtns = modal.querySelectorAll('[data-modal-close]');
      var self = this;
      for (var i = 0; i < closeBtns.length; i++) {
        closeBtns[i].onclick = function () { self.closeModal(); };
      }
      if (bindFn) bindFn(modal);
      root.MonCloudiRemote.focusFirstIn(modal);
    },

    closeModal: function () {
      this.stopQrPoll();
      var modal = document.getElementById('modal-root');
      modal.classList.add('hidden');
      modal.innerHTML = '';
      root.MonCloudiRemote.focusFirstIn();
    },

    openGuide: function () {
      var self = this;
      this.stack.push({ kind: 'tvguide' });
      var accounts = (Store.settings.iptvAccounts || []).filter(function (a) { return a.enabled !== false; });
      if (!accounts.length) { this.render(); return; }
      var acc = accounts.filter(function (a) { return a.id === self.guideState.accountId; })[0] || accounts[0];
      this.loadGuideFor(acc, false);
    },

    loadGuideFor: function (acc, force) {
      var self = this;
      this.guideState.accountId = acc.id;
      this.guideState.loading = true;
      this.render();
      Iptv.IptvHub.loadAccount(acc, force).then(function (bundle) {
        self.guideState.channels = bundle.channels || [];
        self.guideState.loading = false;
        self.render();
        return Iptv.IptvHub.loadEpg(acc, bundle.epgUrl).then(function (epg) {
          self.guideState.epg = epg || {};
          self.render();
        });
      }).catch(function () {
        self.guideState.loading = false;
        self.render();
      });
    },

    applySecretCode: function (code) {
      var self = this;
      var V4 = root.MonCloudiV4;
      if (String(code || '').trim() !== '999999999' || !V4 || !V4.SecretPreset) return false;
      var preset = root.MonCloudiLocalPreset;
      if (!preset) {
        this.toast('Code 999999999 : aucun pack local intégré dans cette build (générez-le avec sync-pc-preset.mjs).');
        return true;
      }
      var res = V4.SecretPreset.applyToStore(preset);
      if (!res.ok) {
        this.toast('Pack local invalide.');
        return true;
      }
      this.toast('Synchronisation de vos sources PC (Stremio + CloudStream)…');
      var stremioP = Stremio.Hub.syncFromStore().catch(function () {});
      var bridgeP = res.hasBridge
        ? V4.CompanionBridge.syncFromPc(res.companionHostUrl, res.companionToken).catch(function () { return null; })
        : Promise.resolve(null);
      Promise.all([stremioP, bridgeP]).then(function (results) {
        var bridgeMsg = results[1];
        var parts = [];
        if (res.stremioCount > 0) parts.push(res.stremioCount + ' addon(s) Stremio');
        if (bridgeMsg) {
          parts.push('Pont PC CloudStream connecté (' + (V4.CompanionBridge.providers || []).length + ' extensions)');
        } else if (res.hasBridge) {
          parts.push('Pont PC prêt (allumez MonCloudi PC pour CloudStream)');
        }
        self.toast('Sources installées : ' + (parts.join(' · ') || 'OK'));
        self.bootstrapData();
      });
      return true;
    },

    runSearch: function (query) {
      var self = this;
      var q = String(query != null ? query : this.searchQuery).trim();
      if (q === '999999999') {
        this.searchQuery = '';
        this.applySecretCode('999999999');
        return;
      }
      this.searchQuery = q;
      if (!q) { this.searchGroups = []; this.render(); return; }
      Store.addSearchHistory(q);
      this.searching = true;
      this.render();
      var MS = root.MonCloudiMediaServers;
      var V4 = root.MonCloudiV4;
      var jobs = [Stremio.Hub.searchAll(q).catch(function () { return []; })];
      if (MS) {
        (Store.settings.mediaServerAccounts || []).filter(function (a) { return a.enabled !== false && a.accessToken; }).forEach(function (ms) {
          jobs.push(ms.kind === 'PLEX' ? MS.PlexHub.search(ms, q) : MS.JellyfinHub.search(ms, q));
        });
      }
      if (V4 && V4.CompanionBridge && Array.isArray(V4.CompanionBridge.providers)) {
        V4.CompanionBridge.providers.slice(0, 6).forEach(function (bp) {
          jobs.push(V4.CompanionBridge.search(bp.name, q));
        });
      }
      Promise.all(jobs).then(function (nested) {
        var items = nested.reduce(function (acc, a) { return acc.concat(a || []); }, []);
        var low = q.toLowerCase();
        Object.keys(Iptv.IptvHub.cache).forEach(function (k) {
          var b = Iptv.IptvHub.cache[k];
          ['movies', 'series', 'channels'].forEach(function (prop) {
            (b[prop] || []).forEach(function (it) {
              if (it.name && it.name.toLowerCase().indexOf(low) >= 0) items.push(it);
            });
          });
        });
        self.searchGroups = Stremio.mergeSearchResults(items);
        self.searching = false;
        self.render();
      }).catch(function () {
        self.searching = false;
        self.render();
      });
    },

    handleBack: function () {
      var modal = document.getElementById('modal-root');
      if (!modal.classList.contains('hidden')) { this.closeModal(); return; }
      var gate = document.getElementById('profile-gate');
      if (!gate.classList.contains('hidden')) {
        if (this.gateMandatory) { this.toast('Sélectionnez un profil pour continuer'); return; }
        gate.classList.add('hidden');
        this.gateMandatory = false;
        this.render();
        return;
      }
      if (root.MonCloudiPlayer.active) {
        if (root.MonCloudiPlayer.panel) { root.MonCloudiPlayer.panel = null; root.MonCloudiPlayer.renderOsd(); }
        else root.MonCloudiPlayer.close();
        return;
      }
      if (this.cinemaMode) { this.cinemaMode = false; this.render(); return; }
      if (this.stack.length > 0) { this.stack.pop(); this.render(); return; }
      if (this.tab !== 'home') { this.tab = 'home'; this.render(); return; }
      // Double-back to exit on Tizen TV
      var now = Date.now();
      if (now < this.exitArmedUntil) {
        try { if (typeof tizen !== 'undefined' && tizen.application) tizen.application.getCurrentApplication().exit(); } catch (e) {}
      } else {
        this.exitArmedUntil = now + 2600;
        this.toast('Appuyez encore sur Retour pour quitter MonCloudi');
      }
    },

    render: function () {
      var appEl = document.getElementById('app');
      if (!appEl) return;
      var topRoute = this.stack.length ? this.stack[this.stack.length - 1] : null;
      var screenHtml = '';
      if (topRoute) {
        if (topRoute.kind === 'details') screenHtml = UI.renderDetails(this, topRoute);
        else if (topRoute.kind === 'category') screenHtml = UI.renderCategory(this, topRoute);
        else if (topRoute.kind === 'tvguide') screenHtml = UI.renderTvGuide(this);
        else if (topRoute.kind === 'stats') screenHtml = UI.renderStats();
        else if (topRoute.kind === 'settings-sub') screenHtml = UI.renderSettingsSub(this, topRoute.page);
      } else {
        if (this.tab === 'home') screenHtml = UI.renderHome(this);
        else if (this.tab === 'search') screenHtml = UI.renderSearch(this);
        else if (this.tab === 'library') screenHtml = UI.renderLibrary(this);
        else if (this.tab === 'addons') screenHtml = UI.renderAddons(this);
        else if (this.tab === 'settings') screenHtml = UI.renderSettings(this);
      }

      var hideSidebar = this.cinemaMode && this.tab === 'home' && !topRoute;
      // Mémoriser le focus (signature stable) pour le restaurer après reconstruction du DOM :
      // évite que le timer hero (10 s) ou l'arrivée de métadonnées ne vole le focus à l'utilisateur.
      var prevFocus = document.activeElement;
      var focusSig = (prevFocus && prevFocus !== document.body && appEl.contains(prevFocus) && root.MonCloudiRemote)
        ? root.MonCloudiRemote.signature(prevFocus) : null;
      appEl.innerHTML = (hideSidebar ? '' : UI.renderSidebar(this)) + '<main class="stage">' + screenHtml + '</main>';
      this.bindEvents(appEl);
      if (document.getElementById('modal-root').classList.contains('hidden') && document.getElementById('profile-gate').classList.contains('hidden') && !root.MonCloudiPlayer.active) {
        var stage = appEl.querySelector('.stage');
        var restored = focusSig ? root.MonCloudiRemote.findBySignature(appEl, focusSig) : null;
        if (restored) {
          root.MonCloudiRemote.focusElement(restored);
        } else if (!document.activeElement || document.activeElement === document.body || !appEl.contains(document.activeElement)) {
          // Focus perdu par le re-render : on ne replace le focus que dans ce cas
          root.MonCloudiRemote.focusFirstIn(stage || appEl);
        }
      }
    },

    // Re-rend uniquement la section hero (rotation du timer / arrivée des métadonnées) sans reconstruire
    // tout le DOM : pas de rechargement des posters des rangées ni de vol de focus dans la page.
    refreshHero: function () {
      var slot = document.getElementById('hero-slot');
      if (!slot || this.tab !== 'home' || this.stack.length > 0 || !UI.renderHeroSection) { this.render(); return; }
      var prevFocus = document.activeElement;
      var focusSig = (prevFocus && prevFocus !== document.body && slot.contains(prevFocus) && root.MonCloudiRemote)
        ? root.MonCloudiRemote.signature(prevFocus) : null;
      slot.innerHTML = UI.renderHeroSection(this);
      this.bindEvents(slot);
      if (focusSig && root.MonCloudiRemote) {
        var restored = root.MonCloudiRemote.findBySignature(slot, focusSig);
        if (restored) root.MonCloudiRemote.focusElement(restored);
      }
      // Si le focus était ailleurs dans la page (rangées, sidebar), on n'y touche pas.
    },

    bindEvents: function (rootEl) {
      var self = this;
      var topRoute = this.stack.length ? this.stack[this.stack.length - 1] : null;

      forEachNode(rootEl.querySelectorAll('[data-tab]'), function (el) {
        el.onclick = function () {
          self.stack = [];
          self.tab = this.getAttribute('data-tab');
          self.render();
        };
      });

      forEachNode(rootEl.querySelectorAll('[data-open-item]'), function (el) {
        el.onclick = function () {
          try { self.openItem(JSON.parse(this.getAttribute('data-open-item'))); } catch (e) {}
        };
      });

      forEachNode(rootEl.querySelectorAll('[data-search-query]'), function (el) {
        el.onclick = function () {
          var q = this.getAttribute('data-search-query');
          self.stack = [];
          self.tab = 'search';
          self.runSearch(q);
        };
      });

      forEachNode(rootEl.querySelectorAll('[data-home-filter]'), function (el) {
        el.onclick = function () { self.homeFilter = this.getAttribute('data-home-filter'); self.heroIndex = 0; self.render(); };
      });
      forEachNode(rootEl.querySelectorAll('[data-hub-id]'), function (el) {
        el.onclick = function () {
          var hid = this.getAttribute('data-hub-id');
          var V4 = root.MonCloudiV4;
          var hub = V4 ? V4.HUBS.filter(function (h) { return h.id === hid; })[0] : null;
          if (!hub) return;
          if (self.activeHubId === hid) { self.activeHubId = null; self.render(); return; }
          if (hub.providerKind) {
            var provs = self.getHomeProviders();
            var match = provs.filter(function (p) {
              return hub.providerKind === 'server' ? (p.kind === 'plex' || p.kind === 'jellyfin') : (p.kind === 'iptv');
            })[0];
            if (match) {
              Store.updateSettings({ homeProvider: match.key });
              self.activeHubId = null;
              self.homeFilter = 'all';
              self.loadHome(true);
            } else {
              self.toast(hub.providerKind === 'server' ? 'Aucun serveur Plex/Jellyfin configuré' : 'Aucun compte IPTV configuré');
            }
            return;
          }
          if (hub.filter) {
            self.homeFilter = hub.filter;
            self.activeHubId = hid;
          } else {
            self.homeFilter = 'all';
            self.activeHubId = hid;
          }
          self.render();
        };
      });
      forEachNode(rootEl.querySelectorAll('[data-mood-id]'), function (el) {
        el.onclick = function () {
          var mid = this.getAttribute('data-mood-id');
          self.activeMoodId = self.activeMoodId === mid ? null : mid;
          self.render();
        };
      });
      forEachNode(rootEl.querySelectorAll('[data-switch-provider]'), function (el) {
        el.onclick = function () {
          Store.updateSettings({ homeProvider: this.getAttribute('data-switch-provider') });
          self.homeFilter = 'all';
          self.activeHubId = null;
          self.activeMoodId = null;
          self.loadHome(true);
        };
      });
      forEachNode(rootEl.querySelectorAll('[data-hero-idx]'), function (el) {
        el.onclick = function () { self.heroIndex = parseInt(this.getAttribute('data-hero-idx'), 10) || 0; self.prefetchActiveHeroMeta(); self.render(); };
      });
      forEachNode(rootEl.querySelectorAll('[data-hero-step]'), function (el) {
        el.onclick = function () { self.heroIndex += parseInt(this.getAttribute('data-hero-step'), 10) || 1; self.prefetchActiveHeroMeta(); self.render(); };
      });

      // Hero actions
      var heroPlay = rootEl.querySelector('[data-hero-play]');
      var heroInfo = rootEl.querySelector('[data-hero-info]');
      var heroFav = rootEl.querySelector('[data-hero-fav]');
      if (heroPlay || heroInfo || heroFav) {
        var filteredRows = (this.homeSections || []).filter(function (r) {
          if (!self.homeFilter || self.homeFilter === 'all') return true;
          if (self.homeFilter === 'live') return r.type === 'live' || r.type === 'tv';
          return r.type === self.homeFilter;
        });
        var heroPool = this.getHeroPool(filteredRows);
        var hIdx = heroPool.length ? (((this.heroIndex % heroPool.length) + heroPool.length) % heroPool.length) : 0;
        var hItem = heroPool[hIdx];
        if (heroPlay && hItem) heroPlay.onclick = function () { self.openItem(hItem); };
        if (heroInfo && hItem) heroInfo.onclick = function () { self.openItem(hItem); };
        if (heroFav && hItem) heroFav.onclick = function () {
          var added = Store.toggleFavorite(hItem);
          self.toast(added ? 'Ajouté à Ma liste' : 'Retiré de Ma liste');
          self.render();
        };
      }

      forEachNode(rootEl.querySelectorAll('[data-see-all]'), function (el) {
        el.onclick = function () {
          var sec = self.homeSections[parseInt(this.getAttribute('data-see-all'), 10)];
          if (!sec) return;
          self.stack.push({ kind: 'category', title: sec.title, addon: sec.addon, catalog: sec.catalog, items: (sec.items || []).slice(), skip: (sec.items || []).length, canLoadMore: !!sec.catalog });
          self.render();
        };
      });

      // Details bindings
      if (topRoute && topRoute.kind === 'details') {
        forEachNode(rootEl.querySelectorAll('[data-details-tab]'), function (el) {
          el.onclick = function () { topRoute.activeTab = this.getAttribute('data-details-tab'); self.render(); };
        });
        forEachNode(rootEl.querySelectorAll('[data-play-prefetched-source]'), function (el) {
          el.onclick = function () {
            var idx = parseInt(this.getAttribute('data-play-prefetched-source'), 10);
            self.playFromDetails(topRoute, 'auto', topRoute.prefetchedFor, null, idx);
          };
        });
        forEachNode(rootEl.querySelectorAll('[data-details-play]'), function (el) {
          el.onclick = function () { self.playFromDetails(topRoute, this.getAttribute('data-details-play')); };
        });
        forEachNode(rootEl.querySelectorAll('[data-season]'), function (el) {
          el.onclick = function () { topRoute.selectedSeason = parseInt(this.getAttribute('data-season'), 10); self.render(); };
        });
        forEachNode(rootEl.querySelectorAll('[data-play-episode]'), function (el) {
          el.onclick = function () { self.playFromDetails(topRoute, 'auto', this.getAttribute('data-play-episode'), this.getAttribute('data-ep-label')); };
        });
        forEachNode(rootEl.querySelectorAll('[data-details-action]'), function (el) {
          el.onclick = function () {
            var a = this.getAttribute('data-details-action');
            if (a === 'fav') {
              var ok = Store.toggleFavorite(topRoute.item);
              self.toast(ok ? 'Ajouté à Ma liste' : 'Retiré de Ma liste');
              self.render();
            } else if (a === 'queue') {
              var q = Store.toggleQueued(topRoute.item);
              self.toast(q ? 'Ajouté à la file d’attente' : 'Retiré de la file d’attente');
              self.render();
            } else if (a === 'status') {
              var cur = Store.getStatus(topRoute.item.apiName, topRoute.item.url);
              var html = '<h2>Statut</h2><div class="row-gap">' +
                Store.WATCH_STATUSES.map(function (st) {
                  return '<button class="focusable pill' + (cur === st.id ? ' active' : '') + '" data-pick-status="' + st.id + '">' + esc(st.label) + '</button>';
                }).join('') +
                '<button class="focusable pill" data-pick-status="">Aucun</button></div>';
              self.openModal(html, function (m) {
                forEachNode(m.querySelectorAll('[data-pick-status]'), function (b) {
                  b.onclick = function () { Store.setStatus(topRoute.item, this.getAttribute('data-pick-status') || null); self.closeModal(); self.render(); };
                });
              });
            } else if (a === 'collections') {
              var cols = Store.library.collections;
              var html2 = '<h2>Collections</h2>' +
                (cols.length ? cols.map(function (c) {
                  return '<button class="focusable stream-item" data-pick-col="' + esc(c.id) + '"><span>' + esc(c.name) + ' (' + c.items.length + ')</span><span>+ / ✓</span></button>';
                }).join('') : '<p class="muted" style="margin-bottom:14px;">Aucune collection créée.</p>') +
                '<div class="row-gap" style="justify-content:flex-end;"><button class="focusable btn-primary btn-sm" id="col-new-btn">+ Nouvelle collection</button><button class="focusable btn-tonal btn-sm" data-modal-close="1">Fermer</button></div>';
              self.openModal(html2, function (m) {
                forEachNode(m.querySelectorAll('[data-pick-col]'), function (b) {
                  b.onclick = function () {
                    var added = Store.toggleInCollection(this.getAttribute('data-pick-col'), topRoute.item);
                    self.toast(added ? 'Ajouté à la collection' : 'Retiré de la collection');
                    self.closeModal();
                  };
                });
                m.querySelector('#col-new-btn').onclick = function () {
                  self.openCreateCollectionModal(function (c) { Store.toggleInCollection(c.id, topRoute.item); self.toast('Ajouté à « ' + c.name + ' »'); });
                };
              });
            }
          };
        });
      }

      // Search bindings
      var searchInput = rootEl.querySelector('#search-input');
      if (searchInput) {
        searchInput.oninput = function () { self.searchQuery = this.value; };
        searchInput.onkeydown = function (ev) { if (ev.keyCode === 13) self.runSearch(this.value); };
      }
      forEachNode(rootEl.querySelectorAll('[data-search-filter]'), function (el) {
        el.onclick = function () { self.searchFilter = this.getAttribute('data-search-filter'); self.render(); };
      });

      // Library / Addons / Settings / Guide tabs & toggles
      forEachNode(rootEl.querySelectorAll('[data-lib-tab]'), function (el) { el.onclick = function () { self.libraryTab = this.getAttribute('data-lib-tab'); self.render(); }; });
      forEachNode(rootEl.querySelectorAll('[data-addons-tab]'), function (el) { el.onclick = function () { self.addonsTab = this.getAttribute('data-addons-tab'); self.render(); }; });
      forEachNode(rootEl.querySelectorAll('[data-settings-page]'), function (el) {
        el.onclick = function () { self.stack.push({ kind: 'settings-sub', page: this.getAttribute('data-settings-page') }); self.render(); };
      });
      forEachNode(rootEl.querySelectorAll('[data-set-key]'), function (el) {
        el.onclick = function () {
          var patch = {};
          patch[this.getAttribute('data-set-key')] = this.getAttribute('data-set-val');
          Store.updateSettings(patch);
          self.render();
        };
      });
      forEachNode(rootEl.querySelectorAll('[data-set-num]'), function (el) {
        el.onclick = function () {
          var patch = {};
          patch[this.getAttribute('data-set-num')] = parseInt(this.getAttribute('data-set-val'), 10);
          Store.updateSettings(patch);
          self.render();
        };
      });
      forEachNode(rootEl.querySelectorAll('[data-set-quality]'), function (el) {
        el.onclick = function () {
          var v = this.getAttribute('data-set-quality');
          Store.updateSettings({ preferredQuality: v ? parseInt(v, 10) : null });
          self.render();
        };
      });
      forEachNode(rootEl.querySelectorAll('[data-toggle-key]'), function (el) {
        el.onclick = function () {
          var k = this.getAttribute('data-toggle-key');
          var patch = {};
          patch[k] = !Store.settings[k];
          Store.updateSettings(patch);
          self.render();
        };
      });
      forEachNode(rootEl.querySelectorAll('[data-toggle-sp]'), function (el) {
        el.onclick = function () {
          var k = this.getAttribute('data-toggle-sp');
          var nextSp = Object.assign({}, Store.settings.sourcePreferences || {});
          nextSp[k] = nextSp[k] === false;
          Store.updateSettings({ sourcePreferences: nextSp });
          self.render();
        };
      });
      forEachNode(rootEl.querySelectorAll('[data-sp-maxsize]'), function (el) {
        el.onclick = function () {
          var nextSp = Object.assign({}, Store.settings.sourcePreferences || {}, { maxFileSizeGb: parseFloat(this.getAttribute('data-sp-maxsize')) || 0 });
          Store.updateSettings({ sourcePreferences: nextSp });
          self.render();
        };
      });

      // Media Servers & Nuvio addon item actions
      forEachNode(rootEl.querySelectorAll('[data-ms-toggle]'), function (el) {
        el.onclick = function () {
          var id = this.getAttribute('data-ms-toggle');
          var list = (Store.settings.mediaServerAccounts || []).map(function (a) { return a.id === id ? Object.assign({}, a, { enabled: a.enabled === false }) : a; });
          Store.updateSettings({ mediaServerAccounts: list });
          self.loadHome(true);
          self.render();
        };
      });
      forEachNode(rootEl.querySelectorAll('[data-ms-del]'), function (el) {
        el.onclick = function () {
          var id = this.getAttribute('data-ms-del');
          Store.updateSettings({ mediaServerAccounts: (Store.settings.mediaServerAccounts || []).filter(function (a) { return a.id !== id; }) });
          self.loadHome(true);
          self.render();
        };
      });
      forEachNode(rootEl.querySelectorAll('[data-nuvio-toggle]'), function (el) {
        el.onclick = function () {
          var idx = parseInt(this.getAttribute('data-nuvio-toggle'), 10);
          var list = (Store.settings.nuvioRepos || []).map(function (r, i) { return i === idx ? Object.assign({}, r, { enabled: r.enabled === false }) : r; });
          Store.updateSettings({ nuvioRepos: list });
          if (root.MonCloudiV4) root.MonCloudiV4.NuvioHub.syncAll(list).then(function () { self.render(); });
          else self.render();
        };
      });
      forEachNode(rootEl.querySelectorAll('[data-nuvio-del]'), function (el) {
        el.onclick = function () {
          var idx = parseInt(this.getAttribute('data-nuvio-del'), 10);
          var list = (Store.settings.nuvioRepos || []).filter(function (_, i) { return i !== idx; });
          Store.updateSettings({ nuvioRepos: list });
          self.render();
        };
      });

      // Stremio & IPTV addon item actions
      forEachNode(rootEl.querySelectorAll('[data-stremio-toggle]'), function (el) {
        el.onclick = function () {
          var idx = parseInt(this.getAttribute('data-stremio-toggle'), 10);
          var list = Store.settings.stremioAddons.map(function (a, i) { return i === idx ? Object.assign({}, a, { enabled: a.enabled === false }) : a; });
          Store.updateSettings({ stremioAddons: list });
          Stremio.Hub.syncFromStore().then(function () { self.loadHome(true); self.render(); });
        };
      });
      forEachNode(rootEl.querySelectorAll('[data-stremio-del]'), function (el) {
        el.onclick = function () {
          var idx = parseInt(this.getAttribute('data-stremio-del'), 10);
          var list = Store.settings.stremioAddons.filter(function (_, i) { return i !== idx; });
          Store.updateSettings({ stremioAddons: list });
          Stremio.Hub.syncFromStore().then(function () { self.loadHome(true); self.render(); });
        };
      });
      forEachNode(rootEl.querySelectorAll('[data-iptv-test]'), function (el) {
        el.onclick = function () {
          var acc = Store.settings.iptvAccounts.filter(function (a) { return a.id === el.getAttribute('data-iptv-test'); })[0];
          if (!acc) return;
          self.toast('Test de ' + acc.name + '…');
          Iptv.IptvHub.testAccount(acc).then(function (m) { self.toast(m); }).catch(function (e) { self.toast('Échec : ' + e.message); });
        };
      });
      forEachNode(rootEl.querySelectorAll('[data-iptv-edit]'), function (el) {
        el.onclick = function () {
          var acc = Store.settings.iptvAccounts.filter(function (a) { return a.id === el.getAttribute('data-iptv-edit'); })[0];
          if (acc) self.openIptvModal(acc);
        };
      });
      forEachNode(rootEl.querySelectorAll('[data-iptv-toggle]'), function (el) {
        el.onclick = function () {
          var id = this.getAttribute('data-iptv-toggle');
          var list = Store.settings.iptvAccounts.map(function (a) { return a.id === id ? Object.assign({}, a, { enabled: a.enabled === false }) : a; });
          Store.updateSettings({ iptvAccounts: list });
          self.loadHome(true);
          self.render();
        };
      });
      forEachNode(rootEl.querySelectorAll('[data-iptv-del]'), function (el) {
        el.onclick = function () {
          var id = this.getAttribute('data-iptv-del');
          Store.updateSettings({ iptvAccounts: Store.settings.iptvAccounts.filter(function (a) { return a.id !== id; }) });
          self.loadHome(true);
          self.render();
        };
      });

      // TV Guide bindings
      forEachNode(rootEl.querySelectorAll('[data-guide-acc]'), function (el) {
        el.onclick = function () {
          var acc = Store.settings.iptvAccounts.filter(function (a) { return a.id === el.getAttribute('data-guide-acc'); })[0];
          if (acc) self.loadGuideFor(acc, false);
        };
      });
      forEachNode(rootEl.querySelectorAll('[data-guide-group]'), function (el) {
        el.onclick = function () { self.guideState.group = this.getAttribute('data-guide-group'); self.guideState.onlyFavs = false; self.render(); };
      });
      forEachNode(rootEl.querySelectorAll('[data-guide-favs]'), function (el) {
        el.onclick = function () { self.guideState.onlyFavs = !self.guideState.onlyFavs; self.guideState.group = ''; self.render(); };
      });
      forEachNode(rootEl.querySelectorAll('[data-play-channel]'), function (el) {
        el.onclick = function () {
          var filtered = (self.guideState.channels || []).filter(function (c) {
            if (self.guideState.onlyFavs) return Store.isChannelFavorite(c.url);
            if (self.guideState.group && c.group !== self.guideState.group) return false;
            return true;
          }).slice(0, 80);
          var idx = parseInt(this.getAttribute('data-play-channel'), 10) || 0;
          var ch = filtered[idx];
          if (!ch) return;
          var srcs = [{ name: ch.name, url: ch.url }];
          if (ch.fallbackUrl) srcs.push({ name: ch.name + ' (TS)', url: ch.fallbackUrl });
          root.MonCloudiPlayer.open({
            title: ch.name,
            subtitle: ch.group || 'Direct',
            isLive: true,
            sources: srcs,
            channels: filtered,
            channelIndex: idx
          });
        };
      });

      // Generic action buttons
      forEachNode(rootEl.querySelectorAll('[data-action]'), function (el) {
        el.onclick = function () {
          var act = this.getAttribute('data-action');
          if (act === 'back') self.handleBack();
          else if (act === 'open-profiles') self.openProfilesGate(true);
          else if (act === 'open-tvguide') self.openGuide();
          else if (act === 'open-stats') { self.stack.push({ kind: 'stats' }); self.render(); }
          else if (act === 'enter-cinema') { self.cinemaMode = true; self.render(); }
          else if (act === 'exit-cinema') { self.cinemaMode = false; self.render(); }
          else if (act === 'pick-provider') self.openProviderPickerModal();
          else if (act === 'refresh-home') self.loadHome(true);
          else if (act === 'run-search') self.runSearch();
          else if (act === 'clear-search-history') { Store.clearSearchHistory(); self.render(); }
          else if (act === 'go-addons-stremio') { self.stack = []; self.tab = 'addons'; self.addonsTab = 'stremio'; self.render(); self.openStremioQrModal(); }
          else if (act === 'stremio-qr-login') self.openStremioQrModal();
          else if (act === 'stremio-email-login') self.openStremioEmailModal();
          else if (act === 'stremio-sync-now') {
            if (!Store.settings.stremioAccount) return;
            self.toast('Synchronisation du compte Stremio…');
            Stremio.AccountClient.syncAccount(Store.settings.stremioAccount).then(function (r) {
              self.toast('Compte Stremio synchronisé : ' + r.totalRemote + ' addon(s)');
              self.loadHome(true);
              self.render();
            }).catch(function (e) { self.toast('Erreur : ' + e.message); });
          } else if (act === 'stremio-logout') {
            self.openModal(
              '<h2>Déconnecter le compte Stremio</h2><p class="muted" style="margin-bottom:18px;">Voulez-vous conserver ou supprimer les addons synchronisés de ce compte ?</p>' +
              '<div class="row-gap" style="justify-content:flex-end;">' +
                '<button class="focusable btn-tonal btn-sm" data-modal-close="1">Annuler</button>' +
                '<button class="focusable btn-primary btn-sm" id="lo-keep">Déconnecter (garder addons)</button>' +
                '<button class="focusable btn-danger btn-sm" id="lo-del">Déconnecter + supprimer</button>' +
              '</div>',
              function (m) {
                m.querySelector('#lo-keep').onclick = function () { Stremio.AccountClient.logout(false).then(function () { self.closeModal(); self.toast('Compte Stremio déconnecté'); self.render(); }); };
                m.querySelector('#lo-del').onclick = function () { Stremio.AccountClient.logout(true).then(function () { self.closeModal(); self.toast('Compte déconnecté et addons retirés'); self.loadHome(true); self.render(); }); };
              }
            );
          } else if (act === 'add-stremio-manual') self.openManualStremioModal();
          else if (act === 'add-iptv') self.openIptvModal(null);
          else if (act === 'add-plex-qr') self.openPlexQrModal();
          else if (act === 'add-jellyfin') self.openJellyfinModal();
          else if (act === 'add-nuvio-repo') self.openNuvioRepoModal();
          else if (act === 'open-pc-bridge') self.openPcBridgeModal();
          else if (act === 'reset-home-filters') { self.activeHubId = null; self.activeMoodId = null; self.homeFilter = 'all'; self.render(); }
          else if (act === 'surprise-me') {
            var pool = [];
            (self.homeSections || []).forEach(function (s) {
              (s.items || []).forEach(function (it) { if (it.type !== 'live') pool.push(it); });
            });
            if (pool.length) self.openItem(pool[Math.floor(Math.random() * pool.length)]);
            else self.toast('Aucun titre dans le catalogue actuel');
          }
          else if (act === 'sync-all-addons') {
            self.toast('Synchronisation de tous vos addons…');
            var p = (Store.settings.stremioAccount && Store.settings.stremioAccount.authKey)
              ? Stremio.AccountClient.syncAccount(Store.settings.stremioAccount)
              : Stremio.Hub.syncFromStore();
            var nvP = root.MonCloudiV4 ? root.MonCloudiV4.NuvioHub.syncAll(Store.settings.nuvioRepos || []) : Promise.resolve();
            var brP = root.MonCloudiV4 ? root.MonCloudiV4.CompanionBridge.loadProviders() : Promise.resolve();
            Promise.all([p, nvP, brP]).then(function () {
              Iptv.IptvHub.clearCache();
              self.loadHome(true);
              self.loadTonightTv();
              self.toast('Tous vos addons sont synchronisés !');
              self.render();
            }).catch(function (e) { self.toast('Erreur : ' + e.message); });
          } else if (act === 'reload-guide') {
            var acc2 = Store.settings.iptvAccounts.filter(function (a) { return a.id === self.guideState.accountId; })[0];
            if (acc2) { Iptv.IptvHub.clearCache(); self.loadGuideFor(acc2, true); }
          } else if (act === 'new-collection') {
            self.openCreateCollectionModal(function () { self.render(); });
          } else if (act === 'category-more' && topRoute && topRoute.kind === 'category' && topRoute.catalog) {
            topRoute.loadingMore = true;
            self.render();
            Stremio.Hub.fetchCatalog(topRoute.addon, topRoute.catalog, { skip: topRoute.skip }).then(function (more) {
              topRoute.items = topRoute.items.concat(more);
              topRoute.skip += more.length;
              topRoute.canLoadMore = more.length > 0;
              topRoute.loadingMore = false;
              self.render();
            }).catch(function () { topRoute.loadingMore = false; topRoute.canLoadMore = false; self.render(); });
          } else if (act === 'check-updates') {
            self.toast('Vérification sur GitHub…');
            root.MonCloudiCore.checkGitHubUpdate().then(function (u) {
              self.toast(u.hasUpdate ? ('Nouvelle version v' + u.latestVersion + ' disponible sur GitHub !') : ('MonCloudi v' + Store.APP_VERSION + ' est déjà à jour !'));
            }).catch(function () { self.toast('Impossible de joindre GitHub.'); });
          } else if (act === 'export-backup') {
            self.openModal('<h2>Sauvegarde JSON</h2><textarea class="tv-input" style="width:100%;height:260px;font-size:12px;">' + esc(Store.exportBackupJson()) + '</textarea><div style="text-align:right;margin-top:12px;"><button class="focusable btn-primary btn-sm" data-modal-close="1">Fermer</button></div>');
          } else if (act === 'import-backup') {
            self.openModal('<h2>Restaurer une sauvegarde JSON</h2><textarea id="bk-in" class="tv-input focusable" style="width:100%;height:220px;font-size:12px;" placeholder="Collez votre sauvegarde JSON…"></textarea><div class="row-gap" style="justify-content:flex-end;margin-top:12px;"><button class="focusable btn-tonal btn-sm" data-modal-close="1">Annuler</button><button id="bk-go" class="focusable btn-primary btn-sm">Restaurer</button></div>', function (m) {
              m.querySelector('#bk-go').onclick = function () {
                try { Store.importBackupJson(m.querySelector('#bk-in').value); self.closeModal(); self.toast('Sauvegarde restaurée !'); self.bootstrapData(); }
                catch (e) { self.toast('Erreur : ' + e.message); }
              };
            });
          } else if (act === 'edit-pin') {
            self.openModal('<h2>Code PIN parental</h2><input id="p-new" class="tv-input focusable" type="password" maxlength="6" style="width:100%;margin-bottom:14px;" placeholder="4 chiffres (laisser vide pour désactiver)" value="' + esc(Store.settings.parentalPin || '') + '"/><div class="row-gap" style="justify-content:flex-end;"><button class="focusable btn-tonal btn-sm" data-modal-close="1">Annuler</button><button id="p-save" class="focusable btn-primary btn-sm">Enregistrer</button></div>', function (m) {
              m.querySelector('#p-save').onclick = function () {
                var v = m.querySelector('#p-new').value.replace(/\D/g, '').slice(0, 6);
                Store.updateSettings({ parentalPin: v || null });
                self.closeModal();
                self.toast(v ? 'Code parental enregistré' : 'Code parental désactivé');
                self.render();
              };
            });
          } else if (act === 'edit-tmdb') {
            self.openModal('<h2>Clé API TMDB (optionnelle)</h2><input id="t-new" class="tv-input focusable" style="width:100%;margin-bottom:14px;" placeholder="Clé API v3 TMDB" value="' + esc(Store.settings.tmdbApiKey || '') + '"/><div class="row-gap" style="justify-content:flex-end;"><button class="focusable btn-tonal btn-sm" data-modal-close="1">Annuler</button><button id="t-save" class="focusable btn-primary btn-sm">Enregistrer</button></div>', function (m) {
              m.querySelector('#t-save').onclick = function () {
                Store.updateSettings({ tmdbApiKey: m.querySelector('#t-new').value.trim() });
                Stremio.Hub.metaCache = {};
                self.closeModal();
                self.toast('Clé TMDB enregistrée');
                self.render();
              };
            });
          }
        };
      });
    },

    openCreateCollectionModal: function (onCreated) {
      var self = this;
      this.openModal('<h2>Nouvelle collection</h2><input id="col-name" class="tv-input focusable" style="width:100%;margin-bottom:14px;" placeholder="Nom de la collection"/><div class="row-gap" style="justify-content:flex-end;"><button class="focusable btn-tonal btn-sm" data-modal-close="1">Annuler</button><button id="col-ok" class="focusable btn-primary btn-sm">Créer</button></div>', function (m) {
        m.querySelector('#col-ok').onclick = function () {
          var c = Store.createCollection(m.querySelector('#col-name').value);
          if (c) { self.closeModal(); if (onCreated) onCreated(c); }
        };
      });
    }
  };

  root.MonCloudiApp = App;
  if (typeof document !== 'undefined') {
    document.addEventListener('DOMContentLoaded', function () { App.init(); });
  }
})(typeof window !== 'undefined' ? window : globalThis);
