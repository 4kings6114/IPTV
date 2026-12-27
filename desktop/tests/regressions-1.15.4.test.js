const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const read = file => fs.readFileSync(path.resolve(__dirname, '..', file), 'utf8').replace(/\r\n/g, '\n');
const app = read('renderer/app.js');
const main = read('main.js');
const plain = value => JSON.parse(JSON.stringify(value));

// Top-level functions of app.js end with a brace indented by two spaces.
function source(name) {
  const from = app.search(new RegExp(`^  (?:async )?function\\*? ${name}\\(`, 'm'));
  assert.notEqual(from, -1, name);
  return app.slice(from, app.indexOf('\n  }\n', from) + 5);
}
function load(names, context, result = names[0]) {
  return vm.runInNewContext(`${names.map(source).join('\n')}\n;${result}`, Object.assign(context, { URL, console }));
}

const parserNames = ['parseM3u', 'parseM3uChunks', 'parseAttributes', 'splitPipeUrl', 'parseInlineHeaders', 'decodeURIComponentSafe',
  'stripBidi', 'detectQuality', 'isAllowedStreamUrl', 'sanitizeLogoUrl', 'safeHttpUrl'];
const parserContext = () => ({ window: {}, state: {}, ALLOWED_SCHEMES: ['http://', 'https://', 'udp://'] });

test('playlists with #EXTGRP and single-quoted attributes keep their groups and names', () => {
  const parse = load(parserNames, parserContext());
  const entries = plain(parse(`#EXTM3U
#EXTINF:-1 tvg-id='one' group-title='News, live',First
http://a.test/1.m3u8
#EXTINF:-1,Second
#EXTGRP:Sport
http://a.test/2.m3u8
#EXTINF:-1 tvg-name="It's on",Third
http://a.test/3.m3u8
`));
  assert.deepEqual(entries.map(e => [e.name, e.group, e.tvgId]), [['First', 'News, live', 'one'], ['Second', 'Sport', ''], ['Third', 'Other', '']]);
});

test('repeated channels keep their key when other channels are added above them', () => {
  const build = load(['buildChannelsWithMirrors'], {
    state: { lang: 'en' }, stableId: value => String(value || '').toLowerCase(), nameKey: value => String(value || '').toLowerCase(),
    makeSource: entry => ({ url: entry.url }),
  });
  const entry = (tvgId, url) => ({ tvgId, name: tvgId, url });
  const keys = list => plain(build('full', list, [], []).map(channel => channel.key));
  assert.deepEqual(keys([entry('a', '1'), entry('a', '2'), entry('a', '3')]), ['id:a', 'id:a#2', 'id:a#3']);
  assert.deepEqual(keys([entry('new', '0'), entry('a', '1'), entry('a', '2')]), ['id:new', 'id:a', 'id:a#2']);
});

test('the playlist change totals count every channel, not only the first 200', async () => {
  const list = suffix => new Map(Array.from({ length: 350 }, (_, i) => [`id:${i}`, [{ name: `C${i}`, url: `http://a/${i}${suffix}` }]]));
  const compare = load(['comparePlaylistText'], { state: { lang: 'en' }, indexPlaylistEntries: async text => list(text) });
  const summary = await compare('', '?new');
  assert.equal(summary.updated, 350);
  assert.equal(summary.changes.length, 200);
});

test('favorites and recent channels receive the new links of their playlist', () => {
  let saved = 0;
  const state = {
    favorites: { a: { key: 'a', packId: 'full', logoUrl: '', sources: [{ url: 'old' }, { url: 'mirror' }] }, b: { key: 'a', packId: 'other', sources: [{ url: 'old' }] } },
    recent: [{ key: 'a', packId: 'full', sources: [{ url: 'old' }] }],
  };
  const refresh = load(['refreshSavedChannels', 'xtreamMetadataForSavedChannel', 'applyXtreamMetadata'], { state, persist: () => { saved++; } });
  const channels = [{ key: 'a', sources: [{ url: 'new' }] }];
  refresh('full', channels, false);
  assert.deepEqual(plain(state.favorites.a.sources), [{ url: 'new' }, { url: 'mirror' }], 'mirrors stay until the new ones arrive');
  assert.deepEqual(plain(state.recent[0].sources), [{ url: 'new' }]);
  assert.deepEqual(plain(state.favorites.b.sources), [{ url: 'old' }], 'other playlists are left alone');
  refresh('full', channels, true);
  assert.deepEqual(plain(state.favorites.a.sources), [{ url: 'new' }]);
  refresh('full', channels, true);
  assert.equal(saved, 2, 'nothing is written when nothing changed');
});

function playback(sources, playing = {}) {
  const log = { played: [], timers: [], failed: 0 };
  const channel = { key: 'a', sources: sources.map(url => ({ url })) };
  const context = {
    state: { lang: 'en', settings: { autoFailover: true }, playing: { channelKey: 'a', sourceIndex: 0, activeEngine: 'hls.js', failedSources: new Set(), startedAt: 0, reconnectsLeft: 0, ...playing } },
    current: channel, nativeFallbackSources: new Set([0]), libVlcFallbackSources: new Set([0]), playbackRequestId: 7, playbackSourceGeneration: 0, activeLibVlcAttemptId: '',
    getChannelByKey: () => context.current,
    setTimeout: (fn, delay) => { log.timers.push({ fn, delay }); },
    playCurrentSource: ch => { log.played.push(ch.sources[context.state.playing.sourceIndex].url); },
    setActivePlaybackEngine: engine => { if (engine === 'failed') log.failed++; },
    stopEmbeddedLibVlc() {}, finishPlaybackAttempt() {}, showToast() {}, setStatus() {}, logEvent() {}, t: key => key, playbackTroubleshootingHint: () => '', Date,
  };
  const names = ['failoverToNextMirror', 'adoptCurrentSources', 'reconnectAfterDrop', 'wasPlayingWell'];
  const fail = load(names, context);
  return { log, channel, context, fail: reason => fail(channel, reason) };
}

