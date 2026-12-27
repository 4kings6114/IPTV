const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const vm = require('node:vm');
const { PassThrough } = require('node:stream');

const globalSearch = require('../renderer/global-search-policy');
const recordingPolicy = require('../renderer/recording-policy');
const enginePolicy = require('../renderer/playback-engine-policy');
const xtream = require('../renderer/xtream');
const { createStreamRecorder, parseMediaPlaylist, clampDurationSec, clampBytes, timestampForFile } = require('../stream-recorder');
const packageJson = require('../package.json');

const read = file => fs.readFileSync(path.resolve(__dirname, '..', file), 'utf8').replace(/\r\n/g, '\n');
const app = read('renderer/app.js');
const html = read('renderer/index.html');
const main = read('main.js');
const preload = read('preload.js');

function extractBlock(from, to) {
  const start = app.indexOf(from);
  assert.notEqual(start, -1, `missing marker: ${from}`);
  const end = app.indexOf(to, start);
  assert.notEqual(end, -1, `missing end marker: ${to}`);
  return app.slice(start, end);
}

// ---------------------------------------------------------------------------
// packaged application
// ---------------------------------------------------------------------------

test('packaged app includes the stream recorder required at startup', () => {
  assert.match(main, /require\('\.\/stream-recorder'\)/);
  assert.ok(packageJson.build.files.includes('stream-recorder.js'),
    'main.js requires stream-recorder.js, so electron-builder must include it');
});

// ---------------------------------------------------------------------------
// global-search-policy
// ---------------------------------------------------------------------------

test('global search scores exact, prefix, substring and fuzzy matches in order', () => {
  const items = [
    { key: 'a', name: 'BBC News', group: 'UK' },
    { key: 'b', name: 'BBC World', group: 'UK' },
    { key: 'c', name: 'CNN International', group: 'US' },
    { key: 'd', name: 'BBC', group: 'Radio' },
  ];
  const results = globalSearch.searchItems(items, 'bbc', { normalize: v => v.toLowerCase() });
  assert.deepEqual(results.map(r => r.key), ['d', 'a', 'b']); // exact, then prefix, then prefix
  const fuzzy = globalSearch.searchItems(items, 'bbbc', { normalize: v => v.toLowerCase(), fuzzy: (q, hay) => hay.toLowerCase().includes('bbc') });
  // All three BBC entries score the same through the fuzzy path, so the
  // original input order breaks the tie.
  assert.deepEqual(fuzzy.map(r => r.key), ['a', 'b', 'd']);
});

test('global search needs two characters and respects the limit', () => {
  const items = [{ key: 'a', name: 'Alpha', group: '' }];
  assert.deepEqual(globalSearch.searchItems(items, 'a', { normalize: v => v.toLowerCase() }), []);
  assert.equal(globalSearch.searchItems(items, 'al', { normalize: v => v.toLowerCase() }).length, 1);
  const many = Array.from({ length: 30 }, (_, i) => ({ key: String(i), name: `Alpha ${i}`, group: '' }));
  assert.equal(globalSearch.searchItems(many, 'alpha', { normalize: v => v.toLowerCase() }).length, globalSearch.MAX_PER_SECTION);
  assert.deepEqual(globalSearch.searchItems(items, 'zzz', { normalize: v => v.toLowerCase() }), []);
});

test('global search dedupes by key keeping the first occurrence', () => {
  const items = [{ key: 'x', name: 'One' }, { key: 'x', name: 'Two' }, { key: 'y', name: 'Three' }];
  assert.deepEqual(globalSearch.dedupeByKey(items).map(i => i.name), ['One', 'Three']);
});

// ---------------------------------------------------------------------------
// catch-up URLs
// ---------------------------------------------------------------------------

test('catch-up urls clamp to the archive window and carry utc/lutc', () => {
  const now = 1_800_000_000;
  const urls = xtream.buildCatchupUrls('http://host:8080', 'u', 'p', 42, now - 3600, now - 600, 24, now);
  assert.equal(urls.length, 2);
  assert.match(urls[0], /^http:\/\/host:8080\/live\/u\/p\/42\.m3u8\?utc=1799996400&lutc=1799999400$/);
  assert.match(urls[1], /\.ts\?utc=1799996400&lutc=1799999400$/);
  // A start older than the archive is clamped forward; the end follows.
  const clamped = xtream.buildCatchupUrls('http://host:8080', 'u', 'p', 42, now - 40 * 3600, now - 35 * 3600, 24, now);
  const params = new URL(clamped[0]).searchParams;
  assert.equal(Number(params.get('utc')), now - 24 * 3600); // start clamped to the archive edge
  assert.equal(Number(params.get('lutc')), now); // the requested end fell outside; record to now
  // A window shorter than 30 seconds is useless -> no urls.
  assert.deepEqual(xtream.buildCatchupUrls('http://host:8080', 'u', 'p', 42, now - 15, now - 5, 24, now), []);
  assert.deepEqual(xtream.buildCatchupUrls('http://host:8080', 'u', 'p', 42, now - 100, now - 20, 24, now).length, 2);
  assert.deepEqual(xtream.buildCatchupUrls('http://host:8080', 'u', 'p', 0, now - 3600, now - 600, 24, now), []);
  assert.deepEqual(xtream.buildCatchupUrls('', 'u', 'p', 42, now - 3600, now - 600, 24, now), []);
});

