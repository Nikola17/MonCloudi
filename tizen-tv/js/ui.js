/* MonCloudi Samsung TizenOS — 1:1 Desktop PC UI Renderer */
(function (root) {
  'use strict';

  var ICONS = {
    home: '<svg viewBox="0 0 24 24"><path d="M10 20v-6h4v6h5v-8h3L12 3 2 12h3v8z"/></svg>',
    homeOut: '<svg viewBox="0 0 24 24"><path d="M12 5.69l5 4.5V18h-2v-6H9v6H7v-7.81l5-4.5M12 3L2 12h3v8h6v-6h2v6h6v-8h3L12 3z"/></svg>',
    search: '<svg viewBox="0 0 24 24"><path d="M15.5 14h-.79l-.28-.27A6.47 6.47 0 0 0 16 9.5 6.5 6.5 0 1 0 9.5 16c1.61 0 3.09-.59 4.23-1.57l.27.28v.79l5 4.99L20.49 19l-4.99-5zm-6 0C7.01 14 5 11.99 5 9.5S7.01 5 9.5 5 14 7.01 14 9.5 11.99 14 9.5 14z"/></svg>',
    library: '<svg viewBox="0 0 24 24"><path d="M10 4H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2h-8l-2-2z"/></svg>',
    libraryOut: '<svg viewBox="0 0 24 24"><path d="M20 6h-8l-2-2H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2zm0 12H4V8h16v10z"/></svg>',
    addons: '<svg viewBox="0 0 24 24"><path d="M20.5 11H19V7c0-1.1-.9-2-2-2h-4V3.5a2.5 2.5 0 0 0-5 0V5H4c-1.1 0-1.99.9-1.99 2v3.8H3.5c1.49 0 2.7 1.21 2.7 2.7s-1.21 2.7-2.7 2.7H2V20c0 1.1.9 2 2 2h3.8v-1.5c0-1.49 1.21-2.7 2.7-2.7 1.49 0 2.7 1.21 2.7 2.7V22H17c1.1 0 2-.9 2-2v-4h1.5a2.5 2.5 0 0 0 0-5z"/></svg>',
    settings: '<svg viewBox="0 0 24 24"><path d="M19.14 12.94c.04-.31.06-.63.06-.94 0-.31-.02-.63-.06-.94l2.03-1.58a.49.49 0 0 0 .12-.61l-1.92-3.32a.49.49 0 0 0-.59-.22l-2.39.96c-.5-.38-1.03-.7-1.62-.94l-.36-2.54a.48.48 0 0 0-.48-.41h-3.84a.48.48 0 0 0-.48.41l-.36 2.54c-.59.24-1.13.57-1.62.94l-2.39-.96a.49.49 0 0 0-.59.22L2.74 8.87a.48.48 0 0 0 .12.61l2.03 1.58c-.04.31-.06.63-.06.94s.02.63.06.94l-2.03 1.58a.49.49 0 0 0-.12.61l1.92 3.32c.12.22.37.29.59.22l2.39-.96c.5.38 1.03.7 1.62.94l.36 2.54c.05.24.24.41.48.41h3.84c.24 0 .44-.17.48-.41l.36-2.54c.59-.24 1.13-.56 1.62-.94l2.39.96c.22.08.47 0 .59-.22l1.92-3.32c.12-.22.07-.47-.12-.61l-2.01-1.58zM12 15.6A3.6 3.6 0 1 1 12 8.4a3.6 3.6 0 0 1 0 7.2z"/></svg>',
    play: '<svg viewBox="0 0 24 24"><path d="M8 5v14l11-7z"/></svg>',
    info: '<svg viewBox="0 0 24 24"><path d="M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm1 15h-2v-6h2v6zm0-8h-2V7h2v2z"/></svg>',
    fullscreen: '<svg viewBox="0 0 24 24"><path d="M7 14H5v5h5v-2H7v-3zm-2-4h2V7h3V5H5v5zm12 7h-3v2h5v-5h-2v3zM14 5v2h3v3h2V5h-5z"/></svg>',
    tv: '<svg viewBox="0 0 24 24"><path d="M21 3H3c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h5v2h8v-2h5c1.1 0 1.99-.9 1.99-2L23 5c0-1.1-.9-2-2-2zm0 14H3V5h18v12z"/></svg>',
    skipPrev: '<svg viewBox="0 0 24 24"><path d="M6 6h2v12H6zm3.5 6l8.5 6V6z"/></svg>',
    skipNext: '<svg viewBox="0 0 24 24"><path d="M6 18l8.5-6L6 6v12zM16 6v12h2V6h-2z"/></svg>',
    refresh: '<svg viewBox="0 0 24 24"><path d="M17.65 6.35A7.958 7.958 0 0 0 12 4c-4.42 0-7.99 3.58-7.99 8s3.57 8 7.99 8c3.73 0 6.84-2.55 7.73-6h-2.08A5.99 5.99 0 0 1 12 18c-3.31 0-6-2.69-6-6s2.69-6 6-6c1.66 0 3.14.69 4.22 1.78L13 11h7V4l-2.35 2.35z"/></svg>',
    filterList: '<svg viewBox="0 0 24 24"><path d="M10 18h4v-2h-4v2zM3 6v2h18V6H3zm3 7h12v-2H6v2z"/></svg>'
  };

  function esc(s) {
    return String(s == null ? '' : s)
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;');
  }

  function tr(s) {
    return root.MonCloudiCore.I18n.tr(s);
  }

  function typeKickerLabel(type) {
    if (type === 'series') return tr('SÉRIE');
    if (type === 'anime') return tr('ANIMÉ');
    if (type === 'live' || type === 'tv') return tr('EN DIRECT');
    return tr('FILM');
  }

  function payloadForItem(item) {
    return esc(JSON.stringify({
      apiName: item.apiName, addonKey: item.addonKey || '', id: item.id || '', type: item.type || 'movie',
      name: item.name, url: item.url, posterUrl: item.posterUrl || null, backdropUrl: item.backdropUrl || null,
      year: item.year || null, rating: item.rating || null, genres: item.genres || [], description: item.description || '',
      directStreamUrl: item.directStreamUrl || null, accountId: item.accountId || null, seriesId: item.seriesId || null,
      fallbackUrl: item.fallbackUrl || null, group: item.group || '', epgId: item.epgId || '', logo: item.logo || null
    }));
  }

  function renderContinueCard(h, progress) {
    var item = h.item;
    var img = item.backdropUrl || item.posterUrl;
    var frac = progress ? progress.fraction : 0.05;
    var sub = h.episodeLabel || item.apiName || '';
    if (progress && progress.durationSec > 0 && progress.positionSec > 0) {
      var mins = Math.max(1, Math.round((progress.durationSec - progress.positionSec) / 60));
      sub = [h.episodeLabel, mins + ' min restantes'].filter(Boolean).join(' · ');
    }
    return '<button class="focusable cw-card" data-open-item="' + payloadForItem(item) + '">' +
      '<div class="cw-box">' +
        (img ? '<img class="card-poster" src="' + esc(img) + '" alt="' + esc(item.name) + '" loading="lazy"/>' : '<div class="card-poster-fallback">' + esc(item.name) + '</div>') +
        '<div class="cw-grad"></div>' +
        '<div class="cw-play-circle">▶</div>' +
        '<div class="cw-overlay-text">' +
          '<div class="cw-overlay-title">' + esc(item.name) + '</div>' +
          '<div class="cw-overlay-sub">' + esc(sub) + '</div>' +
        '</div>' +
        '<div class="card-progress-track"><div class="card-progress-fill" style="width:' + Math.round(frac * 100) + '%;"></div></div>' +
      '</div>' +
    '</button>';
  }

  function renderPosterCard(item, opts) {
    var o = opts || {};
    var leftBadge = o.leftBadge || (o.showYear && item.year ? String(item.year) : (o.showSource && item.apiName ? item.apiName : null));
    var leftHtml = leftBadge ? ('<span class="pc-badge pc-badge-left">' + esc(leftBadge) + '</span>') : '';
    var scoreVal = item.rating ? Number(item.rating).toFixed(1).replace(/\.0$/, '') : null;
    var rightHtml = scoreVal ? ('<span class="pc-badge pc-badge-right">' + esc(scoreVal) + '<span class="pc-badge-star">★</span></span>') : '';
    var mediaHtml = item.posterUrl
      ? '<img class="card-poster" src="' + esc(item.posterUrl) + '" alt="' + esc(item.name) + '" loading="lazy" onerror="this.style.display=\'none\';this.nextElementSibling.style.display=\'flex\'"/><div class="card-poster-fallback" style="display:none;">' + esc(item.name) + '</div>'
      : '<div class="card-poster-fallback">' + esc(item.name) + '</div>';
    var subText = o.subtitle != null ? o.subtitle : (o.showGenres && item.genres && item.genres.length ? item.genres.slice(0, 2).join(' · ') : '');

    return '<button class="focusable card" data-open-item="' + payloadForItem(item) + '">' +
      '<div class="card-poster-wrap">' + mediaHtml + leftHtml + rightHtml + '</div>' +
      '<div class="card-title">' + esc(item.name) + '</div>' +
      (subText ? '<div class="card-sub">' + esc(subText) + '</div>' : '') +
    '</button>';
  }

  function renderSidebar(App) {
    var Store = root.MonCloudiCore.Store;
    var Avatars = root.MonCloudiAvatars;
    var p = Store.getProfile();
    var tabs = [
      { id: 'home', label: tr('Accueil'), on: ICONS.home, off: ICONS.homeOut },
      { id: 'search', label: tr('Recherche'), on: ICONS.search, off: ICONS.search },
      { id: 'library', label: tr('Bibliothèque'), on: ICONS.library, off: ICONS.libraryOut },
      { id: 'addons', label: tr('Addons'), on: ICONS.addons, off: ICONS.addons },
      { id: 'settings', label: tr('Paramètres'), on: ICONS.settings, off: ICONS.settings }
    ];
    var navHtml = tabs.map(function (t) {
      var active = App.tab === t.id;
      return '<button class="focusable sidebar-btn' + (active ? ' active' : '') + '" data-tab="' + t.id + '" title="' + esc(t.label) + '">' +
        (active ? t.on : t.off) +
      '</button>';
    }).join('');

    return '<aside class="sidebar">' +
      '<button class="focusable sidebar-profile" data-action="open-profiles" title="' + esc(p.name) + '">' +
        '<div class="avatar-ring">' + Avatars.renderAvatarHtml(p.avatar, p.color, p.name, 46, 20) + '</div>' +
        '<span class="sidebar-profile-name">' + esc(p.name) + '</span>' +
      '</button>' +
      '<nav class="sidebar-nav">' + navHtml + '</nav>' +
    '</aside>';
  }

  function homeVisibleRows(App) {
    var rows = App.homeSections || [];
    var filterTab = App.homeFilter || 'all';
    return rows.filter(function (r) {
      if (filterTab === 'all') return true;
      if (filterTab === 'movie') return r.type === 'movie';
      if (filterTab === 'series') return r.type === 'series';
      if (filterTab === 'anime') return r.type === 'anime';
      if (filterTab === 'live') return r.type === 'live' || r.type === 'tv';
      return true;
    });
  }

  // Section hero seule : utilisée par renderHome ET par App.refreshHero (rotation du timer
  // sans reconstruire tout le DOM, donc sans recharger les posters ni voler le focus).
  function renderHeroSection(App) {
    var Store = root.MonCloudiCore.Store;
    var rows = App.homeSections || [];
    var filterTab = App.homeFilter || 'all';
    var hasIptv = (Store.settings.iptvAccounts || []).some(function (a) { return a.enabled !== false; });
    var visibleRows = homeVisibleRows(App);

    // Pick up to 6 hero items (10 in Cinema Mode) matching PC HomeScreen.kt
    var heroPool = App.getHeroPool(visibleRows);
    var heroIdx = heroPool.length ? (((App.heroIndex % heroPool.length) + heroPool.length) % heroPool.length) : 0;
    var heroItem = heroPool[heroIdx] || null;
    var heroMeta = (heroItem && App.heroMetaMap && App.heroMetaMap[heroItem.url]) ? App.heroMetaMap[heroItem.url] : null;

    var homeTabs = [{ id: 'all', label: tr('Accueil') }];
    if (rows.some(function (r) { return r.type === 'movie'; })) homeTabs.push({ id: 'movie', label: tr('Films') });
    if (rows.some(function (r) { return r.type === 'series'; })) homeTabs.push({ id: 'series', label: tr('Séries') });
    if (rows.some(function (r) { return r.type === 'anime'; })) homeTabs.push({ id: 'anime', label: tr('Animés') });
    if (hasIptv) homeTabs.push({ id: 'live', label: tr('TV en direct') });

    var topBarHtml = App.cinemaMode
      ? '<div class="hero-top-bar" style="justify-content:flex-end;">' +
          '<button class="focusable hero-pill-btn" data-action="exit-cinema">' + esc(tr('Quitter le mode cinéma (Échap)')) + '</button>' +
        '</div>'
      : '<div class="hero-top-bar">' +
          '<div class="hero-tabs">' +
            homeTabs.map(function (ht) {
              return '<button class="focusable hero-tab-btn' + (filterTab === ht.id ? ' active' : '') + '" data-home-filter="' + ht.id + '">' +
                '<span>' + esc(ht.label) + '</span><span class="hero-tab-underline"></span>' +
              '</button>';
            }).join('') +
            (heroPool.length ? '<button class="focusable hero-pill-btn" data-action="enter-cinema">' + ICONS.fullscreen + '<span>' + esc(tr('Mode cinéma')) + '</span></button>' : '') +
            (hasIptv ? '<button class="focusable hero-pill-btn" data-action="open-tvguide">' + ICONS.tv + '<span>' + esc(tr('Guide TV')) + '</span></button>' : '') +
          '</div>' +
          (Store.settings.showClock ? '<span class="hero-clock">' + new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) + '</span>' : '') +
        '</div>';

    var heroHtml = '';
    if (Store.settings.showHero && heroItem) {
      var bgImg = (heroMeta && (heroMeta.background || heroMeta.poster)) || heroItem.backdropUrl || heroItem.posterUrl || '';
      var logoImg = (heroMeta && heroMeta.logo) ? heroMeta.logo : (heroItem.logo || null);
      var ratingVal = (heroMeta && heroMeta.imdbRating) || heroItem.rating || null;
      var yearVal = (heroMeta && (heroMeta.releaseInfo || heroMeta.year)) ? String(heroMeta.releaseInfo || heroMeta.year).slice(0, 4) : (heroItem.year || '');
      var runtimeVal = (heroMeta && heroMeta.runtime) ? heroMeta.runtime : '';
      var certVal = (heroMeta && heroMeta.certification) ? heroMeta.certification : '';
      var genresList = (heroMeta && Array.isArray(heroMeta.genres) && heroMeta.genres.length) ? heroMeta.genres : (heroItem.genres || []);
      var plotVal = (heroMeta && heroMeta.description) || heroItem.description || '';
      var isFav = Store.isFavorite(heroItem.apiName, heroItem.url);

      var dashesHtml = heroPool.map(function (_, idx) {
        var cls = idx === heroIdx ? ' active' : (idx < heroIdx ? ' passed' : '');
        return '<button class="focusable hero-dash-btn' + cls + '" data-hero-idx="' + idx + '"><span class="hero-dash-track"><span class="hero-dash-fill"></span></span></button>';
      }).join('');

      heroHtml = '<section class="hero' + (App.cinemaMode ? ' cinema-full' : '') + '">' +
        (bgImg ? '<img class="hero-bg" src="' + esc(bgImg) + '" alt=""/>' : '') +
        '<div class="hero-grad-left"></div><div class="hero-grad-bottom"></div>' +
        topBarHtml +
        '<div class="hero-content">' +
          '<div class="hero-kicker">' +
            '<span class="hero-kicker-bar"></span>' +
            '<span class="hero-kicker-text">' + esc(typeKickerLabel(heroItem.type)) + ' &nbsp;·&nbsp; ' + esc(String(heroItem.apiName || '').toUpperCase()) + '</span>' +
          '</div>' +
          (logoImg
            ? '<img class="hero-logo" src="' + esc(logoImg) + '" alt="' + esc(heroItem.name) + '" onerror="this.style.display=\'none\';this.nextElementSibling.style.display=\'block\'"/><h1 class="hero-title" style="display:none;">' + esc(heroItem.name) + '</h1>'
            : '<h1 class="hero-title">' + esc(heroItem.name) + '</h1>') +
          '<div class="hero-meta-row">' +
            (ratingVal ? '<span class="hero-score"><span class="hero-score-star">★</span>' + esc(Number(ratingVal).toFixed(1)) + '</span>' : '') +
            (yearVal ? '<span>' + esc(yearVal) + '</span>' : '') +
            (runtimeVal ? '<span>' + esc(runtimeVal) + '</span>' : '') +
            (certVal ? '<span class="hero-cert-badge">' + esc(certVal) + '</span>' : '') +
          '</div>' +
          (genresList.length ? '<div class="hero-genres">' + esc(genresList.slice(0, 3).join('  •  ')) + '</div>' : '') +
          (plotVal ? '<p class="hero-plot">' + esc(plotVal) + '</p>' : '') +
          '<div class="hero-actions">' +
            '<button class="focusable hero-btn-white" data-hero-play="1">' + ICONS.play + '<span>' + esc(tr('Lecture')) + '</span></button>' +
            '<button class="focusable hero-btn-gray" data-hero-info="1">' + ICONS.info + '<span>' + esc(tr("Plus d'infos")) + '</span></button>' +
            '<button class="focusable hero-circle-action" data-hero-fav="1" title="' + esc(tr('Ma liste')) + '">' + (isFav ? '✓' : '+') + '</button>' +
          '</div>' +
        '</div>' +
        (heroPool.length > 1
          ? '<div class="hero-controls-right">' +
              '<button class="focusable hero-round-btn" data-hero-step="-1" title="' + esc(tr('Précédent')) + '">' + ICONS.skipPrev + '</button>' +
              '<div class="hero-dashes">' + dashesHtml + '</div>' +
              '<button class="focusable hero-round-btn" data-hero-step="1" title="' + esc(tr('Suivant')) + '">' + ICONS.skipNext + '</button>' +
            '</div>'
          : '') +
      '</section>';
    } else {
      heroHtml = '<div style="height:82px;position:relative;">' + topBarHtml + '</div>';
    }

    return heroHtml;
  }

  function renderHome(App) {
    var Store = root.MonCloudiCore.Store;
    var providers = App.getHomeProviders();

    if (providers.length === 0) {
      return '<div class="message-box">' +
        '<h2>' + esc(tr('Aucun addon configuré')) + '</h2>' +
        '<p>Connectez votre compte Stremio (en 1 scan QR code) ou ajoutez un compte IPTV / addon Stremio pour remplir l’accueil exactement comme sur PC.</p>' +
        '<div class="row-gap">' +
          '<button class="focusable btn-primary" data-action="go-addons-stremio">Connecter mon compte Stremio</button>' +
          '<button class="focusable btn-tonal" data-tab="addons">' + esc(tr('Gérer mes addons')) + '</button>' +
        '</div>' +
      '</div>';
    }

    var selected = App.getSelectedProvider(providers);
    var rows = App.homeSections || [];
    var filterTab = App.homeFilter || 'all';
    var hasIptv = (Store.settings.iptvAccounts || []).some(function (a) { return a.enabled !== false; });
    var visibleRows = homeVisibleRows(App);

    var heroHtml = '<div id="hero-slot">' + renderHeroSection(App) + '</div>';

    if (App.cinemaMode) return heroHtml;

    // Exact PC SourceSwitcherBar (FilterChips: "Name · Stremio" / "Name · IPTV")
    var switcherHtml = '';
    if (providers.length > 1) {
      switcherHtml = '<div class="source-bar">' +
        providers.map(function (pr) {
          var kindLabel = pr.kind === 'iptv' ? 'IPTV' : 'Stremio';
          var label = pr.kind === 'iptv' ? pr.name : (pr.name + ' · ' + kindLabel);
          return '<button class="focusable source-chip' + (pr.key === selected.key ? ' active' : '') + '" data-switch-provider="' + esc(pr.key) + '">' + esc(label) + '</button>';
        }).join('') +
      '</div>';
    }

    // Exact PC Continue Watching Row
    var cwHtml = '';
    var cwItems = (Store.library.history || []).filter(function (h) {
      return h.item && h.item.type !== 'live' && (!Store.isWatched(h.item.apiName, h.episodeData) || h.episodeLabel);
    }).slice(0, 15);
    if (filterTab === 'all' && cwItems.length > 0) {
      cwHtml = '<section class="media-row">' +
        '<div class="media-row-header"><h2 class="media-row-title">' + esc(tr('Continuer à regarder')) + '</h2></div>' +
        '<div class="media-strip">' +
          cwItems.map(function (h) { return renderContinueCard(h, Store.getProgress(h.item.apiName, h.episodeData)); }).join('') +
        '</div>' +
      '</section>';
    }

    // Exact PC Top 10 Rows: Movies & Series with huge gradient numerals + year top-left + score★ top-right + centered title/genres
    var top10Html = '';
    var movieRow = rows.filter(function (r) { return r.type === 'movie' && r.items && r.items.length >= 5; })[0];
    var seriesRow = rows.filter(function (r) { return r.type === 'series' && r.items && r.items.length >= 5; })[0];
    if ((filterTab === 'all' || filterTab === 'movie') && movieRow) {
      top10Html += '<section class="media-row">' +
        '<div class="media-row-header"><h2 class="media-row-title">Top 10 · Meilleurs films récents</h2></div>' +
        '<div class="media-strip">' +
          movieRow.items.slice(0, 10).map(function (it, idx) {
            return '<div class="top10-item"><span class="top10-rank">' + (idx + 1) + '</span>' + renderPosterCard(it, { showYear: true, showGenres: true }) + '</div>';
          }).join('') +
        '</div>' +
      '</section>';
    }
    if ((filterTab === 'all' || filterTab === 'series') && seriesRow) {
      top10Html += '<section class="media-row">' +
        '<div class="media-row-header"><h2 class="media-row-title">Top 10 · Meilleures séries récentes</h2></div>' +
        '<div class="media-strip">' +
          seriesRow.items.slice(0, 10).map(function (it, idx) {
            return '<div class="top10-item"><span class="top10-rank">' + (idx + 1) + '</span>' + renderPosterCard(it, { showYear: true, showGenres: true }) + '</div>';
          }).join('') +
        '</div>' +
      '</section>';
    }

    // All catalog rows
    var bodyHtml = '';
    if (App.homeLoading && visibleRows.length === 0) {
      bodyHtml = '<div class="message-box"><div class="spinner"></div><p style="margin-top:16px;">Chargement du catalogue…</p></div>';
    } else if (visibleRows.length === 0) {
      bodyHtml = '<div class="message-box"><h2>' + esc(tr('Aucun contenu.')) + '</h2><p>Cette source ne renvoie aucun catalogue pour ce filtre. Essayez une autre source ou synchronisez vos addons.</p></div>';
    } else {
      bodyHtml = visibleRows.map(function (sec, idx) {
        return '<section class="media-row">' +
          '<div class="media-row-header">' +
            '<h2 class="media-row-title">' + esc(sec.title) + '</h2>' +
            (sec.catalog ? '<button class="focusable see-all-btn" data-see-all="' + idx + '">' + esc(tr('Tout voir  ›')) + '</button>' : '') +
          '</div>' +
          '<div class="media-strip">' +
            (sec.items || []).slice(0, 24).map(function (it) { return renderPosterCard(it, { showGenres: false }); }).join('') +
          '</div>' +
        '</section>';
      }).join('');
    }

    // Exact PC Bottom-Right Floating Refresh + Provider Filter Buttons
    var fabsHtml = '<div class="home-fabs">' +
      '<button class="focusable home-fab home-fab-sm" data-action="refresh-home" title="' + esc(tr('Actualiser')) + '">' + ICONS.refresh + '</button>' +
      '<button class="focusable home-fab home-fab-lg" data-action="pick-provider" title="' + esc(tr('Choisir le fournisseur')) + '">' + ICONS.filterList + '</button>' +
    '</div>';

    return heroHtml + switcherHtml + cwHtml + top10Html + bodyHtml + '<div style="height:80px;"></div>' + fabsHtml;
  }

  function renderCategory(App, route) {
    var items = route.items || [];
    return '<div class="screen-header">' +
        '<div class="screen-header-left">' +
          '<button class="focusable icon-circle-btn" data-action="back">←</button>' +
          '<h1 class="screen-title">' + esc(route.title) + '</h1>' +
        '</div>' +
      '</div>' +
      '<div class="poster-grid">' +
        items.map(function (it) { return renderPosterCard(it); }).join('') +
      '</div>' +
      (route.canLoadMore
        ? '<div style="text-align:center;padding-bottom:44px;"><button class="focusable btn-tonal" data-action="category-more">' + (route.loadingMore ? 'Chargement…' : 'Charger plus') + '</button></div>'
        : '');
  }

  function renderDetails(App, route) {
    var Store = root.MonCloudiCore.Store;
    var item = route.item;
    var meta = route.meta;
    if (route.loading && !meta) {
      return '<div class="screen-header"><button class="focusable icon-circle-btn" data-action="back">←</button></div>' +
        '<div class="message-box"><div class="spinner"></div><p style="margin-top:16px;">Chargement de « ' + esc(item.name) + ' »…</p></div>';
    }

    var title = (meta && meta.name) || item.name;
    var backdrop = (meta && (meta.background || meta.poster)) || item.backdropUrl || item.posterUrl || '';
    var poster = (meta && meta.poster) || item.posterUrl || backdrop;
    var plot = (meta && meta.description) || item.description || '';
    var year = (meta && (meta.releaseInfo || meta.year)) || item.year || '';
    var rating = (meta && meta.imdbRating) || item.rating || '';
    var runtime = (meta && meta.runtime) || '';
    var genres = (meta && Array.isArray(meta.genres) ? meta.genres : (item.genres || []));
    var isFav = Store.isFavorite(item.apiName, item.url);
    var status = Store.getStatus(item.apiName, item.url);
    var statusLabel = status ? (Store.WATCH_STATUSES.filter(function (s) { return s.id === status; })[0] || { label: status }).label : 'Statut';
    var queued = Store.isQueued(item.apiName, item.url);

    // Episodes (Stremio meta.videos or IPTV series videos)
    var videos = (meta && Array.isArray(meta.videos)) ? meta.videos : [];
    var seasons = [];
    videos.forEach(function (v) {
      var sn = typeof v.season === 'number' ? v.season : 1;
      if (seasons.indexOf(sn) < 0) seasons.push(sn);
    });
    seasons.sort(function (a, b) { return a - b; });
    if (seasons.length > 0 && route.selectedSeason == null) route.selectedSeason = seasons[0];
    var seasonEps = videos.filter(function (v) { return (typeof v.season === 'number' ? v.season : 1) === route.selectedSeason; });
    seasonEps.sort(function (a, b) { return (a.episode || a.number || 0) - (b.episode || b.number || 0); });

    var episodesHtml = '';
    if (seasons.length > 0) {
      episodesHtml = '<section class="details-section">' +
        '<h3>' + esc(tr('Épisodes')) + '</h3>' +
        '<div style="margin-bottom:14px;">' +
          seasons.map(function (sn) {
            return '<button class="focusable pill' + (sn === route.selectedSeason ? ' active' : '') + '" data-season="' + sn + '">' +
              (sn === 0 ? 'Spéciaux' : ('Saison ' + sn)) +
            '</button>';
          }).join('') +
        '</div>' +
        '<div class="episode-grid">' +
          seasonEps.map(function (ep, idx) {
            var epNum = ep.episode || ep.number || (idx + 1);
            var epLabel = 'S' + (ep.season || 1) + 'E' + epNum + (ep.title || ep.name ? (' · ' + (ep.title || ep.name)) : '');
            var epData = ep.id || ep.directStreamUrl || (item.id + ':' + (ep.season || 1) + ':' + epNum);
            var prog = Store.getProgress(item.apiName, epData);
            var watched = Store.isWatched(item.apiName, epData);
            var thumb = ep.thumbnail || backdrop;
            return '<button class="focusable episode-card" data-play-episode="' + esc(epData) + '" data-ep-label="' + esc(epLabel) + '">' +
              '<div class="episode-thumb-wrap">' +
                (thumb ? '<img class="episode-thumb" src="' + esc(thumb) + '" loading="lazy"/>' : '') +
                (watched ? '<span class="card-badge-rating" style="color:#4CAF50;">✓ Vu</span>' : '') +
                (prog && prog.fraction > 0 ? '<div class="card-progress-track"><div class="card-progress-fill" style="width:' + Math.round(prog.fraction * 100) + '%;"></div></div>' : '') +
              '</div>' +
              '<div class="episode-body">' +
                '<div class="episode-name">' + esc(epLabel) + '</div>' +
                '<div class="episode-desc">' + esc(ep.overview || ep.description || '') + '</div>' +
              '</div>' +
            '</button>';
          }).join('') +
        '</div>' +
      '</section>';
    }

    // Cast section
    var castHtml = '';
    var castProfiles = (meta && Array.isArray(meta.castProfiles)) ? meta.castProfiles : ((meta && Array.isArray(meta.cast)) ? meta.cast.slice(0, 10).map(function (n) { return { name: n, character: '', photo: null }; }) : []);
    if (Store.settings.showCast && castProfiles.length > 0) {
      castHtml = '<section class="details-section"><h3>Distribution</h3><div class="media-strip" style="padding-left:0;">' +
        castProfiles.map(function (c) {
          return '<button class="focusable cast-card" data-search-query="' + esc(c.name) + '">' +
            (c.photo
              ? '<img class="cast-photo" src="' + esc(c.photo) + '" loading="lazy"/>'
              : '<div class="cast-photo" style="display:flex;align-items:center;justify-content:center;font-weight:700;font-size:28px;">' + esc(String(c.name || '?').charAt(0)) + '</div>') +
            '<div class="cast-name">' + esc(c.name) + '</div>' +
            (c.character ? '<div class="cast-role">' + esc(c.character) + '</div>' : '') +
          '</button>';
        }).join('') +
      '</div></section>';
    }

    // Similar titles
    var similarHtml = '';
    if (meta && Array.isArray(meta.similarItems) && meta.similarItems.length > 0) {
      similarHtml = '<section class="details-section"><h3>Titres similaires</h3><div class="media-strip" style="padding-left:0;">' +
        meta.similarItems.map(function (sim) {
          return '<button class="focusable card" data-search-query="' + esc(sim.name) + '">' +
            '<div class="card-poster-wrap">' + (sim.posterUrl ? '<img class="card-poster" src="' + esc(sim.posterUrl) + '" loading="lazy"/>' : '<div class="card-poster-fallback">' + esc(sim.name) + '</div>') + '</div>' +
            '<div class="card-title">' + esc(sim.name) + '</div>' +
            '<div class="card-sub">' + esc(sim.year || '') + '</div>' +
          '</button>';
        }).join('') +
      '</div></section>';
    }

    return '<section class="details-hero">' +
        (backdrop ? '<img class="details-backdrop" src="' + esc(backdrop) + '" alt=""/>' : '') +
        '<div class="details-backdrop-grad"></div>' +
        '<div class="details-top-nav"><button class="focusable icon-circle-btn" data-action="back">←</button></div>' +
        '<div class="details-header-row">' +
          (poster ? '<img class="details-poster" src="' + esc(poster) + '" alt=""/>' : '') +
          '<div class="details-info">' +
            '<h1 class="details-title">' + esc(title) + '</h1>' +
            '<div class="details-meta">' +
              '<span class="hero-badge">' + esc(item.apiName) + '</span>' +
              (year ? '<span>' + esc(year) + '</span>' : '') +
              (runtime ? '<span>' + esc(runtime) + '</span>' : '') +
              (rating ? '<span style="color:#FACC15;font-weight:700;">★ ' + esc(rating) + '</span>' : '') +
              (genres.length ? '<span>' + esc(genres.slice(0, 4).join(' · ')) + '</span>' : '') +
            '</div>' +
            (plot ? '<p class="details-plot">' + esc(plot) + '</p>' : '') +
            '<div class="hero-actions" style="margin-top:14px;">' +
              '<button class="focusable hero-btn-white" data-details-play="auto">' + ICONS.play + '<span>' + esc(tr('Lecture')) + '</span></button>' +
              '<button class="focusable hero-btn-gray" data-details-play="pick">☰ Sources</button>' +
              '<button class="focusable hero-circle-action" data-details-action="fav" title="' + esc(tr('Ma liste')) + '">' + (isFav ? '♥' : '♡') + '</button>' +
              '<button class="focusable btn-glass" data-details-action="status">' + esc(statusLabel) + '</button>' +
              '<button class="focusable btn-glass" data-details-action="collections">Collections</button>' +
              '<button class="focusable btn-glass" data-details-action="queue">' + (queued ? '✓ En file' : '+ Lire ensuite') + '</button>' +
            '</div>' +
          '</div>' +
        '</div>' +
      '</section>' +
      episodesHtml +
      castHtml +
      similarHtml;
  }

  function renderSearch(App) {
    var Store = root.MonCloudiCore.Store;
    var q = App.searchQuery || '';
    var filter = App.searchFilter || 'all';
    var groups = (App.searchGroups || []).filter(function (g) {
      if (filter === 'all') return true;
      var t = (g[0] && g[0].type) || '';
      if (filter === 'live') return t === 'live' || t === 'tv';
      return t === filter;
    });

    var recentsHtml = '';
    if (!q && Store.library.searchHistory && Store.library.searchHistory.length > 0) {
      recentsHtml = '<div style="padding:0 36px 14px 36px;">' +
        '<div style="display:flex;align-items:center;justify-content:space-between;margin-bottom:8px;">' +
          '<span class="muted" style="font-size:13px;">Recherches récentes</span>' +
          '<button class="focusable btn-glass btn-sm" data-action="clear-search-history">Effacer</button>' +
        '</div>' +
        Store.library.searchHistory.map(function (h) {
          return '<button class="focusable pill" data-search-query="' + esc(h) + '">' + esc(h) + '</button>';
        }).join('') +
      '</div>';
    }

    var resultsHtml = '';
    if (App.searching) {
      resultsHtml = '<div class="message-box"><div class="spinner"></div><p style="margin-top:16px;">Recherche sur tous vos addons…</p></div>';
    } else if (q && groups.length === 0) {
      resultsHtml = '<div class="message-box"><h2>Aucun résultat</h2><p>Aucun titre trouvé pour « ' + esc(q) + ' » dans vos addons actifs.</p></div>';
    } else if (groups.length > 0) {
      resultsHtml = '<div class="poster-grid">' +
        groups.map(function (g) {
          var first = g[0];
          return renderPosterCard(first, {
            showSource: true,
            subtitle: g.length > 1 ? (g.length + ' sources · ' + (first.year || '')) : ([first.year, first.apiName].filter(Boolean).join(' · '))
          });
        }).join('') +
      '</div>';
    }

    return '<div class="screen-header"><h1 class="screen-title">' + esc(tr('Recherche')) + '</h1></div>' +
      '<div class="search-bar-wrap">' +
        '<input id="search-input" class="tv-input focusable" type="text" placeholder="Film, série, animé, chaîne TV…" value="' + esc(q) + '"/>' +
        '<button class="focusable btn-primary" style="margin-left:12px;" data-action="run-search">' + esc(tr('Recherche')) + '</button>' +
      '</div>' +
      '<div style="padding:0 36px 12px 36px;">' +
        [
          { id: 'all', label: tr('Tout') },
          { id: 'movie', label: tr('Films') },
          { id: 'series', label: tr('Séries') },
          { id: 'anime', label: tr('Animés') },
          { id: 'live', label: tr('Direct') }
        ].map(function (f) {
          return '<button class="focusable pill' + (filter === f.id ? ' active' : '') + '" data-search-filter="' + f.id + '">' + esc(f.label) + '</button>';
        }).join('') +
      '</div>' +
      recentsHtml +
      resultsHtml;
  }

  function renderTvGuide(App) {
    var Store = root.MonCloudiCore.Store;
    var Iptv = root.MonCloudiIptv;
    var accounts = (Store.settings.iptvAccounts || []).filter(function (a) { return a.enabled !== false; });
    if (accounts.length === 0) {
      return '<div class="screen-header"><div class="screen-header-left"><button class="focusable icon-circle-btn" data-action="back">←</button><h1 class="screen-title">' + esc(tr('Guide TV')) + '</h1></div></div>' +
        '<div class="message-box"><h2>Aucun compte IPTV</h2><p>Ajoutez un compte Xtream Codes ou une playlist M3U dans Addons → IPTV pour afficher le Guide TV EPG.</p>' +
        '<button class="focusable btn-primary" data-tab="addons">Configurer l’IPTV</button></div>';
    }

    var state = App.guideState;
    var acc = accounts.filter(function (a) { return a.id === state.accountId; })[0] || accounts[0];
    var channels = state.channels || [];
    var groups = [];
    channels.forEach(function (c) { if (c.group && groups.indexOf(c.group) < 0) groups.push(c.group); });

    var filtered = channels.filter(function (c) {
      if (state.onlyFavs) return Store.isChannelFavorite(c.url);
      if (state.group && c.group !== state.group) return false;
      return true;
    }).slice(0, 80);

    var nowMs = Date.now();
    var fmtHHMM = function (ms) {
      var d = new Date(ms);
      var p = function (n) { return n < 10 ? '0' + n : String(n); };
      return p(d.getHours()) + ':' + p(d.getMinutes());
    };

    var rowsHtml = '';
    if (state.loading) {
      rowsHtml = '<div class="message-box"><div class="spinner"></div><p style="margin-top:16px;">Chargement des chaînes et du guide XMLTV…</p></div>';
    } else if (filtered.length === 0) {
      rowsHtml = '<div class="message-box"><h2>Aucune chaîne</h2><p>Changez de catégorie ou vérifiez votre compte IPTV.</p></div>';
    } else {
      rowsHtml = '<div class="epg-table">' +
        filtered.map(function (ch, idx) {
          var isFav = Store.isChannelFavorite(ch.url);
          var progs = (state.epg && ch.epgId && state.epg[ch.epgId.toLowerCase()]) ? state.epg[ch.epgId.toLowerCase()] : [];
          var upcoming = progs.filter(function (p) { return p.stop > nowMs; }).slice(0, 6);
          var slotsHtml = upcoming.length
            ? upcoming.map(function (p) {
                var isNow = p.start <= nowMs && p.stop > nowMs;
                return '<div class="epg-slot' + (isNow ? ' now' : '') + '">' +
                  '<div class="epg-slot-time">' + fmtHHMM(p.start) + ' – ' + fmtHHMM(p.stop) + (isNow ? ' · EN COURS' : '') + '</div>' +
                  '<div class="epg-slot-title">' + esc(p.title) + '</div>' +
                '</div>';
              }).join('')
            : '<div class="epg-slot"><div class="epg-slot-time">Direct</div><div class="epg-slot-title">' + esc(ch.name) + '</div></div>';
          return '<div class="epg-row">' +
            '<button class="focusable epg-channel-btn" data-play-channel="' + idx + '">' +
              (ch.logo ? '<img class="epg-ch-logo" src="' + esc(ch.logo) + '" onerror="this.style.display=\'none\'"/>' : '') +
              '<div style="flex:1;min-width:0;">' +
                '<div class="epg-ch-name">' + (isFav ? '★ ' : '') + esc(ch.name) + '</div>' +
                '<div class="epg-ch-group">' + esc(ch.group) + '</div>' +
              '</div>' +
            '</button>' +
            '<div class="epg-slots">' + slotsHtml + '</div>' +
          '</div>';
        }).join('') +
      '</div>';
    }

    return '<div class="screen-header">' +
        '<div class="screen-header-left">' +
          '<button class="focusable icon-circle-btn" data-action="back">←</button>' +
          '<h1 class="screen-title">' + esc(tr('Guide TV')) + '</h1>' +
        '</div>' +
        '<button class="focusable btn-tonal btn-sm" data-action="reload-guide">↻ Actualiser EPG</button>' +
      '</div>' +
      '<div class="epg-wrap">' +
        '<div style="margin-bottom:14px;">' +
          (accounts.length > 1 ? accounts.map(function (a) {
            return '<button class="focusable pill' + (a.id === acc.id ? ' active' : '') + '" data-guide-acc="' + esc(a.id) + '">' + esc(a.name) + '</button>';
          }).join('') : '') +
          '<button class="focusable pill' + (!state.group && !state.onlyFavs ? ' active' : '') + '" data-guide-group="">Toutes (' + channels.length + ')</button>' +
          '<button class="focusable pill' + (state.onlyFavs ? ' active' : '') + '" data-guide-favs="1">★ Favoris</button>' +
          groups.slice(0, 18).map(function (g) {
            return '<button class="focusable pill' + (state.group === g ? ' active' : '') + '" data-guide-group="' + esc(g) + '">' + esc(g) + '</button>';
          }).join('') +
        '</div>' +
        rowsHtml +
      '</div>';
  }

  function renderLibrary(App) {
    var Store = root.MonCloudiCore.Store;
    var lib = Store.library;
    var sub = App.libraryTab || 'favorites';
    var tabs = [
      { id: 'favorites', label: 'Favoris (' + lib.favorites.length + ')' },
      { id: 'WATCHING', label: 'En cours' },
      { id: 'PLAN_TO_WATCH', label: 'À voir' },
      { id: 'COMPLETED', label: 'Terminés' },
      { id: 'collections', label: 'Collections (' + lib.collections.length + ')' },
      { id: 'queue', label: 'File d’attente (' + lib.playQueue.length + ')' },
      { id: 'history', label: 'Historique (' + lib.history.length + ')' }
    ];

    var body = '';
    if (sub === 'collections') {
      body = '<div style="padding:8px 36px 24px 36px;">' +
        '<button class="focusable btn-primary btn-sm" style="margin-bottom:18px;" data-action="new-collection">+ Nouvelle collection</button>' +
        (lib.collections.length === 0
          ? '<div class="message-box"><h2>Aucune collection</h2><p>Créez des listes personnalisées (ex. « Soirée Ciné », « Classiques »).</p></div>'
          : lib.collections.map(function (col) {
              return '<section class="media-row"><div class="media-row-header" style="padding-left:0;"><h2 class="media-row-title">' + esc(col.name) + ' (' + col.items.length + ')</h2></div>' +
                '<div class="media-strip" style="padding-left:0;">' + col.items.map(function (it) { return renderPosterCard(it); }).join('') + '</div></section>';
            }).join('')) +
      '</div>';
    } else {
      var list = [];
      if (sub === 'favorites') list = lib.favorites;
      else if (sub === 'queue') list = lib.playQueue;
      else if (sub === 'history') list = lib.history.map(function (h) { return h.item; });
      else {
        Object.keys(lib.statuses || {}).forEach(function (k) {
          if (lib.statuses[k] && lib.statuses[k].status === sub) list.push(lib.statuses[k].item);
        });
      }
      body = list.length === 0
        ? '<div class="message-box"><h2>Rien ici pour le moment</h2><p>Ajoutez vos films et séries depuis leurs fiches détails.</p></div>'
        : '<div class="poster-grid">' + list.map(function (it) { return renderPosterCard(it, { showSource: true }); }).join('') + '</div>';
    }

    return '<div class="screen-header">' +
        '<h1 class="screen-title">' + esc(tr('Bibliothèque')) + '</h1>' +
        '<button class="focusable btn-tonal btn-sm" data-action="open-stats">📊 Statistiques</button>' +
      '</div>' +
      '<div style="padding:0 36px 12px 36px;">' +
        tabs.map(function (t) {
          return '<button class="focusable pill' + (sub === t.id ? ' active' : '') + '" data-lib-tab="' + t.id + '">' + esc(t.label) + '</button>';
        }).join('') +
      '</div>' +
      body;
  }

  function renderStats() {
    var lib = root.MonCloudiCore.Store.library;
    var totalHours = ((lib.watchSecondsTotal || 0) / 3600).toFixed(1);
    var watchedCount = Object.keys(lib.watched || {}).length;
    var activeDays = Object.keys(lib.dailyWatchSeconds || {}).length;
    return '<div class="screen-header">' +
        '<div class="screen-header-left">' +
          '<button class="focusable icon-circle-btn" data-action="back">←</button>' +
          '<h1 class="screen-title">Statistiques</h1>' +
        '</div>' +
      '</div>' +
      '<div class="stats-grid">' +
        '<div class="stat-card"><div class="stat-value">' + totalHours + ' h</div><div class="stat-label">Temps de visionnage</div></div>' +
        '<div class="stat-card"><div class="stat-value">' + watchedCount + '</div><div class="stat-label">Titres / épisodes terminés</div></div>' +
        '<div class="stat-card"><div class="stat-value">' + lib.favorites.length + '</div><div class="stat-label">Dans Ma liste</div></div>' +
        '<div class="stat-card"><div class="stat-value">' + activeDays + ' j</div><div class="stat-label">Jours actifs</div></div>' +
      '</div>';
  }

  function renderAddons(App) {
    var Store = root.MonCloudiCore.Store;
    var s = Store.settings;
    var tab = App.addonsTab || 'all';
    var acc = s.stremioAccount;
    var stremioCount = (s.stremioAddons || []).length;
    var iptvCount = (s.iptvAccounts || []).length;
    var total = stremioCount + iptvCount;

    var stremioCardHtml = '<div class="stremio-account-card">' +
      '<div style="display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;">' +
        '<div style="flex:1;min-width:300px;padding-right:16px;">' +
          '<div style="display:flex;align-items:center;margin-bottom:6px;">' +
            '<h3 style="font-family:var(--font-display);font-size:20px;">Compte Stremio</h3>' +
            (acc && acc.authKey ? '<span class="tag-pill tag-ok">Connecté</span>' : '<span class="tag-pill tag-stremio">Synchro auto</span>') +
          '</div>' +
          (acc && acc.authKey
            ? '<p class="muted" style="font-size:14px;">' + esc(acc.email) + ' · ' + s.stremioAddons.filter(function (a) { return a.fromAccount; }).length + ' addon(s) synchronisé(s)' +
              (acc.lastSyncAt ? (' · ' + new Date(acc.lastSyncAt).toLocaleString()) : '') + '</p>'
            : '<p class="muted" style="font-size:14px;">Connectez votre compte Stremio (en 1 scan QR code sur votre téléphone ou par e-mail) pour importer et synchroniser automatiquement tous vos addons.</p>') +
        '</div>' +
        '<div class="row-gap" style="margin-top:8px;">' +
          (acc && acc.authKey
            ? '<button class="focusable btn-primary btn-sm" data-action="stremio-sync-now">↻ Synchroniser maintenant</button>' +
              '<button class="focusable btn-danger btn-sm" data-action="stremio-logout">Déconnecter</button>'
            : '<button class="focusable btn-primary btn-sm" data-action="stremio-qr-login">📱 Connexion rapide (QR / Code)</button>' +
              '<button class="focusable btn-tonal btn-sm" data-action="stremio-email-login">Connexion par e-mail</button>') +
        '</div>' +
      '</div>' +
    '</div>';

    var body = '';
    if (tab === 'all' || tab === 'stremio') {
      body += stremioCardHtml;
    }
    if (tab === 'stremio') {
      body += '<div style="margin-bottom:18px;" class="row-gap">' +
        '<button class="focusable btn-tonal btn-sm" data-action="add-stremio-manual">+ Ajouter un addon Stremio manuellement (manifest.json)</button>' +
      '</div>';
    }
    if (tab === 'iptv') {
      body += '<div style="margin-bottom:18px;" class="row-gap">' +
        '<button class="focusable btn-primary btn-sm" data-action="add-iptv">+ Ajouter un compte IPTV (Xtream / M3U)</button>' +
      '</div>';
    }
    if (tab === 'all') {
      body += '<div style="margin-bottom:18px;" class="row-gap">' +
        '<button class="focusable btn-tonal btn-sm" data-action="add-stremio-manual">+ Addon Stremio</button>' +
        '<button class="focusable btn-tonal btn-sm" data-action="add-iptv">+ Compte IPTV</button>' +
      '</div>';
    }

    if ((tab === 'all' || tab === 'iptv') && iptvCount > 0) {
      s.iptvAccounts.forEach(function (ip) {
        body += '<div class="addon-card">' +
          '<div class="addon-card-main">' +
            '<div class="addon-card-title">' + esc(ip.name) + '<span class="tag-pill tag-iptv">IPTV · ' + esc(ip.type) + '</span>' +
              '<span class="tag-pill ' + (ip.enabled !== false ? 'tag-ok' : 'tag-warn') + '">' + (ip.enabled !== false ? 'Actif' : 'Désactivé') + '</span></div>' +
            '<div class="addon-card-sub">' + esc(ip.url) + '</div>' +
          '</div>' +
          '<div class="row-gap">' +
            '<button class="focusable btn-tonal btn-sm" data-iptv-test="' + esc(ip.id) + '">Tester</button>' +
            '<button class="focusable btn-tonal btn-sm" data-iptv-edit="' + esc(ip.id) + '">Modifier</button>' +
            '<button class="focusable btn-tonal btn-sm" data-iptv-toggle="' + esc(ip.id) + '">' + (ip.enabled !== false ? 'Désactiver' : 'Activer') + '</button>' +
            '<button class="focusable btn-danger btn-sm" data-iptv-del="' + esc(ip.id) + '">Supprimer</button>' +
          '</div>' +
        '</div>';
      });
    }

    if ((tab === 'all' || tab === 'stremio') && stremioCount > 0) {
      s.stremioAddons.forEach(function (ad, idx) {
        body += '<div class="addon-card">' +
          '<div class="addon-card-main">' +
            '<div class="addon-card-title">' + esc(ad.name || ad.manifestUrl) +
              '<span class="tag-pill tag-stremio">' + (ad.fromAccount ? 'Compte Stremio' : 'Stremio') + '</span>' +
              '<span class="tag-pill ' + (ad.enabled !== false ? 'tag-ok' : 'tag-warn') + '">' + (ad.enabled !== false ? 'Actif' : 'Désactivé') + '</span></div>' +
            '<div class="addon-card-sub">' + esc(ad.manifestUrl) + '</div>' +
          '</div>' +
          '<div class="row-gap">' +
            '<button class="focusable btn-tonal btn-sm" data-stremio-toggle="' + idx + '">' + (ad.enabled !== false ? 'Désactiver' : 'Activer') + '</button>' +
            '<button class="focusable btn-danger btn-sm" data-stremio-del="' + idx + '">Supprimer</button>' +
          '</div>' +
        '</div>';
      });
    }

    if (total === 0) {
      body += '<div class="message-box" style="padding-top:24px;"><h2>Aucun addon installé</h2><p>Connectez votre compte Stremio ci-dessus ou ajoutez un addon Stremio / compte IPTV. Note : sur Samsung TizenOS, seuls les addons Stremio (HTTP/Debrid) et l’IPTV sont pris en charge nativement (les extensions Android .cs3 nécessitent PC ou Android TV).</p></div>';
    }

    return '<div class="screen-header">' +
        '<h1 class="screen-title">Addons</h1>' +
        '<button class="focusable btn-primary btn-sm" data-action="sync-all-addons">↻ Tout synchroniser</button>' +
      '</div>' +
      '<div style="padding:0 36px 12px 36px;">' +
        '<button class="focusable pill' + (tab === 'all' ? ' active' : '') + '" data-addons-tab="all">Tous mes addons (' + total + ')</button>' +
        '<button class="focusable pill' + (tab === 'stremio' ? ' active' : '') + '" data-addons-tab="stremio">Stremio (' + stremioCount + ')</button>' +
        '<button class="focusable pill' + (tab === 'iptv' ? ' active' : '') + '" data-addons-tab="iptv">IPTV (' + iptvCount + ')</button>' +
      '</div>' +
      '<div class="addons-wrap">' + body + '</div>';
  }

  function renderSettings(App) {
    var Store = root.MonCloudiCore.Store;
    var Avatars = root.MonCloudiAvatars;
    var p = Store.getProfile();
    var s = Store.settings;
    var pages = [
      { id: 'general', title: tr('Général') },
      { id: 'player', title: tr('Lecteur') },
      { id: 'subtitles', title: tr('Sous-titres') },
      { id: 'providers', title: tr('Fournisseurs') },
      { id: 'layout', title: tr('Disposition') },
      { id: 'updates', title: tr('Mises à jour et Sauvegarde') },
      { id: 'accounts', title: tr('Comptes et Sécurité') }
    ];

    return '<div class="settings-wrap">' +
      '<button class="focusable settings-profile-banner" data-action="open-profiles">' +
        Avatars.renderAvatarHtml(p.avatar, p.color, p.name, 68, 18) +
        '<div style="margin-left:18px;">' +
          '<div style="font-family:var(--font-display);font-size:28px;font-weight:700;">' + esc(p.name) + '</div>' +
          '<div class="muted" style="font-size:14px;">Changer ou gérer les profils</div>' +
        '</div>' +
      '</button>' +
      pages.map(function (pg) {
        return '<button class="focusable settings-row" data-settings-page="' + pg.id + '">' +
          '<span>' + esc(pg.title) + '</span><span>›</span>' +
        '</button>';
      }).join('') +
      '<p style="text-align:center;color:#CCCCCC;font-size:15px;margin-top:32px;">MonCloudi ' + Store.APP_VERSION + '  •  Samsung TV TizenOS</p>' +
    '</div>';
  }

  function renderSettingsSub(App, page) {
    var Store = root.MonCloudiCore.Store;
    var s = Store.settings;
    var titles = {
      general: tr('Général'), player: tr('Lecteur'), subtitles: tr('Sous-titres'),
      providers: tr('Fournisseurs'), layout: tr('Disposition'),
      updates: tr('Mises à jour et Sauvegarde'), accounts: tr('Comptes et Sécurité')
    };

    var content = '';
    if (page === 'general') {
      content = '<div class="settings-card"><h4>Langue de l’interface (7 langues + Arabe RTL)</h4><div>' +
        Store.LANGUAGES.map(function (l) {
          return '<button class="focusable pill' + (s.language === l.code ? ' active' : '') + '" data-set-key="language" data-set-val="' + l.code + '">' + esc(l.label) + '</button>';
        }).join('') +
      '</div></div>' +
      '<div class="settings-card"><h4>Historique de recherche</h4><p>Mémorise vos dernières recherches localement sur cette TV.</p>' +
        '<button class="focusable btn-tonal btn-sm" data-toggle-key="searchHistoryEnabled">' + (s.searchHistoryEnabled ? 'Activé' : 'Désactivé') + '</button></div>';
    } else if (page === 'player') {
      content = '<div class="settings-card"><h4>Qualité préférée</h4><div>' +
        [{ v: '', l: 'Meilleure' }, { v: '2160', l: '4K' }, { v: '1080', l: '1080p' }, { v: '720', l: '720p' }].map(function (q) {
          var cur = s.preferredQuality ? String(s.preferredQuality) : '';
          return '<button class="focusable pill' + (cur === q.v ? ' active' : '') + '" data-set-quality="' + q.v + '">' + q.l + '</button>';
        }).join('') +
      '</div></div>' +
      '<div class="settings-card"><h4>Lecture automatique</h4><div class="row-gap">' +
        '<button class="focusable btn-tonal btn-sm" data-toggle-key="autoPlayBestSource">Meilleure source auto : ' + (s.autoPlayBestSource ? 'Oui' : 'Non') + '</button>' +
        '<button class="focusable btn-tonal btn-sm" data-toggle-key="autoPlayNextEpisode">Épisode suivant auto : ' + (s.autoPlayNextEpisode ? 'Oui' : 'Non') + '</button>' +
        '<button class="focusable btn-tonal btn-sm" data-toggle-key="resumePlayback">Reprendre la lecture : ' + (s.resumePlayback ? 'Oui' : 'Non') + '</button>' +
      '</div></div>';
    } else if (page === 'subtitles') {
      content = '<div class="settings-card"><h4>Taille des sous-titres</h4><div>' +
        [40, 50, 55, 65, 75].map(function (sz) {
          return '<button class="focusable pill' + (s.subtitleSize === sz ? ' active' : '') + '" data-set-num="subtitleSize" data-set-val="' + sz + '">' + sz + '</button>';
        }).join('') +
      '</div></div>' +
      '<div class="settings-card"><h4>Style des sous-titres</h4><div class="row-gap">' +
        ['#FFFFFF', '#FDE047', '#38BDF8', '#4ADE80'].map(function (col) {
          return '<button class="focusable swatch' + (s.subtitleColor === col ? ' active' : '') + '" style="background:' + col + ';color:#111;" data-set-key="subtitleColor" data-set-val="' + col + '">' + (s.subtitleColor === col ? '✓' : '') + '</button>';
        }).join('') +
        '<button class="focusable btn-tonal btn-sm" data-toggle-key="subtitleBold">Gras : ' + (s.subtitleBold ? 'Oui' : 'Non') + '</button>' +
      '</div></div>';
    } else if (page === 'providers') {
      content = '<div class="settings-card"><h4>Contenu adulte (NSFW)</h4><p>Masqué automatiquement dans les profils Enfant.</p>' +
        '<button class="focusable btn-tonal btn-sm" data-toggle-key="nsfw">' + (s.nsfw ? 'Autorisé' : 'Masqué') + '</button></div>';
    } else if (page === 'layout') {
      content = '<div class="settings-card"><h4>Thème de fond (6 thèmes identiques au PC)</h4><div>' +
        Store.THEMES.map(function (t) {
          return '<button class="focusable pill' + (s.theme === t.id ? ' active' : '') + '" data-set-key="theme" data-set-val="' + t.id + '">' + esc(t.label) + '</button>';
        }).join('') +
      '</div></div>' +
      '<div class="settings-card"><h4>Couleur d’accentuation (10 couleurs PC)</h4><div class="swatches">' +
        Store.PRIMARY_CHOICES.map(function (c) {
          var act = s.primaryColor.toLowerCase() === c.hex.toLowerCase();
          return '<div class="swatch-wrap"><button class="focusable swatch' + (act ? ' active' : '') + '" style="background:' + c.hex + ';" data-set-key="primaryColor" data-set-val="' + c.hex + '">' + (act ? '✓' : '') + '</button><span class="swatch-label">' + esc(c.label) + '</span></div>';
        }).join('') +
      '</div></div>' +
      '<div class="settings-card"><h4>Options d’affichage</h4><div class="row-gap">' +
        '<button class="focusable btn-tonal btn-sm" data-toggle-key="showHero">Bannière Hero : ' + (s.showHero ? 'Oui' : 'Non') + '</button>' +
        '<button class="focusable btn-tonal btn-sm" data-toggle-key="showCast">Distribution : ' + (s.showCast ? 'Oui' : 'Non') + '</button>' +
        '<button class="focusable btn-tonal btn-sm" data-toggle-key="showClock">Horloge : ' + (s.showClock ? 'Oui' : 'Non') + '</button>' +
      '</div></div>';
    } else if (page === 'updates') {
      content = '<div class="settings-card"><h4>Mise à jour MonCloudi Samsung TV (v' + Store.APP_VERSION + ')</h4><p>Vérifie la dernière release officielle sur GitHub (Nikola17/MonCloudi).</p>' +
        '<button class="focusable btn-primary btn-sm" data-action="check-updates">Vérifier les mises à jour</button></div>' +
      '<div class="settings-card"><h4>Sauvegarde & Restauration</h4><p>Exporte ou restaure vos réglages, profils, favoris et addons au format JSON.</p>' +
        '<div class="row-gap">' +
          '<button class="focusable btn-tonal btn-sm" data-action="export-backup">Voir / Exporter JSON</button>' +
          '<button class="focusable btn-tonal btn-sm" data-action="import-backup">Importer JSON</button>' +
        '</div></div>';
    } else if (page === 'accounts') {
      var stAcc = s.stremioAccount;
      content = '<div class="settings-card"><h4>Profils utilisateurs (' + s.profiles.length + ')</h4><p>32 avatars illustrés, favoris, collections et reprises séparés par membre.</p>' +
        '<div class="row-gap">' +
          '<button class="focusable btn-primary btn-sm" data-action="open-profiles">Ouvrir « Qui regarde ? »</button>' +
          '<button class="focusable btn-tonal btn-sm" data-toggle-key="askProfileAtStartup">Demander au démarrage : ' + (s.askProfileAtStartup ? 'Oui' : 'Non') + '</button>' +
        '</div></div>' +
      '<div class="settings-card"><h4>Compte Stremio</h4><p>' +
        (stAcc && stAcc.authKey ? ('Connecté : ' + esc(stAcc.email) + ' · ' + s.stremioAddons.filter(function (a) { return a.fromAccount; }).length + ' addon(s) synchronisé(s)') : 'Connectez votre compte Stremio pour synchroniser automatiquement tous vos addons.') +
        '</p><div class="row-gap">' +
          (stAcc && stAcc.authKey
            ? '<button class="focusable btn-primary btn-sm" data-action="stremio-sync-now">↻ Synchroniser maintenant</button><button class="focusable btn-danger btn-sm" data-action="stremio-logout">Déconnecter</button>'
            : '<button class="focusable btn-primary btn-sm" data-action="stremio-qr-login">📱 Connexion QR / Code</button><button class="focusable btn-tonal btn-sm" data-action="stremio-email-login">Connexion par e-mail</button>') +
        '</div></div>' +
      '<div class="settings-card"><h4>Code PIN parental & Clé TMDB (optionnelle)</h4>' +
        '<div class="row-gap">' +
          '<button class="focusable btn-tonal btn-sm" data-action="edit-pin">Code parental : ' + (s.parentalPin ? 'Défini (••••)' : 'Désactivé') + '</button>' +
          '<button class="focusable btn-tonal btn-sm" data-action="edit-tmdb">Clé TMDB : ' + (s.tmdbApiKey ? 'Configurée' : 'Optionnelle') + '</button>' +
        '</div></div>';
    }

    return '<div class="screen-header"><div class="screen-header-left">' +
        '<button class="focusable icon-circle-btn" data-action="back">←</button>' +
        '<h1 class="screen-title">' + esc(titles[page] || page) + '</h1>' +
      '</div></div>' +
      '<div class="settings-wrap" style="padding-top:8px;">' + content + '</div>';
  }

  root.MonCloudiUI = {
    esc: esc,
    renderSidebar: renderSidebar,
    renderHome: renderHome,
    renderHeroSection: renderHeroSection,
    renderCategory: renderCategory,
    renderDetails: renderDetails,
    renderSearch: renderSearch,
    renderTvGuide: renderTvGuide,
    renderLibrary: renderLibrary,
    renderStats: renderStats,
    renderAddons: renderAddons,
    renderSettings: renderSettings,
    renderSettingsSub: renderSettingsSub
  };
})(typeof window !== 'undefined' ? window : globalThis);
