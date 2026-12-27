const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const zlib = require('node:zlib');
const policy = require('../renderer/playback-engine-policy');
const importAdapterApi = require('../renderer/import-adapter-api');
const { patchVlcNative, REPLACEMENTS } = require('../scripts/patch-vlc-native');

const desktopRoot = path.resolve(__dirname, '..');
const app = fs.readFileSync(path.join(desktopRoot, 'renderer/app.js'), 'utf8');
const html = fs.readFileSync(path.join(desktopRoot, 'renderer/index.html'), 'utf8');
const main = fs.readFileSync(path.join(desktopRoot, 'main.js'), 'utf8');
const preload = fs.readFileSync(path.join(desktopRoot, 'preload.js'), 'utf8');
const packageJson = JSON.parse(fs.readFileSync(path.join(desktopRoot, 'package.json'), 'utf8'));
const stageVlc = fs.readFileSync(path.join(desktopRoot, 'scripts/stage-vlc-runtime.ps1'), 'utf8');
const workflow = fs.readFileSync(path.join(desktopRoot, '../.github/workflows/desktop-windows.yml'), 'utf8');
const headerParserSource = app.slice(app.indexOf('function parseInlineHeaders'), app.indexOf('function splitPipeUrl'));
const parseInlineHeaders = new Function(`${headerParserSource}; return parseInlineHeaders;`)();
const safeUrlSource = app.slice(app.indexOf('function safeHttpUrl'), app.indexOf('function streamHeaderOverrideKey'));
const safeHttpUrl = new Function(`${safeUrlSource}; return safeHttpUrl;`)();
const safeMediaSourceUrl = new Function(`${safeUrlSource}; return safeMediaSourceUrl;`)();
const safeDialogExtensionSource = main.slice(main.indexOf('function safeDialogExtensions'), main.indexOf("ipcMain.handle('open-m3u-file'"));
const safeDialogExtensions = new Function(`${safeDialogExtensionSource}; return safeDialogExtensions;`)();
const boundedReadSource = main.slice(main.indexOf('async function readBoundedFile'), main.indexOf("ipcMain.handle('open-m3u-file'"));
const AsyncFunction = Object.getPrototypeOf(async function () {}).constructor;
const readBoundedFileFactory = new AsyncFunction('fs', `${boundedReadSource}; return readBoundedFile;`)(fs);
const compressionSource = main.slice(main.indexOf('function gunzipBounded'), main.indexOf("ipcMain.handle('open-m3u-file'"));
const compressionHelpers = new Function('zlib', `${compressionSource}; return { gunzipBounded, gzipBuffer };`)(zlib);
const m3uParserSource = app.slice(app.indexOf('function* parseM3uChunks('), app.indexOf('async function parseM3uAsync('));
const m3uAsyncParserSource = app.slice(app.indexOf('async function parseM3uAsync('), app.indexOf('function stableId('));
const engineLabelSource = app.slice(app.indexOf('function setActivePlaybackEngine('), app.indexOf('function updatePlayStatsFromHls('));
const epgParserApi = require('../renderer/epg-parser');
const fetchEpgSource = app.slice(app.indexOf('async function fetchEpg('), app.indexOf('function epgOffsetMs('));
function makeFetchEpg(state, recordLimit = 500000) {
  // Same parser as the app, without the worker around it.
  const EpgParser = { ...epgParserApi, async parseInWorker(xml, maxRecords) {
    const { channels, count } = epgParserApi.parse(xml, maxRecords);
    const map = Object.create(null);
    epgParserApi.addChannels(map, channels);
    return { map, count };
  } };
  const adapter = {
    getAdapter: () => ({ maxRecords: recordLimit }),
    assertTextInput(_id, value) { if (value.length > 2000) throw new RangeError('XMLTV too large'); },
    assertRecordCount(_id, count) { if (count > recordLimit) throw new RangeError('programme limit'); },
  };
  const dependencies = {
    window: { ImportAdapterAPI: adapter, EpgParser }, state,
    document: { getElementById: () => ({ textContent: '' }) }, el: { epgGuidePanel: null },
    logEvent() {},
    getChannelByKey: () => null, updateChannelInfoPanel() {}, renderSmartHome() {}, renderEpgGuide() {}, showToast() {},
  };
  const names = Object.keys(dependencies);
  return new Function(...names, `${fetchEpgSource}; return fetchEpg;`)(...names.map(name => dependencies[name]));
}