test('catch-up channel keys round-trip and reject forged input', () => {
  const key = xtream.catchupChannelKey('xt_1a2b3', 42, 1_800_000_000, 1_800_060_000);
  assert.equal(key, 'xtcu:xt_1a2b3:42:1800000000:1800060000');
  assert.deepEqual(xtream.parseCatchupChannelKey(key), { accountId: 'xt_1a2b3', streamId: '42', startEpoch: 1800000000, endEpoch: 1800060000 });
  assert.equal(xtream.parseCatchupChannelKey('xtcu:xt_1a2b3:42:abc:1'), null);
  assert.equal(xtream.parseCatchupChannelKey('xtcu:bad:42:1:2'), null);
  assert.equal(xtream.parseCatchupChannelKey('xtcu:xt_1a2b3:0:1:2'), null);
  assert.equal(xtream.parseCatchupChannelKey('xtvod:xt_1a2b3:m1'), null);
});

// ---------------------------------------------------------------------------
// recording policy
// ---------------------------------------------------------------------------

test('recording picks a direct mirror over an HLS playlist and rejects junk', () => {
  const channel = { sources: [
    { url: 'http://host/live/1.m3u8?utc=1&lutc=2' },
    { url: 'http://host/live/1.ts' },
    { url: 'not a url' },
  ] };
  const pick = recordingPolicy.pickRecordingSource(channel);
  assert.equal(pick.index, 1);
  assert.equal(pick.kind, 'direct');
  assert.equal(recordingPolicy.pickRecordingSource({ sources: [{ url: 'ftp://x' }] }), null);
  assert.equal(recordingPolicy.pickRecordingSource({ sources: [] }), null);
  assert.equal(recordingPolicy.recordingUrlKind('http://host/movie.mp4'), 'direct');
  assert.equal(recordingPolicy.recordingUrlKind('http://host/live/1.m3u8'), 'hls');
  assert.equal(recordingPolicy.recordingUrlKind('http://host/live/1.m3u8?token=a'), 'hls');
  assert.equal(recordingPolicy.recordingUrlKind('file:///etc/passwd'), '');
  assert.equal(recordingPolicy.recordingUrlKind('http://ho st/x'), '');
});

test('recording file names are safe on Windows', () => {
  assert.equal(recordingPolicy.sanitizeRecordingName('SS Sport 1 HD'), 'SS Sport 1 HD');
  assert.equal(recordingPolicy.sanitizeRecordingName('  A/B:C*D?E"F<G>H|I  '), 'A B C D E F G H I');
  assert.equal(recordingPolicy.sanitizeRecordingName('bad\nname'), 'bad name');
  assert.equal(recordingPolicy.sanitizeRecordingName('...'), 'recording');
  assert.equal(recordingPolicy.sanitizeRecordingName('x'.repeat(100)).length, 60);
  assert.equal(recordingPolicy.sanitizeRecordingName('name.'), 'name');
});

test('scheduled recording decisions ride on reminder windows', () => {
  const start = 1_000_000;
  const reminder = { id: 'r1', record: true, startMs: start, stopMs: start + 3600_000 };
  assert.equal(recordingPolicy.shouldAutoStartRecording(reminder, start), true);
  assert.equal(recordingPolicy.shouldAutoStartRecording(reminder, start + 3560_000), true);
  assert.equal(recordingPolicy.shouldAutoStartRecording(reminder, start + 3580_000), false); // less than 30s left
  assert.equal(recordingPolicy.shouldAutoStartRecording(reminder, start - 1), false);
  assert.equal(recordingPolicy.shouldAutoStartRecording({ ...reminder, record: false }, start), false);
  assert.equal(recordingPolicy.shouldAutoStopRecording(reminder, start + 3600_000 + 5000), true);
  assert.equal(recordingPolicy.shouldAutoStopRecording(reminder, start + 3600_000 + 4000), false);
  assert.equal(recordingPolicy.scheduledRecordingDurationSec(reminder, start), 3630);
  const longProgramme = { ...reminder, stopMs: start + 5 * 3600_000 };
  assert.equal(recordingPolicy.scheduledRecordingDurationSec(longProgramme, start), 5 * 3600 + 30);
  assert.ok(recordingPolicy.scheduledRecordingDurationSec(longProgramme, start) > recordingPolicy.MAX_DURATION_SEC);
  assert.equal(recordingPolicy.canRecordWholeReminder(longProgramme), false);
  const fourHourProgramme = { ...reminder, stopMs: start + 4 * 3600_000 };
  assert.equal(recordingPolicy.canRecordWholeReminder(fourHourProgramme), true);
  assert.equal(recordingPolicy.canRecordWholeReminder({ ...longProgramme, startMs: start + 3600_000 }), true);
  assert.equal(recordingPolicy.canRecordWholeReminder({ ...longProgramme, startMs: start + 3600_000, stopMs: start + 6 * 3600_000 }), false);
  assert.equal(recordingPolicy.scheduledRecordingDurationSec(fourHourProgramme, start), 4 * 3600 + 30);
  assert.equal(recordingPolicy.formatRecordingDuration(3661), '1:01:01');
  assert.equal(recordingPolicy.formatRecordingDuration(61), '01:01');
  assert.equal(recordingPolicy.formatRecordingDuration(0), '00:00');
});

// ---------------------------------------------------------------------------
// engine selection: direct files the browser cannot demux
// ---------------------------------------------------------------------------

test('mkv and ts files start libVLC directly, mp4 and playlists do not', () => {
  assert.equal(enginePolicy.directFilePrefersLibVlc('http://host/movie/u/p/9.mkv'), true);
  assert.equal(enginePolicy.directFilePrefersLibVlc('http://host/live/1.ts'), true);
  assert.equal(enginePolicy.directFilePrefersLibVlc('http://host/movie/u/p/9.mkv?token=x'), true);
  assert.equal(enginePolicy.directFilePrefersLibVlc('http://host/movie/u/p/9.mp4'), false);
  assert.equal(enginePolicy.directFilePrefersLibVlc('http://host/live/1.m3u8'), false);
  assert.equal(enginePolicy.directFilePrefersLibVlc('http://host/live/1.m3u8?utc=1'), false);
  assert.equal(enginePolicy.directFilePrefersLibVlc('udp://@1.2.3.4:1234'), false);
});

