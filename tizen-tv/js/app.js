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
      var syncP = (Store.settings.stremioAccount && Store.settings.stremioAccount.authKey)
        ? Stremio.AccountClient.syncAccount(Store.settings.stremioAccount).catch(function () { return Stremio.Hub.syncFromStore(); })
        : Stremio.Hub.syncFromStore();

      syncP.then(function () {
        self.loadHome(true);
      });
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
          return '<button class="focusable stream-item" style="' + (isSel ? 'border-color:var(--primary);background:var(--primary-soft);' : '') + '" data-pick-prov="' + esc(pr.key) + '">' +
            '<span style="font-weight:' + (isSel ? '700' : '500') + ';">' + esc(pr.name) + '</span>' +
            '<span class="tag-pill ' + (pr.kind === 'iptv' ? 'tag-iptv' : 'tag-stremio') + '">' + (pr.kind === 'iptv' ? 'IPTV' : 'Stremio') + '</span>' +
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
      Stremio.Hub.addons.forEach(function (ad) {
        if (ad.catalogs.some(function (c) { return !c.requiresExtra; })) {
          list.push({ key: 'stremio:' + ad.key, kind: 'stremio', name: ad.name, addon: ad });
        }
      });
      (Store.settings.iptvAccounts || []).filter(function (a) { return a.enabled !== false; }).forEach(function (ip) {
        list.push({ key: 'iptv:' + ip.id, kind: 'iptv', name: ip.name, account: ip });
      });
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
      this.homeSections = [];
      this.heroIndex = 0;
      this.render();

      if (selected.kind === 'stremio') {
        var ad = selected.addon;
        var cats = ad.catalogs.filter(function (c) { return !c.requiresExtra; }).slice(0, 10);
        Promise.all(cats.map(function (cat) {
          return Stremio.Hub.fetchCatalog(ad, cat).then(function (items) {
            return items.length ? { title: cat.name, type: cat.type, items: items, addon: ad, catalog: cat } : null;
          }).catch(function () { return null; });
        })).then(function (secs) {
          self.homeSections = secs.filter(Boolean);
          self.homeLoading = false;
          self.prefetchActiveHeroMeta();
          self.render();
        });
      } else {
        Iptv.IptvHub.loadAccount(selected.account, force).then(function (bundle) {
          var secs = [];
          if (bundle.movies.length) secs.push({ title: 'Films · ' + selected.name, type: 'movie', items: bundle.movies.slice(0, 30) });
          if (bundle.series.length) secs.push({ title: 'Séries · ' + selected.name, type: 'series', items: bundle.series.slice(0, 30) });
          if (bundle.channels.length) secs.push({ title: 'TV en direct · ' + selected.name, type: 'live', items: bundle.channels.slice(0, 30) });
          self.homeSections = secs;
          self.homeLoading = false;
          self.render();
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
      var route = { kind: 'details', item: item, meta: null, loading: true, selectedSeason: null };
      this.stack.push(route);
      this.render();

      if (item.url && item.url.indexOf('iptv://') === 0) {
        var acc = (Store.settings.iptvAccounts || []).filter(function (a) { return a.id === item.accountId; })[0];
        if (item.type === 'series' && acc && item.seriesId) {
          Iptv.IptvHub.loadSeriesEpisodes(acc, item.seriesId).then(function (data) {
            route.meta = {
              name: (data.info && data.info.name) || item.name,
              description: (data.info && data.info.plot) || item.description || '',
              poster: (data.info && data.info.cover) || item.posterUrl,
              background: item.backdropUrl || item.posterUrl,
              videos: data.videos
            };
            route.loading = false;
            self.render();
          }).catch(function () { route.loading = false; self.render(); });
        } else {
          route.meta = { name: item.name, poster: item.posterUrl, background: item.backdropUrl, description: item.description || '' };
          route.loading = false;
          this.render();
        }
        return;
      }

      Stremio.Hub.fetchMeta(item.addonKey, item.type || 'movie', item.id).then(function (meta) {
        route.meta = meta || { name: item.name, poster: item.posterUrl, background: item.backdropUrl, description: item.description || '' };
        route.loading = false;
        self.render();
      }).catch(function () {
        route.loading = false;
        self.render();
      });
    },

    playFromDetails: function (route, mode, episodeData, episodeLabel) {
      var self = this;
      var item = route.item;
      var meta = route.meta || {};

      // IPTV Direct movie/episode
      if (item.url && item.url.indexOf('iptv://') === 0) {
        var directUrl = item.directStreamUrl;
        var nextEpFn = null;
        if (meta.videos && meta.videos.length) {
          var epIdx = 0;
          if (episodeData) {
            for (var i = 0; i < meta.videos.length; i++) {
              if (meta.videos[i].id === episodeData || meta.videos[i].directStreamUrl === episodeData) { epIdx = i; break; }
            }
          }
          var ep = meta.videos[epIdx];
          directUrl = ep.directStreamUrl;
          episodeData = ep.id;
          episodeLabel = 'S' + ep.season + 'E' + ep.episode + ' · ' + ep.title;
          if (epIdx + 1 < meta.videos.length) {
            var nextEp = meta.videos[epIdx + 1];
            nextEpFn = function () { self.playFromDetails(route, 'auto', nextEp.id, 'S' + nextEp.season + 'E' + nextEp.episode + ' · ' + nextEp.title); };
          }
        }
        if (!directUrl) { this.toast('Aucun flux IPTV disponible.'); return; }
        root.MonCloudiPlayer.open({
          title: meta.name || item.name,
          subtitle: episodeLabel || item.apiName,
          item: item,
          episodeData: episodeData || item.url,
          isLive: false,
          sources: [{ name: item.apiName, label: item.name, url: directUrl }],
          onNextEpisode: nextEpFn
        });
        return;
      }

      // Stremio Streams resolution
      var streamType = item.type || 'movie';
      var streamId = episodeData || item.id;
      var nextFn = null;
      if (meta.videos && meta.videos.length) {
        var idx2 = 0;
        if (episodeData) {
          for (var j = 0; j < meta.videos.length; j++) {
            if (meta.videos[j].id === episodeData) { idx2 = j; break; }
          }
        } else {
          streamId = meta.videos[0].id;
          episodeLabel = 'S' + (meta.videos[0].season || 1) + 'E' + (meta.videos[0].episode || 1) + ' · ' + (meta.videos[0].title || meta.videos[0].name || '');
        }
        if (idx2 + 1 < meta.videos.length) {
          var nxt = meta.videos[idx2 + 1];
          nextFn = function () { self.playFromDetails(route, 'auto', nxt.id, 'S' + (nxt.season || 1) + 'E' + (nxt.episode || 1) + ' · ' + (nxt.title || nxt.name || '')); };
        }
      }

      this.toast('Recherche des sources Stremio…');
      Promise.all([
        Stremio.Hub.fetchAllStreams(streamType, streamId),
        Stremio.Hub.fetchAllSubtitles(streamType, streamId)
      ]).then(function (res) {
        var streams = res[0];
        var subs = res[1];
        if (!streams.length) {
          self.toast('Aucune source trouvée dans vos addons Stremio.');
          return;
        }
        var playable = streams.filter(function (s) { return !!s.url; });
        if (mode === 'pick' || !Store.settings.autoPlayBestSource || playable.length === 0) {
          self.openSourcesModal(meta.name || item.name, episodeLabel, item, streamId, streams, subs, nextFn);
        } else {
          // Pick preferred quality if set
          var pref = Store.settings.preferredQuality;
          var bestIdx = 0;
          if (pref) {
            for (var k = 0; k < streams.length; k++) {
              if (streams[k].url && streams[k].quality > 0 && streams[k].quality <= pref) { bestIdx = k; break; }
            }
          }
          root.MonCloudiPlayer.open({
            title: meta.name || item.name,
            subtitle: episodeLabel || item.apiName,
            item: item,
            episodeData: streamId,
            isLive: false,
            sources: streams,
            initialSourceIndex: bestIdx,
            subtitles: subs,
            onNextEpisode: nextFn
          });
        }
      });
    },

    openSourcesModal: function (title, subtitle, item, episodeData, streams, subs, onNext) {
      var self = this;
      var html = '<h2>Sources · ' + esc(title) + '</h2>' +
        (subtitle ? '<p class="muted" style="margin-bottom:14px;">' + esc(subtitle) + '</p>' : '') +
        streams.map(function (st, idx) {
          var badges = (st.badges || []).map(function (b) { return '<span class="tag-pill ' + b.cls + '">' + esc(b.label) + '</span>'; }).join('');
          var warn = st.isTorrentOnly ? '<span class="tag-pill tag-warn">Torrent P2P (Debrid requis sur TV Samsung)</span>' : '';
          return '<button class="focusable stream-item' + (st.isTorrentOnly ? ' disabled-stream' : '') + '" data-pick-stream="' + idx + '">' +
            '<div style="flex:1;min-width:0;padding-right:10px;">' +
              '<div style="font-weight:600;font-size:15px;">' + esc(st.addonName) + badges + warn + '</div>' +
              '<div class="muted" style="font-size:13px;margin-top:4px;white-space:pre-line;">' + esc(st.description || st.name) + '</div>' +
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
              self.toast('Ce lien est un torrent P2P brut : configurez un addon HTTPS/Debrid sur votre compte Stremio.');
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

    runSearch: function (query) {
      var self = this;
      var q = String(query != null ? query : this.searchQuery).trim();
      this.searchQuery = q;
      if (!q) { this.searchGroups = []; this.render(); return; }
      Store.addSearchHistory(q);
      this.searching = true;
      this.render();
      Stremio.Hub.searchAll(q).then(function (items) {
        // Also search loaded IPTV VOD/Live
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
      forEachNode(rootEl.querySelectorAll('[data-switch-provider]'), function (el) {
        el.onclick = function () {
          Store.updateSettings({ homeProvider: this.getAttribute('data-switch-provider') });
          self.homeFilter = 'all';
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
          else if (act === 'sync-all-addons') {
            self.toast('Synchronisation de tous vos addons…');
            var p = (Store.settings.stremioAccount && Store.settings.stremioAccount.authKey)
              ? Stremio.AccountClient.syncAccount(Store.settings.stremioAccount)
              : Stremio.Hub.syncFromStore();
            p.then(function () {
              Iptv.IptvHub.clearCache();
              self.loadHome(true);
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
