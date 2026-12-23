const test = require('node:test');
const assert = require('node:assert/strict');
const policy = require('../renderer/codec-capability-policy');

test('codec capability matrix contains only representative local audio and video formats', () => {
  assert.deepEqual(policy.CODECS.map(codec => codec.id), ['avc', 'hevc', 'vp9', 'av1', 'aac', 'ac3', 'eac3', 'opus']);
  assert.ok(policy.CODECS.every(codec => codec.mime.startsWith(`${codec.kind}/`)));
  assert.ok(policy.CODECS.every(codec => codec.mime.includes('codecs=')));
});

test('canPlayType values normalize conservatively', () => {
  assert.equal(policy.normalizeCanPlayType(' probably '), 'probably');
  assert.equal(policy.normalizeCanPlayType('maybe'), 'maybe');
  for (const value of ['', null, undefined, 'no', 'unexpected']) {
    assert.equal(policy.normalizeCanPlayType(value), 'no');
  }
});

test('MediaCapabilities configs use local media-source decoding descriptors', () => {
  const video = policy.mediaCapabilityConfig(policy.CODECS.find(codec => codec.id === 'avc'));
  assert.equal(video.type, 'media-source');
  assert.equal(video.video.contentType, 'video/mp4; codecs="avc1.42E01E"');
  assert.equal(video.video.width, 1280);
  assert.equal(video.video.height, 720);
  assert.equal(video.video.framerate, 30);

  const audio = policy.mediaCapabilityConfig(policy.CODECS.find(codec => codec.id === 'aac'));
  assert.equal(audio.type, 'media-source');
  assert.equal(audio.audio.contentType, 'audio/mp4; codecs="mp4a.40.2"');
  assert.equal(audio.audio.channels, '2');
  assert.equal(policy.mediaCapabilityConfig(null), null);
});

test('reported HLS codec strings match known codec families conservatively', () => {
  assert.deepEqual(policy.matchReportedCodecFamilies('avc1.64001f/mp4a.40.2').map(codec => codec.id), ['avc', 'aac']);
  assert.deepEqual(policy.matchReportedCodecFamilies('hvc1.1.6.L93.B0,ec-3').map(codec => codec.id), ['hevc', 'eac3']);
  assert.deepEqual(policy.matchReportedCodecFamilies('vp09.00.10.08;opus').map(codec => codec.id), ['vp9', 'opus']);
  assert.deepEqual(policy.matchReportedCodecFamilies('av01.0.04M.08').map(codec => codec.id), ['av1']);
  assert.deepEqual(policy.matchReportedCodecFamilies('unknown-codec'), []);
  assert.deepEqual(policy.matchReportedCodecFamilies(''), []);
});

test('capability summary distinguishes supported, possible, unsupported, and unknown', () => {
  assert.equal(policy.summarizeCapability({ mediaCapabilities: { supported: true } }), 'supported');
  assert.equal(policy.summarizeCapability({ mse: true }), 'supported');
  assert.equal(policy.summarizeCapability({ html5: 'probably' }), 'supported');
  assert.equal(policy.summarizeCapability({ html5: 'maybe' }), 'possible');
  assert.equal(policy.summarizeCapability({ mse: false, html5: 'no', mediaCapabilities: { supported: false } }), 'unsupported');
  assert.equal(policy.summarizeCapability({ mse: null, html5: 'no', mediaCapabilities: null }), 'unknown');
  assert.equal(policy.summarizeCapability({ mse: false, html5: 'no' }), 'unknown');
});