test('engine selection keeps old behaviour and honours the direct-file flag', () => {
  assert.equal(enginePolicy.selectInitialEngine({ isHls: true, hlsSupported: true, libVlcAvailable: true }), 'hls.js');
  assert.equal(enginePolicy.selectInitialEngine({ forceNativeFallback: true, directFileNeedsVlc: true, libVlcAvailable: true }), 'html5-native');
  assert.equal(enginePolicy.selectInitialEngine({ directFileNeedsVlc: true, libVlcAvailable: true, isHls: false }), 'libvlc');
  assert.equal(enginePolicy.selectInitialEngine({ directFileNeedsVlc: true, libVlcAvailable: false, isHls: false }), 'html5-native');
  assert.equal(enginePolicy.selectInitialEngine({ directFileNeedsVlc: true, libVlcAvailable: true, preference: 'browser', isHls: false }), 'html5-native');
});

// ---------------------------------------------------------------------------
// stream recorder
// ---------------------------------------------------------------------------

function makeRecorderHarness() {
  return { written: {} };
}

test('media playlist parser extracts ordered segments and blockers', () => {
  const playlist = parseMediaPlaylist([
    '#EXTM3U',
    '#EXT-X-TARGETDURATION:6',
    '#EXT-X-KEY:METHOD=AES-128,URI="k.key"',
    '#EXTINF:6.0,',
    'seg1.ts',
    '#EXTINF:6.0,',
    'seg2.ts',
    '#EXT-X-ENDLIST',
  ].join('\n'), 'http://host/live/1.m3u8');
  assert.equal(playlist.encrypted, true);
  assert.equal(playlist.ended, true);
  assert.equal(playlist.targetDuration, 6);
  assert.deepEqual(playlist.segments.map(s => s.url), ['http://host/live/seg1.ts', 'http://host/live/seg2.ts']);

  const clean = parseMediaPlaylist(['#EXTM3U', '#EXT-X-TARGETDURATION:4', '#EXTINF:4,', 'http://cdn/0.ts', '#EXTINF:4,', '/abs/1.ts'].join('\n'), 'http://host/live/1.m3u8');
  assert.equal(clean.encrypted, false);
  assert.deepEqual(clean.segments.map(s => s.url), ['http://cdn/0.ts', 'http://host/abs/1.ts']);

  const fmp4 = parseMediaPlaylist(['#EXTM3U', '#EXT-X-MAP:URI="init.mp4"', '#EXTINF:4,', '0.m4s'].join('\n'), 'http://host/live/1.m3u8');
  assert.equal(fmp4.fmp4, true);
});

test('the recorder writes a direct stream to a file and completes with it', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rec-'));
  const fetchImpl = async () => ({
    ok: true,
    status: 200,
    body: new ReadableStream({
      start(c) {
        for (let i = 0; i < 5; i++) c.enqueue(Buffer.from(`chunk${i}`));
        c.close();
      },
    }),
    headers: { get: () => null },
  });
  const recorder = createStreamRecorder({ fetchImpl, now: () => Date.now() });
  const start = await recorder.start({ url: 'http://host/live/1.ts', directory: dir, fileNameStem: 'Test/Channel:*', maxDurationSec: 3600 });
  assert.equal(start.ok, true);
  assert.match(start.file, /Test Channel.*\.ts$/);
  for (let i = 0; i < 200 && recorder.status().active; i++) await new Promise(r => setTimeout(r, 10));
  const status = recorder.status();
  assert.equal(status.active, false);
  assert.equal(status.lastSummary.reason, 'completed');
  assert.equal(status.lastSummary.bytes, 30);
  assert.equal(fs.readFileSync(start.file, 'utf8'), 'chunk0chunk1chunk2chunk3chunk4');
  assert.equal((await recorder.stop()).ok, false); // nothing active any more
});

test('stopping mid-stream ends the recording with a user summary', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rec-stop-'));
  let streamController = null;
  const fetchImpl = async () => ({
    ok: true,
    status: 200,
    body: new ReadableStream({
      start(c) { streamController = c; c.enqueue(Buffer.from('first')); },
    }),
    headers: { get: () => null },
  });
  const recorder = createStreamRecorder({ fetchImpl, now: () => Date.now() });
  const start = await recorder.start({ url: 'http://host/live/2.ts', directory: dir, fileNameStem: 'Live', maxDurationSec: 3600 });
  for (let i = 0; i < 100 && recorder.status().bytes < 5; i++) await new Promise(r => setTimeout(r, 10));
  const summary = await recorder.stop('user');
  assert.equal(summary.ok, true);
  assert.equal(summary.reason, 'user');
  assert.equal(summary.bytes, 5);
  assert.equal(fs.readFileSync(start.file, 'utf8'), 'first');
  // A later status keeps the summary instead of dropping it.
  assert.equal(recorder.status().lastSummary.reason, 'user');
});

