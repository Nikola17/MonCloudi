/* Native Plex & Jellyfin/Emby connectors for Samsung TizenOS (PIN+QR, Quick Connect, Direct Play + HLS, Markers, Progress Sync) */
(function (root) {
  'use strict';

  function normTitle(s) {
    return String(s || '')
      .replace(/\s*[(\[](VF|VOSTFR|VO|FR|HD|4K|\d{4})[^)\]]*[)\]]/gi, '')
      .toLowerCase()
      .replace(/[^a-z0-9\u00C0-\u024F]+/g, ' ')
      .trim();
  }

  function plexHeaders(clientId, token) {
    var h = {
      'X-Plex-Product': 'MonCloudi Samsung TV',
      'X-Plex-Client-Identifier': clientId || 'moncloudi-tizen',
      'Accept': 'application/json'
    };
    if (token) h['X-Plex-Token'] = token;
    return h;
  }

  function plexAuthUrl(server, path, token) {
    var base = String(server || '').replace(/\/+$/, '');
    return base + path + (path.indexOf('?') >= 0 ? '&' : '?') + 'X-Plex-Token=' + encodeURIComponent(token || '');
  }

  var PlexClient = {
    createPin: function (clientId) {
      return fetch('https://plex.tv/api/v2/pins?strong=true', {
        method: 'POST',
        headers: Object.assign({ 'Content-Type': 'application/json' }, plexHeaders(clientId)),
        body: '{}'
      }).then(function (r) {
        if (!r.ok) throw new Error('plex.tv HTTP ' + r.status);
        return r.json();
      }).then(function (d) {
        return { id: String(d.id), code: String(d.code), link: 'https://plex.tv/link/?pin=' + encodeURIComponent(d.code) };
      });
    },

    pollPin: function (clientId, pinId) {
      return fetch('https://plex.tv/api/v2/pins/' + encodeURIComponent(pinId), {
        headers: plexHeaders(clientId)
      }).then(function (r) {
        if (r.status === 404) throw new Error('Code Plex expiré');
        if (!r.ok) return null;
        return r.json();
      }).then(function (d) {
        return (d && d.authToken) ? String(d.authToken) : null;
      });
    },

    listServers: function (token, clientId) {
      var hdrs = plexHeaders(clientId, token);
      return fetch('https://plex.tv/api/v2/resources?includeHttps=1&includeRelay=1', { headers: hdrs })
        .then(function (r) {
          if (!r.ok) throw new Error('plex.tv HTTP ' + r.status);
          return r.json();
        }).then(function (arr) {
          var list = Array.isArray(arr) ? arr : (arr && arr.items) || [];
          var servers = list.filter(function (it) { return it.provides && String(it.provides).indexOf('server') >= 0; });
          return Promise.all(servers.map(function (srv) {
            var conns = (srv.connections || []).filter(function (c) { return c && c.uri; }).map(function (c) {
              return { uri: String(c.uri).replace(/\/+$/, ''), local: !!c.local, relay: !!c.relay, https: /^https:/i.test(c.uri) };
            }).sort(function (a, b) {
              if (a.local !== b.local) return a.local ? -1 : 1;
              if (a.relay !== b.relay) return a.relay ? 1 : -1;
              return a.https === b.https ? 0 : (a.https ? -1 : 1);
            });
            if (!conns.length) return null;
            return Promise.all(conns.map(function (c) {
              return new Promise(function (resolve) {
                var done = false;
                var t = setTimeout(function () { if (!done) { done = true; resolve({ c: c, ok: false }); } }, 1800);
                fetch(c.uri + '/identity', { headers: hdrs }).then(function (res) {
                  if (!done) { done = true; clearTimeout(t); resolve({ c: c, ok: res.status < 500 }); }
                }).catch(function () {
                  if (!done) { done = true; clearTimeout(t); resolve({ c: c, ok: false }); }
                });
              });
            })).then(function (probed) {
              var best = probed.filter(function (p) { return p.ok; })[0];
              var chosen = best ? best.c : conns[0];
              var alts = conns.map(function (x) { return x.uri; }).filter(function (u) { return u !== chosen.uri; });
              return { name: srv.name || 'Plex', url: chosen.uri, local: chosen.local, alternateUrls: alts };
            });
          })).then(function (res) { return res.filter(Boolean); });
        });
    },

    fetchUserName: function (token, clientId) {
      return fetch('https://plex.tv/api/v2/user', { headers: plexHeaders(clientId, token) })
        .then(function (r) { return r.ok ? r.json() : null; })
        .then(function (d) { return (d && (d.username || d.title)) || ''; })
        .catch(function () { return ''; });
    }
  };

  function plexGetJson(account, path) {
    var urls = [account.serverUrl].concat(account.alternateUrls || []).filter(Boolean);
    var hdrs = plexHeaders(account.clientId, account.accessToken);
    var idx = 0;
    function tryNext() {
      if (idx >= urls.length) return Promise.reject(new Error('Serveur Plex injoignable'));
      var base = String(urls[idx++]).replace(/\/+$/, '');
      return fetch(base + path, { headers: hdrs }).then(function (r) {
        if (!r.ok) return tryNext();
        account._activeUrl = base;
        return r.json();
      }).catch(tryNext);
    }
    return tryNext();
  }

  function plexToItem(account, m, fromContinue) {
    if (!m || !m.ratingKey) return null;
    var base = account._activeUrl || account.serverUrl;
    var type = m.type;
    if (type === 'episode') {
      if (!fromContinue || !m.grandparentRatingKey) return null;
      return {
        apiName: 'Plex · ' + account.name,
        mediaKind: 'PLEX',
        accountId: account.id,
        id: String(m.grandparentRatingKey),
        type: 'series',
        name: m.grandparentTitle || m.title,
        url: 'plex://' + account.id + '/show/' + m.grandparentRatingKey,
        posterUrl: (m.art || m.thumb || m.grandparentThumb) ? plexAuthUrl(base, m.art || m.thumb || m.grandparentThumb, account.accessToken) : null,
        backdropUrl: m.art ? plexAuthUrl(base, m.art, account.accessToken) : null,
        year: m.year || null,
        rating: m.rating || null
      };
    }
    if (type !== 'movie' && type !== 'show') return null;
    return {
      apiName: 'Plex · ' + account.name,
      mediaKind: 'PLEX',
      accountId: account.id,
      id: String(m.ratingKey),
      type: type === 'show' ? 'series' : 'movie',
      name: m.title,
      url: 'plex://' + account.id + '/' + type + '/' + m.ratingKey,
      posterUrl: m.thumb ? plexAuthUrl(base, m.thumb, account.accessToken) : null,
      backdropUrl: m.art ? plexAuthUrl(base, m.art, account.accessToken) : null,
      year: m.year || null,
      rating: m.rating || null,
      description: m.summary || ''
    };
  }

  function parsePlexMarkers(meta) {
    if (!meta) return [];
    var raw = meta.Marker || (meta.Markers && (Array.isArray(meta.Markers) ? meta.Markers : meta.Markers.Marker)) || [];
    return raw.map(function (mk) {
      var kind = mk.type === 'intro' ? 'op' : (mk.type === 'credits' ? 'ed' : null);
      if (!kind) return null;
      var s = (Number(mk.startTimeOffset) || 0) / 1000;
      var e = (Number(mk.endTimeOffset) || 0) / 1000;
      return e > s ? { kind: kind, start: s, stop: e } : null;
    }).filter(Boolean).sort(function (a, b) { return a.start - b.start; });
  }

  var PlexHub = {
    loadHome: function (account) {
      return Promise.all([
        plexGetJson(account, '/hubs/continueWatching').catch(function () { return null; }),
        plexGetJson(account, '/library/sections')
      ]).then(function (res) {
        var cw = res[0];
        var secData = res[1];
        var sections = [];
        var cwMeta = (cw && cw.MediaContainer && (cw.MediaContainer.Metadata || [])) || [];
        if (!cwMeta.length && cw && cw.MediaContainer && cw.MediaContainer.Hub) {
          cw.MediaContainer.Hub.forEach(function (h) { cwMeta = cwMeta.concat(h.Metadata || []); });
        }
        var seen = {};
        var cwItems = cwMeta.map(function (m) { return plexToItem(account, m, true); }).filter(function (it) {
          if (!it || seen[it.url]) return false;
          seen[it.url] = true;
          return true;
        });
        if (cwItems.length) sections.push({ title: 'Reprise · Plex', type: 'all', items: cwItems });

        var dirs = (secData && secData.MediaContainer && secData.MediaContainer.Directory) || [];
        return Promise.all(dirs.slice(0, 6).map(function (d) {
          return plexGetJson(account, '/library/sections/' + d.key + '/all?start=0&size=40').then(function (data) {
            var items = ((data && data.MediaContainer && data.MediaContainer.Metadata) || [])
              .map(function (m) { return plexToItem(account, m, false); }).filter(Boolean);
            return items.length ? { title: d.title, type: d.type === 'show' ? 'series' : 'movie', items: items } : null;
          }).catch(function () { return null; });
        })).then(function (rows) {
          return sections.concat(rows.filter(Boolean));
        });
      });
    },

    search: function (account, query) {
      return plexGetJson(account, '/search?query=' + encodeURIComponent(query)).then(function (d) {
        var meta = (d && d.MediaContainer && d.MediaContainer.Metadata) || [];
        return meta.slice(0, 40).map(function (m) { return plexToItem(account, m, false); }).filter(Boolean);
      }).catch(function () { return []; });
    },

    loadDetails: function (account, item) {
      var rk = item.id;
      var base = account._activeUrl || account.serverUrl;
      return plexGetJson(account, '/library/metadata/' + rk).then(function (d) {
        var m = (d && d.MediaContainer && d.MediaContainer.Metadata && d.MediaContainer.Metadata[0]) || {};
        var meta = {
          name: m.title || item.name,
          poster: m.thumb ? plexAuthUrl(base, m.thumb, account.accessToken) : item.posterUrl,
          background: m.art ? plexAuthUrl(base, m.art, account.accessToken) : item.backdropUrl,
          description: m.summary || '',
          year: m.year || item.year,
          imdbRating: m.rating || null,
          runtime: m.duration ? Math.round(m.duration / 60000) + ' min' : '',
          genres: (m.Genre || []).map(function (g) { return g.tag; }),
          videos: []
        };
        if (item.type !== 'series') return meta;
        return plexGetJson(account, '/library/metadata/' + rk + '/allLeaves').then(function (ld) {
          var eps = (ld && ld.MediaContainer && ld.MediaContainer.Metadata) || [];
          meta.videos = eps.map(function (ep) {
            return {
              id: 'plex|' + ep.ratingKey,
              season: ep.parentIndex || 1,
              episode: ep.index || 1,
              title: ep.title || '',
              overview: ep.summary || '',
              thumbnail: ep.thumb ? plexAuthUrl(base, ep.thumb, account.accessToken) : null
            };
          });
          return meta;
        });
      });
    },

    loadStreams: function (account, ratingKey) {
      var rk = String(ratingKey).replace(/^plex\|/, '');
      var base = account._activeUrl || account.serverUrl;
      return plexGetJson(account, '/library/metadata/' + rk + '?includeMarkers=1').then(function (d) {
        var m = (d && d.MediaContainer && d.MediaContainer.Metadata && d.MediaContainer.Metadata[0]) || null;
        if (!m) return { streams: [], subtitles: [], skipSegments: [] };
        var streams = [];
        var subtitles = [];
        var skipSegments = parsePlexMarkers(m);
        (m.Media || []).forEach(function (media) {
          var res = String(media.videoResolution || '').toLowerCase();
          var q = (res === '4k' || res === '2160') ? 2160 : (parseInt(res, 10) || 1080);
          var part = (media.Part && media.Part[0]) || null;
          if (!part || !part.key) return;
          var parts = [q >= 2160 ? '4K' : q + 'p'];
          var sts = part.Stream || [];
          var v = sts.filter(function (x) { return String(x.streamType) === '1'; })[0];
          if (v && (v.DOVIPresent || /dolby vision/i.test(v.displayTitle || ''))) parts.push('Dolby Vision');
          else if (v && /hdr/i.test(v.displayTitle || '')) parts.push('HDR');
          var auds = sts.filter(function (x) { return String(x.streamType) === '2'; });
          var hasFr = auds.some(function (a) { return /^fr/i.test(a.languageCode || a.language || ''); });
          if (hasFr) parts.push(auds.length > 1 ? 'MULTI VF' : 'VF');
          if (part.size) parts.push((part.size / (1024 * 1024 * 1024)).toFixed(1) + ' Go');
          streams.push({
            addonName: 'Plex · Direct Play',
            name: 'Plex · Direct Play · ' + parts.join(' · '),
            label: 'Plex · Direct Play · ' + parts.join(' · '),
            description: account.name + ' · ' + parts.join(' · '),
            url: plexAuthUrl(base, part.key, account.accessToken),
            quality: q,
            isLocalServer: true
          });
          sts.filter(function (x) { return String(x.streamType) === '3' && x.key; }).forEach(function (st) {
            subtitles.push({ lang: st.displayTitle || st.language || 'FR', url: plexAuthUrl(base, st.key, account.accessToken) });
          });
        });
        if (streams.length) {
          var hlsPath = '/video/:/transcode/universal/start.m3u8?path=' + encodeURIComponent('/library/metadata/' + rk) +
            '&protocol=hls&directPlay=0&directStream=1&X-Plex-Client-Identifier=' + encodeURIComponent(account.clientId || 'moncloudi-tizen');
          streams.push({
            addonName: 'Plex · HLS',
            name: 'Plex · HLS Transcode · 1080p',
            label: 'Plex · HLS Transcode · 1080p',
            description: account.name + ' · Repli HLS compatible AVPlay',
            url: plexAuthUrl(base, hlsPath, account.accessToken),
            quality: 1080,
            isLocalServer: true
          });
        }
        return { streams: streams, subtitles: subtitles, skipSegments: skipSegments };
      }).catch(function () { return { streams: [], subtitles: [], skipSegments: [] }; });
    },

    findLinksFor: function (account, title, year, isSeries, season, episode) {
      var wanted = normTitle(title);
      return this.search(account, title).then(function (hits) {
        var match = hits.filter(function (h) {
          return (isSeries ? h.type === 'series' : h.type === 'movie') &&
            normTitle(h.name) === wanted &&
            (!year || !h.year || Math.abs(Number(h.year) - Number(year)) <= 1);
        })[0];
        if (!match) return { streams: [], subtitles: [], skipSegments: [] };
        if (!isSeries) return PlexHub.loadStreams(account, match.id);
        return plexGetJson(account, '/library/metadata/' + match.id + '/allLeaves').then(function (ld) {
          var eps = (ld && ld.MediaContainer && ld.MediaContainer.Metadata) || [];
          var ep = eps.filter(function (e) { return e.parentIndex === season && e.index === episode; })[0];
          return ep ? PlexHub.loadStreams(account, ep.ratingKey) : { streams: [], subtitles: [], skipSegments: [] };
        });
      }).catch(function () { return { streams: [], subtitles: [], skipSegments: [] }; });
    }
  };

  /* ---- Jellyfin / Emby ---- */
  function jfHeader(clientId, token) {
    return 'MediaBrowser Client="MonCloudi Samsung TV", Device="Samsung TV", DeviceId="' + (clientId || 'moncloudi-tizen') + '", Version="4.6.0"' +
      (token ? (', Token="' + token + '"') : '');
  }

  var JellyfinClient = {
    serverName: function (url) {
      var base = String(url || '').trim().replace(/\/+$/, '');
      return fetch(base + '/System/Info/Public').then(function (r) { return r.ok ? r.json() : null; })
        .then(function (d) { return (d && d.ServerName) || 'Jellyfin'; }).catch(function () { return 'Jellyfin'; });
    },

    quickConnectInitiate: function (url, clientId) {
      var base = String(url || '').trim().replace(/\/+$/, '');
      return fetch(base + '/QuickConnect/Initiate', {
        method: 'POST',
        headers: { 'Authorization': jfHeader(clientId), 'Content-Type': 'application/json' },
        body: '{}'
      }).then(function (r) {
        if (!r.ok) throw new Error('Quick Connect indisponible (HTTP ' + r.status + ')');
        return r.json();
      }).then(function (d) { return { code: String(d.Code), secret: String(d.Secret) }; });
    },

    pollQuickConnect: function (url, clientId, secret) {
      var base = String(url || '').trim().replace(/\/+$/, '');
      return fetch(base + '/QuickConnect/Connect?secret=' + encodeURIComponent(secret), {
        headers: { 'Authorization': jfHeader(clientId) }
      }).then(function (r) { return r.ok ? r.json() : null; }).then(function (d) {
        if (!d || !d.Authenticated) return null;
        return fetch(base + '/Users/AuthenticateWithQuickConnect', {
          method: 'POST',
          headers: { 'Authorization': jfHeader(clientId), 'Content-Type': 'application/json' },
          body: JSON.stringify({ Secret: secret })
        }).then(function (r) {
          if (!r.ok) throw new Error('HTTP ' + r.status);
          return r.json();
        }).then(function (auth) {
          return JellyfinClient.serverName(base).then(function (sName) {
            return {
              token: auth.AccessToken,
              userId: auth.User && auth.User.Id,
              userName: (auth.User && auth.User.Name) || '',
              serverName: sName
            };
          });
        });
      });
    },

    authenticate: function (url, clientId, user, pass) {
      var base = String(url || '').trim().replace(/\/+$/, '');
      return fetch(base + '/Users/AuthenticateByName', {
        method: 'POST',
        headers: { 'Authorization': jfHeader(clientId), 'Content-Type': 'application/json' },
        body: JSON.stringify({ Username: user, Pw: pass })
      }).then(function (r) {
        if (r.status === 401) throw new Error('Identifiant ou mot de passe incorrect');
        if (!r.ok) throw new Error('HTTP ' + r.status);
        return r.json();
      }).then(function (auth) {
        return JellyfinClient.serverName(base).then(function (sName) {
          return {
            token: auth.AccessToken,
            userId: auth.User && auth.User.Id,
            userName: (auth.User && auth.User.Name) || user,
            serverName: sName
          };
        });
      });
    }
  };

  function jfGet(account, path) {
    var base = String(account.serverUrl || '').replace(/\/+$/, '');
    return fetch(base + '/' + path, {
      headers: { 'Authorization': jfHeader(account.clientId, account.accessToken) }
    }).then(function (r) {
      if (!r.ok) throw new Error('Jellyfin HTTP ' + r.status);
      return r.json();
    });
  }

  function jfImg(account, id, type) {
    return String(account.serverUrl || '').replace(/\/+$/, '') + '/Items/' + id + '/Images/' + (type || 'Primary') + '?api_key=' + encodeURIComponent(account.accessToken);
  }

  function jfToItem(account, it, fromResume) {
    if (!it || !it.Id) return null;
    if (it.Type === 'Episode') {
      if (!fromResume || !it.SeriesId) return null;
      return {
        apiName: 'Jellyfin · ' + account.name,
        mediaKind: 'JELLYFIN',
        accountId: account.id,
        id: String(it.SeriesId),
        type: 'series',
        name: it.SeriesName || it.Name,
        url: 'jellyfin://' + account.id + '/show/' + it.SeriesId,
        posterUrl: (it.ImageTags && it.ImageTags.Primary) ? jfImg(account, it.Id) : jfImg(account, it.SeriesId),
        year: it.ProductionYear || null,
        rating: it.CommunityRating || null
      };
    }
    if (it.Type !== 'Movie' && it.Type !== 'Series') return null;
    return {
      apiName: 'Jellyfin · ' + account.name,
      mediaKind: 'JELLYFIN',
      accountId: account.id,
      id: String(it.Id),
      type: it.Type === 'Series' ? 'series' : 'movie',
      name: it.Name,
      url: 'jellyfin://' + account.id + '/' + (it.Type === 'Series' ? 'show' : 'movie') + '/' + it.Id,
      posterUrl: (it.ImageTags && it.ImageTags.Primary) ? jfImg(account, it.Id) : null,
      backdropUrl: (it.BackdropImageTags && it.BackdropImageTags.length) ? jfImg(account, it.Id, 'Backdrop') : null,
      year: it.ProductionYear || null,
      rating: it.CommunityRating || null,
      description: it.Overview || ''
    };
  }

  var JellyfinHub = {
    loadHome: function (account) {
      var uid = account.userId;
      return Promise.all([
        jfGet(account, 'Users/' + uid + '/Items/Resume?Limit=20&MediaTypes=Video').catch(function () { return { Items: [] }; }),
        jfGet(account, 'Users/' + uid + '/Views')
      ]).then(function (res) {
        var sections = [];
        var seen = {};
        var resItems = ((res[0] && res[0].Items) || []).map(function (it) { return jfToItem(account, it, true); }).filter(function (x) {
          if (!x || seen[x.url]) return false;
          seen[x.url] = true;
          return true;
        });
        if (resItems.length) sections.push({ title: 'Reprise · Jellyfin', type: 'all', items: resItems });
        var views = (res[1] && res[1].Items) || [];
        return Promise.all(views.slice(0, 6).map(function (v) {
          return jfGet(account, 'Users/' + uid + '/Items?ParentId=' + v.Id + '&Recursive=true&IncludeItemTypes=Movie,Series&SortBy=DateCreated&SortOrder=Descending&Limit=40')
            .then(function (data) {
              var items = ((data && data.Items) || []).map(function (it) { return jfToItem(account, it, false); }).filter(Boolean);
              return items.length ? { title: v.Name, type: v.CollectionType === 'tvshows' ? 'series' : 'movie', items: items } : null;
            }).catch(function () { return null; });
        })).then(function (rows) { return sections.concat(rows.filter(Boolean)); });
      });
    },

    search: function (account, query) {
      return jfGet(account, 'Users/' + account.userId + '/Items?searchTerm=' + encodeURIComponent(query) + '&Recursive=true&IncludeItemTypes=Movie,Series&Limit=40')
        .then(function (d) { return ((d && d.Items) || []).map(function (it) { return jfToItem(account, it, false); }).filter(Boolean); })
        .catch(function () { return []; });
    },

    loadDetails: function (account, item) {
      var uid = account.userId;
      return jfGet(account, 'Users/' + uid + '/Items/' + item.id).then(function (it) {
        var meta = {
          name: it.Name || item.name,
          poster: (it.ImageTags && it.ImageTags.Primary) ? jfImg(account, it.Id) : item.posterUrl,
          background: (it.BackdropImageTags && it.BackdropImageTags.length) ? jfImg(account, it.Id, 'Backdrop') : item.backdropUrl,
          description: it.Overview || '',
          year: it.ProductionYear || item.year,
          imdbRating: it.CommunityRating || null,
          runtime: it.RunTimeTicks ? Math.round(it.RunTimeTicks / 600000000) + ' min' : '',
          genres: it.Genres || [],
          videos: []
        };
        if (item.type !== 'series') return meta;
        return jfGet(account, 'Shows/' + item.id + '/Episodes?userId=' + uid).then(function (ed) {
          meta.videos = ((ed && ed.Items) || []).map(function (ep) {
            return {
              id: 'jf|' + ep.Id,
              season: ep.ParentIndexNumber || 1,
              episode: ep.IndexNumber || 1,
              title: ep.Name || '',
              overview: ep.Overview || '',
              thumbnail: (ep.ImageTags && ep.ImageTags.Primary) ? jfImg(account, ep.Id) : null
            };
          });
          return meta;
        });
      });
    },

    skipSegments: function (account, itemId) {
      var id = String(itemId).replace(/^jf\|/, '');
      return jfGet(account, 'MediaSegments/' + id).then(function (d) {
        var out = ((d && d.Items) || []).map(function (seg) {
          var t = String(seg.Type || '').toLowerCase();
          var kind = t === 'intro' ? 'op' : ((t === 'outro' || t === 'credits') ? 'ed' : (t === 'recap' ? 'recap' : null));
          if (!kind) return null;
          var s = (Number(seg.StartTicks) || 0) / 10000000;
          var e = (Number(seg.EndTicks) || 0) / 10000000;
          return e > s ? { kind: kind, start: s, stop: e } : null;
        }).filter(Boolean);
        if (out.length) return out;
        throw new Error('empty');
      }).catch(function () {
        return jfGet(account, 'Episode/' + id + '/IntroTimestamps').then(function (n) {
          var arr = [];
          if (n.IntroEnd > n.IntroStart) arr.push({ kind: 'op', start: Number(n.IntroStart), stop: Number(n.IntroEnd) });
          if (n.OutroEnd > n.OutroStart) arr.push({ kind: 'ed', start: Number(n.OutroStart), stop: Number(n.OutroEnd) });
          return arr;
        }).catch(function () { return []; });
      });
    },

    loadStreams: function (account, rawId) {
      var id = String(rawId).replace(/^jf\|/, '');
      var base = String(account.serverUrl || '').replace(/\/+$/, '');
      var tok = encodeURIComponent(account.accessToken);
      return Promise.all([
        jfGet(account, 'Users/' + account.userId + '/Items/' + id).catch(function () { return null; }),
        JellyfinHub.skipSegments(account, id)
      ]).then(function (res) {
        var item = res[0];
        var skipSegments = res[1] || [];
        var sources = (item && item.MediaSources) || [];
        var streams = [];
        var subtitles = [];
        if (!sources.length) {
          streams.push({ addonName: 'Jellyfin · Direct Play', name: 'Jellyfin · Direct Play', label: 'Jellyfin · Direct Play', url: base + '/Videos/' + id + '/stream?static=true&MediaSourceId=' + id + '&api_key=' + tok, quality: 1080, isLocalServer: true });
          streams.push({ addonName: 'Jellyfin · HLS', name: 'Jellyfin · HLS · 1080p', label: 'Jellyfin · HLS · 1080p', url: base + '/Videos/' + id + '/master.m3u8?MediaSourceId=' + id + '&VideoCodec=h264&AudioCodec=aac&api_key=' + tok, quality: 1080, isLocalServer: true });
          return { streams: streams, subtitles: subtitles, skipSegments: skipSegments };
        }
        sources.forEach(function (src) {
          var msId = src.Id || id;
          var sts = src.MediaStreams || [];
          var v = sts.filter(function (x) { return x.Type === 'Video'; })[0];
          var h = (v && v.Height) || 1080;
          var q = h >= 2000 ? 2160 : (h >= 1400 ? 1440 : (h >= 1000 ? 1080 : (h >= 700 ? 720 : 480)));
          var parts = [q >= 2160 ? '4K' : q + 'p'];
          var vr = String((v && (v.VideoRangeType || v.VideoRange)) || '').toLowerCase();
          if (vr.indexOf('dovi') >= 0 || vr.indexOf('dolby') >= 0) parts.push('Dolby Vision');
          else if (vr.indexOf('hdr') >= 0) parts.push('HDR');
          var auds = sts.filter(function (x) { return x.Type === 'Audio'; });
          if (auds.some(function (a) { return /^fr/i.test(a.Language || ''); })) parts.push(auds.length > 1 ? 'MULTI VF' : 'VF');
          if (src.Size) parts.push((src.Size / (1024 * 1024 * 1024)).toFixed(1) + ' Go');
          streams.push({
            addonName: 'Jellyfin · Direct Play',
            name: 'Jellyfin · Direct Play · ' + parts.join(' · '),
            label: 'Jellyfin · Direct Play · ' + parts.join(' · '),
            description: account.name + ' · ' + parts.join(' · '),
            url: base + '/Videos/' + id + '/stream?static=true&MediaSourceId=' + msId + '&api_key=' + tok,
            quality: q,
            isLocalServer: true
          });
          streams.push({
            addonName: 'Jellyfin · HLS',
            name: 'Jellyfin · HLS · 1080p',
            label: 'Jellyfin · HLS · 1080p',
            description: account.name + ' · Repli HLS compatible AVPlay',
            url: base + '/Videos/' + id + '/master.m3u8?MediaSourceId=' + msId + '&VideoCodec=h264&AudioCodec=aac&api_key=' + tok,
            quality: Math.min(q, 1080),
            isLocalServer: true
          });
          sts.filter(function (x) { return x.Type === 'Subtitle'; }).forEach(function (st) {
            var codec = String(st.Codec || 'srt').toLowerCase();
            if ((codec === 'pgssub' || codec === 'dvdsub' || codec === 'vobsub') && !st.IsExternal) return;
            var ext = codec === 'vtt' || codec === 'webvtt' ? 'vtt' : 'srt';
            subtitles.push({
              lang: st.DisplayTitle || st.Language || 'FR',
              url: base + '/Videos/' + id + '/' + msId + '/Subtitles/' + st.Index + '/Stream.' + ext + '?api_key=' + tok
            });
          });
        });
        return { streams: streams, subtitles: subtitles, skipSegments: skipSegments };
      });
    },

    findLinksFor: function (account, title, year, isSeries, season, episode) {
      var wanted = normTitle(title);
      return this.search(account, title).then(function (hits) {
        var match = hits.filter(function (h) {
          return (isSeries ? h.type === 'series' : h.type === 'movie') &&
            normTitle(h.name) === wanted &&
            (!year || !h.year || Math.abs(Number(h.year) - Number(year)) <= 1);
        })[0];
        if (!match) return { streams: [], subtitles: [], skipSegments: [] };
        if (!isSeries) return JellyfinHub.loadStreams(account, match.id);
        return jfGet(account, 'Shows/' + match.id + '/Episodes?userId=' + account.userId).then(function (ed) {
          var ep = ((ed && ed.Items) || []).filter(function (e) { return e.ParentIndexNumber === season && e.IndexNumber === episode; })[0];
          return ep ? JellyfinHub.loadStreams(account, ep.Id) : { streams: [], subtitles: [], skipSegments: [] };
        });
      }).catch(function () { return { streams: [], subtitles: [], skipSegments: [] }; });
    }
  };

  function reportProgress(item, episodeData, posSec, durSec, state) {
    if (!item || !item.mediaKind) return;
    var Store = root.MonCloudiCore.Store;
    var acc = (Store.settings.mediaServerAccounts || []).filter(function (a) { return a.id === item.accountId; })[0];
    if (!acc || !acc.accessToken) return;
    var rawId = String(episodeData || item.id || '').replace(/^(plex|jf)\|/, '');
    if (!rawId) return;
    if (acc.kind === 'PLEX') {
      var base = String(acc._activeUrl || acc.serverUrl).replace(/\/+$/, '');
      var u = base + '/:/timeline?ratingKey=' + encodeURIComponent(rawId) +
        '&key=' + encodeURIComponent('/library/metadata/' + rawId) +
        '&identifier=com.plexapp.plugins.library&state=' + encodeURIComponent(state || 'playing') +
        '&time=' + Math.floor((posSec || 0) * 1000) + '&duration=' + Math.floor((durSec || 0) * 1000);
      fetch(u, { headers: plexHeaders(acc.clientId, acc.accessToken) }).catch(function () {});
    } else if (acc.kind === 'JELLYFIN') {
      var jBase = String(acc.serverUrl || '').replace(/\/+$/, '');
      var epPath = state === 'stopped' ? '/Sessions/Playing/Stopped' : '/Sessions/Playing/Progress';
      fetch(jBase + epPath, {
        method: 'POST',
        headers: { 'Authorization': jfHeader(acc.clientId, acc.accessToken), 'Content-Type': 'application/json' },
        body: JSON.stringify({ ItemId: rawId, PositionTicks: Math.floor((posSec || 0) * 10000000), IsPaused: state === 'paused', PlayMethod: 'DirectPlay' })
      }).catch(function () {});
    }
  }

  var api = {
    PlexClient: PlexClient,
    PlexHub: PlexHub,
    JellyfinClient: JellyfinClient,
    JellyfinHub: JellyfinHub,
    reportProgress: reportProgress,
    plexToItem: plexToItem,
    jfToItem: jfToItem,
    parsePlexMarkers: parsePlexMarkers
  };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  root.MonCloudiMediaServers = api;
})(typeof window !== 'undefined' ? window : globalThis);
