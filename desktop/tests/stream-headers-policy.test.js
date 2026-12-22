const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const desktopRoot = path.resolve(__dirname, '..');
const appSource = fs.readFileSync(path.join(desktopRoot, 'renderer/app.js'), 'utf8');
const mainSource = fs.readFileSync(path.join(desktopRoot, 'main.js'), 'utf8');

function loadRendererHelpers() {
  const start = appSource.indexOf('  function streamHeaderOverrideKey');
  const end = appSource.indexOf('  function sanitizeLogoUrl', start);
  assert.notEqual(start, -1);
  assert.notEqual(end, -1);
  const source = appSource.slice(start, end).replace(/^  /gm, '');
  const state = { streamHeaderOverrides: Object.create(null) };
  const context = vm.createContext({
    TextEncoder,
    URL,
    BigInt,
    Object,
    String,
    state,
    isPlainRecord(value) { return !!value && typeof value === 'object' && !Array.isArray(value); },
  });
  vm.runInContext(`${source}\nthis.helpers = { streamHeaderOverrideKey, cleanStreamHeaderValue, normalizeStreamHeaderUrl, getEffectiveStreamHeaders, sanitizeStreamHeaderOverrides };`, context);
  return { ...context.helpers, state };
}

function loadMainHelpers() {
  const start = mainSource.indexOf('function cleanStreamHeaderValue');
  const end = mainSource.indexOf('function cleanVlcHeader', start);
  assert.notEqual(start, -1);
  assert.notEqual(end, -1);
  const context = vm.createContext({ String, URL });
  vm.runInContext(`${mainSource.slice(start, end)}\nthis.helpers = { cleanStreamHeaderValue, cleanHeaderUrl, cleanHeaderHost };`, context);
  return context.helpers;
}

test('source overrides are isolated by exact URL and preserve the playlist URL verbatim', () => {
  const { streamHeaderOverrideKey, getEffectiveStreamHeaders, state } = loadRendererHelpers();
  const first = { url: 'https://EXAMPLE.test/live%2Fone.m3u8?b=2&a=1+2&sig=AbC%2f' };
  const other = { url: 'https://example.test/live%2Ftwo.m3u8?b=2&a=1+2&sig=AbC%2f' };
  state.streamHeaderOverrides[streamHeaderOverrideKey(first)] = {
    userAgent: 'Custom agent', referer: '', origin: '',
  };
  assert.equal(getEffectiveStreamHeaders(first).userAgent, 'Custom agent');
  assert.equal(getEffectiveStreamHeaders(other).userAgent, '');
  assert.equal(first.url, 'https://EXAMPLE.test/live%2Fone.m3u8?b=2&a=1+2&sig=AbC%2f');
});

test('header URLs and host rules reject unsafe input and strip URL credentials', () => {
  const renderer = loadRendererHelpers();
  assert.equal(renderer.normalizeStreamHeaderUrl('https://user:pass@example.test/path'), null);
  assert.equal(renderer.normalizeStreamHeaderUrl('file:///tmp/a'), null);
  assert.equal(renderer.normalizeStreamHeaderUrl('https://example.test/a b'), null);
  assert.equal(renderer.cleanStreamHeaderValue('Agent\u0001\nName', 512), 'AgentName');
  assert.equal(renderer.normalizeStreamHeaderUrl('https://example.test/path?q=1'), 'https://example.test/path?q=1');
  assert.equal(renderer.normalizeStreamHeaderUrl('https://example.test/path?q=1', true), 'https://example.test');

  const main = loadMainHelpers();
  assert.equal(main.cleanHeaderUrl('https://user:pass@example.test/path'), '');
  assert.equal(main.cleanHeaderUrl('https://example.test/a b'), '');
  assert.equal(main.cleanStreamHeaderValue('Agent\u0001\nName', 512), 'AgentName');
  assert.equal(main.cleanHeaderUrl('https://example.test/path?q=1', true), 'https://example.test');
  assert.equal(main.cleanHeaderHost('example.test'), 'example.test');
  assert.equal(main.cleanHeaderHost('example.test/path'), '');
  assert.equal(main.cleanHeaderHost('example.test:8080'), '');
  assert.equal(main.cleanHeaderHost('example.test'.padEnd(254, 'a')), '');
});

test('header overrides are excluded from plain and encrypted backup payloads', () => {
  const start = appSource.indexOf('  function buildBackupPayload');
  const end = appSource.indexOf('  function exportData', start);
  assert.notEqual(start, -1);
  assert.notEqual(end, -1);
  const backupBuilder = appSource.slice(start, end);
  assert.doesNotMatch(backupBuilder, /streamHeaderOverrides/);
  assert.match(appSource, /encryptBackupPayload\(buildBackupPayload\(includeHistory\)/);
});

test('per-source header rules include empty overrides to prevent playlist headers leaking to another source', () => {
  assert.match(appSource, /byHost\[host\] = \{ host, ua: headers\.userAgent, referer: headers\.referer, origin: headers\.origin \};/);
  assert.match(mainSource, /Never send source-specific headers to unrelated hosts/);
  assert.match(mainSource, /const ua = rule \? rule\.ua : '';/);
  assert.match(mainSource, /const referer = rule \? rule\.referer : '';/);
  assert.match(mainSource, /const origin = rule \? rule\.origin : '';/);
});