test('the recorder writes an HLS stream by polling playlists in order', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rec-hls-'));
  let polls = 0;
  const segments = ['http://cdn/a.ts', 'http://cdn/b.ts', 'http://cdn/c.ts'];
  const fetchImpl = async (url) => {
    if (url === 'http://host/live/1.m3u8') {
      polls += 1;
      const done = polls >= 3;
      const lines = ['#EXTM3U', '#EXT-X-TARGETDURATION:2'];
      const upto = done ? segments.length : Math.min(polls, 2);
      for (let i = 0; i < upto; i++) lines.push('#EXTINF:2,', segments[i]);
      if (done) lines.push('#EXT-X-ENDLIST');
      return { ok: true, status: 200, text: () => Promise.resolve(lines.join('\n')), headers: { get: () => null } };
    }
    const index = segments.indexOf(url);
    return { ok: true, status: 200, body: new ReadableStream({ start(c) { c.enqueue(Buffer.from(`SEG${index}`)); c.close(); } }), headers: { get: () => null } };
  };
  const recorder = createStreamRecorder({ fetchImpl, delay: () => new Promise(r => setTimeout(r, 5)), now: () => Date.now() });
  const start = await recorder.start({ url: 'http://host/live/1.m3u8', directory: dir, fileNameStem: 'Show', maxDurationSec: 3600 });
  assert.equal(start.ok, true);
  for (let i = 0; i < 300 && recorder.status().active; i++) await new Promise(r => setTimeout(r, 10));
  const status = recorder.status();
  assert.equal(status.active, false);
  assert.equal(status.lastSummary.reason, 'completed');
  assert.equal(fs.readFileSync(start.file, 'utf8'), 'SEG0SEG1SEG2');
});

test('the recorder refuses encrypted playlists, bad urls and stops at the duration cap', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rec-bad-'));
  const recorder = createStreamRecorder({ fetchImpl: async () => ({ ok: false, status: 403, headers: { get: () => null } }), now: () => Date.now() });
  const refused = await recorder.start({ url: 'file:///etc/passwd', directory: dir, fileNameStem: 'x' });
  assert.equal(refused.ok, false);

  const encrypted = createStreamRecorder({
    fetchImpl: async () => ({ ok: true, status: 200, text: () => Promise.resolve('#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI="k"\n#EXTINF:2,\nseg.ts\n'), body: null, headers: { get: () => null } }),
    delay: () => new Promise(r => setTimeout(r, 1)),
    now: () => Date.now(),
  });
  const start = await encrypted.start({ url: 'http://host/live/enc.m3u8', directory: dir, fileNameStem: 'enc' });
  for (let i = 0; i < 200 && encrypted.status().active; i++) await new Promise(r => setTimeout(r, 5));
  const status = encrypted.status();
  assert.equal(status.active, false);
  assert.match(status.error || '', /Encrypted/);
  // Nothing was written, so the failed recording must not leave a file behind.
  assert.equal(status.lastSummary.file, '');
  assert.equal(fs.readdirSync(dir).length, 0);
});

test('direct recordings keep the source container extension', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rec-ext-'));
  const recorder = createStreamRecorder({
    fetchImpl: async () => ({ ok: true, status: 200, body: new ReadableStream({ start(c) { c.enqueue(Buffer.from([0x00])); c.close(); } }), headers: { get: () => null } }),
    now: () => Date.now(),
  });
  const startOne = async (stem, url) => {
    const started = await recorder.start({ url, directory: dir, fileNameStem: stem, maxDurationSec: 3600 });
    for (let i = 0; i < 200 && recorder.status().active; i++) await new Promise(r => setTimeout(r, 10));
    return started;
  };
  const mp4 = await startOne('Movie', 'http://host/movie/u/p/9.mp4?token=x');
  assert.equal(mp4.ok, true);
  assert.match(mp4.file, /Movie-\d{8}-\d{6}\.mp4$/);
  const mkv = await startOne('Show', 'http://host/movie/u/p/11.mkv');
  assert.match(mkv.file, /\.mkv$/);
  const ts = await startOne('Live', 'http://host/live/5.ts');
  assert.match(ts.file, /\.ts$/);
  const unknown = await startOne('Guess', 'http://host/live/6?token=y');
  assert.match(unknown.file, /\.ts$/);
});

test('duration and size clamps stay inside sane bounds', () => {
  assert.equal(clampDurationSec(1), 10);
  assert.equal(clampDurationSec(999999), 4 * 3600);
  assert.equal(clampDurationSec(undefined), 4 * 3600);
  assert.equal(clampBytes(1000), 1024 * 1024);
  assert.equal(clampBytes(1e12), 32 * 1024 * 1024 * 1024);
  assert.match(timestampForFile(1766000000000), /^\d{8}-\d{6}$/);
});

test('direct and HLS recordings never write past the size cap', async () => {
  const cap = 1024 * 1024;
  for (const kind of ['direct', 'hls']) {
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), `rec-cap-${kind}-`));
    const oversized = Buffer.alloc(cap + 128, 0x5a);
    const playlistUrl = 'http://host/live/1.m3u8';
    const fetchImpl = async (url) => {
      if (kind === 'hls' && url === playlistUrl) {
        return {
          ok: true,
          status: 200,
          text: () => Promise.resolve('#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXTINF:2,\nhttp://cdn/a.ts\n#EXT-X-ENDLIST\n'),
          headers: { get: () => null },
        };
      }
      return {
        ok: true,
        status: 200,
        body: new ReadableStream({ start(c) { c.enqueue(oversized); c.close(); } }),
        headers: { get: () => null },
      };
    };
    const recorder = createStreamRecorder({ fetchImpl, now: () => Date.now() });
    const started = await recorder.start({
      url: kind === 'hls' ? playlistUrl : 'http://host/live/1.ts',
      directory: dir,
      fileNameStem: kind,
      maxBytes: cap,
    });
    assert.equal(started.ok, true);
    for (let i = 0; i < 200 && recorder.status().active; i++) await new Promise(resolve => setTimeout(resolve, 10));
    const status = recorder.status();
    assert.equal(status.active, false);
    assert.equal(status.bytes, cap, `${kind} byte count respects the cap`);
    assert.equal(status.lastSummary.bytes, cap);
    assert.equal(status.lastSummary.ok, false);
    assert.match(status.error, /size cap/);
    for (let i = 0; i < 100 && fs.statSync(started.file).size < cap; i++) await new Promise(resolve => setTimeout(resolve, 10));
    assert.equal(fs.statSync(started.file).size, cap, `${kind} file respects the cap`);
  }
});