const libVlcStartSource = app.slice(app.indexOf('function isCurrentLibVlcAttempt('), app.indexOf('function tryLibVlcPlaybackFallback('));
function makeLibVlcStarter(state, desktopAPI, calls) {
  const window = { desktopAPI };
  const el = { video: { muted: false }, volumeRange: { value: '40' } };
  const params = {
    playbackRequestId: 7, libVlcAvailable: true, libVlcMuted: false, libVlcIsPlaying: false, window, state, el,
    libVlcAttemptCounter: 0, activeLibVlcAttemptId: '', lastLibVlcAttemptId: '',
    stopEmbeddedLibVlc() { if (calls.stops !== undefined) calls.stops++; },
    setActivePlaybackEngine(engine) { state.playing.activeEngine = engine; },
    setLibVlcSurfaceActive() {}, armLibVlcStartupWatchdog() {}, getEffectiveStreamHeaders: () => ({}),
    clearLibVlcStartupWatchdog() { calls.cleared++; },
    tryNativePlaybackFallback() { calls.native++; return !!calls.nativeResult; },
    failoverToNextMirror() { calls.failover++; },
    console: { warn() {} },
  };
  const names = Object.keys(params);
  const starter = new Function(...names, `${libVlcStartSource}; return { startEmbeddedLibVlc, getAttemptId: () => activeLibVlcAttemptId };`)(...names.map(name => params[name]));
  return { start: starter.startEmbeddedLibVlc, getAttemptId: starter.getAttemptId };
}