test('a stream that was playing well is reconnected before the app gives up', () => {
  const p = playback(['one'], { startedAt: Date.now() - 60000 });
  for (const delay of [1500, 6000, 15000]) {
    p.fail('network');
    assert.equal(p.log.timers.at(-1).delay, delay);
    p.log.timers.at(-1).fn();
    assert.equal(p.log.played.at(-1), 'one');
  }
  assert.equal(p.log.failed, 0);
  p.fail('network');
  assert.equal(p.log.failed, 1);
  assert.equal(p.log.timers.length, 3);
});

test('a dead channel still fails at once, and a refused link moves to the next mirror', () => {
  const dead = playback(['one']);
  dead.fail('network');
  assert.equal(dead.log.failed, 1);
  assert.equal(dead.log.timers.length, 0);
  const refused = playback(['one', 'two'], { startedAt: Date.now() - 60000, failedSources: new Set([1]) });
  refused.fail('http-403');
  assert.deepEqual(refused.log.played, ['two'], 'a mirror that failed long ago gets another chance');
});

test('leaving the channel cancels a pending reconnect', () => {
  const p = playback(['one'], { startedAt: Date.now() - 60000 });
  p.fail('network');
  p.context.playbackRequestId++;
  p.log.timers[0].fn();
  assert.deepEqual(p.log.played, []);
});

test('a pending reconnect cannot overwrite a newer source generation, mirror, or engine', () => {
  const transitions = [
    ['generation', context => { context.playbackSourceGeneration++; }],
    ['mirror', context => { context.state.playing.sourceIndex = 1; }],
    ['engine', context => { context.state.playing.activeEngine = 'html5-native'; }],
  ];
  for (const [name, transition] of transitions) {
    const p = playback(['one', 'two'], { startedAt: Date.now() - 60000 });
    p.fail('network');
    const timer = p.log.timers.at(-1);
    transition(p.context);
    timer.fn();
    assert.deepEqual(p.log.played, [], name);
  }
  const current = playback(['one'], { startedAt: Date.now() - 60000 });
  current.fail('network');
  current.log.timers.at(-1).fn();
  assert.deepEqual(current.log.played, ['one']);
});

test('failover uses mirrors that arrived after playback started', () => {
  const p = playback(['one']);
  p.context.current = { key: 'a', sources: [{ url: 'zero' }, { url: 'one' }, { url: 'two' }] };
  p.fail('network');
  assert.deepEqual(p.log.played, ['two']);
  assert.deepEqual([...p.context.state.playing.failedSources], [1]);
});

test('guide programmes without a stop time last until the next one', () => {
  const { parse } = require('../renderer/epg-parser.js');
  const { channels } = parse('<tv><programme channel="a" start="20260101100000 +0000"><title>One</title></programme>' +
    '<programme channel="a" start="20260101103000 +0000"><title>Two</title></programme></tv>', 10);
  assert.deepEqual(channels[0].items.map(item => (item.e - item.s) / 60000), [30, 60]);
});

test('exported playlists keep the headers a channel needs', () => {
  const { buildFavoritesM3u } = require('../renderer/favorites-export-policy.js');
  const { text } = buildFavoritesM3u([{ name: 'A', sources: [{ url: 'http://a.test/1.m3u8', userAgent: 'UA/1\n#x', referer: 'http://r.test/' }] }]);
  assert.match(text, /\n#EXTVLCOPT:http-user-agent=UA\/1#x\n#EXTVLCOPT:http-referrer=http:\/\/r\.test\/\nhttp:\/\/a\.test\/1\.m3u8\n$/);
  assert.match(app, /FavoritesExportPolicy\.headerLines\(source\)/, 'headers the user typed in stay on this device');
});

test('only network links reach libVLC', () => {
  const only = load(['libVlcOnlyUrl'], {});
  assert.equal(only('udp://@239.1.1.1:1234'), 'udp://@239.1.1.1:1234');
  assert.equal(only('rtsp://cam.test/live'), 'rtsp://cam.test/live');
  for (const bad of ['http://a.test/', 'file:///c:/x', 'dshow://', 'udp://', 'rtsp://a b']) assert.equal(only(bad), '', bad);
  assert.match(main, /const LIBVLC_PROTOCOLS = \['http:', 'https:', 'rtsp:', 'rtmp:', 'udp:', 'rtp:'\];/);
});

test('automatic quality is never replaced by a fixed level', () => {
  assert.doesNotMatch(app, /hls\.(?:nextLevel|currentLevel) = /);
});

test('a parental lock also covers links, mirrors and backups', () => {
  for (const name of ['copyCurrentLink', 'openCurrentExternal', 'openCurrentInVlc', 'playChannelByKey']) assert.match(source(name), /if \(refuseIfLocked\(/, name);
  assert.match(source('importDataFile'), /if \(isParentalControlLocked\(\)\) \{ showParentalPinRequired\(\); return; \}/);
  assert.match(source('renderMirrorsList'), /playChannelByKey\(channel\.key, \{ forceSourceIndex: idx \}\)/);
});
