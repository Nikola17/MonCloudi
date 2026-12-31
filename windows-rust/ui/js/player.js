/* MonCloudi Windows Rust — Full Embedded mpv (--wid) Player (1:1 Parity with EmbeddedPlayer.kt) */
(function (root) {
  'use strict';

  var ASPECT_MODES = [
    { id: 'auto', label: 'Auto (original)', css: 'contain' },
    { id: 'fill', label: "Remplir l'écran (sans bandes)", css: 'cover' },
    { id: '16:9', label: '16:9', css: 'fill' },
    { id: '4:3', label: '4:3', css: 'contain' }
  ];
  var SPEEDS = [0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0];
  var CONTROLS_IDLE_MS = 5000;

  function formatTime(sec) {
    var s = Math.max(0, Math.floor(sec || 0));
    var h = Math.floor(s / 3600);
    var m = Math.floor((s % 3600) / 60);
    var r = s % 60;
    var pad = function (n) { return n < 10 ? '0' + n : String(n); };
    return h > 0 ? (h + ':' + pad(m) + ':' + pad(r)) : (m + ':' + pad(r));
  }

  function esc(s) {
    return String(s == null ? '' : s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
  }

  function formatCinemaFinish(currentSec, durationSec, speed, isMovie) {
    if (!durationSec || durationSec <= 0) return '';
    var offsetSec = isMovie ? 300 : 120; // -5 min movies, -2 min series
    var effDur = Math.max(0, durationSec - offsetSec);
    var remSec = Math.max(0, (effDur - (currentSec || 0)) / (speed || 1.0));
    var endDate = new Date(Date.now() + remSec * 1000);
    var hh = String(endDate.getHours()).padStart(2, '0');
    var mm = String(endDate.getMinutes()).padStart(2, '0');
    return 'Fini à ' + hh + 'h' + mm;
  }

  function formatAudioDelayMs(sec) {
    var ms = Math.round((sec || 0) * 1000);
    if (ms === 0) return '0 ms';
    return (ms > 0 ? '+' : '−') + Math.abs(ms) + ' ms';
  }

  function formatRecElapsed(startedAtMs) {
    if (!startedAtMs) return '';
    var sec = Math.max(0, Math.floor((Date.now() - startedAtMs) / 1000));
    var m = Math.floor(sec / 60);
    var r = sec % 60;
    return String(m).padStart(2, '0') + ':' + String(r).padStart(2, '0');
  }

  var Player = {
    active: false,
    session: null,
    sourceIndex: 0,
    mode: 'mpv', // 'mpv' (embedded --wid) | 'html5' (fallback only if mpv.exe missing)
    embedded: true,
    paused: false,
    buffering: false,
    fullscreen: false,
    pip: false,
    barsVisible: true,
    panel: null, // null | 'sources' | 'audio' | 'subtitles' | 'episodes' | 'settings' | 'epg'
    volume: 100,
    muted: false,
    currentSec: 0,
    durationSec: 0,
    speed: 1.0,
    aspectMode: 'auto',
    nightMode: false,
    audioTracks: [],
    subtitleTracks: [],
    activeAudioId: null,
    activeSubId: null,
    lastActiveSubId: null,
    subVisible: true,
    subDelay: 0.0,
    subScale: 1.0,
    audioDelay: 0.0,
    recording: false,
    recordingPath: null,
    recordingStartedAt: null,
    epgSearch: '',
    epgFilter: 'all',
    currentChannel: null,
    lastChannel: null,
    consecutiveAutoEpisodes: 0,
    stillWatchingPrompt: false,
    loadingOnlineSubs: false,
    chapters: [],
    skipSegments: [],
    skippedSegments: {},
    stats: {},
    externalSubCues: [],
    draggingTimeline: false,
    dragTargetSec: 0,
    lastActivityAt: 0,
    lastSavedSec: 0,
    autoHideInterval: null,
    recTimerInterval: null,
    clickTimer: null,
    resizeObserver: null,
    _eventsBound: false,
    _eofHandled: false,
    _scrobbleSentStart: false,

    bindTauriEventsOnce: function () {
      if (this._eventsBound) return;
      this._eventsBound = true;
      var Api = root.MonCloudiApi;
      var self = this;

      Api.listen('mpv-state', function (ev) {
        if (!self.active || self.mode !== 'mpv') return;
        var st = ev.payload || {};
        var tracksChanged =
          (st.audioTracks || []).length !== self.audioTracks.length ||
          (st.subtitleTracks || []).length !== self.subtitleTracks.length ||
          st.activeAudioId !== self.activeAudioId ||
          st.activeSubId !== self.activeSubId ||
          st.subVisible !== self.subVisible ||
          st.paused !== self.paused ||
          st.buffering !== self.buffering ||
          st.muted !== self.muted ||
          st.volume !== self.volume ||
          st.speed !== self.speed ||
          st.aspectMode !== self.aspectMode ||
          st.nightMode !== self.nightMode ||
          st.subDelay !== self.subDelay ||
          st.subScale !== self.subScale ||
          st.audioDelay !== self.audioDelay ||
          !!st.recording !== self.recording ||
          st.loadingOnlineSubs !== self.loadingOnlineSubs;

        self.currentSec = st.positionSec || 0;
        self.durationSec = st.durationSec || 0;
        self.paused = !!st.paused;
        self.buffering = !!st.buffering;
        self.volume = st.volume != null ? st.volume : self.volume;
        self.muted = !!st.muted;
        self.speed = st.speed || 1.0;
        self.aspectMode = st.aspectMode || 'auto';
        self.nightMode = !!st.nightMode;
        self.audioTracks = st.audioTracks || [];
        self.subtitleTracks = st.subtitleTracks || [];
        self.activeAudioId = st.activeAudioId != null ? st.activeAudioId : null;
        self.activeSubId = st.activeSubId != null ? st.activeSubId : null;
        if (self.activeSubId != null) self.lastActiveSubId = self.activeSubId;
        self.subVisible = st.subVisible !== false;
        self.subDelay = st.subDelay || 0.0;
        self.subScale = st.subScale || 1.0;
        self.audioDelay = st.audioDelay != null ? st.audioDelay : self.audioDelay;
        self.recording = !!st.recording;
        self.recordingPath = st.recordingPath || null;
        self.recordingStartedAt = st.recordingStartedAt || null;
        self.chapters = st.chapters || [];
        self.stats = st.stats || {};
        self.loadingOnlineSubs = !!st.loadingOnlineSubs;

        if (!self._scrobbleSentStart && self.durationSec > 30 && !self.paused) {
          self._scrobbleSentStart = true;
          self.sendScrobble('start');
        }

        self.onTimeTick();

        if (st.eofReached && !self._eofHandled) {
          self._eofHandled = true;
          self.handleVideoEnded();
          return;
        }

        if (tracksChanged) {
          self.renderAll();
        } else if (self.panel === 'settings' && Api.Store.settings.statsForNerds) {
          self.updateStatsDom();
        }
      });

      Api.listen('mpv-exited', function () {
        if (self.active && self.mode === 'mpv') {
          self.close();
        }
      });

      Api.listen('mpv-mouse-activity', function () {
        if (!self.active) return;
        self.showControls();
      });

      Api.listen('mpv-video-click', function () {
        if (!self.active) return;
        self.showControls();
        if (self.clickTimer) clearTimeout(self.clickTimer);
        self.clickTimer = setTimeout(function () {
          self.clickTimer = null;
          if (self.active) self.togglePlayPause();
        }, 210);
      });

      Api.listen('mpv-video-dblclick', function () {
        if (!self.active) return;
        if (self.clickTimer) { clearTimeout(self.clickTimer); self.clickTimer = null; }
        self.toggleFullscreen();
      });

      Api.listen('mpv-video-wheel', function (ev) {
        if (!self.active) return;
        var d = (ev.payload && ev.payload.delta) || 0;
        if (d !== 0) self.setVolume(self.volume + d);
      });

      window.addEventListener('resize', function () {
        if (self.active && self.mode === 'mpv' && self.embedded) {
          self.syncMpvBounds();
        }
      });
    },

    open: function (session) {
      var Api = root.MonCloudiApi;
      var Store = Api.Store;
      this.bindTauriEventsOnce();

      // Preserve last channel when zapping between live TV channels
      if (session && session.isLive && session.channel) {
        if (this.currentChannel && this.currentChannel.url !== session.channel.url) {
          this.lastChannel = this.currentChannel;
        }
        this.currentChannel = session.channel;
      }

      // Preserve consecutive auto-play counter only when transitioning via auto-next
      var keepAutoCount = !!(session && session._isAutoNext);
      var prevAutoCount = keepAutoCount ? this.consecutiveAutoEpisodes : 0;

      this.close(true);

      this.active = true;
      this.session = session;
      this.consecutiveAutoEpisodes = prevAutoCount;
      this.stillWatchingPrompt = false;
      this.sourceIndex = session.initialSourceIndex || 0;
      this.speed = Store.settings.playbackSpeed || 1.0;
      this.paused = false;
      this.buffering = true;
      this.fullscreen = false;
      this.pip = false;
      this.barsVisible = true;
      this.panel = null;
      this.currentSec = 0;
      this.durationSec = 0;
      this.audioTracks = [];
      this.subtitleTracks = [];
      this.activeAudioId = null;
      this.activeSubId = null;
      this.lastActiveSubId = null;
      this.subVisible = true;
      this.subDelay = Store.settings.subtitleDelay || 0.0;
      this.subScale = 1.0;
      this.audioDelay = Store.settings.audioDelaySec || 0.0;
      this.recording = false;
      this.recordingPath = null;
      this.recordingStartedAt = null;
      this.nightMode = !!Store.settings.nightAudioMode;
      this.aspectMode = 'auto';
      this.chapters = [];
      this.skipSegments = (session.skipSegments || []).slice();
      this.skippedSegments = {};
      this.stats = {};
      this.externalSubCues = [];
      this.lastSavedSec = 0;
      this._eofHandled = false;
      this._scrobbleSentStart = false;
      this.lastActivityAt = Date.now();

      if (session && session.onSourceUsed && session.sources && session.sources[this.sourceIndex]) {
        session.onSourceUsed(session.sources[this.sourceIndex]);
      }

      document.getElementById('app').classList.add('hidden');
      var overlay = document.getElementById('player-overlay');
      overlay.classList.remove('hidden');
      overlay.classList.remove('cursor-hidden');

      this.bindOverlayEvents(overlay);
      this.renderAll();
      this.startAutoHideLoop();
      this.startSource(this.sourceIndex);

      if (Store.settings.fullscreen && !this.pip) {
        this.setFullscreen(true, false);
      }

      // Fetch AniSkip segments in background for anime / series
      if (!session.isLive && session.item && (session.item.type === 'anime' || session.item.type === 'series')) {
        var self = this;
        Api.invoke('fetch_skip_segments', {
          title: session.title || session.item.name || '',
          season: session.season || 1,
          episode: session.episode || null
        }).then(function (segs) {
          if (Array.isArray(segs) && segs.length && self.active && self.session === session) {
            self.skipSegments = self.skipSegments.concat(segs);
          }
        }).catch(function () {});
      }
    },

    bindOverlayEvents: function (overlay) {
      if (overlay._embBound) return;
      overlay._embBound = true;
      var lastMove = 0;
      // Disable native browser context menu on player (prevents Chrome PiP / tauri.localhost!)
      overlay.addEventListener('contextmenu', function (ev) {
        ev.preventDefault();
      });
      overlay.addEventListener('mousemove', function () {
        if (!Player.active) return;
        var now = Date.now();
        if (now - lastMove < 120) return;
        lastMove = now;
        Player.showControls();
      });
      overlay.addEventListener('mousedown', function () {
        if (Player.active) Player.showControls();
      });

      var slot = document.getElementById('player-video-slot');
      if (slot && typeof ResizeObserver !== 'undefined') {
        this.resizeObserver = new ResizeObserver(function () {
          if (Player.active && Player.mode === 'mpv' && Player.embedded) {
            Player.syncMpvBounds();
          }
        });
        this.resizeObserver.observe(slot);
      }
      if (slot) {
        slot.addEventListener('click', function (ev) {
          if (!Player.active || Player.mode !== 'html5') return;
          if (ev.target && ev.target.closest && ev.target.closest('button, input')) return;
          Player.togglePlayPause();
        });
        slot.addEventListener('dblclick', function (ev) {
          if (!Player.active || Player.mode !== 'html5') return;
          if (ev.target && ev.target.closest && ev.target.closest('button, input')) return;
          Player.toggleFullscreen();
        });
      }
    },

    getVideoSlotPhysicalBounds: function () {
      var slot = document.getElementById('player-video-slot');
      var dpr = window.devicePixelRatio || 1;
      if (!slot) {
        return { x: 0, y: 0, w: Math.round(window.innerWidth * dpr), h: Math.round(window.innerHeight * dpr) };
      }
      var r = slot.getBoundingClientRect();
      return {
        x: Math.max(0, Math.round(r.left * dpr)),
        y: Math.max(0, Math.round(r.top * dpr)),
        w: Math.max(10, Math.round(r.width * dpr)),
        h: Math.max(10, Math.round(r.height * dpr))
      };
    },

    syncMpvBounds: function () {
      if (!this.active || this.mode !== 'mpv' || !this.embedded) return;
      var modalEl = document.getElementById('modal-root');
      var cmdEl = document.getElementById('cmd-palette-root');
      var modalOpen = (modalEl && !modalEl.classList.contains('hidden')) || (cmdEl && !cmdEl.classList.contains('hidden'));
      var b = this.getVideoSlotPhysicalBounds();
      root.MonCloudiApi.invoke('mpv_set_bounds', {
        x: b.x, y: b.y, w: b.w, h: b.h, visible: !modalOpen
      }).catch(function () {});
    },

    startAutoHideLoop: function () {
      if (this.autoHideInterval) clearInterval(this.autoHideInterval);
      var self = this;
      this.autoHideInterval = setInterval(function () {
        if (!self.active) return;
        var canHide = !self.pip && !self.panel && !self.paused && !self.draggingTimeline && self.embedded;
        if (!canHide) {
          self.lastActivityAt = Date.now();
          if (!self.barsVisible) {
            self.barsVisible = true;
            self.applyBarsVisibility();
          }
          return;
        }
        if (self.barsVisible && (Date.now() - self.lastActivityAt >= CONTROLS_IDLE_MS)) {
          self.hideControls();
        }
      }, 200);
    },

    showControls: function () {
      this.lastActivityAt = Date.now();
      if (!this.barsVisible) {
        this.barsVisible = true;
        this.applyBarsVisibility();
      }
    },

    hideControls: function () {
      if (!this.barsVisible) return;
      this.barsVisible = false;
      this.applyBarsVisibility();
    },

    applyBarsVisibility: function () {
      var topBar = document.getElementById('player-top-bar');
      var botBar = document.getElementById('player-bottom-bar');
      var overlay = document.getElementById('player-overlay');
      if (topBar) topBar.classList.toggle('hidden', !this.barsVisible);
      if (botBar) botBar.classList.toggle('hidden', !this.barsVisible || this.pip);
      if (overlay) overlay.classList.toggle('cursor-hidden', !this.barsVisible);
      root.MonCloudiApi.invoke('mpv_set_cursor_hidden', { hidden: !this.barsVisible }).catch(function () {});
      var self = this;
      requestAnimationFrame(function () { self.syncMpvBounds(); });
    },

    startSource: function (idx) {
      var Api = root.MonCloudiApi;
      var Store = Api.Store;
      var sources = (this.session && this.session.sources) || [];
      if (!sources.length || idx >= sources.length) {
        if (root.MonCloudiApp) root.MonCloudiApp.toast('Aucune source lisible disponible.');
        this.close();
        return;
      }
      var src = sources[idx];
      if (!src || !src.url) {
        this.tryFallback();
        return;
      }
      this.sourceIndex = idx;
      this.buffering = true;
      this._eofHandled = false;

      var resumeSec = 0;
      if (Store.settings.resumePlayback && !this.session.isLive && this.session.item) {
        var prev = Store.getProgress(this.session.item.apiName, this.session.episodeData || this.session.item.url);
        if (prev && prev.positionSec > 10 && prev.fraction < 0.92) resumeSec = Math.max(0, prev.positionSec - 5);
      }

      var mpvAvail = !!(Store.systemStats && Store.systemStats.mpvAvailable);
      if (mpvAvail) {
        this.startMpv(src, resumeSec);
      } else {
        this.startHtml5Fallback(src, resumeSec);
      }
    },

    switchSourceLive: function (idx) {
      var sources = (this.session && this.session.sources) || [];
      var src = sources[idx];
      if (!src || !src.url) return;
      var resume = this.session.isLive ? 0 : this.currentSec;
      this.sourceIndex = idx;
      if (this.session && this.session.onSourceUsed) {
        this.session.onSourceUsed(src);
      }
      this.panel = null;
      this.buffering = true;
      this._eofHandled = false;
      this.renderAll();

      if (this.mode === 'mpv') {
        var self = this;
        root.MonCloudiApi.invoke('mpv_switch_source', {
          url: src.url,
          headers: src.headers || {},
          resumeSec: resume
        }).catch(function () {
          self.startMpv(src, resume);
        });
      } else {
        this.startHtml5Fallback(src, resume);
      }
    },

    startMpv: function (src, resumeSec) {
      var self = this;
      var Api = root.MonCloudiApi;
      var Store = Api.Store;
      this.stopHtml5();
      this.mode = 'mpv';
      this.embedded = Store.settings.playerInWindow !== false;
      this.renderAll();

      var b = this.getVideoSlotPhysicalBounds();
      var subs = ((this.session && this.session.subtitles) || [])
        .filter(function (s) { return s && s.url; })
        .map(function (s) { return { url: s.url, lang: s.lang || '' }; });
      var imdb = (this.session && this.session.imdbId) || (this.session && this.session.item && this.session.item.id && String(this.session.item.id).indexOf('tt') === 0 ? this.session.item.id : null);

      Api.invoke('mpv_launch', {
        req: {
          url: src.url,
          title: (this.session.title || 'MonCloudi') + (this.session.subtitle ? (' · ' + this.session.subtitle) : ''),
          headers: src.headers || {},
          subtitles: subs,
          resumeSec: resumeSec || 0,
          isLive: !!this.session.isLive,
          embedded: this.embedded,
          imdbId: imdb,
          mediaType: (this.session.item && this.session.item.type) || 'movie',
          season: this.session.season || null,
          episode: this.session.episode || null,
          boundsX: b.x,
          boundsY: b.y,
          boundsW: b.w,
          boundsH: b.h
        }
      }).then(function (res) {
        self.embedded = !!(res && res.embedded);
        self.renderAll();
        setTimeout(function () { self.syncMpvBounds(); }, 80);
      }).catch(function (err) {
        if (root.MonCloudiApp) root.MonCloudiApp.toast('mpv indisponible (' + err + ') — mode secours');
        self.startHtml5Fallback(src, resumeSec);
      });
    },

    stopHtml5: function () {
      var v = document.getElementById('html5-player');
      if (v) {
        try { v.pause(); v.removeAttribute('src'); v.load(); } catch (e) {}
        v.classList.add('hidden');
      }
    },

    startHtml5Fallback: function (src, resumeSec) {
      var self = this;
      var Api = root.MonCloudiApi;
      Api.invoke('mpv_stop').catch(function () {});
      this.mode = 'html5';
      this.embedded = true;
      var v = document.getElementById('html5-player');
      v.classList.remove('hidden');
      v.controls = false;
      v.disablePictureInPicture = true;
      v.style.objectFit = 'contain';
      v.volume = Math.min(1, this.volume / 100);
      v.muted = this.muted;
      v.src = src.url;
      v.playbackRate = this.session.isLive ? 1.0 : this.speed;

      this.subtitleTracks = ((this.session && this.session.subtitles) || []).map(function (s, i) {
        return { id: i + 1, type: 'sub', label: (s.lang || 'Sous-titre') + ' · externe', lang: s.lang || '', url: s.url, external: true };
      });
      this.audioTracks = [{ id: 1, type: 'audio', label: 'Piste principale (HTML5)', selected: true }];

      v.onloadedmetadata = function () {
        if (!self.active || self.mode !== 'html5') return;
        self.durationSec = isFinite(v.duration) ? v.duration : 0;
        if (resumeSec > 5 && !self.session.isLive) {
          try { v.currentTime = resumeSec; } catch (e) {}
        }
        self.renderAll();
      };
      v.onplaying = function () { self.buffering = false; self.paused = false; self.showControls(); self.renderAll(); };
      v.onwaiting = function () { self.buffering = true; self.renderOverlays(); };
      v.onpause = function () { self.paused = true; self.showControls(); self.renderAll(); Api.Store.saveLibrary(true); };
      v.ontimeupdate = function () { self.currentSec = v.currentTime || 0; self.onTimeTick(); };
      v.onended = function () { self.handleVideoEnded(); };
      v.onerror = function () { self.tryFallback(); };
      var p = v.play();
      if (p && p.catch) p.catch(function () {});
      this.renderAll();
    },

    handleVideoEnded: function () {
      var Store = root.MonCloudiApi.Store;
      this.sendScrobble('stop');
      if (this.session && this.session.onNextEpisode && Store.settings.autoPlayNextEpisode && this.durationSec >= 30) {
        var limit = Number(Store.settings.stillWatchingEpisodes || 0);
        this.consecutiveAutoEpisodes = (this.consecutiveAutoEpisodes || 0) + 1;
        if (limit > 0 && this.consecutiveAutoEpisodes >= limit) {
          this.showStillWatchingPrompt();
          return;
        }
        this.session.onNextEpisode(true);
      } else {
        this.close();
      }
    },

    showStillWatchingPrompt: function () {
      var self = this;
      this.stillWatchingPrompt = true;
      this.paused = true;
      if (this.mode === 'mpv') {
        root.MonCloudiApi.invoke('mpv_command', { args: ['set_property', 'pause', true] }).catch(function () {});
      }
      if (root.MonCloudiApp) {
        root.MonCloudiApp.openModal(
          '<h2>Vous regardez toujours ?</h2>' +
          '<p class="muted" style="margin-bottom:18px;">Vous avez enchaîné ' + this.consecutiveAutoEpisodes + ' épisodes d’affilée. Souhaitez-vous lancer l’épisode suivant ?</p>' +
          '<div class="row-gap" style="justify-content:flex-end;">' +
            '<button class="btn-tonal" id="sw-stop">Arrêter la lecture</button>' +
            '<button class="btn-primary" id="sw-continue">▶ Continuer la lecture</button>' +
          '</div>',
          function (m) {
            m.querySelector('#sw-stop').onclick = function () {
              self.stillWatchingPrompt = false;
              root.MonCloudiApp.closeModal();
              self.close();
            };
            m.querySelector('#sw-continue').onclick = function () {
              self.stillWatchingPrompt = false;
              self.consecutiveAutoEpisodes = 0;
              root.MonCloudiApp.closeModal();
              if (self.session && self.session.onNextEpisode) self.session.onNextEpisode(true);
            };
          }
        );
      }
    },

    sendScrobble: function (action) {
      var Api = root.MonCloudiApi;
      var s = Api.Store.settings;
      if (!this.session || this.session.isLive || !this.session.imdbId) return;
      if ((!s.traktAccount || !s.traktAccount.accessToken) && (!s.simklAccount || !s.simklAccount.accessToken)) return;
      var pct = this.durationSec > 0 ? Math.min(100, Math.max(0, (this.currentSec / this.durationSec) * 100)) : 0;
      Api.invoke('tracker_scrobble', {
        action: action,
        mediaType: (this.session.item && this.session.item.type) || 'movie',
        imdbId: this.session.imdbId,
        title: this.session.title || '',
        season: this.session.season || null,
        episode: this.session.episode || null,
        progressPct: pct
      }).catch(function () {});
    },

    tryFallback: function () {
      if (!this.active || !this.session) return;
      var next = this.sourceIndex + 1;
      var sources = this.session.sources || [];
      while (next < sources.length && !sources[next].url) next++;
      if (next < sources.length) {
        if (root.MonCloudiApp) root.MonCloudiApp.toast('Source indisponible — essai de la suivante…');
        this.startSource(next);
      } else {
        this.buffering = false;
        this.panel = 'sources';
        this.showControls();
        this.renderAll();
      }
    },

    togglePlayPause: function () {
      if (!this.active) return;
      this.showControls();
      if (this.mode === 'mpv') {
        root.MonCloudiApi.invoke('mpv_command', { args: ['cycle', 'pause'] }).catch(function () {});
        this.paused = !this.paused;
        this.sendScrobble(this.paused ? 'pause' : 'start');
        this.renderBottomBar();
        return;
      }
      var v = document.getElementById('html5-player');
      if (v.paused) { v.play(); this.sendScrobble('start'); } else { v.pause(); this.sendScrobble('pause'); }
    },

    seekTo: function (targetSec) {
      if (!this.active || !this.session || this.session.isLive) return;
      var maxD = this.durationSec > 0 ? this.durationSec : 99999;
      var target = Math.max(0, Math.min(maxD, targetSec));
      this.currentSec = target;
      this.showControls();
      if (this.mode === 'mpv') {
        root.MonCloudiApi.invoke('mpv_command', { args: ['seek', target, 'absolute'] }).catch(function () {});
      } else {
        try { document.getElementById('html5-player').currentTime = target; } catch (e) {}
      }
      this.updateProgressDom();
    },

    seekBy: function (deltaSec) {
      if (this.mode === 'mpv') {
        this.showControls();
        root.MonCloudiApi.invoke('mpv_command', { args: ['seek', deltaSec, 'relative'] }).catch(function () {});
        return;
      }
      this.seekTo(this.currentSec + deltaSec);
    },

    setVolume: function (vol) {
      this.volume = Math.max(0, Math.min(150, Math.round(vol)));
      this.muted = this.volume === 0;
      this.showControls();
      if (this.mode === 'mpv') {
        root.MonCloudiApi.invoke('mpv_command', { args: ['set_property', 'volume', this.volume] }).catch(function () {});
        root.MonCloudiApi.invoke('mpv_command', { args: ['set_property', 'mute', false] }).catch(function () {});
      } else {
        var v = document.getElementById('html5-player');
        if (v) { v.volume = Math.min(1, this.volume / 100); v.muted = this.muted; }
      }
      this.renderBottomBar();
      if (this.panel === 'settings') this.renderSidePanel();
    },

    toggleMute: function () {
      this.muted = !this.muted;
      this.showControls();
      if (this.mode === 'mpv') {
        root.MonCloudiApi.invoke('mpv_command', { args: ['set_property', 'mute', this.muted] }).catch(function () {});
      } else {
        var v = document.getElementById('html5-player');
        if (v) v.muted = this.muted;
      }
      this.renderBottomBar();
      if (this.panel === 'settings') this.renderSidePanel();
    },

    setSpeed: function (sp) {
      this.speed = sp;
      if (this.mode === 'mpv') {
        root.MonCloudiApi.invoke('mpv_command', { args: ['set_property', 'speed', sp] }).catch(function () {});
      } else {
        var v = document.getElementById('html5-player');
        if (v) v.playbackRate = sp;
      }
      root.MonCloudiApi.Store.updateSettings({ playbackSpeed: sp });
      this.updateProgressDom();
      this.renderSidePanel();
    },

    setAudioDelay: function (delaySec) {
      var clamped = Math.max(-5.0, Math.min(5.0, Math.round(delaySec * 1000) / 1000));
      this.audioDelay = clamped;
      root.MonCloudiApi.Store.settings.audioDelaySec = clamped;
      if (this.mode === 'mpv') {
        root.MonCloudiApi.invoke('mpv_set_audio_delay', { delaySec: clamped }).catch(function () {});
      }
      this.renderSidePanel();
    },

    quickToggleSubtitles: function () {
      if (!this.active || (this.session && this.session.isLive)) return;
      var currentlyOn = this.subVisible && this.activeSubId != null;
      if (currentlyOn) {
        this.lastActiveSubId = this.activeSubId;
        this.selectSubtitle(null);
        if (root.MonCloudiApp) root.MonCloudiApp.toast('Sous-titres désactivés');
      } else {
        var target = this.lastActiveSubId;
        if (target == null || !this.subtitleTracks.some(function (t) { return t.id === target; })) {
          var fr = this.subtitleTracks.find(function (t) { return /fr|fre|fra/i.test(String(t.lang || t.label || '')); });
          target = fr ? fr.id : (this.subtitleTracks[0] ? this.subtitleTracks[0].id : null);
        }
        if (target != null) {
          this.selectSubtitle(target);
          if (root.MonCloudiApp) root.MonCloudiApp.toast('Sous-titres activés');
        } else {
          if (root.MonCloudiApp) root.MonCloudiApp.toast('Aucune piste de sous-titres disponible');
        }
      }
    },

    toggleRecord: async function () {
      if (!this.active || this.mode !== 'mpv') {
        if (root.MonCloudiApp) root.MonCloudiApp.toast('Enregistrement DVR disponible avec le lecteur mpv intégré.');
        return;
      }
      try {
        var res = await root.MonCloudiApi.invoke('mpv_toggle_record', {
          label: (this.session && this.session.title) || 'MonCloudi_Live'
        });
        this.recording = !!(res && res.recording);
        this.recordingPath = (res && res.path) || null;
        this.recordingStartedAt = (res && res.startedAt) || (this.recording ? Date.now() : null);
        this.syncRecTimer();
        this.renderTopBar();
        this.renderBottomBar();
        if (root.MonCloudiApp) {
          root.MonCloudiApp.toast(
            this.recording
              ? ('● Enregistrement DVR démarré')
              : ('Enregistrement sauvegardé : ' + (this.recordingPath || 'OK'))
          );
        }
      } catch (e) {
        if (root.MonCloudiApp) root.MonCloudiApp.toast('DVR : ' + e);
      }
    },

    syncRecTimer: function () {
      if (this.recTimerInterval) { clearInterval(this.recTimerInterval); this.recTimerInterval = null; }
      if (!this.recording) return;
      var self = this;
      this.recTimerInterval = setInterval(function () {
        if (!self.active || !self.recording) {
          clearInterval(self.recTimerInterval);
          self.recTimerInterval = null;
          return;
        }
        var el = document.getElementById('emb-rec-elapsed');
        if (el) el.textContent = formatRecElapsed(self.recordingStartedAt);
      }, 1000);
    },

    switchToLastChannel: function () {
      if (!this.lastChannel || !root.MonCloudiApp) {
        if (root.MonCloudiApp) root.MonCloudiApp.toast('Aucune chaîne précédente');
        return;
      }
      var target = this.lastChannel;
      root.MonCloudiApp.openItem(target, true);
    },

    selectAudio: function (trackId) {
      this.activeAudioId = trackId;
      if (this.mode === 'mpv') {
        root.MonCloudiApi.invoke('mpv_select_audio', { trackId: trackId }).catch(function () {});
      }
      this.renderTopBar();
      this.renderSidePanel();
    },

    selectSubtitle: function (trackId) {
      if (trackId != null) this.lastActiveSubId = trackId;
      this.activeSubId = trackId;
      this.subVisible = trackId != null;
      if (this.mode === 'mpv') {
        root.MonCloudiApi.invoke('mpv_select_subtitle', { trackId: trackId }).catch(function () {});
      } else {
        this.externalSubCues = [];
        var t = this.subtitleTracks.find(function (x) { return x.id === trackId; });
        if (t && t.url) {
          fetch(t.url).then(function (r) { return r.text(); }).then(function (txt) {
            Player.externalSubCues = parseSrtOrVtt(txt);
          }).catch(function () {});
        }
      }
      this.renderTopBar();
      this.renderSidePanel();
    },

    setSubDelay: function (sec) {
      var rounded = Math.round(sec * 100) / 100;
      this.subDelay = rounded;
      if (this.mode === 'mpv') {
        root.MonCloudiApi.invoke('mpv_command', { args: ['set_property', 'sub-delay', rounded] }).catch(function () {});
      }
      this.renderSidePanel();
    },

    setSubScale: function (scale) {
      var clamped = Math.max(0.5, Math.min(2.0, Math.round(scale * 100) / 100));
      this.subScale = clamped;
      if (this.mode === 'mpv') {
        root.MonCloudiApi.invoke('mpv_command', { args: ['set_property', 'sub-scale', clamped] }).catch(function () {});
      }
      this.renderSidePanel();
    },

    loadLocalSubtitle: async function () {
      if (this.mode !== 'mpv') {
        if (root.MonCloudiApp) root.MonCloudiApp.toast('Disponible uniquement avec le lecteur mpv intégré.');
        return;
      }
      try {
        var res = await root.MonCloudiApi.invoke('mpv_load_local_subtitle');
        if (res && res.loaded && root.MonCloudiApp) {
          root.MonCloudiApp.toast('Sous-titres chargés !');
        }
      } catch (e) {
        if (root.MonCloudiApp) root.MonCloudiApp.toast('Erreur : ' + e);
      }
    },

    fetchOnlineSubtitles: async function () {
      if (this.mode !== 'mpv') return;
      this.loadingOnlineSubs = true;
      this.renderSidePanel();
      try {
        var res = await root.MonCloudiApi.invoke('mpv_fetch_online_subtitles');
        var n = (res && res.count) || 0;
        if (root.MonCloudiApp) root.MonCloudiApp.toast(n > 0 ? (n + ' sous-titre(s) en ligne ajoutés !') : 'Aucun sous-titre trouvé en ligne.');
      } catch (e) {
        if (root.MonCloudiApp) root.MonCloudiApp.toast('Sous-titres en ligne : ' + e);
      }
      this.loadingOnlineSubs = false;
      this.renderSidePanel();
    },

    setAspect: function (modeId) {
      this.aspectMode = modeId;
      if (this.mode === 'mpv') {
        root.MonCloudiApi.invoke('mpv_set_aspect', { mode: modeId }).catch(function () {});
      } else {
        var m = ASPECT_MODES.find(function (x) { return x.id === modeId; }) || ASPECT_MODES[0];
        var v = document.getElementById('html5-player');
        if (v) v.style.objectFit = m.css;
      }
      this.renderSidePanel();
    },

    cycleAspect: function () {
      var idx = ASPECT_MODES.findIndex(function (x) { return x.id === this.aspectMode; }.bind(this));
      var next = ASPECT_MODES[(idx + 1) % ASPECT_MODES.length];
      this.setAspect(next.id);
      if (root.MonCloudiApp) root.MonCloudiApp.toast('Format : ' + next.label);
    },

    toggleNightMode: function () {
      this.nightMode = !this.nightMode;
      root.MonCloudiApi.Store.settings.nightAudioMode = this.nightMode;
      if (this.mode === 'mpv') {
        root.MonCloudiApi.invoke('mpv_set_night_mode', { enabled: this.nightMode }).catch(function () {});
      }
      this.renderSidePanel();
    },

    toggleAfr: function () {
      var next = !root.MonCloudiApi.Store.settings.autoFrameRate;
      root.MonCloudiApi.Store.settings.autoFrameRate = next;
      if (this.mode === 'mpv') {
        root.MonCloudiApi.invoke('mpv_set_afr', { enabled: next }).catch(function () {});
      }
      this.renderSidePanel();
    },

    setShader: function (presetId) {
      root.MonCloudiApi.Store.settings.videoShaderPreset = presetId;
      if (this.mode === 'mpv') {
        root.MonCloudiApi.invoke('mpv_set_shader', { presetId: presetId }).catch(function () {});
      }
      this.renderSidePanel();
    },

    setFullscreen: async function (on, hideNow) {
      if (on && this.pip) {
        this.pip = false;
      }
      this.fullscreen = on;
      if (on) this.panel = null;
      try {
        await root.MonCloudiApi.invoke('mpv_set_fullscreen', { on: on });
      } catch (e) {
        var win = root.MonCloudiApi.currentWindow();
        if (win && win.setFullscreen) await win.setFullscreen(on).catch(function () {});
      }
      this.renderAll();
      if (on && hideNow && !this.paused && !this.panel) {
        this.hideControls();
      } else {
        this.showControls();
      }
      var self = this;
      setTimeout(function () { self.syncMpvBounds(); }, 100);
    },

    toggleFullscreen: function () {
      var entering = !this.fullscreen;
      this.setFullscreen(entering, entering);
    },

    togglePip: async function () {
      var next = !this.pip;
      if (next && this.fullscreen) this.fullscreen = false;
      this.pip = next;
      if (next) {
        this.panel = null;
        this.barsVisible = true;
      }
      try {
        await root.MonCloudiApi.invoke('mpv_set_pip', { on: next });
      } catch (e) {}
      this.renderAll();
      var self = this;
      setTimeout(function () { self.syncMpvBounds(); }, 100);
    },

    togglePanel: function (name) {
      this.panel = this.panel === name ? null : name;
      this.showControls();
      this.renderAll();
      var self = this;
      requestAnimationFrame(function () { self.syncMpvBounds(); });
    },

    getActiveSkipSegment: function () {
      var t = this.currentSec;
      for (var i = 0; i < this.skipSegments.length; i++) {
        var seg = this.skipSegments[i];
        if (t >= seg.start && t < seg.stop - 1.0) return seg;
      }
      // Also check mpv chapters for Opening / Intro / Credits
      for (var j = 0; j < this.chapters.length; j++) {
        var ch = this.chapters[j];
        var title = String(ch.title || '').toLowerCase();
        var isIntro = /(intro|opening|\bop\b|g[ée]n[ée]rique|recap)/.test(title);
        var isOutro = /(outro|ending|\bed\b|credits)/.test(title);
        if (!isIntro && !isOutro) continue;
        var start = ch.time || 0;
        var stop = (this.chapters[j + 1] && this.chapters[j + 1].time) || (start + 90);
        if (t >= start && t < stop - 1.0) {
          return { kind: isOutro ? 'ed' : 'op', start: start, stop: stop };
        }
      }
      return null;
    },

    onTimeTick: function () {
      if (!this.active || !this.session) return;
      var Store = root.MonCloudiApi.Store;
      if (!this.session.isLive && this.session.item && Math.abs(this.currentSec - this.lastSavedSec) >= 10) {
        var delta = Math.max(0, Math.min(15, this.currentSec - this.lastSavedSec));
        this.lastSavedSec = this.currentSec;
        Store.recordProgress(this.session.item, this.session.episodeData, this.session.subtitle, this.currentSec, this.durationSec, delta);
      }

      // Auto-skip intro if enabled
      var activeSeg = this.getActiveSkipSegment();
      if (activeSeg && Store.settings.autoSkipIntro && activeSeg.kind === 'op') {
        var skKey = activeSeg.kind + ':' + Math.round(activeSeg.start);
        if (!this.skippedSegments[skKey]) {
          this.skippedSegments[skKey] = true;
          this.seekTo(activeSeg.stop);
          if (root.MonCloudiApp) root.MonCloudiApp.toast('Intro passée automatiquement');
        }
      }

      this.updateProgressDom();
      this.updateSkipButtonDom(activeSeg);

      if (this.mode === 'html5') {
        var subBox = document.getElementById('player-sub-box');
        if (subBox) {
          var text = '';
          var adjSec = this.currentSec - (this.subDelay || 0);
          for (var i = 0; i < this.externalSubCues.length; i++) {
            var c = this.externalSubCues[i];
            if (adjSec >= c.start && adjSec <= c.end) { text = c.text; break; }
          }
          subBox.textContent = text;
          subBox.style.display = text ? 'inline-block' : 'none';
        }
      }
    },

    updateSkipButtonDom: function (seg) {
      var btn = document.getElementById('emb-skip-btn');
      if (!btn) return;
      var enabled = root.MonCloudiApi.Store.settings.skipIntroButton !== false;
      if (seg && enabled) {
        btn.classList.remove('hidden');
        btn.textContent = seg.kind === 'ed' ? 'Passer le générique ⏭' : (seg.kind === 'recap' ? 'Passer le résumé ⏭' : "Passer l'intro ⏭");
        btn.onclick = function () { Player.seekTo(seg.stop); };
      } else {
        btn.classList.add('hidden');
      }
    },

    updateProgressDom: function () {
      var displaySec = this.draggingTimeline ? this.dragTargetSec : this.currentSec;
      var pct = this.durationSec > 0 ? Math.max(0, Math.min(100, (displaySec / this.durationSec) * 100)) : 0;
      var fill = document.getElementById('osd-progress-fill');
      var thumb = document.getElementById('osd-progress-thumb');
      var curEl = document.getElementById('osd-time-cur');
      var durEl = document.getElementById('osd-time-dur');
      if (fill) fill.style.width = pct + '%';
      if (thumb) thumb.style.left = pct + '%';
      if (curEl) curEl.textContent = formatTime(displaySec);
      if (durEl) durEl.textContent = formatTime(this.durationSec);
      var finEl = document.getElementById('osd-finish-time');
      if (finEl && this.session && !this.session.isLive) {
        finEl.textContent = formatCinemaFinish(displaySec, this.durationSec, this.speed, !!this.session.isMovie);
      }
    },

    renderAll: function () {
      this.renderTopBar();
      this.renderSidePanel();
      this.renderBottomBar();
      this.renderOverlays();
      this.applyBarsVisibility();
    },

    renderOverlays: function () {
      var box = document.getElementById('player-video-overlays');
      if (!box || !this.active) return;
      var Store = root.MonCloudiApi.Store;
      if (this.mode === 'mpv' && !this.embedded) {
        box.innerHTML =
          '<div class="mpv-banner">' +
            '<h2 style="font-family:var(--font-display);font-size:28px;margin-bottom:8px;">Lecture active dans la fenêtre mpv</h2>' +
            '<p class="muted" style="margin-bottom:18px;">' + esc(this.session && this.session.title) + '</p>' +
            '<div class="row-gap">' +
              '<button class="btn-primary btn-sm" id="ext-toggle">' + (this.paused ? '▶ Reprendre' : '⏸ Pause') + '</button>' +
              '<button class="btn-danger btn-sm" id="ext-stop">Arrêter</button>' +
            '</div>' +
          '</div>';
        var et = box.querySelector('#ext-toggle');
        var es = box.querySelector('#ext-stop');
        if (et) et.onclick = function () { Player.togglePlayPause(); };
        if (es) es.onclick = function () { Player.close(); };
        return;
      }
      if (this.mode === 'html5') {
        var subColor = root.MonCloudiApi.normalizeColorHex(Store.settings.subtitleColor, '#FFFFFF');
        var subBg = Math.max(0, Math.min(100, Store.settings.subtitleBackground || 0)) / 100;
        var subPx = Math.round((Store.settings.subtitleSize || 55) * 0.62 * (this.subScale || 1));
        box.innerHTML =
          (this.buffering ? '<div class="player-spinner"><div class="spinner"></div></div>' : '') +
          '<div class="player-sub-wrap"><span id="player-sub-box" class="player-sub-box" style="display:none;font-size:' + subPx + 'px;color:' + subColor + ';font-weight:' + (Store.settings.subtitleBold ? '700' : '500') + ';background:rgba(0,0,0,' + subBg + ');"></span></div>';
      } else {
        // In embedded Win32 --wid mode, mpv owns the video slot cleanly; don't put overlapping DOM over it
        box.innerHTML = '';
      }
    },

    renderTopBar: function () {
      var bar = document.getElementById('player-top-bar');
      if (!bar || !this.active || !this.session) return;
      bar.classList.toggle('pip-compact', this.pip);
      var sources = this.session.sources || [];
      var curSrc = sources[this.sourceIndex] || null;
      var activeAudio = this.audioTracks.find(function (t) { return t.id === Player.activeAudioId || t.selected; });
      var activeSub = this.subVisible ? this.subtitleTracks.find(function (t) { return t.id === Player.activeSubId; }) : null;
      var audioLabel = (activeAudio && activeAudio.lang && activeAudio.lang !== 'und') ? ('Audio · ' + activeAudio.lang.toUpperCase().slice(0, 3)) : 'Audio';
      var subLabel = activeSub
        ? ('ST · ' + (activeSub.lang || 'ON').toUpperCase().slice(0, 3))
        : (this.subtitleTracks.length ? ('ST (' + this.subtitleTracks.length + ')') : 'Sous-titres');
      var hasEpisodes = !this.session.isLive && Array.isArray(this.session.episodes) && this.session.episodes.length > 1;
      var directorText = (!this.session.isLive && this.session.isMovie && this.session.director) ? String(this.session.director).trim() : '';
      var recLabel = this.recording ? ('● REC <span id="emb-rec-elapsed">' + formatRecElapsed(this.recordingStartedAt) + '</span>') : '● REC';

      bar.innerHTML =
        '<button class="emb-icon-btn" data-pa="close" title="Fermer la vidéo (Échap)">←</button>' +
        '<div class="emb-title-col">' +
          '<div class="emb-title">' + esc(this.session.title) + (this.session.subtitle ? (' · ' + esc(this.session.subtitle)) : '') + '</div>' +
          (!this.pip
            ? '<div class="emb-sub">' +
                (directorText ? '<span class="emb-director">Réalisé par : ' + esc(directorText) + '</span>' : '') +
                (directorText && curSrc ? ' · ' : '') +
                (curSrc ? esc(curSrc.label || curSrc.name) : '') +
                (this.buffering ? ' · Chargement…' : '') +
              '</div>'
            : '') +
        '</div>' +
        (!this.pip
          ? (this.session.isLive
              ? (this.lastChannel ? '<button class="emb-pill" data-pa="last-channel" title="Chaîne précédente (L)">↩ ' + esc(this.lastChannel.name) + '</button>' : '') +
                '<button class="emb-pill' + (this.panel === 'epg' ? ' active' : '') + '" data-pa="panel:epg" title="Guide EPG transparent (G)">📺 Guide</button>'
              : '') +
            (this.mode === 'mpv' ? '<button class="emb-pill emb-rec-btn' + (this.recording ? ' recording' : '') + '" data-pa="record" title="Enregistrement DVR en direct">' + recLabel + '</button>' : '') +
            (sources.length > 1 ? '<button class="emb-pill' + (this.panel === 'sources' ? ' active' : '') + '" data-pa="panel:sources">☰ Sources (' + sources.length + ')</button>' : '') +
            '<button class="emb-pill' + (this.panel === 'audio' ? ' active' : '') + '" data-pa="panel:audio">🔊 ' + esc(audioLabel) + '</button>' +
            (!this.session.isLive ? '<button id="emb-sub-pill" class="emb-pill' + (this.panel === 'subtitles' ? ' active' : (activeSub ? ' hi' : '')) + '" data-pa="panel:subtitles" title="Clic : panneau · Appui long / clic droit / S : ON/OFF rapide">💬 ' + esc(subLabel) + '</button>' : '') +
            (hasEpisodes ? '<button class="emb-pill' + (this.panel === 'episodes' ? ' active' : '') + '" data-pa="panel:episodes">▤ Épisodes</button>' : '') +
            '<button class="emb-icon-btn' + (this.panel === 'settings' ? ' active' : '') + '" data-pa="panel:settings" title="Lecture & Image (Vitesse, Zoom, Mode nuit, Shaders, Stats)">⚙</button>'
          : '') +
        '<button class="emb-icon-btn" data-pa="pip" title="' + (this.pip ? 'Agrandir' : "Image dans l'image (Ctrl+P)") + '">' + (this.pip ? '⤢' : '⧉') + '</button>' +
        (!this.pip ? '<button class="emb-icon-btn" data-pa="fullscreen" title="' + (this.fullscreen ? 'Quitter le plein écran (F)' : 'Plein écran (F)') + '">' + (this.fullscreen ? '⤡' : '⛶') + '</button>' : '');

      this.bindActionButtons(bar);
      this.syncRecTimer();

      // Long-press (420ms) or right-click on Subtitles pill quickly toggles Subtitles ON/OFF
      var subPill = bar.querySelector('#emb-sub-pill');
      if (subPill) {
        var lpTimer = null;
        var lpFired = false;
        subPill.addEventListener('mousedown', function (ev) {
          if (ev.button !== 0) return;
          lpFired = false;
          lpTimer = setTimeout(function () {
            lpFired = true;
            Player.quickToggleSubtitles();
          }, 420);
        });
        var cancelLp = function () { if (lpTimer) { clearTimeout(lpTimer); lpTimer = null; } };
        subPill.addEventListener('mouseup', cancelLp);
        subPill.addEventListener('mouseleave', cancelLp);
        subPill.addEventListener('click', function (ev) {
          if (lpFired) { ev.preventDefault(); ev.stopImmediatePropagation(); lpFired = false; }
        }, true);
        subPill.addEventListener('contextmenu', function (ev) {
          ev.preventDefault();
          Player.quickToggleSubtitles();
        });
      }
    },

    renderBottomBar: function () {
      var bar = document.getElementById('player-bottom-bar');
      if (!bar || !this.active || !this.session) return;
      var Store = root.MonCloudiApi.Store;
      var displaySec = this.draggingTimeline ? this.dragTargetSec : this.currentSec;
      var pct = this.durationSec > 0 ? Math.max(0, Math.min(100, (displaySec / this.durationSec) * 100)) : 0;
      var isLive = !!this.session.isLive;
      var hasNext = !!this.session.onNextEpisode;

      var finishStr = !isLive ? formatCinemaFinish(displaySec, this.durationSec, this.speed, !!this.session.isMovie) : '';

      bar.innerHTML =
        (!isLive
          ? '<div class="emb-timeline-row">' +
              '<span id="osd-time-cur" class="emb-time">' + formatTime(displaySec) + '</span>' +
              '<div id="osd-timeline-wrap" class="osd-timeline-wrap" title="Cliquer ou glisser · Shift+←/→ ±1 min · Ctrl+←/→ ±5 min">' +
                '<div class="osd-progress-track">' +
                  '<div id="osd-progress-fill" class="osd-progress-fill" style="width:' + pct + '%;"></div>' +
                  '<div id="osd-progress-thumb" class="osd-progress-thumb" style="left:' + pct + '%;"></div>' +
                '</div>' +
              '</div>' +
              '<span id="osd-time-dur" class="emb-time emb-time-r">' + formatTime(this.durationSec) + '</span>' +
            '</div>' +
            '<div class="emb-timeline-sub-row"><span id="osd-finish-time" class="emb-finish-time">' + esc(finishStr) + '</span></div>'
          : '<div class="emb-live-row"><span class="emb-live-dot"></span><strong>EN DIRECT</strong>' +
              (this.recording ? '<span class="emb-rec-pill-inline">● REC</span>' : '') +
              '<span class="muted" style="margin-left:10px;">' + esc(this.session.subtitle || '') + '</span></div>') +
        '<div class="emb-ctrl-row">' +
          '<button class="emb-icon-btn emb-play-btn" data-pa="toggle" title="Lecture / Pause (Espace)">' + (this.paused ? '▶' : '⏸') + '</button>' +
          (!isLive
            ? '<button class="emb-seek-pill" data-pa="seek:-300">−5 min</button>' +
              '<button class="emb-seek-pill" data-pa="seek:-10">−10 s</button>' +
              '<button class="emb-seek-pill" data-pa="seek:10">+10 s</button>' +
              '<button class="emb-seek-pill" data-pa="seek:300">+5 min</button>' +
              (Store.settings.skip85Button ? '<button class="emb-seek-pill" data-pa="seek:85">+85 s</button>' : '')
            : '') +
          '<button id="emb-skip-btn" class="emb-seek-pill emb-skip-inline hidden">Passer l’intro ⏭</button>' +
          (hasNext ? '<button class="emb-seek-pill" data-pa="next-ep">Épisode suivant ⏭</button>' : '') +
          '<div style="flex:1;"></div>' +
          '<button class="emb-icon-btn" data-pa="mute" title="Muet (M)">' + (this.muted || this.volume === 0 ? '🔇' : '🔊') + '</button>' +
          '<input id="osd-vol-slider" class="osd-volume-slider" type="range" min="0" max="150" value="' + (this.muted ? 0 : this.volume) + '" title="Volume (0 – 150 %)" />' +
          '<span class="emb-vol-pct">' + (this.muted ? '0' : this.volume) + '%</span>' +
          '<button class="emb-icon-btn" data-pa="fullscreen" title="Plein écran (F)">' + (this.fullscreen ? '⤡' : '⛶') + '</button>' +
        '</div>';

      this.bindActionButtons(bar);
      var volSlider = bar.querySelector('#osd-vol-slider');
      if (volSlider) {
        volSlider.oninput = function () { Player.setVolume(parseInt(this.value, 10)); };
      }
      var tl = bar.querySelector('#osd-timeline-wrap');
      if (tl) {
        var seekAtEvent = function (ev, commit) {
          var rect = tl.getBoundingClientRect();
          if (rect.width <= 0 || Player.durationSec <= 0) return;
          var frac = Math.max(0, Math.min(1, (ev.clientX - rect.left) / rect.width));
          Player.dragTargetSec = frac * Player.durationSec;
          Player.updateProgressDom();
          if (commit) Player.seekTo(Player.dragTargetSec);
        };
        tl.onmousedown = function (ev) {
          Player.draggingTimeline = true;
          seekAtEvent(ev, false);
          var onMove = function (e2) { if (Player.draggingTimeline) seekAtEvent(e2, false); };
          var onUp = function (e2) {
            if (Player.draggingTimeline) seekAtEvent(e2, true);
            Player.draggingTimeline = false;
            window.removeEventListener('mousemove', onMove);
            window.removeEventListener('mouseup', onUp);
          };
          window.addEventListener('mousemove', onMove);
          window.addEventListener('mouseup', onUp);
        };
      }
      this.updateSkipButtonDom(this.getActiveSkipSegment());
    },

    renderSidePanel: function () {
      var el = document.getElementById('player-side-panel');
      if (!el) return;
      if (!this.panel || this.pip) {
        el.classList.add('hidden');
        el.innerHTML = '';
        return;
      }
      el.classList.remove('hidden');
      var Store = root.MonCloudiApi.Store;
      var titles = {
        subtitles: 'Sous-titres',
        audio: 'Pistes audio',
        sources: 'Sources (VF / VOSTFR)',
        episodes: 'Épisodes',
        settings: 'Lecture & Image',
        epg: 'Guide TV en direct'
      };
      el.classList.toggle('emb-epg-panel', this.panel === 'epg');
      var body = '';

      if (this.panel === 'subtitles') {
        var activeId = this.subVisible ? this.activeSubId : null;
        var delayStr = (this.subDelay >= 0 ? '+' : '') + this.subDelay.toFixed(2) + ' s';
        var scalePct = Math.round((this.subScale || 1) * 100) + ' %';
        body =
          '<div class="emb-panel-sec-lbl">Synchronisation (touches Z / X)</div>' +
          '<div class="emb-chip-row">' +
            '<button class="emb-chip" data-pa="sub-delay-d:-0.25">−0.25 s</button>' +
            '<button class="emb-chip' + (this.subDelay !== 0 ? ' active' : '') + '" data-pa="sub-delay:0">' + delayStr + '</button>' +
            '<button class="emb-chip" data-pa="sub-delay-d:0.25">+0.25 s</button>' +
          '</div>' +
          '<div class="emb-panel-sec-lbl">Taille en direct</div>' +
          '<div class="emb-chip-row">' +
            '<button class="emb-chip" data-pa="sub-scale-d:-0.1">A−</button>' +
            '<button class="emb-chip' + (Math.abs(this.subScale - 1) > 0.02 ? ' active' : '') + '" data-pa="sub-scale:1">' + scalePct + '</button>' +
            '<button class="emb-chip" data-pa="sub-scale-d:0.1">A+</button>' +
          '</div>' +
          '<div class="emb-chip-row" style="margin-top:8px;">' +
            '<button class="btn-tonal btn-sm" style="flex:1;" data-pa="online-subs"' + (this.loadingOnlineSubs ? ' disabled' : '') + '>' + (this.loadingOnlineSubs ? 'Recherche…' : '🌐 En ligne') + '</button>' +
            '<button class="btn-tonal btn-sm" style="flex:1;" data-pa="local-sub">📁 Fichier .srt/.vtt</button>' +
          '</div>' +
          '<hr class="emb-hr"/>' +
          '<div class="emb-panel-scroll">' +
            '<button class="emb-choice' + (activeId == null ? ' active' : '') + '" data-pa="pick-sub:off">' +
              '<div><div class="emb-choice-t">Désactivés</div><div class="emb-choice-s">Masquer les sous-titres</div></div>' +
              (activeId == null ? '<span>✓</span>' : '') +
            '</button>' +
            (!this.subtitleTracks.length
              ? '<p class="muted" style="font-size:12.5px;padding:10px 4px;">' + (this.loadingOnlineSubs ? 'Recherche de sous-titres en ligne…' : 'Aucune piste détectée. Cliquez sur « 🌐 En ligne » ou chargez un fichier .srt/.vtt.') + '</p>'
              : this.subtitleTracks.map(function (t) {
                  var sel = activeId === t.id;
                  var subMeta = [t.codec ? t.codec.toUpperCase() : '', t.lang || ''].filter(Boolean).join(' · ');
                  return '<button class="emb-choice' + (sel ? ' active' : '') + '" data-pa="pick-sub:' + t.id + '">' +
                    '<div><div class="emb-choice-t">' + esc(t.label) + '</div>' + (subMeta ? '<div class="emb-choice-s">' + esc(subMeta) + '</div>' : '') + '</div>' +
                    (sel ? '<span>✓</span>' : '') +
                  '</button>';
                }).join('')) +
          '</div>';
      } else if (this.panel === 'audio') {
        var sources = (this.session && this.session.sources) || [];
        var audioDelayLbl = formatAudioDelayMs(this.audioDelay);
        body =
          '<div class="emb-panel-sec-lbl">Synchronisation audio (Lip-Sync)</div>' +
          '<div class="emb-chip-row">' +
            '<button class="emb-chip" data-pa="audio-delay-d:-0.05">−50 ms</button>' +
            '<button class="emb-chip' + (Math.abs(this.audioDelay) > 0.001 ? ' active' : '') + '" data-pa="audio-delay:0">' + esc(audioDelayLbl) + '</button>' +
            '<button class="emb-chip" data-pa="audio-delay-d:0.05">+50 ms</button>' +
          '</div>' +
          '<hr class="emb-hr"/>' +
          '<div class="emb-panel-scroll">' +
          (!this.audioTracks.length
            ? '<p class="muted" style="font-size:13px;padding:8px 4px;">Chargement des pistes audio…</p>'
            : this.audioTracks.map(function (t) {
                var sel = Player.activeAudioId != null ? t.id === Player.activeAudioId : !!t.selected;
                var meta = [t.codec ? t.codec.toUpperCase() : '', t.channels ? (t.channels + 'ch') : ''].filter(Boolean).join(' · ');
                return '<button class="emb-choice' + (sel ? ' active' : '') + '" data-pa="pick-audio:' + t.id + '">' +
                  '<div><div class="emb-choice-t">' + esc(t.label) + '</div>' + (meta ? '<div class="emb-choice-s">' + esc(meta) + '</div>' : '') + '</div>' +
                  (sel ? '<span>✓</span>' : '') +
                '</button>';
              }).join('')) +
          (this.audioTracks.length <= 1 && sources.length > 1
            ? '<div class="emb-hint-box">Ce flux ne contient qu’une piste audio. Ouvrez « Sources » en haut pour basculer entre VF et VOSTFR.</div>'
            : '') +
        '</div>';
      } else if (this.panel === 'epg') {
        var gs = (root.MonCloudiApp && root.MonCloudiApp.guideState) || { channels: [], epg: {} };
        var allCh = gs.channels || [];
        var epgMap = gs.epg || {};
        var q = String(this.epgSearch || '').trim().toLowerCase();
        var filt = this.epgFilter || 'all';
        var nowMs = Date.now();
        var fmtHm = function (ms) { var d = new Date(ms); return String(d.getHours()).padStart(2, '0') + ':' + String(d.getMinutes()).padStart(2, '0'); };
        var visCh = allCh.filter(function (c) {
          if (filt === 'fav' && !Store.isChannelFavorite(c.url)) return false;
          if (filt === 'radio' && !c.isRadio) return false;
          if (filt === 'all' && c.isRadio) return false;
          if (!q) return true;
          if ((c.name || '').toLowerCase().indexOf(q) >= 0 || (c.group || '').toLowerCase().indexOf(q) >= 0) return true;
          var progs = (c.epgId && epgMap[c.epgId.toLowerCase()]) || [];
          return progs.some(function (p) { return (p.title || '').toLowerCase().indexOf(q) >= 0; });
        }).slice(0, 80);

        body =
          '<input id="emb-epg-search" class="tv-input" style="width:100%;padding:7px 10px;font-size:13px;margin-bottom:8px;" placeholder="Rechercher chaîne ou programme…" value="' + esc(this.epgSearch) + '"/>' +
          '<div class="emb-chip-row">' +
            '<button class="emb-chip' + (filt === 'all' ? ' active' : '') + '" data-pa="epg-filter:all">TV</button>' +
            '<button class="emb-chip' + (filt === 'fav' ? ' active' : '') + '" data-pa="epg-filter:fav">★ Favoris</button>' +
            '<button class="emb-chip' + (filt === 'radio' ? ' active' : '') + '" data-pa="epg-filter:radio">📻 Radio</button>' +
            (this.lastChannel ? '<button class="emb-chip" data-pa="last-channel" title="Touche L">↩ Précédente</button>' : '') +
          '</div>' +
          '<div class="emb-panel-scroll">' +
          (!visCh.length
            ? '<p class="muted" style="font-size:12.5px;padding:12px 4px;">' + (allCh.length ? 'Aucune chaîne correspondante.' : 'Chargement des chaînes IPTV…') + '</p>'
            : visCh.map(function (ch) {
                var isCur = Player.currentChannel && Player.currentChannel.url === ch.url;
                var progs = (ch.epgId && epgMap[ch.epgId.toLowerCase()]) || [];
                var curP = progs.find(function (p) { return p.start <= nowMs && p.stop > nowMs; });
                var nextP = progs.find(function (p) { return p.start >= nowMs; });
                var pct = curP && curP.stop > curP.start ? Math.min(100, Math.max(0, Math.round(((nowMs - curP.start) / (curP.stop - curP.start)) * 100))) : 0;
                return '<button class="emb-choice' + (isCur ? ' active' : '') + '" data-epg-zap="' + esc(ch.url) + '">' +
                  '<div style="flex:1;min-width:0;">' +
                    '<div class="emb-choice-t">' + esc(ch.name) + (ch.tvArchive ? ' <span class="tag-pill tag-ok" style="font-size:9px;padding:1px 5px;">REPLAY</span>' : '') + '</div>' +
                    '<div class="emb-choice-s">' + (curP ? (fmtHm(curP.start) + ' · ' + esc(curP.title)) : esc(ch.group || 'Direct')) + '</div>' +
                    (curP ? '<div class="tonight-prog-track" style="margin-top:4px;"><div class="tonight-prog-fill" style="width:' + pct + '%;"></div></div>' : '') +
                    (nextP ? '<div class="emb-choice-s" style="opacity:0.7;">Ensuite ' + fmtHm(nextP.start) + ' : ' + esc(nextP.title) + '</div>' : '') +
                  '</div>' +
                  '<span>' + (isCur ? '▶' : '') + '</span>' +
                '</button>';
              }).join('')) +
          '</div>';
      } else if (this.panel === 'sources') {
        var srcs = (this.session && this.session.sources) || [];
        body = '<div class="emb-panel-scroll">' +
          srcs.map(function (s, idx) {
            var sel = idx === Player.sourceIndex;
            var badges = (s.badges || []).map(function (b) { return '<span class="tag-pill ' + b.cls + '">' + esc(b.label) + '</span>'; }).join('');
            return '<button class="emb-choice' + (sel ? ' active' : '') + '" data-pa="pick-source:' + idx + '">' +
              '<div style="min-width:0;"><div class="emb-choice-t">' + esc(s.addonName || s.name) + badges + '</div>' +
              '<div class="emb-choice-s">' + esc(s.description || s.label || '') + '</div></div>' +
              (sel ? '<span>✓</span>' : '') +
            '</button>';
          }).join('') +
        '</div>';
      } else if (this.panel === 'episodes') {
        var eps = (this.session && this.session.episodes) || [];
        var curEpData = this.session && this.session.episodeData;
        var item = this.session && this.session.item;
        body = '<div class="emb-panel-scroll">' +
          eps.map(function (ep, idx) {
            var epData = ep.directStreamUrl || ep.id;
            var epLbl = 'S' + (ep.season || 1) + 'E' + (ep.episode || ep.number || (idx + 1)) + (ep.title || ep.name ? (' · ' + (ep.title || ep.name)) : '');
            var isCur = epData === curEpData;
            var watched = item && Store.isWatched(item.apiName, epData);
            return '<button class="emb-choice' + (isCur ? ' active' : '') + '" data-pa="pick-ep:' + idx + '">' +
              '<div style="min-width:0;"><div class="emb-choice-t">' + esc(epLbl) + '</div>' +
              '<div class="emb-choice-s">' + (isCur ? 'En cours de lecture' : (watched ? 'Déjà vu' : '')) + '</div></div>' +
              (isCur ? '<span>▶</span>' : '') +
            '</button>';
          }).join('') +
        '</div>';
      } else if (this.panel === 'settings') {
        var curShader = Store.settings.videoShaderPreset || 'none';
        body = '<div class="emb-panel-scroll">' +
          '<div class="emb-panel-sec-lbl">Volume (' + (this.muted ? 'Muet' : (this.volume + ' %')) + ')</div>' +
          '<div class="emb-chip-row" style="margin-bottom:10px;">' +
            '<input id="panel-vol-slider" class="osd-volume-slider" style="width:100%;margin:0;" type="range" min="0" max="150" value="' + (this.muted ? 0 : this.volume) + '"/>' +
          '</div>' +
          (!this.session.isLive
            ? '<div class="emb-panel-sec-lbl">Vitesse de lecture</div><div class="emb-chip-row" style="flex-wrap:wrap;">' +
              SPEEDS.map(function (sp) {
                var act = Math.abs(Player.speed - sp) < 0.02;
                return '<button class="emb-chip' + (act ? ' active' : '') + '" data-pa="speed:' + sp + '">' + sp + '×</button>';
              }).join('') + '</div>'
            : '') +
          '<div class="emb-panel-sec-lbl" style="margin-top:10px;">Format d’image & Zoom (touche A)</div>' +
          ASPECT_MODES.map(function (m) {
            var sel = Player.aspectMode === m.id;
            return '<button class="emb-choice' + (sel ? ' active' : '') + '" data-pa="aspect:' + m.id + '"><div class="emb-choice-t">' + esc(m.label) + '</div>' + (sel ? '<span>✓</span>' : '') + '</button>';
          }).join('') +
          '<div class="emb-panel-sec-lbl" style="margin-top:10px;">Audio & Affichage</div>' +
          '<button class="emb-choice' + (this.nightMode ? ' active' : '') + '" data-pa="night"><div><div class="emb-choice-t">Mode nuit (voix boostées)</div><div class="emb-choice-s">Compresse les pics sonores (dynaudnorm)</div></div>' + (this.nightMode ? '<span>✓</span>' : '') + '</button>' +
          '<button class="emb-choice' + (Store.settings.autoFrameRate ? ' active' : '') + '" data-pa="afr"><div><div class="emb-choice-t">AFR (fréquence auto)</div><div class="emb-choice-s">Adapte l’écran au fps de la vidéo</div></div>' + (Store.settings.autoFrameRate ? '<span>✓</span>' : '') + '</button>' +
          '<button class="emb-choice' + (Store.settings.statsForNerds ? ' active' : '') + '" data-pa="stats"><div><div class="emb-choice-t">Stats for nerds</div><div class="emb-choice-s">fps, débit, cache, décodage matériel</div></div>' + (Store.settings.statsForNerds ? '<span>✓</span>' : '') + '</button>' +
          '<div class="emb-panel-sec-lbl" style="margin-top:10px;">Upscaling & Shaders GPU</div>' +
          '<div class="emb-chip-row" style="flex-wrap:wrap;">' +
            Store.SHADER_PRESETS.map(function (p) {
              return '<button class="emb-chip' + (curShader === p.id ? ' active' : '') + '" data-pa="shader:' + p.id + '">' + esc(p.shortLabel) + '</button>';
            }).join('') +
          '</div>' +
          (Store.settings.statsForNerds ? '<div id="emb-stats-box" class="emb-stats-box"></div>' : '') +
        '</div>';
      }

      el.innerHTML =
        '<div class="emb-panel-head"><h3>' + esc(titles[this.panel] || '') + '</h3><button class="emb-icon-btn" data-pa="panel-close">✕</button></div>' +
        '<hr class="emb-hr"/>' +
        body;

      this.bindActionButtons(el);
      var pvs = el.querySelector('#panel-vol-slider');
      if (pvs) pvs.oninput = function () { Player.setVolume(parseInt(this.value, 10)); };
      var epgIn = el.querySelector('#emb-epg-search');
      if (epgIn) {
        epgIn.oninput = function () {
          Player.epgSearch = this.value;
          Player.renderSidePanel();
          var again = document.getElementById('emb-epg-search');
          if (again) { again.focus(); again.selectionStart = again.selectionEnd = again.value.length; }
        };
      }
      el.querySelectorAll('[data-epg-zap]').forEach(function (btn) {
        btn.onclick = function () {
          var targetUrl = this.getAttribute('data-epg-zap');
          var gs = root.MonCloudiApp && root.MonCloudiApp.guideState;
          var ch = gs && (gs.channels || []).find(function (c) { return c.url === targetUrl; });
          if (ch && root.MonCloudiApp) root.MonCloudiApp.openItem(ch, true);
        };
      });
      if (this.panel === 'epg' && root.MonCloudiApp && !(root.MonCloudiApp.guideState && root.MonCloudiApp.guideState.channels && root.MonCloudiApp.guideState.channels.length)) {
        root.MonCloudiApp.ensureGuideDataLoaded().then(function () {
          if (Player.active && Player.panel === 'epg') Player.renderSidePanel();
        });
      }
      if (this.panel === 'settings' && Store.settings.statsForNerds) {
        this.updateStatsDom();
      }
    },

    updateStatsDom: function () {
      var box = document.getElementById('emb-stats-box');
      if (!box) return;
      var st = this.stats || {};
      var row = function (k, v) { return '<div class="emb-stat-line"><span>' + k + '</span><strong>' + esc(v || '—') + '</strong></div>'; };
      box.innerHTML =
        row('FPS vidéo', st.fps) +
        row('FPS écran', st.displayFps) +
        row('Débit vidéo', st.videoBitrate) +
        row('Débit audio', st.audioBitrate) +
        row('Cache réseau', st.cacheSpeed) +
        row('Synchro A/V', st.avsync) +
        row('Décodage', st.hwdec);
    },

    bindActionButtons: function (scopeEl) {
      scopeEl.querySelectorAll('[data-pa]').forEach(function (btn) {
        btn.onclick = function () {
          Player.handleAction(this.getAttribute('data-pa'));
        };
      });
    },

    handleAction: function (spec) {
      this.showControls();
      var parts = spec.split(':');
      var cmd = parts[0];
      var arg = parts.slice(1).join(':');
      if (cmd === 'close') this.close();
      else if (cmd === 'toggle') this.togglePlayPause();
      else if (cmd === 'seek') this.seekBy(parseFloat(arg) || 0);
      else if (cmd === 'mute') this.toggleMute();
      else if (cmd === 'fullscreen') this.toggleFullscreen();
      else if (cmd === 'pip') this.togglePip();
      else if (cmd === 'panel') this.togglePanel(arg);
      else if (cmd === 'panel-close') { this.panel = null; this.renderAll(); }
      else if (cmd === 'pick-audio') this.selectAudio(parseInt(arg, 10));
      else if (cmd === 'pick-sub') this.selectSubtitle(arg === 'off' ? null : parseInt(arg, 10));
      else if (cmd === 'sub-delay') this.setSubDelay(parseFloat(arg) || 0);
      else if (cmd === 'sub-delay-d') this.setSubDelay(this.subDelay + (parseFloat(arg) || 0));
      else if (cmd === 'sub-scale') this.setSubScale(parseFloat(arg) || 1);
      else if (cmd === 'sub-scale-d') this.setSubScale(this.subScale + (parseFloat(arg) || 0));
      else if (cmd === 'audio-delay') this.setAudioDelay(parseFloat(arg) || 0);
      else if (cmd === 'audio-delay-d') this.setAudioDelay(this.audioDelay + (parseFloat(arg) || 0));
      else if (cmd === 'record') this.toggleRecord();
      else if (cmd === 'last-channel') this.switchToLastChannel();
      else if (cmd === 'epg-filter') { this.epgFilter = arg || 'all'; this.renderSidePanel(); }
      else if (cmd === 'local-sub') this.loadLocalSubtitle();
      else if (cmd === 'online-subs') this.fetchOnlineSubtitles();
      else if (cmd === 'pick-source') this.switchSourceLive(parseInt(arg, 10) || 0);
      else if (cmd === 'pick-ep') {
        var idx = parseInt(arg, 10) || 0;
        if (this.session && this.session.onPickEpisode) this.session.onPickEpisode(idx);
      } else if (cmd === 'next-ep') {
        if (this.session && this.session.onNextEpisode) this.session.onNextEpisode();
      } else if (cmd === 'speed') this.setSpeed(parseFloat(arg) || 1.0);
      else if (cmd === 'aspect') this.setAspect(arg);
      else if (cmd === 'night') this.toggleNightMode();
      else if (cmd === 'afr') this.toggleAfr();
      else if (cmd === 'shader') this.setShader(arg);
      else if (cmd === 'stats') {
        var Store = root.MonCloudiApi.Store;
        Store.updateSettings({ statsForNerds: !Store.settings.statsForNerds });
        this.renderSidePanel();
      }
    },

    close: function (silent) {
      if (this.autoHideInterval) { clearInterval(this.autoHideInterval); this.autoHideInterval = null; }
      if (this.recTimerInterval) { clearInterval(this.recTimerInterval); this.recTimerInterval = null; }
      if (this.clickTimer) { clearTimeout(this.clickTimer); this.clickTimer = null; }
      if (this.active && this.session && !this.session.isLive && this.session.item && this.currentSec > 3) {
        this.sendScrobble('stop');
        root.MonCloudiApi.Store.recordProgress(this.session.item, this.session.episodeData, this.session.subtitle, this.currentSec, this.durationSec, 0);
      }
      root.MonCloudiApi.Store.saveLibrary(true);
      root.MonCloudiApi.invoke('mpv_stop').catch(function () {});
      this.stopHtml5();

      this.fullscreen = false;
      this.pip = false;
      this.barsVisible = true;
      this.panel = null;
      this.recording = false;
      this.recordingPath = null;
      this.recordingStartedAt = null;
      this.stillWatchingPrompt = false;
      this.active = false;
      this.session = null;

      var overlay = document.getElementById('player-overlay');
      if (overlay) { overlay.classList.add('hidden'); overlay.classList.remove('cursor-hidden'); }
      var appEl = document.getElementById('app');
      if (appEl) appEl.classList.remove('hidden');
      if (!silent && root.MonCloudiApp) root.MonCloudiApp.render();
    }
  };

  function parseSrtOrVtt(raw) {
    var cues = [];
    var blocks = String(raw || '').replace(/\r/g, '').split(/\n\n+/);
    var toSec = function (ts) {
      var m = ts.trim().match(/(?:(\d+):)?(\d{2}):(\d{2})[.,](\d{3})/);
      if (!m) return 0;
      return (parseInt(m[1] || '0', 10) * 3600) + (parseInt(m[2], 10) * 60) + parseInt(m[3], 10) + (parseInt(m[4], 10) / 1000);
    };
    for (var i = 0; i < blocks.length; i++) {
      var lines = blocks[i].split('\n').filter(Boolean);
      var tIdx = lines.findIndex(function (l) { return l.indexOf('-->') >= 0; });
      if (tIdx < 0) continue;
      var parts = lines[tIdx].split('-->');
      var txt = lines.slice(tIdx + 1).join('\n').replace(/<[^>]+>/g, '').trim();
      if (txt) cues.push({ start: toSec(parts[0]), end: toSec(parts[1]), text: txt });
    }
    return cues;
  }

  root.MonCloudiPlayer = Player;
})(window);
