(function (root) {
  'use strict';

  const PROFILES = Object.freeze(['low', 'medium', 'high']);
  const PROFILE_ALIASES = Object.freeze({
    low: 'low', 'low-latency': 'low', weak: 'low',
    medium: 'medium', balanced: 'medium',
    high: 'high', stable: 'high',
  });

  function normalizeBufferProfile(value) {
    return PROFILE_ALIASES[String(value || '').trim().toLowerCase()] || 'medium';
  }

  function getHlsBufferConfig(options = {}) {
    const requestedProfile = normalizeBufferProfile(options.profile);
    const antiLag = options.antiLag === true;
    const weak = options.weakNetwork === true || options.lowData === true || antiLag;
    const saver = options.batterySaver === true;
    const profile = weak ? 'low' : requestedProfile;
    const presets = {
      low: {
        maxBufferLength: 8, maxMaxBufferLength: 16, liveSyncDurationCount: 2, backBufferLength: 15,
        fragLoadingMaxRetry: 0, manifestLoadingMaxRetry: 0, levelLoadingMaxRetry: 0,
        manifestLoadingTimeOut: 5000, levelLoadingTimeOut: 5000, fragLoadingTimeOut: 6000,
      },
      medium: {
        maxBufferLength: 20, maxMaxBufferLength: 40, liveSyncDurationCount: 3, backBufferLength: 30,
        fragLoadingMaxRetry: 0, manifestLoadingMaxRetry: 0, levelLoadingMaxRetry: 0,
        manifestLoadingTimeOut: 6000, levelLoadingTimeOut: 6000, fragLoadingTimeOut: 8000,
      },
      high: {
        maxBufferLength: 30, maxMaxBufferLength: 60, liveSyncDurationCount: 4, backBufferLength: 45,
        fragLoadingMaxRetry: 1, manifestLoadingMaxRetry: 1, levelLoadingMaxRetry: 1,
        manifestLoadingTimeOut: 8000, levelLoadingTimeOut: 8000, fragLoadingTimeOut: 10000,
      },
    };
    const hlsOptions = { ...presets[profile] };
    if (weak) {
      hlsOptions.maxBufferLength = Math.min(hlsOptions.maxBufferLength, 12);
      hlsOptions.maxMaxBufferLength = Math.min(hlsOptions.maxMaxBufferLength, 24);
      hlsOptions.backBufferLength = Math.min(hlsOptions.backBufferLength, 20);
      hlsOptions.manifestLoadingTimeOut = Math.min(hlsOptions.manifestLoadingTimeOut, 5000);
      hlsOptions.levelLoadingTimeOut = Math.min(hlsOptions.levelLoadingTimeOut, 5000);
      hlsOptions.fragLoadingTimeOut = Math.min(hlsOptions.fragLoadingTimeOut, 6000);
      hlsOptions.manifestLoadingMaxRetry = 0;
      hlsOptions.levelLoadingMaxRetry = 0;
      hlsOptions.fragLoadingMaxRetry = 0;
    }
    if (antiLag) {
      hlsOptions.maxBufferLength = Math.min(hlsOptions.maxBufferLength, 8);
      hlsOptions.maxMaxBufferLength = Math.min(hlsOptions.maxMaxBufferLength, 16);
      hlsOptions.backBufferLength = Math.min(hlsOptions.backBufferLength, 10);
      hlsOptions.liveSyncDurationCount = 2;
      hlsOptions.manifestLoadingTimeOut = Math.min(hlsOptions.manifestLoadingTimeOut, 4000);
      hlsOptions.levelLoadingTimeOut = Math.min(hlsOptions.levelLoadingTimeOut, 4000);
      hlsOptions.fragLoadingTimeOut = Math.min(hlsOptions.fragLoadingTimeOut, 5000);
    }
    if (saver) {
      hlsOptions.maxBufferLength = Math.min(hlsOptions.maxBufferLength, 8);
      hlsOptions.maxMaxBufferLength = Math.min(hlsOptions.maxMaxBufferLength, 16);
      hlsOptions.backBufferLength = Math.min(hlsOptions.backBufferLength, 15);
    }
    if (options.timeshiftMode === 'ram') hlsOptions.backBufferLength = 60;
    else hlsOptions.backBufferLength = Math.min(hlsOptions.backBufferLength, 15);
    if (saver) hlsOptions.backBufferLength = Math.min(hlsOptions.backBufferLength, 15);

    return Object.freeze({
      requestedProfile,
      effectiveProfile: profile,
      targetBufferSeconds: hlsOptions.maxBufferLength,
      lowLatencyMode: profile === 'low' || weak || antiLag,
      weakNetwork: weak,
      batterySaver: saver,
      hlsOptions: Object.freeze(hlsOptions),
    });
  }

  function bufferAheadSeconds(ranges, currentTime) {
    const now = Number(currentTime);
    if (!Array.isArray(ranges) || !Number.isFinite(now)) return 0;
    const range = ranges.find(item => Array.isArray(item) && Number.isFinite(Number(item[0])) &&
      Number.isFinite(Number(item[1])) && Number(item[0]) <= now + 0.25 && Number(item[1]) >= now);
    return range ? Math.max(0, Number(range[1]) - now) : 0;
  }

  function bufferMeterState(value, maxSeconds = 30) {
    const max = Number(maxSeconds);
    const validMax = Number.isFinite(max) && max > 0 ? max : 30;
    const match = typeof value === 'number' ? null : String(value == null ? '' : value).trim().match(/^(\d+(?:\.\d+)?)\s*s?$/i);
    const seconds = typeof value === 'number' ? value : (match ? Number(match[1]) : NaN);
    if (!Number.isFinite(seconds) || seconds < 0) {
      return Object.freeze({ available: false, seconds: null, maxSeconds: validMax, percent: 0, level: 'unknown' });
    }
    return Object.freeze({
      available: true,
      seconds,
      maxSeconds: validMax,
      percent: Math.round(Math.min(seconds, validMax) / validMax * 100),
      level: seconds < 5 ? 'low' : seconds < 15 ? 'medium' : 'high',
    });
  }

  const api = Object.freeze({ PROFILES, normalizeBufferProfile, getHlsBufferConfig, bufferAheadSeconds, bufferMeterState });
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  root.BufferProfilePolicy = api;
})(typeof window !== 'undefined' ? window : globalThis);
