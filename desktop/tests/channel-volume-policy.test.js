const test = require('node:test');
const assert = require('node:assert/strict');
const policy = require('../renderer/channel-volume-policy');

test('volume values are rounded and clamped to the supported range', () => {
  assert.equal(policy.normalizeVolume(40.6), 41);
  assert.equal(policy.normalizeVolume(-4), 0);
  assert.equal(policy.normalizeVolume(140), 100);
  assert.equal(policy.normalizeVolume('invalid', 67), 67);
});

test('per-channel volume overrides the global default and can be reset', () => {
  const preferences = policy.setVolumeForChannel({}, 'channel-one', 0);
  assert.equal(policy.volumeForChannel(preferences, 'channel-one', 75), 0);
  assert.equal(policy.volumeForChannel(preferences, 'channel-two', 75), 75);
  const reset = policy.clearVolumeForChannel(preferences, 'channel-one');
  assert.equal(policy.volumeForChannel(reset, 'channel-one', 75), 75);
});

test('volume preferences are bounded and discard unsafe channel keys', () => {
  const normalized = policy.normalizeVolumePreferences({ ['bad\nkey']: 25, ['x'.repeat(300)]: 65 });
  assert.equal(Object.keys(normalized).length, 1);
  assert.equal(Object.keys(normalized)[0].length, 240);
  const full = Object.fromEntries(Array.from({ length: 500 }, (_, index) => [`channel-${index}`, 50]));
  const capped = policy.setVolumeForChannel(full, 'new-channel', 35);
  assert.equal(Object.keys(capped).length, 500);
  assert.equal(capped['new-channel'], 35);
});
