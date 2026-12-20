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
  assert.match(app, /fetchPublicationManifest\(force\)/);
  assert.match(app, /fetchTextWithFallback\(pack\.path, PLAYLIST_REQUEST_TIMEOUT_MS, fetchOptions\)/);
  assert.match(app, /Loaded playlist from local cache fallback/);
  assert.match(app, /s\.length > 1800000/);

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

test('category pills wrap without an internal scroll area; compact first-screen rules exist', () => {
  assert.match(css, /\.group-pills\s*\{[^}]*max-height:\s*none;[^}]*overflow:\s*visible/s);
  assert.match(css, /\.topbar\s*\{[^}]*padding:\s*10px 14px/s);
  assert.match(css, /\.player-controls\.glass\s*\{[^}]*padding:\s*8px 10px/s);
  assert.match(html, /compact-ui\.css/);
});
