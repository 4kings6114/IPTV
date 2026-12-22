/* Small, deterministic playback fallback policy shared by the renderer and tests. */
(function exposePlaybackEnginePolicy(root) {
  'use strict';

  function shouldAttemptAlternativeEngine(input = {}) {
    return input.autoFailover === true &&
      ['hls.js', 'libvlc'].includes(String(input.activeEngine || '')) &&
      input.isHls === true &&
      input.alternativeAlreadyTried !== true &&
      ['startup-timeout', 'media', 'unsupported'].includes(String(input.reason || ''));
  }

  const api = Object.freeze({ shouldAttemptAlternativeEngine });
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  if (root) root.PlaybackEnginePolicy = api;
})(typeof globalThis !== 'undefined' ? globalThis : this);
