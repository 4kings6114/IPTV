(function (root) {
  'use strict';

  const ENGINES = Object.freeze(['auto', 'libvlc', 'browser']);
  const MAX_CHANNELS = 500;
  const MAX_KEY_LENGTH = 240;

  function normalizeEngine(value, fallback = 'auto') {
    const engine = String(value || '').trim().toLowerCase();
    if (ENGINES.includes(engine)) return engine;
    const safeFallback = String(fallback || '').trim().toLowerCase();
    return ENGINES.includes(safeFallback) ? safeFallback : 'auto';
  }

  function normalizePreferences(value) {
    const result = Object.create(null);
    if (!value || typeof value !== 'object' || Array.isArray(value)) return result;
    for (const [rawKey, rawEngine] of Object.entries(value).slice(0, MAX_CHANNELS)) {
      const key = String(rawKey || '').trim().slice(0, MAX_KEY_LENGTH);
      if (!key || /[\x00-\x1f\x7f]/.test(key)) continue;
      const engine = String(rawEngine || '').trim().toLowerCase();
      if (ENGINES.includes(engine)) result[key] = engine;
    }
    return result;
  }

  function engineForChannel(preferences, channelKey, fallback = 'auto') {
    const key = String(channelKey || '').trim().slice(0, MAX_KEY_LENGTH);
    if (key && preferences && typeof preferences === 'object' && !Array.isArray(preferences) &&
        Object.prototype.hasOwnProperty.call(preferences, key)) return normalizeEngine(preferences[key], fallback);
    return normalizeEngine(fallback);
  }

  function setEngineForChannel(preferences, channelKey, engine) {
    const result = normalizePreferences(preferences);
    const key = String(channelKey || '').trim().slice(0, MAX_KEY_LENGTH);
    if (key && !/[\x00-\x1f\x7f]/.test(key)) {
      if (!Object.prototype.hasOwnProperty.call(result, key) && Object.keys(result).length >= MAX_CHANNELS) {
        delete result[Object.keys(result)[0]];
      }
      result[key] = normalizeEngine(engine);
    }
    return result;
  }

  function clearEngineForChannel(preferences, channelKey) {
    const result = normalizePreferences(preferences);
    const key = String(channelKey || '').trim().slice(0, MAX_KEY_LENGTH);
    if (key) delete result[key];
    return result;
  }

  const api = Object.freeze({ ENGINES, normalizeEngine, normalizePreferences, engineForChannel, setEngineForChannel, clearEngineForChannel });
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  root.ChannelPlaybackEnginePolicy = api;
})(typeof window !== 'undefined' ? window : globalThis);
