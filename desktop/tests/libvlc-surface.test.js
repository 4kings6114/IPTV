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

function makeMainIpcHarness(playerReady) {
  const handlers = {};
  const calls = [];
  const player = new EventEmitter();
  Object.assign(player, {
    setSource: url => calls.push(['setSource', url]),
    stop: () => calls.push(['stop']),
    play: () => calls.push(['play']),
    pause: () => calls.push(['pause']),
    togglePause: () => calls.push(['toggle']),
    setVolume: value => calls.push(['setVolume', value]),
    setMute: value => calls.push(['setMute', value]),
    setTime: value => calls.push(['setTime', value]),
    getTime: () => 1000,
    getLength: () => 2000,
    isPageFullscreen: () => false,
    setPageFullscreen: value => { calls.push(['pageFullscreen', value]); return Promise.resolve(); },
    isFullScreen: () => false,
    setFullScreen: value => { calls.push(['playerFullscreen', value]); return Promise.resolve(); },
    notifyLayoutChange: () => calls.push(['layout']),
  });
  const context = {
    URL,
    LIBVLC_PLAYBACK_EVENTS: ['playing', 'paused', 'stopped', 'buffering', 'error', 'endReached'],
    LIBVLC_PROTOCOLS: ['http:', 'https:', 'rtsp:', 'rtmp:', 'udp:', 'rtp:'],
    libVlcStatus: { available: true, bundled: true, reason: '' },
    libVlcStatusRevision: 0,
    libVlcIsPlaying: false,
    libVlcRequestId: 0,
    libVlcActiveAttemptId: '',
    libVlcRequestedAttemptId: '',
    libVlcEventBinding: null,
    libVlcProgressReported: false,
    libVlcPlayer: player,
    mainWindow: {
      isDestroyed: () => false,
      isFullScreen: () => false,
      setFullScreen: value => calls.push(['windowFullscreen', value]),
      webContents: { send() {} },
    },
    ipcMain: { handle: (name, handler) => { handlers[name] = handler; } },
    isTrustedRenderer: () => true,
    cleanVlcHeader: value => String(value || ''),
    ensureLibVlcPlayer: () => playerReady || Promise.resolve(player),
    setLibVlcSurfaceVisible: visible => calls.push(['surface', visible]),
  };
  const bindingSource = main.slice(
    main.indexOf('function libVlcStatusSnapshot()'),
    main.indexOf('function resolveLibVlcDirectory()'),
  );
  const stopSource = main.slice(
    main.indexOf('function stopLibVlcPlayback('),
    main.indexOf('function createWindow()', main.indexOf('function stopLibVlcPlayback(')),
  );
  const playFrom = main.indexOf("ipcMain.handle('libvlc-play'");
  const playTo = main.indexOf("ipcMain.handle('get-resource-usage'", playFrom);
  assert.ok(bindingSource && stopSource && playFrom !== -1 && playTo !== -1);
  vm.runInNewContext(`${bindingSource}\n${stopSource}\n${main.slice(playFrom, playTo)}`, context);
  return { context, handlers, calls, player };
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

function makeNativeFallbackHarness(playImpl) {
  const calls = [];
  let resolveStop;
  let rejectStop;
  const stopPromise = new Promise((resolve, reject) => { resolveStop = resolve; rejectStop = reject; });
  const channel = { key: 'one', sources: [{ url: 'https://media.example/one.m3u8' }, { url: 'https://media.example/two.m3u8' }] };
  const context = {
    state: { lang: 'en', settings: { autoFailover: true }, playing: { channelKey: 'one', sourceIndex: 0, activeEngine: 'libvlc' } },
    playbackRequestId: 7,
    playbackSourceGeneration: 0,
    activeLibVlcAttemptId: 'vlc-old',
    nativeFallbackSources: new Set(),
    hlsInstance: null,
    window: { PlaybackEnginePolicy: { shouldAttemptAlternativeEngine: () => true } },
    preferredPlaybackEngineForChannel: () => 'auto',
    safeHttpUrl: url => url,
    isHlsUrl: () => true,
    clearStartupWatchdog() {},
    finishPlaybackAttempt() {},
    stopEmbeddedLibVlc() {
      context.playbackSourceGeneration++;
      context.activeLibVlcAttemptId = '';
      return stopPromise;
    },
    setActivePlaybackEngine(engine) { context.state.playing.activeEngine = engine; },
    logEvent() {}, showToast() {}, t: key => key,
    playCurrentSource(ch, opts) {
      calls.push({ kind: 'play', channelKey: ch.key, sourceIndex: context.state.playing.sourceIndex, opts });
      // The real function starts a new source generation before its first await.
      context.playbackSourceGeneration++;
      return playImpl ? playImpl(context, ch, opts) : Promise.resolve();
    },
    failoverToNextMirror(ch, reason) { calls.push({ kind: 'failover', channelKey: ch.key, reason }); },
    console: { warn() {} },
  };
  const from = app.indexOf('  function tryNativePlaybackFallback(');
  const to = app.indexOf('  function getSourceLabel(', from);
  assert.ok(from !== -1 && to !== -1);
  vm.runInNewContext(`${app.slice(from, to)}; this.fallback = tryNativePlaybackFallback;`, context);
  return {
    context, calls, channel, fallback: context.fallback,
    resolveStop: () => resolveStop({ ok: true }),
    rejectStop: error => rejectStop(error),
  };
}

async function flushPlaybackPromises() {
  await new Promise(resolve => setImmediate(resolve));
  await new Promise(resolve => setImmediate(resolve));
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

test('repeated native stops retain the last attempt id for IPC correlation', async () => {
  const from = app.indexOf('  function stopEmbeddedLibVlc(');
  const to = app.indexOf('  function armLibVlcStartupWatchdog(', from);
  assert.ok(from !== -1 && to !== -1);
  const payloads = [];
  const context = {
    playbackSourceGeneration: 0,
    activeLibVlcAttemptId: 'vlc-a',
    lastLibVlcAttemptId: 'vlc-a',
    clearLibVlcStartupWatchdog() {},
    window: { desktopAPI: { controlLibVlc: payload => { payloads.push(payload); return Promise.resolve({ ok: true }); } } },
    setLibVlcSurfaceActive() {},
  };
  const stop = vm.runInNewContext(`${app.slice(from, to)}; stopEmbeddedLibVlc`, context);
  await stop();
  await stop();
  assert.deepEqual(payloads.map(payload => payload.attemptId), ['vlc-a', 'vlc-a']);
  assert.equal(context.activeLibVlcAttemptId, '');
});

test('a delayed native fallback cannot overwrite a newer channel, mirror, retry, or engine', async () => {
  const transitions = [
    ['channel', context => { context.state.playing.channelKey = 'two'; context.playbackSourceGeneration++; }],
    ['request', context => { context.playbackRequestId++; }],
    ['mirror', context => { context.state.playing.sourceIndex = 1; context.playbackSourceGeneration++; }],
    ['same-source retry', context => { context.playbackSourceGeneration++; context.activeLibVlcAttemptId = 'vlc-new'; }],
    ['engine', context => { context.state.playing.activeEngine = 'hls.js'; }],
  ];
  for (const [name, transition] of transitions) {
    const harness = makeNativeFallbackHarness();
    assert.equal(harness.fallback(harness.channel, 0, 'unsupported'), true, name);
    transition(harness.context);
    harness.resolveStop();
    await flushPlaybackPromises();
    assert.deepEqual(harness.calls, [], name);
  }
});

test('the current native fallback still starts and only its own late failure fails over', async () => {
  const current = makeNativeFallbackHarness(() => Promise.reject(new Error('play failed')));
  current.fallback(current.channel, 0, 'unsupported');
  current.resolveStop();
  await flushPlaybackPromises();
  assert.deepEqual(current.calls.map(call => call.kind), ['play', 'failover']);
  assert.equal(current.calls[0].opts.forceNativeFallback, true);
  assert.equal(current.calls[0].opts.playbackRequestId, 7);
  assert.equal(current.calls[1].reason, 'native-fallback-error');

  let rejectPlay;
  const playPromise = new Promise((_resolve, reject) => { rejectPlay = reject; });
  const stale = makeNativeFallbackHarness(() => playPromise);
  stale.fallback(stale.channel, 0, 'unsupported');
  stale.resolveStop();
  await flushPlaybackPromises();
  assert.deepEqual(stale.calls.map(call => call.kind), ['play']);
  stale.context.playbackSourceGeneration++; // a newer same-source attempt
  stale.context.state.playing.sourceIndex = 1; // and a newer mirror
  rejectPlay(new Error('late play failure'));
  await flushPlaybackPromises();
  assert.deepEqual(stale.calls.map(call => call.kind), ['play']);
});

test('a stale native stop rejection cannot trigger mirror failover', async () => {
  const harness = makeNativeFallbackHarness();
  harness.fallback(harness.channel, 0, 'unsupported');
  harness.context.playbackSourceGeneration++;
  harness.rejectStop(new Error('old stop failed'));
  await flushPlaybackPromises();
  assert.deepEqual(harness.calls, []);
});

test('a delayed old stop cannot cancel a newer pending libVLC play', async () => {
  let resolvePlayer;
  const playerReady = new Promise(resolve => { resolvePlayer = resolve; });
  const harness = makeMainIpcHarness(playerReady);
  const payload = attemptId => ({ url: 'https://media.example/live.m3u8', attemptId });
  const oldPlay = harness.handlers['libvlc-play']({}, payload('old'));
  const newPlay = harness.handlers['libvlc-play']({}, payload('new'));
  assert.equal(await harness.handlers['libvlc-set-surface-visible']({}, { visible: true, attemptId: 'new' }), true);
  assert.equal(await harness.handlers['libvlc-set-surface-visible']({}, { visible: true, attemptId: 'old' }), false);

  const staleStop = await harness.handlers['libvlc-control']({}, { action: 'stop', attemptId: 'old' });
  assert.equal(staleStop.stale, true);
  resolvePlayer(harness.player);
  const [oldResult, newResult] = await Promise.all([oldPlay, newPlay]);
  assert.equal(oldResult.ok, false);
  assert.equal(newResult.ok, true);
  assert.equal(harness.context.libVlcActiveAttemptId, 'new');
  assert.equal(harness.calls.some(call => call[0] === 'stop'), false);

  const staleVolume = await harness.handlers['libvlc-control']({}, { action: 'set-volume', value: 20, attemptId: 'old' });
  assert.equal(staleVolume.stale, true);
  const currentVolume = await harness.handlers['libvlc-control']({}, { action: 'set-volume', value: 20, attemptId: 'new' });
  assert.equal(currentVolume.ok, true);
  assert.deepEqual(harness.calls.filter(call => call[0] === 'setVolume'), [['setVolume', 20]]);

  const currentStop = await harness.handlers['libvlc-control']({}, { action: 'stop', attemptId: 'new' });
  assert.equal(currentStop.ok, true);
  assert.equal(harness.context.libVlcActiveAttemptId, '');
  assert.equal(harness.calls.filter(call => call[0] === 'stop').length, 1);
});

test('an old stop stops only the superseded bound source without cancelling its replacement', async () => {
  const harness = makeMainIpcHarness();
  const payload = attemptId => ({ url: 'https://media.example/live.m3u8', attemptId });
  assert.equal((await harness.handlers['libvlc-play']({}, payload('old'))).ok, true);
  let resolveReplacement;
  harness.context.ensureLibVlcPlayer = () => new Promise(resolve => { resolveReplacement = resolve; });
  const replacement = harness.handlers['libvlc-play']({}, payload('new'));
  const staleStop = await harness.handlers['libvlc-control']({}, { action: 'stop', attemptId: 'old' });
  assert.equal(staleStop.stale, true);
  assert.equal(harness.context.libVlcRequestedAttemptId, 'new');
  assert.equal(harness.context.libVlcActiveAttemptId, '');
  assert.equal(harness.calls.filter(call => call[0] === 'stop').length, 1);
  resolveReplacement(harness.player);
  assert.equal((await replacement).ok, true);
  assert.equal(harness.context.libVlcActiveAttemptId, 'new');
  assert.equal(harness.calls.filter(call => call[0] === 'setSource').length, 2);
});

test('a current stop can cancel its own pending play but an old stop cannot', async () => {
  let resolvePlayer;
  const playerReady = new Promise(resolve => { resolvePlayer = resolve; });
  const harness = makeMainIpcHarness(playerReady);
  const play = harness.handlers['libvlc-play']({}, { url: 'https://media.example/live.m3u8', attemptId: 'current' });
  const stopped = await harness.handlers['libvlc-control']({}, { action: 'stop', attemptId: 'current' });
  assert.equal(stopped.ok, true);
  resolvePlayer(harness.player);
  const result = await play;
  assert.equal(result.ok, false);
  assert.equal(harness.context.libVlcActiveAttemptId, '');
  assert.equal(harness.calls.some(call => call[0] === 'setSource'), false);
});

test('a queued libVLC startup watchdog cannot fire for a replacement attempt', () => {
  const from = app.indexOf('  function armLibVlcStartupWatchdog(');
  const to = app.indexOf('  function isCurrentLibVlcAttempt(', from);
  assert.ok(from !== -1 && to !== -1);
  const channel = { key: 'one', sources: [{ url: 'https://media.example/one.m3u8' }] };
  const calls = [];
  let callback;
  const context = {
    playbackRequestId: 7,
    activeLibVlcAttemptId: 'vlc-old',
    state: { playing: { activeEngine: 'libvlc', channelKey: 'one', sourceIndex: 0 } },
    clearLibVlcStartupWatchdog() {},
    setTimeout(fn) { callback = fn; return 1; },
    logEvent() {},
    tryNativePlaybackFallback() { calls.push('fallback'); return true; },
    stopEmbeddedLibVlc() { calls.push('stop'); },
    setActivePlaybackEngine() {}, failoverToNextMirror() { calls.push('failover'); },
  };
  const arm = vm.runInNewContext(`${app.slice(from, to)}; armLibVlcStartupWatchdog`, context);
  arm(channel, 0, 7, 16000, 'vlc-old');
  context.activeLibVlcAttemptId = 'vlc-new';
  callback();
  assert.deepEqual(calls, []);
  context.activeLibVlcAttemptId = 'vlc-old';
  callback();
  assert.deepEqual(calls, ['fallback']);
});

test('a queued HTML startup watchdog cannot fire after a same-source generation change', () => {
  const from = app.indexOf('  function armStartupWatchdog(');
  const to = app.indexOf('  function destroyHls(', from);
  assert.ok(from !== -1 && to !== -1);
  const channel = { key: 'one', name: 'One', sources: [{ url: 'https://media.example/one.m3u8' }] };
  const calls = [];
  let callback;
  const context = {
    playbackRequestId: 7,
    playbackSourceGeneration: 3,
    startupWatchdogToken: 0,
    state: { playing: { activeEngine: 'hls.js', channelKey: 'one', sourceIndex: 0 } },
    clearStartupWatchdog() {},
    setTimeout(fn) { callback = fn; return 1; },
    getChannelByKey: () => channel,
    el: { video: { paused: true, currentTime: 0 } },
    hlsInstance: null,
    logEvent() {},
    tryLibVlcPlaybackFallback() { calls.push('fallback'); return true; },
    tryAlternativePlaybackFallback() { calls.push('alternative'); return true; },
    failoverToNextMirror() { calls.push('failover'); },
  };
  const arm = vm.runInNewContext(`${app.slice(from, to)}; armStartupWatchdog`, context);
  arm(channel, 0, 8000);
  context.playbackSourceGeneration++;
  callback();
  assert.deepEqual(calls, []);
  context.playbackSourceGeneration = 3;
  callback();
  assert.deepEqual(calls, ['fallback']);
});

test('stale fullscreen and native layout commands are ignored while current commands still run', async () => {
  const harness = makeMainIpcHarness();
  const payload = attemptId => ({ url: 'https://media.example/live.m3u8', attemptId });
  const oldPlay = harness.handlers['libvlc-play']({}, payload('old'));
  const newPlay = harness.handlers['libvlc-play']({}, payload('new'));
  const [oldResult, newResult] = await Promise.all([oldPlay, newPlay]);
  assert.equal(oldResult.ok, false);
  assert.equal(newResult.ok, true);

  const beforeStale = harness.calls.length;
  const staleFullscreen = await harness.handlers['libvlc-toggle-page-fullscreen']({}, { attemptId: 'old' });
  assert.equal(staleFullscreen.stale, true);
  assert.equal(harness.calls.length, beforeStale);
  const currentFullscreen = await harness.handlers['libvlc-toggle-page-fullscreen']({}, { attemptId: 'new' });
  assert.equal(currentFullscreen.ok, true);
  assert.equal(harness.calls.some(call => call[0] === 'pageFullscreen' && call[1] === true), true);
  assert.equal(harness.calls.some(call => call[0] === 'windowFullscreen' && call[1] === true), true);

  assert.equal(harness.handlers['libvlc-layout-changed']({}, { attemptId: 'old' }), false);
  assert.equal(harness.handlers['libvlc-layout-changed']({}, { attemptId: 'new' }), true);
  assert.equal(harness.handlers['libvlc-set-surface-visible']({}, { visible: false, attemptId: 'old' }), false);
  assert.equal(harness.handlers['libvlc-set-surface-visible']({}, { visible: false, attemptId: 'new' }), true);
});

test('a fullscreen continuation cannot change the window after a newer play', async () => {
  const harness = makeMainIpcHarness();
  const payload = attemptId => ({ url: 'https://media.example/live.m3u8', attemptId });
  assert.equal((await harness.handlers['libvlc-play']({}, payload('first'))).ok, true);
  let resolveFullscreen;
  harness.player.setPageFullscreen = () => new Promise(resolve => { resolveFullscreen = resolve; });
  const toggle = harness.handlers['libvlc-toggle-page-fullscreen']({}, { attemptId: 'first' });
  await flushPlaybackPromises();
  assert.equal((await harness.handlers['libvlc-play']({}, payload('second'))).ok, true);
  resolveFullscreen();
  const result = await toggle;
  assert.equal(result.stale, true);
  assert.equal(harness.calls.some(call => call[0] === 'windowFullscreen' || call[0] === 'layout'), false);
});

test('a libVLC start registers its attempt before showing the native surface', async () => {
  const from = app.indexOf('  function isCurrentLibVlcAttempt(');
  const to = app.indexOf('  function tryLibVlcPlaybackFallback(', from);
  assert.ok(from !== -1 && to !== -1);
  const calls = [];
  const channel = { key: 'one', sources: [{ url: 'https://media.example/live.m3u8' }] };
  const context = {
    playbackRequestId: 7,
    libVlcAvailable: true,
    libVlcAttemptCounter: 0,
    activeLibVlcAttemptId: '',
    lastLibVlcAttemptId: '',
    libVlcIsPlaying: false,
    libVlcMuted: false,
    state: { playing: { activeEngine: '', channelKey: 'one', sourceIndex: 0 } },
    el: { video: { muted: false }, volumeRange: { value: '40' } },
    window: { desktopAPI: {
      playLibVlc: payload => {
        calls.push(`play:${payload.attemptId}`);
        return Promise.resolve({ ok: true, attemptId: payload.attemptId });
      },
      controlLibVlc: () => Promise.resolve({ ok: true }),
    } },
    setActivePlaybackEngine(engine) { context.state.playing.activeEngine = engine; },
    setLibVlcSurfaceActive(active, attemptId) { calls.push(`surface:${active}:${attemptId}`); },
    armLibVlcStartupWatchdog() {},
    getEffectiveStreamHeaders: () => ({}),
    clearLibVlcStartupWatchdog() {},
    tryNativePlaybackFallback: () => false,
    failoverToNextMirror() {},
    console: { warn() {} },
  };
  const start = vm.runInNewContext(`${app.slice(from, to)}; startEmbeddedLibVlc`, context);
  assert.equal(start(channel, 0, channel.sources[0].url, 7), true);
  assert.equal(calls.length, 2);
  assert.match(calls[0], /^play:/);
  assert.match(calls[1], /^surface:true:/);
  assert.equal(calls[0].split(':')[1], calls[1].split(':')[2], 'surface and play use the same attempt');
  await flushPlaybackPromises();
});
