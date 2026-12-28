/* Native Samsung AVPlay + HTML5 fallback video player with full PC-parity OSD */
(function (root) {
  'use strict';

  var DISPLAY_MODES = [
    { id: 'fit', label: 'Ajuster', avplay: 'PLAYER_DISPLAY_MODE_LETTER_BOX', css: 'contain' },
    { id: 'fill', label: 'Remplir', avplay: 'PLAYER_DISPLAY_MODE_FULL_SCREEN', css: 'cover' },
    { id: 'auto', label: 'Auto', avplay: 'PLAYER_DISPLAY_MODE_AUTO_ASPECT_RATIO', css: 'fill' }
  ];
  var SPEEDS = [0.5, 0.75, 1.0, 1.25, 1.5, 2.0];

  function hasSamsungAvPlay() {
    try {
      return typeof window !== 'undefined' && window.webapis && window.webapis.avplay;
    } catch (e) {
      return false;
    }
  }

  function formatTime(sec) {
    var s = Math.max(0, Math.floor(sec || 0));
    var h = Math.floor(s / 3600);
    var m = Math.floor((s % 3600) / 60);
    var r = s % 60;
    var pad = function (n) { return n < 10 ? '0' + n : String(n); };
    return h > 0 ? (h + ':' + pad(m) + ':' + pad(r)) : (m + ':' + pad(r));
  }

  function escapeHtml(s) {
    return String(s || '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
  }

  var Player = {
    active: false,
    session: null,
    sourceIndex: 0,
    usingAvPlay: false,
    paused: false,
    buffering: false,
    currentSec: 0,
    durationSec: 0,
    speed: 1.0,
    displayModeIdx: 0,
    osdVisible: true,
    osdTimer: null,
    progressTimer: null,
    lastSavedSec: 0,
    panel: null, // null | 'sources' | 'audio' | 'subtitles' | 'speed' | 'channels'
    audioTracks: [],
    subtitleTracks: [],
    selectedAudio: -1,
    selectedSubtitle: -1,
    externalSubCues: [],
    nextCountdown: null,
    nextCountdownTimer: null,
    nextCountdownDismissed: false,
    nightMode: false,
    showStats: false,
    activeSkipKey: null,

    open: function (session) {
      var Store = root.MonCloudiCore.Store;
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
      this.audioTracks = [];
      this.subtitleTracks = [];
      this.externalSubCues = [];
      this.lastSavedSec = 0;
      this.nextCountdownDismissed = false;
      this.nightMode = !!Store.settings.nightAudioMode;
      this.showStats = !!Store.settings.statsForNerds;
      this.activeSkipKey = null;
      this.usingAvPlay = hasSamsungAvPlay();

      document.getElementById('app').classList.add('hidden');
      document.getElementById('player-overlay').classList.remove('hidden');

      this.showOsd();
      this.startSource(this.sourceIndex);
      this.renderOsd();
    },

    startSource: function (idx) {
      var sources = (this.session && this.session.sources) ? this.session.sources : [];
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
      this.renderOsd();

      var Store = root.MonCloudiCore.Store;
      var resumeSec = 0;
      if (Store.settings.resumePlayback && !this.session.isLive && this.session.item) {
        var prev = Store.getProgress(this.session.item.apiName, this.session.episodeData || this.session.item.url);
        if (prev && prev.positionSec > 10 && prev.fraction < 0.92) resumeSec = prev.positionSec;
      }

      if (this.usingAvPlay) {
        this.startAvPlay(src, resumeSec);
      } else {
        this.startHtml5(src, resumeSec);
      }
    },

    startAvPlay: function (src, resumeSec) {
      var self = this;
      var av = window.webapis.avplay;
      var obj = document.getElementById('av-player');
      obj.classList.remove('hidden');
      try { av.close(); } catch (e) {}
      try {
        av.open(src.url);
        av.setDisplayRect(0, 0, 1920, 1080);
        av.setDisplayMethod(DISPLAY_MODES[self.displayModeIdx].avplay);

        // Pass custom HTTP headers / User-Agent cleanly on Tizen AVPlay
        var headers = src.headers || {};
        if (headers['User-Agent']) {
          try { av.setStreamingProperty('USER_AGENT', headers['User-Agent']); } catch (e) {}
        }
        var headerLines = [];
        Object.keys(headers).forEach(function (k) {
          if (k.toLowerCase() !== 'user-agent') headerLines.push(k + ': ' + headers[k]);
        });
        if (headerLines.length) {
          try { av.setStreamingProperty('CUSTOM_HEADER', headerLines.join('\r\n')); } catch (e) {}
        }

        av.setListener({
          onbufferingstart: function () { self.buffering = true; self.renderOsd(); },
          onbufferingcomplete: function () { self.buffering = false; self.renderOsd(); },
          oncurrentplaytime: function (ms) {
            self.currentSec = ms / 1000;
            self.onTimeTick();
          },
          onstreamcompleted: function () { self.onStreamEnded(); },
          onerror: function () { self.tryFallback(); }
        });

        av.prepareAsync(function () {
          if (!self.active || !self.session) return; // l'utilisateur a quitté le lecteur pendant le chargement asynchrone
          self.buffering = false;
          try { self.durationSec = (av.getDuration() || 0) / 1000; } catch (e) {}
          self.readAvPlayTracks();
          if (resumeSec > 5 && !self.session.isLive) {
            try { av.seekTo(Math.floor(resumeSec * 1000)); } catch (e) {}
          }
          av.play();
          if (self.speed !== 1.0 && !self.session.isLive) {
            try { av.setSpeed(self.speed); } catch (e) {}
          }
          self.renderOsd();
        }, function () {
          self.tryFallback();
        });
      } catch (e) {
        self.tryFallback();
      }
    },

    readAvPlayTracks: function () {
      var av = window.webapis.avplay;
      this.audioTracks = [];
      this.subtitleTracks = [];
      try {
        var tracks = av.getTotalTrackInfo() || [];
        for (var i = 0; i < tracks.length; i++) {
          var t = tracks[i];
          var extra = {};
          try { extra = JSON.parse(t.extra_info || '{}'); } catch (e) {}
          var label = extra.language || extra.track_lang || ('Piste ' + (t.index + 1));
          if (t.type === 'AUDIO') this.audioTracks.push({ index: t.index, label: label });
          else if (t.type === 'TEXT') this.subtitleTracks.push({ index: t.index, label: label, embedded: true });
        }
      } catch (e) {}
      this.appendExternalSubtitles();
    },

    startHtml5: function (src, resumeSec) {
      var self = this;
      var video = document.getElementById('html5-player');
      video.classList.remove('hidden');
      video.style.objectFit = DISPLAY_MODES[self.displayModeIdx].css;
      video.src = src.url;
      video.playbackRate = this.session.isLive ? 1.0 : this.speed;

      video.onloadedmetadata = function () {
        if (!self.active || !self.session) return; // session fermée pendant le chargement
        self.durationSec = isFinite(video.duration) ? video.duration : 0;
        if (resumeSec > 5 && !self.session.isLive) {
          try { video.currentTime = resumeSec; } catch (e) {}
        }
        self.appendExternalSubtitles();
        self.renderOsd();
      };
      video.onplaying = function () { self.buffering = false; self.paused = false; self.renderOsd(); };
      video.onwaiting = function () { self.buffering = true; self.renderOsd(); };
      video.onpause = function () {
        self.paused = true;
        self.renderOsd();
        // Persister immédiatement la progression en attente (sauvegarde throttlée pendant la lecture)
        if (root.MonCloudiCore && root.MonCloudiCore.Store.flushLibrary) root.MonCloudiCore.Store.flushLibrary();
      };
      video.ontimeupdate = function () {
        self.currentSec = video.currentTime || 0;
        self.onTimeTick();
      };
      video.onended = function () { self.onStreamEnded(); };
      video.onerror = function () { self.tryFallback(); };
      var playPromise = video.play();
      if (playPromise && playPromise.catch) playPromise.catch(function () {});
    },

    appendExternalSubtitles: function () {
      var subs = (this.session && this.session.subtitles) ? this.session.subtitles : [];
      for (var i = 0; i < subs.length; i++) {
        this.subtitleTracks.push({
          index: 'ext_' + i,
          label: (subs[i].lang || 'Sous-titre') + ' (Externe)',
          url: subs[i].url,
          embedded: false
        });
      }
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
        if (root.MonCloudiApp) root.MonCloudiApp.toast('Impossible de lire ce flux (essayez une autre source).');
        this.buffering = false;
        this.panel = 'sources';
        this.showOsd(true);
        this.renderOsd();
      }
    },

    togglePlayPause: function () {
      if (!this.active) return;
      if (this.usingAvPlay) {
        var av = window.webapis.avplay;
        try {
          if (this.paused) { av.play(); this.paused = false; }
          else {
            av.pause(); this.paused = true;
            if (root.MonCloudiCore && root.MonCloudiCore.Store.flushLibrary) root.MonCloudiCore.Store.flushLibrary();
          }
        } catch (e) {}
      } else {
        var video = document.getElementById('html5-player');
        if (video.paused) video.play(); else video.pause();
      }
      this.showOsd();
      this.renderOsd();
    },

    seekBy: function (deltaSec) {
      if (!this.active || this.session.isLive) return;
      var target = Math.max(0, Math.min(this.durationSec || 99999, this.currentSec + deltaSec));
      if (this.usingAvPlay) {
        try { window.webapis.avplay.seekTo(Math.floor(target * 1000)); } catch (e) {}
      } else {
        try { document.getElementById('html5-player').currentTime = target; } catch (e) {}
      }
      this.currentSec = target;
      this.nextCountdownDismissed = false; // un seek ré-arme le compte à rebours de fin d'épisode
      this.showOsd();
      this.renderOsd();
    },

    setSpeed: function (sp) {
      this.speed = sp;
      if (this.usingAvPlay) {
        try { window.webapis.avplay.setSpeed(sp); } catch (e) {}
      } else {
        document.getElementById('html5-player').playbackRate = sp;
      }
      root.MonCloudiCore.Store.updateSettings({ playbackSpeed: sp });
      this.panel = null;
      this.renderOsd();
    },

    cycleDisplayMode: function () {
      this.displayModeIdx = (this.displayModeIdx + 1) % DISPLAY_MODES.length;
      var mode = DISPLAY_MODES[this.displayModeIdx];
      if (this.usingAvPlay) {
        try { window.webapis.avplay.setDisplayMethod(mode.avplay); } catch (e) {}
      } else {
        document.getElementById('html5-player').style.objectFit = mode.css;
      }
      if (root.MonCloudiApp) root.MonCloudiApp.toast('Format : ' + mode.label);
      this.renderOsd();
    },

    selectAudio: function (trackIdx) {
      this.selectedAudio = trackIdx;
      if (this.usingAvPlay) {
        try { window.webapis.avplay.setSelectTrack('AUDIO', trackIdx); } catch (e) {}
      }
      this.panel = null;
      this.renderOsd();
    },

    selectSubtitle: function (track) {
      this.externalSubCues = [];
      if (!track) {
        this.selectedSubtitle = -1;
        if (this.usingAvPlay) {
          try { window.webapis.avplay.setSilentSubtitle(true); } catch (e) {}
        }
        this.panel = null;
        this.renderOsd();
        return;
      }
      this.selectedSubtitle = track.index;
      if (track.embedded && this.usingAvPlay) {
        try {
          window.webapis.avplay.setSilentSubtitle(false);
          window.webapis.avplay.setSelectTrack('TEXT', track.index);
        } catch (e) {}
      } else if (track.url) {
        this.loadExternalSubtitles(track.url);
      }
      this.panel = null;
      this.renderOsd();
    },

    loadExternalSubtitles: function (url) {
      var self = this;
      fetch(url).then(function (r) { return r.text(); }).then(function (txt) {
        self.externalSubCues = parseSrtOrVtt(txt);
      }).catch(function () {});
    },

    zapChannel: function (delta) {
      if (!this.active || !this.session || !this.session.isLive || !this.session.channels || !this.session.channels.length) return;
      var chs = this.session.channels;
      var nextIdx = (this.session.channelIndex + delta + chs.length) % chs.length;
      var ch = chs[nextIdx];
      this.session.channelIndex = nextIdx;
      this.session.title = ch.name;
      this.session.subtitle = ch.group || 'Direct';
      var srcs = [{ name: ch.name, url: ch.url }];
      if (ch.fallbackUrl) srcs.push({ name: ch.name + ' (TS)', url: ch.fallbackUrl });
      this.session.sources = srcs;
      this.showOsd();
      this.startSource(0);
    },

    onTimeTick: function () {
      if (!this.active || !this.session) return; // callback en file d'événements après fermeture du lecteur
      var Store = root.MonCloudiCore.Store;
      // Persist progress every 10 seconds (+ report to Plex / Jellyfin)
      if (!this.session.isLive && this.session.item && Math.abs(this.currentSec - this.lastSavedSec) >= 10) {
        var delta = Math.max(0, Math.min(15, this.currentSec - this.lastSavedSec));
        this.lastSavedSec = this.currentSec;
        Store.recordProgress(this.session.item, this.session.episodeData, this.session.subtitle, this.currentSec, this.durationSec, delta);
        if (root.MonCloudiMediaServers) {
          root.MonCloudiMediaServers.reportProgress(this.session.item, this.session.episodeData, this.currentSec, this.durationSec, this.paused ? 'paused' : 'playing');
        }
      }
      // Update Skip Intro / Credits button visibility cleanly without unnecessary DOM rebuilds
      var segs = (this.session && this.session.skipSegments) || [];
      var curSeg = null;
      for (var si = 0; si < segs.length; si++) {
        if (this.currentSec >= segs[si].start && this.currentSec <= segs[si].stop - 0.5) { curSeg = segs[si]; break; }
      }
      var segKey = curSeg ? (curSeg.kind + ':' + curSeg.start) : null;
      if (segKey !== this.activeSkipKey) {
        this.activeSkipKey = segKey;
        this.renderOsd();
      }
      // Update live Stats for Nerds panel if open
      var statsEl = document.getElementById('osd-stats-box');
      if (statsEl && this.showStats) {
        var curSrc = (this.session.sources && this.session.sources[this.sourceIndex]) || {};
        statsEl.innerHTML = '<strong>Stats for Nerds</strong><br/>' +
          'Moteur : ' + (this.usingAvPlay ? 'Samsung AVPlay (HW)' : 'HTML5 Video') + '<br/>' +
          'Source : ' + escapeHtml(curSrc.addonName || curSrc.name || '—') + ' (' + (curSrc.quality ? curSrc.quality + 'p' : 'Auto') + ')<br/>' +
          'Position : ' + formatTime(this.currentSec) + ' / ' + formatTime(this.durationSec) + ' · Vitesse ' + this.speed + '×<br/>' +
          'Audio : ' + (this.nightMode ? 'Mode Nuit ON' : 'Standard');
      }
      // Update progress bar smoothly without rebuilding DOM
      var fill = document.getElementById('osd-progress-fill');
      var timeEl = document.getElementById('osd-time-label');
      if (fill && this.durationSec > 0) {
        fill.style.width = Math.min(100, (this.currentSec / this.durationSec) * 100) + '%';
      }
      if (timeEl && !this.session.isLive) {
        timeEl.textContent = formatTime(this.currentSec) + ' / ' + formatTime(this.durationSec);
      }
      // Render external subtitle cue if active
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
      // Next episode countdown 12s before end
      if (!this.session.isLive && this.session.onNextEpisode && Store.settings.autoPlayNextEpisode && this.durationSec > 60) {
        var rem = this.durationSec - this.currentSec;
        if (rem <= 12 && rem > 0 && this.nextCountdown === null && !this.nextCountdownDismissed) {
          this.startNextCountdown();
        }
      }
    },

    startNextCountdown: function () {
      var self = this;
      this.nextCountdown = 10;
      this.renderOsd();
      this.nextCountdownTimer = setInterval(function () {
        self.nextCountdown--;
        if (self.nextCountdown <= 0) {
          clearInterval(self.nextCountdownTimer);
          self.nextCountdownTimer = null;
          self.nextCountdown = null;
          if (self.session && self.session.onNextEpisode) self.session.onNextEpisode();
        } else {
          var el = document.getElementById('next-ep-count');
          if (el) el.textContent = String(self.nextCountdown);
        }
      }, 1000);
    },

    onStreamEnded: function () {
      if (this.session && this.session.onNextEpisode && root.MonCloudiCore.Store.settings.autoPlayNextEpisode && this.durationSec >= 30) {
        this.session.onNextEpisode();
      } else {
        this.close();
      }
    },

    showOsd: function (keepOpen) {
      this.osdVisible = true;
      var osd = document.getElementById('player-osd-chrome');
      if (osd) osd.classList.remove('osd-hidden');
      if (this.osdTimer) clearTimeout(this.osdTimer);
      var self = this;
      if (!keepOpen && !this.panel && !this.paused) {
        this.osdTimer = setTimeout(function () {
          if (!self.panel && !self.paused) {
            self.osdVisible = false;
            var el = document.getElementById('player-osd-chrome');
            if (el) el.classList.add('osd-hidden');
          }
        }, 5000);
      }
    },

    renderOsd: function () {
      var overlay = document.getElementById('player-overlay');
      if (!overlay || !this.active || !this.session) return;
      // Mémoriser le focus (signature stable) pour le restaurer après reconstruction de l'OSD
      var prevFocus = document.activeElement;
      var osdFocusSig = (prevFocus && prevFocus !== document.body && overlay.contains(prevFocus) && root.MonCloudiRemote)
        ? root.MonCloudiRemote.signature(prevFocus) : null;
      var Store = root.MonCloudiCore.Store;
      var s = Store.settings;
      var curSrc = (this.session.sources && this.session.sources[this.sourceIndex]) ? this.session.sources[this.sourceIndex] : null;
      var mode = DISPLAY_MODES[this.displayModeIdx];
      var subBgAlpha = Math.max(0, Math.min(100, s.subtitleBackground || 0)) / 100;
      var subStyle = 'font-size:' + Math.round((s.subtitleSize || 55) * 0.65) + 'px;color:' + (s.subtitleColor || '#fff') +
        ';background:rgba(0,0,0,' + subBgAlpha + ');font-weight:' + (s.subtitleBold ? '700' : '500') + ';';

      var panelHtml = '';
      if (this.panel === 'sources') {
        var srcItems = (this.session.sources || []).map(function (src, idx) {
          var activeCls = idx === Player.sourceIndex ? ' active' : '';
          var dis = src.isTorrentOnly ? ' (Torrent P2P — nécessite Debrid sur Tizen)' : '';
          return '<button class="focusable osd-panel-item' + activeCls + '" data-player-action="pick-source" data-idx="' + idx + '">' +
            '<span>' + escapeHtml(src.label || src.name) + escapeHtml(dis) + '</span>' +
            (idx === Player.sourceIndex ? '<span class="pill-ok">Actif</span>' : '') +
            '</button>';
        }).join('');
        panelHtml = '<div class="osd-side-panel"><h3>Sources (' + (this.session.sources || []).length + ')</h3><div class="osd-panel-list">' + srcItems + '</div></div>';
      } else if (this.panel === 'audio') {
        var audItems = this.audioTracks.length
          ? this.audioTracks.map(function (t) {
              return '<button class="focusable osd-panel-item' + (t.index === Player.selectedAudio ? ' active' : '') + '" data-player-action="pick-audio" data-idx="' + t.index + '">' + escapeHtml(t.label) + '</button>';
            }).join('')
          : '<div class="muted" style="padding:12px;">Piste audio par défaut uniquement</div>';
        panelHtml = '<div class="osd-side-panel"><h3>Audio</h3><div class="osd-panel-list">' + audItems + '</div></div>';
      } else if (this.panel === 'subtitles') {
        var subItems = '<button class="focusable osd-panel-item' + (this.selectedSubtitle === -1 ? ' active' : '') + '" data-player-action="pick-sub" data-idx="-1">Désactivés</button>' +
          this.subtitleTracks.map(function (t, i) {
            return '<button class="focusable osd-panel-item' + (t.index === Player.selectedSubtitle ? ' active' : '') + '" data-player-action="pick-sub" data-idx="' + i + '">' + escapeHtml(t.label) + '</button>';
          }).join('');
        panelHtml = '<div class="osd-side-panel"><h3>Sous-titres</h3><div class="osd-panel-list">' + subItems + '</div></div>';
      } else if (this.panel === 'speed') {
        var spItems = SPEEDS.map(function (sp) {
          return '<button class="focusable osd-panel-item' + (sp === Player.speed ? ' active' : '') + '" data-player-action="pick-speed" data-val="' + sp + '">' + sp + '×</button>';
        }).join('');
        panelHtml = '<div class="osd-side-panel"><h3>Vitesse de lecture</h3><div class="osd-panel-list">' + spItems + '</div></div>';
      } else if (this.panel === 'channels' && this.session.channels) {
        var chItems = this.session.channels.slice(0, 120).map(function (ch, idx) {
          return '<button class="focusable osd-panel-item' + (idx === Player.session.channelIndex ? ' active' : '') + '" data-player-action="pick-channel" data-idx="' + idx + '">' + escapeHtml(ch.name) + '</button>';
        }).join('');
        panelHtml = '<div class="osd-side-panel"><h3>Chaînes TV</h3><div class="osd-panel-list">' + chItems + '</div></div>';
      }

      var nextHtml = (this.nextCountdown !== null)
        ? '<div class="next-ep-card"><div class="next-ep-label">Épisode suivant dans <strong id="next-ep-count">' + this.nextCountdown + '</strong> s</div>' +
          '<div class="row-gap">' +
          '<button class="focusable btn-primary" data-player-action="play-next">Lire maintenant</button>' +
          '<button class="focusable btn-glass" data-player-action="cancel-next">Annuler</button>' +
          '</div></div>'
        : '';

      var skipBtnHtml = '';
      if (this.activeSkipKey && !this.panel) {
        var activeSeg = (this.session.skipSegments || []).filter(function (sg) { return (sg.kind + ':' + sg.start) === Player.activeSkipKey; })[0];
        if (activeSeg) {
          var skipLbl = activeSeg.kind === 'ed' ? 'Passer le générique' : (activeSeg.kind === 'recap' ? 'Passer le récap' : 'Passer l’intro');
          skipBtnHtml = '<div style="position:absolute;right:48px;bottom:148px;z-index:20;">' +
            '<button class="focusable hero-btn-white" data-player-action="skip-seg" data-val="' + activeSeg.stop + '">' + escapeHtml(skipLbl) + ' ⏭</button></div>';
        }
      }
      var statsHtml = this.showStats
        ? '<div id="osd-stats-box" style="position:absolute;top:92px;right:40px;z-index:18;background:rgba(0,0,0,0.82);border:1px solid rgba(255,255,255,0.18);border-radius:10px;padding:12px 16px;font-size:13px;line-height:1.5;color:#fff;">' +
            '<strong>Stats for Nerds</strong><br/>Moteur : ' + (this.usingAvPlay ? 'Samsung AVPlay (HW)' : 'HTML5 Video') +
            '<br/>Source : ' + escapeHtml(curSrc ? (curSrc.addonName || curSrc.name) : '—') + '</div>'
        : '';

      var pct = this.durationSec > 0 ? Math.min(100, (this.currentSec / this.durationSec) * 100) : 0;
      overlay.innerHTML =
        (this.buffering ? '<div class="player-spinner"><div class="spinner"></div></div>' : '') +
        '<div class="player-sub-wrap"><span id="player-sub-box" class="player-sub-box" style="' + subStyle + 'display:none;"></span></div>' +
        statsHtml +
        skipBtnHtml +
        nextHtml +
        '<div id="player-osd-chrome" class="player-osd-chrome' + (this.osdVisible ? '' : ' osd-hidden') + '">' +
          '<div class="osd-top">' +
            '<button class="focusable icon-circle-btn" data-player-action="close" title="Retour">←</button>' +
            '<div class="osd-title-block">' +
              '<div class="osd-title">' + escapeHtml(this.session.title) + '</div>' +
              '<div class="osd-sub">' + escapeHtml(this.session.subtitle || (curSrc ? curSrc.addonName : '')) + '</div>' +
            '</div>' +
            (this.session.isLive ? '<span class="live-dot-badge">● EN DIRECT</span>' : '') +
          '</div>' +
          '<div class="osd-bottom">' +
            (!this.session.isLive
              ? '<div class="osd-progress-row"><div class="osd-progress-track"><div id="osd-progress-fill" class="osd-progress-fill" style="width:' + pct + '%;"></div></div>' +
                '<span id="osd-time-label" class="osd-time">' + formatTime(this.currentSec) + ' / ' + formatTime(this.durationSec) + '</span></div>'
              : '') +
            '<div class="osd-controls">' +
              '<button class="focusable btn-primary" data-player-action="toggle">' + (this.paused ? '▶ Reprendre' : '⏸ Pause') + '</button>' +
              (!this.session.isLive ? '<button class="focusable btn-glass" data-player-action="rw">-10 s</button><button class="focusable btn-glass" data-player-action="ff">+10 s</button>' : '') +
              (this.session.isLive ? '<button class="focusable btn-glass" data-player-action="ch-prev">CH -</button><button class="focusable btn-glass" data-player-action="ch-next">CH +</button><button class="focusable btn-glass" data-player-action="panel-channels">Chaînes</button>' : '') +
              '<button class="focusable btn-glass" data-player-action="panel-sources">Sources</button>' +
              '<button class="focusable btn-glass" data-player-action="panel-audio">Audio</button>' +
              '<button class="focusable btn-glass" data-player-action="panel-subtitles">Sous-titres</button>' +
              (!this.session.isLive ? '<button class="focusable btn-glass" data-player-action="panel-speed">' + this.speed + '×</button>' : '') +
              '<button class="focusable ' + (this.nightMode ? 'btn-primary' : 'btn-glass') + '" data-player-action="toggle-night">' + (this.nightMode ? 'Mode Nuit ON' : 'Mode Nuit') + '</button>' +
              '<button class="focusable ' + (this.showStats ? 'btn-primary' : 'btn-glass') + '" data-player-action="toggle-stats">' + (this.showStats ? 'Stats ON' : 'Stats') + '</button>' +
              '<button class="focusable btn-glass" data-player-action="resize">' + mode.label + '</button>' +
            '</div>' +
          '</div>' +
        '</div>' +
        panelHtml;

      var btns = overlay.querySelectorAll('[data-player-action]');
      for (var i = 0; i < btns.length; i++) {
        btns[i].onclick = function () {
          var act = this.getAttribute('data-player-action');
          Player.handleAction(act, this.getAttribute('data-idx'), this.getAttribute('data-val'));
        };
      }
      // Ne (re)prendre le focus que si l'OSD est visible : restaurer l'élément précédent si possible,
      // sinon ne focusser le 1er élément que si le focus a été perdu par le re-render.
      if (root.MonCloudiRemote && this.osdVisible) {
        var restoredFocus = osdFocusSig ? root.MonCloudiRemote.findBySignature(overlay, osdFocusSig) : null;
        if (restoredFocus) {
          root.MonCloudiRemote.focusElement(restoredFocus);
        } else {
          var ae = document.activeElement;
          if (!ae || ae === document.body || !overlay.contains(ae)) root.MonCloudiRemote.focusFirstIn(overlay);
        }
      }
    },

    handleAction: function (act, idxStr, valStr) {
      this.showOsd();
      if (act === 'close') this.close();
      else if (act === 'toggle') this.togglePlayPause();
      else if (act === 'rw') this.seekBy(-10);
      else if (act === 'ff') this.seekBy(10);
      else if (act === 'ch-prev') this.zapChannel(-1);
      else if (act === 'ch-next') this.zapChannel(1);
      else if (act === 'resize') this.cycleDisplayMode();
      else if (act === 'toggle-night') {
        this.nightMode = !this.nightMode;
        root.MonCloudiCore.Store.updateSettings({ nightAudioMode: this.nightMode });
        if (root.MonCloudiApp) root.MonCloudiApp.toast(this.nightMode ? 'Mode Nuit Audio activé' : 'Mode Nuit Audio désactivé');
        this.renderOsd();
      } else if (act === 'toggle-stats') {
        this.showStats = !this.showStats;
        root.MonCloudiCore.Store.updateSettings({ statsForNerds: this.showStats });
        this.renderOsd();
      } else if (act === 'skip-seg') {
        var stopAt = parseFloat(valStr) || 0;
        if (stopAt > this.currentSec) this.seekBy(stopAt - this.currentSec);
      }
      else if (act === 'panel-sources') { this.panel = this.panel === 'sources' ? null : 'sources'; this.renderOsd(); }
      else if (act === 'panel-audio') { this.panel = this.panel === 'audio' ? null : 'audio'; this.renderOsd(); }
      else if (act === 'panel-subtitles') { this.panel = this.panel === 'subtitles' ? null : 'subtitles'; this.renderOsd(); }
      else if (act === 'panel-speed') { this.panel = this.panel === 'speed' ? null : 'speed'; this.renderOsd(); }
      else if (act === 'panel-channels') { this.panel = this.panel === 'channels' ? null : 'channels'; this.renderOsd(); }
      else if (act === 'pick-source') { this.panel = null; this.startSource(parseInt(idxStr, 10) || 0); }
      else if (act === 'pick-audio') this.selectAudio(parseInt(idxStr, 10));
      else if (act === 'pick-sub') {
        var i = parseInt(idxStr, 10);
        this.selectSubtitle(i < 0 ? null : this.subtitleTracks[i]);
      } else if (act === 'pick-speed') this.setSpeed(parseFloat(valStr) || 1.0);
      else if (act === 'pick-channel') {
        this.panel = null;
        var targetIdx = parseInt(idxStr, 10) || 0;
        this.zapChannel(targetIdx - (this.session.channelIndex || 0));
      } else if (act === 'play-next') {
        if (this.nextCountdownTimer) clearInterval(this.nextCountdownTimer);
        this.nextCountdown = null;
        if (this.session && this.session.onNextEpisode) this.session.onNextEpisode();
      } else if (act === 'cancel-next') {
        if (this.nextCountdownTimer) clearInterval(this.nextCountdownTimer);
        this.nextCountdownTimer = null;
        this.nextCountdown = null;
        this.nextCountdownDismissed = true; // ne pas redémarrer le compte à rebours au prochain tick
        this.renderOsd();
      }
    },

    close: function (silent) {
      if (this.osdTimer) clearTimeout(this.osdTimer);
      if (this.nextCountdownTimer) clearInterval(this.nextCountdownTimer);
      this.nextCountdown = null;
      if (this.active && this.session && !this.session.isLive && this.session.item && this.currentSec > 3) {
        root.MonCloudiCore.Store.recordProgress(this.session.item, this.session.episodeData, this.session.subtitle, this.currentSec, this.durationSec, 0);
        if (root.MonCloudiMediaServers) {
          root.MonCloudiMediaServers.reportProgress(this.session.item, this.session.episodeData, this.currentSec, this.durationSec, 'stopped');
        }
      }
      // Persister immédiatement les progresses en attente (sauvegarde throttlée à 30 s pendant la lecture)
      if (root.MonCloudiCore && root.MonCloudiCore.Store.flushLibrary) root.MonCloudiCore.Store.flushLibrary();
      if (this.usingAvPlay) {
        try { window.webapis.avplay.stop(); window.webapis.avplay.close(); } catch (e) {}
      }
      var avObj = document.getElementById('av-player');
      var vid = document.getElementById('html5-player');
      if (avObj) avObj.classList.add('hidden');
      if (vid) { try { vid.pause(); vid.removeAttribute('src'); vid.load(); } catch (e) {} vid.classList.add('hidden'); }
      var overlay = document.getElementById('player-overlay');
      if (overlay) { overlay.classList.add('hidden'); overlay.innerHTML = ''; }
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
      var timeLineIdx = -1;
      for (var j = 0; j < lines.length; j++) {
        if (lines[j].indexOf('-->') >= 0) { timeLineIdx = j; break; }
      }
      if (timeLineIdx < 0) continue;
      var parts = lines[timeLineIdx].split('-->');
      var txt = lines.slice(timeLineIdx + 1).join('\n').replace(/<[^>]+>/g, '').trim();
      if (txt) cues.push({ start: toSec(parts[0]), end: toSec(parts[1]), text: txt });
    }
    return cues;
  }

  root.MonCloudiPlayer = Player;
  if (typeof module !== 'undefined' && module.exports) module.exports = { Player: Player, formatTime: formatTime, parseSrtOrVtt: parseSrtOrVtt };
})(typeof window !== 'undefined' ? window : globalThis);
