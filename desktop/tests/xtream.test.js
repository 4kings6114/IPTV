const test = require('node:test');
const assert = require('node:assert/strict');
const path = require('node:path');
const xtream = require('../renderer/xtream');
const { createRemoteTextFetcher, validateRemoteUrl, clampTimeout, clampMaxBytes, isGzipBuffer } = require('../remote-fetch');
const zlib = require('node:zlib');

// ---------------------------------------------------------------------------
// xtream.js — pure helpers
// ---------------------------------------------------------------------------

test('normalizeServerUrl accepts bare hosts, ports and both schemes', () => {
  assert.equal(xtream.normalizeServerUrl('myhost.com:8080'), 'http://myhost.com:8080');
  assert.equal(xtream.normalizeServerUrl('http://myhost.com:8080/'), 'http://myhost.com:8080');
  assert.equal(xtream.normalizeServerUrl('https://MyHost.com/panel.php'), 'https://myhost.com');
  assert.equal(xtream.normalizeServerUrl(' myhost.com '), 'http://myhost.com');
});

test('normalizeServerUrl rejects malformed or hostile input', () => {
  assert.equal(xtream.normalizeServerUrl(''), '');
  assert.equal(xtream.normalizeServerUrl('not a url'), '');
  assert.equal(xtream.normalizeServerUrl('ftp://host'), '');
  assert.equal(xtream.normalizeServerUrl('javascript:alert(1)'), '');
  assert.equal(xtream.normalizeServerUrl('http://user:pass@host:8080'), '');
  assert.equal(xtream.normalizeServerUrl('http://host/some space'), '');
});

test('player API and xmltv URLs carry urlencoded credentials', () => {
  const url = xtream.buildPlayerApiUrl('http://host:8080', 'ali@x.com', 'p&=1', { action: 'get_live_streams' });
  assert.match(url, /^http:\/\/host:8080\/player_api\.php\?username=ali%40x\.com&password=p%26%3D1&action=get_live_streams$/);
  assert.match(xtream.buildXmltvUrl('http://host:8080', 'u', 'p'), /^http:\/\/host:8080\/xmltv\.php\?username=u&password=p$/);
  assert.equal(xtream.buildPlayerApiUrl('', 'u', 'p'), '');
  assert.equal(xtream.buildXmltvUrl('http://host', '', 'p'), '');
});

test('live stream gets an HLS url first and a TS mirror second', () => {
  const urls = xtream.buildLiveUrls('http://host:8080', 'u', 'p', 12345, '');
  assert.deepEqual(urls, ['http://host:8080/live/u/p/12345.m3u8', 'http://host:8080/live/u/p/12345.ts']);
  // A direct source replaces the first mirror only when it is a real URL.
  const withDirect = xtream.buildLiveUrls('http://host:8080', 'u', 'p', 1, 'http://cdn.host/live/token.ts');
  assert.equal(withDirect[0], 'http://cdn.host/live/token.ts');
  assert.equal(withDirect.length, 3);
  const withBadDirect = xtream.buildLiveUrls('http://host:8080', 'u', 'p', 1, 'not a url');
  assert.deepEqual(withBadDirect, ['http://host:8080/live/u/p/1.m3u8', 'http://host:8080/live/u/p/1.ts']);
  assert.deepEqual(xtream.buildLiveUrls('http://host', 'u', 'p', 'abc'), []);
});

test('movie and episode URLs use a sanitized container extension', () => {
  assert.equal(xtream.buildMovieUrl('http://host:8080', 'u', 'p', 77, 'mkv'), 'http://host:8080/movie/u/p/77.mkv');
  assert.equal(xtream.buildMovieUrl('http://host:8080', 'u', 'p', 77, ''), 'http://host:8080/movie/u/p/77.mp4');
  assert.equal(xtream.buildMovieUrl('http://host:8080', 'u', 'p', 77, '../../etc/passwd'), 'http://host:8080/movie/u/p/77.etcpasswd');
  assert.equal(xtream.buildEpisodeUrl('http://host:8080', 'u', 'p', 9, 'MP4'), 'http://host:8080/series/u/p/9.mp4');
  assert.equal(xtream.buildEpisodeUrl('http://host:8080', 'u', 'p', 0, 'mp4'), '');
});

