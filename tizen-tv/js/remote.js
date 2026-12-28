/* Samsung TV Remote Control (Tizen tvinputdevice) + 2D Spatial D-Pad Navigation */
(function (root) {
  'use strict';

  var TIZEN_KEYS = [
    'MediaPlay', 'MediaPause', 'MediaPlayPause', 'MediaStop',
    'MediaRewind', 'MediaFastForward', 'ChannelUp', 'ChannelDown',
    'ColorF0Red', 'ColorF1Green', 'ColorF2Yellow', 'ColorF3Blue', 'Info',
    '0', '1', '2', '3', '4', '5', '6', '7', '8', '9'
  ];

  var secretDigitBuffer = '';
  var secretDigitTimer = null;

  function registerSamsungKeys() {
    try {
      if (typeof tizen !== 'undefined' && tizen.tvinputdevice && tizen.tvinputdevice.registerKeyBatch) {
        tizen.tvinputdevice.registerKeyBatch(TIZEN_KEYS);
      } else if (typeof tizen !== 'undefined' && tizen.tvinputdevice && tizen.tvinputdevice.registerKey) {
        for (var i = 0; i < TIZEN_KEYS.length; i++) {
          try { tizen.tvinputdevice.registerKey(TIZEN_KEYS[i]); } catch (e) {}
        }
      }
    } catch (e) {}
  }

  function activeContainer() {
    var modal = document.getElementById('modal-root');
    if (modal && !modal.classList.contains('hidden')) return modal;
    var gate = document.getElementById('profile-gate');
    if (gate && !gate.classList.contains('hidden')) return gate;
    var player = document.getElementById('player-overlay');
    if (player && !player.classList.contains('hidden')) return player;
    return document.getElementById('app') || document.body;
  }

  function isVisible(el) {
    if (!el || el.disabled) return false;
    var rect = el.getBoundingClientRect();
    return rect.width > 0 && rect.height > 0;
  }

  function getFocusables(container) {
    var all = container.querySelectorAll('.focusable, input, button, [tabindex="0"]');
    var out = [];
    for (var i = 0; i < all.length; i++) {
      if (isVisible(all[i])) out.push(all[i]);
    }
    return out;
  }

  function focusElement(el) {
    if (!el) return;
    try { el.focus({ preventScroll: false }); } catch (e) { try { el.focus(); } catch (e2) {} }
    try { el.scrollIntoView({ block: 'nearest', inline: 'nearest', behavior: 'smooth' }); } catch (e3) {}
  }

  // Signature stable d'un élément focusable (id + attributs data-*) : permet de restaurer le focus
  // après un re-render qui reconstruit le DOM, au lieu de le voler ou de le perdre à chaque render.
  function focusSignature(el) {
    if (!el || !el.attributes) return null;
    var parts = [];
    if (el.id) parts.push('id=' + el.id);
    for (var i = 0; i < el.attributes.length; i++) {
      var a = el.attributes[i];
      if (a.name.indexOf('data-') === 0) parts.push(a.name + '=' + a.value);
    }
    if (!parts.length) return null;
    return el.tagName + '|' + parts.sort().join('|');
  }

  function findBySignature(rootEl, sig) {
    if (!rootEl || !sig) return null;
    var all = rootEl.querySelectorAll('.focusable, input, button, [tabindex="0"]');
    for (var i = 0; i < all.length; i++) {
      if (focusSignature(all[i]) === sig) return all[i];
    }
    return null;
  }

  function moveSpatial(dir) {
    var container = activeContainer();
    var list = getFocusables(container);
    if (!list.length) return;
    var cur = document.activeElement;
    if (!cur || !container.contains(cur) || list.indexOf(cur) < 0) {
      focusElement(list[0]);
      return;
    }

    var cr = cur.getBoundingClientRect();
    var cx = cr.left + cr.width / 2;
    var cy = cr.top + cr.height / 2;

    var best = null;
    var bestScore = Infinity;

    for (var i = 0; i < list.length; i++) {
      var el = list[i];
      if (el === cur) continue;
      var r = el.getBoundingClientRect();
      var ex = r.left + r.width / 2;
      var ey = r.top + r.height / 2;
      var dx = ex - cx;
      var dy = ey - cy;

      var primary = 0;
      var secondary = 0;
      if (dir === 'left') {
        if (dx >= -4) continue;
        primary = -dx;
        secondary = Math.abs(dy);
      } else if (dir === 'right') {
        if (dx <= 4) continue;
        primary = dx;
        secondary = Math.abs(dy);
      } else if (dir === 'up') {
        if (dy >= -4) continue;
        primary = -dy;
        secondary = Math.abs(dx);
      } else if (dir === 'down') {
        if (dy <= 4) continue;
        primary = dy;
        secondary = Math.abs(dx);
      }
      // Favor aligned neighbors strongly (exact TV Leanback feel)
      var score = primary + secondary * 2.4;
      if (score < bestScore) {
        bestScore = score;
        best = el;
      }
    }

    if (best) focusElement(best);
  }

  var Remote = {
    init: function () {
      registerSamsungKeys();
      document.addEventListener('keydown', function (ev) {
        var code = ev.keyCode;
        var tag = document.activeElement ? document.activeElement.tagName : '';
        var isInput = tag === 'INPUT' || tag === 'TEXTAREA';

        // Samsung TV Player keys
        if (root.MonCloudiPlayer && root.MonCloudiPlayer.active) {
          root.MonCloudiPlayer.showOsd();
          if (code === 415 || code === 19 || code === 10252) { ev.preventDefault(); root.MonCloudiPlayer.togglePlayPause(); return; }
          if (code === 413) { ev.preventDefault(); root.MonCloudiPlayer.close(); return; }
          if (code === 412) { ev.preventDefault(); root.MonCloudiPlayer.seekBy(-15); return; }
          if (code === 417) { ev.preventDefault(); root.MonCloudiPlayer.seekBy(15); return; }
          if (code === 427) { ev.preventDefault(); root.MonCloudiPlayer.zapChannel(1); return; }
          if (code === 428) { ev.preventDefault(); root.MonCloudiPlayer.zapChannel(-1); return; }
        }

        // Hidden remote numeric sequence (e.g. 999999999) when not typing in an input or watching video
        if (!isInput && !(root.MonCloudiPlayer && root.MonCloudiPlayer.active)) {
          var digit = (code >= 48 && code <= 57) ? String(code - 48)
            : (code >= 96 && code <= 105) ? String(code - 96) : null;
          if (digit !== null) {
            secretDigitBuffer = (secretDigitBuffer + digit).slice(-9);
            if (secretDigitTimer) clearTimeout(secretDigitTimer);
            secretDigitTimer = setTimeout(function () { secretDigitBuffer = ''; }, 4000);
            if (secretDigitBuffer === '999999999') {
              secretDigitBuffer = '';
              if (secretDigitTimer) { clearTimeout(secretDigitTimer); secretDigitTimer = null; }
              ev.preventDefault();
              if (root.MonCloudiApp && root.MonCloudiApp.applySecretCode) {
                root.MonCloudiApp.applySecretCode('999999999');
              }
              return;
            }
          }
        }

        // Back / Return (Samsung Return = 10009, Escape = 27, Backspace = 8 when not typing)
        if (code === 10009 || code === 27 || (code === 8 && !isInput)) {
          ev.preventDefault();
          if (root.MonCloudiApp) root.MonCloudiApp.handleBack();
          return;
        }

        // Allow native left/right caret movement inside text inputs
        if (isInput && (code === 37 || code === 39)) return;

        if (code === 37) { ev.preventDefault(); moveSpatial('left'); }
        else if (code === 38) { ev.preventDefault(); moveSpatial('up'); }
        else if (code === 39) { ev.preventDefault(); moveSpatial('right'); }
        else if (code === 40) { ev.preventDefault(); moveSpatial('down'); }
        else if (code === 13 && !isInput) {
          if (document.activeElement && document.activeElement.click) {
            ev.preventDefault();
            document.activeElement.click();
          }
        }
      });
    },

    focusFirstIn: function (container) {
      var list = getFocusables(container || activeContainer());
      if (list.length) focusElement(list[0]);
    },

    focusSelector: function (sel) {
      var el = document.querySelector(sel);
      if (el) focusElement(el);
    },
    focusElement: focusElement,
    signature: focusSignature,
    findBySignature: findBySignature
  };

  root.MonCloudiRemote = Remote;
})(typeof window !== 'undefined' ? window : globalThis);
