const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const { EventEmitter } = require('node:events');

const read = file => fs.readFileSync(path.resolve(__dirname, '..', file), 'utf8').replace(/\r\n/g, '\n');
const app = read('renderer/app.js');
const main = read('main.js');

function makeMainLibVlcHarness() {
  const sent = [];
  const handlers = {};
  const context = {
    LIBVLC_PLAYBACK_EVENTS: ['playing', 'paused', 'stopped', 'buffering', 'error', 'endReached'],
    libVlcStatus: { available: true, bundled: true, reason: '' },
    libVlcStatusRevision: 0,
    libVlcIsPlaying: false,
    libVlcActiveAttemptId: '',
    libVlcEventBinding: null,
    libVlcProgressReported: false,
    mainWindow: {
      isDestroyed: () => false,
      webContents: { send: (channel, payload) => sent.push({ channel, payload }) },
    },
    ipcMain: { handle: (name, handler) => { handlers[name] = handler; } },
    isTrustedRenderer: () => true,
  };
  const bindingSource = main.slice(
    main.indexOf('function libVlcStatusSnapshot()'),
    main.indexOf('function resolveLibVlcDirectory()'),
  );
  const statusSource = main.slice(
    main.indexOf("ipcMain.handle('get-libvlc-status'"),
    main.indexOf('// Network streams only'),
  );
  assert.ok(bindingSource && statusSource);
  vm.runInNewContext(`${bindingSource}\n${statusSource}\nthis.libVlcApi = { bindLibVlcEvents, unbindLibVlcEvents, publishLibVlcStatus, libVlcStatusSnapshot };`, context);
  return { context, sent, handlers, api: context.libVlcApi };
}

function makePlaybackEventHarness() {
  const calls = [];
  const channel = { key: 'one', sources: [{ url: 'https://media.example/one.m3u8' }] };
  const context = {
    state: { lang: 'en', playing: { activeEngine: 'libvlc', channelKey: 'one', sourceIndex: 0, startedAt: 0 } },
    el: { btnPlayPause: {} },
    libVlcIsPlaying: false,
    activeLibVlcAttemptId: 'vlc-a',
    clearLibVlcStartupWatchdog: () => calls.push('watchdog'),
    finishPlaybackAttempt: status => calls.push(`finish:${status}`),
    setPlayStatsFreshness() {}, recordPlaybackResumed() { calls.push('resumed'); },
    recordPlaybackPaused(ended) { calls.push(ended ? 'ended' : 'paused'); },
    recordPlaybackWaiting() {}, notifyPlaybackActive() {},
    applyVodResumeIfPending() { calls.push('vod-resume'); },
    recordVodProgress: () => Promise.resolve(),
    getChannelByKey: () => channel,
    isFinishedRecording: () => false,
    wasPlayingWell: () => false,
    tryNativePlaybackFallback: () => { calls.push('native'); return false; },
    failoverToNextMirror: (_channel, reason) => calls.push(`failover:${reason}`),
    stopEmbeddedLibVlc: () => calls.push('stop'),
    setActivePlaybackEngine(engine) { context.state.playing.activeEngine = engine; calls.push(`engine:${engine}`); },
  };
  const from = app.indexOf('  function handleLibVlcPlaybackEvent(');
  const to = app.indexOf('  function updateEmbeddedEngineStatus(', from);
  assert.ok(from !== -1 && to !== -1);
  const handle = vm.runInNewContext(`${app.slice(from, to)}; handleLibVlcPlaybackEvent`, context);
  return { context, calls, handle, channel };
}

function makeStatusHarness() {
  const context = {
    activeLibVlcAttemptId: 'vlc-new',
    libVlcStatusRevision: -1,
    libVlcIsPlaying: true,
    libVlcAvailable: false,
    libVlcRuntimeBundled: false,
    libVlcStatusReason: '',
    state: { lang: 'en', playing: { activeEngine: 'libvlc' } },
    document: { getElementById: () => null },
  };
  const from = app.indexOf('  function updateEmbeddedEngineStatus(');
  const to = app.indexOf('  function connectEmbeddedEngineEvents(', from);
  assert.ok(from !== -1 && to !== -1);
  const update = vm.runInNewContext(`${app.slice(from, to)}; updateEmbeddedEngineStatus`, context);
  return { context, update };
}