// ---------------------------------------------------------------------------
// renderer + main wiring
// ---------------------------------------------------------------------------

test('global search UI is wired with i18n, kids mode and parental guards', () => {
  for (const id of ['btnGlobalSearch', 'globalSearchModal', 'globalSearchTitle', 'globalSearchBackdrop', 'globalSearchInput', 'globalSearchChannels', 'globalSearchVod', 'globalSearchEmpty', 'globalSearchClose']) {
    assert.match(html, new RegExp(`id="${id}"`));
  }
  assert.match(app, /el\.btnGlobalSearch\.addEventListener\('click', \(\) => openGlobalSearchModal\(el\.searchInput \? el\.searchInput\.value : ''\)\)/);
  assert.match(app, /el\.globalSearchClose\.addEventListener\('click', closeGlobalSearchModal\)/);
  assert.match(app, /function collectGlobalSearchChannels\(query\)/);
  assert.match(app, /function collectGlobalSearchVod\(query\)/);
  // kids mode hides VOD results; hidden channels never enter the pool
  assert.match(app, /const vod = \(state\.settings\.kidsMode \|\| !\(state\.xtreamAccounts \|\| \[\]\)\.length\)/);
  assert.match(app, /if \(state\.hiddenChannels\[channel\.key\] && !state\.settings\.showHidden\) return;/);
  for (const key of ['globalSearch', 'globalSearchTitle', 'globalSearchHint', 'globalSearchNoResults', 'globalSearchChannels']) {
    assert.match(app, new RegExp(`${key}: '`));
  }
  assert.match(app, /globalSearchTitle: 'Global search'/);
});

test('the renderer element map defines every element referenced by app.js', () => {
  const elementMap = extractBlock('  const el = {', '\n  };');
  const defined = new Set([...elementMap.matchAll(/^\s*([A-Za-z_$][\w$]*)\s*:/gm)].map(match => match[1]));
  const used = new Set([...app.matchAll(/\bel\.([A-Za-z_$][\w$]*)/g)].map(match => match[1]));
  assert.deepEqual([...used].filter(key => !defined.has(key)), []);
});

