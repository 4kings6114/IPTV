const test = require('node:test');
const assert = require('node:assert/strict');
const policy = require('../renderer/playback-diagnostics-policy');

test('buffer stall guidance only recommends bounded HLS profile changes from reported buffer data', () => {
  assert.deepEqual(policy.recommendBufferResponse({ engine: 'html5-native', profile: 'low', bufferAhead: '0.0s' }), {
    code: 'bufferAdviceNonHls', nextProfile: null,
  });
  assert.deepEqual(policy.recommendBufferResponse({ engine: 'hls.js', profile: 'low', bufferAhead: null }), {
    code: 'bufferAdviceUnknown', nextProfile: null,
  });
  assert.deepEqual(policy.recommendBufferResponse({ engine: 'hls.js', profile: 'low', bufferAhead: '1.2s' }), {
    code: 'bufferAdviceTryLarger', nextProfile: 'medium',
  });
  assert.deepEqual(policy.recommendBufferResponse({ engine: 'hls.js', profile: 'medium', bufferAhead: 2 }), {
    code: 'bufferAdviceTryLarger', nextProfile: 'high',
  });
  assert.deepEqual(policy.recommendBufferResponse({ engine: 'hls.js', profile: 'high', bufferAhead: 0 }), {
    code: 'bufferAdviceAtMaximum', nextProfile: null,
  });
  assert.deepEqual(policy.recommendBufferResponse({ engine: 'hls.js', profile: 'low', bufferAhead: 0, constrained: true }), {
    code: 'bufferAdviceConstrained', nextProfile: null,
  });
  assert.deepEqual(policy.recommendBufferResponse({ engine: 'hls.js', profile: 'medium', bufferAhead: '8s' }), {
    code: 'bufferAdviceAvailable', nextProfile: null,
  });
});

test('session summary tracks actual play intervals, repeated buffering, pause, and engine time without URLs', () => {
  const session = policy.createSession('channel-key', 100);
  policy.setEngine(session, 'hls.js', 100);
  policy.markPlaying(session, 1000);
  assert.equal(policy.markWaiting(session, 5000), true);
  assert.equal(policy.markWaiting(session, 6000), false);
  policy.setEngine(session, 'html5-native', 7000);
  policy.markPlaying(session, 9000);
  policy.markPaused(session, 12000);

  const report = policy.snapshot(session, 13000);
  assert.equal(report.channelKey, 'channel-key');
  assert.equal(report.hasPlayed, true);
  assert.equal(report.playing, false);
  assert.equal(report.stalled, false);
  assert.equal(report.playingMs, 7000);
  assert.equal(report.stallCount, 1);
  assert.equal(report.stallMs, 4000);
  assert.equal(report.engineTimesMs['hls.js'], 4000);
  assert.equal(report.engineTimesMs['html5-native'], 3000);
  assert.equal(Object.hasOwn(report, 'url'), false);
});

test('initial waiting is not counted as a rebuffer and ended sessions stop accumulating time', () => {
  const session = policy.createSession('key', 0);
  policy.setEngine(session, 'libvlc', 0);
  assert.equal(policy.markWaiting(session, 1000), false);
  policy.markPlaying(session, 2000);
  policy.markEnded(session, 5000);
  const report = policy.snapshot(session, 9000);
  assert.equal(report.ended, true);
  assert.equal(report.playingMs, 3000);
  assert.equal(report.stallCount, 0);
  assert.equal(report.engineTimesMs.libvlc, 3000);
});
