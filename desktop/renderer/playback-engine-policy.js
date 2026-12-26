/* Small, deterministic playback fallback policy shared by the renderer and tests. */
(function exposePlaybackEnginePolicy(root) {
  'use strict';

  const ENGINE_PREFERENCES = Object.freeze(['auto', 'libvlc', 'browser']);

  function normalizeEnginePreference(value) {
    return ENGINE_PREFERENCES.includes(String(value || '')) ? String(value) : 'auto';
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

  // Direct files the browser engine cannot demux (Matroska, MPEG-TS, ...) would
  // always fail in HTML5 first and only reach libVLC after an error round-trip.
  // Starting libVLC for these extensions saves that black-screen delay.
  const LIBVLC_FILE_EXTENSIONS = /\.(?:mkv|avi|wmv|flv|mpg|mpeg|m2ts|ts|vob|3gp|ogv)(?:[?#]|$)/i;
  const HLS_MARKER_RE = /(?:\.m3u8?|format=m3u8|output=m3u8)(?:[?#]|$)/i;

  function directFilePrefersLibVlc(url) {
    const raw = String(url || '');
    if (!/^https?:\/\//i.test(raw)) return false;
    if (HLS_MARKER_RE.test(raw)) return false; // the HLS engine chain handles playlists
    return LIBVLC_FILE_EXTENSIONS.test(raw);
  }

  function selectInitialEngine(input = {}) {
    if (input.forceNativeFallback === true) return 'html5-native';
    const preference = normalizeEnginePreference(input.preference);
    // The user's explicit browser choice wins over the container heuristic.
    if (input.directFileNeedsVlc === true && input.libVlcAvailable === true && preference !== 'browser') return 'libvlc';
    if (preference === 'libvlc' && input.libVlcAvailable === true) return 'libvlc';
    if (input.isHls === true && input.hlsSupported === true) return 'hls.js';
    return 'html5-native';
  }

  const api = Object.freeze({ ENGINE_PREFERENCES, normalizeEnginePreference, selectInitialEngine, shouldAttemptAlternativeEngine, directFilePrefersLibVlc });
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  if (root) root.PlaybackEnginePolicy = api;
})(typeof globalThis !== 'undefined' ? globalThis : this);
