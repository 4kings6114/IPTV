/* Small, deterministic playback fallback policy shared by the renderer and tests. */
(function exposePlaybackEnginePolicy(root) {
  'use strict';

  const ENGINE_PREFERENCES = Object.freeze(['auto', 'libvlc', 'browser']);

  function normalizeEnginePreference(value) {
    return ENGINE_PREFERENCES.includes(String(value || '')) ? String(value) : 'auto';
  }

  function selectInitialEngine(input = {}) {
    if (input.forceNativeFallback === true) return 'html5-native';
    const preference = normalizeEnginePreference(input.preference);
    if (preference === 'libvlc' && input.libVlcAvailable === true) return 'libvlc';
    if (input.isHls === true && input.hlsSupported === true) return 'hls.js';
    return 'html5-native';
  }

  function shouldAttemptAlternativeEngine(input = {}) {
    return input.autoFailover === true && normalizeEnginePreference(input.preference) !== 'browser' &&
      // HLS can switch between HLS.js and libVLC. Other streams (e.g. raw MPEG-TS)
      // start in the browser engine and can only move to libVLC.
      (input.isHls === true
        ? ['hls.js', 'libvlc'].includes(String(input.activeEngine || ''))
        : String(input.activeEngine || '') === 'html5-native') &&
      input.alternativeAlreadyTried !== true &&
      ['startup-timeout', 'media', 'unsupported'].includes(String(input.reason || ''));
  }

  const api = Object.freeze({ ENGINE_PREFERENCES, normalizeEnginePreference, selectInitialEngine, shouldAttemptAlternativeEngine });
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  if (root) root.PlaybackEnginePolicy = api;
})(typeof globalThis !== 'undefined' ? globalThis : this);