function setup() {
  const page = { covered: false, hidden: false, left: 0, calls: [] };
  const classes = new Set();
  const inside = {};
  const host = {
    classList: { toggle: (name, on) => (on ? classes.add(name) : classes.delete(name)), contains: name => classes.has(name) },
    getBoundingClientRect: () => (page.hidden ? { left: 0, top: 0, width: 0, height: 0 } : { left: page.left, top: 0, width: 800, height: 400 }),
    contains: element => element === inside,
  };
  const context = {
    document: { getElementById: () => host, elementFromPoint: () => (page.covered ? {} : inside) },
    window: { desktopAPI: {
      setLibVlcSurfaceVisible: async on => { page.calls.push(on); },
      notifyLibVlcLayoutChange: async () => { page.calls.push('layout'); },
    } },
    setInterval: fn => { page.tick = fn; return 1; },
    clearInterval: () => { page.tick = null; },
  };
  const from = app.indexOf('  let libVlcSurfaceTimer = null;');
  const to = app.indexOf('  function handleLibVlcPlaybackEvent(', from);
  assert.ok(from !== -1 && to !== -1);
  page.setActive = vm.runInNewContext(`${app.slice(from, to)}; setLibVlcSurfaceActive`, context);
  return page;
}

test('the native video window is shown only while the player is visible and uncovered', () => {
  const page = setup();
  page.setActive(true);
  page.tick();
  assert.deepEqual(page.calls, [true]);
  page.covered = true; // a dialog opens
  page.tick();
  page.covered = false;
  page.tick();
  page.hidden = true; // Settings replaces the player
  page.tick();
  assert.deepEqual(page.calls, [true, false, true, false]);
  page.hidden = false;
  page.tick();
  page.left = 40; // the player moves
  page.tick();
  assert.deepEqual(page.calls.slice(4), [true, 'layout']);
  page.setActive(false);
  assert.equal(page.calls.at(-1), false);
  assert.equal(page.tick, null);
});

test('libVLC is loaded only when a stream needs it', () => {
  assert.match(main, /let libVlcSurfaceVisible = false;/);
  assert.equal(main.match(/ensureLibVlcPlayer\(\)/g).length, 2);
  assert.match(main, /'libvlc-play'[\s\S]*?await ensureLibVlcPlayer\(\)[\s\S]*?requestId !== libVlcRequestId/);
});

test('a libVLC stream that opens but never moves still reaches the start-up timeout', () => {
  const from = app.indexOf('  function handleLibVlcPlaybackEvent(');
  const to = app.indexOf('  function updateEmbeddedEngineStatus(', from);
  assert.ok(from !== -1 && to !== -1);
  const calls = [];
  const context = {
    state: { playing: { activeEngine: 'libvlc' } }, el: { btnPlayPause: {} }, libVlcIsPlaying: false,
    activeLibVlcAttemptId: 'vlc-current',
    clearLibVlcStartupWatchdog: () => calls.push('watchdog cleared'),
    finishPlaybackAttempt: status => calls.push(status),
    setPlayStatsFreshness() {}, recordPlaybackResumed() {}, recordPlaybackPaused() {}, notifyPlaybackActive() {},
    // VOD hooks of the Xtream integration; not under test here.
    applyVodResumeIfPending() {}, recordVodProgress: () => Promise.resolve(),
  };
  const handle = vm.runInNewContext(`${app.slice(from, to)}; handleLibVlcPlaybackEvent`, context);
  handle({ event: 'playing', attemptId: 'vlc-old' });
  handle({ event: 'playing' });
  assert.deepEqual(calls, []);
  handle({ event: 'progress', attemptId: 'vlc-current' });
  assert.deepEqual(calls, ['watchdog cleared', 'playing']);
  handle({ event: 'progress' });
  assert.deepEqual(calls, ['watchdog cleared', 'playing']);
  const progressReset = main.indexOf('libVlcProgressReported = false;');
  const setSource = main.indexOf('player.setSource(', progressReset);
  assert.ok(progressReset !== -1 && setSource > progressReset);
});