test('JSON responses and auth answers are classified', () => {
  assert.deepEqual(xtream.parseJsonResponse('[1,2]'), { ok: true, value: [1, 2] });
  assert.equal(xtream.parseJsonResponse('').ok, false);
  assert.equal(xtream.parseJsonResponse('<html>error</html>').kind, 'not-json');
  assert.equal(xtream.classifyAuthResponse([]).ok, true);
  assert.deepEqual(xtream.classifyAuthResponse({}), { ok: false, kind: 'auth' });
  assert.deepEqual(xtream.classifyAuthResponse({ error: 'Invalid credentials' }), { ok: false, kind: 'auth' });
  assert.equal(xtream.classifyAuthResponse({ user_info: { username: 'u' } }).ok, true);
  assert.equal(xtream.classifyAuthResponse({ error: false, user_info: {} }).ok, true);
});

test('live catalog normalization keeps one entry per stream with category names', () => {
  const result = xtream.normalizeLiveCatalog(
    [{ category_id: '1', category_name: ' sport HD ' }, { category_id: '2', category_name: 'فیلم' }],
    [
      { stream_id: 10, name: ' SS Sport 1 ', category_id: '1', epg_channel_id: 'ss1.tv', stream_icon: 'http://i/1.png', num: 5, tv_archive: 1 },
      { stream_id: 10, name: 'duplicate', category_id: '1' },
      { stream_id: 11, name: 'Cinema', category_id: '9' },
      { name: 'no id' },
    ],
  );
  assert.equal(result.channels.length, 2);
  assert.deepEqual(result.channels[0], {
    streamId: '10', name: 'SS Sport 1', categoryId: '1', category: 'sport HD',
    epgId: 'ss1.tv', icon: 'http://i/1.png', number: 5, archive: true, archiveDuration: 0,
  });
  assert.equal(result.channels[1].category, 'Xtream');
});

test('vod and series catalogs are normalized with posters and categories', () => {
  const cats = [{ category_id: '3', category_name: 'Action' }];
  const vod = xtream.normalizeVodCatalog(cats, [
    { stream_id: 500, name: 'Movie A', category_id: '3', stream_icon: 'http://p/a.jpg', rating: '8.4', container_extension: 'mkv' },
    { stream_id: 500, name: 'dup' },
    { stream_id: 501, name: 'Movie B' },
  ]);
  assert.equal(vod.movies.length, 2);
  assert.deepEqual(vod.movies[0], {
    streamId: '500', name: 'Movie A', categoryId: '3', category: 'Action',
    poster: 'http://p/a.jpg', rating: '8.4', added: 0, extension: 'mkv',
  });
  assert.equal(vod.movies[1].extension, 'mp4');

  const series = xtream.normalizeSeriesCatalog(cats, [
    { series_id: 42, name: 'Show', category_id: '3', cover: 'http://p/s.jpg', plot: ' long plot ', genre: 'Drama', releaseDate: '2024-01-01' },
  ]);
  assert.equal(series.series[0].plot, 'long plot');
  assert.equal(series.series[0].category, 'Action');
});

