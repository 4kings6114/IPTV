const test = require('node:test');
const assert = require('node:assert/strict');
const policy = require('../renderer/subtitle-track-policy');

test('subtitle preferences match language tags before human-readable labels', () => {
  const tracks = [
    { lang: 'en', name: 'English' },
    { lang: 'fa-IR', name: 'فارسی' },
    { language: 'ar', label: 'Arabic' },
  ];
  assert.equal(policy.findPreferredSubtitleIndex(tracks, 'fa-ir'), 1);
  assert.equal(policy.findPreferredSubtitleIndex(tracks, 'fa'), 1);
  assert.equal(policy.findPreferredSubtitleIndex(tracks, 'arabic'), 2);
  assert.equal(policy.findPreferredSubtitleIndex(tracks, 'OFF'), -1);
  assert.equal(policy.findPreferredSubtitleIndex([], 'en'), -1);
});

test('per-channel subtitle choices override the global default and can be cleared', () => {
  const preferences = policy.setSubtitleLanguageForChannel({}, 'channel-one', 'fa-IR');
  assert.equal(policy.preferredSubtitleLanguageForChannel(preferences, 'channel-one', 'en'), 'fa-ir');
  assert.equal(policy.preferredSubtitleLanguageForChannel(preferences, 'channel-two', 'en'), 'en');
  const off = policy.setSubtitleLanguageForChannel(preferences, 'channel-two', 'off');
  assert.equal(policy.preferredSubtitleLanguageForChannel(off, 'channel-two', 'en'), 'off');
  const cleared = policy.clearSubtitleLanguageForChannel(off, 'channel-two');
  assert.equal(policy.preferredSubtitleLanguageForChannel(cleared, 'channel-two', 'en'), 'en');
});

test('audio language preferences support a channel override, explicit default-track choice, and reset', () => {
  const preferences = policy.setSubtitleLanguageForChannel({}, 'channel-one', 'de');
  assert.equal(policy.findPreferredSubtitleIndex([{ lang: 'en' }, { lang: 'de' }],
    policy.preferredSubtitleLanguageForChannel(preferences, 'channel-one', 'fa')), 1);
  const defaultTrack = policy.setSubtitleLanguageForChannel(preferences, 'channel-one', 'off');
  assert.equal(policy.preferredSubtitleLanguageForChannel(defaultTrack, 'channel-one', 'fa'), 'off');
  const reset = policy.clearSubtitleLanguageForChannel(defaultTrack, 'channel-one');
  assert.equal(policy.preferredSubtitleLanguageForChannel(reset, 'channel-one', 'fa'), 'fa');
});

test('per-channel subtitle size overrides the global default and can be reset', () => {
  const preferences = policy.setSubtitleSizeForChannel({}, 'channel-one', 'large');
  assert.equal(policy.subtitleSizeForChannel(preferences, 'channel-one', 'small'), 'large');
  assert.equal(policy.subtitleSizeForChannel(preferences, 'channel-two', 'small'), 'small');
  const reset = policy.clearSubtitleSizeForChannel(preferences, 'channel-one');
  assert.equal(policy.subtitleSizeForChannel(reset, 'channel-one', 'normal'), 'normal');
  assert.equal(policy.normalizeSubtitleSizePreferences({ unsafe: '50px' }).unsafe, 'normal');
});

test('per-channel subtitle delay overrides the global default and can be reset', () => {
  const preferences = policy.setSubtitleDelayForChannel({}, 'channel-one', 1375);
  assert.equal(policy.subtitleDelayForChannel(preferences, 'channel-one', 0), 1500);
  assert.equal(policy.subtitleDelayForChannel(preferences, 'channel-two', -500), -500);
  const reset = policy.clearSubtitleDelayForChannel(preferences, 'channel-one');
  assert.equal(policy.subtitleDelayForChannel(reset, 'channel-one', 250), 250);
  const unsafe = policy.normalizeSubtitleDelayPreferences({ ['bad\nkey']: 500, ['x'.repeat(300)]: -9000 });
  assert.equal(Object.keys(unsafe).length, 1);
  assert.equal(Object.values(unsafe)[0], -5000);
});

