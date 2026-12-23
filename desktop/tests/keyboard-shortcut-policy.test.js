const test = require('node:test');
const assert = require('node:assert/strict');
const policy = require('../renderer/keyboard-shortcut-policy');

test('keyboard shortcut defaults normalize, map to actions, and format for the guide', () => {
  const defaults = policy.normalizeBindings();
  assert.equal(defaults.playPause, 'Space');
  assert.equal(policy.actionForKey(defaults, 'Space'), 'playPause');
  assert.equal(policy.actionForKey(defaults, 'KeyM'), 'mute');
  assert.equal(policy.actionForKey(defaults, '1'), '');
  assert.equal(policy.formatShortcutKey('space'), 'Space');
  assert.equal(policy.formatShortcutKey('x'), 'X');
});

test('persisted shortcut bindings reject unsupported and duplicate keys safely', () => {
  const bindings = policy.normalizeBindings({ mute: 'n', next: 'n', stop: 'Escape', previous: '7' });
  assert.equal(bindings.mute, 'n');
  assert.equal(bindings.stop, policy.DEFAULTS.stop);
  assert.equal(bindings.previous, policy.DEFAULTS.previous);
  assert.equal(new Set(Object.values(bindings)).size, policy.ACTIONS.length);
});

test('rebinding an occupied shortcut swaps the previous key and leaves bindings unique', () => {
  const result = policy.rebind(policy.DEFAULTS, 'mute', 'n');
  assert.equal(result.ok, true);
  assert.equal(result.bindings.mute, 'n');
  assert.equal(result.bindings.next, 'm');
  assert.equal(new Set(Object.values(result.bindings)).size, policy.ACTIONS.length);
  assert.equal(policy.rebind(result.bindings, 'mute', '7').reason, 'unsupported-key');
  assert.equal(policy.rebind(result.bindings, 'not-an-action', 'x').reason, 'unknown-action');
});
