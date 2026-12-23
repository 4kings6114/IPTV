(function (root) {
  'use strict';

  const DELAY_MIN_MS = -5000;
  const DELAY_MAX_MS = 5000;
  const DELAY_STEP_MS = 250;
  const SIZE_PX = Object.freeze({ small: 14, normal: 18, large: 24 });

  function normalizeSubtitleSize(value) {
    const size = String(value || '').trim().toLowerCase();
    return Object.prototype.hasOwnProperty.call(SIZE_PX, size) ? size : 'normal';
  }

  function subtitleFontSizePx(value) {
    return SIZE_PX[normalizeSubtitleSize(value)];
  }

  function normalizeSubtitleDelay(value) {
    const number = Number(value);
    if (!Number.isFinite(number)) return 0;
    const bounded = Math.max(DELAY_MIN_MS, Math.min(DELAY_MAX_MS, Math.round(number)));
    return Math.round(bounded / DELAY_STEP_MS) * DELAY_STEP_MS;
  }

  function normalizeSubtitleLanguage(value) {
    const language = String(value || '').trim().toLowerCase().slice(0, 32);
    return language || 'off';
  }

  function normalizeSubtitleSizePreferences(value) {
    const result = Object.create(null);
    if (!value || typeof value !== 'object' || Array.isArray(value)) return result;
    for (const [rawKey, rawSize] of Object.entries(value).slice(0, 500)) {
      const key = String(rawKey || '').trim().slice(0, 240);
      if (!key || /[\x00-\x1f\x7f]/.test(key)) continue;
      result[key] = normalizeSubtitleSize(rawSize);
    }
    return result;
  }

  function subtitleSizeForChannel(preferences, channelKey, fallback = 'normal') {
    const key = String(channelKey || '').trim().slice(0, 240);
    if (key && preferences && typeof preferences === 'object' && !Array.isArray(preferences) &&
        Object.prototype.hasOwnProperty.call(preferences, key)) return normalizeSubtitleSize(preferences[key]);
    return normalizeSubtitleSize(fallback);
  }

  function setSubtitleSizeForChannel(preferences, channelKey, size) {
    const result = normalizeSubtitleSizePreferences(preferences);
    const key = String(channelKey || '').trim().slice(0, 240);
    if (key && !/[\x00-\x1f\x7f]/.test(key)) {
      if (!Object.prototype.hasOwnProperty.call(result, key) && Object.keys(result).length >= 500) {
        delete result[Object.keys(result)[0]];
      }
      result[key] = normalizeSubtitleSize(size);
    }
    return result;
  }

  function clearSubtitleSizeForChannel(preferences, channelKey) {
    const result = normalizeSubtitleSizePreferences(preferences);
    const key = String(channelKey || '').trim().slice(0, 240);
    if (key) delete result[key];
    return result;
  }

  function normalizeSubtitleDelayPreferences(value) {
    const result = Object.create(null);
    if (!value || typeof value !== 'object' || Array.isArray(value)) return result;
    for (const [rawKey, rawDelay] of Object.entries(value).slice(0, 500)) {
      const key = String(rawKey || '').trim().slice(0, 240);
      if (!key || /[\x00-\x1f\x7f]/.test(key)) continue;
      result[key] = normalizeSubtitleDelay(rawDelay);
    }
    return result;
  }

  function subtitleDelayForChannel(preferences, channelKey, fallback = 0) {
    const key = String(channelKey || '').trim().slice(0, 240);
    if (key && preferences && typeof preferences === 'object' && !Array.isArray(preferences) &&
        Object.prototype.hasOwnProperty.call(preferences, key)) return normalizeSubtitleDelay(preferences[key]);
    return normalizeSubtitleDelay(fallback);
  }

  function setSubtitleDelayForChannel(preferences, channelKey, delay) {
    const result = normalizeSubtitleDelayPreferences(preferences);
    const key = String(channelKey || '').trim().slice(0, 240);
    if (key && !/[\x00-\x1f\x7f]/.test(key)) {
      if (!Object.prototype.hasOwnProperty.call(result, key) && Object.keys(result).length >= 500) {
        delete result[Object.keys(result)[0]];
      }
      result[key] = normalizeSubtitleDelay(delay);
    }
    return result;
  }

  function clearSubtitleDelayForChannel(preferences, channelKey) {
    const result = normalizeSubtitleDelayPreferences(preferences);
    const key = String(channelKey || '').trim().slice(0, 240);
    if (key) delete result[key];
    return result;
  }

  function normalizeSubtitleLanguagePreferences(value) {
    const result = Object.create(null);
    if (!value || typeof value !== 'object' || Array.isArray(value)) return result;
    for (const [rawKey, rawLanguage] of Object.entries(value).slice(0, 500)) {
      const key = String(rawKey || '').trim().slice(0, 240);
      if (!key || /[\x00-\x1f\x7f]/.test(key)) continue;
      result[key] = normalizeSubtitleLanguage(rawLanguage);
    }
    return result;
  }

  function preferredSubtitleLanguageForChannel(preferences, channelKey, fallback = 'off') {
    const key = String(channelKey || '').trim().slice(0, 240);
    if (!key || !preferences || typeof preferences !== 'object' || Array.isArray(preferences) ||
        !Object.prototype.hasOwnProperty.call(preferences, key)) return normalizeSubtitleLanguage(fallback);
    return normalizeSubtitleLanguage(preferences[key]);
  }

  function setSubtitleLanguageForChannel(preferences, channelKey, language) {
    const result = normalizeSubtitleLanguagePreferences(preferences);
    const key = String(channelKey || '').trim().slice(0, 240);
    if (key && !/[\x00-\x1f\x7f]/.test(key)) {
      if (!Object.prototype.hasOwnProperty.call(result, key) && Object.keys(result).length >= 500) {
        delete result[Object.keys(result)[0]];
      }
      result[key] = normalizeSubtitleLanguage(language);
    }
    return result;
  }

  function clearSubtitleLanguageForChannel(preferences, channelKey) {
    const result = normalizeSubtitleLanguagePreferences(preferences);
    const key = String(channelKey || '').trim().slice(0, 240);
    if (key) delete result[key];
    return result;
  }

  function findPreferredSubtitleIndex(tracks, preferredLanguage) {
    const preferred = normalizeSubtitleLanguage(preferredLanguage);
    if (preferred === 'off' || !Array.isArray(tracks)) return -1;
    const normalizedTracks = tracks.map(track => ({
      lang: String(track && (track.lang || track.language) || '').trim().toLowerCase(),
      label: String(track && (track.name || track.label) || '').trim().toLowerCase(),
    }));
    let index = normalizedTracks.findIndex(track => track.lang === preferred);
    if (index >= 0) return index;
    index = normalizedTracks.findIndex(track => track.lang.split('-')[0] === preferred || preferred.split('-')[0] === track.lang.split('-')[0]);
    if (index >= 0) return index;
    index = normalizedTracks.findIndex(track => track.label === preferred);
    if (index >= 0) return index;
    return normalizedTracks.findIndex(track => track.label.includes(preferred));
  }

  function subtitleTrackLabel(track, index, kind = 'Subtitle') {
    const label = String(track && (track.name || track.label || track.lang || track.language) || '').trim();
    return (label || `${kind} ${index + 1}`).slice(0, 120);
  }

  function subtitleTextToWebVtt(filename, text) {
    const name = String(filename || '').trim().toLowerCase();
    const source = String(text || '').replace(/^\uFEFF/, '').replace(/\r\n?/g, '\n');
    if (!/\.(?:srt|vtt)$/.test(name)) throw new TypeError('Unsupported subtitle format');
    if (!source.trim() || source.length > 4 * 1024 * 1024) throw new RangeError('Subtitle file is empty or too large');
    const isSrt = name.endsWith('.srt');
    let body = source.trim();
    if (isSrt) body = body.replace(/(\d{2,}:\d{2}:\d{2}),(\d{3})/g, '$1.$2');
    else if (!/^WEBVTT(?:[ \t].*)?(?:\n|$)/i.test(body)) throw new TypeError('Invalid WebVTT header');
    const timing = /(?:^|\n)(?:\d{2,}:)?\d{2}:\d{2}\.\d{3}\s+-->\s+(?:\d{2,}:)?\d{2}:\d{2}\.\d{3}(?:\s|$)/;
    if (!timing.test(body)) throw new TypeError('Subtitle file contains no valid cues');
    return `${isSrt ? 'WEBVTT\n\n' : ''}${body}\n`;
  }
  function createCueDelayController() {
    const originalTimes = new WeakMap();
    return function applyCueDelay(cues, requestedDelayMs) {
      if (!cues || typeof cues.length !== 'number') return 0;
      const delaySeconds = normalizeSubtitleDelay(requestedDelayMs) / 1000;
      let updated = 0;
      for (let i = 0; i < cues.length; i += 1) {
        const cue = cues[i];
        if (!cue || (typeof cue !== 'object' && typeof cue !== 'function')) continue;
        let original = originalTimes.get(cue);
        if (!original) {
          const start = Number(cue.startTime);
          const end = Number(cue.endTime);
          if (!Number.isFinite(start) || !Number.isFinite(end) || end <= start) continue;
          original = { start, end };
          originalTimes.set(cue, original);
        }
        const start = Math.max(0, original.start + delaySeconds);
        const end = Math.max(start + 0.001, original.end + delaySeconds);
        try {
          // Keep cue boundaries valid while moving either later or earlier.
          if (start > Number(cue.startTime)) {
            cue.endTime = end;
            cue.startTime = start;
          } else {
            cue.startTime = start;
            cue.endTime = end;
          }
          updated += 1;
        } catch (_) {
          // Some browser-owned cues are read-only; leave those untouched.
        }
      }
      return updated;
    };
  }

  const api = Object.freeze({
    DELAY_MIN_MS,
    DELAY_MAX_MS,
    DELAY_STEP_MS,
    normalizeSubtitleSize,
    subtitleFontSizePx,
    normalizeSubtitleDelay,
    normalizeSubtitleLanguage,
    normalizeSubtitleSizePreferences,
    subtitleSizeForChannel,
    setSubtitleSizeForChannel,
    clearSubtitleSizeForChannel,
    normalizeSubtitleDelayPreferences,
    subtitleDelayForChannel,
    setSubtitleDelayForChannel,
    clearSubtitleDelayForChannel,
    normalizeSubtitleLanguagePreferences,
    preferredSubtitleLanguageForChannel,
    setSubtitleLanguageForChannel,
    clearSubtitleLanguageForChannel,
    findPreferredSubtitleIndex,
    subtitleTrackLabel,
    subtitleTextToWebVtt,
    createCueDelayController,
  });

  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  root.SubtitleTrackPolicy = api;
})(typeof window !== 'undefined' ? window : globalThis);
