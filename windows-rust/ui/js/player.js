/* MonCloudi Windows Rust — Dual Player (Integrated Netflix/myCANAL Auto-Hide HTML5 + Native mpv IPC) */
(function (root) {
  'use strict';

  var DISPLAY_MODES = [
    { id: 'fit', label: 'Ajuster', css: 'contain' },
    { id: 'fill', label: 'Remplir', css: 'cover' },
    { id: 'auto', label: 'Étirer', css: 'fill' }
  ];
  var SPEEDS = [0.5, 0.75, 1.0, 1.25, 1.5, 2.0];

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

  function shouldPreferMpv(src) {
    if (!src || !src.url) return false;
    var u = src.url.toLowerCase();
    var hasCustomHeaders = src.headers && Object.keys(src.headers).length > 0;
    if (hasCustomHeaders) return true;
    if (u.indexOf('.mkv') >= 0 || u.indexOf('.avi') >= 0 || u.indexOf('.ts') >= 0 || u.indexOf('.m3u8') >= 0 || u.indexOf('magnet:') === 0) {
      return true;
    }
    return false;
  }

  var Player = {
    active: false,
    session: null,
    sourceIndex: 0,
    mode: 'html5', // 'html5' | 'mpv'
    paused: false,
    buffering: false,
    fullscreen: false,
    volume: 100,
    muted: false,
    currentSec: 0,
    durationSec: 0,
    speed: 1.0,
    displayModeIdx: 0,
    osdVisible: true,
    osdTimer: null,
    mpvPollTimer: null,
    lastSavedSec: 0,
    panel: null,
    subtitleTracks: [],
    selectedSubtitle: -1,
    externalSubCues: [],
    showStats: false,
    draggingTimeline: false,

    open: function (session) {
      var Api = root.MonCloudiApi;
      var Store = Api.Store;
      this.close(true);
      this.active = true;
      this.session = session;
      this.sourceIndex = session.initialSourceIndex || 0;
      this.speed = Store.settings.playbackSpeed || 1.0;
      this.paused = false;
      this.buffering = true;
      this.currentSec = 0;
      this.durationSec = 0;
      this.panel = null;
      this.subtitleTracks = [];
      this.selectedSubtitle = -1;
      this.externalSubCues = [];
      this.lastSavedSec = 0;
      this.showStats = !!Store.settings.statsForNerds;

      document.getElementById('app').classList.add('hidden');
      var overlay = document.getElementById('player-overlay');
      overlay.classList.remove('hidden');
      overlay.classList.remove('cursor-hidden');

      this.bindMouseActivity(overlay);
      this.showOsd();
      this.startSource(this.sourceIndex, false);
      this.renderOsd();
    },

    bindMouseActivity: function (overlay) {
      if (overlay._boundActivity) return;
      overlay._boundActivity = true;
      var lastMove = 0;
      overlay.addEventListener('mousemove', function () {
        if (!Player.active) return;
        var now = Date.now();
        if (now - lastMove < 120) return;
        lastMove = now;
        Player.showOsd();
      });
      overlay.addEventListener('dblclick', function (ev) {
        if (!Player.active) return;
        if (ev.target && ev.target.closest && ev.target.closest('button, input, .osd-side-panel, .osd-timeline-wrap')) return;
        Player.toggleFullscreen();
      });
    },

    startSource: function (idx, forceMpv) {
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

      var resumeSec = 0;
      if (Store.settings.resumePlayback && !this.session.isLive && this.session.item) {
        var prev = Store.getProgress(this.session.item.apiName, this.session.episodeData || this.session.item.url);
        if (prev && prev.positionSec > 10 && prev.fraction < 0.92) resumeSec = prev.positionSec;
      }

      var mpvAvail = !!(Store.systemStats && Store.systemStats.mpvAvailable);
      if ((forceMpv || (mpvAvail && shouldPreferMpv(src))) && mpvAvail) {
        this.startMpv(src, resumeSec);
      } else {
        this.startHtml5(src, resumeSec);
      }
    },

    startMpv: function (src, resumeSec) {
      var self = this;
      var Api = root.MonCloudiApi;
      this.stopHtml5();
      this.mode = 'mpv';
      this.buffering = false;
      this.renderOsd();

      var subs = ((this.session && this.session.subtitles) || []).map(function (s) { return s.url; }).filter(Boolean);
      Api.invoke('mpv_launch', {
        url: src.url,
        title: (this.session.title || 'MonCloudi') + (this.session.subtitle ? (' · ' + this.session.subtitle) : ''),
        headers: src.headers || {},
        subtitles: subs,
        resumeSec: resumeSec || 0,
        fullscreen: this.fullscreen
      }).then(function () {
        if (self.mpvPollTimer) clearInterval(self.mpvPollTimer);
        self.mpvPollTimer = setInterval(function () {
          if (!self.active || self.mode !== 'mpv') return;
          Api.invoke('mpv_status').then(function (st) {
            if (!st || !st.active) {
              clearInterval(self.mpvPollTimer);
              self.mpvPollTimer = null;
              if (self.active && self.mode === 'mpv') self.close();
              return;
            }
            self.currentSec = st.positionSec || 0;
            self.durationSec = st.durationSec || 0;
            self.paused = !!st.paused;
            self.onTimeTick();
          }).catch(function () {});
        }, 1000);
      }).catch(function (err) {
        if (root.MonCloudiApp) root.MonCloudiApp.toast('mpv indisponible (' + err + ') — bascule lecteur intégré');
        self.startHtml5(src, resumeSec);
      });
    },

    stopHtml5: function () {
      var v = document.getElementById('html5-player');
      if (v) {
        try { v.pause(); v.removeAttribute('src'); v.load(); } catch (e) {}
        v.classList.add('hidden');
      }
    },

    startHtml5: function (src, resumeSec) {
      var self = this;
      var Api = root.MonCloudiApi;
      Api.invoke('mpv_stop').catch(function () {});
      if (this.mpvPollTimer) { clearInterval(this.mpvPollTimer); this.mpvPollTimer = null; }
      this.mode = 'html5';
      var v = document.getElementById('html5-player');
      v.classList.remove('hidden');
      v.style.objectFit = DISPLAY_MODES[this.displayModeIdx].css;
      v.volume = this.volume / 100;
      v.muted = this.muted;
      v.src = src.url;
      v.playbackRate = this.session.isLive ? 1.0 : this.speed;

      v.onloadedmetadata = function () {
        if (!self.active || self.mode !== 'html5') return;
        self.durationSec = isFinite(v.duration) ? v.duration : 0;
        if (resumeSec > 5 && !self.session.isLive) {
          try { v.currentTime = resumeSec; } catch (e) {}
        }
        self.loadSubtitleList();
        self.renderOsd();
      };
      v.onplaying = function () { self.buffering = false; self.paused = false; self.showOsd(); self.renderOsd(); };
      v.onwaiting = function () { self.buffering = true; self.renderOsd(); };
      v.onpause = function () {
        self.paused = true;
        self.showOsd(true);
        self.renderOsd();
        Api.Store.saveLibrary(true);
      };
      v.ontimeupdate = function () {
        self.currentSec = v.currentTime || 0;
        self.onTimeTick();
      };
      v.onended = function () {
        if (self.session && self.session.onNextEpisode && Api.Store.settings.autoPlayNextEpisode && self.durationSec >= 30) {
          self.session.onNextEpisode();
        } else {
          self.close();
        }
      };
      v.onerror = function () {
        var mpvAvail = !!(Api.Store.systemStats && Api.Store.systemStats.mpvAvailable);
        if (mpvAvail) {
          if (root.MonCloudiApp) root.MonCloudiApp.toast('Codec non supporté par HTML5 — ouverture dans mpv…');
          self.startMpv(src, resumeSec);
        } else {
          self.tryFallback();
        }
      };
      var p = v.play();
      if (p && p.catch) p.catch(function () {});
    },

    loadSubtitleList: function () {
      var subs = (this.session && this.session.subtitles) || [];
      this.subtitleTracks = subs.map(function (s, i) {
        return { index: i, label: (s.lang || 'Sous-titre') + ' (Externe)', url: s.url };
      });
    },

    tryFallback: function () {
      if (!this.active || !this.session) return;
      var next = this.sourceIndex + 1;
      var sources = this.session.sources || [];
      while (next < sources.length && !sources[next].url) next++;
      if (next < sources.length) {
        if (root.MonCloudiApp) root.MonCloudiApp.toast('Source indisponible — essai de la suivante…');
        this.startSource(next, false);
      } else {
        this.buffering = false;
        this.panel = 'sources';
        this.showOsd(true);
        this.renderOsd();
      }
    },

    togglePlayPause: function () {
      if (!this.active) return;
      if (this.mode === 'mpv') {
        root.MonCloudiApi.invoke('mpv_command', { args: ['cycle', 'pause'] }).catch(function () {});
        this.paused = !this.paused;
        this.showOsd();
        this.renderOsd();
        return;
      }
      var v = document.getElementById('html5-player');
      if (v.paused) v.play(); else v.pause();
      this.showOsd();
    },

    seekTo: function (targetSec) {
      if (!this.active || !this.session || this.session.isLive) return;
      var maxD = this.durationSec > 0 ? this.durationSec : 99999;
      var target = Math.max(0, Math.min(maxD, targetSec));
      this.currentSec = target;
      if (this.mode === 'mpv') {
        root.MonCloudiApi.invoke('mpv_command', { args: ['seek', target, 'absolute'] }).catch(function () {});
      } else {
        try { document.getElementById('html5-player').currentTime = target; } catch (e) {}
      }
      this.showOsd();
      this.updateProgressDom();
    },

    seekBy: function (deltaSec) {
      this.seekTo(this.currentSec + deltaSec);
    },

    setVolume: function (vol) {
      this.volume = Math.max(0, Math.min(100, Math.round(vol)));
      this.muted = this.volume === 0;
      if (this.mode === 'mpv') {
        root.MonCloudiApi.invoke('mpv_command', { args: ['set_property', 'volume', this.volume] }).catch(function () {});
      } else {
        var v = document.getElementById('html5-player');
        if (v) { v.volume = this.volume / 100; v.muted = this.muted; }
      }
      this.showOsd();
      this.renderOsd();
    },

    toggleMute: function () {
      this.muted = !this.muted;
      if (this.mode === 'mpv') {
        root.MonCloudiApi.invoke('mpv_command', { args: ['cycle', 'mute'] }).catch(function () {});
      } else {
        var v = document.getElementById('html5-player');
        if (v) v.muted = this.muted;
      }
      this.showOsd();
      this.renderOsd();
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
      this.panel = null;
      this.renderOsd();
    },

    toggleFullscreen: async function () {
      var next = !this.fullscreen;
      this.fullscreen = next;
      var win = root.MonCloudiApi.currentWindow();
      if (win && win.setFullscreen) {
        try { await win.setFullscreen(next); } catch (e) {}
      } else {
        try {
          if (next && document.documentElement.requestFullscreen) await document.documentElement.requestFullscreen();
          else if (!next && document.fullscreenElement) await document.exitFullscreen();
        } catch (e2) {}
      }
      if (next && !this.paused && !this.panel) {
        // Netflix / myCANAL behavior: immediately hide bars & cursor on entering fullscreen while playing
        this.hideOsd();
      } else {
        this.showOsd();
      }
      this.renderOsd();
    },

    cycleDisplayMode: function () {
      this.displayModeIdx = (this.displayModeIdx + 1) % DISPLAY_MODES.length;
      var mode = DISPLAY_MODES[this.displayModeIdx];
      var v = document.getElementById('html5-player');
      if (v) v.style.objectFit = mode.css;
      if (root.MonCloudiApp) root.MonCloudiApp.toast('Format : ' + mode.label);
      this.renderOsd();
    },

    selectSubtitle: function (idx) {
      this.externalSubCues = [];
      this.selectedSubtitle = idx;
      if (idx >= 0 && this.subtitleTracks[idx]) {
        var url = this.subtitleTracks[idx].url;
        fetch(url).then(function (r) { return r.text(); }).then(function (txt) {
          Player.externalSubCues = parseSrtOrVtt(txt);
        }).catch(function () {});
      }
      this.panel = null;
      this.renderOsd();
    },

    // Exact Netflix / myCANAL 5-second auto-hide for top bar, bottom bar, and mouse cursor!
    showOsd: function (keepOpen) {
      this.osdVisible = true;
      var osd = document.getElementById('player-osd-chrome');
      var overlay = document.getElementById('player-overlay');
      if (osd) osd.classList.remove('osd-hidden');
      if (overlay) overlay.classList.remove('cursor-hidden');
      if (this.osdTimer) clearTimeout(this.osdTimer);
      var self = this;
      if (!keepOpen && !this.panel && !this.paused && this.mode === 'html5') {
        this.osdTimer = setTimeout(function () {
          if (!self.panel && !self.paused && !self.draggingTimeline && self.mode === 'html5') {
            self.hideOsd();
          }
        }, 5000);
      }
    },

    hideOsd: function () {
      this.osdVisible = false;
      var osd = document.getElementById('player-osd-chrome');
      var overlay = document.getElementById('player-overlay');
      if (osd) osd.classList.add('osd-hidden');
      if (overlay) overlay.classList.add('cursor-hidden');
    },

    onTimeTick: function () {
      if (!this.active || !this.session) return;
      var Store = root.MonCloudiApi.Store;
      if (!this.session.isLive && this.session.item && Math.abs(this.currentSec - this.lastSavedSec) >= 10) {
        var delta = Math.max(0, Math.min(15, this.currentSec - this.lastSavedSec));
        this.lastSavedSec = this.currentSec;
        Store.recordProgress(this.session.item, this.session.episodeData, this.session.subtitle, this.currentSec, this.durationSec, delta);
      }
      this.updateProgressDom();
      var subBox = document.getElementById('player-sub-box');
      if (subBox) {
        var text = '';
        for (var i = 0; i < this.externalSubCues.length; i++) {
          var c = this.externalSubCues[i];
          if (this.currentSec >= c.start && this.currentSec <= c.end) { text = c.text; break; }
        }
        subBox.textContent = text;
        subBox.style.display = text ? 'inline-block' : 'none';
      }
    },

    updateProgressDom: function () {
      var pct = this.durationSec > 0 ? Math.max(0, Math.min(100, (this.currentSec / this.durationSec) * 100)) : 0;
      var fill = document.getElementById('osd-progress-fill');
      var thumb = document.getElementById('osd-progress-thumb');
      var timeEl = document.getElementById('osd-time-label');
      if (fill) fill.style.width = pct + '%';
      if (thumb) thumb.style.left = pct + '%';
      if (timeEl && this.session && !this.session.isLive) {
        timeEl.textContent = formatTime(this.currentSec) + ' / ' + formatTime(this.durationSec);
      }
    },

    renderOsd: function () {
      var chromeRoot = document.getElementById('player-chrome-root');
      if (!chromeRoot || !this.active || !this.session) return;
      var Store = root.MonCloudiApi.Store;
      var curSrc = (this.session.sources || [])[this.sourceIndex] || null;
      var mpvAvail = !!(Store.systemStats && Store.systemStats.mpvAvailable);
      var modeObj = DISPLAY_MODES[this.displayModeIdx];
      var pct = this.durationSec > 0 ? Math.max(0, Math.min(100, (this.currentSec / this.durationSec) * 100)) : 0;

      var mpvBackdrop = this.mode === 'mpv'
        ? '<div class="mpv-banner">' +
            '<h2 style="font-family:var(--font-display);font-size:32px;margin-bottom:10px;">Lecture active dans mpv (natif Rust IPC)</h2>' +
            '<p class="muted" style="max-width:560px;margin-bottom:22px;">' + esc(this.session.title) + (curSrc ? (' · ' + esc(curSrc.label || curSrc.name)) : '') + '</p>' +
            '<div class="row-gap">' +
              '<button class="btn-primary" data-player-action="toggle">' + (this.paused ? '▶ Reprendre' : '⏸ Pause') + '</button>' +
              '<button class="btn-glass" data-player-action="rw-big">-5 min</button>' +
              '<button class="btn-glass" data-player-action="ff-big">+5 min</button>' +
              '<button class="btn-tonal" data-player-action="switch-html5">Lire dans la fenêtre</button>' +
              '<button class="btn-danger" data-player-action="close">Arrêter</button>' +
            '</div>' +
          '</div>'
        : '';

      var panelHtml = '';
      if (this.panel === 'sources') {
        var items = (this.session.sources || []).map(function (src, idx) {
          return '<button class="osd-panel-item' + (idx === Player.sourceIndex ? ' active' : '') + '" data-player-action="pick-source" data-idx="' + idx + '">' +
            '<span>' + esc(src.label || src.name) + '</span>' +
            (idx === Player.sourceIndex ? '<span class="tag-pill tag-ok">Actif</span>' : '') +
          '</button>';
        }).join('');
        panelHtml = '<div class="osd-side-panel"><h3>Sources (' + (this.session.sources || []).length + ')</h3><div class="osd-panel-list">' + items + '</div></div>';
      } else if (this.panel === 'subtitles') {
        var subItems = '<button class="osd-panel-item' + (this.selectedSubtitle === -1 ? ' active' : '') + '" data-player-action="pick-sub" data-idx="-1">Désactivés</button>' +
          this.subtitleTracks.map(function (t, i) {
            return '<button class="osd-panel-item' + (i === Player.selectedSubtitle ? ' active' : '') + '" data-player-action="pick-sub" data-idx="' + i + '">' + esc(t.label) + '</button>';
          }).join('');
        panelHtml = '<div class="osd-side-panel"><h3>Sous-titres</h3><div class="osd-panel-list">' + subItems + '</div></div>';
      } else if (this.panel === 'speed') {
        var spItems = SPEEDS.map(function (sp) {
          return '<button class="osd-panel-item' + (sp === Player.speed ? ' active' : '') + '" data-player-action="pick-speed" data-val="' + sp + '">' + sp + '×</button>';
        }).join('');
        panelHtml = '<div class="osd-side-panel"><h3>Vitesse</h3><div class="osd-panel-list">' + spItems + '</div></div>';
      }

      chromeRoot.innerHTML =
        mpvBackdrop +
        (this.buffering && this.mode === 'html5' ? '<div class="player-spinner"><div class="spinner"></div></div>' : '') +
        '<div class="player-sub-wrap"><span id="player-sub-box" class="player-sub-box" style="display:none;font-size:' + Math.round((Store.settings.subtitleSize || 55) * 0.65) + 'px;color:' + (Store.settings.subtitleColor || '#fff') + ';background:rgba(0,0,0,' + ((Store.settings.subtitleBackground || 35) / 100) + ');"></span></div>' +
        '<div id="player-osd-chrome" class="player-osd-chrome' + (this.osdVisible || this.mode === 'mpv' ? '' : ' osd-hidden') + '">' +
          '<div class="osd-top">' +
            '<button class="icon-circle-btn" data-player-action="close" title="Retour (Échap)">←</button>' +
            '<div class="osd-title-block">' +
              '<div class="osd-title">' + esc(this.session.title) + '</div>' +
              '<div class="osd-sub">' + esc(this.session.subtitle || (curSrc ? curSrc.label : '')) + '</div>' +
            '</div>' +
            (this.session.isLive ? '<span class="live-dot-badge">● EN DIRECT</span>' : '') +
            '<div class="row-gap">' +
              '<button class="btn-glass btn-sm" data-player-action="panel-sources">Sources (' + (this.session.sources || []).length + ')</button>' +
              '<button class="btn-glass btn-sm" data-player-action="panel-subtitles">Sous-titres</button>' +
              (mpvAvail && this.mode === 'html5' ? '<button class="btn-glass btn-sm" data-player-action="switch-mpv">🎬 mpv</button>' : '') +
              '<button class="btn-glass btn-sm" data-player-action="fullscreen">' + (this.fullscreen ? '⛶ Quitter' : '⛶ Plein écran') + '</button>' +
            '</div>' +
          '</div>' +
          '<div class="osd-bottom">' +
            (!this.session.isLive
              ? '<div class="osd-progress-row">' +
                  '<div id="osd-timeline-wrap" class="osd-timeline-wrap" title="Cliquer ou glisser (Shift+←/→ ±1m, Ctrl+←/→ ±5m)">' +
                    '<div class="osd-progress-track">' +
                      '<div id="osd-progress-fill" class="osd-progress-fill" style="width:' + pct + '%;"></div>' +
                      '<div id="osd-progress-thumb" class="osd-progress-thumb" style="left:' + pct + '%;"></div>' +
                    '</div>' +
                  '</div>' +
                  '<span id="osd-time-label" class="osd-time">' + formatTime(this.currentSec) + ' / ' + formatTime(this.durationSec) + '</span>' +
                '</div>'
              : '') +
            '<div class="osd-controls">' +
              '<button class="btn-primary btn-sm" data-player-action="toggle">' + (this.paused ? '▶ Reprendre' : '⏸ Pause') + '</button>' +
              (!this.session.isLive
                ? '<button class="btn-glass btn-sm" data-player-action="rw-big">-5 min</button>' +
                  '<button class="btn-glass btn-sm" data-player-action="rw">-10 s</button>' +
                  '<button class="btn-glass btn-sm" data-player-action="ff">+10 s</button>' +
                  '<button class="btn-glass btn-sm" data-player-action="ff-big">+5 min</button>' +
                  '<button class="btn-glass btn-sm" data-player-action="panel-speed">' + this.speed + '×</button>'
                : '') +
              '<button class="btn-glass btn-sm" data-player-action="resize">' + modeObj.label + '</button>' +
              '<div class="osd-volume-wrap">' +
                '<button class="btn-glass btn-sm" data-player-action="mute">' + (this.muted ? '🔇' : '🔊') + '</button>' +
                '<input id="osd-vol-slider" class="osd-volume-slider" type="range" min="0" max="100" value="' + (this.muted ? 0 : this.volume) + '" />' +
              '</div>' +
            '</div>' +
          '</div>' +
        '</div>' +
        panelHtml;

      var btns = chromeRoot.querySelectorAll('[data-player-action]');
      for (var i = 0; i < btns.length; i++) {
        btns[i].onclick = function () {
          Player.handleAction(this.getAttribute('data-player-action'), this.getAttribute('data-idx'), this.getAttribute('data-val'));
        };
      }
      var volSlider = chromeRoot.querySelector('#osd-vol-slider');
      if (volSlider) {
        volSlider.oninput = function () { Player.setVolume(parseInt(this.value, 10)); };
      }
      var tl = chromeRoot.querySelector('#osd-timeline-wrap');
      if (tl) {
        var seekAtEvent = function (ev) {
          var rect = tl.getBoundingClientRect();
          if (rect.width <= 0 || Player.durationSec <= 0) return;
          var frac = Math.max(0, Math.min(1, (ev.clientX - rect.left) / rect.width));
          Player.seekTo(frac * Player.durationSec);
        };
        tl.onmousedown = function (ev) {
          Player.draggingTimeline = true;
          seekAtEvent(ev);
          var onMove = function (e2) { if (Player.draggingTimeline) seekAtEvent(e2); };
          var onUp = function () {
            Player.draggingTimeline = false;
            window.removeEventListener('mousemove', onMove);
            window.removeEventListener('mouseup', onUp);
          };
          window.addEventListener('mousemove', onMove);
          window.addEventListener('mouseup', onUp);
        };
      }
    },

    handleAction: function (act, idxStr, valStr) {
      this.showOsd();
      if (act === 'close') this.close();
      else if (act === 'toggle') this.togglePlayPause();
      else if (act === 'rw-big') this.seekBy(-300);
      else if (act === 'rw') this.seekBy(-10);
      else if (act === 'ff') this.seekBy(10);
      else if (act === 'ff-big') this.seekBy(300);
      else if (act === 'mute') this.toggleMute();
      else if (act === 'resize') this.cycleDisplayMode();
      else if (act === 'fullscreen') this.toggleFullscreen();
      else if (act === 'switch-mpv') this.startSource(this.sourceIndex, true);
      else if (act === 'switch-html5') {
        var src = (this.session.sources || [])[this.sourceIndex];
        if (src) this.startHtml5(src, this.currentSec);
      } else if (act === 'panel-sources') { this.panel = this.panel === 'sources' ? null : 'sources'; this.renderOsd(); }
      else if (act === 'panel-subtitles') { this.panel = this.panel === 'subtitles' ? null : 'subtitles'; this.renderOsd(); }
      else if (act === 'panel-speed') { this.panel = this.panel === 'speed' ? null : 'speed'; this.renderOsd(); }
      else if (act === 'pick-source') { this.panel = null; this.startSource(parseInt(idxStr, 10) || 0, false); }
      else if (act === 'pick-sub') this.selectSubtitle(parseInt(idxStr, 10));
      else if (act === 'pick-speed') this.setSpeed(parseFloat(valStr) || 1.0);
    },

    close: function (silent) {
      if (this.osdTimer) clearTimeout(this.osdTimer);
      if (this.mpvPollTimer) { clearInterval(this.mpvPollTimer); this.mpvPollTimer = null; }
      if (this.active && this.session && !this.session.isLive && this.session.item && this.currentSec > 3) {
        root.MonCloudiApi.Store.recordProgress(this.session.item, this.session.episodeData, this.session.subtitle, this.currentSec, this.durationSec, 0);
      }
      root.MonCloudiApi.Store.saveLibrary(true);
      root.MonCloudiApi.invoke('mpv_stop').catch(function () {});
      this.stopHtml5();
      if (this.fullscreen) {
        this.fullscreen = false;
        var win = root.MonCloudiApi.currentWindow();
        if (win && win.setFullscreen) win.setFullscreen(false).catch(function () {});
      }
      var overlay = document.getElementById('player-overlay');
      if (overlay) { overlay.classList.add('hidden'); overlay.classList.remove('cursor-hidden'); }
      var cr = document.getElementById('player-chrome-root');
      if (cr) cr.innerHTML = '';
      var appEl = document.getElementById('app');
      if (appEl) appEl.classList.remove('hidden');
      this.active = false;
      this.session = null;
      this.panel = null;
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
