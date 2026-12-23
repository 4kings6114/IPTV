const test = require('node:test');
const assert = require('node:assert/strict');
const policy = require('../renderer/video-fit-policy');

test('video fit mode accepts only contain, cover, and fill', () => {
  assert.equal(policy.normalizeVideoFitMode('cover'), 'cover');
  assert.equal(policy.normalizeVideoFitMode('FILL'), 'fill');
  assert.equal(policy.normalizeVideoFitMode('scale(2)'), 'contain');
  assert.equal(policy.normalizeVideoFitMode('invalid', 'cover'), 'cover');
});

test('per-channel video fit overrides global default and clears back to it', () => {
  const preferences = policy.setVideoFitModeForChannel({}, 'sports-one', 'cover');
  assert.equal(policy.videoFitModeForChannel(preferences, 'sports-one', 'contain'), 'cover');
  assert.equal(policy.videoFitModeForChannel(preferences, 'news-one', 'fill'), 'fill');
  const reset = policy.clearVideoFitModeForChannel(preferences, 'sports-one');
  assert.equal(policy.videoFitModeForChannel(reset, 'sports-one', 'contain'), 'contain');
});

test('video fit preferences are bounded and reject unsafe keys', () => {
  const normalized = policy.normalizeVideoFitPreferences({ ['bad\nkey']: 'cover', ['x'.repeat(300)]: 'fill' });
  assert.equal(Object.keys(normalized).length, 1);
  assert.equal(Object.keys(normalized)[0].length, 240);
  const full = Object.fromEntries(Array.from({ length: 500 }, (_, index) => [`channel-${index}`, 'contain']));
  const capped = policy.setVideoFitModeForChannel(full, 'new-channel', 'cover');
  assert.equal(Object.keys(capped).length, 500);
  assert.equal(capped['new-channel'], 'cover');
});
