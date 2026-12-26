/* Pure Xtream Codes API helpers shared by the renderer and tests.
   No network access here: the app passes texts in and receives plain data out. */
(function exposeXtreamPolicy(root) {
  'use strict';

  const LIVE_GROUP_FALLBACK = 'Xtream';
  const MAX_ITEMS = 200000;

  function cleanText(value, maxLength) {
    return String(value == null ? '' : value)
      .replace(/[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]/g, '')
      .trim()
      .slice(0, maxLength || 300);
  }

  // "myhost.com:8080" | "http://myhost.com" | "https://host/" -> normalized origin
  // with no trailing slash. Nothing else is accepted.
  function normalizeServerUrl(input) {
    let raw = cleanText(input, 200);
    if (!raw || /\s/.test(raw)) return '';
    if (/^[a-z][a-z0-9+.-]*:\/\//i.test(raw)) {
      if (!/^https?:\/\//i.test(raw)) return ''; // ftp://, javascript:// and friends are never panel addresses
    } else {
      // A bare host or host:port is always plain HTTP in the Xtream world.
      raw = 'http://' + raw;
    }
    let parsed;
    try { parsed = new URL(raw); } catch (_) { return ''; }
    if (!['http:', 'https:'].includes(parsed.protocol)) return '';
    if (!parsed.hostname) return '';
    if (parsed.username || parsed.password) return '';
    const bareHost = parsed.hostname.replace(/^\[|\]$/g, '');
    if (!/^[A-Za-z0-9._-]+$/.test(bareHost) && !parsed.hostname.startsWith('[')) return '';
    // A panel address has no path of its own; drop anything after the host.
    const port = parsed.port ? ':' + parsed.port : '';
    return parsed.protocol + '//' + parsed.hostname + port;
  }

  function serverHost(serverUrl) {
    try { return new URL(serverUrl).host || ''; } catch (_) { return ''; }
  }

  // Stable id for an account so favorites and progress survive restarts.
  function accountFingerprint(serverUrl, username) {
    return String(serverUrl || '') + '|' + String(username || '').toLowerCase();
  }

  function buildPlayerApiUrl(serverUrl, username, password, params = {}) {
    const base = normalizeServerUrl(serverUrl);
    if (!base || !username || !password) return '';
    const query = new URLSearchParams();
    query.set('username', String(username));
    query.set('password', String(password));
    for (const [key, value] of Object.entries(params)) {
      if (value !== undefined && value !== null && String(value) !== '') query.set(key, String(value));
    }
    return base + '/player_api.php?' + query.toString();
  }

  function buildXmltvUrl(serverUrl, username, password) {
    const base = normalizeServerUrl(serverUrl);
    if (!base || !username || !password) return '';
    const query = new URLSearchParams();
    query.set('username', String(username));
    query.set('password', String(password));
    return base + '/xmltv.php?' + query.toString();
  }

  function sanitizeContainerExtension(value, fallback = 'mp4') {
    const ext = String(value == null ? '' : value).toLowerCase().replace(/[^a-z0-9]/g, '').slice(0, 12);
    return ext ? ext : fallback;
  }

  function buildLiveUrls(serverUrl, username, password, streamId, directSource = '') {
    const base = normalizeServerUrl(serverUrl);
    const id = cleanText(streamId, 20).replace(/[^0-9]/g, '');
    if (!base || !username || !password || !id || Number(id) <= 0) return [];
    const creds = encodeURIComponent(String(username)) + '/' + encodeURIComponent(String(password));
    const urls = [];
    const direct = cleanText(directSource, 500);
    if (/^https?:\/\//i.test(direct)) urls.push(direct);
    urls.push(base + '/live/' + creds + '/' + id + '.m3u8');
    urls.push(base + '/live/' + creds + '/' + id + '.ts');
    return [...new Set(urls)].slice(0, 3);
  }

  function buildMovieUrl(serverUrl, username, password, streamId, extension) {
    const base = normalizeServerUrl(serverUrl);
    const id = cleanText(streamId, 20).replace(/[^0-9]/g, '');
    if (!base || !username || !password || !id || Number(id) <= 0) return '';
    const creds = encodeURIComponent(String(username)) + '/' + encodeURIComponent(String(password));
    return base + '/movie/' + creds + '/' + id + '.' + sanitizeContainerExtension(extension);
  }

  function buildEpisodeUrl(serverUrl, username, password, episodeId, extension) {
    const base = normalizeServerUrl(serverUrl);
    const id = cleanText(episodeId, 20).replace(/[^0-9]/g, '');
    if (!base || !username || !password || !id || Number(id) <= 0) return '';
    const creds = encodeURIComponent(String(username)) + '/' + encodeURIComponent(String(password));
    return base + '/series/' + creds + '/' + id + '.' + sanitizeContainerExtension(extension);
  }

  // Xtream answers with JSON text; some panels wrap the body in HTML on errors.
  function parseJsonResponse(text) {
    const raw = String(text || '').trim();
    if (!raw || raw.length > 80 * 1024 * 1024) return { ok: false, kind: 'invalid' };
    if (!/^[{\[]/i.test(raw)) return { ok: false, kind: 'not-json' };
    try {
      const value = JSON.parse(raw);
      if (value === null || typeof value !== 'object') return { ok: false, kind: 'invalid' };
      return { ok: true, value };
    } catch (_) {
      return { ok: false, kind: 'invalid' };
    }
  }

  // Bad credentials usually come back as a short "False"-style body or an empty object.
  function classifyAuthResponse(value, text) {
    if (Array.isArray(value)) return { ok: true };
    if (value && typeof value === 'object') {
      const keys = Object.keys(value);
      if (keys.length === 0) return { ok: false, kind: 'auth' };
      const lower = keys.map(k => k.toLowerCase());
      if (keys.length === 1 && ['false', 'error', 'status'].includes(lower[0]) &&
          /false|invalid|disabled|expired|banned/.test(String(Object.values(value)[0]).toLowerCase())) {
        return { ok: false, kind: 'auth' };
      }
      return { ok: true };
    }
    const body = String(text || '').trim().toLowerCase();
    if (/false|invalid credentials|disabled|expired|banned/.test(body) && body.length < 200) return { ok: false, kind: 'auth' };
    return { ok: false, kind: 'not-json' };
  }

  function categoryMap(categories) {
    const map = new Map();
    if (Array.isArray(categories)) {
      for (const item of categories.slice(0, 5000)) {
        if (!item || typeof item !== 'object') continue;
        const id = cleanText(item.category_id, 20);
        const name = cleanText(item.category_name, 120);
        if (!id || !name) continue;
        map.set(String(id), name);
      }
    }
    return map;
  }

  function categoryName(map, categoryId, fallback) {
    return map.get(String(categoryId || '')) || fallback || LIVE_GROUP_FALLBACK;
  }

  // Live streams -> entries the channel builder understands, plus mirror URLs.
  function normalizeLiveCatalog(categories, streams, maxItems = MAX_ITEMS) {
    const cats = categoryMap(categories);
    const list = Array.isArray(streams) ? streams.slice(0, maxItems) : [];
    const channels = [];
    const seenIds = new Set();
    for (const item of list) {
      if (!item || typeof item !== 'object') continue;
      const streamId = cleanText(item.stream_id, 20).replace(/[^0-9]/g, '');
      const name = cleanText(item.name, 200);
      if (!streamId || !name || seenIds.has(streamId)) continue;
      seenIds.add(streamId);
      channels.push({
        streamId,
        name,
        categoryId: cleanText(item.category_id, 20),
        category: categoryName(cats, item.category_id),
        epgId: cleanText(item.epg_channel_id, 200),
        icon: cleanText(item.stream_icon, 600),
        number: /^\d{1,6}$/.test(String(item.num)) ? Number(item.num) : null,
        archive: item.tv_archive === 1 || item.tv_archive === '1' || item.tv_archive === true,
        archiveDuration: /^\d{1,5}$/.test(String(item.tv_archive_duration)) ? Number(item.tv_archive_duration) : 0,
      });
    }
    return { channels };
  }

  function normalizeVodCatalog(categories, streams, maxItems = MAX_ITEMS) {
    const cats = categoryMap(categories);
    const list = Array.isArray(streams) ? streams.slice(0, maxItems) : [];
    const movies = [];
    const seenIds = new Set();
    for (const item of list) {
      if (!item || typeof item !== 'object') continue;
      const streamId = cleanText(item.stream_id, 20).replace(/[^0-9]/g, '');
      const name = cleanText(item.name, 200);
      if (!streamId || !name || seenIds.has(streamId)) continue;
      seenIds.add(streamId);
      movies.push({
        streamId,
        name,
        categoryId: cleanText(item.category_id, 20),
        category: categoryName(cats, item.category_id),
        poster: cleanText(item.stream_icon || item.cover, 600),
        rating: cleanText(item.rating, 8),
        added: /^\d{1,12}$/.test(String(item.added)) ? Number(item.added) : 0,
        extension: sanitizeContainerExtension(item.container_extension),
      });
    }
    return { movies };
  }

  function normalizeSeriesCatalog(categories, seriesList, maxItems = MAX_ITEMS) {
    const cats = categoryMap(categories);
    const list = Array.isArray(seriesList) ? seriesList.slice(0, maxItems) : [];
    const series = [];
    const seenIds = new Set();
    for (const item of list) {
      if (!item || typeof item !== 'object') continue;
      const seriesId = cleanText(item.series_id, 20).replace(/[^0-9]/g, '');
      const name = cleanText(item.name, 200);
      if (!seriesId || !name || seenIds.has(seriesId)) continue;
      seenIds.add(seriesId);
      series.push({
        seriesId,
        name,
        categoryId: cleanText(item.category_id, 20),
        category: categoryName(cats, item.category_id),
        poster: cleanText(item.cover, 600),
        plot: cleanText(item.plot, 400),
        genre: cleanText(item.genre, 120),
        rating: cleanText(item.rating, 8),
        releaseDate: cleanText(item.releaseDate || item.release_date, 20),
      });
    }
    return { series };
  }

  // get_series_info -> flat season/episode list the app can render and play.
  function normalizeSeriesInfo(info, maxEpisodes = 5000) {
    const episodes = [];
    const bySeason = info && typeof info === 'object' ? info.episodes : null;
    const seasonsRaw = info && Array.isArray(info.seasons) ? info.seasons : [];
    if (bySeason && typeof bySeason === 'object') {
      const seasonNumbers = Object.keys(bySeason).map(n => Number(n)).filter(n => Number.isFinite(n) && n >= 0).sort((a, b) => a - b);
      outer:
      for (const season of seasonNumbers) {
        const list = Array.isArray(bySeason[String(season)]) ? bySeason[String(season)] : [];
        for (const item of list) {
          if (!item || typeof item !== 'object') continue;
          const id = cleanText(item.id, 20).replace(/[^0-9]/g, '');
          if (!id) continue;
          const number = /^\d{1,4}$/.test(String(item.episode_num)) ? Number(item.episode_num) : episodes.length + 1;
          const info2 = item.info && typeof item.info === 'object' ? item.info : {};
          episodes.push({
            season,
            number,
            id,
            title: cleanText(item.title, 200) || ('EP ' + number),
            extension: sanitizeContainerExtension(item.container_extension),
            plot: cleanText(info2.plot || item.plot, 300),
            still: cleanText(info2.movie_image, 600),
          });
          if (episodes.length >= maxEpisodes) break outer;
        }
      }
    }
    const seasons = seasonsRaw
      .filter(item => item && typeof item === 'object')
      .map(item => ({
        season: /^\d{1,3}$/.test(String(item.season_number)) ? Number(item.season_number) : null,
        name: cleanText(item.name, 80),
        episodeCount: /^\d{1,5}$/.test(String(item.episode_count)) ? Number(item.episode_count) : null,
        cover: cleanText(item.cover, 600),
      }))
      .filter(item => item.season !== null);
    const meta = info && typeof info === 'object' && info.info && typeof info.info === 'object' ? info.info : {};
    return {
      seasons,
      episodes,
      plot: cleanText(meta.plot, 600),
      poster: cleanText(meta.cover, 600),
      cast: cleanText(meta.cast, 300),
      genre: cleanText(meta.genre, 120),
      releaseDate: cleanText(meta.releaseDate || meta.release_date, 20),
      episodeRunTime: /^\d{1,4}$/.test(String(meta.episode_run_time)) ? Number(meta.episode_run_time) : 0,
    };
  }

  // A synthetic M3U snapshot of the live list, only for change detection and
  // offline reuse of the app's existing playlist-diff pipeline.
  function liveCatalogToM3u(channels, serverUrl, username, password) {
    const lines = ['#EXTM3U'];
    for (const channel of channels) {
      const urls = buildLiveUrls(serverUrl, username, password, channel.streamId, '');
      if (!urls.length) continue;
      const attrs = [];
      if (channel.epgId) attrs.push('tvg-id="' + channel.epgId.replace(/"/g, '') + '"');
      if (channel.icon) attrs.push('tvg-logo="' + channel.icon.replace(/"/g, '') + '"');
      if (channel.number) attrs.push('ch-number="' + channel.number + '"');
      lines.push((attrs.length ? '#EXTINF:-1 ' + attrs.join(' ') : '#EXTINF:-1') + ',' + channel.name);
      lines.push(urls[0]);
    }
    return lines.join('\n') + '\n';
  }

  // Catch-up (archive): a finished programme plays through the channel's
  // archive window with the usual utc/lutc query. The start is clamped to the
  // advertised archive duration so very old picks fall back to nothing.
  function buildCatchupUrls(serverUrl, username, password, streamId, startEpoch, endEpoch, archiveHours, nowEpoch) {
    const base = normalizeServerUrl(serverUrl);
    const id = cleanText(streamId, 20).replace(/[^0-9]/g, '');
    const start = Math.round(Number(startEpoch));
    const end = Math.round(Number(endEpoch));
    const now = Math.round(Number(nowEpoch) || 0);
    if (!base || !username || !password || !id || Number(id) <= 0) return [];
    if (!Number.isFinite(start) || start <= 0) return [];
    if (!Number.isFinite(now) || now <= 0) return [];
    const hours = Number(archiveHours) > 0 ? Number(archiveHours) : 0;
    const clampedStart = hours > 0 ? Math.max(start, now - Math.floor(hours * 3600)) : start;
    let clampedEnd = Number.isFinite(end) && end > clampedStart ? end : now;
    clampedEnd = Math.min(clampedEnd, now);
    if (clampedEnd - clampedStart < 30) return []; // nothing meaningful left in the archive window
    const creds = encodeURIComponent(String(username)) + '/' + encodeURIComponent(String(password));
    const query = 'utc=' + clampedStart + '&lutc=' + clampedEnd;
    return [
      base + '/live/' + creds + '/' + id + '.m3u8?' + query,
      base + '/live/' + creds + '/' + id + '.ts?' + query,
    ];
  }

  // Session-only key for a catch-up playback; never persisted.
  function catchupChannelKey(accountId, streamId, startEpoch, endEpoch) {
    return 'xtcu:' + String(accountId) + ':' + String(streamId) + ':' +
      Math.round(Number(startEpoch) || 0) + ':' + Math.round(Number(endEpoch) || 0);
  }

  function parseCatchupChannelKey(key) {
    const parts = String(key || '').split(':');
    if (parts.length !== 5 || parts[0] !== 'xtcu') return null;
    if (!/^xt_[0-9a-z]{3,14}$/.test(parts[1])) return null;
    if (!/^[0-9]{1,12}$/.test(parts[2]) || Number(parts[2]) <= 0) return null;
    if (!/^[0-9]{1,12}$/.test(parts[3]) || !/^[0-9]{1,12}$/.test(parts[4])) return null;
    return { accountId: parts[1], streamId: parts[2], startEpoch: Number(parts[3]), endEpoch: Number(parts[4]) };
  }

  // Favorites/recents/restart keep working for on-demand items because the
  // channel object is rebuilt from a stable key.
  function vodChannelKey(accountId, kind, itemId) {
    return 'xtvod:' + String(accountId) + ':' + (kind === 'series' ? 's' : 'm') + String(itemId);
  }

  function parseVodChannelKey(key) {
    const raw = String(key || '');
    if (!raw.startsWith('xtvod:')) return null;
    const parts = raw.split(':');
    if (parts.length !== 3) return null;
    const kindChar = parts[2].charAt(0);
    const kind = kindChar === 'm' ? 'movie' : kindChar === 's' ? 'series' : '';
    if (!kind || !/^xt_[0-9a-z]{3,14}$/.test(parts[1])) return null;
    const itemId = parts[2].slice(1);
    if (!/^[0-9]{1,12}$/.test(itemId) || Number(itemId) <= 0) return null;
    return { accountId: parts[1], kind, itemId };
  }

  const api = Object.freeze({
    LIVE_GROUP_FALLBACK,
    normalizeServerUrl,
    serverHost,
    accountFingerprint,
    buildPlayerApiUrl,
    buildXmltvUrl,
    sanitizeContainerExtension,
    buildLiveUrls,
    buildMovieUrl,
    buildEpisodeUrl,
    buildCatchupUrls,
    catchupChannelKey,
    parseCatchupChannelKey,
    parseJsonResponse,
    classifyAuthResponse,
    categoryMap,
    categoryName,
    normalizeLiveCatalog,
    normalizeVodCatalog,
    normalizeSeriesCatalog,
    normalizeSeriesInfo,
    liveCatalogToM3u,
    vodChannelKey,
    parseVodChannelKey,
  });
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  root.XtreamPolicy = api;
})(typeof window !== 'undefined' ? window : globalThis);
