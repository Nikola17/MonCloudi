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
    guideState: { accountId: null, channels: [], epg: {}, group: '', search: '', loading: false },
    sportsState: { leagues: [], events: [], league: 'all', loading: false, revealed: {} },
    calendarState: { view: 'agenda', episodes: [], followedCount: 0, loading: false, year: new Date().getFullYear(), month: new Date().getMonth(), selectedDate: null },
    cmdPaletteOpen: false,
    cmdPaletteQuery: '',
    cmdPaletteIdx: 0,
    cmdPaletteItems: [],
    lastBingeGroupBySeries: {},
    qrPollTimer: null,
    plexPollTimer: null,
    trackerPollTimer: null,
    reminderInterval: null,

    init: async function () {
      await Store.init();
      this.bindGlobalShortcuts();
      this.startReminderWatcher();
      if (Store.settings.askProfileAtStartup && (Store.settings.profiles || []).length >= 2) {
        this.openProfilesGate(false);
      }
      var start = Store.settings.startupScreen || 'home';
      if (['home', 'search', 'sports', 'calendar', 'library'].indexOf(start) >= 0) {
        this.tab = start;
      }
      this.render();
      this.startHeroTimer();
      await this.bootstrapData();
      if (start === 'guide') this.openGuide();
      else if (start === 'sports') this.loadSports(false);
      else if (start === 'calendar') this.loadCalendar(false);
    },

    bindGlobalShortcuts: function () {
      var self = this;
      document.addEventListener('keydown', function (ev) {
        var tag = document.activeElement ? document.activeElement.tagName : '';
        var isInput = tag === 'INPUT' || tag === 'TEXTAREA';

        // Global Command Palette (Ctrl+K)
        if ((ev.ctrlKey || ev.metaKey) && (ev.key === 'k' || ev.key === 'K')) {
          ev.preventDefault();
          if (self.cmdPaletteOpen) self.closeCommandPalette();
          else self.openCommandPalette();
          return;
        }
        if (self.cmdPaletteOpen) {
          if (ev.key === 'Escape') { ev.preventDefault(); self.closeCommandPalette(); return; }
          if (ev.key === 'ArrowDown') { ev.preventDefault(); self.moveCmdSelection(1); return; }
          if (ev.key === 'ArrowUp') { ev.preventDefault(); self.moveCmdSelection(-1); return; }
          if (ev.key === 'Enter') { ev.preventDefault(); self.executeSelectedCmd(); return; }
          return;
        }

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
          if (!isInput && (ev.key === 'g' || ev.key === 'G')) {
            if (P.session && P.session.isLive) { ev.preventDefault(); P.togglePanel('epg'); return; }
          }
          if (!isInput && (ev.key === 'l' || ev.key === 'L')) {
            if (P.session && P.session.isLive) { ev.preventDefault(); P.switchToLastChannel(); return; }
          }
          if (!isInput && (ev.key === 's' || ev.key === 'S' || ev.key === 'c' || ev.key === 'C')) {
            if (P.session && !P.session.isLive) { ev.preventDefault(); P.quickToggleSubtitles(); return; }
          }
          if (!isInput && (ev.key === 'z' || ev.key === 'Z')) { ev.preventDefault(); P.setSubDelay(P.subDelay - 0.1); self.toast('Décalage sous-titres : ' + (P.subDelay >= 0 ? '+' : '') + P.subDelay.toFixed(1) + ' s'); return; }
          if (!isInput && (ev.key === 'x' || ev.key === 'X')) { ev.preventDefault(); P.setSubDelay(P.subDelay + 0.1); self.toast('Décalage sous-titres : ' + (P.subDelay >= 0 ? '+' : '') + P.subDelay.toFixed(1) + ' s'); return; }
          if (!isInput && (ev.key === 'n' || ev.key === 'N')) {
            if (P.session && P.session.onNextEpisode) { ev.preventDefault(); P.session.onNextEpisode(false); return; }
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
        var kindUpper = String(ms.kind || 'PLEX').toUpperCase();
        var k = kindUpper === 'EMBY' ? 'emby' : (kindUpper === 'JELLYFIN' ? 'jellyfin' : 'plex');
        var lbl = k === 'plex' ? 'Plex · ' : (k === 'emby' ? 'Emby · ' : 'Jellyfin · ');
        list.push({ key: k + ':' + ms.id, kind: k, name: lbl + ms.name, account: ms });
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
        } else if (selected.kind === 'plex' || selected.kind === 'jellyfin' || selected.kind === 'emby') {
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
        var liveUrl = item.url;
        if (item.isStalker && item.stalkerCmd) {
          var stAcc = (Store.settings.iptvAccounts || []).find(function (a) { return a.id === item.accountId; });
          if (stAcc) {
            try {
              liveUrl = await Api.invoke('iptv_resolve_stalker_link', { account: stAcc, cmd: item.stalkerCmd });
            } catch (e) {
              this.toast('Stalker : ' + e);
            }
          }
        }
        var liveSrcs = [{ name: item.name, url: liveUrl }];
        if (item.fallbackUrl) liveSrcs.push({ name: item.name + ' (TS)', url: item.fallbackUrl });
        root.MonCloudiPlayer.open({ title: item.name, subtitle: item.group || item.apiName || 'Direct', isLive: true, channel: item, sources: liveSrcs });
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
      if (item.mediaKind === 'PLEX' || item.mediaKind === 'JELLYFIN' || item.mediaKind === 'EMBY') {
        var acc = (Store.settings.mediaServerAccounts || []).find(function (a) { return a.id === item.accountId; });
        if (acc) return await Api.invoke('media_server_load_streams', { account: acc, itemId: targetId || item.id });
      }
      if (item.url && item.url.indexOf('iptv://') === 0) {
        var u = targetId && /^https?:/i.test(targetId) ? targetId : item.directStreamUrl;
        return { streams: u ? [{ addonName: item.apiName, name: item.name, label: item.apiName + ' · ' + item.name, url: u, quality: 1080 }] : [], subtitles: [] };
      }
      return await Api.invoke('stremio_fetch_streams', { mediaType: item.type || 'movie', id: targetId || item.id });
    },

    playFromDetails: async function (route, mode, epData, epLabel, forcedIdx, isAutoNext) {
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
          nextFn = function (autoFlag) {
            self.playFromDetails(route, 'auto', nxt.directStreamUrl || nxt.id, 'S' + (nxt.season || 1) + 'E' + (nxt.episode || nxt.number || (epIdx + 2)), null, !!autoFlag);
          };
        }
        pickEpFn = function (idx) {
          var target = episodes[idx];
          if (!target) return;
          self.playFromDetails(route, 'auto', target.directStreamUrl || target.id, 'S' + (target.season || 1) + 'E' + (target.episode || target.number || (idx + 1)), null, false);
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

      var seriesKey = Api.itemKey(item.apiName, item.url);
      var isMovie = (item.type === 'movie') && episodes.length === 0;
      var director = '';
      if (isMovie && meta.director) {
        director = Array.isArray(meta.director) ? meta.director.filter(Boolean).slice(0, 2).join(', ') : String(meta.director).trim();
      }

      var makeSession = function (idx) {
        return {
          title: meta.name || item.name,
          subtitle: epLabel || item.apiName,
          director: director || null,
          isMovie: isMovie,
          item: item,
          episodeData: targetData,
          episodes: episodes,
          season: curSeason,
          episode: curEpisode,
          imdbId: imdbId,
          isLive: false,
          _isAutoNext: !!isAutoNext,
          sources: streams,
          initialSourceIndex: idx,
          subtitles: bundle.subtitles || [],
          skipSegments: bundle.skipSegments || [],
          onNextEpisode: nextFn,
          onPickEpisode: pickEpFn,
          onSourceUsed: function (src) {
            if (src && src.bingeGroup) {
              self.lastBingeGroupBySeries[seriesKey] = src.bingeGroup;
            }
          }
        };
      };

      if (typeof forcedIdx === 'number' && streams[forcedIdx] && streams[forcedIdx].url) {
        root.MonCloudiPlayer.open(makeSession(forcedIdx));
        return;
      }

      var playableIdx = -1;
      if (Store.settings.preferBingeGroup !== false && self.lastBingeGroupBySeries[seriesKey]) {
        var wantedBg = String(self.lastBingeGroupBySeries[seriesKey]).toLowerCase();
        playableIdx = streams.findIndex(function (s) {
          return !!s.url && s.bingeGroup && String(s.bingeGroup).toLowerCase() === wantedBg;
        });
      }
      if (playableIdx < 0) {
        playableIdx = streams.findIndex(function (s) { return !!s.url; });
      }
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

    ensureGuideDataLoaded: async function (force) {
      var accounts = (Store.settings.iptvAccounts || []).filter(function (a) { return a.enabled !== false; });
      if (!accounts.length) return;
      var acc = accounts[0];
      if (!force && this.guideState.channels && this.guideState.channels.length && this.guideState.accountId === acc.id) {
        return;
      }
      this.guideState.accountId = acc.id;
      this.guideState.loading = true;
      try {
        var bundle = await Api.invoke('iptv_load_account', { account: acc, force: !!force });
        this.guideState.channels = bundle.channels || [];
        this.guideState.loading = false;
        if (bundle.epgUrl) {
          this.guideState.epg = await Api.invoke('iptv_load_epg', { accountId: acc.id, epgUrl: bundle.epgUrl, force: !!force });
        }
      } catch (e) {
        this.guideState.loading = false;
      }
    },

    openGuide: async function (force) {
      if (!this.stack.length || this.stack[this.stack.length - 1].kind !== 'tvguide') {
        this.stack.push({ kind: 'tvguide' });
      }
      var accounts = (Store.settings.iptvAccounts || []).filter(function (a) { return a.enabled !== false; });
      if (!accounts.length) { this.render(); return; }
      this.guideState.loading = true;
      this.render();
      await this.ensureGuideDataLoaded(!!force);
      this.render();
    },

    loadSports: async function (force) {
      this.sportsState.loading = true;
      this.render();
      try {
        if (!this.sportsState.leagues.length) {
          this.sportsState.leagues = await Api.invoke('sports_get_leagues');
        }
        var lg = (this.sportsState.league && this.sportsState.league !== 'all' && this.sportsState.league !== 'favorites') ? this.sportsState.league : null;
        this.sportsState.events = await Api.invoke('sports_get_scoreboard', { league: lg, force: !!force });
      } catch (e) {
        this.toast('Sports ESPN : ' + e);
      } finally {
        this.sportsState.loading = false;
        this.render();
      }
    },

    loadCalendar: async function (force) {
      this.calendarState.loading = true;
      this.render();
      try {
        var res = await Api.invoke('calendar_get_upcoming', {
          profileId: Store.settings.currentProfile || 'default',
          daysBack: 7,
          daysAhead: 60,
          force: !!force
        });
        this.calendarState.episodes = (res && res.episodes) || [];
        this.calendarState.followedCount = (res && res.followedCount) || 0;
      } catch (e) {
        this.toast('Calendrier : ' + e);
      } finally {
        this.calendarState.loading = false;
        this.render();
      }
    },

    startReminderWatcher: function () {
      var self = this;
      if (this.reminderInterval) clearInterval(this.reminderInterval);
      this.reminderInterval = setInterval(function () {
        var now = Date.now();
        var rems = Store.settings.programReminders || [];
        for (var i = 0; i < rems.length; i++) {
          var r = rems[i];
          if (!r || r.notified) continue;
          if (r.startMs && r.startMs <= now + 60000 && r.startMs >= now - 15 * 60000) {
            Store.markReminderNotified(r.id);
            self.showReminderAlert(r);
            break;
          }
        }
      }, 30000);
    },

    showReminderAlert: function (rem) {
      var self = this;
      var existing = document.getElementById('active-reminder-banner');
      if (existing) existing.remove();
      var div = document.createElement('div');
      div.id = 'active-reminder-banner';
      div.className = 'reminder-banner';
      div.innerHTML =
        '<div style="font-weight:700;font-size:15px;margin-bottom:4px;">🔔 Rappel : ' + esc(rem.title) + '</div>' +
        '<div class="muted" style="font-size:13px;margin-bottom:12px;">' + esc(rem.channelName || 'En direct') + ' commence maintenant !</div>' +
        '<div class="row-gap">' +
          (rem.channelUrl ? '<button class="btn-primary btn-sm" id="rem-watch-now">▶ Regarder</button>' : '') +
          '<button class="btn-glass btn-sm" id="rem-dismiss">Fermer</button>' +
        '</div>';
      document.body.appendChild(div);
      var w = div.querySelector('#rem-watch-now');
      if (w) {
        w.onclick = function () {
          div.remove();
          self.openItem({ type: 'live', name: rem.channelName || rem.title, group: rem.title, url: rem.channelUrl }, true);
        };
      }
      div.querySelector('#rem-dismiss').onclick = function () { div.remove(); };
      setTimeout(function () { if (div.parentNode) div.remove(); }, 20000);
    },

    // =========================================================================
    // Command Palette (Ctrl+K) — Fuzzy search across views, settings, library, recent, IPTV & global search
    // =========================================================================
    openCommandPalette: function () {
      this.cmdPaletteOpen = true;
      this.cmdPaletteQuery = '';
      this.cmdPaletteIdx = 0;
      if (root.MonCloudiPlayer && root.MonCloudiPlayer.active) root.MonCloudiPlayer.syncMpvBounds();
      this.renderCommandPalette(true);
    },

    closeCommandPalette: function () {
      this.cmdPaletteOpen = false;
      var rootEl = document.getElementById('cmd-palette-root');
      if (rootEl) { rootEl.classList.add('hidden'); rootEl.innerHTML = ''; }
      if (root.MonCloudiPlayer && root.MonCloudiPlayer.active) root.MonCloudiPlayer.syncMpvBounds();
    },

    buildCommandPaletteCandidates: function (query) {
      var self = this;
      var q = String(query || '').trim();
      var ql = q.toLowerCase();
      var items = [];

      var fuzzyScore = function (text) {
        if (!ql) return 1;
        var t = String(text || '').toLowerCase();
        var idx = t.indexOf(ql);
        if (idx === 0) return 120;
        if (idx > 0) return 90 - Math.min(40, idx);
        // Subsequence match
        var qi = 0;
        for (var i = 0; i < t.length && qi < ql.length; i++) {
          if (t[i] === ql[qi]) qi++;
        }
        return qi === ql.length ? 45 : 0;
      };

      var push = function (cat, title, sub, run) {
        var sc = fuzzyScore(title + ' ' + (sub || '') + ' ' + cat);
        if (sc > 0) items.push({ cat: cat, title: title, sub: sub || '', score: sc, run: run });
      };

      // Views
      push('Vue', 'Accueil', 'Catalogues & Hero', function () { self.stack = []; self.tab = 'home'; self.render(); });
      push('Vue', 'Sports Mode', 'Scores ESPN en direct & chaînes IPTV', function () { self.stack = []; self.tab = 'sports'; self.loadSports(false); });
      push('Vue', 'Calendrier des sorties', 'Prochains épisodes de vos séries suivies', function () { self.stack = []; self.tab = 'calendar'; self.loadCalendar(false); });
      push('Vue', 'Guide TV Pro', 'Chaînes IPTV, EPG, Replay & Radio', function () { self.openGuide(false); });
      push('Vue', 'Recherche', 'Recherche unifiée addons + IPTV', function () { self.stack = []; self.tab = 'search'; self.render(); });
      push('Vue', 'Bibliothèque', 'Favoris, Historique, Collections, Stats', function () { self.stack = []; self.tab = 'library'; self.render(); });
      push('Vue', 'Addons', 'Stremio, IPTV, Plex, Jellyfin, Emby, .cs3', function () { self.stack = []; self.tab = 'addons'; self.render(); });
      push('Paramètres', 'Paramètres · Général', 'Langue, Écran de démarrage, Caches', function () { self.stack = [{ kind: 'settings-sub', page: 'general' }]; self.render(); });
      push('Paramètres', 'Paramètres · Lecteur', 'Tampon réseau, Binge Group, Shaders, Qualité', function () { self.stack = [{ kind: 'settings-sub', page: 'player' }]; self.render(); });
      push('Paramètres', 'Paramètres · Sous-titres et Audio', 'Apparence, Langues, OpenSubtitles', function () { self.stack = [{ kind: 'settings-sub', page: 'subtitles' }]; self.render(); });
      push('Paramètres', 'Paramètres · Disposition', 'Thèmes AMOLED, Couleurs, Hero', function () { self.stack = [{ kind: 'settings-sub', page: 'layout' }]; self.render(); });
      push('Paramètres', 'Paramètres · Mises à jour & Synchro LAN', 'Canal Stable/Bêta, Code 6 chiffres, QR Web Setup', function () { self.stack = [{ kind: 'settings-sub', page: 'updates' }]; self.render(); });
      push('Paramètres', 'Paramètres · Comptes & Trackers', 'Profils, Trakt, Simkl, TMDB', function () { self.stack = [{ kind: 'settings-sub', page: 'accounts' }]; self.render(); });

      // Quick actions
      push('Action', 'Générer un code de synchro LAN (6 chiffres)', 'Partager vos comptes sur le Wi-Fi local', function () { self.openLanCreateCodeModal(); });
      push('Action', 'Configuration Web Mobile (QR /setup)', 'Éditer vos playlists depuis votre téléphone', function () { self.openLanWebSetupModal(); });
      push('Action', 'Basculer Anti-spoiler Sports', Store.settings.sportsAntiSpoiler ? 'Actuellement actif' : 'Actuellement désactivé', async function () { await Store.updateSettings({ sportsAntiSpoiler: !Store.settings.sportsAntiSpoiler }); self.toast('Anti-spoiler ' + (Store.settings.sportsAntiSpoiler ? 'activé' : 'désactivé')); self.render(); });
      push('Action', 'Basculer Mode nuit audio', 'Compresse les pics sonores', async function () { await Store.updateSettings({ nightAudioMode: !Store.settings.nightAudioMode }); self.toast('Mode nuit audio ' + (Store.settings.nightAudioMode ? 'activé' : 'désactivé')); self.render(); });
      push('Action', 'Changer de profil (« Qui regarde ? »)', Store.getProfile().name, function () { self.openProfilesGate(true); });

      // Library (Favorites & History)
      (Store.library.favorites || []).slice(0, 40).forEach(function (it) {
        push('Favori', it.name, it.apiName || it.type, function () { self.openItem(it, false); });
      });
      (Store.library.history || []).slice(0, 25).forEach(function (h) {
        if (h && h.item) push('Récent', h.item.name, h.episodeLabel || h.item.apiName, function () { self.openItem(h.item, false); });
      });

      // Home catalog items
      var seenHome = {};
      (this.homeSections || []).forEach(function (sec) {
        (sec.items || []).slice(0, 20).forEach(function (it) {
          if (it && it.name && !seenHome[it.url]) {
            seenHome[it.url] = true;
            push('Catalogue', it.name, sec.title, function () { self.openItem(it, false); });
          }
        });
      });

      // Loaded IPTV channels
      (this.guideState.channels || []).slice(0, 300).forEach(function (ch) {
        if (ch && ch.name) {
          push(ch.isRadio ? 'Radio' : 'TV Direct', ch.name, ch.group || ch.apiName, function () { self.openItem(ch, true); });
        }
      });

      items.sort(function (a, b) { return b.score - a.score; });
      items = items.slice(0, 24);

      if (q) {
        items.push({
          cat: 'Recherche globale',
          title: 'Rechercher « ' + q + ' » dans tous les addons',
          sub: 'Stremio + IPTV + CloudStream',
          score: 1,
          run: function () { self.stack = []; self.tab = 'search'; self.runSearch(q); }
        });
      }
      return items;
    },

    renderCommandPalette: function (focusInput) {
      var self = this;
      var rootEl = document.getElementById('cmd-palette-root');
      if (!rootEl) return;
      rootEl.classList.remove('hidden');
      this.cmdPaletteItems = this.buildCommandPaletteCandidates(this.cmdPaletteQuery);
      if (this.cmdPaletteIdx >= this.cmdPaletteItems.length) this.cmdPaletteIdx = 0;

      rootEl.innerHTML =
        '<div class="cmd-palette-box">' +
          '<div class="cmd-palette-head">' +
            '<span style="font-size:18px;opacity:0.75;">⌘</span>' +
            '<input id="cmd-palette-in" class="cmd-palette-input" type="text" placeholder="Aller à une vue, chaîne IPTV, favori, paramètre ou rechercher…" value="' + esc(this.cmdPaletteQuery) + '"/>' +
            '<span class="cmd-kbd-hint">ESC</span>' +
          '</div>' +
          '<div class="cmd-palette-list">' +
            (this.cmdPaletteItems.length
              ? this.cmdPaletteItems.map(function (it, idx) {
                  return '<button class="cmd-palette-item' + (idx === self.cmdPaletteIdx ? ' selected' : '') + '" data-cmd-idx="' + idx + '">' +
                    '<div style="min-width:0;"><div style="font-weight:600;font-size:14.5px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;">' + esc(it.title) + '</div>' +
                    (it.sub ? '<div class="muted" style="font-size:12px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;">' + esc(it.sub) + '</div>' : '') + '</div>' +
                    '<span class="cmd-palette-cat">' + esc(it.cat) + '</span>' +
                  '</button>';
                }).join('')
              : '<p class="muted" style="padding:20px;text-align:center;">Aucun résultat</p>') +
          '</div>' +
        '</div>';

      rootEl.onclick = function (ev) { if (ev.target === rootEl) self.closeCommandPalette(); };
      var inp = rootEl.querySelector('#cmd-palette-in');
      if (inp) {
        if (focusInput) { inp.focus(); inp.selectionStart = inp.selectionEnd = inp.value.length; }
        inp.oninput = function () {
          self.cmdPaletteQuery = this.value;
          self.cmdPaletteIdx = 0;
          self.renderCommandPalette(true);
        };
      }
      rootEl.querySelectorAll('[data-cmd-idx]').forEach(function (b) {
        b.onclick = function () {
          self.cmdPaletteIdx = parseInt(this.getAttribute('data-cmd-idx'), 10) || 0;
          self.executeSelectedCmd();
        };
      });
    },

    moveCmdSelection: function (delta) {
      if (!this.cmdPaletteItems.length) return;
      this.cmdPaletteIdx = (this.cmdPaletteIdx + delta + this.cmdPaletteItems.length) % this.cmdPaletteItems.length;
      this.renderCommandPalette(true);
    },

    executeSelectedCmd: function () {
      var target = this.cmdPaletteItems[this.cmdPaletteIdx];
      this.closeCommandPalette();
      if (target && target.run) target.run();
    },

    openProviderPickerModal: function () {
      var self = this;
      var providers = this.getHomeProviders();
      var selected = this.getSelectedProvider(providers);
      var html = '<h2>Fournisseur</h2>' +
        providers.map(function (pr) {
          var isSel = selected && pr.key === selected.key;
          var cls = pr.kind === 'iptv' ? 'tag-iptv' : (pr.kind === 'plex' ? 'tag-plex' : ((pr.kind === 'jellyfin' || pr.kind === 'emby') ? 'tag-jf' : (pr.kind === 'cs3' ? 'tag-bridge' : 'tag-stremio')));
          var lbl = pr.kind === 'iptv' ? 'IPTV' : (pr.kind === 'plex' ? 'Plex' : (pr.kind === 'emby' ? 'Emby' : (pr.kind === 'jellyfin' ? 'Jellyfin' : (pr.kind === 'cs3' ? 'CloudStream' : 'Stremio'))));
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
        '<select id="ip-kind" class="tv-input" style="width:100%;margin-bottom:8px;">' +
          '<option value="XTREAM">Xtream Codes (Serveur + Identifiants)</option>' +
          '<option value="M3U">Playlist M3U / M3U8</option>' +
          '<option value="STALKER">Portail Stalker / Ministra (Adresse MAC)</option>' +
        '</select>' +
        '<input id="ip-name" class="tv-input" style="width:100%;margin-bottom:8px;" placeholder="Nom (ex. Mon IPTV)" />' +
        '<input id="ip-url" class="tv-input" style="width:100%;margin-bottom:8px;" placeholder="Serveur Xtream, lien M3U ou portail Stalker (/c/)" />' +
        '<input id="ip-user" class="tv-input" style="width:100%;margin-bottom:8px;" placeholder="Identifiant (Xtream)" />' +
        '<input id="ip-pass" class="tv-input" style="width:100%;margin-bottom:8px;" type="password" placeholder="Mot de passe (Xtream)" />' +
        '<input id="ip-mac" class="tv-input" style="width:100%;margin-bottom:16px;" placeholder="Adresse MAC (Stalker, ex. 00:1A:79:12:34:56)" />' +
        '<div class="row-gap" style="justify-content:flex-end;"><button class="btn-tonal btn-sm" data-modal-close="1">Annuler</button><button class="btn-primary btn-sm" id="ip-save">Enregistrer</button></div>',
        function (m) {
          m.querySelector('#ip-save').onclick = async function () {
            var kind = m.querySelector('#ip-kind').value || 'XTREAM';
            var u = m.querySelector('#ip-user').value.trim();
            var mac = m.querySelector('#ip-mac').value.trim();
            if (kind === 'STALKER' && !mac) { self.toast('Indiquez une adresse MAC pour Stalker'); return; }
            var acc = { id: 'iptv_' + Date.now(), name: m.querySelector('#ip-name').value.trim() || ('IPTV ' + kind), kind: kind, url: m.querySelector('#ip-url').value.trim(), username: u, password: m.querySelector('#ip-pass').value.trim(), macAddress: mac, epgUrl: '', hiddenKeywords: '', enabled: true };
            var next = (Store.settings.iptvAccounts || []).concat([acc]);
            await Store.updateSettings({ iptvAccounts: next });
            self.closeModal();
            self.toast('Compte IPTV (' + kind + ') ajouté');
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
        '<select id="jf-kind" class="tv-input" style="width:100%;margin-bottom:8px;">' +
          '<option value="JELLYFIN">Jellyfin</option>' +
          '<option value="EMBY">Emby</option>' +
        '</select>' +
        '<input id="jf-url" class="tv-input" style="width:100%;margin-bottom:8px;" placeholder="http://192.168.1.x:8096" />' +
        '<input id="jf-user" class="tv-input" style="width:100%;margin-bottom:8px;" placeholder="Nom d’utilisateur" />' +
        '<input id="jf-pass" class="tv-input" style="width:100%;margin-bottom:16px;" type="password" placeholder="Mot de passe" />' +
        '<div class="row-gap" style="justify-content:flex-end;"><button class="btn-tonal btn-sm" data-modal-close="1">Annuler</button><button class="btn-primary btn-sm" id="jf-go">Connecter</button></div>',
        function (m) {
          m.querySelector('#jf-go').onclick = async function () {
            try {
              var kind = m.querySelector('#jf-kind').value || 'JELLYFIN';
              var cmd = kind === 'EMBY' ? 'emby_login' : 'jellyfin_login';
              var acc = await Api.invoke(cmd, { serverUrl: m.querySelector('#jf-url').value, username: m.querySelector('#jf-user').value, password: m.querySelector('#jf-pass').value });
              await Store.updateSettings({ mediaServerAccounts: (Store.settings.mediaServerAccounts || []).concat([acc]) });
              self.closeModal();
              self.toast((kind === 'EMBY' ? 'Emby' : 'Jellyfin') + ' connecté !');
              self.render();
            } catch (e) { self.toast('Erreur : ' + e); }
          };
        }
      );
    },

    openTrackerPairModal: function (provider) {
      var self = this;
      var isSimkl = provider === 'simkl';
      var label = isSimkl ? 'Simkl' : 'Trakt.tv';
      if (this.trackerPollTimer) { clearInterval(this.trackerPollTimer); this.trackerPollTimer = null; }
      var savedId = isSimkl ? (Store.settings.simklClientId || '') : (Store.settings.traktClientId || '');
      var savedSecret = isSimkl ? '' : (Store.settings.traktClientSecret || '');
      var devUrl = isSimkl ? 'https://simkl.com/settings/developer' : 'https://trakt.tv/oauth/applications';

      var startDeviceFlow = async function (cid, csec) {
        self.openModal('<h2>Associer ' + label + '</h2><div class="message-box" style="padding:20px 0;"><div class="spinner"></div><p style="margin-top:12px;">Création du code d’appareil…</p></div>');
        try {
          var sess = isSimkl
            ? await Api.invoke('simkl_device_code', { clientId: cid })
            : await Api.invoke('trakt_device_code', { clientId: cid, clientSecret: csec });
          self.openModal(
            '<h2>Associer ' + label + '</h2><div style="text-align:center;">' +
              '<div class="qr-code-box">' + sess.qrSvg + '</div><br/>' +
              '<div class="link-code-big">' + esc(sess.userCode) + '</div>' +
              '<p class="muted" style="margin:10px 0 16px 0;">Ouvrez <strong>' + esc(sess.verificationUrl) + '</strong> et saisissez ce code.</p>' +
              '<button class="btn-tonal btn-sm" data-modal-close="1">Annuler</button>' +
            '</div>'
          );
          var intervalMs = Math.max(3, sess.interval || 5) * 1000;
          self.trackerPollTimer = setInterval(async function () {
            try {
              var acc = isSimkl
                ? await Api.invoke('simkl_device_poll', { userCode: sess.userCode, clientId: cid })
                : await Api.invoke('trakt_device_poll', { deviceCode: sess.deviceCode, clientId: cid, clientSecret: csec });
              if (acc && acc.accessToken) {
                clearInterval(self.trackerPollTimer); self.trackerPollTimer = null;
                Store.settings = await Api.invoke('get_settings');
                self.closeModal();
                self.toast(label + ' connecté (' + (acc.username || label) + ') !');
                self.render();
              }
            } catch (e) {
              clearInterval(self.trackerPollTimer); self.trackerPollTimer = null;
              self.toast(label + ' : ' + e);
              self.closeModal();
            }
          }, intervalMs);
        } catch (e) {
          self.toast(label + ' : ' + e);
          self.closeModal();
        }
      };

      this.openModal(
        '<h2>Identifiants API ' + label + '</h2>' +
        '<p class="muted" style="margin-bottom:12px;font-size:13.5px;">Créez gratuitement une application personnelle sur <strong>' + esc(devUrl) + '</strong> puis collez vos clés ci-dessous (enregistrées localement uniquement).</p>' +
        '<input id="trk-cid" class="tv-input" style="width:100%;margin-bottom:10px;" value="' + esc(savedId) + '" placeholder="Client ID ' + label + '" />' +
        (isSimkl ? '' : '<input id="trk-csec" class="tv-input" style="width:100%;margin-bottom:14px;" type="password" value="' + esc(savedSecret) + '" placeholder="Client Secret Trakt" />') +
        '<div class="row-gap" style="justify-content:flex-end;">' +
          '<button class="btn-tonal btn-sm" data-modal-close="1">Annuler</button>' +
          '<button class="btn-primary btn-sm" id="trk-go">Générer le code QR</button>' +
        '</div>',
        function (m) {
          m.querySelector('#trk-go').onclick = async function () {
            var cid = (m.querySelector('#trk-cid').value || '').trim();
            var csec = isSimkl ? '' : ((m.querySelector('#trk-csec').value || '').trim());
            if (!cid) { self.toast('Veuillez renseigner votre Client ID ' + label); return; }
            if (!isSimkl && !csec) { self.toast('Veuillez renseigner votre Client Secret Trakt'); return; }
            if (isSimkl) await Store.updateSettings({ simklClientId: cid });
            else await Store.updateSettings({ traktClientId: cid, traktClientSecret: csec });
            startDeviceFlow(cid, csec);
          };
        }
      );
    },

    openLanCreateCodeModal: async function () {
      var self = this;
      this.openModal('<h2>Code de synchro LAN</h2><div class="message-box" style="padding:20px 0;"><div class="spinner"></div></div>');
      try {
        var res = await Api.invoke('companion_create_sync_code');
        this.openModal(
          '<h2>Synchronisation LAN chiffrée</h2><div style="text-align:center;">' +
            '<div class="qr-code-box">' + res.qrSvg + '</div><br/>' +
            '<div class="link-code-big">' + esc(res.code) + '</div>' +
            '<p class="muted" style="margin:10px 0 6px 0;">Adresse LAN : <strong>' + esc(res.host) + '</strong></p>' +
            '<p class="muted" style="font-size:12.5px;margin-bottom:16px;">Code à usage unique valable 10 minutes (chiffré AES-256-GCM / PBKDF2 sur réseau local uniquement).</p>' +
            '<button class="btn-tonal btn-sm" data-modal-close="1">Fermer</button>' +
          '</div>'
        );
      } catch (e) {
        this.toast('Synchro LAN : ' + e);
        this.closeModal();
      }
    },

    openLanRedeemCodeModal: function () {
      var self = this;
      this.openModal(
        '<h2>Importer via code LAN (6 chiffres)</h2>' +
        '<p class="muted" style="margin-bottom:12px;">Saisissez l’adresse IP:port et le code à 6 chiffres affichés sur l’autre appareil MonCloudi.</p>' +
        '<input id="lan-host" class="tv-input" style="width:100%;margin-bottom:8px;" placeholder="192.168.1.25:8787" />' +
        '<input id="lan-code" class="tv-input" style="width:100%;margin-bottom:16px;" maxlength="6" placeholder="Code à 6 chiffres (ex. 482915)" />' +
        '<div class="row-gap" style="justify-content:flex-end;"><button class="btn-tonal btn-sm" data-modal-close="1">Annuler</button><button class="btn-primary btn-sm" id="lan-go">Synchroniser</button></div>',
        function (m) {
          m.querySelector('#lan-go').onclick = async function () {
            try {
              var res = await Api.invoke('companion_redeem_sync_code', { host: m.querySelector('#lan-host').value, code: m.querySelector('#lan-code').value });
              if (res && res.settings) Store.settings = res.settings;
              Store.applyTheme();
              self.closeModal();
              self.toast('Comptes & réglages synchronisés via LAN !');
              await self.bootstrapData();
            } catch (e) { self.toast('Erreur LAN : ' + e); }
          };
        }
      );
    },

    openLanWebSetupModal: async function () {
      this.openModal('<h2>Configuration Web Mobile</h2><div class="message-box" style="padding:20px 0;"><div class="spinner"></div></div>');
      try {
        var info = await Api.invoke('companion_info');
        this.openModal(
          '<h2>Configuration Web sur téléphone (/setup)</h2><div style="text-align:center;">' +
            '<div class="qr-code-box">' + info.setupQrSvg + '</div>' +
            '<p style="margin:10px 0 6px 0;word-break:break-all;font-size:13.5px;"><strong>' + esc(info.setupUrl) + '</strong></p>' +
            '<p class="muted" style="font-size:12.5px;margin-bottom:16px;">Scannez ce QR code avec votre smartphone connecté au même Wi-Fi pour ajouter vos playlists IPTV (Xtream/M3U/Stalker) et addons Stremio.</p>' +
            '<button class="btn-tonal btn-sm" data-modal-close="1">Fermer</button>' +
          '</div>'
        );
      } catch (e) {
        this.toast('Serveur Web Setup : ' + e);
        this.closeModal();
      }
    },

    openFavoriteTeamsModal: function () {
      var self = this;
      var renderInner = function () {
        var teams = Store.settings.favoriteTeams || [];
        return '<h2>★ Mes Équipes Favorites</h2>' +
          '<div style="display:flex;flex-wrap:wrap;gap:6px;margin-bottom:14px;">' +
            (teams.length
              ? teams.map(function (t) { return '<button class="pill active" data-rm-team="' + esc(t) + '">' + esc(t) + ' ✕</button>'; }).join('')
              : '<p class="muted">Aucune équipe enregistrée.</p>') +
          '</div>' +
          '<div style="display:flex;gap:8px;margin-bottom:14px;">' +
            '<input id="team-add-in" class="tv-input" style="padding:8px 12px;font-size:14px;" placeholder="Ex. PSG, Real Madrid, Lakers, Ferrari…"/>' +
            '<button class="btn-primary btn-sm" id="team-add-btn">Ajouter</button>' +
          '</div>' +
          '<div style="text-align:right;"><button class="btn-tonal btn-sm" data-modal-close="1">Fermer</button></div>';
      };
      var mount = function (m) {
        m.querySelectorAll('[data-rm-team]').forEach(function (b) {
          b.onclick = async function () {
            await Store.toggleFavoriteTeam(this.getAttribute('data-rm-team'));
            self.openModal(renderInner(), mount);
            self.render();
          };
        });
        m.querySelector('#team-add-btn').onclick = async function () {
          var v = m.querySelector('#team-add-in').value.trim();
          if (!v) return;
          await Store.toggleFavoriteTeam(v);
          self.openModal(renderInner(), mount);
          self.render();
        };
      };
      this.openModal(renderInner(), mount);
    },

    openManageIptvCategoriesModal: function () {
      var self = this;
      var allGroups = [];
      (this.guideState.channels || []).forEach(function (c) {
        if (!c.isRadio && c.group && allGroups.indexOf(c.group) < 0) allGroups.push(c.group);
      });
      var renderInner = function () {
        var pinned = Store.settings.pinnedIptvCategories || [];
        var hidden = Store.settings.hiddenIptvCategories || [];
        var custom = Store.settings.customChannelGroups || {};
        var cNames = Object.keys(custom);
        return '<h2>Catégories IPTV & Groupes personnalisés</h2>' +
          '<h4 style="margin:8px 0;">Groupes personnalisés</h4>' +
          '<div style="margin-bottom:10px;">' +
            (cNames.length
              ? cNames.map(function (n) {
                  return '<div class="stream-item" style="padding:8px 12px;"><span>📁 ' + esc(n) + ' (' + (custom[n] || []).length + ' chaîne(s))</span><button class="btn-danger btn-sm" data-del-cg="' + esc(n) + '">Supprimer</button></div>';
                }).join('')
              : '<p class="muted" style="font-size:13px;margin-bottom:8px;">Aucun groupe personnalisé.</p>') +
          '</div>' +
          '<div style="display:flex;gap:8px;margin-bottom:16px;"><input id="new-cg-in" class="tv-input" style="padding:8px 12px;font-size:14px;" placeholder="Nouveau groupe (ex. Soirée Foot)"/><button class="btn-primary btn-sm" id="new-cg-btn">Créer</button></div>' +
          '<h4 style="margin:8px 0;">Épingler ou masquer des catégories</h4>' +
          '<div style="max-height:240px;overflow-y:auto;">' +
            allGroups.slice(0, 80).map(function (g) {
              var isP = pinned.indexOf(g) >= 0;
              var isH = hidden.indexOf(g) >= 0;
              return '<div class="stream-item" style="padding:7px 10px;"><span style="flex:1;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;">' + esc(g) + '</span><div class="row-gap">' +
                '<button class="btn-tonal btn-sm" style="padding:4px 9px;font-size:12px;' + (isP ? 'background:var(--primary);' : '') + '" data-pin-cat="' + esc(g) + '">' + (isP ? '📌 Épinglée' : 'Épingler') + '</button>' +
                '<button class="btn-tonal btn-sm" style="padding:4px 9px;font-size:12px;' + (isH ? 'background:rgba(229,72,77,0.3);' : '') + '" data-hide-cat="' + esc(g) + '">' + (isH ? 'Masquée' : 'Masquer') + '</button>' +
              '</div></div>';
            }).join('') +
          '</div>' +
          '<div style="text-align:right;margin-top:12px;"><button class="btn-tonal btn-sm" data-modal-close="1">Fermer</button></div>';
      };
      var mount = function (m) {
        m.querySelector('#new-cg-btn').onclick = async function () {
          var v = m.querySelector('#new-cg-in').value.trim();
          if (!v) return;
          await Store.createCustomChannelGroup(v);
          self.openModal(renderInner(), mount);
          self.render();
        };
        m.querySelectorAll('[data-del-cg]').forEach(function (b) {
          b.onclick = async function () { await Store.deleteCustomChannelGroup(this.getAttribute('data-del-cg')); self.openModal(renderInner(), mount); self.render(); };
        });
        m.querySelectorAll('[data-pin-cat]').forEach(function (b) {
          b.onclick = async function () { await Store.togglePinnedCategory(this.getAttribute('data-pin-cat')); self.openModal(renderInner(), mount); self.render(); };
        });
        m.querySelectorAll('[data-hide-cat]').forEach(function (b) {
          b.onclick = async function () { await Store.toggleHiddenCategory(this.getAttribute('data-hide-cat')); self.openModal(renderInner(), mount); self.render(); };
        });
      };
      this.openModal(renderInner(), mount);
    },

    openChannelGroupPickerModal: function (channelUrl, channelName) {
      var self = this;
      var renderInner = function () {
        var custom = Store.settings.customChannelGroups || {};
        var names = Object.keys(custom);
        return '<h2>Groupes — ' + esc(channelName) + '</h2>' +
          (names.length
            ? names.map(function (n) {
                var inside = (custom[n] || []).indexOf(channelUrl) >= 0;
                return '<button class="stream-item" style="' + (inside ? 'border-color:var(--primary);background:var(--primary-soft);' : '') + '" data-tog-ch-cg="' + esc(n) + '"><span>📁 ' + esc(n) + '</span><span>' + (inside ? '✓ Inclus' : '+ Ajouter') + '</span></button>';
              }).join('')
            : '<p class="muted" style="margin-bottom:10px;">Créez un groupe personnalisé ci-dessous.</p>') +
          '<div style="display:flex;gap:8px;margin-top:12px;"><input id="q-cg-name" class="tv-input" style="padding:8px 12px;font-size:14px;" placeholder="Nouveau groupe…"/><button class="btn-primary btn-sm" id="q-cg-add">Créer</button></div>' +
          '<div style="text-align:right;margin-top:12px;"><button class="btn-tonal btn-sm" data-modal-close="1">Fermer</button></div>';
      };
      var mount = function (m) {
        m.querySelectorAll('[data-tog-ch-cg]').forEach(function (b) {
          b.onclick = async function () {
            await Store.toggleChannelInGroup(this.getAttribute('data-tog-ch-cg'), channelUrl);
            self.openModal(renderInner(), mount);
            self.render();
          };
        });
        m.querySelector('#q-cg-add').onclick = async function () {
          var n = m.querySelector('#q-cg-name').value.trim();
          if (!n) return;
          await Store.createCustomChannelGroup(n);
          await Store.toggleChannelInGroup(n, channelUrl);
          self.openModal(renderInner(), mount);
          self.render();
        };
      };
      this.openModal(renderInner(), mount);
    },

    openRemindersModal: function () {
      var self = this;
      var renderInner = function () {
        var list = Store.settings.programReminders || [];
        return '<h2>🔔 Rappels programmés (' + list.length + ')</h2>' +
          (list.length
            ? list.map(function (r) {
                var dt = r.startMs ? new Date(r.startMs).toLocaleString('fr-FR', { weekday: 'short', day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' }) : '';
                return '<div class="stream-item"><div><div style="font-weight:600;">' + esc(r.title) + '</div><div class="muted" style="font-size:12px;">' + esc(r.channelName) + ' · ' + esc(dt) + '</div></div><button class="btn-danger btn-sm" data-del-rem="' + esc(r.id) + '">Retirer</button></div>';
              }).join('')
            : '<p class="muted" style="margin-bottom:14px;">Aucun rappel actif. Cliquez sur un programme à venir dans le Guide TV ou Sports Mode pour créer un rappel.</p>') +
          '<div style="text-align:right;margin-top:12px;"><button class="btn-tonal btn-sm" data-modal-close="1">Fermer</button></div>';
      };
      var mount = function (m) {
        m.querySelectorAll('[data-del-rem]').forEach(function (b) {
          b.onclick = async function () {
            await Store.toggleReminder({ id: this.getAttribute('data-del-rem') });
            self.openModal(renderInner(), mount);
            self.render();
          };
        });
      };
      this.openModal(renderInner(), mount);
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
      if (this.trackerPollTimer) { clearInterval(this.trackerPollTimer); this.trackerPollTimer = null; }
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
        else if (this.tab === 'sports') stageHtml = UI.renderSports(this);
        else if (this.tab === 'calendar') stageHtml = UI.renderCalendar(this);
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
        el.onclick = function () {
          var nextTab = this.getAttribute('data-tab');
          self.stack = [];
          self.tab = nextTab;
          if (nextTab === 'sports') self.loadSports(false);
          else if (nextTab === 'calendar') self.loadCalendar(false);
          else self.render();
        };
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
      var gsi = appEl.querySelector('#guide-search-input');
      if (gsi) {
        gsi.oninput = function () {
          self.guideState.search = this.value;
          self.render();
          var again = document.getElementById('guide-search-input');
          if (again) { again.focus(); again.selectionStart = again.selectionEnd = again.value.length; }
        };
      }
      appEl.querySelectorAll('[data-play-channel]').forEach(function (el) {
        el.onclick = function () {
          var filtered = self._lastFilteredChannels || [];
          var ch = filtered[parseInt(this.getAttribute('data-play-channel'), 10) || 0];
          if (ch) self.openItem(ch, true);
        };
      });
      appEl.querySelectorAll('[data-ch-fav]').forEach(function (el) {
        el.onclick = function (ev) {
          ev.stopPropagation();
          var added = Store.toggleChannelFavorite(this.getAttribute('data-ch-fav'));
          self.toast(added ? 'Chaîne ajoutée aux favoris' : 'Chaîne retirée des favoris');
          self.render();
        };
      });
      appEl.querySelectorAll('[data-ch-group-pick]').forEach(function (el) {
        el.onclick = function (ev) {
          ev.stopPropagation();
          self.openChannelGroupPickerModal(this.getAttribute('data-ch-group-pick'), this.getAttribute('data-ch-name'));
        };
      });
      appEl.querySelectorAll('[data-catchup]').forEach(function (el) {
        el.onclick = async function () {
          try {
            var info = JSON.parse(this.getAttribute('data-catchup'));
            var acc = (Store.settings.iptvAccounts || []).find(function (a) { return a.id === info.accountId; });
            if (!acc) return;
            var url = await Api.invoke('iptv_build_catchup_url', { account: acc, streamId: String(info.streamId), startMs: info.startMs, durationMin: info.durationMin });
            root.MonCloudiPlayer.open({ title: info.title || info.channelName, subtitle: 'Replay · ' + info.channelName, isLive: false, isMovie: false, sources: [{ name: 'Replay · ' + info.channelName, url: url }] });
          } catch (e) { self.toast('Replay : ' + e); }
        };
      });
      appEl.querySelectorAll('[data-epg-rem]').forEach(function (el) {
        el.onclick = async function () {
          try {
            var rem = JSON.parse(this.getAttribute('data-epg-rem'));
            var added = await Store.toggleReminder(rem);
            self.toast(added ? ('🔔 Rappel activé : ' + rem.title) : 'Rappel supprimé');
            self.render();
          } catch (e) {}
        };
      });

      // Sports Mode handlers
      appEl.querySelectorAll('[data-sport-league]').forEach(function (el) {
        el.onclick = function () {
          self.sportsState.league = this.getAttribute('data-sport-league');
          self.loadSports(false);
        };
      });
      appEl.querySelectorAll('[data-toggle-team]').forEach(function (el) {
        el.onclick = async function (ev) {
          ev.stopPropagation();
          var t = this.getAttribute('data-toggle-team');
          var added = await Store.toggleFavoriteTeam(t);
          self.toast(added ? ('★ ' + t + ' ajoutée à Mes Équipes') : (t + ' retirée de Mes Équipes'));
          self.render();
        };
      });
      appEl.querySelectorAll('[data-reveal-sport]').forEach(function (el) {
        el.onclick = function () {
          var id = this.getAttribute('data-reveal-sport');
          self.sportsState.revealed[id] = !self.sportsState.revealed[id];
          self.render();
        };
      });
      appEl.querySelectorAll('[data-sport-play]').forEach(function (el) {
        el.onclick = function () {
          try {
            var ch = JSON.parse(this.getAttribute('data-sport-play'));
            self.openItem({ type: 'live', id: ch.id, name: ch.name, group: ch.group, url: ch.url, fallbackUrl: ch.fallbackUrl, accountId: ch.accountId, apiName: ch.apiName }, true);
          } catch (e) {}
        };
      });
      appEl.querySelectorAll('[data-sport-rem]').forEach(function (el) {
        el.onclick = async function () {
          try {
            var rem = JSON.parse(this.getAttribute('data-sport-rem'));
            var added = await Store.toggleReminder(rem);
            self.toast(added ? ('🔔 Rappel match activé : ' + rem.title) : 'Rappel retiré');
            self.render();
          } catch (e) {}
        };
      });

      // Calendar handlers
      appEl.querySelectorAll('[data-cal-view]').forEach(function (el) {
        el.onclick = function () { self.calendarState.view = this.getAttribute('data-cal-view'); self.render(); };
      });
      appEl.querySelectorAll('[data-cal-month-step]').forEach(function (el) {
        el.onclick = function () {
          var step = parseInt(this.getAttribute('data-cal-month-step'), 10) || 0;
          var dt = new Date(self.calendarState.year, self.calendarState.month + step, 1);
          self.calendarState.year = dt.getFullYear();
          self.calendarState.month = dt.getMonth();
          self.calendarState.selectedDate = null;
          self.render();
        };
      });
      appEl.querySelectorAll('[data-cal-day]').forEach(function (el) {
        el.onclick = function () { self.calendarState.selectedDate = this.getAttribute('data-cal-day'); self.render(); };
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
          else if (act === 'reload-guide') self.openGuide(true);
          else if (act === 'open-cmd-palette') self.openCommandPalette();
          else if (act === 'reload-sports') self.loadSports(true);
          else if (act === 'manage-fav-teams') self.openFavoriteTeamsModal();
          else if (act === 'reload-calendar') self.loadCalendar(true);
          else if (act === 'manage-iptv-cats') self.openManageIptvCategoriesModal();
          else if (act === 'view-reminders') self.openRemindersModal();
          else if (act === 'lan-create-code') self.openLanCreateCodeModal();
          else if (act === 'lan-redeem-code') self.openLanRedeemCodeModal();
          else if (act === 'lan-web-setup') self.openLanWebSetupModal();
          else if (act === 'pair-trakt') self.openTrackerPairModal('trakt');
          else if (act === 'pair-simkl') self.openTrackerPairModal('simkl');
          else if (act === 'sync-trakt' || act === 'sync-simkl') {
            var prov = act === 'sync-simkl' ? 'simkl' : 'trakt';
            self.toast('Synchronisation ' + prov + '…');
            try {
              var sres = await Api.invoke('tracker_sync', { provider: prov, profileId: Store.settings.currentProfile || 'default' });
              self.toast(prov.toUpperCase() + ' synchronisé : ' + (sres.pulledMovies || 0) + ' films, ' + (sres.pulledEpisodes || 0) + ' épisodes, ' + (sres.pushedItems || 0) + ' envoyés');
            } catch (e) { self.toast('Erreur sync : ' + e); }
          } else if (act === 'disconnect-trakt' || act === 'disconnect-simkl') {
            var dp = act === 'disconnect-simkl' ? 'simkl' : 'trakt';
            Store.settings = await Api.invoke('tracker_disconnect', { provider: dp });
            self.toast(dp.toUpperCase() + ' déconnecté');
            self.render();
          }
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
              var up = await Api.invoke('check_app_update', { channel: Store.settings.updateChannel || 'stable' });
              self.toast(up.hasUpdate ? ('Nouvelle version (' + up.channel + ') : v' + up.latestVersion) : ('Vous êtes à jour (v' + up.currentVersion + ' · canal ' + up.channel + ')'));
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
