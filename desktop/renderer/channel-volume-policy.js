(function (root) {
  'use strict';

  const MAX_CHANNELS = 500;
  const MAX_KEY_LENGTH = 240;

  function normalizeVolume(value, fallback = 100) {
    const number = Number(value);
    if (!Number.isFinite(number)) return Math.max(0, Math.min(100, Number(fallback) || 0));
    return Math.max(0, Math.min(100, Math.round(number)));
  }

  function normalizeVolumePreferences(value) {
    const result = Object.create(null);
    if (!value || typeof value !== 'object' || Array.isArray(value)) return result;
    for (const [rawKey, rawVolume] of Object.entries(value).slice(0, MAX_CHANNELS)) {
      const key = String(rawKey || '').trim().slice(0, MAX_KEY_LENGTH);
      if (!key || /[\x00-\x1f\x7f]/.test(key)) continue;
      result[key] = normalizeVolume(rawVolume);
    }
    return result;
  }

  function volumeForChannel(preferences, channelKey, fallback = 100) {
    const key = String(channelKey || '').trim().slice(0, MAX_KEY_LENGTH);
    if (key && preferences && typeof preferences === 'object' && !Array.isArray(preferences) &&
        Object.prototype.hasOwnProperty.call(preferences, key)) return normalizeVolume(preferences[key], fallback);
    return normalizeVolume(fallback);
  }

  function setVolumeForChannel(preferences, channelKey, volume) {
    const result = normalizeVolumePreferences(preferences);
    const key = String(channelKey || '').trim().slice(0, MAX_KEY_LENGTH);
    if (key && !/[\x00-\x1f\x7f]/.test(key)) {
      if (!Object.prototype.hasOwnProperty.call(result, key) && Object.keys(result).length >= MAX_CHANNELS) {
        delete result[Object.keys(result)[0]];
      }
      result[key] = normalizeVolume(volume);
    }
    return result;
  }

  function clearVolumeForChannel(preferences, channelKey) {
    const result = normalizeVolumePreferences(preferences);
    const key = String(channelKey || '').trim().slice(0, MAX_KEY_LENGTH);
    if (key) delete result[key];
    return result;
  }

  const api = Object.freeze({
    MAX_CHANNELS,
    normalizeVolume,
    normalizeVolumePreferences,
    volumeForChannel,
    setVolumeForChannel,
    clearVolumeForChannel,
  });

  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  root.ChannelVolumePolicy = api;
})(typeof window !== 'undefined' ? window : globalThis);
