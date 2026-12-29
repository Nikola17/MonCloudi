/* MonCloudi Windows Rust — Main Desktop Application Controller */
(function (root) {
  'use strict';

  var Api = root.MonCloudiApi;
  var Store = Api.Store;
  var UI = root.MonCloudiUI;
  var Avatars = root.MonCloudiAvatars;
  var esc = UI.esc;

  var App = {
    tab: 'home',
    stack: [],
    homeFilter: 'all',
    homeSections: [],
    homeLoading: false,
    homeLoadedFor: null,
    heroIndex: 0,
    heroMetaMap: {},
    cinemaMode: false,
    heroTimer: null,
    stremioProviderName: 'Compte Stremio',
    stremioCatalogCount: 0,
    cs3Status: null,
    cs3Providers: [],
    searchQuery: '',
    searchFilter: 'all',
    searchResults: [],
    searching: false,
    libraryTab: 'favorites',
    addonsTab: 'all',
    guideState: { accountId: null, channels: [], epg: {}, group: '', loading: false },
    qrPollTimer: null,
    plexPollTimer: null,

    init: async function () {
      await Store.init();
      this.bindGlobalShortcuts();
      if (Store.settings.askProfileAtStartup && (Store.settings.profiles || []).length >= 2) {
        this.openProfilesGate(false);
      }
      this.render();
      this.startHeroTimer();
      await this.bootstrapData();
    },

    bindGlobalShortcuts: function () {
      var self = this;
      document.addEventListener('keydown', function (ev) {
        var tag = document.activeElement ? document.activeElement.tagName : '';
        var isInput = tag === 'INPUT' || tag === 'TEXTAREA';

        if (root.MonCloudiPlayer && root.MonCloudiPlayer.active) {
          var P = root.MonCloudiPlayer;
          if (ev.key === 'Escape') {
            ev.preventDefault();
            if (P.panel) { P.panel = null; P.renderAll(); }
            else if (P.pip) P.togglePip();
            else if (P.fullscreen) P.toggleFullscreen();
            else P.close();
            return;
          }
          if (ev.key === 'F11' || (!isInput && (ev.key === 'f' || ev.key === 'F'))) {
            ev.preventDefault(); P.toggleFullscreen(); return;
          }
          if (ev.ctrlKey && (ev.key === 'p' || ev.key === 'P')) {
            ev.preventDefault(); P.togglePip(); return;
          }
          if (!isInput && ev.code === 'Space') { ev.preventDefault(); P.togglePlayPause(); return; }
          if (!isInput && (ev.key === 'm' || ev.key === 'M')) { ev.preventDefault(); P.toggleMute(); return; }
          if (!isInput && (ev.key === 'a' || ev.key === 'A')) { ev.preventDefault(); P.cycleAspect(); return; }
          if (!isInput && (ev.key === 'z' || ev.key === 'Z')) { ev.preventDefault(); P.setSubDelay(P.subDelay - 0.1); self.toast('Décalage sous-titres : ' + (P.subDelay >= 0 ? '+' : '') + P.subDelay.toFixed(1) + ' s'); return; }
          if (!isInput && (ev.key === 'x' || ev.key === 'X')) { ev.preventDefault(); P.setSubDelay(P.subDelay + 0.1); self.toast('Décalage sous-titres : ' + (P.subDelay >= 0 ? '+' : '') + P.subDelay.toFixed(1) + ' s'); return; }
          if (!isInput && (ev.key === 'n' || ev.key === 'N')) {
            if (P.session && P.session.onNextEpisode) { ev.preventDefault(); P.session.onNextEpisode(); return; }
          }
          if (!isInput && ev.key === 'ArrowLeft') {
            ev.preventDefault();
            P.seekBy(ev.ctrlKey ? -300 : (ev.shiftKey ? -60 : -10));
            return;
          }
          if (!isInput && ev.key === 'ArrowRight') {
            ev.preventDefault();
            P.seekBy(ev.ctrlKey ? 300 : (ev.shiftKey ? 60 : 10));
            return;
          }
          if (!isInput && ev.key === 'ArrowUp') { ev.preventDefault(); P.setVolume(P.volume + 5); return; }
          if (!isInput && ev.key === 'ArrowDown') { ev.preventDefault(); P.setVolume(P.volume - 5); return; }
          return;
        }

        if (ev.key === 'Escape' || (ev.altKey && ev.key === 'ArrowLeft')) {
          ev.preventDefault();
          self.handleBack();
        }
      });

      window.addEventListener('mouseup', function (ev) {
        if (ev.button === 3 && !(root.MonCloudiPlayer && root.MonCloudiPlayer.active)) {
          self.handleBack();
        }
      });
    },

    bootstrapData: async function () {
      try {
        if (Store.settings.stremioAccount && Store.settings.stremioAccount.authKey) {
          var syncRes = await Api.invoke('stremio_sync_account', { account: Store.settings.stremioAccount });
          if (syncRes && syncRes.settings) Store.settings = syncRes.settings;
        }
      } catch (e) {}
      try {
        var st = await Api.invoke('stremio_sync_from_store');
        this.stremioProviderName = (st && st.providerName) || 'Compte Stremio';
        this.stremioCatalogCount = (st && st.catalogCount) || 0;
      } catch (e) {}
      try {
        this.cs3Status = await Api.invoke('cs3_status');
      } catch (e) {}
      await this.loadHome(true);
    },

    startHeroTimer: function () {
      var self = this;
      if (this.heroTimer) clearInterval(this.heroTimer);
      this.heroTimer = setInterval(function () {
        if (self.tab === 'home' && self.stack.length === 0 && !root.MonCloudiPlayer.active && document.getElementById('modal-root').classList.contains('hidden')) {
          self.heroIndex++;
          self.refreshHero();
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

    enrichHeroItem: function (item) {
      var self = this;
      if (!item || !item.url || !item.id || item.mediaKind || this.heroMetaMap[item.url]) return;
      this.heroMetaMap[item.url] = { _loading: true };
      Api.invoke('stremio_fetch_meta', { addonKey: item.addonKey || '', mediaType: item.type || 'movie', id: item.id }).then(function (meta) {
        if (meta && typeof meta === 'object') {
          self.heroMetaMap[item.url] = meta;
          if (self.tab === 'home' && self.stack.length === 0 && !root.MonCloudiPlayer.active) {
            self.refreshHero();
          }
        }
      }).catch(function () {});
    },

    getHomeProviders: function () {
      var list = [];
      if (this.stremioCatalogCount > 0 || (Store.settings.stremioAddons || []).some(function (a) { return a.enabled !== false; })) {
        list.push({ key: 'stremio:account', kind: 'stremio', name: this.stremioProviderName || 'Compte Stremio' });
      }
      (Store.settings.mediaServerAccounts || []).filter(function (a) { return a.enabled !== false && a.accessToken; }).forEach(function (ms) {
        var k = ms.kind === 'JELLYFIN' ? 'jellyfin' : 'plex';
        list.push({ key: k + ':' + ms.id, kind: k, name: (k === 'plex' ? 'Plex · ' : 'Jellyfin · ') + ms.name, account: ms });
      });
      (Store.settings.iptvAccounts || []).filter(function (a) { return a.enabled !== false; }).forEach(function (ip) {
        list.push({ key: 'iptv:' + ip.id, kind: 'iptv', name: ip.name, account: ip });
      });
      (this.cs3Providers || []).forEach(function (bp) {
        if (bp && bp.name) list.push({ key: 'cs3:' + bp.name, kind: 'cs3', name: bp.name + ' · CloudStream', cs3Name: bp.name });
      });
      return list;
    },

    getSelectedProvider: function (providers) {
      var chosen = Store.settings.homeProvider;
      for (var i = 0; i < providers.length; i++) {
        if (providers[i].key === chosen || providers[i].name === chosen) return providers[i];
      }
      if (chosen && (String(chosen).indexOf('stremio') === 0 || String(chosen).indexOf('Compte Stremio') === 0 || chosen === 'Stremio')) {
        var st = providers.find(function (p) { return p.kind === 'stremio'; });
        if (st) return st;
      }
      return providers[0] || null;
    },

    loadHome: async function (force) {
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
      this.render();

      try {
        if (selected.kind === 'stremio') {
          this.homeSections = await Api.invoke('stremio_load_home');
        } else if (selected.kind === 'plex' || selected.kind === 'jellyfin') {
          this.homeSections = await Api.invoke('media_server_load_home', { account: selected.account });
        } else if (selected.kind === 'cs3') {
          var rows = await Api.invoke('cs3_home', { provider: selected.cs3Name });
          this.homeSections = (Array.isArray(rows) ? rows : []).map(function (r) {
            return {
              title: r.name || selected.cs3Name,
              type: 'all',
              items: (r.items || []).map(function (it) {
                return Object.assign({}, it, { apiName: selected.cs3Name, cs3Provider: selected.cs3Name });
              })
            };
          });
        } else if (selected.kind === 'iptv') {
          var bundle = await Api.invoke('iptv_load_account', { account: selected.account, force: !!force });
          var secs = [];
          if (bundle.movies && bundle.movies.length) secs.push({ title: 'Films · ' + selected.name, type: 'movie', items: bundle.movies.slice(0, 40) });
          if (bundle.series && bundle.series.length) secs.push({ title: 'Séries · ' + selected.name, type: 'series', items: bundle.series.slice(0, 40) });
          if (bundle.channels && bundle.channels.length) secs.push({ title: 'TV en direct · ' + selected.name, type: 'live', items: bundle.channels.slice(0, 40) });
          this.homeSections = secs;
        }
      } catch (e) {
        this.toast('Erreur chargement : ' + e);
      } finally {
        this.homeLoading = false;
        this.render();
      }
    },

    openItem: async function (item, autoPlayNow) {
      var self = this;
      if (item.type === 'live') {
        var liveSrcs = [{ name: item.name, url: item.url }];
        if (item.fallbackUrl) liveSrcs.push({ name: item.name + ' (TS)', url: item.fallbackUrl });
        root.MonCloudiPlayer.open({ title: item.name, subtitle: item.group || item.apiName || 'Direct', isLive: true, sources: liveSrcs });
        return;
      }

      var route = { kind: 'details', item: item, meta: null, loading: true, selectedSeason: null, activeTab: null, prefetchedSources: [], prefetchedSubs: [], prefetchedSkips: [], prefetching: false };
      this.stack.push(route);
      this.render();

      var meta = null;
      try {
        if (item.cs3Provider) {
          var d = await Api.invoke('cs3_details', { provider: item.cs3Provider, url: item.url });
          if (d) {
            meta = {
              name: d.name || item.name,
              poster: d.posterUrl || item.posterUrl,
              background: d.backgroundPosterUrl || d.posterUrl || item.backdropUrl,
              description: d.plot || '',
              year: d.year,
              imdbRating: d.score,
              genres: d.tags || [],
              directData: d.data,
              videos: (d.episodes || []).map(function (ep) {
                return { id: ep.data, directStreamUrl: ep.data, season: ep.season || 1, episode: ep.episode || 1, title: ep.name, thumbnail: ep.posterUrl, overview: ep.description };
              })
            };
          }
        } else if (item.url && item.url.indexOf('iptv://') === 0) {
          var acc = (Store.settings.iptvAccounts || []).find(function (a) { return a.id === item.accountId; });
          if (item.type === 'series' && acc && item.seriesId) {
            var sd = await Api.invoke('iptv_load_series_episodes', { account: acc, seriesId: item.seriesId });
            meta = { name: (sd.info && sd.info.name) || item.name, description: (sd.info && sd.info.plot) || item.description || '', poster: (sd.info && sd.info.cover) || item.posterUrl, background: item.backdropUrl || item.posterUrl, videos: sd.videos || [] };
          }
        } else if (item.id && !item.mediaKind) {
          meta = await Api.invoke('stremio_fetch_meta', { addonKey: item.addonKey || '', mediaType: item.type || 'movie', id: item.id });
        }
      } catch (e) {}

      route.meta = meta || { name: item.name, id: item.id, poster: item.posterUrl, background: item.backdropUrl, description: item.description || '', genres: item.genres || [] };
      if (!route.meta.name) route.meta.name = item.name;
      if (!route.meta.id && item.id) route.meta.id = item.id;
      route.loading = false;
      this.render();

      Api.invoke('enrich_meta', { meta: route.meta, mediaType: item.type || 'movie' }).then(function (enriched) {
        if (enriched && typeof enriched === 'object') {
          route.meta = Object.assign({}, route.meta, enriched);
          if (self.stack[self.stack.length - 1] === route) self.render();
        }
      }).catch(function () {});

      if (autoPlayNow) {
        this.playFromDetails(route, 'auto');
      } else if ((Store.settings.sourcePreferences || {}).prefetchOnDetailsOpen !== false) {
        this.prefetchRouteSources(route);
      }
    },

    findResumeEpisodeIndex: function (item, videos) {
      if (!Array.isArray(videos) || !videos.length) return 0;
      for (var i = 0; i < videos.length; i++) {
        var epData = videos[i].directStreamUrl || videos[i].id;
        var prog = Store.getProgress(item.apiName, epData);
        if (prog && prog.fraction > 0.02 && prog.fraction < 0.9) return i;
      }
      for (var j = 0; j < videos.length; j++) {
        var d2 = videos[j].directStreamUrl || videos[j].id;
        if (!Store.isWatched(item.apiName, d2)) return j;
      }
      return 0;
    },

    prefetchRouteSources: async function (route) {
      var item = route.item;
      var meta = route.meta || {};
      var videos = (meta.videos && meta.videos.length) ? meta.videos : [];
      var targetEp = videos.length ? videos[this.findResumeEpisodeIndex(item, videos)] : null;
      var targetId = targetEp ? (targetEp.directStreamUrl || targetEp.id) : (meta.directData || item.directStreamUrl || item.id);
      route.prefetching = true;
      route.prefetchedFor = targetId;
      try {
        var bundle = await this.resolveSources(item, meta, targetId);
        route.prefetchedSources = bundle.streams || [];
        route.prefetchedSubs = bundle.subtitles || [];
        route.prefetchedSkips = bundle.skipSegments || [];
      } catch (e) {}
      route.prefetching = false;
      if (this.stack[this.stack.length - 1] === route) this.render();
    },

    resolveSources: async function (item, meta, targetId) {
      if (item.cs3Provider) {
        var links = await Api.invoke('cs3_streams', { provider: item.cs3Provider, data: targetId || item.url });
        var arr = Array.isArray(links) ? links : [];
        return {
          streams: arr.map(function (l) {
            return { addonName: item.cs3Provider, name: l.name || item.cs3Provider, label: l.name || item.cs3Provider, url: l.url, quality: l.quality || 0, headers: l.headers || {}, badges: l.quality ? [{ label: l.quality + 'p', cls: l.quality >= 2160 ? 'badge-4k' : 'badge-hd' }] : [] };
          }),
          subtitles: []
        };
      }
      if (item.mediaKind === 'PLEX' || item.mediaKind === 'JELLYFIN') {
        var acc = (Store.settings.mediaServerAccounts || []).find(function (a) { return a.id === item.accountId; });
        if (acc) return await Api.invoke('media_server_load_streams', { account: acc, itemId: targetId || item.id });
      }
      if (item.url && item.url.indexOf('iptv://') === 0) {
        var u = targetId && /^https?:/i.test(targetId) ? targetId : item.directStreamUrl;
        return { streams: u ? [{ addonName: item.apiName, name: item.name, label: item.apiName + ' · ' + item.name, url: u, quality: 1080 }] : [], subtitles: [] };
      }
      return await Api.invoke('stremio_fetch_streams', { mediaType: item.type || 'movie', id: targetId || item.id });
    },

    playFromDetails: async function (route, mode, epData, epLabel, forcedIdx) {
      var self = this;
      var item = route.item;
      var meta = route.meta || {};
      var targetData = epData || (meta.directData || item.directStreamUrl || item.id);
      var nextFn = null;
      var pickEpFn = null;
      var episodes = (meta.videos && meta.videos.length) ? meta.videos : [];
      var curSeason = null;
      var curEpisode = null;

      if (episodes.length) {
        var epIdx = epData
          ? episodes.findIndex(function (v) { return v.id === epData || v.directStreamUrl === epData; })
          : this.findResumeEpisodeIndex(item, episodes);
        if (epIdx < 0) epIdx = 0;
        var ep = episodes[epIdx];
        targetData = ep.directStreamUrl || ep.id;
        curSeason = ep.season || 1;
        curEpisode = ep.episode || ep.number || (epIdx + 1);
        if (!epLabel) epLabel = 'S' + curSeason + 'E' + curEpisode + (ep.title || ep.name ? (' · ' + (ep.title || ep.name)) : '');
        if (epIdx + 1 < episodes.length) {
          var nxt = episodes[epIdx + 1];
          nextFn = function () {
            self.playFromDetails(route, 'auto', nxt.directStreamUrl || nxt.id, 'S' + (nxt.season || 1) + 'E' + (nxt.episode || nxt.number || (epIdx + 2)));
          };
        }
        pickEpFn = function (idx) {
          var target = episodes[idx];
          if (!target) return;
          self.playFromDetails(route, 'auto', target.directStreamUrl || target.id, 'S' + (target.season || 1) + 'E' + (target.episode || target.number || (idx + 1)));
        };
      }

      var bundle = (route.prefetchedFor === targetData && route.prefetchedSources.length)
        ? { streams: route.prefetchedSources, subtitles: route.prefetchedSubs, skipSegments: route.prefetchedSkips }
        : await this.resolveSources(item, meta, targetData);

      var streams = bundle.streams || [];
      if (!streams.length) {
        this.toast('Aucune source trouvée dans vos addons.');
        return;
      }
      var imdbId = (meta.imdb_id || meta.id || item.id || '');
      if (String(imdbId).indexOf('tt') !== 0) imdbId = null;
      var makeSession = function (idx) {
        return {
          title: meta.name || item.name,
          subtitle: epLabel || item.apiName,
          item: item,
          episodeData: targetData,
          episodes: episodes,
          season: curSeason,
          episode: curEpisode,
          imdbId: imdbId,
          isLive: false,
          sources: streams,
          initialSourceIndex: idx,
          subtitles: bundle.subtitles || [],
          skipSegments: bundle.skipSegments || [],
          onNextEpisode: nextFn,
          onPickEpisode: pickEpFn
        };
      };

      if (typeof forcedIdx === 'number' && streams[forcedIdx] && streams[forcedIdx].url) {
        root.MonCloudiPlayer.open(makeSession(forcedIdx));
        return;
      }
      var playableIdx = streams.findIndex(function (s) { return !!s.url; });
      if (mode === 'pick' || Store.settings.autoPlayBestSource === false || playableIdx < 0) {
        this.openSourcesModal(meta.name || item.name, epLabel, streams, makeSession);
      } else {
        root.MonCloudiPlayer.open(makeSession(playableIdx));
      }
    },

    openSourcesModal: function (title, sub, streams, makeSession) {
      var self = this;
      var html = '<h2>Sources — ' + esc(title) + '</h2>' + (sub ? '<p class="muted" style="margin-bottom:12px;">' + esc(sub) + '</p>' : '') +
        streams.map(function (st, idx) {
          var badgesHtml = (st.badges || []).map(function (b) { return '<span class="tag-pill ' + b.cls + '">' + esc(b.label) + '</span>'; }).join('');
          return '<button class="stream-item" data-pick-stream="' + idx + '"><div style="flex:1;min-width:0;padding-right:10px;"><div style="font-weight:600;">' + esc(st.addonName || st.name) + badgesHtml + '</div><div class="muted" style="font-size:12.5px;">' + esc(st.description || st.label) + '</div></div><span>▶</span></button>';
        }).join('') +
        '<div style="text-align:right;margin-top:12px;"><button class="btn-tonal btn-sm" data-modal-close="1">Fermer</button></div>';
      this.openModal(html, function (m) {
        m.querySelectorAll('[data-pick-stream]').forEach(function (b) {
          b.onclick = function () {
            var idx = parseInt(this.getAttribute('data-pick-stream'), 10) || 0;
            self.closeModal();
            root.MonCloudiPlayer.open(makeSession(idx));
          };
        });
      });
    },

    openCollectionsModal: function (item) {
      var self = this;
      var renderInner = function () {
        var cols = Store.library.collections || [];
        var listHtml = cols.length
          ? cols.map(function (c) {
              var inside = Store.isInCollection(c.id, item);
              return '<button class="stream-item" style="' + (inside ? 'border-color:var(--primary);background:var(--primary-soft);' : '') + '" data-toggle-col="' + esc(c.id) + '">' +
                '<span style="font-weight:600;">' + esc(c.name) + ' (' + (c.items || []).length + ')</span><span>' + (inside ? '✓ Dans la collection' : '+ Ajouter') + '</span></button>';
            }).join('')
          : '<p class="muted" style="margin-bottom:12px;">Aucune collection créée.</p>';
        return '<h2>Collections — ' + esc(item.name) + '</h2>' + listHtml +
          '<div style="display:flex;gap:8px;margin-top:14px;"><input id="quick-col-name" class="tv-input" style="padding:8px 12px;font-size:14px;" placeholder="Nouvelle collection…"/><button class="btn-primary btn-sm" id="quick-col-add">Créer</button></div>' +
          '<div style="text-align:right;margin-top:14px;"><button class="btn-tonal btn-sm" data-modal-close="1">Fermer</button></div>';
      };
      var mount = function (m) {
        m.querySelectorAll('[data-toggle-col]').forEach(function (b) {
          b.onclick = function () {
            var ok = Store.toggleInCollection(this.getAttribute('data-toggle-col'), item);
            self.toast(ok ? 'Ajouté à la collection' : 'Retiré de la collection');
            self.openModal(renderInner(), mount);
          };
        });
        var addBtn = m.querySelector('#quick-col-add');
        if (addBtn) {
          addBtn.onclick = function () {
            var name = m.querySelector('#quick-col-name').value.trim();
            if (!name) return;
            var col = Store.createCollection(name);
            Store.toggleInCollection(col.id, item);
            self.toast('Collection « ' + col.name + ' » créée');
            self.openModal(renderInner(), mount);
          };
        }
      };
      this.openModal(renderInner(), mount);
    },

    runSearch: async function (q) {
      var query = (q != null ? String(q) : this.searchQuery).trim();
      this.searchQuery = query;
      if (!query) { this.searchResults = []; this.render(); return; }
      Store.addSearchHistory(query);
      this.searching = true;
      this.render();

      var allResults = [];
      var tasks = [];
      tasks.push(Api.invoke('stremio_search', { query: query }).then(function (r) { if (Array.isArray(r)) allResults = allResults.concat(r); }).catch(function () {}));

      // Search IPTV accounts (channels, movies, series)
      var ql = query.toLowerCase();
      (Store.settings.iptvAccounts || []).filter(function (a) { return a.enabled !== false; }).forEach(function (acc) {
        tasks.push(Api.invoke('iptv_load_account', { account: acc, force: false }).then(function (b) {
          if (!b) return;
          [].concat(b.movies || [], b.series || [], b.channels || []).forEach(function (it) {
            if (it && it.name && it.name.toLowerCase().indexOf(ql) >= 0) allResults.push(it);
          });
        }).catch(function () {}));
      });

      // Search active .cs3 providers if worker is running
      if (this.cs3Providers && this.cs3Providers.length) {
        this.cs3Providers.forEach(function (bp) {
          tasks.push(Api.invoke('cs3_search', { provider: bp.name, query: query }).then(function (arr) {
            if (Array.isArray(arr)) {
              arr.forEach(function (it) {
                allResults.push(Object.assign({}, it, { apiName: bp.name, cs3Provider: bp.name }));
              });
            }
          }).catch(function () {}));
        });
      }

      await Promise.all(tasks);
      this.searchResults = allResults.slice(0, 120);
      this.searching = false;
      this.render();
    },

    openGuide: async function () {
      this.stack.push({ kind: 'tvguide' });
      var accounts = (Store.settings.iptvAccounts || []).filter(function (a) { return a.enabled !== false; });
      if (!accounts.length) { this.render(); return; }
      var acc = accounts[0];
      this.guideState = { accountId: acc.id, channels: [], epg: {}, group: '', loading: true };
      this.render();
      try {
        var bundle = await Api.invoke('iptv_load_account', { account: acc, force: false });
        this.guideState.channels = bundle.channels || [];
        this.guideState.loading = false;
        this.render();
        if (bundle.epgUrl) {
          this.guideState.epg = await Api.invoke('iptv_load_epg', { accountId: acc.id, epgUrl: bundle.epgUrl, force: false });
          this.render();
        }
      } catch (e) {
        this.guideState.loading = false;
        this.render();
      }
    },

    openProviderPickerModal: function () {
      var self = this;
      var providers = this.getHomeProviders();
      var selected = this.getSelectedProvider(providers);
      var html = '<h2>Fournisseur</h2>' +
        providers.map(function (pr) {
          var isSel = selected && pr.key === selected.key;
          var cls = pr.kind === 'iptv' ? 'tag-iptv' : (pr.kind === 'plex' ? 'tag-plex' : (pr.kind === 'jellyfin' ? 'tag-jf' : (pr.kind === 'cs3' ? 'tag-bridge' : 'tag-stremio')));
          var lbl = pr.kind === 'iptv' ? 'IPTV' : (pr.kind === 'plex' ? 'Plex' : (pr.kind === 'jellyfin' ? 'Jellyfin' : (pr.kind === 'cs3' ? 'CloudStream' : 'Stremio')));
          return '<button class="stream-item" style="' + (isSel ? 'border-color:var(--primary);background:var(--primary-soft);' : '') + '" data-pick-prov="' + esc(pr.key) + '"><span style="font-weight:' + (isSel ? '700' : '500') + ';">' + esc(pr.name) + '</span><span class="tag-pill ' + cls + '">' + lbl + '</span></button>';
        }).join('') +
        '<div style="text-align:right;margin-top:12px;"><button class="btn-tonal btn-sm" data-modal-close="1">Fermer</button></div>';
      this.openModal(html, function (m) {
        m.querySelectorAll('[data-pick-prov]').forEach(function (b) {
          b.onclick = async function () {
            await Store.updateSettings({ homeProvider: this.getAttribute('data-pick-prov') });
            self.homeFilter = 'all';
            self.closeModal();
            self.loadHome(true);
          };
        });
      });
    },

    openStremioQrModal: async function () {
      var self = this;
      if (this.qrPollTimer) clearInterval(this.qrPollTimer);
      this.openModal('<h2>Connexion rapide Stremio</h2><div class="message-box" style="padding:24px 0;"><div class="spinner"></div><p style="margin-top:12px;">Génération du QR code…</p></div>');
      try {
        var sess = await Api.invoke('stremio_qr_create');
        this.openModal(
          '<h2>Connexion rapide Stremio</h2><div style="text-align:center;">' +
            '<div class="qr-code-box">' + sess.qrSvg + '</div><br/>' +
            '<div class="link-code-big">' + esc(sess.code) + '</div>' +
            '<p class="muted" style="margin:10px 0 18px 0;">Scannez ce QR code ou ouvrez <strong>' + esc(sess.link) + '</strong></p>' +
            '<button class="btn-tonal btn-sm" data-modal-close="1">Annuler</button>' +
          '</div>'
        );
        this.qrPollTimer = setInterval(async function () {
          try {
            var acc = await Api.invoke('stremio_qr_poll', { code: sess.code });
            if (acc && acc.authKey) {
              clearInterval(self.qrPollTimer); self.qrPollTimer = null;
              self.toast('Synchronisation du compte Stremio…');
              var res = await Api.invoke('stremio_sync_account', { account: acc });
              if (res && res.settings) Store.settings = res.settings;
              self.stremioProviderName = (res && res.providerName) || 'Compte Stremio';
              var st = await Api.invoke('stremio_sync_from_store');
              self.stremioCatalogCount = (st && st.catalogCount) || 0;
              self.closeModal();
              self.toast(self.stremioProviderName + ' connecté (' + (res.totalRemote || 0) + ' addon(s)) !');
              await self.loadHome(true);
            }
          } catch (e) {}
        }, 3000);
      } catch (e) {
        this.toast('Erreur QR Stremio : ' + e);
        this.closeModal();
      }
    },

    openStremioEmailModal: function () {
      var self = this;
      this.openModal(
        '<h2>Connexion compte Stremio</h2>' +
        '<input id="st-email" class="tv-input" style="width:100%;margin-bottom:10px;" type="email" placeholder="Adresse e-mail Stremio" />' +
        '<input id="st-pass" class="tv-input" style="width:100%;margin-bottom:16px;" type="password" placeholder="Mot de passe" />' +
        '<div class="row-gap" style="justify-content:flex-end;"><button class="btn-tonal btn-sm" data-modal-close="1">Annuler</button><button class="btn-primary btn-sm" id="st-go">Se connecter</button></div>',
        function (m) {
          m.querySelector('#st-go').onclick = async function () {
            try {
              var acc = await Api.invoke('stremio_login_email', { email: m.querySelector('#st-email').value, password: m.querySelector('#st-pass').value });
              var res = await Api.invoke('stremio_sync_account', { account: acc });
              if (res && res.settings) Store.settings = res.settings;
              self.stremioProviderName = (res && res.providerName) || 'Compte Stremio';
              var st = await Api.invoke('stremio_sync_from_store');
              self.stremioCatalogCount = (st && st.catalogCount) || 0;
              self.closeModal();
              self.toast(self.stremioProviderName + ' synchronisé !');
              await self.loadHome(true);
            } catch (e) { self.toast('Erreur : ' + e); }
          };
        }
      );
    },

    openManualStremioModal: function () {
      var self = this;
      this.openModal(
        '<h2>Ajouter un addon Stremio</h2>' +
        '<input id="st-url" class="tv-input" style="width:100%;margin-bottom:16px;" type="text" placeholder="https://.../manifest.json" />' +
        '<div class="row-gap" style="justify-content:flex-end;"><button class="btn-tonal btn-sm" data-modal-close="1">Annuler</button><button class="btn-primary btn-sm" id="st-add">Ajouter</button></div>',
        function (m) {
          m.querySelector('#st-add').onclick = async function () {
            try {
              var res = await Api.invoke('stremio_add_manual', { manifestUrl: m.querySelector('#st-url').value });
              if (res && res.settings) Store.settings = res.settings;
              var st = await Api.invoke('stremio_sync_from_store');
              self.stremioCatalogCount = (st && st.catalogCount) || 0;
              self.closeModal();
              self.toast('Addon ajouté : ' + ((res.addon && res.addon.name) || 'OK'));
              await self.loadHome(true);
            } catch (e) { self.toast('Erreur : ' + e); }
          };
        }
      );
    },

    openIptvModal: function () {
      var self = this;
      this.openModal(
        '<h2>Ajouter un compte IPTV</h2>' +
        '<input id="ip-name" class="tv-input" style="width:100%;margin-bottom:8px;" placeholder="Nom (ex. Mon IPTV)" />' +
        '<input id="ip-url" class="tv-input" style="width:100%;margin-bottom:8px;" placeholder="Serveur Xtream (http://...) ou lien M3U" />' +
        '<input id="ip-user" class="tv-input" style="width:100%;margin-bottom:8px;" placeholder="Identifiant (vide pour M3U)" />' +
        '<input id="ip-pass" class="tv-input" style="width:100%;margin-bottom:16px;" type="password" placeholder="Mot de passe (vide pour M3U)" />' +
        '<div class="row-gap" style="justify-content:flex-end;"><button class="btn-tonal btn-sm" data-modal-close="1">Annuler</button><button class="btn-primary btn-sm" id="ip-save">Enregistrer</button></div>',
        function (m) {
          m.querySelector('#ip-save').onclick = async function () {
            var u = m.querySelector('#ip-user').value.trim();
            var acc = { id: 'iptv_' + Date.now(), name: m.querySelector('#ip-name').value.trim() || 'IPTV', kind: u ? 'XTREAM' : 'M3U', url: m.querySelector('#ip-url').value.trim(), username: u, password: m.querySelector('#ip-pass').value.trim(), epgUrl: '', hiddenKeywords: '', enabled: true };
            var next = (Store.settings.iptvAccounts || []).concat([acc]);
            await Store.updateSettings({ iptvAccounts: next });
            self.closeModal();
            self.toast('Compte IPTV ajouté');
            self.render();
          };
        }
      );
    },

    openPlexQrModal: async function () {
      var self = this;
      if (this.plexPollTimer) clearInterval(this.plexPollTimer);
      this.openModal('<h2>Connexion Plex</h2><div class="message-box" style="padding:20px 0;"><div class="spinner"></div></div>');
      try {
        var pin = await Api.invoke('plex_create_pin');
        this.openModal('<h2>Connexion Plex</h2><div style="text-align:center;"><div class="qr-code-box">' + pin.qrSvg + '</div><br/><div class="link-code-big">' + esc(pin.code) + '</div><p class="muted" style="margin:10px 0 18px 0;">Allez sur <strong>plex.tv/link</strong></p><button class="btn-tonal btn-sm" data-modal-close="1">Annuler</button></div>');
        this.plexPollTimer = setInterval(async function () {
          try {
            var acc = await Api.invoke('plex_poll_pin', { pinId: pin.id });
            if (acc && acc.accessToken) {
              clearInterval(self.plexPollTimer); self.plexPollTimer = null;
              await Store.updateSettings({ mediaServerAccounts: (Store.settings.mediaServerAccounts || []).concat([acc]) });
              self.closeModal();
              self.toast('Serveur Plex connecté !');
              self.render();
            }
          } catch (e) {}
        }, 3000);
      } catch (e) { this.toast('Erreur Plex : ' + e); this.closeModal(); }
    },

    openJellyfinModal: function () {
      var self = this;
      this.openModal(
        '<h2>Connexion Jellyfin / Emby</h2>' +
        '<input id="jf-url" class="tv-input" style="width:100%;margin-bottom:8px;" placeholder="http://192.168.1.x:8096" />' +
        '<input id="jf-user" class="tv-input" style="width:100%;margin-bottom:8px;" placeholder="Nom d’utilisateur" />' +
        '<input id="jf-pass" class="tv-input" style="width:100%;margin-bottom:16px;" type="password" placeholder="Mot de passe" />' +
        '<div class="row-gap" style="justify-content:flex-end;"><button class="btn-tonal btn-sm" data-modal-close="1">Annuler</button><button class="btn-primary btn-sm" id="jf-go">Connecter</button></div>',
        function (m) {
          m.querySelector('#jf-go').onclick = async function () {
            try {
              var acc = await Api.invoke('jellyfin_login', { serverUrl: m.querySelector('#jf-url').value, username: m.querySelector('#jf-user').value, password: m.querySelector('#jf-pass').value });
              await Store.updateSettings({ mediaServerAccounts: (Store.settings.mediaServerAccounts || []).concat([acc]) });
              self.closeModal();
              self.toast('Jellyfin connecté !');
              self.render();
            } catch (e) { self.toast('Erreur : ' + e); }
          };
        }
      );
    },

    openProfileEditorModal: function (existing) {
      var self = this;
      var draft = existing
        ? Object.assign({}, existing, { color: Api.normalizeColorHex(existing.color, '#3D50FA') })
        : { id: 'prof_' + Date.now(), name: '', color: '#3D50FA', avatar: 'classic_smile', pin: null, kids: false };
      var avatarIds = (Avatars && Array.isArray(Avatars.all))
        ? Avatars.all.map(function (a) { return a.id; })
        : ['classic_smile', 'animal_cat', 'animal_fox', 'pop_robot'];
      var renderEditor = function () {
        return '<h2>' + (existing ? 'Modifier le profil' : 'Nouveau profil') + '</h2>' +
          '<input id="pf-name" class="tv-input" style="width:100%;margin-bottom:10px;" value="' + esc(draft.name) + '" placeholder="Nom du profil" />' +
          '<input id="pf-pin" class="tv-input" style="width:100%;margin-bottom:10px;" type="password" maxlength="8" value="' + esc(draft.pin || '') + '" placeholder="Code PIN (optionnel)" />' +
          '<div style="margin-bottom:10px;"><button class="btn-tonal btn-sm" id="pf-kids">Profil Enfant : ' + (draft.kids ? 'Oui' : 'Non') + '</button></div>' +
          '<p class="muted" style="font-size:13px;margin-bottom:6px;">Couleur</p><div class="swatches" style="margin-bottom:10px;">' +
          Store.PRIMARY_CHOICES.map(function (c) {
            var act = draft.color.toLowerCase() === c.hex.toLowerCase();
            return '<button class="swatch' + (act ? ' active' : '') + '" style="width:32px;height:32px;margin:0 8px 6px 0;background:' + c.hex + ';" data-pf-col="' + c.hex + '">' + (act ? '✓' : '') + '</button>';
          }).join('') + '</div>' +
          '<p class="muted" style="font-size:13px;margin-bottom:6px;">Avatar</p><div class="avatar-picker-grid">' +
          avatarIds.map(function (aid) {
            return '<button class="avatar-pick-btn' + (draft.avatar === aid ? ' active' : '') + '" data-pf-av="' + esc(aid) + '">' + Avatars.renderAvatarHtml(aid, draft.color, draft.name || 'P', 52, 12) + '</button>';
          }).join('') + '</div>' +
          '<div class="row-gap" style="justify-content:space-between;margin-top:16px;">' +
            (existing && existing.id !== 'default' && existing.id !== Store.settings.currentProfile ? '<button class="btn-danger btn-sm" id="pf-del">Supprimer</button>' : '<span></span>') +
            '<div class="row-gap"><button class="btn-tonal btn-sm" data-modal-close="1">Annuler</button><button class="btn-primary btn-sm" id="pf-save">Enregistrer</button></div>' +
          '</div>';
      };
      var mount = function (m) {
        var syncInputs = function () {
          draft.name = m.querySelector('#pf-name').value;
          draft.pin = m.querySelector('#pf-pin').value.trim() || null;
        };
        m.querySelector('#pf-kids').onclick = function () { syncInputs(); draft.kids = !draft.kids; self.openModal(renderEditor(), mount); };
        m.querySelectorAll('[data-pf-col]').forEach(function (b) { b.onclick = function () { syncInputs(); draft.color = this.getAttribute('data-pf-col'); self.openModal(renderEditor(), mount); }; });
        m.querySelectorAll('[data-pf-av]').forEach(function (b) { b.onclick = function () { syncInputs(); draft.avatar = this.getAttribute('data-pf-av'); self.openModal(renderEditor(), mount); }; });
        var delBtn = m.querySelector('#pf-del');
        if (delBtn) delBtn.onclick = async function () { await Store.deleteProfile(existing.id); self.closeModal(); self.openProfilesGate(true); };
        m.querySelector('#pf-save').onclick = async function () {
          syncInputs();
          if (!draft.name.trim()) { self.toast('Indiquez un nom de profil'); return; }
          draft.name = draft.name.trim();
          await Store.saveProfile(draft);
          self.closeModal();
          self.render();
          if (!document.getElementById('profile-gate').classList.contains('hidden')) self.openProfilesGate(true);
        };
      };
      this.openModal(renderEditor(), mount);
    },

    openProfilesGate: function (allowCancel) {
      var self = this;
      var gate = document.getElementById('profile-gate');
      gate.classList.remove('hidden');
      var manage = !!this._manageProfiles;
      gate.innerHTML =
        '<h1 class="profile-gate-title">' + (manage ? 'Gérer les profils' : 'Qui regarde ?') + '</h1>' +
        '<div class="profile-grid">' +
          (Store.settings.profiles || []).map(function (p) {
            var pCol = Api.normalizeColorHex(p.color, '#3D50FA');
            return '<button class="profile-card" data-pick-profile="' + esc(p.id) + '">' +
              Avatars.renderAvatarHtml(p.avatar, pCol, p.name, 118, 22) +
              '<div class="profile-card-name">' + esc(p.name) + (p.pin ? ' 🔒' : '') + (manage ? ' ✎' : '') + '</div>' +
            '</button>';
          }).join('') +
          '<button class="profile-card" id="gate-add-profile"><div style="width:118px;height:118px;border-radius:22px;background:var(--surface-high);border:2px dashed rgba(255,255,255,0.28);display:flex;align-items:center;justify-content:center;font-size:44px;">+</div><div class="profile-card-name">Ajouter</div></button>' +
        '</div>' +
        '<div class="row-gap" style="margin-top:24px;">' +
          '<button class="btn-tonal" id="gate-manage">' + (manage ? 'Terminer' : 'Gérer les profils') + '</button>' +
          (allowCancel ? '<button class="btn-glass" id="gate-close">Fermer</button>' : '') +
        '</div>';

      gate.querySelectorAll('[data-pick-profile]').forEach(function (b) {
        b.onclick = async function () {
          var pid = this.getAttribute('data-pick-profile');
          var target = (Store.settings.profiles || []).find(function (x) { return x.id === pid; });
          if (!target) return;
          if (self._manageProfiles) {
            self.openProfileEditorModal(target);
            return;
          }
          var requiredPin = Store.pinRequiredFor(target);
          if (requiredPin) {
            self.openModal(
              '<h2>Code PIN — ' + esc(target.name) + '</h2>' +
              '<input id="pin-check" class="tv-input" style="width:100%;margin-bottom:14px;" type="password" placeholder="Entrez le code PIN"/>' +
              '<div class="row-gap" style="justify-content:flex-end;"><button class="btn-tonal btn-sm" data-modal-close="1">Annuler</button><button class="btn-primary btn-sm" id="pin-ok">Valider</button></div>',
              function (m) {
                m.querySelector('#pin-ok').onclick = async function () {
                  if (m.querySelector('#pin-check').value === String(requiredPin)) {
                    self.closeModal();
                    await Store.switchProfile(pid);
                    gate.classList.add('hidden');
                    self.render();
                  } else {
                    self.toast('Code PIN incorrect');
                  }
                };
              }
            );
            return;
          }
          await Store.switchProfile(pid);
          gate.classList.add('hidden');
          self.render();
        };
      });
      gate.querySelector('#gate-add-profile').onclick = function () { self.openProfileEditorModal(null); };
      gate.querySelector('#gate-manage').onclick = function () { self._manageProfiles = !self._manageProfiles; self.openProfilesGate(allowCancel); };
      var closeBtn = gate.querySelector('#gate-close');
      if (closeBtn) closeBtn.onclick = function () { self._manageProfiles = false; gate.classList.add('hidden'); };
    },

    openModal: function (innerHtml, onMount) {
      var rootEl = document.getElementById('modal-root');
      rootEl.classList.remove('hidden');
      rootEl.innerHTML = '<div class="modal-box">' + innerHtml + '</div>';
      rootEl.querySelectorAll('[data-modal-close]').forEach(function (b) { b.onclick = function () { App.closeModal(); }; });
      if (root.MonCloudiPlayer && root.MonCloudiPlayer.active) root.MonCloudiPlayer.syncMpvBounds();
      if (onMount) onMount(rootEl);
    },

    closeModal: function () {
      if (this.qrPollTimer) { clearInterval(this.qrPollTimer); this.qrPollTimer = null; }
      if (this.plexPollTimer) { clearInterval(this.plexPollTimer); this.plexPollTimer = null; }
      var rootEl = document.getElementById('modal-root');
      rootEl.classList.add('hidden');
      rootEl.innerHTML = '';
      if (root.MonCloudiPlayer && root.MonCloudiPlayer.active) root.MonCloudiPlayer.syncMpvBounds();
    },

    toast: function (msg) {
      var box = document.getElementById('toast-root');
      if (!box) return;
      box.innerHTML = '<div class="toast-pill">' + esc(msg) + '</div>';
      clearTimeout(this._toastTimer);
      this._toastTimer = setTimeout(function () { box.innerHTML = ''; }, 3400);
    },

    handleBack: function () {
      if (!document.getElementById('modal-root').classList.contains('hidden')) { this.closeModal(); return; }
      if (this.cinemaMode) { this.cinemaMode = false; this.render(); return; }
      if (this.stack.length > 0) { this.stack.pop(); this.render(); return; }
      if (this.tab !== 'home') { this.tab = 'home'; this.render(); }
    },

    refreshHero: function () {
      var slot = document.getElementById('hero-slot');
      if (!slot) return;
      slot.innerHTML = UI.renderHeroSection(this);
      this.bindHeroHandlers(slot);
    },

    bindHeroHandlers: function (scopeEl) {
      var self = this;
      scopeEl.querySelectorAll('[data-home-filter]').forEach(function (el) {
        el.onclick = function () { self.homeFilter = this.getAttribute('data-home-filter'); self.heroIndex = 0; self.render(); };
      });
      scopeEl.querySelectorAll('[data-hero-idx]').forEach(function (el) {
        el.onclick = function () { self.heroIndex = parseInt(this.getAttribute('data-hero-idx'), 10) || 0; self.refreshHero(); };
      });
      scopeEl.querySelectorAll('[data-hero-step]').forEach(function (el) {
        el.onclick = function () { self.heroIndex += parseInt(this.getAttribute('data-hero-step'), 10) || 1; self.refreshHero(); };
      });
      var pool = this.getHeroPool((this.homeSections || []).filter(function (r) {
        return !self.homeFilter || self.homeFilter === 'all' || r.type === self.homeFilter || r.type === 'all';
      }));
      var item = pool.length ? pool[((this.heroIndex % pool.length) + pool.length) % pool.length] : null;
      if (item) this.enrichHeroItem(item);
      var hp = scopeEl.querySelector('[data-hero-play]');
      var hi = scopeEl.querySelector('[data-hero-info]');
      var hf = scopeEl.querySelector('[data-hero-fav]');
      if (hp && item) hp.onclick = function () { self.openItem(item, true); };
      if (hi && item) hi.onclick = function () { self.openItem(item, false); };
      if (hf && item) hf.onclick = function () { var ok = Store.toggleFavorite(item); self.toast(ok ? 'Ajouté à Ma liste' : 'Retiré de Ma liste'); self.refreshHero(); };
      scopeEl.querySelectorAll('[data-action="enter-cinema"]').forEach(function (el) { el.onclick = function () { self.cinemaMode = true; self.render(); }; });
      scopeEl.querySelectorAll('[data-action="exit-cinema"]').forEach(function (el) { el.onclick = function () { self.cinemaMode = false; self.render(); }; });
      scopeEl.querySelectorAll('[data-action="open-tvguide"]').forEach(function (el) { el.onclick = function () { self.openGuide(); }; });
      scopeEl.querySelectorAll('[data-action="random-pick"]').forEach(function (el) {
        el.onclick = function () {
          var flat = [];
          (self.homeSections || []).forEach(function (s) { flat = flat.concat(s.items || []); });
          if (!flat.length) return;
          self.openItem(flat[Math.floor(Math.random() * flat.length)], false);
        };
      });
    },

    render: function () {
      var self = this;
      var appEl = document.getElementById('app');
      var topRoute = this.stack.length ? this.stack[this.stack.length - 1] : null;
      var stageHtml = '';
      if (topRoute) {
        if (topRoute.kind === 'details') stageHtml = UI.renderDetails(this, topRoute);
        else if (topRoute.kind === 'category') stageHtml = UI.renderCategory(this, topRoute);
        else if (topRoute.kind === 'tvguide') stageHtml = UI.renderTvGuide(this);
        else if (topRoute.kind === 'settings-sub') stageHtml = UI.renderSettingsSub(this, topRoute.page);
      } else {
        if (this.tab === 'home') stageHtml = UI.renderHome(this);
        else if (this.tab === 'search') stageHtml = UI.renderSearch(this);
        else if (this.tab === 'library') stageHtml = UI.renderLibrary(this);
        else if (this.tab === 'addons') stageHtml = UI.renderAddons(this);
        else if (this.tab === 'settings') stageHtml = UI.renderSettings(this);
      }
      var prevStage = appEl.querySelector('.stage');
      var prevScroll = prevStage ? prevStage.scrollTop : 0;

      appEl.innerHTML = (this.cinemaMode ? '' : UI.renderSidebar(this)) + '<main class="stage">' + stageHtml + '</main>';
      var newStage = appEl.querySelector('.stage');
      if (newStage && prevScroll > 0 && !topRoute) newStage.scrollTop = prevScroll;

      appEl.querySelectorAll('.media-strip').forEach(function (strip) {
        strip.addEventListener('wheel', function (ev) {
          if (Math.abs(ev.deltaY) > Math.abs(ev.deltaX) && ev.shiftKey) {
            ev.preventDefault();
            strip.scrollLeft += ev.deltaY;
          }
        }, { passive: false });
      });

      this.bindHeroHandlers(appEl);

      appEl.querySelectorAll('[data-tab]').forEach(function (el) {
        el.onclick = function () { self.stack = []; self.tab = this.getAttribute('data-tab'); self.render(); };
      });
      appEl.querySelectorAll('[data-open-item]').forEach(function (el) {
        el.onclick = function () { try { self.openItem(JSON.parse(this.getAttribute('data-open-item')), false); } catch (e) {} };
      });
      appEl.querySelectorAll('[data-search-query]').forEach(function (el) {
        el.onclick = function () { self.stack = []; self.tab = 'search'; self.runSearch(this.getAttribute('data-search-query')); };
      });
      appEl.querySelectorAll('[data-switch-provider]').forEach(function (el) {
        el.onclick = async function () {
          await Store.updateSettings({ homeProvider: this.getAttribute('data-switch-provider') });
          self.homeFilter = 'all';
          self.loadHome(true);
        };
      });
      appEl.querySelectorAll('[data-see-all]').forEach(function (el) {
        el.onclick = function () {
          var sec = self.homeSections[parseInt(this.getAttribute('data-see-all'), 10)];
          if (!sec) return;
          self.stack.push({ kind: 'category', title: sec.title, addonKey: sec.addonKey, catalog: sec.catalog, items: (sec.items || []).slice(), skip: (sec.items || []).length, canLoadMore: !!sec.catalog });
          self.render();
        };
      });

      if (topRoute && topRoute.kind === 'details') {
        appEl.querySelectorAll('[data-details-tab]').forEach(function (el) { el.onclick = function () { topRoute.activeTab = this.getAttribute('data-details-tab'); self.render(); }; });
        appEl.querySelectorAll('[data-details-play]').forEach(function (el) { el.onclick = function () { self.playFromDetails(topRoute, this.getAttribute('data-details-play')); }; });
        appEl.querySelectorAll('[data-play-prefetched-source]').forEach(function (el) { el.onclick = function () { self.playFromDetails(topRoute, 'auto', topRoute.prefetchedFor, null, parseInt(this.getAttribute('data-play-prefetched-source'), 10)); }; });
        appEl.querySelectorAll('[data-season]').forEach(function (el) { el.onclick = function () { topRoute.selectedSeason = parseInt(this.getAttribute('data-season'), 10); self.render(); }; });
        appEl.querySelectorAll('[data-play-episode]').forEach(function (el) { el.onclick = function () { self.playFromDetails(topRoute, 'auto', this.getAttribute('data-play-episode'), this.getAttribute('data-ep-label')); }; });
        appEl.querySelectorAll('[data-toggle-ep-watched]').forEach(function (el) {
          el.onclick = function (ev) {
            ev.stopPropagation();
            var w = Store.toggleWatched(topRoute.item.apiName, this.getAttribute('data-toggle-ep-watched'));
            self.toast(w ? 'Marqué comme vu' : 'Marqué comme non vu');
            self.render();
          };
        });
        appEl.querySelectorAll('[data-details-action]').forEach(function (el) {
          el.onclick = function () {
            var a = this.getAttribute('data-details-action');
            if (a === 'fav') { var ok = Store.toggleFavorite(topRoute.item); self.toast(ok ? 'Ajouté à Ma liste' : 'Retiré'); self.render(); }
            else if (a === 'queue') { var q = Store.toggleQueued(topRoute.item); self.toast(q ? 'Ajouté à la file' : 'Retiré'); self.render(); }
            else if (a === 'collections') { self.openCollectionsModal(topRoute.item); }
            else if (a === 'status') {
              var cur = Store.getStatus(topRoute.item.apiName, topRoute.item.url);
              self.openModal('<h2>Statut</h2><div class="row-gap">' + Store.WATCH_STATUSES.map(function (st) { return '<button class="pill' + (cur === st.id ? ' active' : '') + '" data-st="' + st.id + '">' + esc(st.label) + '</button>'; }).join('') + '<button class="pill" data-st="">Aucun</button></div>', function (m) {
                m.querySelectorAll('[data-st]').forEach(function (b) { b.onclick = function () { Store.setStatus(topRoute.item, this.getAttribute('data-st') || null); self.closeModal(); self.render(); }; });
              });
            }
          };
        });
      }

      var si = appEl.querySelector('#search-input');
      if (si) {
        si.oninput = function () { self.searchQuery = this.value; };
        si.onkeydown = function (ev) { if (ev.key === 'Enter') self.runSearch(this.value); };
      }
      appEl.querySelectorAll('[data-search-filter]').forEach(function (el) { el.onclick = function () { self.searchFilter = this.getAttribute('data-search-filter'); self.render(); }; });
      appEl.querySelectorAll('[data-lib-tab]').forEach(function (el) { el.onclick = function () { self.libraryTab = this.getAttribute('data-lib-tab'); self.render(); }; });
      appEl.querySelectorAll('[data-del-collection]').forEach(function (el) { el.onclick = function () { Store.deleteCollection(this.getAttribute('data-del-collection')); self.toast('Collection supprimée'); self.render(); }; });
      appEl.querySelectorAll('[data-rm-history-url]').forEach(function (el) {
        el.onclick = function (ev) {
          ev.stopPropagation();
          Store.removeFromHistory(this.getAttribute('data-rm-history-api'), this.getAttribute('data-rm-history-url'));
          self.render();
        };
      });
      appEl.querySelectorAll('[data-addons-tab]').forEach(function (el) { el.onclick = function () { self.addonsTab = this.getAttribute('data-addons-tab'); self.render(); }; });
      appEl.querySelectorAll('[data-settings-page]').forEach(function (el) { el.onclick = function () { self.stack.push({ kind: 'settings-sub', page: this.getAttribute('data-settings-page') }); self.render(); }; });

      appEl.querySelectorAll('[data-set-key]').forEach(function (el) { el.onclick = async function () { var p = {}; p[this.getAttribute('data-set-key')] = this.getAttribute('data-set-val'); await Store.updateSettings(p); self.render(); }; });
      appEl.querySelectorAll('[data-set-num]').forEach(function (el) { el.onclick = async function () { var p = {}; p[this.getAttribute('data-set-num')] = parseInt(this.getAttribute('data-set-val'), 10); await Store.updateSettings(p); self.render(); }; });
      appEl.querySelectorAll('[data-set-float]').forEach(function (el) { el.onclick = async function () { var p = {}; p[this.getAttribute('data-set-float')] = parseFloat(this.getAttribute('data-set-val')); await Store.updateSettings(p); self.render(); }; });
      appEl.querySelectorAll('[data-set-quality]').forEach(function (el) { el.onclick = async function () { var v = this.getAttribute('data-set-quality'); await Store.updateSettings({ preferredQuality: v ? parseInt(v, 10) : null }); self.render(); }; });
      appEl.querySelectorAll('[data-toggle-key]').forEach(function (el) { el.onclick = async function () { var k = this.getAttribute('data-toggle-key'); var p = {}; p[k] = !Store.settings[k]; await Store.updateSettings(p); self.render(); }; });
      appEl.querySelectorAll('[data-toggle-sp]').forEach(function (el) {
        el.onclick = async function () {
          var k = this.getAttribute('data-toggle-sp');
          var nextSp = Object.assign({}, Store.settings.sourcePreferences || {});
          nextSp[k] = nextSp[k] === false;
          await Store.updateSettings({ sourcePreferences: nextSp });
          self.render();
        };
      });
      appEl.querySelectorAll('[data-set-sp-num]').forEach(function (el) {
        el.onclick = async function () {
          var k = this.getAttribute('data-set-sp-num');
          var nextSp = Object.assign({}, Store.settings.sourcePreferences || {});
          nextSp[k] = parseFloat(this.getAttribute('data-set-val')) || 0;
          await Store.updateSettings({ sourcePreferences: nextSp });
          self.render();
        };
      });
      appEl.querySelectorAll('[data-sub-delay-step]').forEach(function (el) {
        el.onclick = async function () {
          var d = parseFloat(this.getAttribute('data-sub-delay-step')) || 0;
          var next = Math.round(((Store.settings.subtitleDelay || 0) + d) * 10) / 10;
          await Store.updateSettings({ subtitleDelay: next });
          self.render();
        };
      });

      appEl.querySelectorAll('[data-stremio-toggle]').forEach(function (el) {
        el.onclick = async function () {
          var idx = parseInt(this.getAttribute('data-stremio-toggle'), 10);
          var next = (Store.settings.stremioAddons || []).map(function (a, i) { return i === idx ? Object.assign({}, a, { enabled: a.enabled === false }) : a; });
          await Store.updateSettings({ stremioAddons: next });
          var st = await Api.invoke('stremio_sync_from_store');
          self.stremioCatalogCount = (st && st.catalogCount) || 0;
          self.loadHome(true);
        };
      });
      appEl.querySelectorAll('[data-stremio-del]').forEach(function (el) {
        el.onclick = async function () {
          var idx = parseInt(this.getAttribute('data-stremio-del'), 10);
          var next = (Store.settings.stremioAddons || []).filter(function (_, i) { return i !== idx; });
          await Store.updateSettings({ stremioAddons: next });
          var st = await Api.invoke('stremio_sync_from_store');
          self.stremioCatalogCount = (st && st.catalogCount) || 0;
          self.loadHome(true);
        };
      });
      appEl.querySelectorAll('[data-iptv-test]').forEach(function (el) {
        el.onclick = async function () {
          var acc = (Store.settings.iptvAccounts || []).find(function (a) { return a.id === el.getAttribute('data-iptv-test'); });
          if (!acc) return;
          try { self.toast(await Api.invoke('iptv_test_account', { account: acc })); } catch (e) { self.toast('Échec : ' + e); }
        };
      });
      appEl.querySelectorAll('[data-iptv-del]').forEach(function (el) {
        el.onclick = async function () {
          var id = this.getAttribute('data-iptv-del');
          await Store.updateSettings({ iptvAccounts: (Store.settings.iptvAccounts || []).filter(function (a) { return a.id !== id; }) });
          self.render();
        };
      });
      appEl.querySelectorAll('[data-ms-del]').forEach(function (el) {
        el.onclick = async function () {
          var id = this.getAttribute('data-ms-del');
          await Store.updateSettings({ mediaServerAccounts: (Store.settings.mediaServerAccounts || []).filter(function (a) { return a.id !== id; }) });
          self.render();
        };
      });
      appEl.querySelectorAll('[data-guide-group]').forEach(function (el) { el.onclick = function () { self.guideState.group = this.getAttribute('data-guide-group'); self.render(); }; });
      appEl.querySelectorAll('[data-play-channel]').forEach(function (el) {
        el.onclick = function () {
          var filtered = (self.guideState.channels || []).filter(function (c) { return !self.guideState.group || c.group === self.guideState.group; });
          var ch = filtered[parseInt(this.getAttribute('data-play-channel'), 10) || 0];
          if (ch) self.openItem(ch, true);
        };
      });

      appEl.querySelectorAll('[data-action]').forEach(function (el) {
        el.onclick = async function () {
          var act = this.getAttribute('data-action');
          if (act === 'back') self.handleBack();
          else if (act === 'open-profiles') self.openProfilesGate(true);
          else if (act === 'new-profile') self.openProfileEditorModal(null);
          else if (act === 'pick-provider') self.openProviderPickerModal();
          else if (act === 'refresh-home') self.loadHome(true);
          else if (act === 'run-search') self.runSearch();
          else if (act === 'clear-search-history') { Store.clearSearchHistory(); self.render(); }
          else if (act === 'go-addons-stremio') { self.stack = []; self.tab = 'addons'; self.addonsTab = 'stremio'; self.render(); self.openStremioQrModal(); }
          else if (act === 'stremio-qr-login') self.openStremioQrModal();
          else if (act === 'stremio-email-login') self.openStremioEmailModal();
          else if (act === 'add-stremio-manual') self.openManualStremioModal();
          else if (act === 'add-iptv') self.openIptvModal();
          else if (act === 'add-plex-qr') self.openPlexQrModal();
          else if (act === 'add-jellyfin') self.openJellyfinModal();
          else if (act === 'reload-guide') self.openGuide();
          else if (act === 'reset-sub-style') {
            await Store.updateSettings({ subtitleSize: 55, subtitleColor: '#FFFFFF', subtitleOutlineColor: '#000000', subtitleOutlineSize: 3.0, subtitleBackground: 0, subtitlePosition: 100, subtitleBold: false, subtitleDelay: 0.0 });
            self.toast('Style des sous-titres réinitialisé');
            self.render();
          } else if (act === 'save-audio-sub-langs') {
            var al = (appEl.querySelector('#set-alang') || {}).value || 'fr,fre,fra,french';
            var sl = (appEl.querySelector('#set-slang') || {}).value || 'fr,fre,fra,french';
            await Store.updateSettings({ audioLanguages: al.trim(), subtitleLanguages: sl.trim() });
            self.toast('Langues audio & sous-titres enregistrées');
          } else if (act === 'clear-caches') {
            await Api.invoke('clear_caches');
            self.toast('Caches vidés');
          } else if (act === 'open-data-dir') {
            await Api.invoke('open_data_dir');
          } else if (act === 'view-logs') {
            var logs = await Api.invoke('read_logs');
            self.openModal('<h2>Journaux MonCloudi</h2><textarea class="tv-input" style="width:100%;height:340px;font-family:monospace;font-size:12px;" readonly>' + esc(logs) + '</textarea><div style="text-align:right;margin-top:12px;"><button class="btn-tonal btn-sm" data-modal-close="1">Fermer</button></div>');
          } else if (act === 'stremio-sync-now') {
            if (!Store.settings.stremioAccount) return;
            try {
              var res = await Api.invoke('stremio_sync_account', { account: Store.settings.stremioAccount });
              if (res && res.settings) Store.settings = res.settings;
              self.stremioProviderName = res.providerName || 'Compte Stremio';
              self.toast('Compte synchronisé (' + res.totalRemote + ' addon(s))');
              self.loadHome(true);
            } catch (e) { self.toast('Erreur : ' + e); }
          } else if (act === 'stremio-logout') {
            await Store.updateSettings({ stremioAccount: null });
            self.stremioProviderName = 'Compte Stremio';
            self.toast('Compte Stremio déconnecté');
            self.render();
          } else if (act === 'cs3-wake') {
            self.toast('Activation du pont .cs3 à la demande…');
            try {
              var provs = await Api.invoke('cs3_providers');
              self.cs3Providers = Array.isArray(provs) ? provs : [];
              self.cs3Status = await Api.invoke('cs3_status');
              self.toast(self.cs3Providers.length + ' fournisseur(s) CloudStream .cs3 chargés !');
              self.render();
            } catch (e) { self.toast('Pont .cs3 : ' + e); }
          } else if (act === 'sync-all-addons') {
            await self.bootstrapData();
            self.toast('Tous vos addons sont synchronisés !');
          } else if (act === 'refresh-sys-stats') {
            Store.systemStats = await Api.invoke('get_system_stats');
            self.render();
          } else if (act === 'check-updates') {
            try {
              var up = await Api.invoke('check_github_update');
              self.toast(up.hasUpdate ? ('Nouvelle version disponible : v' + up.latestVersion) : ('Vous êtes à jour (v' + up.currentVersion + ')'));
            } catch (e) { self.toast('Vérification échouée : ' + e); }
          } else if (act === 'export-backup') {
            var jsonTxt = await Api.invoke('export_backup');
            self.openModal('<h2>Sauvegarde JSON</h2><textarea class="tv-input" style="width:100%;height:300px;font-family:monospace;font-size:12px;">' + esc(jsonTxt) + '</textarea><div style="text-align:right;margin-top:12px;"><button class="btn-tonal btn-sm" data-modal-close="1">Fermer</button></div>');
          } else if (act === 'import-backup') {
            self.openModal('<h2>Importer JSON</h2><textarea id="bk-in" class="tv-input" style="width:100%;height:260px;font-family:monospace;font-size:12px;" placeholder="Collez votre sauvegarde JSON…"></textarea><div class="row-gap" style="justify-content:flex-end;margin-top:12px;"><button class="btn-tonal btn-sm" data-modal-close="1">Annuler</button><button class="btn-primary btn-sm" id="bk-go">Importer</button></div>', function (m) {
              m.querySelector('#bk-go').onclick = async function () {
                try {
                  Store.settings = await Api.invoke('import_backup', { rawJson: m.querySelector('#bk-in').value });
                  self.closeModal();
                  self.toast('Sauvegarde restaurée !');
                  await self.bootstrapData();
                } catch (e) { self.toast('Erreur : ' + e); }
              };
            });
          } else if (act === 'edit-tmdb') {
            self.openModal('<h2>Clé API TMDB</h2><input id="tm-k" class="tv-input" style="width:100%;margin-bottom:14px;" value="' + esc(Store.settings.tmdbApiKey || '') + '" placeholder="Clé v3 TMDB (optionnelle)"/><div class="row-gap" style="justify-content:flex-end;"><button class="btn-tonal btn-sm" data-modal-close="1">Annuler</button><button class="btn-primary btn-sm" id="tm-s">Enregistrer</button></div>', function (m) {
              m.querySelector('#tm-s').onclick = async function () {
                await Store.updateSettings({ tmdbApiKey: m.querySelector('#tm-k').value.trim() });
                self.closeModal();
                self.render();
              };
            });
          } else if (act === 'new-collection') {
            self.openModal('<h2>Nouvelle collection</h2><input id="col-n" class="tv-input" style="width:100%;margin-bottom:14px;" placeholder="Ex. Soirée Ciné"/><div class="row-gap" style="justify-content:flex-end;"><button class="btn-tonal btn-sm" data-modal-close="1">Annuler</button><button class="btn-primary btn-sm" id="col-s">Créer</button></div>', function (m) {
              m.querySelector('#col-s').onclick = function () {
                Store.createCollection(m.querySelector('#col-n').value);
                self.closeModal();
                self.render();
              };
            });
          } else if (act === 'category-more' && topRoute && topRoute.kind === 'category' && topRoute.catalog) {
            topRoute.loadingMore = true; self.render();
            try {
              var more = await Api.invoke('stremio_load_catalog_page', { addonKey: topRoute.addonKey, catalog: topRoute.catalog, skip: topRoute.skip });
              topRoute.items = topRoute.items.concat(more || []);
              topRoute.skip += (more || []).length;
              topRoute.canLoadMore = (more || []).length > 0;
            } catch (e) {}
            topRoute.loadingMore = false; self.render();
          }
        };
      });
    }
  };

  root.MonCloudiApp = App;
  document.addEventListener('DOMContentLoaded', function () { App.init(); });
})(window);
