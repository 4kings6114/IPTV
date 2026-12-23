const test = require('node:test');
const assert = require('node:assert/strict');
const policy = require('../renderer/channel-playback-engine-policy');

test('channel engine overrides take precedence over the global preference and can reset', () => {
  const preferences = policy.setEngineForChannel({}, 'channel-one', 'libvlc');
  assert.equal(policy.engineForChannel(preferences, 'channel-one', 'browser'), 'libvlc');
  assert.equal(policy.engineForChannel(preferences, 'channel-two', 'browser'), 'browser');
  const reset = policy.clearEngineForChannel(preferences, 'channel-one');
  assert.equal(policy.engineForChannel(reset, 'channel-one', 'auto'), 'auto');
});

test('unsupported engine values and unsafe channel keys are discarded', () => {
  const normalized = policy.normalizePreferences({ good: 'browser', unsafe: 'vlc-shell', ['bad\nkey']: 'auto' });
  assert.deepEqual({ ...normalized }, { good: 'browser' });
  assert.equal(policy.normalizeEngine('unexpected'), 'auto');
});

test('channel engine preference map remains bounded', () => {
  const full = Object.fromEntries(Array.from({ length: 500 }, (_, index) => [`channel-${index}`, 'auto']));
  const capped = policy.setEngineForChannel(full, 'new-channel', 'browser');
  assert.equal(Object.keys(capped).length, 500);
  assert.equal(capped['new-channel'], 'browser');
});