function makeM3uParser(state, recordLimit = 100000) {
  const adapter = {
    assertTextInput(id, value) { assert.equal(id, 'm3u'); assert.equal(typeof value, 'string'); },
    assertRecordCount(id, count) { assert.equal(id, 'm3u'); if (count > recordLimit) throw new RangeError('entry limit'); },
  };
  const parseAttributes = value => { const attrs = {}; const re = new RegExp('([A-Za-z0-9_-]+)="([^"]*)"', 'g'); let match; while ((match = re.exec(String(value))) !== null) attrs[match[1].toLowerCase()] = match[2]; return attrs; };
  const splitPipeUrl = value => ({ url: String(value).trim(), ua: '', referer: '', origin: '' });
  return new Function('window', 'state', 'parseAttributes', 'splitPipeUrl', 'parseInlineHeaders', 'isAllowedStreamUrl', 'stripBidi', 'sanitizeLogoUrl', 'detectQuality', `${m3uParserSource}; return parseM3u;`)({ ImportAdapterAPI: adapter }, state, parseAttributes, splitPipeUrl, () => [], value => /^https?:\/\//i.test(value), value => String(value || ''), () => '', () => '');
}

function makeAsyncM3uParser(state, onYield) {
  const adapter = {
    assertTextInput(id, value) { assert.equal(id, 'm3u'); assert.equal(typeof value, 'string'); },
    assertRecordCount(id, count) { assert.equal(id, 'm3u'); if (count > 100000) throw new RangeError('entry limit'); },
  };
  const parseAttributes = value => { const attrs = {}; const re = new RegExp('([A-Za-z0-9_-]+)="([^"]*)"', 'g'); let match; while ((match = re.exec(String(value))) !== null) attrs[match[1].toLowerCase()] = match[2]; return attrs; };
  const splitPipeUrl = value => ({ url: String(value).trim(), ua: '', referer: '', origin: '' });
  return new Function('window', 'state', 'parseAttributes', 'splitPipeUrl', 'parseInlineHeaders', 'isAllowedStreamUrl', 'stripBidi', 'sanitizeLogoUrl', 'detectQuality', 'setTimeout', `${m3uParserSource}; ${m3uAsyncParserSource}; return parseM3uAsync;`)({ ImportAdapterAPI: adapter }, state, parseAttributes, splitPipeUrl, () => [], value => /^https?:\/\//i.test(value), value => String(value || ''), () => '', () => '', callback => { onYield(); callback(); });
}

test('Windows release uses the patched Electron runtime and supported build toolchain', () => {
  assert.equal(packageJson.version, '1.18.0');
  assert.equal(packageJson.devDependencies.electron, '45.8.2');
  assert.equal(packageJson.devDependencies['electron-builder'], '26.18.0');
  assert.equal(packageJson.engines.node, '>=22.22.2');
  assert.equal(packageJson.overrides['node-gyp'], '13.2.0');
  assert.equal(packageJson.overrides.tar, '8.1.12');
  assert.equal(packageJson.overrides['@electron/rebuild'], '4.2.1');
  assert.equal(Object.hasOwn(packageJson.devDependencies, 'electron-packager'), false);
});

test('main-process file reader is async, caps allocation, and detects a file that grows mid-read', async () => {
  assert.ok(boundedReadSource.indexOf('await handle.stat()') < boundedReadSource.indexOf('Buffer.allocUnsafe'));
  assert.ok(boundedReadSource.indexOf('Buffer.allocUnsafe') < boundedReadSource.indexOf('await handle.read'));
  assert.match(boundedReadSource, /total > stat\.size/);
  const readBoundedFile = await readBoundedFileFactory;
  const tempDir = fs.mkdtempSync(path.join(os.tmpdir(), 'iptv-bounded-reader-'));
  try {
    const file = path.join(tempDir, 'small.xml');
    fs.writeFileSync(file, '12345');
    assert.equal((await readBoundedFile(file, 5, 'too large')).toString('utf8'), '12345');
    await assert.rejects(() => readBoundedFile(file, 4, 'too large'), /too large/);
    await assert.rejects(() => readBoundedFile(tempDir, 100, 'not a file'));
    let cursor = 0;
    const growingHandle = {
      async stat() { return { size: 2, isFile: () => true }; },
      async read(buffer, offset, length) {
        const growingContent = Buffer.from('abcdef');
        const count = Math.min(length, growingContent.length - cursor);
        growingContent.copy(buffer, offset, cursor, cursor + count);
        cursor += count;
        return { bytesRead: count };
      },
      async close() {},
    };
    const growingFileSystem = { promises: { open: async () => growingHandle } };
    const boundedReaderForGrowingFile = await new AsyncFunction('fs', `${boundedReadSource}; return readBoundedFile;`)(growingFileSystem);
    await assert.rejects(() => boundedReaderForGrowingFile('changing.m3u', 10, 'changed'), /changed/);
  } finally { fs.rmSync(tempDir, { recursive: true, force: true }); }
});

test('EPG gzip and gunzip use asynchronous APIs with strict expanded-size limits', async () => {
  const xml = Buffer.from('<tv><programme>guide</programme></tv>');
  const compressed = await compressionHelpers.gzipBuffer(xml);
  assert.equal((await compressionHelpers.gunzipBounded(compressed, xml.length)).toString('utf8'), xml.toString('utf8'));
  const expansion = zlib.gzipSync(Buffer.alloc(8192, 65));
  await assert.rejects(() => compressionHelpers.gunzipBounded(expansion, 128));
  const epgIpc = main.slice(main.indexOf("ipcMain.handle('open-epg-file'"), main.indexOf("ipcMain.handle('open-external'"));
  assert.doesNotMatch(epgIpc, /gunzipSync|gzipSync|readFileSync|writeFileSync/);
});

test('main-process extension filters reject unsafe and excessive manifest values', () => {
  assert.deepEqual(safeDialogExtensions(['m3u', 'xmltv', '../evil', '.js', 'bad-ext', 'q'.repeat(9)], ['m3u8']), ['m3u8', 'm3u', 'xmltv']);
  assert.equal(safeDialogExtensions(Array.from({ length: 30 }, (_, i) => `x${i}`), ['xml']).length, 20);
});

test('data-only adapter manifests can be managed and extend only built-in import file filters', () => {
  assert.match(html, /id="btnImportAdapterManifest"/);
  assert.match(html, /id="importAdapterManifestFile"/);
  assert.match(app, /function renderImportAdapterManifests\(/);
  assert.match(app, /function getRegisteredImportExtensions\(/);
  assert.match(app, /openM3uFile\(getRegisteredImportExtensions\('m3u'\)\)/);
  assert.match(app, /openEpgFile\(getRegisteredImportExtensions\('xmltv'\)\)/);
  assert.match(app, /textContent = manifest\.name/);
  assert.match(app, /normalizeManifests\(value\)/);
  assert.match(app, /const importedManifests = count\(data\.settings && data\.settings\.importAdapterManifests\)/);
  assert.match(preload, /openM3uFile: \(extensions\) => ipcRenderer\.invoke\('open-m3u-file', extensions\)/);
  assert.match(preload, /openEpgFile: \(extensions\) => ipcRenderer\.invoke\('open-epg-file', extensions\)/);
  assert.match(main, /if \(!isTrustedRenderer\(event\)\) return \{ canceled: true \}/);
  assert.match(main, /function safeDialogExtensions\(/);
  assert.match(main, /M3U file exceeds 100 MB/);
});

test('M3U adapter commits playlist EPG metadata only after a full successful parse', () => {
  const state = { _pendingEpgUrl: 'https://old.example/guide.xml', epg: { playlistUrl: 'https://old.example/guide.xml' } };
  const input = '#EXTM3U url-tvg="https://guide.example/guide.xml"\n#EXTINF:-1 tvg-id="news",News\nhttps://streams.example/news.m3u8';
  const entries = makeM3uParser(state)(input);
  assert.equal(entries.length, 1);
  assert.equal(entries[0].name, 'News');
  assert.equal(state.epg.playlistUrl, 'https://guide.example/guide.xml');

  const rejectedState = { _pendingEpgUrl: 'https://old.example/guide.xml', epg: { playlistUrl: 'https://old.example/guide.xml' } };
  assert.throws(() => makeM3uParser(rejectedState, 0)(input), /entry limit/);
  assert.equal(rejectedState.epg.playlistUrl, 'https://old.example/guide.xml');
  assert.equal(rejectedState._pendingEpgUrl, 'https://old.example/guide.xml');

  const emptyState = { _pendingEpgUrl: 'https://old.example/guide.xml', epg: { playlistUrl: 'https://old.example/guide.xml' } };
  assert.deepEqual(makeM3uParser(emptyState)('#EXTM3U url-tvg="https://empty.example/guide.xml"'), []);
  assert.equal(emptyState.epg.playlistUrl, 'https://old.example/guide.xml');
});

test('large M3U parsing periodically yields while preserving parser output and metadata', async () => {
  const state = { _pendingEpgUrl: '', epg: { playlistUrl: '' } };
  let yields = 0;
  const parseAsync = makeAsyncM3uParser(state, () => yields++);
  const rows = ['#EXTM3U url-tvg="https://guide.example/guide.xml"'];
  for (let i = 0; i < 2400; i++) rows.push(`#EXTINF:-1 tvg-id="channel-${i}",Channel ${i}`, `https://streams.example/${i}.m3u8`);
  const parsed = await parseAsync(rows.join('\n'));
  assert.equal(parsed.length, 2400);
  assert.ok(yields >= 1, 'large input yielded to the event loop');
  assert.equal(parsed[2399].name, 'Channel 2399');
  assert.equal(state.epg.playlistUrl, 'https://guide.example/guide.xml');
});

test('local playlist import rejects content without supported entries before adding a source', () => {
  const openFile = app.slice(app.indexOf('async function openLocalFile'), app.indexOf('function ' , app.indexOf('async function openLocalFile') + 10));
  assert.match(openFile, /await parseM3uAsync\(content\)\)\.length/);
  assert.match(openFile, /invalidPlaylistFile/);
  const parsedAt = openFile.indexOf('parseM3uAsync(content)');
  const addedAt = openFile.indexOf('addLocalSource(src)');
  assert.ok(parsedAt !== -1 && addedAt !== -1 && parsedAt < addedAt);
});

test('XMLTV adapter swaps guide data only after successful validation', async () => {
  const previousMap = { old: [{ s: 1, e: 2, t: 'Old guide' }] };
  const state = { lang: 'en', selectedChannelKey: '', playing: {}, epg: { loaded: true, loading: false, lastFetch: 1, map: previousMap, playlistUrl: '' } };
  const successful = await makeFetchEpg(state)('<tv><channel id="news"/><programme channel="news" start="20260101000000 +0000" stop="20260101010000 +0000"><title>Headlines</title></programme></tv>', 'unit fixture', true);
  assert.equal(successful, true);
  assert.notEqual(state.epg.map, previousMap);
  assert.equal(state.epg.loaded, true);
  assert.equal(state.epg.map.news[0].t, 'Headlines');

  const retainedMap = state.epg.map;
  const rejected = await makeFetchEpg(state, 0)('<tv><programme/></tv>', 'rejected fixture', true);
  assert.equal(rejected, false);
  assert.equal(state.epg.map, retainedMap);
  assert.equal(state.epg.loaded, true);
  assert.equal(state.epg.loading, false);
});

test('failed local XMLTV import preserves the prior guide and reports failure', () => {
  const epgParser = app.slice(app.indexOf('async function fetchEpg('), app.indexOf('function epgOffsetMs('));
  const localEpgHandler = app.slice(app.indexOf("const btnLoadLocalEpg = document.getElementById('btnLoadLocalEpg')"), app.indexOf('if (el.epgGuideScope)', app.indexOf("const btnLoadLocalEpg = document.getElementById('btnLoadLocalEpg')")));
  assert.match(epgParser, /if \(state\.epg\.loading\) return false/);
  assert.match(epgParser, /state\.epg\.map = map;[\s\S]*?state\.epg\.loaded = true;[\s\S]*?return true;/);
  assert.match(epgParser, /catch \(e\) \{[\s\S]*?return false;/);
  assert.doesNotMatch(localEpgHandler, /state\.epg\.loaded = false/);
  assert.match(localEpgHandler, /const loaded = await fetchEpg/);
  assert.match(localEpgHandler, /t\('epgImportFailed'\)/);
});

test('M3U and XMLTV metadata commits happen only after bounded parsing succeeds', () => {
  const m3uParser = app.slice(app.indexOf('function* parseM3uChunks('), app.indexOf('function parseM3u('));
  assert.ok(m3uParser.indexOf('assertRecordCount') < m3uParser.indexOf('state._pendingEpgUrl = playlistEpgUrl'));
  assert.ok(m3uParser.indexOf('return entries;') > m3uParser.indexOf('state._pendingEpgUrl = playlistEpgUrl'));
  const epgParser = app.slice(app.indexOf('async function fetchEpg('), app.indexOf('function epgOffsetMs('));
  assert.ok(epgParser.indexOf("assertRecordCount('xmltv'") < epgParser.indexOf('state.epg.map = map'));
  assert.ok(epgParser.indexOf("assertTextInput('xmltv'") < epgParser.indexOf('state.epg.map = map'));
});

test('built-in import adapter contract is versioned, bounded, and rejects unknown adapters', () => {
  assert.equal(importAdapterApi.API_VERSION, 1);
  assert.deepEqual(importAdapterApi.getAdapter('m3u'), {
    id: 'm3u', apiVersion: 1, kind: 'playlist-import', maxBytes: 100 * 1024 * 1024, maxRecords: 100000,
  });
  assert.equal(importAdapterApi.getAdapter('xmltv').kind, 'epg-import');
  assert.equal(importAdapterApi.getAdapter('user-script'), null);
  assert.equal(importAdapterApi.assertTextInput('m3u', '#EXTM3U').bytes, 7);
  assert.equal(importAdapterApi.assertRecordCount('xmltv', 500000), 500000);
  assert.throws(() => importAdapterApi.assertTextInput('user-script', 'code'), /Unsupported import adapter/);
  assert.throws(() => importAdapterApi.assertTextInput('xmltv', null), /must be text/);
  assert.throws(() => importAdapterApi.assertRecordCount('m3u', 100001), /supported limit/);
  const manifest = importAdapterApi.validateManifest({
    apiVersion: 1, id: 'custom.xmltv', name: 'Partner XMLTV', kind: 'epg-import', parser: 'xmltv', extensions: ['xmltv', 'xml'],
  });
  assert.deepEqual(manifest.extensions, ['xmltv', 'xml']);
  assert.deepEqual(importAdapterApi.normalizeManifests([manifest]), [manifest]);
  assert.throws(() => importAdapterApi.normalizeManifests([manifest, manifest]), /Duplicate/);
  assert.throws(() => importAdapterApi.normalizeManifests(Array(21).fill(manifest)), /Invalid adapter manifest list/);
  const registry = importAdapterApi.createManifestRegistry();
  registry.register(manifest);
  assert.equal(registry.get('custom.xmltv').parser, 'xmltv');
  assert.throws(() => registry.register(manifest), /Duplicate/);
  assert.throws(() => importAdapterApi.validateManifest({ ...manifest, script: 'require("fs")' }), /unsupported fields/);
  assert.throws(() => importAdapterApi.validateManifest({ ...manifest, parser: 'javascript' }), /built-in parser/);
  assert.throws(() => importAdapterApi.validateManifest({ ...manifest, kind: 'playlist-import' }), /compatible built-in/);
  assert.match(html, /import-adapter-api\.js/);
  assert.match(app, /assertTextInput\('m3u'/);
  assert.match(app, /assertTextInput\('xmltv'/);
  assert.match(app, /assertRecordCount\('xmltv'/);
});

test('active engine indicator localizes direct starts, fallback, and stopped states', () => {
  const state = { lang: 'fa', playing: { activeEngine: '' }, playStats: {} };
  const status = { textContent: '', dataset: {} };
  const emptyStats = engine => ({ engine, freshness: 'current', resolution: null, bitrate: null, buffer: null, liveLatency: null, dropped: null, codec: null });
  const engineLabel = engine => ({ libvlc: state.lang === 'fa' ? 'libVLC توکار' : 'Embedded libVLC', 'html5-native': state.lang === 'fa' ? 'HTML5 بومی' : 'HTML5 native', stopped: state.lang === 'fa' ? 'متوقف' : 'Stopped', failed: state.lang === 'fa' ? 'پخش ناموفق' : 'Playback failed' })[engine] || (state.lang === 'fa' ? 'شروع نشده' : 'Not started');
  const setEngine = new Function('state', 'document', 'emptyPlayStats', 'renderPlayStats', 'playbackEngineLabel', 'playbackSessionTelemetry', 'window', `${engineLabelSource}; return setActivePlaybackEngine;`)(state, { getElementById: id => id === 'infoEngine' ? status : null }, emptyStats, () => {}, engineLabel, null, {});
  setEngine('libvlc');
  assert.equal(status.textContent, 'libVLC توکار');
  assert.equal(status.dataset.engineState, 'active');
  assert.equal(state.playStats.engine, 'libvlc');
  state.lang = 'en';
  setEngine('html5-native');
  assert.equal(status.textContent, 'HTML5 native');
  setEngine('stopped');
  assert.equal(status.textContent, 'Stopped');
  assert.equal(status.dataset.engineState, 'idle');
  setEngine('failed');
  assert.equal(status.textContent, 'Playback failed');
  assert.equal(status.dataset.engineState, 'failed');
  state.lang = 'fa';
  setEngine('failed');
  assert.equal(status.textContent, 'پخش ناموفق');
  assert.equal(state.playing.activeEngine, 'failed');
  const failover = app.slice(app.indexOf('function failoverToNextMirror('), app.indexOf('function beginPlaybackAttempt('));
  assert.equal((failover.match(/setActivePlaybackEngine\('failed'\)/g) || []).length, 2);
  const playCurrentSource = app.slice(app.indexOf('async function playCurrentSource('), app.indexOf('function playbackTroubleshootingHint('));
  assert.equal((playCurrentSource.match(/setActivePlaybackEngine\('failed'\)/g) || []).length, 2);
  assert.equal((playCurrentSource.match(/failoverToNextMirror\(channel, 'invalid stream URL'\)/g) || []).length, 2, 'a bad link moves on to the next mirror');
  const stopPlayback = app.slice(app.indexOf('function stopPlayback('), app.indexOf('function toggleMute('));
  assert.ok(stopPlayback.indexOf("setActivePlaybackEngine('stopped')") > stopPlayback.indexOf("if (state.playing.activeEngine === 'libvlc')"));
});

test('playback engine preference is normalized and safely selects only available engines', () => {
  assert.deepEqual(policy.ENGINE_PREFERENCES, ['auto', 'libvlc', 'browser']);
  assert.equal(policy.normalizeEnginePreference('libvlc'), 'libvlc');
  assert.equal(policy.normalizeEnginePreference('untrusted-engine'), 'auto');
  assert.equal(policy.selectInitialEngine({ preference: 'auto', isHls: true, hlsSupported: true }), 'hls.js');
  assert.equal(policy.selectInitialEngine({ preference: 'libvlc', libVlcAvailable: true, isHls: true, hlsSupported: true }), 'libvlc');
  assert.equal(policy.selectInitialEngine({ preference: 'libvlc', libVlcAvailable: false, isHls: true, hlsSupported: true }), 'hls.js');
  assert.equal(policy.selectInitialEngine({ preference: 'browser', isHls: true, hlsSupported: true }), 'hls.js');
  assert.equal(policy.selectInitialEngine({ preference: 'auto', isHls: false, hlsSupported: false }), 'html5-native');
  assert.equal(policy.selectInitialEngine({ preference: 'libvlc', libVlcAvailable: true, forceNativeFallback: true }), 'html5-native');
});

test('renderer exposes a persisted, explicit playback engine selection', () => {
  assert.match(html, /id="settingPlaybackEngine"/);
  assert.match(app, /settingPlaybackEngine: \$\('settingPlaybackEngine'\)/);
  assert.match(app, /normalizeEnginePreference\(s\.playbackEngine\)/);
  assert.match(app, /bindSetting\(el\.settingPlaybackEngine, 'playbackEngine'/);
  assert.match(app, /selectInitialEngine\(/);
  assert.match(app, /startEmbeddedLibVlc\(channel, idx, url, requestId\)/);
  assert.match(app, /setOpt\('settingPlaybackEngine','libvlc'/);
  assert.match(html, /id="infoEngineLabel" data-i18n="playbackEngine"/);
  assert.match(html, /id="infoEngine" data-engine-state="idle" role="status" aria-live="polite" aria-atomic="true" aria-labelledby="infoEngineLabel"/);
  assert.match(fs.readFileSync(path.join(__dirname, '../renderer/styles.css'), 'utf8'), /#infoEngine\[data-engine-state="active"\]/);
  assert.match(app, /function setActivePlaybackEngine\(engine\)/);
  assert.match(app, /status\.textContent = playbackEngineLabel\(engine\)/);
});

test('smart playback fallback retries the current HLS source with an alternate engine for eligible failures', () => {
  const base = { autoFailover: true, activeEngine: 'hls.js', isHls: true, alternativeAlreadyTried: false };
  for (const reason of ['startup-timeout', 'media', 'unsupported']) {
    assert.equal(policy.shouldAttemptAlternativeEngine({ ...base, reason }), true, `${reason} should try the alternate engine`);
  }
});

test('smart playback fallback does not loop, switch on network failure, or run when disabled', () => {
  const base = { autoFailover: true, activeEngine: 'hls.js', isHls: true, alternativeAlreadyTried: false };
  assert.equal(policy.shouldAttemptAlternativeEngine({ ...base, reason: 'network' }), false);
  assert.equal(policy.shouldAttemptAlternativeEngine({ ...base, reason: 'media', alternativeAlreadyTried: true }), false);
  assert.equal(policy.shouldAttemptAlternativeEngine({ ...base, reason: 'media', autoFailover: false }), false);
  assert.equal(policy.shouldAttemptAlternativeEngine({ ...base, reason: 'media', activeEngine: 'html5-native' }), false);
  assert.equal(policy.shouldAttemptAlternativeEngine({ ...base, reason: 'media', preference: 'browser' }), false);
  assert.equal(policy.shouldAttemptAlternativeEngine({ ...base, reason: 'media', isHls: false }), false);
  assert.equal(policy.shouldAttemptAlternativeEngine({ ...base, reason: 'media', activeEngine: 'libvlc' }), true);
});

test('stale libVLC start completions cannot change volume or fail over a newer source', async () => {
  const channel = { key: 'channel-1', sources: [{ url: 'https://media.example/one.m3u8' }, { url: 'https://media.example/two.m3u8' }] };
  for (const outcome of ['resolve', 'reject']) {
    const state = { playing: { activeEngine: 'libvlc', channelKey: channel.key, sourceIndex: 0 } };
    const calls = { control: 0, native: 0, failover: 0, cleared: 0 };
    let settle;
    const desktopAPI = {
      playLibVlc: () => new Promise((resolve, reject) => { settle = outcome === 'resolve' ? resolve : reject; }),
      controlLibVlc: async () => { calls.control++; return { ok: true }; },
    };
    const { start } = makeLibVlcStarter(state, desktopAPI, calls);
    assert.equal(start(channel, 0, channel.sources[0].url, 7), true);
    state.playing.sourceIndex = 1;
    if (outcome === 'resolve') settle({ ok: true }); else settle(new Error('late start failure'));
    await new Promise(resolve => setImmediate(resolve));
    assert.deepEqual(calls, { control: 0, native: 0, failover: 0, cleared: 0 });
  }
});

test('same-channel/source libVLC retries invalidate the previous attempt and its late completion', async () => {
  const channel = { key: 'channel-1', sources: [{ url: 'https://media.example/one.m3u8' }] };
  for (const outcome of ['resolve', 'reject']) {
    const state = { playing: { activeEngine: 'libvlc', channelKey: channel.key, sourceIndex: 0 } };
    const calls = { control: 0, native: 0, failover: 0, cleared: 0, stops: 0 };
    const pending = [];
    const desktopAPI = {
      playLibVlc: payload => new Promise((resolve, reject) => pending.push({ payload, resolve, reject })),
      controlLibVlc: async () => { calls.control++; return { ok: true }; },
    };
    const { start, getAttemptId } = makeLibVlcStarter(state, desktopAPI, calls);
    assert.equal(start(channel, 0, channel.sources[0].url, 7), true);
    const firstAttemptId = getAttemptId();
    assert.equal(start(channel, 0, channel.sources[0].url, 7), true);
    const secondAttemptId = getAttemptId();
    assert.notEqual(secondAttemptId, firstAttemptId);
    assert.equal(calls.stops, 1);
    if (outcome === 'resolve') pending[0].resolve({ ok: true, attemptId: firstAttemptId });
    else pending[0].reject(new Error('late start failure'));
    await new Promise(resolve => setImmediate(resolve));
    assert.deepEqual(calls, { control: 0, native: 0, failover: 0, cleared: 0, stops: 1 });
    assert.equal(pending[0].payload.attemptId, firstAttemptId);
    assert.equal(pending[1].payload.attemptId, secondAttemptId);
  }
});

test('current libVLC startup errors fall back to native once before trying another mirror', async () => {
  const channel = { key: 'channel-1', sources: [{ url: 'https://media.example/one.m3u8' }] };
  for (const nativeResult of [true, false]) {
    const state = { playing: { activeEngine: 'libvlc', channelKey: channel.key, sourceIndex: 0 } };
    const calls = { control: 0, native: 0, failover: 0, cleared: 0, nativeResult };
    const desktopAPI = {
      playLibVlc: () => Promise.reject(new Error('startup failure')),
      controlLibVlc: async () => { calls.control++; return { ok: true }; },
    };
    const { start } = makeLibVlcStarter(state, desktopAPI, calls);
    assert.equal(start(channel, 0, channel.sources[0].url, 7), true);
    await new Promise(resolve => setImmediate(resolve));
    assert.equal(calls.native, 1);
    assert.equal(calls.failover, nativeResult ? 0 : 1);
    assert.equal(calls.cleared, 1);
    assert.equal(calls.control, 0);
  }
});

test('renderer fallback is a bounded same-source retry and does not probe in the background', () => {
  assert.match(app, /tryAlternativePlaybackFallback\(channel, idx, 'media'\)/);
  assert.match(app, /tryLibVlcPlaybackFallback\(/);
  assert.match(app, /playLibVlc\(/);
  assert.equal((app.match(/window\.desktopAPI\.playLibVlc\(\{/g) || []).length, 1, 'all libVLC starts should share one bounded start path');
  assert.match(app, /playCurrentSource\(channel, \{ forceNativeFallback: true, playbackRequestId: requestId \}\)/);
  assert.match(app, /libVlcFallbackSources\.add\(sourceIndex\)/);
  assert.match(html, /playback-engine-policy\.js/);
  const fallback = app.slice(app.indexOf('function tryLibVlcPlaybackFallback'), app.indexOf('function getSourceLabel'));
  assert.doesNotMatch(fallback, /fetch\s*\(/);
});

test('libVLC is an embedded optional adapter with trusted IPC and bundled-runtime lookup', () => {
  assert.equal(packageJson.dependencies['electron-vlc-player'], '1.0.2');
  assert.ok(packageJson.build.extraResources.some(resource => resource.from === 'vendor/vlc' && resource.to === 'vlc'));
  assert.match(main, /path\.join\(process\.resourcesPath, 'vlc'\)/);
  assert.match(main, /new VlcPlayer\(\{/);
  assert.match(main, /if \(!isTrustedRenderer\(event\)\) return \{ ok: false/);
  assert.match(main, /\['http:', 'https:'\]\.includes\(parsed\.protocol\)/);
  assert.match(preload, /getLibVlcStatus/);
  assert.match(preload, /playLibVlc/);
  assert.match(preload, /controlLibVlc/);
});

test('M3U inline header parsing preserves query separators and decodes percent-encoded values', () => {
  assert.deepEqual(parseInlineHeaders('User-Agent=Example%2F1&Referer=https://provider.example/live?sig=a%2Bb&part=2&Origin=https://provider.example/path'), [
    ['User-Agent', 'Example/1'],
    ['Referer', 'https://provider.example/live?sig=a+b&part=2'],
    ['Origin', 'https://provider.example/path'],
  ]);
});

test('stream URL validation preserves signed query bytes and order', () => {
  const signedUrl = 'https://ExAmple.test/live%2Fmain.m3u8?b=2&a=1+2&token=AbC%2f';
  assert.equal(safeHttpUrl(signedUrl), signedUrl);
  assert.equal(safeHttpUrl('file:///etc/passwd'), '');
  assert.equal(safeHttpUrl('https://user:pass@example.test/live.m3u8'), '');

  const mediaUrl = safeMediaSourceUrl(signedUrl);
  assert.equal(new URL(mediaUrl).search, new URL(signedUrl).search);
  assert.equal(safeMediaSourceUrl('javascript:alert(1)'), '');
  assert.equal(safeMediaSourceUrl('data:text/html,<svg onload=alert(1)>'), '');
  assert.equal(safeMediaSourceUrl('file:///etc/passwd'), '');
  assert.match(app, /el\.video\.src = mediaUrl/);
});

test('per-source playback headers are editable, persisted locally, validated, and passed to supported engines', () => {
  assert.match(html, /id="btnStreamHeaders"/);
  assert.match(html, /id="streamHeadersModal"/);
  assert.match(html, /streamHeadersSafety/);
  assert.match(app, /streamHeaderOverrides: \{\}/);
  assert.match(app, /function streamHeaderOverrideKey\(/);
  assert.match(app, /return raw;/);
  assert.match(app, /keep the playlist's original query bytes\/order intact \(signed URLs\)/);
  assert.match(app, /function getEffectiveStreamHeaders\(/);
  assert.match(app, /function saveStreamHeaders\(/);
  assert.match(app, /function resetStreamHeaders\(/);
  assert.match(app, /headers\.userAgent/);
  assert.match(app, /headers\.referer/);
  assert.match(main, /if \(!isTrustedRenderer\(event\)\) return \{ ok: false, error: 'Untrusted renderer\.' \}/);
  assert.match(main, /cleanHeaderUrl\(rule\.origin, true\)/);
  assert.match(main, /cleanStreamHeaderValue\(rule\.ua, 512\)/);
  assert.match(main, /Never send source-specific headers to unrelated hosts/);
  assert.match(app, /Split only at recognized header names so '&' in a Referer query is preserved/);
  assert.match(app, /http-401/);
  assert.match(app, /http-403/);
});

test('Windows build stages only the pinned official VLC runtime and verifies its SHA-256', () => {
  assert.equal(packageJson.scripts['stage:vlc'], 'pwsh -NoProfile -File scripts/stage-vlc-runtime.ps1');
  assert.match(stageVlc, /\$version = '3\.0\.24'/);
  assert.match(stageVlc, /https:\/\/download\.videolan\.org\/pub\/videolan\/vlc\/\$version\/win64\/\$archiveName/);
  assert.match(stageVlc, /FCF30850371AD10C9373CC4F0F4501E7DEE49E3E9AE9F20C72FB2661A1CA6323/);
  assert.match(stageVlc, /Get-FileHash -Path \$archivePath -Algorithm SHA256/);
  assert.match(stageVlc, /VLC-RUNTIME-NOTICE\.txt/);
  assert.match(workflow, /Download and verify VLC runtime payload[\s\S]*?npm run stage:vlc/);
});

test('Windows native VLC rebuild patches the addon once, completely, or not at all', t => {
  assert.equal(packageJson.scripts['prerebuild:vlc'], 'node scripts/patch-vlc-native.js');
  const addonRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'electron-vlc-player-fixture-'));
  t.after(() => fs.rmSync(addonRoot, { recursive: true, force: true }));
  const nativeRoot = path.join(addonRoot, 'src', 'native');
  fs.mkdirSync(nativeRoot, { recursive: true });
  fs.writeFileSync(path.join(addonRoot, 'package.json'), JSON.stringify({ version: '1.0.2' }));
  const read = file => fs.readFileSync(path.join(nativeRoot, file), 'utf8');
  const files = [...new Set(REPLACEMENTS.map(([file]) => file))];
  const write = skip => files.forEach(file => fs.writeFileSync(path.join(nativeRoot, file),
    REPLACEMENTS.filter(item => item[0] === file && item !== skip).map(item => item[1]).join('\n// ----\n').replace(/\n/g, '\r\n')));

  // A source that changed in one place is refused before any file is touched.
  write(REPLACEMENTS.at(-1));
  const untouched = files.map(read);
  assert.throws(() => patchVlcNative(addonRoot), /refusing to patch an unknown source layout/);
  assert.deepEqual(files.map(read), untouched);

  write();
  assert.equal(patchVlcNative(addonRoot), true);
  assert.match(read('embed_win.cc'), /#define NOMINMAX\n#define WIN32_LEAN_AND_MEAN\n#include <windows\.h>/);
  // libVLC's blocking stop runs only on the worker thread, and callbacks never query libVLC.
  assert.doesNotMatch(read('vlc_binding.cc'), /p_libvlc_media_player_stop/);
  assert.match(read('vlc_state.cc'), /std::thread\(\[mp, media\]\(\) \{\n    if \(mp && p_libvlc_media_player_stop\)/);
  assert.doesNotMatch(read('libvlc_dynload.cc') + read('vlc_events.cc'), /p_libvlc_\w+_get_/);
  assert.equal(patchVlcNative(addonRoot), false);

  fs.writeFileSync(path.join(addonRoot, 'package.json'), JSON.stringify({ version: '1.0.3' }));
  assert.throws(() => patchVlcNative(addonRoot), /Review the native source patch before upgrading/);
});