test('per-channel subtitle preferences are bounded and discard unsafe keys', () => {
  const unsafe = { ['bad\nkey']: 'fa', ['x'.repeat(500)]: 'en' };
  const normalized = policy.normalizeSubtitleLanguagePreferences(unsafe);
  assert.equal(Object.keys(normalized).length, 1);
  assert.equal(Object.keys(normalized)[0].length, 240);
  assert.equal(Object.getPrototypeOf(policy.normalizeSubtitleLanguagePreferences(null)), null);
  const full = Object.fromEntries(Array.from({ length: 500 }, (_, index) => [`channel-${index}`, 'en']));
  const capped = policy.setSubtitleLanguageForChannel(full, 'new-channel', 'fa');
  assert.equal(Object.keys(capped).length, 500);
  assert.equal(capped['new-channel'], 'fa');
});

test('subtitle labels are plain bounded text with stable fallbacks', () => {
  assert.equal(policy.subtitleTrackLabel({ label: 'English CC' }, 0), 'English CC');
  assert.equal(policy.subtitleTrackLabel({}, 1, 'Caption'), 'Caption 2');
  assert.equal(policy.subtitleTrackLabel({ name: 'x'.repeat(200) }, 0).length, 120);
});

test('local SRT subtitles convert safely to WebVTT and normalize line endings', () => {
  const srt = '\uFEFF1\r\n00:00:01,250 --> 00:00:03,500\r\nHello\r\n';
  assert.equal(policy.subtitleTextToWebVtt('captions.SRT', srt), 'WEBVTT\n\n1\n00:00:01.250 --> 00:00:03.500\nHello\n');
  assert.equal(policy.subtitleTextToWebVtt('captions.vtt', 'WEBVTT\n\n00:01.000 --> 00:02.000\nHi'), 'WEBVTT\n\n00:01.000 --> 00:02.000\nHi\n');
});

test('local subtitle conversion rejects unsupported, malformed, and oversized files', () => {
  assert.throws(() => policy.subtitleTextToWebVtt('captions.txt', 'data'), /Unsupported/);
  assert.throws(() => policy.subtitleTextToWebVtt('captions.vtt', 'not a VTT file'), /header/);
  assert.throws(() => policy.subtitleTextToWebVtt('captions.srt', '1\nnot a cue'), /valid cues/);
  assert.throws(() => policy.subtitleTextToWebVtt('captions.srt', 'x'.repeat(4 * 1024 * 1024 + 1)), /too large/);
});

test('subtitle font sizes accept only the supported presets', () => {
  assert.equal(policy.normalizeSubtitleSize('small'), 'small');
  assert.equal(policy.subtitleFontSizePx('large'), 24);
  assert.equal(policy.normalizeSubtitleSize('100px; color:red'), 'normal');
  assert.equal(policy.subtitleFontSizePx('unknown'), 18);
});

test('subtitle delay is bounded, quantized, and defaults safely', () => {
  assert.equal(policy.normalizeSubtitleDelay(-2500), -2500);
  assert.equal(policy.normalizeSubtitleDelay(1234), 1250);
  assert.equal(policy.normalizeSubtitleDelay(-9000), -5000);
  assert.equal(policy.normalizeSubtitleDelay(9000), 5000);
  assert.equal(policy.normalizeSubtitleDelay('n/a'), 0);
});

test('cue delay is idempotent, reversible, bounded, and applies to cues added later', () => {
  const applyDelay = policy.createCueDelayController();
  const first = { startTime: 10, endTime: 12 };
  const cues = [first];

  assert.equal(applyDelay(cues, 1500), 1);
  assert.deepEqual(first, { startTime: 11.5, endTime: 13.5 });
  assert.equal(applyDelay(cues, 1500), 1);
  assert.deepEqual(first, { startTime: 11.5, endTime: 13.5 });

  const second = { startTime: 20, endTime: 21 };
  cues.push(second);
  assert.equal(applyDelay(cues, -5000), 2);
  assert.deepEqual(first, { startTime: 5, endTime: 7 });
  assert.deepEqual(second, { startTime: 15, endTime: 16 });

  assert.equal(applyDelay(cues, 0), 2);
  assert.deepEqual(first, { startTime: 10, endTime: 12 });
  assert.deepEqual(second, { startTime: 20, endTime: 21 });
});

test('negative cue delays clamp start time at zero and preserve a positive duration', () => {
  const applyDelay = policy.createCueDelayController();
  const cue = { startTime: 0.2, endTime: 0.8 };
  assert.equal(applyDelay([cue], -5000), 1);
  assert.equal(cue.startTime, 0);
  assert.ok(cue.endTime > cue.startTime);
});