test('the bundled hls.js accepts every option and event the player uses', () => {
  const Hls = require('../renderer/hls.min.js');
  const policy = require('../renderer/buffer-profile-policy.js');
  assert.equal(Hls.version, '1.7.5');
  for (const options of [{}, { weakNetwork: true }, { antiLag: true }, { timeshiftMode: 'ram' }]) {
    for (const key of Object.keys(policy.getHlsBufferConfig(options).hlsOptions)) assert.ok(key in Hls.DefaultConfig, key);
  }
  for (const [, name] of app.matchAll(/window\.Hls\.Events\.([A-Z_]+)/g)) assert.ok(Hls.Events[name], name);
});

test('main forwards only the live named event binding and correlates status queries', () => {
  const harness = makeMainLibVlcHarness();
  const player = new EventEmitter();
  harness.api.bindLibVlcEvents(player, 'vlc-a');
  const oldBinding = harness.context.libVlcEventBinding;
  harness.api.bindLibVlcEvents(player, 'vlc-b');

  // A listener retained by a delayed native callback must not be retagged as B.
  for (const { listener } of oldBinding.listeners) listener();
  assert.equal(harness.sent.length, 0);
  player.emit('event', 'endReached', {}); // the generic addon event is not a second forwarding path
  assert.equal(harness.sent.length, 0);
  player.emit('timeChanged', {});
  player.emit('playing', {});
  const events = harness.sent.filter(item => item.channel === 'libvlc-playback-event');
  assert.deepEqual(events.map(item => [item.payload.event, item.payload.attemptId]), [
    ['progress', 'vlc-b'], ['playing', 'vlc-b'],
  ]);
  const status = harness.handlers['get-libvlc-status']({});
  assert.equal(status.attemptId, 'vlc-b');
  assert.equal(status.playing, true);
  const firstRevision = status.revision;
  harness.api.publishLibVlcStatus();
  assert.ok(harness.handlers['get-libvlc-status']({}).revision > firstRevision);
  harness.api.unbindLibVlcEvents();
  assert.equal(harness.handlers['get-libvlc-status']({}).attemptId, '');
});

test('delayed libVLC IPC events cannot affect channel, engine, settings, or same-source replacements', () => {
  const transitions = [
    ['channel', context => { context.activeLibVlcAttemptId = 'vlc-b'; context.state.playing.channelKey = 'two'; }],
    ['next/previous channel', context => { context.activeLibVlcAttemptId = 'vlc-b'; context.state.playing.channelKey = 'two'; }],
    ['engine', context => { context.activeLibVlcAttemptId = ''; context.state.playing.activeEngine = 'html5-native'; }],
    ['settings/stop', context => { context.activeLibVlcAttemptId = ''; context.state.playing.activeEngine = 'stopped'; }],
    ['same-channel/source retry', context => { context.activeLibVlcAttemptId = 'vlc-b'; }],
    ['mirror failover', context => { context.activeLibVlcAttemptId = 'vlc-b'; context.state.playing.sourceIndex = 1; }],
  ];
  for (const [name, transition] of transitions) {
    const harness = makePlaybackEventHarness();
    const oldAttemptId = harness.context.activeLibVlcAttemptId;
    transition(harness.context);
    for (const event of ['stopped', 'error', 'endReached', 'progress']) {
      harness.handle({ event, attemptId: oldAttemptId });
      harness.handle({ event }); // an untagged delayed payload is not a current attempt either
    }
    assert.deepEqual(harness.calls, [], name);
  }
});

