const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');

const root = path.resolve(__dirname, '..');
const app = fs.readFileSync(path.join(root, 'renderer/app.js'), 'utf8');
const html = fs.readFileSync(path.join(root, 'renderer/index.html'), 'utf8');
const main = fs.readFileSync(path.join(root, 'main.js'), 'utf8');
const css = fs.readFileSync(path.join(root, 'renderer/compact-ui.css'), 'utf8');
const styles = fs.readFileSync(path.join(root, 'renderer/styles.css'), 'utf8');
const appIcon = fs.readFileSync(path.join(root, 'assets/icon.png'));
const windowsIcon = fs.readFileSync(path.join(root, 'assets/icon.ico'));

function extractBlock(startMarker, endMarker) {
  const start = app.indexOf(startMarker);
  const end = app.indexOf(endMarker, start);
  assert.notEqual(start, -1, `missing ${startMarker}`);
  assert.notEqual(end, -1, `missing ${endMarker}`);
  return app.slice(start, end).trim();
}

test('visible diagnostics and About buttons have click handlers', () => {
  const bindings = {
    btnPlaylistAudit: 'auditButton.addEventListener',
    btnMirrorTrendReport: 'mirrorTrendButton.addEventListener',
    btnSuggestEpgMappings: 'epgSuggestionButton.addEventListener',
    btnProbePlaylistLinks: 'linkProbeButton.addEventListener',
    btnCreateCleanPlaylist: 'cleanPlaylistButton.addEventListener',
    btnCopyDiag: 'el.btnCopyDiag.addEventListener',
    btnClearDiag: 'el.btnClearDiag.addEventListener',
    btnShowPlaylistChanges: 'playlistChangeButton.addEventListener',
    btnOpenRepo: 'el.btnOpenRepo.addEventListener',
    btnOpenReleases: 'el.btnOpenReleases.addEventListener',
    btnStreamHeaders: 'el.btnStreamHeaders.addEventListener',
    btnApplySettings: 'el.btnApplySettings.addEventListener',
    btnToggleSmartHome: 'el.btnToggleSmartHome.addEventListener',
  };
  for (const [id, binding] of Object.entries(bindings)) {
    assert.match(html, new RegExp(`id="${id}"`), `${id} exists in the UI`);
    assert.ok(app.includes(binding), `${id} is click-bound`);
  }
  assert.match(app, /el\.btnOpenRepo\.addEventListener\('click',[\s\S]{0,100}openExternal\(REPO_WEB\)/);
  assert.match(app, /el\.btnOpenReleases\.addEventListener\('click',[\s\S]{0,120}openExternal\(RELEASES_URL\)/);
  assert.match(main, /ipcMain\.handle\('open-external',[\s\S]{0,200}\^https\?:/);
});

test('About external-link action invokes the desktop bridge', async () => {
  const code = extractBlock('async function openExternal(url)', '\n  function refreshActivePlaylistOnStartup');
  const calls = [];
  const context = { window: { desktopAPI: { openExternal: async url => { calls.push(url); return { ok: true }; } } } };
  vm.runInNewContext(`${code}; this.openExternal = openExternal;`, context);
  await context.openExternal('https://github.com/4kings6114/IPTV');
  await context.openExternal('https://github.com/4kings6114/IPTV/releases');
  assert.deepEqual(calls, ['https://github.com/4kings6114/IPTV', 'https://github.com/4kings6114/IPTV/releases']);
});

test('repository playlists are fetched with a short timeout and checked against the publication manifest', async () => {
  assert.match(app, /PLAYLIST_REQUEST_TIMEOUT_MS = 12000/);
  assert.match(app, /MANIFEST_REQUEST_TIMEOUT_MS = 6000/);
  assert.match(app, /fetchPublicationManifest\(force, diagnostics\)/);
  assert.match(app, /fetchTextWithFallback\(pack\.path, PLAYLIST_REQUEST_TIMEOUT_MS, \{ \.\.\.fetchOptions, stage: 'primary' \}\)/);
  assert.match(app, /Main list is ready; mirror files are still downloading in the background/);
  assert.match(app, /fetchRepositoryFile\(\{ \.\.\.repoRequest, timeoutMs \}\)/);
  assert.match(html, /id="btnTestRepository"/);
  assert.match(app, /Loaded last-good playlist bundle from local cache/);
  assert.match(app, /totalLength > 8000000/);
  assert.match(app, /function openPlaylistCacheDb\(/);
  assert.match(app, /alternativesText/);
  assert.match(app, /backupText/);

  const code = extractBlock('function countM3uEntries(', '\n  async function fetchPublicationManifest');
  const { webcrypto, createHash } = require('node:crypto');
  const { TextEncoder } = require('node:util');
  const text = '#EXTM3U\n#EXTINF:-1,One\nhttps://example.invalid/one.m3u8\n';
  const bytes = new TextEncoder().encode(text);
  const context = { crypto: webcrypto, TextEncoder };
  vm.runInNewContext(`${code}; this.validatePublishedPlaylist = validatePublishedPlaylist;`, context);
  const manifest = { revision: 'test-revision', files: { 'playlist.m3u': {
    bytes: bytes.byteLength,
    channels: 1,
    sha256: createHash('sha256').update(bytes).digest('hex'),
  } } };
  const valid = await context.validatePublishedPlaylist(text, 'playlist.m3u', manifest);
  assert.equal(valid.channelCount, 1);
  assert.equal(valid.revision, 'test-revision');
  await assert.rejects(() => context.validatePublishedPlaylist(text + ' ', 'playlist.m3u', manifest), /size does not match/);
  await assert.rejects(() => context.validatePublishedPlaylist(text, 'playlist.m3u', {
    ...manifest, files: { 'playlist.m3u': { ...manifest.files['playlist.m3u'], sha256: '0'.repeat(64) } },
  }), /checksum does not match/);
  await assert.rejects(() => context.validatePublishedPlaylist('#EXTM3U\n', 'playlist.m3u', null), /no complete channel entries/);
});

test('repository diagnostic button checks only publication metadata, never channel streams', () => {
  const code = extractBlock('async function testRepositoryConnection()', '\n    async function refreshChannelsFromRepo');
  assert.match(code, /candidateUrls\('publication\.json'\)/);
  assert.match(code, /fetchTextRequest\(/);
  assert.doesNotMatch(code, /\.m3u|playChannel|probePlaylist|playback/i);
  assert.match(app, /The repository host could not be resolved/);
  assert.match(app, /A secure TLS connection to the repository failed/);
  assert.match(app, /Safe request diagnostics/);
});

test('repository diagnostics name the stage and response class without leaking full URLs', () => {
  const code = extractBlock('function formatRepositoryDiagnostic(', '\n  function countM3uEntries');
  const context = { state: { lang: 'en' } };
  vm.runInNewContext(`${code}; this.formatRepositoryDiagnostic = formatRepositoryDiagnostic;`, context);
  const line = context.formatRepositoryDiagnostic({ stage: 'primary', source: 'raw', kind: 'http', statusCode: 503, elapsedMs: 850 });
  assert.match(line, /main playlist/);
  assert.match(line, /GitHub Raw/);
  assert.match(line, /HTTP 503/);
  assert.match(line, /850 ms/);
  assert.doesNotMatch(line, /https?:\/\//);
});

test('repository URL parser rejects arbitrary hosts and path traversal before using the trusted bridge', () => {
  const code = extractBlock('function repositoryRequestFromUrl(', '\n  function repositoryDiagnostic');
  const context = { URL };
  vm.runInNewContext(`${code}; this.repositoryRequestFromUrl = repositoryRequestFromUrl;`, context);
  assert.deepEqual(JSON.parse(JSON.stringify(context.repositoryRequestFromUrl('https://4kings6114.github.io/IPTV/playlist.m3u'))),
    { source: 'pages', path: 'playlist.m3u', cacheBust: '' });
  assert.equal(context.repositoryRequestFromUrl('https://example.invalid/IPTV/playlist.m3u'), null);
  assert.equal(context.repositoryRequestFromUrl('https://raw.githubusercontent.com/other/repo/main/playlist.m3u'), null);
  assert.deepEqual(JSON.parse(JSON.stringify(context.repositoryRequestFromUrl('https://raw.githubusercontent.com/4kings6114/IPTV/main/playlist.m3u?_refresh=12345'))),
    { source: 'raw', path: 'playlist.m3u', cacheBust: '12345' });
  assert.equal(context.repositoryRequestFromUrl('https://4kings6114.github.io/IPTV/playlist.m3u?_refresh=oops'), null);
  assert.equal(context.repositoryRequestFromUrl('https://4kings6114.github.io/IPTV/../private'), null);
});

test('repository files use the restricted main-process bridge instead of renderer fetch', async () => {
  const code = extractBlock('function repositoryRequestFromUrl(', '\n  function compactRepositoryDiagnostics');
  const calls = [];
  const context = {
    URL,
    Date,
    Math,
    PLAYLIST_REQUEST_TIMEOUT_MS: 12000,
    window: { desktopAPI: { fetchRepositoryFile: async payload => {
      calls.push(payload);
      return { ok: true, text: '{"schema_version":1}', statusCode: 200, elapsedMs: 4 };
    } } },
    fetch: async () => { throw new Error('renderer fetch should not be used for repository files'); },
  };
  vm.runInNewContext(`${code}; this.fetchTextRequest = fetchTextRequest;`, context);
  const result = await context.fetchTextRequest('https://4kings6114.github.io/IPTV/publication.json?_refresh=123', 6000, 'connection-test');
  assert.equal(result.text, '{"schema_version":1}');
  assert.deepEqual(JSON.parse(JSON.stringify(calls[0])),
    { source: 'pages', path: 'publication.json', cacheBust: '123', timeoutMs: 5000 });
  assert.equal(result.diagnostic.kind, 'ok');
  assert.equal(result.diagnostic.elapsedMs, 4);
});

test('primary playlist is rendered before optional mirror downloads finish and enrichment does not restart playback', () => {
  const code = extractBlock('async function loadAndShowActivePack(', '\n  function showFavorites');
  assert.match(code, /firstRenderComplete/);
  assert.match(code, /onEnrichment: enriched/);
  assert.match(code, /if \(!firstRenderComplete\) pendingEnrichedChannels = enriched/);
  assert.doesNotMatch(code, /function applyEnrichedChannels[\s\S]*?playChannelByKey\(/);
  const loadPack = extractBlock('async function loadPack(', '\n  async function loadCustomPack');
  assert.match(loadPack, /Promise\.allSettled\([\s\S]*?return baseChannels;/);
  assert.doesNotMatch(loadPack, /await Promise\.allSettled\(/, 'optional mirror fetches must not block first render');
  assert.match(loadPack, /alternativesText: '', backupText: ''/);
});

test('playlist refresh keeps the current list until a complete replacement is ready', () => {
  const code = extractBlock('async function loadAndShowActivePack(', '\n  function showFavorites');
  assert.match(code, /const keepCurrentList = state\.nav === 'home' && state\.loadedPackId === pack\.id/);
  assert.match(code, /if \(!keepCurrentList\) \{[\s\S]*?state\.channels = \[\]/);
  assert.match(code, /const groups = computeGroups\(channels\);[\s\S]*?state\.channels = channels;/);
  assert.match(code, /kind: 'stale-current'/);
  assert.match(code, /The previous list was kept/);
  assert.match(code, /selectChannel\(target\.key, false\)/);
  assert.doesNotMatch(code, /playChannelByKey\(/, 'refresh must never issue a playback command');
});

test('playlist connection status displays endpoint, revision, integrity and sanitized errors', () => {
  assert.match(html, /id="playlistConnectionStatus"[^>]*aria-live="polite"/);
  const code = extractBlock('function playlistSourceLabel(', '\n  async function loadPack');
  const box = { textContent: '', className: '' };
  const context = {
    state: { lang: 'en', playlistSync: { kind: 'stale-current', sourceHost: 'raw.githubusercontent.com',
      revision: '1234567890abcdef', verifiedCount: 2, fileCount: 3, at: Date.UTC(2026, 0, 1), error: 'checksum verification failed' } },
    document: { getElementById: id => id === 'playlistConnectionStatus' ? box : null },
  };
  vm.runInNewContext(`${code}; this.renderPlaylistSyncStatus = renderPlaylistSyncStatus;`, context);
  context.renderPlaylistSyncStatus();
  assert.match(box.textContent, /GitHub Raw/);
  assert.match(box.textContent, /1234567890ab/);
  assert.match(box.textContent, /2\/3/);
  assert.match(box.textContent, /checksum verification failed/);
  assert.match(box.className, /warn/);
  assert.doesNotMatch(box.textContent, /https?:\/\//, 'status must not expose stream/source URLs');
});

test('IndexedDB playlist cache stores and restores all verified mirror files', async () => {
  const code = extractBlock('function openPlaylistCacheDb(', '\n  const PROFILE_SCOPED_FIELDS');
  const records = new Map();
  const stores = new Set();
  const db = {
    objectStoreNames: { contains: name => stores.has(name) },
    createObjectStore(name) { stores.add(name); },
    close() {},
    transaction() {
      const tx = {};
      tx.objectStore = () => ({
        put(value, key) { records.set(key, JSON.parse(JSON.stringify(value))); queueMicrotask(() => tx.oncomplete && tx.oncomplete()); },
        get(key) { const req = {}; queueMicrotask(() => { req.result = records.get(key) || null; req.onsuccess && req.onsuccess(); }); return req; },
        clear() { records.clear(); queueMicrotask(() => tx.oncomplete && tx.oncomplete()); },
      });
      return tx;
    },
  };
  const indexedDB = { open() {
    const request = {};
    queueMicrotask(() => { request.result = db; request.onupgradeneeded && request.onupgradeneeded(); request.onsuccess && request.onsuccess(); });
    return request;
  } };
  const local = new Map();
  const localStorage = {
    get length() { return local.size; },
    key(index) { return Array.from(local.keys())[index] || null; },
    getItem(key) { return local.get(key) || null; },
    setItem(key,value) { local.set(key,String(value)); },
    removeItem(key) { local.delete(key); },
  };
  const context = { indexedDB, localStorage };
  vm.runInNewContext(`${code}; this.saveCachedPackText = saveCachedPackText; this.loadCachedPackText = loadCachedPackText; this.clearPackTextCache = clearPackTextCache;`, context);
  await context.saveCachedPackText('full', '#EXTM3U\nprimary', {
    alternativesText: '#EXTM3U\nalternatives', backupText: '#EXTM3U\nbackup', revision: 'rev-1', verified: true,
  });
  const restored = await context.loadCachedPackText('full');
  assert.equal(restored.text, '#EXTM3U\nprimary');
  assert.equal(restored.alternativesText, '#EXTM3U\nalternatives');
  assert.equal(restored.backupText, '#EXTM3U\nbackup');
  assert.equal(restored.revision, 'rev-1');
  await context.clearPackTextCache();
  assert.equal(await context.loadCachedPackText('full'), null);
});

test('recommendation feedback adjusts rank and explains the reason', () => {
  assert.match(app, /feedbackBoost = vote === 'up' \? 55 : vote === 'down' \? -140/);
  assert.match(app, /Because you rated this suggestion helpful/);
  assert.match(app, /Based on your recent viewing/);
});

test('recommendation panel is collapsed on first load and explicitly toggleable', () => {
  assert.match(app, /smartHomeExpanded: false/);
  assert.match(app, /state\.smartHomeExpanded = !state\.smartHomeExpanded/);
  assert.match(html, /id="btnToggleSmartHome"[^>]*aria-expanded="false"/);
});

test('mirror stability report offers 7, 30, 90 day and all-data periods', () => {
  assert.match(html, /id="mirrorTrendPeriod"[\s\S]*value="7"[\s\S]*value="30"[\s\S]*value="90"[\s\S]*value="all"/);
  assert.match(app, /Date\.now\(\) - days \* 24 \* 60 \* 60 \* 1000/);
  assert.match(app, /mirrorTrendPeriod\.addEventListener\('change', renderMirrorStabilityReport\)/);
});

test('approved EPG mappings can be reviewed and removed; suggestions require approval', () => {
  assert.match(app, /state\.epgMappings\[channelKey\] = epgKey/);
  assert.match(app, /data-epg-confirm=/);
  assert.match(app, /data-epg-remove=/);
  assert.match(app, /delete state\.epgMappings\[key\]/);
});

test('playlist change comparison emits filtered, URL-free change rows', () => {
  const code = extractBlock('function comparePlaylistText(', '\n  function announcePlaylistChanges');
  const context = {
    state: { lang: 'en' },
    indexPlaylistEntries(text) {
      const groups = new Map();
      for (const entry of JSON.parse(text)) {
        const matches = groups.get(entry.id) || [];
        matches.push(entry);
        groups.set(entry.id, matches);
      }
      return groups;
    },
  };
  vm.runInNewContext(`${code}; this.comparePlaylistText = comparePlaylistText;`, context);
  const before = JSON.stringify([
    { id: 'one', name: 'News', url: 'https://private.invalid/old', quality: 'HD' },
    { id: 'gone', name: 'Removed', url: 'https://private.invalid/gone', quality: '' },
  ]);
  const after = JSON.stringify([
    { id: 'one', name: 'News HD', url: 'https://private.invalid/new', quality: 'FHD' },
    { id: 'new', name: '<b>Added</b>', url: 'https://private.invalid/new2', quality: '' },
  ]);
  const result = context.comparePlaylistText(before, after);
  assert.deepEqual({ added: result.added, removed: result.removed, updated: result.updated }, { added: 1, removed: 1, updated: 1 });
  assert.deepEqual(Array.from(result.changes, change => change.type).sort(), ['added', 'removed', 'updated']);
  assert.ok(!JSON.stringify(result.changes).includes('private.invalid'), 'diff rows never disclose stream URLs');

  const renderCode = extractBlock('function renderPlaylistChanges(', '\n  function makeSource');
  class FakeNode {
    constructor() { this.children = []; this.textContent = ''; this.className = ''; }
    replaceChildren() { this.children = []; }
    appendChild(child) { this.children.push(child); }
  }
  const output = new FakeNode();
  const select = { value: 'added' };
  const renderContext = {
    state: { lang: 'en', lastPlaylistChanges: result },
    document: {
      getElementById(id) { return id === 'playlistChangeReport' ? output : id === 'playlistChangeFilter' ? select : null; },
      createElement() { return new FakeNode(); },
    },
  };
  vm.runInNewContext(`${renderCode}; this.renderPlaylistChanges = renderPlaylistChanges;`, renderContext);
  renderContext.renderPlaylistChanges();
  const rendered = output.children.map(node => node.textContent).join('\n');
  const renderedRows = output.children.slice(1).map(node => node.textContent).join('\n');
  assert.match(rendered, /Added: 1/);
  assert.match(renderedRows, /Added: <b>Added<\/b>/, 'M3U text is rendered as plain text, not HTML');
  assert.doesNotMatch(renderedRows, /Removed:/);
  assert.doesNotMatch(rendered, /private\.invalid/);
});

test('brand and channel logos use efficient assets and preserve full logo artwork', () => {
  assert.equal(appIcon.toString('ascii', 1, 4), 'PNG');
  assert.equal(appIcon.readUInt32BE(16), 512);
  assert.equal(appIcon.readUInt32BE(20), 512);
  assert.ok(appIcon.length < 250_000, 'app icon stays small enough for quick UI and startup loading');
  const iconCount = windowsIcon.readUInt16LE(4);
  const iconSizes = Array.from({ length: iconCount }, (_, index) => {
    const width = windowsIcon[6 + index * 16] || 256;
    const height = windowsIcon[7 + index * 16] || 256;
    return `${width}x${height}`;
  });
  for (const size of ['16x16', '32x32', '48x48', '64x64', '128x128', '256x256']) assert.ok(iconSizes.includes(size));
  assert.match(styles, /\.channel-logo img\s*\{[^}]*object-fit:\s*contain;[^}]*padding:\s*4px/s);
  assert.match(styles, /\.brand-icon img\s*\{[^}]*object-fit:\s*contain/s);
  assert.match(app, /loading="lazy" decoding="async"/);
  assert.match(html, /id="nowLogoImg"[^>]*decoding="async"/);
});

test('virtualized channel rows recalculate after window resize', () => {
  assert.match(app, /const viewport = Math\.max\(200, el\.channelList\.clientHeight \|\| 600\);[\s\S]{0,160}const count = Math\.ceil\(viewport \/ rowHeight\)/);
  assert.match(app, /window\.addEventListener\('resize',[\s\S]{0,260}channelListResizeFrame[\s\S]{0,260}_onScrollMore/);
});

test('category pills wrap without an internal scroll area; compact first-screen rules exist', () => {
  assert.match(css, /\.group-pills\s*\{[^}]*max-height:\s*none;[^}]*overflow:\s*visible/s);
  assert.match(css, /\.topbar\s*\{[^}]*padding:\s*10px 14px/s);
  assert.match(css, /\.player-controls\.glass\s*\{[^}]*padding:\s*8px 10px/s);
  assert.match(html, /compact-ui\.css/);
});
