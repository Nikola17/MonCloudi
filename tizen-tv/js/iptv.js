/* IPTV Engine for Samsung TizenOS: Xtream Codes (Live, Movies, Series, EPG) + M3U + XMLTV EPG Parser */
(function (root) {
  'use strict';

  // fetch avec timeout basé sur Promise.race : AbortController n'existe pas sur Tizen <= 5,
  // sans timeout un serveur muet laisse la promesse "pending" indéfiniment (spinner infini).
  function fetchWithTimeout(url, opts, ms) {
    var timeoutMs = ms || 20000;
    var timer = null;
    var timeoutPromise = new Promise(function (_, reject) {
      timer = setTimeout(function () {
        reject(new Error('Délai dépassé (' + (timeoutMs >= 1000 ? Math.round(timeoutMs / 1000) + ' s' : timeoutMs + ' ms') + ') : serveur injoignable'));
      }, timeoutMs);
    });
    return Promise.race([fetch(url, opts || {}), timeoutPromise]).then(
      function (v) { if (timer) clearTimeout(timer); return v; },
      function (e) { if (timer) clearTimeout(timer); throw e; }
    );
  }

  function hiddenKeywordsOf(account) {
    return String((account && account.hiddenKeywords) || '')
      .split(/[,;]/)
      .map(function (s) { return s.trim().toLowerCase(); })
      .filter(Boolean);
  }

  function isHidden(text, keywords) {
    if (!keywords || keywords.length === 0) return false;
    var low = String(text || '').toLowerCase();
    for (var i = 0; i < keywords.length; i++) {
      if (low.indexOf(keywords[i]) >= 0) return true;
    }
    return false;
  }

  function parseXmlTvTimeMs(raw) {
    var m = String(raw || '').trim().match(/^(\d{4})(\d{2})(\d{2})(\d{2})(\d{2})(\d{2})(?:\s*([+-])(\d{2})(\d{2}))?/);
    if (!m) return null;
    var utc = Date.UTC(
      parseInt(m[1], 10),
      parseInt(m[2], 10) - 1,
      parseInt(m[3], 10),
      parseInt(m[4], 10),
      parseInt(m[5], 10),
      parseInt(m[6], 10)
    );
    if (m[7]) {
      var sign = m[7] === '+' ? 1 : -1;
      var offsetMin = parseInt(m[8], 10) * 60 + parseInt(m[9], 10);
      utc -= sign * offsetMin * 60000;
    }
    return utc;
  }

  function decodeXmlEntities(s) {
    return String(s || '')
      .replace(/&amp;/g, '&')
      .replace(/&lt;/g, '<')
      .replace(/&gt;/g, '>')
      .replace(/&quot;/g, '"')
      .replace(/&#39;/g, "'");
  }

  function parseXmlTv(xmlText) {
    var map = {};
    var text = String(xmlText || '');
    var progRe = /<programme\s+([^>]+)>([\s\S]*?)<\/programme>/gi;
    var match;
    var count = 0;
    while ((match = progRe.exec(text)) !== null && count < 40000) {
      var attrs = match[1];
      var body = match[2];
      var startM = attrs.match(/start="([^"]+)"/i);
      var stopM = attrs.match(/stop="([^"]+)"/i);
      var chM = attrs.match(/channel="([^"]+)"/i);
      if (!startM || !stopM || !chM) continue;
      var start = parseXmlTvTimeMs(startM[1]);
      var stop = parseXmlTvTimeMs(stopM[1]);
      if (start === null || stop === null) continue;
      var titleM = body.match(/<title[^>]*>([\s\S]*?)<\/title>/i);
      var descM = body.match(/<desc[^>]*>([\s\S]*?)<\/desc>/i);
      var chId = decodeXmlEntities(chM[1]).trim().toLowerCase();
      if (!map[chId]) map[chId] = [];
      map[chId].push({
        start: start,
        stop: stop,
        title: titleM ? decodeXmlEntities(titleM[1]).trim() : '',
        desc: descM ? decodeXmlEntities(descM[1]).trim() : ''
      });
      count++;
    }
    return map;
  }

  function parseM3u(text, account) {
    var lines = String(text || '').split(/\r?\n/);
    var keywords = hiddenKeywordsOf(account);
    var epgUrl = null;
    var channels = [];
    var current = null;
    for (var i = 0; i < lines.length; i++) {
      var line = lines[i].trim();
      if (!line) continue;
      if (line.indexOf('#EXTM3U') === 0) {
        var epgM = line.match(/(?:url-tvg|x-tvg-url)="([^"]+)"/i);
        if (epgM) epgUrl = epgM[1];
        continue;
      }
      if (line.indexOf('#EXTINF:') === 0) {
        var idM = line.match(/tvg-id="([^"]*)"/i);
        var logoM = line.match(/tvg-logo="([^"]*)"/i);
        var groupM = line.match(/group-title="([^"]*)"/i);
        var commaIdx = line.lastIndexOf(',');
        var name = commaIdx >= 0 ? line.slice(commaIdx + 1).trim() : 'Chaîne';
        current = {
          name: name,
          epgId: idM ? idM[1].trim().toLowerCase() : '',
          logo: logoM ? logoM[1].trim() : null,
          group: groupM && groupM[1].trim() ? groupM[1].trim() : 'Direct'
        };
      } else if (line.charAt(0) !== '#' && current) {
        if (!isHidden(current.name, keywords) && !isHidden(current.group, keywords)) {
          channels.push({
            id: 'm3u_' + channels.length,
            name: current.name,
            epgId: current.epgId,
            logo: current.logo,
            group: current.group,
            url: line,
            type: 'live',
            apiName: account ? account.name : 'IPTV'
          });
        }
        current = null;
      }
    }
    return { channels: channels, epgUrl: epgUrl };
  }

  function cleanBase(url) {
    return String(url || '').trim().replace(/\/+$/, '');
  }

  function xtreamApiUrl(acc, action, extra) {
    var base = cleanBase(acc.url);
    var q = base + '/player_api.php?username=' + encodeURIComponent(acc.username || '') + '&password=' + encodeURIComponent(acc.password || '');
    if (action) q += '&action=' + encodeURIComponent(action);
    if (extra) q += '&' + extra;
    return q;
  }

  var IptvHub = {
    cache: {},
    epgCache: {},

    testAccount: function (acc) {
      if (acc.type === 'M3U') {
        return fetchWithTimeout(acc.url, null, 15000).then(function (r) {
          if (!r.ok) throw new Error('HTTP ' + r.status);
          return r.text();
        }).then(function (txt) {
          var parsed = parseM3u(txt, acc);
          return 'Playlist valide : ' + parsed.channels.length + ' chaîne(s) détectée(s)';
        });
      }
      return fetchWithTimeout(xtreamApiUrl(acc), null, 15000).then(function (r) {
        if (!r.ok) throw new Error('HTTP ' + r.status);
        return r.json();
      }).then(function (data) {
        var info = data.user_info || {};
        if (String(info.auth) === '0' || String(info.status || '').toLowerCase() === 'expired') {
          throw new Error('Identifiants Xtream invalides ou abonnement expiré');
        }
        return 'Connexion réussie (' + (info.status || 'Actif') + ')';
      });
    },

    loadAccount: function (acc, force) {
      if (!force && IptvHub.cache[acc.id]) return Promise.resolve(IptvHub.cache[acc.id]);
      var keywords = hiddenKeywordsOf(acc);

      if (acc.type === 'M3U') {
        return fetchWithTimeout(acc.url, null, 20000).then(function (r) {
          if (!r.ok) throw new Error('HTTP ' + r.status);
          return r.text();
        }).then(function (txt) {
          var parsed = parseM3u(txt, acc);
          var bundle = { account: acc, channels: parsed.channels, movies: [], series: [], epgUrl: parsed.epgUrl };
          IptvHub.cache[acc.id] = bundle;
          return bundle;
        });
      }

      var base = cleanBase(acc.url);
      var liveP = acc.showLive !== false
        ? Promise.all([
            fetchWithTimeout(xtreamApiUrl(acc, 'get_live_categories'), null, 20000).then(function (r) { if (!r.ok) throw new Error('HTTP ' + r.status); return r.json(); }).catch(function () { return []; }),
            fetchWithTimeout(xtreamApiUrl(acc, 'get_live_streams'), null, 20000).then(function (r) { if (!r.ok) throw new Error('HTTP ' + r.status); return r.json(); }).catch(function () { return []; })
          ]).then(function (res) {
            var cats = {};
            (Array.isArray(res[0]) ? res[0] : []).forEach(function (c) { cats[String(c.category_id)] = c.category_name || 'Direct'; });
            return (Array.isArray(res[1]) ? res[1] : []).map(function (ch) {
              var group = cats[String(ch.category_id)] || 'Direct';
              return {
                id: String(ch.stream_id),
                name: String(ch.name || 'Chaîne'),
                epgId: String(ch.epg_channel_id || '').toLowerCase(),
                logo: ch.stream_icon || null,
                group: group,
                url: base + '/live/' + encodeURIComponent(acc.username) + '/' + encodeURIComponent(acc.password) + '/' + ch.stream_id + '.m3u8',
                fallbackUrl: base + '/live/' + encodeURIComponent(acc.username) + '/' + encodeURIComponent(acc.password) + '/' + ch.stream_id + '.ts',
                type: 'live',
                apiName: acc.name
              };
            }).filter(function (c) { return !isHidden(c.name, keywords) && !isHidden(c.group, keywords); });
          })
        : Promise.resolve([]);

      var vodP = acc.showMovies !== false
        ? Promise.all([
            fetchWithTimeout(xtreamApiUrl(acc, 'get_vod_categories'), null, 20000).then(function (r) { if (!r.ok) throw new Error('HTTP ' + r.status); return r.json(); }).catch(function () { return []; }),
            fetchWithTimeout(xtreamApiUrl(acc, 'get_vod_streams'), null, 20000).then(function (r) { if (!r.ok) throw new Error('HTTP ' + r.status); return r.json(); }).catch(function () { return []; })
          ]).then(function (res) {
            var cats = {};
            (Array.isArray(res[0]) ? res[0] : []).forEach(function (c) { cats[String(c.category_id)] = c.category_name || 'Films'; });
            return (Array.isArray(res[1]) ? res[1] : []).slice(0, 600).map(function (m) {
              var group = cats[String(m.category_id)] || 'Films';
              var ext = m.container_extension || 'mp4';
              return {
                id: 'xt_vod_' + m.stream_id,
                streamId: m.stream_id,
                name: String(m.name || 'Film'),
                posterUrl: m.stream_icon || null,
                backdropUrl: m.stream_icon || null,
                rating: m.rating_5based ? Math.round(parseFloat(m.rating_5based) * 20) / 10 : null,
                group: group,
                type: 'movie',
                apiName: acc.name,
                accountId: acc.id,
                directStreamUrl: base + '/movie/' + encodeURIComponent(acc.username) + '/' + encodeURIComponent(acc.password) + '/' + m.stream_id + '.' + ext,
                url: 'iptv://' + encodeURIComponent(acc.id) + '/movie/' + encodeURIComponent(String(m.stream_id))
              };
            }).filter(function (c) { return !isHidden(c.name, keywords) && !isHidden(c.group, keywords); });
          })
        : Promise.resolve([]);

      var serP = acc.showSeries !== false
        ? Promise.all([
            fetchWithTimeout(xtreamApiUrl(acc, 'get_series_categories'), null, 20000).then(function (r) { if (!r.ok) throw new Error('HTTP ' + r.status); return r.json(); }).catch(function () { return []; }),
            fetchWithTimeout(xtreamApiUrl(acc, 'get_series'), null, 20000).then(function (r) { if (!r.ok) throw new Error('HTTP ' + r.status); return r.json(); }).catch(function () { return []; })
          ]).then(function (res) {
            var cats = {};
            (Array.isArray(res[0]) ? res[0] : []).forEach(function (c) { cats[String(c.category_id)] = c.category_name || 'Séries'; });
            return (Array.isArray(res[1]) ? res[1] : []).slice(0, 500).map(function (s) {
              var group = cats[String(s.category_id)] || 'Séries';
              return {
                id: 'xt_ser_' + s.series_id,
                seriesId: s.series_id,
                name: String(s.name || 'Série'),
                posterUrl: s.cover || null,
                backdropUrl: (Array.isArray(s.backdrop_path) && s.backdrop_path[0]) ? s.backdrop_path[0] : (s.cover || null),
                description: s.plot || '',
                rating: s.rating_5based ? Math.round(parseFloat(s.rating_5based) * 20) / 10 : null,
                group: group,
                type: 'series',
                apiName: acc.name,
                accountId: acc.id,
                url: 'iptv://' + encodeURIComponent(acc.id) + '/series/' + encodeURIComponent(String(s.series_id))
              };
            }).filter(function (c) { return !isHidden(c.name, keywords) && !isHidden(c.group, keywords); });
          })
        : Promise.resolve([]);

      return Promise.all([liveP, vodP, serP]).then(function (all) {
        var epgUrl = base + '/xmltv.php?username=' + encodeURIComponent(acc.username || '') + '&password=' + encodeURIComponent(acc.password || '');
        var bundle = { account: acc, channels: all[0], movies: all[1], series: all[2], epgUrl: epgUrl };
        IptvHub.cache[acc.id] = bundle;
        return bundle;
      });
    },

    loadSeriesEpisodes: function (acc, seriesId) {
      var base = cleanBase(acc.url);
      return fetchWithTimeout(xtreamApiUrl(acc, 'get_series_info', 'series_id=' + encodeURIComponent(seriesId)), null, 15000)
        .then(function (r) {
          if (!r.ok) throw new Error('HTTP ' + r.status);
          return r.json();
        })
        .then(function (data) {
          var epsMap = data.episodes || {};
          var videos = [];
          var seasonKeys = Object.keys(epsMap).sort(function (a, b) { return parseInt(a, 10) - parseInt(b, 10); });
          for (var i = 0; i < seasonKeys.length; i++) {
            var sk = seasonKeys[i];
            var list = Array.isArray(epsMap[sk]) ? epsMap[sk] : [];
            for (var j = 0; j < list.length; j++) {
              var ep = list[j];
              var ext = ep.container_extension || 'mp4';
              videos.push({
                id: 'xt_ep_' + ep.id,
                season: parseInt(sk, 10) || 1,
                episode: parseInt(ep.episode_num, 10) || (j + 1),
                title: ep.title || ('Épisode ' + (ep.episode_num || (j + 1))),
                overview: (ep.info && ep.info.plot) ? ep.info.plot : '',
                thumbnail: (ep.info && ep.info.movie_image) ? ep.info.movie_image : null,
                directStreamUrl: base + '/series/' + encodeURIComponent(acc.username) + '/' + encodeURIComponent(acc.password) + '/' + ep.id + '.' + ext
              });
            }
          }
          return { info: data.info || {}, videos: videos };
        });
    },

    loadEpg: function (acc, epgUrl) {
      if (IptvHub.epgCache[acc.id]) return Promise.resolve(IptvHub.epgCache[acc.id]);
      if (!epgUrl) return Promise.resolve({});
      return fetchWithTimeout(epgUrl, null, 30000).then(function (r) {
        if (!r.ok) return '';
        return r.text();
      }).then(function (xml) {
        var parsed = xml ? parseXmlTv(xml) : {};
        IptvHub.epgCache[acc.id] = parsed;
        return parsed;
      }).catch(function () { return {}; });
    },

    currentProgramme: function (epgMap, channel, nowMs) {
      var list = (epgMap && channel && channel.epgId) ? epgMap[channel.epgId.toLowerCase()] : null;
      if (!list || !list.length) return null;
      var t = nowMs || Date.now();
      for (var i = 0; i < list.length; i++) {
        if (list[i].start <= t && list[i].stop > t) return list[i];
      }
      return null;
    },

    clearCache: function () {
      IptvHub.cache = {};
      IptvHub.epgCache = {};
    }
  };

  var api = {
    IptvHub: IptvHub,
    fetchWithTimeout: fetchWithTimeout,
    parseXmlTvTimeMs: parseXmlTvTimeMs,
    parseXmlTv: parseXmlTv,
    parseM3u: parseM3u,
    hiddenKeywordsOf: hiddenKeywordsOf
  };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  root.MonCloudiIptv = api;
})(typeof window !== 'undefined' ? window : globalThis);
