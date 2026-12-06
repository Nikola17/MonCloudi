/* Core state store, themes, accents, i18n, profiles, library, stats & updates (1:1 Desktop PC parity) */
(function (root) {
  'use strict';

  var APP_VERSION = '3.9.0';
  var STORAGE_SETTINGS_KEY = 'moncloudi_tizen_settings_v1';
  var STORAGE_LIB_PREFIX = 'moncloudi_tizen_lib_v1_';

  // Exact 6 PC Themes from Theme.kt
  var THEMES = [
    { id: 'black', label: 'Noir AMOLED', bg: '#000000', sidebar: '#1A1A1A', surface: '#1C1C1E', surfaceHigh: '#26262A' },
    { id: 'dark', label: 'Sombre', bg: '#111111', sidebar: '#1A1A1A', surface: '#1C1C1E', surfaceHigh: '#26262A' },
    { id: 'gray', label: 'Gris ardoise', bg: '#1C1C1E', sidebar: '#26262A', surface: '#2A2A2E', surfaceHigh: '#34343A' },
    { id: 'navy', label: 'Bleu nuit', bg: '#070B17', sidebar: '#0E1527', surface: '#131C33', surfaceHigh: '#1C2744' },
    { id: 'wine', label: 'Bordeaux', bg: '#120709', sidebar: '#1E0E12', surface: '#26131A', surfaceHigh: '#331A22' },
    { id: 'forest', label: 'Forêt', bg: '#06100B', sidebar: '#0D1A13', surface: '#13241B', surfaceHigh: '#1B3024' }
  ];

  // Exact 10 PC Primary Accent Colors from Theme.kt
  var PRIMARY_CHOICES = [
    { hex: '#3D50FA', label: 'Normal' },
    { hex: '#7B61FF', label: 'Violet' },
    { hex: '#E91E63', label: 'Rose' },
    { hex: '#F44336', label: 'Rouge' },
    { hex: '#FF9800', label: 'Orange' },
    { hex: '#FFC107', label: 'Jaune' },
    { hex: '#4CAF50', label: 'Vert' },
    { hex: '#00BCD4', label: 'Cyan' },
    { hex: '#2196F3', label: 'Bleu' },
    { hex: '#9E9E9E', label: 'Gris' }
  ];

  // Exact 7 PC Languages (with RTL for Arabic)
  var LANGUAGES = [
    { code: 'fr', label: 'Français', rtl: false },
    { code: 'en', label: 'English', rtl: false },
    { code: 'es', label: 'Español', rtl: false },
    { code: 'de', label: 'Deutsch', rtl: false },
    { code: 'pt', label: 'Português', rtl: false },
    { code: 'it', label: 'Italiano', rtl: false },
    { code: 'ar', label: 'العربية', rtl: true }
  ];

  var WATCH_STATUSES = [
    { id: 'WATCHING', label: 'En cours' },
    { id: 'PLAN_TO_WATCH', label: 'À voir' },
    { id: 'COMPLETED', label: 'Terminé' },
    { id: 'ON_HOLD', label: 'En pause' },
    { id: 'DROPPED', label: 'Abandonné' }
  ];

  function defaultProfile() {
    return {
      id: 'default',
      name: 'Défaut',
      color: '#3D50FA',
      avatar: 'classic_smile',
      pin: null,
      kids: false,
      maxAge: 12,
      blockUnrated: false
    };
  }

  function defaultSettings() {
    return {
      stremioAddons: [],
      stremioAccount: null,
      iptvAccounts: [],
      homeProvider: null,
      language: 'fr',
      searchHistoryEnabled: true,
      checkAppUpdates: true,
      preferredQuality: null,
      autoPlayBestSource: true,
      autoPlayNextEpisode: true,
      resumePlayback: true,
      playbackSpeed: 1.0,
      audioLanguages: 'fr,fre,fra,french',
      subtitleLanguages: 'fr,fre,fra,french',
      subtitleSize: 55,
      subtitleColor: '#FFFFFF',
      subtitleOutlineColor: '#000000',
      subtitleBackground: 35,
      subtitleBold: false,
      nsfw: false,
      theme: 'black',
      primaryColor: '#3D50FA',
      showHero: true,
      showCast: true,
      showClock: false,
      tmdbApiKey: '',
      parentalPin: null,
      profiles: [defaultProfile()],
      currentProfile: 'default',
      askProfileAtStartup: true,
      firstLaunchDone: false
    };
  }

  function defaultLibrary() {
    return {
      favorites: [],
      history: [],
      watched: {},
      progress: {},
      statuses: {},
      collections: [],
      playQueue: [],
      channelFavorites: [],
      searchHistory: [],
      watchSecondsTotal: 0,
      dailyWatchSeconds: {}
    };
  }

  function safeStorageGet(key) {
    try {
      if (typeof localStorage === 'undefined') return null;
      return localStorage.getItem(key);
    } catch (e) {
      return null;
    }
  }

  function safeStorageSet(key, val) {
    try {
      if (typeof localStorage === 'undefined') return;
      localStorage.setItem(key, val);
    } catch (e) {
      // Ignore quota errors cleanly
    }
  }

  function hexToRgba(hex, alpha) {
    var clean = String(hex || '#3D50FA').replace('#', '');
    if (clean.length === 3) clean = clean[0] + clean[0] + clean[1] + clean[1] + clean[2] + clean[2];
    var num = parseInt(clean, 16);
    if (isNaN(num)) num = 0x3D50FA;
    var r = (num >> 16) & 255;
    var g = (num >> 8) & 255;
    var b = num & 255;
    return 'rgba(' + r + ',' + g + ',' + b + ',' + alpha + ')';
  }

  function itemKey(apiName, url) {
    return String(apiName || '') + '|' + String(url || '');
  }

  var Store = {
    APP_VERSION: APP_VERSION,
    THEMES: THEMES,
    PRIMARY_CHOICES: PRIMARY_CHOICES,
    LANGUAGES: LANGUAGES,
    WATCH_STATUSES: WATCH_STATUSES,
    settings: defaultSettings(),
    library: defaultLibrary(),
    listeners: [],

    init: function () {
      var raw = safeStorageGet(STORAGE_SETTINGS_KEY);
      if (raw) {
        try {
          var parsed = JSON.parse(raw);
          this.settings = Object.assign(defaultSettings(), parsed);
          if (!Array.isArray(this.settings.profiles) || this.settings.profiles.length === 0) {
            this.settings.profiles = [defaultProfile()];
          }
        } catch (e) {
          this.settings = defaultSettings();
        }
      }
      this.loadLibrary(this.settings.currentProfile);
      this.applyTheme();
    },

    subscribe: function (fn) {
      this.listeners.push(fn);
    },

    notify: function () {
      for (var i = 0; i < this.listeners.length; i++) {
        try { this.listeners[i](); } catch (e) {}
      }
    },

    getProfile: function () {
      var id = this.settings.currentProfile;
      for (var i = 0; i < this.settings.profiles.length; i++) {
        if (this.settings.profiles[i].id === id) return this.settings.profiles[i];
      }
      return this.settings.profiles[0] || defaultProfile();
    },

    updateSettings: function (patch) {
      var next = typeof patch === 'function' ? patch(Object.assign({}, this.settings)) : Object.assign({}, this.settings, patch);
      this.settings = next;
      safeStorageSet(STORAGE_SETTINGS_KEY, JSON.stringify(this.settings));
      this.applyTheme();
      this.notify();
    },

    loadLibrary: function (profileId) {
      var raw = safeStorageGet(STORAGE_LIB_PREFIX + (profileId || 'default'));
      if (raw) {
        try {
          this.library = Object.assign(defaultLibrary(), JSON.parse(raw));
          return;
        } catch (e) {}
      }
      this.library = defaultLibrary();
    },

    saveLibrary: function () {
      var pid = this.settings.currentProfile || 'default';
      safeStorageSet(STORAGE_LIB_PREFIX + pid, JSON.stringify(this.library));
      this.notify();
    },

    switchProfile: function (profileId) {
      this.settings.currentProfile = profileId;
      safeStorageSet(STORAGE_SETTINGS_KEY, JSON.stringify(this.settings));
      this.loadLibrary(profileId);
      this.notify();
    },

    deleteProfile: function (profileId) {
      if (profileId === 'default' || profileId === this.settings.currentProfile) return;
      this.settings.profiles = this.settings.profiles.filter(function (p) { return p.id !== profileId; });
      safeStorageSet(STORAGE_SETTINGS_KEY, JSON.stringify(this.settings));
      try { if (typeof localStorage !== 'undefined') localStorage.removeItem(STORAGE_LIB_PREFIX + profileId); } catch (e) {}
      this.notify();
    },

    pinRequiredFor: function (targetProfile) {
      var active = this.getProfile();
      if (active.kids && !targetProfile.kids && this.settings.parentalPin) return this.settings.parentalPin;
      if (targetProfile.pin) return targetProfile.pin;
      return null;
    },

    applyTheme: function () {
      if (typeof document === 'undefined' || !document.body) return;
      var t = THEMES[0];
      for (var i = 0; i < THEMES.length; i++) {
        if (THEMES[i].id === this.settings.theme) { t = THEMES[i]; break; }
      }
      var primary = this.settings.primaryColor || '#3D50FA';
      var style = document.documentElement.style;
      style.setProperty('--bg', t.bg);
      style.setProperty('--sidebar', t.sidebar);
      style.setProperty('--surface', t.surface);
      style.setProperty('--surface-high', t.surfaceHigh);
      style.setProperty('--primary', primary);
      style.setProperty('--primary-soft', hexToRgba(primary, 0.2));
      style.setProperty('--primary-glow', hexToRgba(primary, 0.42));
      document.body.setAttribute('data-theme', t.id);

      var langSpec = LANGUAGES[0];
      for (var j = 0; j < LANGUAGES.length; j++) {
        if (LANGUAGES[j].code === this.settings.language) { langSpec = LANGUAGES[j]; break; }
      }
      document.documentElement.setAttribute('lang', langSpec.code);
      document.documentElement.setAttribute('dir', langSpec.rtl ? 'rtl' : 'ltr');
    },

    isFavorite: function (apiName, url) {
      var k = itemKey(apiName, url);
      return this.library.favorites.some(function (f) { return itemKey(f.apiName, f.url) === k; });
    },

    toggleFavorite: function (item) {
      var k = itemKey(item.apiName, item.url);
      if (this.isFavorite(item.apiName, item.url)) {
        this.library.favorites = this.library.favorites.filter(function (f) { return itemKey(f.apiName, f.url) !== k; });
        this.saveLibrary();
        return false;
      }
      this.library.favorites.unshift({
        apiName: item.apiName,
        name: item.name,
        url: item.url,
        posterUrl: item.posterUrl || null,
        type: item.type || 'movie',
        year: item.year || null
      });
      this.saveLibrary();
      return true;
    },

    getStatus: function (apiName, url) {
      var entry = this.library.statuses[itemKey(apiName, url)];
      return entry ? entry.status : null;
    },

    setStatus: function (item, statusId) {
      var k = itemKey(item.apiName, item.url);
      if (!statusId) {
        delete this.library.statuses[k];
      } else {
        this.library.statuses[k] = {
          item: {
            apiName: item.apiName,
            name: item.name,
            url: item.url,
            posterUrl: item.posterUrl || null,
            type: item.type || 'movie',
            year: item.year || null
          },
          status: statusId,
          updatedAt: Date.now()
        };
      }
      this.saveLibrary();
    },

    isQueued: function (apiName, url) {
      var k = itemKey(apiName, url);
      return this.library.playQueue.some(function (q) { return itemKey(q.apiName, q.url) === k; });
    },

    toggleQueued: function (item) {
      var k = itemKey(item.apiName, item.url);
      if (this.isQueued(item.apiName, item.url)) {
        this.library.playQueue = this.library.playQueue.filter(function (q) { return itemKey(q.apiName, q.url) !== k; });
        this.saveLibrary();
        return false;
      }
      this.library.playQueue.push({
        apiName: item.apiName,
        name: item.name,
        url: item.url,
        posterUrl: item.posterUrl || null,
        type: item.type || 'movie',
        year: item.year || null
      });
      this.saveLibrary();
      return true;
    },

    createCollection: function (name) {
      var clean = String(name || '').trim();
      if (!clean) return null;
      var col = { id: 'col_' + Date.now().toString(36), name: clean, items: [] };
      this.library.collections.push(col);
      this.saveLibrary();
      return col;
    },

    toggleInCollection: function (colId, item) {
      var k = itemKey(item.apiName, item.url);
      for (var i = 0; i < this.library.collections.length; i++) {
        var col = this.library.collections[i];
        if (col.id !== colId) continue;
        var idx = -1;
        for (var j = 0; j < col.items.length; j++) {
          if (itemKey(col.items[j].apiName, col.items[j].url) === k) { idx = j; break; }
        }
        if (idx >= 0) {
          col.items.splice(idx, 1);
          this.saveLibrary();
          return false;
        }
        col.items.unshift({
          apiName: item.apiName,
          name: item.name,
          url: item.url,
          posterUrl: item.posterUrl || null,
          type: item.type || 'movie',
          year: item.year || null
        });
        this.saveLibrary();
        return true;
      }
      return false;
    },

    isChannelFavorite: function (url) {
      return this.library.channelFavorites.some(function (c) { return c.url === url; });
    },

    toggleChannelFavorite: function (channel) {
      if (this.isChannelFavorite(channel.url)) {
        this.library.channelFavorites = this.library.channelFavorites.filter(function (c) { return c.url !== channel.url; });
        this.saveLibrary();
        return false;
      }
      this.library.channelFavorites.unshift({
        name: channel.name,
        url: channel.url,
        logo: channel.logo || null,
        group: channel.group || ''
      });
      this.saveLibrary();
      return true;
    },

    recordProgress: function (item, episodeData, episodeLabel, posSec, durSec, deltaWatchedSec) {
      var k = itemKey(item.apiName, episodeData || item.url);
      var frac = durSec > 0 ? Math.max(0, Math.min(1, posSec / durSec)) : 0;
      this.library.progress[k] = { positionSec: posSec, durationSec: durSec, fraction: frac, updatedAt: Date.now() };
      if (frac >= 0.9) this.library.watched[k] = true;

      // Update history (most recent first, deduplicated by item)
      var itemK = itemKey(item.apiName, item.url);
      this.library.history = this.library.history.filter(function (h) { return itemKey(h.item.apiName, h.item.url) !== itemK; });
      this.library.history.unshift({
        item: {
          apiName: item.apiName,
          name: item.name,
          url: item.url,
          posterUrl: item.posterUrl || null,
          backdropUrl: item.backdropUrl || null,
          type: item.type || 'movie',
          year: item.year || null
        },
        episodeData: episodeData || item.url,
        episodeLabel: episodeLabel || null,
        watchedAt: Date.now()
      });
      if (this.library.history.length > 80) this.library.history.length = 80;

      if (deltaWatchedSec && deltaWatchedSec > 0) {
        this.library.watchSecondsTotal = (this.library.watchSecondsTotal || 0) + deltaWatchedSec;
        var day = new Date().toISOString().slice(0, 10);
        this.library.dailyWatchSeconds[day] = (this.library.dailyWatchSeconds[day] || 0) + deltaWatchedSec;
      }
      this.saveLibrary();
    },

    getProgress: function (apiName, episodeData) {
      return this.library.progress[itemKey(apiName, episodeData)] || null;
    },

    isWatched: function (apiName, episodeData) {
      return !!this.library.watched[itemKey(apiName, episodeData)];
    },

    addSearchHistory: function (query) {
      if (!this.settings.searchHistoryEnabled) return;
      var q = String(query || '').trim();
      if (!q) return;
      this.library.searchHistory = [q].concat(this.library.searchHistory.filter(function (x) { return x.toLowerCase() !== q.toLowerCase(); })).slice(0, 15);
      this.saveLibrary();
    },

    clearSearchHistory: function () {
      this.library.searchHistory = [];
      this.saveLibrary();
    },

    exportBackupJson: function () {
      var libs = {};
      for (var i = 0; i < this.settings.profiles.length; i++) {
        var pid = this.settings.profiles[i].id;
        var raw = safeStorageGet(STORAGE_LIB_PREFIX + pid);
        if (raw) { try { libs[pid] = JSON.parse(raw); } catch (e) {} }
      }
      return JSON.stringify({ app: 'MonCloudi', version: APP_VERSION, exportedAt: Date.now(), settings: this.settings, libraries: libs }, null, 2);
    },

    importBackupJson: function (jsonText) {
      var parsed = JSON.parse(jsonText);
      if (!parsed || !parsed.settings) throw new Error('Format de sauvegarde invalide');
      this.settings = Object.assign(defaultSettings(), parsed.settings);
      safeStorageSet(STORAGE_SETTINGS_KEY, JSON.stringify(this.settings));
      if (parsed.libraries) {
        var keys = Object.keys(parsed.libraries);
        for (var i = 0; i < keys.length; i++) {
          safeStorageSet(STORAGE_LIB_PREFIX + keys[i], JSON.stringify(parsed.libraries[keys[i]]));
        }
      }
      this.loadLibrary(this.settings.currentProfile);
      this.applyTheme();
      this.notify();
    }
  };

  var I18n = {
    tr: function (frText) {
      var lang = Store.settings.language || 'fr';
      if (lang === 'fr') return frText;
      var dicts = root.MONCLOUDI_I18N || {};
      var dict = dicts[lang];
      return (dict && dict[frText]) ? dict[frText] : frText;
    }
  };

  function isNewerVersion(remote, current) {
    var a = String(remote || '').replace(/^v/i, '').split('.').map(function (n) { return parseInt(n, 10) || 0; });
    var b = String(current || '').replace(/^v/i, '').split('.').map(function (n) { return parseInt(n, 10) || 0; });
    var len = Math.max(a.length, b.length);
    for (var i = 0; i < len; i++) {
      var x = a[i] || 0;
      var y = b[i] || 0;
      if (x !== y) return x > y;
    }
    return false;
  }

  function checkGitHubUpdate() {
    return fetch('https://api.github.com/repos/Nikola17/MonCloudi/releases/latest', {
      headers: { Accept: 'application/vnd.github+json' }
    }).then(function (r) {
      if (!r.ok) throw new Error('HTTP ' + r.status);
      return r.json();
    }).then(function (data) {
      var latest = String(data.tag_name || '').replace(/^v/i, '');
      return {
        latestVersion: latest,
        hasUpdate: isNewerVersion(latest, APP_VERSION),
        releaseUrl: data.html_url || 'https://github.com/Nikola17/MonCloudi/releases/latest'
      };
    });
  }

  var api = {
    Store: Store,
    I18n: I18n,
    isNewerVersion: isNewerVersion,
    checkGitHubUpdate: checkGitHubUpdate,
    itemKey: itemKey,
    hexToRgba: hexToRgba
  };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  root.MonCloudiCore = api;
})(typeof window !== 'undefined' ? window : globalThis);