test('series info becomes a flat sorted episode list', () => {
  const info = {
    seasons: [
      { season_number: 1, name: 'S1', episode_count: 2 },
      { season_number: '2', name: 'S2', episode_count: 1 },
    ],
    episodes: {
      2: [{ id: 900, episode_num: 1, title: 'Premiere', container_extension: 'mp4', info: { plot: 'first' } }],
      1: [{ id: 100, episode_num: 2, title: 'Finale' }, { id: 101, episode_num: 1, title: 'Pilot', container_extension: '' }],
    },
    info: { plot: 'main plot', cover: 'http://p/cover.jpg', episode_run_time: 45 },
  };
  const result = xtream.normalizeSeriesInfo(info);
  assert.deepEqual(result.seasons.map(s => s.season), [1, 2]);
  assert.equal(result.episodes.length, 3);
  // Seasons are walked in order: all of season 1 before season 2.
  assert.deepEqual(result.episodes.map(e => e.season), [1, 1, 2]);
  assert.equal(result.episodes[2].extension, 'mp4');
  assert.equal(result.episodes[2].plot, 'first');
  assert.equal(result.plot, 'main plot');
  assert.equal(result.episodeRunTime, 45);
  assert.equal(xtream.normalizeSeriesInfo(null).episodes.length, 0);
  assert.equal(xtream.normalizeSeriesInfo({ episodes: { 1: [{ title: 'no id' }] } }).episodes.length, 0);
});

test('synthetic M3U snapshot lists one url per channel with guide attributes', () => {
  const channels = xtream.normalizeLiveCatalog(
    [{ category_id: '1', category_name: 'News' }],
    [{ stream_id: 1, name: 'News HD', category_id: '1', epg_channel_id: 'news.tv', stream_icon: 'http://i/n.png', num: 3 }],
  ).channels;
  const text = xtream.liveCatalogToM3u(channels, 'http://host:8080', 'u', 'p');
  const lines = text.split('\n');
  assert.equal(lines[0], '#EXTM3U');
  assert.match(lines[1], /tvg-id="news\.tv" tvg-logo="http:\/\/i\/n\.png" ch-number="3",News HD$/);
  assert.equal(lines[2], 'http://host:8080/live/u/p/1.m3u8');
  assert.equal(lines[3], '');
});

test('VOD channel keys round-trip and reject forged input', () => {
  const key = xtream.vodChannelKey('xt_1a2b3', 'movie', 555);
  assert.equal(key, 'xtvod:xt_1a2b3:m555');
  assert.deepEqual(xtream.parseVodChannelKey(key), { accountId: 'xt_1a2b3', kind: 'movie', itemId: '555' });
  assert.deepEqual(xtream.parseVodChannelKey(xtream.vodChannelKey('xt_1a2b3', 'series', 9)), { accountId: 'xt_1a2b3', kind: 'series', itemId: '9' });
  assert.equal(xtream.parseVodChannelKey('xtvod:xt_1a2b3:m555#extra'), null);
  assert.equal(xtream.parseVodChannelKey('xtvod:xt_1a2b3:x555'), null);
  assert.equal(xtream.parseVodChannelKey('xtvod:bad:m555'), null);
  assert.equal(xtream.parseVodChannelKey('xtvod:xt_1a2b3:m<script>'), null);
});

// ---------------------------------------------------------------------------
// remote-fetch.js — bounded main-process fetching
// ---------------------------------------------------------------------------

function makeStreamResponse(text, { status = 200, headers = {} } = {}) {
  const encoder = new TextEncoder();
  const stream = new ReadableStream({
    start(controller) {
      controller.enqueue(encoder.encode(text));
      controller.close();
    },
  });
  return {
    ok: status >= 200 && status < 300,
    status,
    body: stream,
    headers: { get: (name) => headers[name.toLowerCase()] || null },
    text: async () => text,
  };
}

test('remote fetch validates URLs before any request', async () => {
  const fetcher = createRemoteTextFetcher({ fetchImpl: async () => { throw new Error('should not be called'); } });
  assert.equal((await fetcher.fetchRemoteText({ url: 'ftp://host/file' })).kind, 'invalid-request');
  assert.equal((await fetcher.fetchRemoteText({ url: 'http://u:p@host/x' })).kind, 'invalid-request');
  assert.equal((await fetcher.fetchRemoteText({ url: 'http://ho st/x' })).kind, 'invalid-request');
  assert.equal((await fetcher.fetchRemoteText({ url: '' })).kind, 'invalid-request');
});

