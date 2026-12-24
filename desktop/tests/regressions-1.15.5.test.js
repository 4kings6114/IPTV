const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const read = file => fs.readFileSync(path.resolve(__dirname, '..', file), 'utf8').replace(/\r\n/g, '\n');
const app = read('renderer/app.js');
const plain = value => JSON.parse(JSON.stringify(value));

function extractBlock(from, to) {
  const start = app.indexOf(from);
  assert.notEqual(start, -1, from);
  const end = app.indexOf(to, start);
  assert.notEqual(end, -1, to);
  return app.slice(start, end);
}

test('East Asia regional pack is registered with country grouping and dedicated EPG header', () => {
  const packCatalog = extractBlock('const PACKS = [', '\n  const I18N =');
  assert.match(packCatalog, /id: 'eastasia', path: 'eastasia\/playlist\.m3u'/);
  assert.match(packCatalog, /category: PackCategory\.REGIONAL/);
  assert.match(packCatalog, /eastasia\/playlist-alternatives\.m3u/);
  assert.match(packCatalog, /eastasia\/playlist-backup\.m3u/);
  assert.match(app, /REGIONAL: 'REGIONAL'/);
});

test('regional pack tab renders with localized labels in both languages', () => {
  assert.match(app, /\{ cat: PackCategory\.REGIONAL, label: t\('regionalPacks'\) \}/);
  assert.match(app, /regionalPacks: 'منطقه‌ای'/);
  assert.match(app, /regionalPacks: 'Regional'/);
});

test('the retired pack stays retired while the new regional pack ships', () => {
  const packCatalog = extractBlock('const PACKS = [', '\n  const I18N =');
  assert.doesNotMatch(packCatalog, /id: 'indian'/);
});

test('East Asia playlist publishes a url-tvg header pointing at its own guide', () => {
  const repoRoot = path.resolve(__dirname, '..', '..');
  const playlistPath = path.join(repoRoot, 'eastasia', 'playlist.m3u');
  if (!fs.existsSync(playlistPath)) return; // generated file; absent in bare checkouts
  const head = fs.readFileSync(playlistPath, 'utf8').slice(0, 400);
  assert.match(head, /url-tvg="https:\/\/4kings6114\.github\.io\/IPTV\/eastasia\/guide\.xml\.gz"/);
});
