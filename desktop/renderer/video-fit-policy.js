(function (root) {
  'use strict';

  const MODES = Object.freeze(['contain', 'cover', 'fill']);
  const MAX_CHANNELS = 500;
  const MAX_KEY_LENGTH = 240;

  function normalizeVideoFitMode(value, fallback = 'contain') {
    const mode = String(value || '').trim().toLowerCase();
    if (MODES.includes(mode)) return mode;
    const safeFallback = String(fallback || '').trim().toLowerCase();
    return MODES.includes(safeFallback) ? safeFallback : 'contain';
  }

  function normalizeVideoFitPreferences(value) {
    const result = Object.create(null);
    if (!value || typeof value !== 'object' || Array.isArray(value)) return result;
    for (const [rawKey, rawMode] of Object.entries(value).slice(0, MAX_CHANNELS)) {
      const key = String(rawKey || '').trim().slice(0, MAX_KEY_LENGTH);
      if (!key || /[\x00-\x1f\x7f]/.test(key)) continue;
      result[key] = normalizeVideoFitMode(rawMode);
    }
    return result;
  }

  function videoFitModeForChannel(preferences, channelKey, fallback = 'contain') {
    const key = String(channelKey || '').trim().slice(0, MAX_KEY_LENGTH);
    if (key && preferences && typeof preferences === 'object' && !Array.isArray(preferences) &&
        Object.prototype.hasOwnProperty.call(preferences, key)) {
      return normalizeVideoFitMode(preferences[key], fallback);
    }
    return normalizeVideoFitMode(fallback);
  }

  function setVideoFitModeForChannel(preferences, channelKey, mode) {
    const result = normalizeVideoFitPreferences(preferences);
    const key = String(channelKey || '').trim().slice(0, MAX_KEY_LENGTH);
    if (key && !/[\x00-\x1f\x7f]/.test(key)) {
      if (!Object.prototype.hasOwnProperty.call(result, key) && Object.keys(result).length >= MAX_CHANNELS) {
        delete result[Object.keys(result)[0]];
      }
      result[key] = normalizeVideoFitMode(mode);
    }
    return result;
  }

  function clearVideoFitModeForChannel(preferences, channelKey) {
    const result = normalizeVideoFitPreferences(preferences);
    const key = String(channelKey || '').trim().slice(0, MAX_KEY_LENGTH);
    if (key) delete result[key];
    return result;
  }

  const api = Object.freeze({
    MODES,
    normalizeVideoFitMode,
    normalizeVideoFitPreferences,
    videoFitModeForChannel,
    setVideoFitModeForChannel,
    clearVideoFitModeForChannel,
  });

  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  root.VideoFitPolicy = api;
})(typeof window !== 'undefined' ? window : globalThis);
