/* Native Rust / Tauri v2 IPC Bridge + Store, Themes, Accents, Languages & Library */
(function (root) {
  'use strict';

  var APP_VERSION = '5.0.1';

  var THEMES = [
    { id: 'black', label: 'Noir AMOLED', bg: '#000000', sidebar: '#1A1A1A', surface: '#1C1C1E', surfaceHigh: '#26262A' },
    { id: 'dark', label: 'Sombre', bg: '#111111', sidebar: '#1A1A1A', surface: '#1C1C1E', surfaceHigh: '#26262A' },
    { id: 'gray', label: 'Gris ardoise', bg: '#1C1C1E', sidebar: '#26262A', surface: '#2A2A2E', surfaceHigh: '#34343A' },
    { id: 'navy', label: 'Bleu nuit', bg: '#070B17', sidebar: '#0E1527', surface: '#131C33', surfaceHigh: '#1C2744' },
    { id: 'wine', label: 'Bordeaux', bg: '#120709', sidebar: '#1E0E12', surface: '#26131A', surfaceHigh: '#331A22' },
    { id: 'forest', label: 'Forêt', bg: '#06100B', sidebar: '#0D1A13', surface: '#13241B', surfaceHigh: '#1B3024' }
  ];

  var PRIMARY_CHOICES = [
    { hex: '#3D50FA', argb: 0xFF3D50FA, label: 'Normal' },
    { hex: '#7B61FF', argb: 0xFF7B61FF, label: 'Violet' },
    { hex: '#E91E63', argb: 0xFFE91E63, label: 'Rose' },
    { hex: '#F44336', argb: 0xFFF44336, label: 'Rouge' },
    { hex: '#FF9800', argb: 0xFFFF9800, label: 'Orange' },
    { hex: '#FFC107', argb: 0xFFFFC107, label: 'Jaune' },
    { hex: '#4CAF50', argb: 0xFF4CAF50, label: 'Vert' },
    { hex: '#00BCD4', argb: 0xFF00BCD4, label: 'Cyan' },
    { hex: '#2196F3', argb: 0xFF2196F3, label: 'Bleu' },
    { hex: '#9E9E9E', argb: 0xFF9E9E9E, label: 'Gris' }
  ];

  var SUB_TEXT_COLORS = [
    { hex: '#FFFFFF', label: 'Blanc' },
    { hex: '#FFEB3B', label: 'Jaune' },
    { hex: '#00E5FF', label: 'Cyan' },
    { hex: '#76FF03', label: 'Vert' },
    { hex: '#FF80AB', label: 'Rose' }
  ];

  var SUB_OUTLINE_COLORS = [
    { hex: '#000000', label: 'Noir' },
    { hex: '#424242', label: 'Gris' },
    { hex: '#0D47A1', label: 'Bleu' }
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

  var SHADER_PRESETS = [
    { id: 'none', label: 'Aucun (original)', shortLabel: 'Aucun', desc: 'Rendu vidéo natif sans filtre GPU' },
    { id: 'cas-sharp', label: 'Netteté Cinéma (CAS)', shortLabel: 'CAS', desc: 'Accentuation adaptative des détails fins' },
    { id: 'anime4k-fast', label: 'Anime4K · Rapide', shortLabel: 'Anime4K Rapide', desc: 'Contours nets et restauration douce pour animés' },
    { id: 'anime4k-hq', label: 'Anime4K · Haute Qualité', shortLabel: 'Anime4K HQ', desc: 'Restauration renforcée + contraste animé' }
  ];

  var STARTUP_SCREENS = [
    { id: 'home', label: 'Accueil' },
    { id: 'guide', label: 'Guide TV' },
    { id: 'sports', label: 'Sports' },
    { id: 'calendar', label: 'Calendrier' },
    { id: 'library', label: 'Bibliothèque' },
    { id: 'search', label: 'Recherche' }
  ];

  var BUFFER_PRESETS = [
    { id: 'low', label: 'Faible (zapping rapide)', desc: '48 Mo · démarrage instantané' },
    { id: 'balanced', label: 'Équilibré (recommandé)', desc: '128–256 Mo · polyvalent' },
    { id: 'large', label: 'Grand (anti-coupures)', desc: '512 Mo · stabilité maximale' }
  ];

  var UPDATE_CHANNELS = [
    { id: 'stable', label: 'Stable' },
    { id: 'beta', label: 'Bêta (avant-premières)' }
  ];

  var STILL_WATCHING_CHOICES = [
    { v: 0, l: 'Désactivé' },
    { v: 2, l: '2 épisodes' },
    { v: 3, l: '3 épisodes' },
    { v: 4, l: '4 épisodes' },
    { v: 5, l: '5 épisodes' }
  ];

  function invoke(cmd, args) {
    if (window.__TAURI__ && window.__TAURI__.core && window.__TAURI__.core.invoke) {
      return window.__TAURI__.core.invoke(cmd, args || {});
    }
    return Promise.reject(new Error('Tauri IPC indisponible pour ' + cmd));
  }

  function listen(eventName, handler) {
    try {
      if (window.__TAURI__ && window.__TAURI__.event && window.__TAURI__.event.listen) {
        return window.__TAURI__.event.listen(eventName, handler);
      }
    } catch (e) {}
    return Promise.resolve(function () {});
  }

  function currentWindow() {
    try {
      if (window.__TAURI__ && window.__TAURI__.window && window.__TAURI__.window.getCurrentWindow) {
        return window.__TAURI__.window.getCurrentWindow();
      }
    } catch (e) {}
    return null;
  }

  /**
   * Normalizes colors saved either as Kotlin ARGB Long (`4282208506` = 0xFF3D50FA)
   * or as CSS hex strings (`"#3D50FA"` / `"#FF3D50FA"`). Prevents TypeError crashes!
   */
  function normalizeColorHex(val, fallback) {
    var fb = fallback || '#3D50FA';
    if (val == null) return fb;
    if (typeof val === 'number' && isFinite(val)) {
      var rgb = (Math.floor(val) >>> 0) & 0xFFFFFF;
      return '#' + rgb.toString(16).toUpperCase().padStart(6, '0');
    }
    var s = String(val).trim();
    if (/^\d+$/.test(s)) {
      var num = (Number(s) >>> 0) & 0xFFFFFF;
      return '#' + num.toString(16).toUpperCase().padStart(6, '0');
    }
    var clean = s.replace(/^#/, '');
    if (clean.length === 8) clean = clean.slice(2);
    if (clean.length === 3) clean = clean[0] + clean[0] + clean[1] + clean[1] + clean[2] + clean[2];
    if (/^[0-9a-fA-F]{6}$/.test(clean)) return '#' + clean.toUpperCase();
    return fb;
  }

  function hexToRgba(val, alpha) {
    var hex = normalizeColorHex(val, '#3D50FA').replace('#', '');
    var num = parseInt(hex, 16);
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
    SUB_TEXT_COLORS: SUB_TEXT_COLORS,
    SUB_OUTLINE_COLORS: SUB_OUTLINE_COLORS,
    LANGUAGES: LANGUAGES,
    WATCH_STATUSES: WATCH_STATUSES,
    SHADER_PRESETS: SHADER_PRESETS,
    STARTUP_SCREENS: STARTUP_SCREENS,
    BUFFER_PRESETS: BUFFER_PRESETS,
    UPDATE_CHANNELS: UPDATE_CHANNELS,
    STILL_WATCHING_CHOICES: STILL_WATCHING_CHOICES,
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
      if (!this.library.dailyWatchSeconds || typeof this.library.dailyWatchSeconds !== 'object') this.library.dailyWatchSeconds = {};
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

    saveProfile: async function (profile) {
      var list = (this.settings.profiles || []).slice();
      var idx = list.findIndex(function (p) { return p.id === profile.id; });
      if (idx >= 0) list[idx] = Object.assign({}, list[idx], profile);
      else list.push(profile);
      await this.updateSettings({ profiles: list });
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
      var primary = normalizeColorHex(this.settings.primaryColor, '#3D50FA');
      var st = document.documentElement.style;
      st.setProperty('--bg', t.bg);
      st.setProperty('--sidebar', t.sidebar);
      st.setProperty('--surface', t.surface);
      st.setProperty('--surface-high', t.surfaceHigh);
      st.setProperty('--primary', primary);
      st.setProperty('--primary-soft', hexToRgba(primary, 0.22));
      st.setProperty('--primary-glow', hexToRgba(primary, 0.42));

      var pSize = Number(this.settings.posterSize);
      var pw = pSize === 0 ? 140 : (pSize === 2 ? 196 : 165);
      var ph = Math.round(pw * 1.5);
      st.setProperty('--poster-w', pw + 'px');
      st.setProperty('--poster-h', ph + 'px');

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

    deleteCollection: function (colId) {
      this.library.collections = (this.library.collections || []).filter(function (c) { return c.id !== colId; });
      this.saveLibrary(true);
    },

    isInCollection: function (colId, item) {
      var col = (this.library.collections || []).find(function (c) { return c.id === colId; });
      if (!col) return false;
      var k = itemKey(item.apiName, item.url);
      return (col.items || []).some(function (x) { return itemKey(x.apiName, x.url) === k; });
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

    toggleWatched: function (apiName, dataKey) {
      var k = itemKey(apiName, dataKey);
      var cur = this.isWatched(apiName, dataKey);
      if (Array.isArray(this.library.watched)) {
        if (cur) this.library.watched = this.library.watched.filter(function (x) { return x !== k; });
        else this.library.watched.push(k);
      } else {
        if (cur) delete this.library.watched[k];
        else this.library.watched[k] = true;
      }
      this.saveLibrary(true);
      return !cur;
    },

    removeFromHistory: function (apiName, url) {
      var k = itemKey(apiName, url);
      this.library.history = (this.library.history || []).filter(function (h) {
        return !(h && h.item && itemKey(h.item.apiName, h.item.url) === k);
      });
      this.saveLibrary(true);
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
    },

    toggleChannelFavorite: function (url) {
      var list = this.library.channelFavorites || [];
      var idx = list.indexOf(url);
      if (idx >= 0) list.splice(idx, 1);
      else list.push(url);
      this.library.channelFavorites = list;
      this.saveLibrary(true);
      return idx < 0;
    },

    isFavoriteTeam: function (teamName) {
      var clean = String(teamName || '').trim().toLowerCase();
      if (!clean) return false;
      return (this.settings.favoriteTeams || []).some(function (t) {
        return String(t || '').trim().toLowerCase() === clean;
      });
    },

    toggleFavoriteTeam: async function (teamName) {
      var clean = String(teamName || '').trim();
      if (!clean) return false;
      var cur = (this.settings.favoriteTeams || []).slice();
      var idx = cur.findIndex(function (t) { return String(t || '').trim().toLowerCase() === clean.toLowerCase(); });
      var added = idx < 0;
      if (added) cur.push(clean);
      else cur.splice(idx, 1);
      await this.updateSettings({ favoriteTeams: cur });
      return added;
    },

    hasReminder: function (id) {
      return (this.settings.programReminders || []).some(function (r) { return r && r.id === id; });
    },

    toggleReminder: async function (rem) {
      var list = (this.settings.programReminders || []).slice();
      var idx = list.findIndex(function (r) { return r && r.id === rem.id; });
      var added = idx < 0;
      if (added) list.push(Object.assign({ notified: false }, rem));
      else list.splice(idx, 1);
      await this.updateSettings({ programReminders: list });
      return added;
    },

    markReminderNotified: async function (id) {
      var list = (this.settings.programReminders || []).map(function (r) {
        return r && r.id === id ? Object.assign({}, r, { notified: true }) : r;
      });
      await this.updateSettings({ programReminders: list });
    },

    togglePinnedCategory: async function (cat) {
      var list = (this.settings.pinnedIptvCategories || []).slice();
      var idx = list.indexOf(cat);
      if (idx >= 0) list.splice(idx, 1);
      else list.push(cat);
      await this.updateSettings({ pinnedIptvCategories: list });
      return idx < 0;
    },

    toggleHiddenCategory: async function (cat) {
      var list = (this.settings.hiddenIptvCategories || []).slice();
      var idx = list.indexOf(cat);
      if (idx >= 0) list.splice(idx, 1);
      else list.push(cat);
      await this.updateSettings({ hiddenIptvCategories: list });
      return idx < 0;
    },

    createCustomChannelGroup: async function (name) {
      var clean = String(name || '').trim();
      if (!clean) return;
      var groups = Object.assign({}, this.settings.customChannelGroups || {});
      if (!Array.isArray(groups[clean])) groups[clean] = [];
      await this.updateSettings({ customChannelGroups: groups });
    },

    deleteCustomChannelGroup: async function (name) {
      var groups = Object.assign({}, this.settings.customChannelGroups || {});
      delete groups[name];
      await this.updateSettings({ customChannelGroups: groups });
    },

    toggleChannelInGroup: async function (groupName, channelUrl) {
      var groups = Object.assign({}, this.settings.customChannelGroups || {});
      var list = Array.isArray(groups[groupName]) ? groups[groupName].slice() : [];
      var idx = list.indexOf(channelUrl);
      var added = idx < 0;
      if (added) list.push(channelUrl);
      else list.splice(idx, 1);
      groups[groupName] = list;
      await this.updateSettings({ customChannelGroups: groups });
      return added;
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
    listen: listen,
    currentWindow: currentWindow,
    normalizeColorHex: normalizeColorHex,
    hexToRgba: hexToRgba,
    Store: Store,
    I18n: I18n,
    itemKey: itemKey
  };
})(window);