test('current libVLC events still work while stale status refreshes are ignored', () => {
  const events = makePlaybackEventHarness();
  events.handle({ event: 'paused', attemptId: 'vlc-a' });
  assert.deepEqual(events.calls, ['watchdog', 'paused']);
  events.handle({ event: 'progress', attemptId: 'vlc-a' });
  assert.deepEqual(events.calls, ['watchdog', 'paused', 'watchdog', 'finish:playing', 'vod-resume']);

  const status = makeStatusHarness();
  status.update({ available: true, playing: false, attemptId: 'vlc-old' });
  assert.equal(status.context.libVlcIsPlaying, true);
  status.update({ available: true, playing: false });
  assert.equal(status.context.libVlcIsPlaying, true);
  status.update({ available: true, playing: false, attemptId: 'vlc-new' });
  assert.equal(status.context.libVlcIsPlaying, false);
  status.context.activeLibVlcAttemptId = '';
  status.context.libVlcIsPlaying = true;
  status.update({ available: true, playing: true });
  assert.equal(status.context.libVlcIsPlaying, false);
});

test('out-of-order status responses cannot overwrite a newer playing event', () => {
  const status = makeStatusHarness();
  status.context.libVlcIsPlaying = false;
  status.update({ available: true, playing: true, attemptId: 'vlc-new', revision: 4 });
  assert.equal(status.context.libVlcIsPlaying, true);
  status.update({ available: true, playing: false, attemptId: 'vlc-new', revision: 3 });
  assert.equal(status.context.libVlcIsPlaying, true);
  assert.equal(status.context.libVlcStatusRevision, 4);
});

test('an older same-source header continuation cannot start after a newer retry', async () => {
  const headerWaits = [];
  const starts = [];
  const channel = { key: 'channel-1', sources: [{ url: 'https://media.example/one.m3u8' }] };
  const context = {
    playbackRequestId: 7,
    playbackSourceGeneration: 0,
    activeLibVlcAttemptId: '',
    libVlcAvailable: true,
    state: { lang: 'en', playing: { activeEngine: '', channelKey: channel.key, sourceIndex: 0, failedSources: new Set() } },
    el: { video: { muted: false, pause() {}, removeAttribute() {}, load() {} } },
    window: { PlaybackEnginePolicy: { selectInitialEngine: () => 'libvlc', directFilePrefersLibVlc: () => false } },
    applyStreamHeadersForChannel: () => new Promise(resolve => headerWaits.push(resolve)),
    beginPlaybackAttempt() {}, updateNowPlayingUI() {}, setStatus() {}, destroyHls() {},
    stopEmbeddedLibVlc() { context.activeLibVlcAttemptId = ''; },
    libVlcOnlyUrl: () => '', safeHttpUrl: url => url, isHlsUrl: () => false,
    preferredPlaybackEngineForChannel: () => 'libvlc',
    setActivePlaybackEngine(engine) { context.state.playing.activeEngine = engine; },
    startEmbeddedLibVlc: (_channel, _index, url) => { starts.push(url); return true; },
    subtitleUserSelection: false, externalSubtitleElement: null,
    logEvent() {}, showToast() {}, t: key => key, failoverToNextMirror() {}, console,
  };
  const from = app.indexOf('  async function playCurrentSource(');
  const to = app.indexOf('  function playbackTroubleshootingHint(', from);
  assert.ok(from !== -1 && to !== -1);
  const play = vm.runInNewContext(`${app.slice(from, to)}; playCurrentSource`, context);
  const first = play(channel, { playbackRequestId: 7 });
  const second = play(channel, { playbackRequestId: 7 });
  assert.equal(headerWaits.length, 2);

  headerWaits[1]();
  await second;
  assert.deepEqual(starts, [channel.sources[0].url]);
  headerWaits[0]();
  await first;
  assert.deepEqual(starts, [channel.sources[0].url], 'the superseded continuation returns before starting libVLC');
});
