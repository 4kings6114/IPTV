(function (root) {
  'use strict';

  const CODECS = Object.freeze([
    Object.freeze({ id: 'avc', label: 'H.264 / AVC', kind: 'video', mime: 'video/mp4; codecs="avc1.42E01E"', width: 1280, height: 720, bitrate: 2500000, framerate: 30 }),
    Object.freeze({ id: 'hevc', label: 'H.265 / HEVC', kind: 'video', mime: 'video/mp4; codecs="hvc1.1.6.L93.B0"', width: 1280, height: 720, bitrate: 2500000, framerate: 30 }),
    Object.freeze({ id: 'vp9', label: 'VP9', kind: 'video', mime: 'video/webm; codecs="vp09.00.10.08"', width: 1280, height: 720, bitrate: 2500000, framerate: 30 }),
    Object.freeze({ id: 'av1', label: 'AV1', kind: 'video', mime: 'video/mp4; codecs="av01.0.04M.08"', width: 1280, height: 720, bitrate: 2500000, framerate: 30 }),
    Object.freeze({ id: 'aac', label: 'AAC', kind: 'audio', mime: 'audio/mp4; codecs="mp4a.40.2"', bitrate: 192000, samplerate: 48000, channels: 2 }),
    Object.freeze({ id: 'ac3', label: 'Dolby Digital / AC-3', kind: 'audio', mime: 'audio/mp4; codecs="ac-3"', bitrate: 384000, samplerate: 48000, channels: 6 }),
    Object.freeze({ id: 'eac3', label: 'Dolby Digital Plus / E-AC-3', kind: 'audio', mime: 'audio/mp4; codecs="ec-3"', bitrate: 384000, samplerate: 48000, channels: 6 }),
    Object.freeze({ id: 'opus', label: 'Opus', kind: 'audio', mime: 'audio/webm; codecs="opus"', bitrate: 128000, samplerate: 48000, channels: 2 }),
  ]);

  function normalizeCanPlayType(value) {
    const result = String(value || '').trim().toLowerCase();
    return result === 'probably' ? 'probably' : result === 'maybe' ? 'maybe' : 'no';
  }

  function mediaCapabilityConfig(codec) {
    if (!codec || !['audio', 'video'].includes(codec.kind)) return null;
    if (codec.kind === 'video') {
      return { type: 'media-source', video: {
        contentType: codec.mime,
        width: codec.width,
        height: codec.height,
        bitrate: codec.bitrate,
        framerate: codec.framerate,
      } };
    }
    return { type: 'media-source', audio: {
      contentType: codec.mime,
      channels: String(codec.channels),
      bitrate: codec.bitrate,
      samplerate: codec.samplerate,
    } };
  }

  function summarizeCapability({ mse, html5, mediaCapabilities } = {}) {
    if (mediaCapabilities && mediaCapabilities.supported === true) return 'supported';
    if (mse === true || html5 === 'probably') return 'supported';
    if (html5 === 'maybe') return 'possible';
    if (mse === false && html5 === 'no' && mediaCapabilities && mediaCapabilities.supported === false) return 'unsupported';
    return 'unknown';
  }

  function matchReportedCodecFamilies(value) {
    const tokens = String(value || '').toLowerCase().split(/[,/;\s]+/).map(token => token.replace(/^["']|["']$/g, '')).filter(Boolean);
    const prefixes = {
      avc: ['avc1', 'avc3'],
      hevc: ['hvc1', 'hev1'],
      vp9: ['vp09', 'vp9'],
      av1: ['av01'],
      aac: ['mp4a'],
      ac3: ['ac-3'],
      eac3: ['ec-3'],
      opus: ['opus'],
    };
    return CODECS.filter(codec => tokens.some(token => (prefixes[codec.id] || []).some(prefix => token === prefix || token.startsWith(prefix + '.'))));
  }

  const api = Object.freeze({ CODECS, normalizeCanPlayType, mediaCapabilityConfig, summarizeCapability, matchReportedCodecFamilies });
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  root.CodecCapabilityPolicy = api;
})(typeof window !== 'undefined' ? window : globalThis);
