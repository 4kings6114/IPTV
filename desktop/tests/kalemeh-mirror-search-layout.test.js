const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const read = file => fs.readFileSync(path.resolve(__dirname, '..', file), 'utf8').replace(/\r\n/g, '\n');
const app = read('renderer/app.js');
const html = read('renderer/index.html');
const styles = read('renderer/styles.css');
const plain = value => JSON.parse(JSON.stringify(value));

function source(name) {
  const from = app.search(new RegExp(`^  (?:async )?function\\*? ${name}\\(`, 'm'));
  assert.notEqual(from, -1, `missing function ${name}`);
  const end = app.indexOf('\n  }\n', from);
  assert.notEqual(end, -1, `missing end of ${name}`);
  return app.slice(from, end + 5);
}

function loadMirrorBuilder() {
  const names = ['normalizeText', 'nameKey', 'stableId', 'buildChannelsWithMirrors'];
  const context = {
    state: { lang: 'en' },
    makeSource: (entry, label, isBackup) => ({ url: entry.url, label, isBackup: !!isBackup }),
  };
  return vm.runInNewContext(
    `${names.map(source).join('\n')}\n;buildChannelsWithMirrors`,
    Object.assign(context, { console }),
  );
}

function entry(tvgId, name, url, number = 125, originalTvgId = '') {
  return {
    tvgId, originalTvgId, name, url, number, country: 'uk', group: 'Test',
    quality: '', logoUrl: '', language: 'fa',
  };
}

test('Kalemeh quality-only alternative and backup mirrors attach without changing saved keys', () => {
  const build = loadMirrorBuilder();
  const primary = entry('KalemehTV.uk', 'Kalemeh TV', 'https://primary.example/kalemeh.m3u8');
  const alternative = entry('KalemehTV.uk@SD', 'Kalemeh TV [جایگزین]', 'https://alt.example/kalemeh.m3u8');
  const backup = entry('KalemehTV.uk@SD', 'Kalemeh TV [جایگزین]', 'https://backup.example/kalemeh.m3u8');

  const withAlternative = build('full', [primary], [alternative], []);
  assert.equal(withAlternative.length, 1);
  assert.equal(withAlternative[0].key, 'id:kalemehtv.uk');
  assert.deepEqual(plain(withAlternative[0].sources.map(source => source.url)), [
    'https://primary.example/kalemeh.m3u8',
    'https://alt.example/kalemeh.m3u8',
  ]);

  const withBackup = build('full', [primary], [], [backup]);
  assert.deepEqual(plain(withBackup[0].sources.map(source => source.url)), [
    'https://primary.example/kalemeh.m3u8',
    'https://backup.example/kalemeh.m3u8',
  ]);
  assert.equal(withBackup[0].sources[1].isBackup, true);

  // Mirror canonicalization must not rename an already suffixed primary key.
  const suffixedPrimary = entry('KalemehTV.uk@SD', 'Kalemeh TV', 'https://primary.example/kalemeh-sd.m3u8');
  const hdAlternative = entry('KalemehTV.uk@HD', 'Kalemeh TV [جایگزین]', 'https://alt.example/kalemeh-hd.m3u8');
  const suffixed = build('full', [suffixedPrimary], [hdAlternative], []);
  assert.equal(suffixed[0].key, 'id:kalemehtv.uksd');
  assert.equal(suffixed[0].sources.length, 2);
});

test('mirror name fallback ignores alternative and quality tags', () => {
  const build = loadMirrorBuilder();
  const primary = entry('', 'Kalemeh TV', 'https://primary.example/kalemeh.m3u8');
  const alternative = entry('Different.id', 'Kalemeh TV (720p) [جایگزین]', 'https://alt.example/kalemeh.m3u8');
  const channels = build('full', [primary], [alternative], []);
  assert.deepEqual(plain(channels[0].sources.map(source => source.url)), [
    'https://primary.example/kalemeh.m3u8',
    'https://alt.example/kalemeh.m3u8',
  ]);
});

test('regional mirror IDs stay separate even when name and number match', () => {
  const build = loadMirrorBuilder();
  const east = entry('Example.us@East', 'Example TV', 'https://primary.example/east.m3u8', 7);
  const west = entry('Example.us@West', 'Example TV', 'https://primary.example/west.m3u8', 7);
  const eastAlt = entry('Example.us@East', 'Example TV [جایگزین]', 'https://alt.example/east.m3u8', 7);
  const westAlt = entry('Example.us@West', 'Example TV [جایگزین]', 'https://alt.example/west.m3u8', 7);
  const unknownAlt = entry('Example.us@North', 'Example TV [جایگزین]', 'https://alt.example/north.m3u8', 7);
  const channels = build('full', [east, west], [eastAlt, westAlt, unknownAlt], []);

  assert.deepEqual(plain(channels.map(channel => channel.sources.map(source => source.url))), [
    ['https://primary.example/east.m3u8', 'https://alt.example/east.m3u8'],
    ['https://primary.example/west.m3u8', 'https://alt.example/west.m3u8'],
  ]);
});

test('global search action is outside the positioned input and cannot wrap over its text', () => {
  const searchWrap = html.match(/<div class="search-wrap">[\s\S]*?<\/div>/)?.[0];
  assert.ok(searchWrap, 'search input container exists');
  assert.doesNotMatch(searchWrap, /btnGlobalSearch/, 'the action is not a child of the input container');
  assert.match(html, /<\/div>\s*<button[^>]*id="btnGlobalSearch"/, 'the action is a topbar sibling');
  assert.match(styles, /\.global-search-button\s*\{[^}]*flex:\s*0 0 auto[^}]*\}/);
});