test('remote fetch reads a bounded JSON body', async () => {
  const fetcher = createRemoteTextFetcher({ fetchImpl: async (url) => makeStreamResponse('[{"a":1}]', { headers: { 'content-type': 'application/json' } }) });
  const result = await fetcher.fetchRemoteText({ url: 'http://host:8080/player_api.php?x=1', timeoutMs: 5000 });
  assert.equal(result.ok, true);
  assert.equal(result.text, '[{"a":1}]');
  assert.equal(result.decompressed, false);
});

test('remote fetch stops at the byte cap', async () => {
  const fetcher = createRemoteTextFetcher({ fetchImpl: async () => makeStreamResponse('x'.repeat(10000)) });
  const result = await fetcher.fetchRemoteText({ url: 'http://host/big.txt', maxBytes: 1000 });
  assert.equal(result.ok, false);
  assert.equal(result.kind, 'too-large');
});

test('remote fetch gunzips a gzip body by magic bytes', async () => {
  const gz = zlib.gzipSync(Buffer.from('<tv generator-info-name="x"><channel id="a"/></tv>'));
  const fetcher = createRemoteTextFetcher({
    fetchImpl: async () => ({
      ok: true,
      status: 200,
      body: new ReadableStream({
        start(controller) { controller.enqueue(gz); controller.close(); },
      }),
      headers: { get: () => null },
      text: async () => { throw new Error('stream path expected'); },
    }),
  });
  const result = await fetcher.fetchRemoteText({ url: 'http://host/xmltv.php?u=1' });
  assert.equal(result.ok, true);
  assert.equal(result.decompressed, true);
  assert.match(result.text, /^<tv /);
});

test('remote fetch follows a bounded redirect chain and stops bad hops', async () => {
  let calls = [];
  const fetcher = createRemoteTextFetcher({
    fetchImpl: async (url) => {
      calls.push(url);
      if (calls.length === 1) return makeStreamResponse('', { status: 302, headers: { location: 'http://host/next' } });
      return makeStreamResponse('done');
    },
  });
  const good = await fetcher.fetchRemoteText({ url: 'http://host/start' });
  assert.equal(good.ok, true);
  assert.equal(good.text, 'done');
  assert.deepEqual(calls, ['http://host/start', 'http://host/next']);
});

test('remote fetch rejects a redirect to a non-http scheme', async () => {
  const fetcher = createRemoteTextFetcher({
    fetchImpl: async () => makeStreamResponse('', { status: 302, headers: { location: 'file:///etc/passwd' } }),
  });
  const result = await fetcher.fetchRemoteText({ url: 'http://host/start' });
  assert.equal(result.ok, false);
  assert.equal(result.kind, 'redirect');
});

test('remote fetch maps http status and network failures', async () => {
  const fetcher = createRemoteTextFetcher({ fetchImpl: async () => makeStreamResponse('nope', { status: 403 }) });
  const http = await fetcher.fetchRemoteText({ url: 'http://host/x' });
  assert.equal(http.ok, false);
  assert.equal(http.kind, 'http');
  assert.equal(http.statusCode, 403);

  const failer = createRemoteTextFetcher({
    fetchImpl: async () => { const e = new Error('boom'); e.code = 'ENOTFOUND'; throw e; },
  });
  const dns = await failer.fetchRemoteText({ url: 'http://missing.host/x' });
  assert.equal(dns.kind, 'dns');
});

test('timeout and size clamps stay inside sane bounds', () => {
  assert.equal(clampTimeout(1), 2000);
  assert.equal(clampTimeout(999999), 120000);
  assert.equal(clampTimeout(undefined), 20000);
  assert.equal(clampMaxBytes(1), 1024);
  assert.equal(clampMaxBytes(0), 1024);
  assert.equal(clampMaxBytes(10 * 1024 * 1024 * 1024), 64 * 1024 * 1024);
  assert.equal(validateRemoteUrl('http://[::1]:8080/x').ok, true);
  assert.equal(isGzipBuffer(Buffer.from([0x1f, 0x8b, 0x08])), true);
  assert.equal(isGzipBuffer(Buffer.from('<tv>')), false);
});
