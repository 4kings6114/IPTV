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
