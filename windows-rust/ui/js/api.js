/* Native Rust / Tauri v2 IPC Bridge + Store, Themes, Accents, Languages & Library */
(function (root) {
  'use strict';

  var APP_VERSION = '4.6.6';

  var THEMES = [
    { id: 'black', label: 'Noir AMOLED', bg: '#000000', sidebar: '#1A1A1A', surface: '#1C1C1E', surfaceHigh: '#26262A' },
    { id: 'dark', label: 'Sombre', bg: '#111111', sidebar: '#1A1A1A', surface: '#1C1C1E', surfaceHigh: '#26262A' },
    { id: 'gray', label: 'Gris ardoise', bg: '#1C1C1E', sidebar: '#26262A', surface: '#2A2A2E', surfaceHigh: '#34343A' },
    { id: 'navy', label: 'Bleu nuit', bg: '#070B17', sidebar: '#0E1527', surface: '#131C33', surfaceHigh: '#1C2744' },
    { id: 'wine', label: 'Bordeaux', bg: '#120709', sidebar: '#1E0E12', surface: '#26131A', surfaceHigh: '#331A22' },
    { id: 'forest', label: 'Forêt', bg: '#06100B', sidebar: '#0D1A13', surface: '#13241B', surfaceHigh: '#1B3024' }
  ];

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

  function invoke(cmd, args) {
    if (window.__TAURI__ && window.__TAURI__.core && window.__TAURI__.core.invoke) {
      return window.__TAURI__.core.invoke(cmd, args || {});
    }
    return Promise.reject(new Error('Tauri IPC indisponible pour ' + cmd));
  }

  function currentWindow() {
    try {
      if (window.__TAURI__ && window.__TAURI__.window && window.__TAURI__.window.getCurrentWindow) {
        return window.__TAURI__.window.getCurrentWindow();
      }
    } catch (e) {}
    return null;
  }

  function hexToRgba(hex, alpha) {
    var clean = String(hex || '#3D50FA').replace('#', '');
    if (clean.length === 3) clean = clean[0] + clean[0] + clean[1] + clean[1] + clean[2] + clean[2];
    var num = parseInt(clean, 16);
    if (isNaN(num)) num = 0x3D50FA;
    return 'rgba(' + ((num >> 16) & 255) + ',' + ((num >> 8) & 255) + ',' + (num & 255) + ',' + alpha + ')';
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
    settings: { profiles: [{ id: 'default', name: 'Défaut', color: '#3D50FA', avatar: 'classic_smile' }], currentProfile: 'default', theme: 'black', primaryColor: '#3D50FA', language: 'fr' },
    library: { favorites: [], history: [], watched: {}, progress: {}, statuses: {}, collections: [], playQueue: [], channelFavorites: [], searchHistory: [], watchSecondsTotal: 0, dailyWatchSeconds: {} },
    systemStats: null,
    _saveTimer: null,

    init: async function () {
      try {
        this.settings = await invoke('get_settings');
      } catch (e) {}
      this.applyTheme();
      await this.loadLibrary(this.settings.currentProfile || 'default');
      try {
        this.systemStats = await invoke('get_system_stats');
      } catch (e) {}
    },

    getProfile: function () {
      var list = this.settings.profiles || [];
      var cur = this.settings.currentProfile || 'default';
      return list.find(function (p) { return p.id === cur; }) || list[0] || { id: 'default', name: 'Défaut', color: '#3D50FA', avatar: 'classic_smile' };
    },

    updateSettings: async function (patch) {
      this.settings = Object.assign({}, this.settings, patch);
      this.applyTheme();
      try {
        this.settings = await invoke('update_settings', { patch: patch });
      } catch (e) {}
      return this.settings;
    },

    loadLibrary: async function (profileId) {
      try {
        this.library = await invoke('get_library', { profileId: profileId || 'default' });
      } catch (e) {}
      if (!Array.isArray(this.library.favorites)) this.library.favorites = [];
      if (!Array.isArray(this.library.history)) this.library.history = [];
      if (!this.library.watched || typeof this.library.watched !== 'object') this.library.watched = {};
      if (!this.library.progress || typeof this.library.progress !== 'object') this.library.progress = {};
      if (!this.library.statuses || typeof this.library.statuses !== 'object') this.library.statuses = {};
      if (!Array.isArray(this.library.collections)) this.library.collections = [];
      if (!Array.isArray(this.library.playQueue)) this.library.playQueue = [];
      if (!Array.isArray(this.library.channelFavorites)) this.library.channelFavorites = [];
      if (!Array.isArray(this.library.searchHistory)) this.library.searchHistory = [];
    },

    saveLibrary: function (immediate) {
      var self = this;
      var pid = this.settings.currentProfile || 'default';
      if (this._saveTimer) clearTimeout(this._saveTimer);
      if (immediate) {
        invoke('save_library', { profileId: pid, library: self.library }).catch(function () {});
        return;
      }
      this._saveTimer = setTimeout(function () {
        self._saveTimer = null;
        invoke('save_library', { profileId: pid, library: self.library }).catch(function () {});
      }, 300);
    },

    switchProfile: async function (profileId) {
      this.saveLibrary(true);
      await this.updateSettings({ currentProfile: profileId });
      await this.loadLibrary(profileId);
    },

    deleteProfile: async function (profileId) {
      if (profileId === 'default' || profileId === this.settings.currentProfile) return;
      var next = (this.settings.profiles || []).filter(function (p) { return p.id !== profileId; });
      await this.updateSettings({ profiles: next });
    },

    pinRequiredFor: function (target) {
      var active = this.getProfile();
      if (active.kids && !target.kids && this.settings.parentalPin) return this.settings.parentalPin;
      return target.pin || null;
    },

    applyTheme: function () {
      var t = THEMES.find(function (x) { return x.id === Store.settings.theme; }) || THEMES[0];
      var primary = this.settings.primaryColor || '#3D50FA';
      var st = document.documentElement.style;
      st.setProperty('--bg', t.bg);
      st.setProperty('--sidebar', t.sidebar);
      st.setProperty('--surface', t.surface);
      st.setProperty('--surface-high', t.surfaceHigh);
      st.setProperty('--primary', primary);
      st.setProperty('--primary-soft', hexToRgba(primary, 0.22));
      st.setProperty('--primary-glow', hexToRgba(primary, 0.42));
      document.body.setAttribute('data-theme', t.id);

      var langSpec = LANGUAGES.find(function (l) { return l.code === Store.settings.language; }) || LANGUAGES[0];
      document.documentElement.setAttribute('lang', langSpec.code);
      document.documentElement.setAttribute('dir', langSpec.rtl ? 'rtl' : 'ltr');
    },

    isFavorite: function (apiName, url) {
      var k = itemKey(apiName, url);
      return (this.library.favorites || []).some(function (f) { return itemKey(f.apiName, f.url) === k; });
    },

    toggleFavorite: function (item) {
      var k = itemKey(item.apiName, item.url);
      if (this.isFavorite(item.apiName, item.url)) {
        this.library.favorites = this.library.favorites.filter(function (f) { return itemKey(f.apiName, f.url) !== k; });
        this.saveLibrary();
        return false;
      }
      this.library.favorites.unshift(item);
      this.saveLibrary();
      return true;
    },

    isQueued: function (apiName, url) {
      var k = itemKey(apiName, url);
      return (this.library.playQueue || []).some(function (f) { return itemKey(f.apiName, f.url) === k; });
    },

    toggleQueued: function (item) {
      var k = itemKey(item.apiName, item.url);
      if (this.isQueued(item.apiName, item.url)) {
        this.library.playQueue = this.library.playQueue.filter(function (f) { return itemKey(f.apiName, f.url) !== k; });
        this.saveLibrary();
        return false;
      }
      this.library.playQueue.push(item);
      this.saveLibrary();
      return true;
    },

    getStatus: function (apiName, url) {
      var entry = (this.library.statuses || {})[itemKey(apiName, url)];
      return entry ? (typeof entry === 'string' ? entry : entry.status) : null;
    },

    setStatus: function (item, status) {
      var k = itemKey(item.apiName, item.url);
      if (!status) delete this.library.statuses[k];
      else this.library.statuses[k] = { status: status, item: item, updatedAt: Date.now() };
      this.saveLibrary();
    },

    createCollection: function (name) {
      var col = { id: 'col_' + Date.now(), name: String(name || 'Ma collection').trim(), items: [] };
      this.library.collections.push(col);
      this.saveLibrary();
      return col;
    },

    toggleInCollection: function (colId, item) {
      var col = (this.library.collections || []).find(function (c) { return c.id === colId; });
      if (!col) return false;
      var k = itemKey(item.apiName, item.url);
      var exists = (col.items || []).some(function (x) { return itemKey(x.apiName, x.url) === k; });
      if (exists) {
        col.items = col.items.filter(function (x) { return itemKey(x.apiName, x.url) !== k; });
        this.saveLibrary();
        return false;
      }
      col.items.unshift(item);
      this.saveLibrary();
      return true;
    },

    getProgress: function (apiName, dataKey) {
      var raw = (this.library.progress || {})[itemKey(apiName, dataKey)];
      if (!raw) return null;
      var pos = raw.positionSec != null ? raw.positionSec : (raw.position || 0);
      var dur = raw.durationSec != null ? raw.durationSec : (raw.duration || 0);
      return { positionSec: pos, durationSec: dur, fraction: dur > 0 ? Math.min(1, pos / dur) : 0 };
    },

    isWatched: function (apiName, dataKey) {
      var w = this.library.watched;
      var k = itemKey(apiName, dataKey);
      if (Array.isArray(w)) return w.indexOf(k) >= 0;
      return !!(w && w[k]);
    },

    recordProgress: function (item, epData, epLabel, posSec, durSec, deltaSec) {
      var k = itemKey(item.apiName, epData || item.url);
      var frac = durSec > 0 ? Math.min(1, posSec / durSec) : 0;
      this.library.progress[k] = { positionSec: posSec, durationSec: durSec, position: posSec, duration: durSec, fraction: frac, updatedAt: Date.now() };
      if (frac >= 0.9) {
        if (Array.isArray(this.library.watched)) {
          if (this.library.watched.indexOf(k) < 0) this.library.watched.push(k);
        } else {
          this.library.watched[k] = true;
        }
      }
      var itemK = itemKey(item.apiName, item.url);
      this.library.history = (this.library.history || []).filter(function (h) { return h && h.item && itemKey(h.item.apiName, h.item.url) !== itemK; });
      this.library.history.unshift({ item: item, episodeData: epData || item.url, episodeLabel: epLabel || null, watchedAt: Date.now() });
      this.library.history = this.library.history.slice(0, 60);
      if (deltaSec > 0) {
        this.library.watchSecondsTotal = (this.library.watchSecondsTotal || 0) + deltaSec;
        var day = new Date().toISOString().slice(0, 10);
        this.library.dailyWatchSeconds[day] = (this.library.dailyWatchSeconds[day] || 0) + deltaSec;
      }
      this.saveLibrary(false);
    },

    addSearchHistory: function (q) {
      if (!this.settings.searchHistoryEnabled) return;
      var clean = String(q || '').trim();
      if (!clean) return;
      this.library.searchHistory = [clean].concat((this.library.searchHistory || []).filter(function (x) { return x.toLowerCase() !== clean.toLowerCase(); })).slice(0, 15);
      this.saveLibrary();
    },

    clearSearchHistory: function () {
      this.library.searchHistory = [];
      this.saveLibrary(true);
    },

    isChannelFavorite: function (url) {
      return (this.library.channelFavorites || []).indexOf(url) >= 0;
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

  root.MonCloudiApi = {
    invoke: invoke,
    currentWindow: currentWindow,
    Store: Store,
    I18n: I18n,
    itemKey: itemKey
  };
})(window);
