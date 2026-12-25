const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const read = file => fs.readFileSync(path.resolve(__dirname, '..', file), 'utf8').replace(/\r\n/g, '\n');
const app = read('renderer/app.js');
const main = read('main.js');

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
    clearLibVlcStartupWatchdog: () => calls.push('watchdog cleared'),
    finishPlaybackAttempt: status => calls.push(status),
    setPlayStatsFreshness() {}, recordPlaybackResumed() {}, recordPlaybackPaused() {}, notifyPlaybackActive() {},
    // VOD hooks of the Xtream integration; not under test here.
    applyVodResumeIfPending() {}, recordVodProgress: () => Promise.resolve(),
  };
  const handle = vm.runInNewContext(`${app.slice(from, to)}; handleLibVlcPlaybackEvent`, context);
  handle({ event: 'playing' });
  assert.deepEqual(calls, []);
  handle({ event: 'progress' });
  assert.deepEqual(calls, ['watchdog cleared', 'playing']);
  assert.match(main, /libVlcProgressReported = false;\n    player\.setSource\(/);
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