test('catch-up list renders only for xtream archive channels with the guide loaded', () => {
  assert.match(app, /function channelSupportsCatchup\(channel\) \{[\s\S]*?channel\.isXtream && channel\.xtreamArchive && Number\(channel\.xtreamArchiveDuration\) > 0/);
  assert.match(app, /renderCatchupList\(channel\);\s*\n\s*\}/);
  assert.match(app, /const urls = P\.buildCatchupUrls\(acc\.server, acc\.username, acc\.password, channel\.xtreamStreamId, startEpoch, endEpoch/);
  // the synthetic catch-up channel is registered before playChannelByKey resolves it
  const playBlock = extractBlock('function playCatchupProgramme(', 'function renderCatchupList(');
  const registerAt = playBlock.indexOf('xtreamVodChannelIndex.set');
  const playAt = playBlock.indexOf('playChannelByKey(catchupChannel.key)');
  assert.ok(registerAt !== -1 && playAt !== -1 && registerAt < playAt);
  assert.match(app, /xtreamStreamId: item\.streamId/);
  assert.match(app, /xtreamArchiveDuration: Number\(item\.archiveDuration\) \|\| 0/);
  assert.match(html, /id="infoCatchup"/);
  // catch-up windows never enter favorites or recents
  assert.match(app, /if \(ch\.isCatchup\) \{ showToast\(state\.lang === 'fa' \? '[^']+' : '[^']+', 'warn'\); return; \}/);
  assert.match(extractBlock('function pushRecent(', '// Navigation / view'), /if \(channel\.isCatchup\) return;/);
});

test('catch-up playback supplies the clock and resolves its session-only channel', () => {
  const nowSec = 1_800_000_000;
  const startEpoch = nowSec - 3600;
  const endEpoch = nowSec - 600;
  const key = xtream.catchupChannelKey('xt_abc', '42', startEpoch, endEpoch);
  const calls = [];
  const context = {
    Date: { now: () => nowSec * 1000 },
    state: {
      lang: 'en', channels: [], favorites: {}, recent: [], xtreamProgress: {},
      xtreamCatalogByAccount: new Map(), xtreamAccounts: [],
    },
    channelLookupSource: null,
    channelLookup: new Map(),
    xtreamVodChannelIndex: new Map(),
    xtreamPolicy: () => ({
      ...xtream,
      buildCatchupUrls: (...args) => {
        calls.push(args);
        return xtream.buildCatchupUrls(...args);
      },
    }),
    getXtreamAccount: id => id === 'xt_abc'
      ? { id, server: 'http://host:8080', username: 'u', password: 'p' }
      : null,
    isXtreamVodKey: value => typeof value === 'string' && value.startsWith('xtvod:'),
    showToast: () => {},
    t: value => value,
    channelDisplayName: channel => channel.name,
    playChannelByKey: value => { calls.push(['play', value]); },
  };
  const code = [
    extractBlock('function getXtreamVodChannelByKey(', 'function playXtreamVodChannel('),
    extractBlock('function getChannelByKey(', 'function findCurrentFilteredIndex('),
    extractBlock('function playCatchupProgramme(', 'function renderCatchupList('),
    'this.getChannelByKey = getChannelByKey; this.playCatchupProgramme = playCatchupProgramme;',
  ].join('\n');
  vm.runInNewContext(code, context);
  context.playCatchupProgramme({
    key: 'xtv:xt_abc:42', packId: 'xt_abc', name: 'Sports', xtreamStreamId: '42',
    xtreamArchive: true, xtreamArchiveDuration: 24, sources: [{ url: 'http://host/live/u/p/42.ts' }],
  }, { s: startEpoch * 1000, e: endEpoch * 1000, t: 'Match' });

  const urlCall = calls.find(call => Array.isArray(call) && typeof call[0] === 'string' && call[0].startsWith('http://host:8080'));
  assert.ok(urlCall, 'the renderer called the URL builder');
  assert.equal(urlCall.length, 8, 'nowEpoch is supplied as the eighth argument');
  assert.equal(urlCall[7], nowSec);
  const played = calls.find(call => call[0] === 'play');
  assert.ok(played, 'a valid archive window reaches playback');
  assert.equal(context.getChannelByKey(played[1]).key, played[1], 'the xtcu key resolves through the session index');
  assert.equal(context.getChannelByKey(played[1]).isCatchup, true);
  assert.equal(key.startsWith('xtcu:'), true);
});

test('saved-channel fallbacks and recent snapshots keep Xtream archive metadata', () => {
  const key = 'xtv:xt_abc:42';
  const saved = {
    key, name: 'Sports', packId: 'xt_abc', sources: [{ url: 'http://host/live/u/p/42.ts' }],
    isXtream: true, xtreamStreamId: '42', xtreamArchive: true, xtreamArchiveDuration: 24,
  };
  const context = {
    state: { channels: [], favorites: { [key]: saved }, recent: [] },
    channelLookupSource: null,
    channelLookup: new Map(),
    getXtreamVodChannelByKey: () => null,
  };
  const code = [
    extractBlock('function xtreamMetadataForSavedChannel(', 'function applyXtreamMetadata('),
    extractBlock('function getChannelByKey(', 'function findCurrentFilteredIndex('),
    'this.getChannelByKey = getChannelByKey;',
  ].join('\n');
  vm.runInNewContext(code, context);
  const fromFavorite = context.getChannelByKey(key);
  assert.equal(fromFavorite.isXtream, true);
  assert.equal(fromFavorite.xtreamStreamId, '42');
  assert.equal(fromFavorite.xtreamArchive, true);
  assert.equal(fromFavorite.xtreamArchiveDuration, 24);

  context.state.favorites = {};
  context.state.recent = [saved];
  const fromRecent = context.getChannelByKey(key);
  assert.equal(fromRecent.isXtream, true);
  assert.equal(fromRecent.xtreamArchiveDuration, 24);

  const recentContext = { state: { recent: [], activePackId: 'full' }, Date: { now: () => 123 } };
  const recentCode = [
    extractBlock('function xtreamMetadataForSavedChannel(', 'function applyXtreamMetadata('),
    extractBlock('function pushRecent(', '// Navigation / view'),
    'this.pushRecent = pushRecent;',
  ].join('\n');
  vm.runInNewContext(recentCode, recentContext);
  recentContext.pushRecent(saved);
  assert.equal(recentContext.state.recent[0].isXtream, true);
  assert.equal(recentContext.state.recent[0].xtreamStreamId, '42');
  assert.equal(recentContext.state.recent[0].xtreamArchive, true);
  assert.equal(recentContext.state.recent[0].xtreamArchiveDuration, 24);
});

test('recording wiring: overlay button, settings card, IPC and preload', () => {
  assert.match(html, /id="btnRecord"/);
  assert.match(html, /id="recordingStatusCard"/);
  assert.match(html, /id="recordingStatusText"/);
  assert.match(html, /id="btnOpenRecordingsFolder"/);
  assert.match(app, /el\.btnRecord\.addEventListener\('click', toggleRecordingForCurrentChannel\)/);
  assert.match(app, /function startRecordingFor\(channel, sourceIndex, opts = \{\}\)/);
  assert.match(app, /function stopRecordingSession\(reason = 'user'\)/);
  assert.match(app, /function handleScheduledRecordings\(\) \{/);
  assert.match(app, /handleScheduledRecordings\(\);\s*\n\s*\}/);
  assert.match(app, /function scheduleRecordingStatusPolling\(\) \{/);
  // locked channels are never recorded
  assert.match(extractBlock('function startRecordingFor(', 'function stopRecordingSession('), /if \(refuseIfLocked\(channel\)\) return Promise\.resolve\(false\);/);
  assert.match(extractBlock('function handleScheduledRecordings(', '// URL modal'), /if \(isChannelLocked\(channel\)\) \{ scheduledRecordingStarted\.add\(reminder\.id\); continue; \}/);
  assert.match(main, /ipcMain\.handle\('recording-start', async \(event, payload = \{\}\) => \{[\s\S]*?isTrustedRenderer\(event\)/);
  assert.match(main, /ipcMain\.handle\('recording-stop', async \(event, payload = \{\}\) => \{/);
  assert.match(main, /streamRecorder\.stop\(reason\)/);
  assert.match(preload, /recordingStop: \(payload = \{\}\) => ipcRenderer\.invoke\('recording-stop', payload\)/);
  assert.match(main, /ipcMain\.handle\('recording-status', \(event\) => \{/);
  assert.match(main, /ipcMain\.handle\('open-recordings-folder', async \(event\) => \{/);
  assert.match(main, /const \{ createStreamRecorder \} = require\('\.\/stream-recorder'\);/);
  for (const api of ['recordingStart', 'recordingStop', 'recordingStatus', 'openRecordingsFolder']) {
    assert.match(preload, new RegExp(`${api}: `));
  }
  for (const key of ['recordingsTitle', 'recordingsHint', 'openRecordingsFolder', 'reminderRecordOff', 'reminderRecordOn', 'recordingNoChannel']) {
    assert.match(app, new RegExp(`${key}: '`));
  }
  assert.match(app, /recordingsHint: 'Recordings are saved to Videos/);
  // the reminders list carries the record toggle
  assert.match(app, /data-reminder-record=/);
  assert.match(app, /\[data-reminder-record\]'\)\.forEach/);
});

test('scheduled recordings reject over-cap programmes once and stop at programme end', () => {
  const now = 1_000_000;
  const starts = [];
  const stops = [];
  const toasts = [];
  const shortProgramme = { id: 'short', channelKey: 'ch', record: true, startMs: now, stopMs: now + 3600_000 };
  const longProgramme = { id: 'long', channelKey: 'ch', record: true, startMs: now, stopMs: now + 5 * 3600_000 };
  const context = {
    Date: { now: () => now },
    window: { RecordingPolicy: recordingPolicy },
    state: { lang: 'en', reminders: [shortProgramme, longProgramme], recording: { active: false, reminderId: '' } },
    recordingIpcAvailable: () => true,
    scheduledRecordingStarted: new Set(),
    scheduledRecordingSkipped: new Set(),
    scheduledRecordingCancelled: new Set(),
    getChannelByKey: () => ({ key: 'ch', sources: [{ url: 'http://host/live.ts' }] }),
    isChannelLocked: () => false,
    startRecordingFor: (channel, sourceIndex, opts) => { starts.push(opts); return Promise.resolve(true); },
    stopRecordingSession: reason => { stops.push(reason); },
    showToast: message => { toasts.push(message); },
  };
  const code = `${extractBlock('function handleScheduledRecordings(', '// URL modal')}\nthis.handleScheduledRecordings = handleScheduledRecordings;`;
  vm.runInNewContext(code, context);
  context.handleScheduledRecordings();
  assert.equal(starts.length, 1);
  assert.equal(starts[0].reminderId, 'short');
  assert.equal(starts[0].maxDurationSec, 3630);
  assert.equal(context.scheduledRecordingSkipped.has('long'), true);
  assert.equal(toasts.length, 1, 'the over-cap rejection is visible once');

  context.handleScheduledRecordings();
  assert.equal(starts.length, 1, 'a session reminder is not restarted');
  assert.equal(toasts.length, 1);

  context.state.recording = { active: true, reminderId: 'short' };
  context.Date.now = () => now + 3600_000 + 5000;
  context.handleScheduledRecordings();
  assert.deepEqual(stops, ['schedule-end']);
});

test('scheduled recordings retry a failed start but do not duplicate a successful one', async () => {
  const now = 1_000_000;
  let attempts = 0;
  const context = {
    Date: { now: () => now },
    window: { RecordingPolicy: recordingPolicy },
    state: {
      lang: 'en',
      reminders: [{ id: 'retry', channelKey: 'ch', record: true, startMs: now, stopMs: now + 3600_000 }],
      recording: { active: false, reminderId: '' },
    },
    recordingIpcAvailable: () => true,
    scheduledRecordingStarted: new Set(),
    scheduledRecordingSkipped: new Set(),
    scheduledRecordingCancelled: new Set(),
    getChannelByKey: () => ({ key: 'ch', sources: [{ url: 'http://host/live.ts' }] }),
    isChannelLocked: () => false,
    startRecordingFor: () => { attempts += 1; return Promise.resolve(attempts > 1); },
    stopRecordingSession: () => {},
    showToast: () => {},
  };
  const code = `${extractBlock('function handleScheduledRecordings(', '// URL modal')}\nthis.handleScheduledRecordings = handleScheduledRecordings;`;
  vm.runInNewContext(code, context);
  const settle = () => new Promise(resolve => setImmediate(resolve));

  context.handleScheduledRecordings();
  await settle();
  assert.equal(attempts, 1);
  assert.equal(context.scheduledRecordingStarted.has('retry'), false, 'a failed attempt can be retried');

  context.handleScheduledRecordings();
  await settle();
  assert.equal(attempts, 2);
  assert.equal(context.scheduledRecordingStarted.has('retry'), true);

  context.handleScheduledRecordings();
  await settle();
  assert.equal(attempts, 2, 'a successful attempt remains marked as started');
});

test('automatic recording completion clears a stale file after an empty failed recording', async () => {
  let poll;
  const context = {
    state: { lang: 'en', recording: { active: true, reminderId: 'r', file: '/tmp/removed.ts' } },
    recordingStatusTimer: null,
    recordingIpcAvailable: () => true,
    window: {
      RecordingPolicy: { STATUS_POLL_MS: 1 },
      desktopAPI: {
        recordingStatus: () => Promise.resolve({
          active: false,
          file: '',
          error: 'HTTP 500',
          lastSummary: { file: '', bytes: 0, reason: 'error' },
        }),
      },
    },
    updateRecordingUi: () => {},
    showToast: () => {},
    logEvent: () => {},
    setTimeout: fn => { poll = fn; return 1; },
    clearTimeout: () => {},
  };
  const code = `${extractBlock('function scheduleRecordingStatusPolling(', 'function toggleRecordingForCurrentChannel(')}\nthis.scheduleRecordingStatusPolling = scheduleRecordingStatusPolling;`;
  vm.runInNewContext(code, context);
  context.scheduleRecordingStatusPolling();
  assert.equal(typeof poll, 'function');
  poll();
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(context.state.recording.active, false);
  assert.equal(context.state.recording.reminderId, '');
  assert.equal(context.state.recording.file, '', 'the removed partial file is not shown as a saved recording');
});

test('renderer recording IPC clamps duration and forwards stop reasons', async () => {
  const starts = [];
  const startContext = {
    window: {
      RecordingPolicy: recordingPolicy,
      desktopAPI: {
        recordingStart: payload => {
          starts.push(payload);
          return Promise.resolve({ ok: true, file: '/tmp/recording.ts' });
        },
      },
    },
    state: { lang: 'en', recording: { active: false } },
    recordingIpcAvailable: () => true,
    refuseIfLocked: () => false,
    getEffectiveStreamHeaders: () => ({}),
    channelDisplayName: () => 'Sports',
    showToast: () => {},
    logEvent: () => {},
  };
  const startCode = `${extractBlock('function startRecordingFor(', 'function stopRecordingSession(')}\nthis.startRecordingFor = startRecordingFor;`;
  vm.runInNewContext(startCode, startContext);
  await startContext.startRecordingFor(
    { key: 'ch', sources: [{ url: 'http://host/live.ts' }] },
    null,
    { reminderId: 'r', maxDurationSec: 5 * 3600 },
  );
  assert.equal(starts.length, 1);
  assert.equal(starts[0].maxDurationSec, 4 * 3600);
  assert.equal(starts[0].maxBytes, recordingPolicy.MAX_BYTES);

  const stops = [];
  const cancelled = new Set();
  const stopContext = {
    state: { lang: 'en', recording: { active: true, reminderId: 'r', file: 'old' } },
    scheduledRecordingCancelled: cancelled,
    window: {
      desktopAPI: {
        recordingStop: payload => {
          stops.push(payload);
          return Promise.resolve({ ok: true, file: 'new', durationSec: 1, bytes: 1 });
        },
      },
    },
    updateRecordingUi: () => {},
    scheduleRecordingStatusPolling: () => {},
    showToast: () => {},
    logEvent: () => {},
  };
  const stopCode = `${extractBlock('function stopRecordingSession(', '  // The main process may finish a recording on its own')}\nthis.stopRecordingSession = stopRecordingSession;`;
  vm.runInNewContext(stopCode, stopContext);
  await stopContext.stopRecordingSession('schedule-end');
  assert.equal(stops[0].reason, 'schedule-end');
  assert.equal(cancelled.has('r'), false, 'programme-end stop does not cancel the reminder');

  stopContext.state.recording = { active: true, reminderId: 'r', file: 'new' };
  await stopContext.stopRecordingSession('user');
  assert.equal(stops[1].reason, 'user');
  assert.equal(cancelled.has('r'), true, 'manual stop cancels a later automatic restart');
});

test('backup sanitization keeps recording flags and Xtream archive metadata', () => {
  const code = [
    extractBlock('function xtreamMetadataForSavedChannel(', 'function applyXtreamMetadata('),
    extractBlock('function isPlainRecord(', 'function mergePortableBackup('),
  ].join('\n');
  const payload = {
    app: '4KingsTV-Desktop', schema: 2,
    reminders: [
      { id: 'recorded', channelKey: 'ch', startMs: 1, stopMs: 2, record: true },
      { id: 'not-recorded', channelKey: 'ch', startMs: 1, stopMs: 2, record: 'yes' },
      { id: 'disabled', channelKey: 'ch', startMs: 1, stopMs: 2, record: false },
    ],
    favorites: {
      'xtv:xt_abc:42': {
        key: 'xtv:xt_abc:42', name: 'Sports', packId: 'xt_abc',
        sources: [{ url: 'http://host/live/u/p/42.ts' }],
        isXtream: true, xtreamStreamId: '42', xtreamArchive: true, xtreamArchiveDuration: 24,
      },
    },
    recent: [{
      key: 'xtv:xt_abc:42', name: 'Sports', packId: 'xt_abc',
      sources: [{ url: 'http://host/live/u/p/42.ts' }],
      isXtream: true, xtreamStreamId: '42', xtreamArchive: true, xtreamArchiveDuration: 24,
      watchedAt: 123,
    }],
    profileData: {
      default: {
        reminders: [{ id: 'nested', channelKey: 'ch', startMs: 1, stopMs: 2, record: true }],
        favorites: {
          'xtv:xt_abc:42': {
            key: 'xtv:xt_abc:42', name: 'Sports', packId: 'xt_abc',
            sources: [{ url: 'http://host/live/u/p/42.ts' }],
            isXtream: true, xtreamStreamId: '42', xtreamArchive: true, xtreamArchiveDuration: 24,
          },
        },
      },
    },
    profiles: [{ id: 'default', name: 'Default' }],
  };
  const context = { state: { settings: {}, profiles: [] }, window: {}, Date, isAllowedStreamUrl: () => true };
  const result = vm.runInNewContext(`${code}\nvalidateBackupPayload(${JSON.stringify(payload)})`, context);
  assert.equal(result.reminders[0].record, true, 'a real record flag survives import');
  assert.equal(result.reminders[1].record, undefined, 'a non-boolean flag is discarded');
  assert.equal(result.reminders[2].record, false, 'an explicit disabled flag survives for portable merges');
  const saved = result.favorites['xtv:xt_abc:42'];
  assert.equal(saved.isXtream, true);
  assert.equal(saved.xtreamStreamId, '42');
  assert.equal(saved.xtreamArchive, true);
  assert.equal(saved.xtreamArchiveDuration, 24);
  const recent = result.recent.find(item => item.key === 'xtv:xt_abc:42');
  assert.equal(recent && recent.isXtream, true, 'recent history keeps archive metadata too');
  assert.equal(recent && recent.xtreamArchiveDuration, 24);
  assert.equal(result.profileData.default.reminders[0].record, true, 'nested profile reminders keep record');
  assert.equal(result.profileData.default.favorites['xtv:xt_abc:42'].xtreamStreamId, '42');
});

test('stream headers reach the recorder but passwords never reach the log', () => {
  assert.match(app, /const headers = getEffectiveStreamHeaders\(chosen\.source \|\| \(channel\.sources \|\| \[\]\)\[chosen\.index\] \|\| \{\}\);/);
  assert.doesNotMatch(app, /logEvent\([^)]*password/i);
});
