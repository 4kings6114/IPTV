const test = require('node:test');
const assert = require('node:assert/strict');
const policy = require('../renderer/buffer-profile-policy');

test('buffer profiles normalize legacy names and provide distinct latency targets', () => {
  assert.equal(policy.normalizeBufferProfile('low-latency'), 'low');
  assert.equal(policy.normalizeBufferProfile('balanced'), 'medium');
  assert.equal(policy.normalizeBufferProfile('stable'), 'high');
  assert.equal(policy.getHlsBufferConfig({ profile: 'low' }).targetBufferSeconds, 8);
  assert.equal(policy.getHlsBufferConfig({ profile: 'medium' }).targetBufferSeconds, 20);
  assert.equal(policy.getHlsBufferConfig({ profile: 'high' }).targetBufferSeconds, 30);
  assert.equal(policy.getHlsBufferConfig({ profile: 'low' }).lowLatencyMode, true);
  assert.equal(policy.getHlsBufferConfig({ profile: 'high' }).lowLatencyMode, false);
});

test('weak-network, anti-lag, battery-saver, and RAM timeshift constraints remain bounded', () => {
  const weak = policy.getHlsBufferConfig({ profile: 'high', weakNetwork: true });
  assert.equal(weak.effectiveProfile, 'low');
  assert.ok(weak.hlsOptions.maxBufferLength <= 12);
  for (const profile of ['low', 'medium', 'high']) {
    const { hlsOptions } = policy.getHlsBufferConfig({ profile, weakNetwork: profile === 'medium' });
    assert.ok(hlsOptions.fragLoadingMaxRetry >= 2 && hlsOptions.levelLoadingMaxRetry >= 2, 'one failed segment must not end playback');
  }
  const antiLag = policy.getHlsBufferConfig({ profile: 'high', antiLag: true });
  assert.equal(antiLag.hlsOptions.backBufferLength, 10);
  assert.equal(antiLag.hlsOptions.fragLoadingTimeOut, 5000);
  const saver = policy.getHlsBufferConfig({ profile: 'high', batterySaver: true, timeshiftMode: 'ram' });
  assert.equal(saver.hlsOptions.maxBufferLength, 8);
  assert.equal(saver.hlsOptions.backBufferLength, 15);
  const timeshift = policy.getHlsBufferConfig({ profile: 'medium', timeshiftMode: 'ram' });
  assert.equal(timeshift.hlsOptions.backBufferLength, 60);
});

test('buffer-ahead measures only the range containing the playhead', () => {
  assert.equal(policy.bufferAheadSeconds([[0, 10], [20, 40]], 5), 5);
  assert.equal(policy.bufferAheadSeconds([[0, 10], [20, 40]], 15), 0);
  assert.equal(policy.bufferAheadSeconds([[0, 10]], 10), 0);
  assert.equal(policy.bufferAheadSeconds(null, 1), 0);
});

test('buffer meter maps observed seconds to a bounded visual scale and leaves missing data unknown', () => {
  assert.deepEqual(policy.bufferMeterState(null), { available: false, seconds: null, maxSeconds: 30, percent: 0, level: 'unknown' });
  assert.deepEqual(policy.bufferMeterState('not-reported'), { available: false, seconds: null, maxSeconds: 30, percent: 0, level: 'unknown' });
  assert.deepEqual(policy.bufferMeterState('0.0s'), { available: true, seconds: 0, maxSeconds: 30, percent: 0, level: 'low' });
  assert.deepEqual(policy.bufferMeterState('4.5s').level, 'low');
  assert.deepEqual(policy.bufferMeterState(10).level, 'medium');
  assert.deepEqual(policy.bufferMeterState(15).level, 'high');
  assert.equal(policy.bufferMeterState(42).percent, 100);
  assert.equal(policy.bufferMeterState(-1).available, false);
  assert.equal(policy.bufferMeterState(10, 0).maxSeconds, 30);
});
