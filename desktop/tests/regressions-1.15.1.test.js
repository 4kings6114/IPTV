const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const root = path.resolve(__dirname, '..');
// Windows checkouts may use CRLF line endings.
const read = file => fs.readFileSync(path.join(root, file), 'utf8').replace(/\r\n/g, '\n');
const app = read('renderer/app.js');
const html = read('renderer/index.html');
const main = read('main.js');
const policy = require('../renderer/playback-engine-policy');

function block(start, end) {
  const from = app.indexOf(start);
  const to = app.indexOf(end, from);
  assert.ok(from !== -1 && to !== -1, `missing block ${start}`);
  return app.slice(from, to);
}

/** Walks the markup and returns each element id with the chain of its ancestors. */
function ancestorsById(source) {
  const voids = new Set(['area', 'base', 'br', 'col', 'embed', 'hr', 'img', 'input', 'link', 'meta', 'source', 'track', 'wbr']);
  const clean = source.replace(/<!--[\s\S]*?-->/g, '').replace(/<(script|style)\b[^>]*>[\s\S]*?<\/\1>/gi, '');
  const stack = [];
  const found = new Map();
  for (const match of clean.matchAll(/<(\/?)([a-z][\w-]*)((?:"[^"]*"|'[^']*'|[^'">])*)>/gi)) {
    const tag = match[2].toLowerCase();
    if (match[1]) {
      const open = stack.pop();
      assert.equal(open && open.tag, tag, `unexpected </${tag}>`);
      continue;
    }
    const id = (match[3].match(/\sid="([^"]+)"/) || [])[1] || '';
    const className = (match[3].match(/\sclass="([^"]+)"/) || [])[1] || '';
    if (id) found.set(id, stack.map(item => item.id || item.className));
    if (!voids.has(tag) && !/\/$/.test(match[3])) stack.push({ tag, id, className });
  }
  assert.deepEqual(stack.map(item => item.tag), [], 'every element is closed');
  return found;
}

test('markup is balanced and Settings stays inside the visible app shell', () => {
  const nodes = ancestorsById(html);
  const settings = nodes.get('settingsView');
  assert.deepEqual(settings, nodes.get('mainContent'), 'Settings and the player view are siblings');
  assert.ok(settings.includes('app') && settings.includes('main'), settings.join(' > '));
});

test('the renderer never calls the native prompt, which Electron does not support', () => {
  assert.doesNotMatch(app, /(?<![\w.])(?:window\.)?prompt\(/);
  for (const id of ['appDialog', 'appDialogInput', 'appDialogActions', 'appDialogOk', 'appDialogCancel']) {
    assert.match(html, new RegExp(`id="${id}"`));
  }
});

test('every data-i18n key exists in both languages', () => {
  const fa = block('    fa: {', '\n    en: {');
  const en = block('    en: {', '\n  };');
  for (const [, key] of html.matchAll(/data-i18n="([^"]+)"/g)) {
    for (const table of [fa, en]) assert.match(table, new RegExp(`(?:^|[\\s,{])['"]?${key}['"]?:`), key);
  }
});

test('non-HLS streams can move from the browser engine to libVLC once, in automatic modes only', () => {
  const base = { autoFailover: true, activeEngine: 'html5-native', isHls: false, reason: 'unsupported' };
  assert.equal(policy.shouldAttemptAlternativeEngine(base), true);
  assert.equal(policy.shouldAttemptAlternativeEngine({ ...base, alternativeAlreadyTried: true }), false);
  assert.equal(policy.shouldAttemptAlternativeEngine({ ...base, preference: 'browser' }), false);
  assert.equal(policy.shouldAttemptAlternativeEngine({ ...base, activeEngine: 'libvlc' }), false);
  assert.match(app, /if \(tryLibVlcPlaybackFallback\(ch, state\.playing\.sourceIndex, 'unsupported'\)\) return;/);
});

test('XMLTV times parse with and without seconds', () => {
  const parse = vm.runInNewContext(`${block('function parseEpgDate(', '\n  function isValidXmltvText')}; parseEpgDate`);
  assert.equal(parse('20261210120000 +0330').toISOString(), '2026-12-10T08:30:00.000Z');
  assert.equal(parse('202612101200 +0330').toISOString(), '2026-12-10T08:30:00.000Z');
  assert.equal(parse('202612101200').toISOString(), '2026-12-10T12:00:00.000Z');
  assert.equal(parse('nonsense'), null);
});

test('Play restarts the channel when Stop released the media source', () => {
  const calls = [];
  const context = {
    hlsInstance: null, window: {},
    state: { playing: { activeEngine: 'stopped', channelKey: 'a' }, filteredChannels: [] },
    el: { video: { paused: true, getAttribute: () => null, play: () => calls.push('play') } },
    playChannelByKey: key => calls.push(key),
  };
  vm.runInNewContext(`${block('function togglePlayPause(', '\n  function playRelative')}; togglePlayPause();`, context);
  assert.deepEqual(calls, ['a']);
});

test('an active PIN lock guards every control that would remove it', () => {
  const source = block('function isParentalControlLocked(', '\n  function showParentalPinRequired');
  const locked = (settings, unlocked) => vm.runInNewContext(`${source}; isParentalControlLocked()`, {
    state: { settings, parentalPinHash: 'h', parentalPinSalt: 's', parentalUnlocked: unlocked },
  });
  assert.equal(locked({ parentalEnabled: true }, false), true);
  assert.equal(locked({ parentalEnabled: true }, true), false);
  assert.equal(locked({ parentalEnabled: false }, false), false);
  for (const button of ['setPinBtn', 'clearPinBtn']) {
    assert.match(app, new RegExp(`${button}\\.addEventListener\\('click', (?:async )?\\(\\) => \\{\\n\\s+if \\(isParentalControlLocked\\(\\)\\)`));
  }
});

test('a local playlist over the storage quota is kept for the session and never blocks saving', () => {
  let stored = '';
  const context = {
    localStorage: { setItem(_key, value) { if (value.length > 4000) throw new Error('QuotaExceededError'); stored = value; } },
    STORAGE_KEY: 'k', logEvent() {}, showToast() {}, t: key => key, captureProfileSnapshot: () => ({ customSources: context.state.customSources }),
    el: { volumeRange: { value: '80' } },
    state: { lang: 'en', recent: [], customSources: [], profileData: {}, activeProfileId: 'default', settings: { theme: 'dark' } },
  };
  vm.createContext(context);
  vm.runInContext(block('let persistFailureReported', '\n  function loadPersisted'), context);
  context.addLocalSource({ id: 'small', content: 'x'.repeat(1500) });
  assert.equal(JSON.parse(stored).customSources.length, 1);
  assert.equal(stored.split('x'.repeat(1500)).length, 2, 'local content is stored once, not once per profile copy');
  context.addLocalSource({ id: 'large', content: 'y'.repeat(9000) });
  context.state.settings.theme = 'ocean';
  assert.equal(context.persist(), true);
  assert.equal(JSON.parse(stored).settings.theme, 'ocean');
  assert.deepEqual(context.state.customSources.map(source => source.id), ['small', 'large'], 'still usable now');
  assert.deepEqual(JSON.parse(stored).customSources.map(source => source.id), ['small']);
});

test('the update check offers stable desktop releases only', () => {
  assert.match(app, /releases\?per_page=100/);
  assert.match(app, /!r\.draft && !r\.prerelease/);
});

test('privileged main-process handlers verify the calling page', () => {
  for (const channel of ['open-external', 'open-in-vlc', 'set-network-preferences', 'save-text-file']) {
    const from = main.indexOf(`ipcMain.handle('${channel}'`);
    assert.notEqual(from, -1);
    assert.match(main.slice(from, from + 220), /isTrustedRenderer\(event\)/, channel);
  }
  assert.match(main, /child\.once\('error', reject\)/);
});

test('a cached guide is shown at once and then refreshed from the network, unless the user imported it', async () => {
  const run = async imported => {
    const store = new Map(imported ? [['4kings_desktop_epg_local', '1']] : []);
    const timers = [];
    const nodes = [{ getAttribute: () => '', getElementsByTagName: () => [], textContent: '' }];
    const context = {
      el: {}, renderEpgGuide() {},
      state: { lang: 'en', playing: {}, epg: { loaded: false, loading: false, lastFetch: 0, map: {} } },
      window: { desktopAPI: { getCachedEpg: async () => '<tv></tv>' } },
      document: { getElementById: () => null },
      localStorage: { getItem: k => store.get(k) || null, setItem: (k, v) => store.set(k, v), removeItem: k => store.delete(k) },
      DOMParser: class { parseFromString() { return { getElementsByTagName: name => name === 'tv' ? nodes : [] }; } },
      setTimeout: fn => timers.push(fn), isValidXmltvText: () => true, epgNorm: String,
      logEvent() {}, showToast() {}, getChannelByKey: () => null, renderSmartHome() {},
    };
    vm.createContext(context);
    vm.runInContext(block("const EPG_LOCAL_GUIDE_KEY", '\n  function epgOffsetMs('), context);
    assert.equal(await context.fetchEpg(), true);
    return { timers: timers.length, lastFetch: context.state.epg.lastFetch };
  };
  assert.deepEqual(await run(false), { timers: 1, lastFetch: 0 });
  const kept = await run(true);
  assert.equal(kept.timers, 0);
  assert.ok(kept.lastFetch > 0);
  assert.match(app, /const updated = await fetchEpg\('', '', true\)/, 'Refresh EPG skips the disk cache');
});

test('a focused button keeps Space and Enter only, so other shortcuts still work', () => {
  assert.doesNotMatch(app, /const typing = \[[^\]]*'button'/);
  assert.match(app, /if \(typing \|\| activatesControl\) return;/);
});

test('both Pin controls share one state and a second app copy focuses the first', () => {
  assert.doesNotMatch(app, /\.pinned = !/);
  assert.match(main, /requestSingleInstanceLock\(\)/);
  assert.match(main, /app\.on\('second-instance'/);
});
