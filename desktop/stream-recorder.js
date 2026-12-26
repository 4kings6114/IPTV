'use strict';

/* Stream recorder for the main process: writes a live or on-demand stream to
   disk while it plays (or without any playback at all, for scheduled
   recordings). Two kinds are supported:
   - direct: a plain byte stream (MPEG-TS, MP4, ...) copied to a .ts file.
   - hls: media playlists are polled, new segments are downloaded in order and
     appended to the same .ts file. Encrypted (AES-128/SAMPLE-AES) or fMP4
     playlists are rejected instead of producing a broken file.
   Every recording is bounded by a duration and a size cap. */

const fs = require('fs');
const path = require('path');
const { Readable } = require('stream');
const { pipeline } = require('stream/promises');
const { validateRemoteUrl } = require('./remote-fetch');

const HLS_URL_RE = /(?:\.m3u8?|format=m3u8|output=m3u8)(?:[?#]|$)/i;

function recordingKindOf(url) {
  const raw = String(url || '').trim();
  if (!/^https?:\/\//i.test(raw) || /\s/.test(raw)) return '';
  return HLS_URL_RE.test(raw) ? 'hls' : 'direct';
}

// Minimal media-playlist reader: segment URLs in order, target duration,
// ENDLIST flag and reasons a concatenating recorder cannot handle the content.
function parseMediaPlaylist(text, baseUrl) {
  const raw = String(text || '');
  const lines = raw.split(/\r?\n/);
  const segments = [];
  let targetDuration = 0;
  let ended = false;
  let encrypted = false;
  let fmp4 = false;
  let expectSegment = false;
  let pendingDuration = 0;
  for (const lineRaw of lines) {
    const line = lineRaw.trim();
    if (!line) continue;
    if (line.startsWith('#EXT-X-KEY')) {
      const method = /METHOD=([A-Z0-9-]+)/.exec(line);
      if (method && method[1] !== 'NONE') encrypted = true;
      continue;
    }
    if (line.startsWith('#EXT-X-MAP')) { fmp4 = true; continue; }
    if (line.startsWith('#EXT-X-TARGETDURATION')) {
      const value = Number(line.split(':')[1]);
      if (Number.isFinite(value) && value > 0) targetDuration = value;
      continue;
    }
    if (line.startsWith('#EXT-X-ENDLIST')) { ended = true; continue; }
    if (line.startsWith('#EXTINF')) {
      const match = /#EXTINF:\s*([0-9.]+)/.exec(line);
      pendingDuration = match ? Number(match[1]) : 0;
      expectSegment = true;
      continue;
    }
    if (line.startsWith('#')) continue;
    if (!expectSegment) continue;
    expectSegment = false;
    let resolved = '';
    try { resolved = new URL(line, baseUrl).toString(); } catch (_) { resolved = ''; }
    if (resolved) segments.push({ url: resolved, duration: pendingDuration });
    pendingDuration = 0;
  }
  return { segments, targetDuration: targetDuration || 6, ended, encrypted, fmp4 };
}

function clampDurationSec(value) {
  const requested = Number(value);
  if (!Number.isFinite(requested)) return 4 * 3600;
  return Math.max(10, Math.min(12 * 3600, Math.round(requested)));
}

function clampBytes(value) {
  const requested = Number(value);
  if (!Number.isFinite(requested)) return 8 * 1024 * 1024 * 1024;
  return Math.max(1024 * 1024, Math.min(32 * 1024 * 1024 * 1024, Math.round(requested)));
}

function timestampForFile(now) {
  const d = new Date(Number(now) || Date.now());
  const two = value => String(value).padStart(2, '0');
  return `${d.getFullYear()}${two(d.getMonth() + 1)}${two(d.getDate())}-${two(d.getHours())}${two(d.getMinutes())}${two(d.getSeconds())}`;
}

function createStreamRecorder({
  fetchImpl = (url, options) => fetch(url, options),
  openWriteStream = (file) => fs.createWriteStream(file),
  ensureDirectory = (dir) => { fs.mkdirSync(dir, { recursive: true }); },
  removeFile = (file) => { fs.unlinkSync(file); },
  now = () => Date.now(),
  delay = (ms) => new Promise(resolve => setTimeout(resolve, ms)),
} = {}) {
  let active = null; // { id, file, kind, bytes, startedAt, maxBytes, controller, finished, summary, abortReason }
  let counter = 0;

  function summarize(state, extra = {}) {
    return {
      ok: !state.error,
      file: state.file,
      kind: state.kind,
      bytes: state.bytes,
      durationSec: Math.max(0, Math.round((state.endedAt || now()) - state.startedAt) / 1000),
      reason: state.error ? 'error' : (state.abortReason || 'stopped'),
      error: state.error ? String(state.error.message || state.error) : '',
      ...extra,
    };
  }

  async function finish(state, { abortReason = '', error = null } = {}) {
    if (state.finished) return state.summary;
    state.finished = true;
    state.abortReason = abortReason || state.abortReason || '';
    if (error && !state.error) state.error = error;
    state.endedAt = now();
    try { if (state.controller && !state.controller.signal.aborted) state.controller.abort(); } catch (_) { /* done */ }
    try { if (state.writeStream && !state.writeStream.destroyed) state.writeStream.end(); } catch (_) { /* done */ }
    // A recording that failed before writing anything must not leave an empty
    // file behind. createWriteStream opens the handle asynchronously, so wait
    // for it to open, then close it, then remove the file: removing before the
    // open callback silently kills the pending write on Windows instead.
    if (state.error && state.bytes === 0) {
      await new Promise((resolve) => {
        let settled = false;
        const done = () => { if (!settled) { settled = true; resolve(); } };
        const stream = state.writeStream;
        if (!stream) return done();
        const onClose = () => { clearTimeout(timer); done(); };
        const timer = setTimeout(() => { try { stream.destroy(); } catch (_) {} onClose(); }, 2000);
        stream.once('close', onClose);
        if (stream.writableEnded || stream.destroyed || stream.writableLength === 0) {
          // The handle may still be opening; end() flushes, then 'close' fires.
          try { stream.end(); } catch (_) { /* already closed */ }
        }
      });
      try { removeFile(state.file); } catch (_) { /* best effort */ }
      state.file = '';
    }
    state.summary = summarize(state);
    return state.summary;
  }

  function registerWriteHelpers(state) {
    state.write = (buffer) => new Promise((resolve, reject) => {
      if (state.writeStream.destroyed || state.writeStream.writableEnded) { reject(new Error('Recording file is closed.')); return; }
      state.writeStream.write(buffer, (error) => error ? reject(error) : resolve());
    });
    state.writeStream.on('error', (error) => { finish(state, { error }); });
  }

  async function fetchWithTimeout(state, url, accept) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 20000);
    try {
      const headers = { Accept: accept, 'Accept-Encoding': 'identity' };
      if (state.headers.userAgent) headers['User-Agent'] = state.headers.userAgent;
      if (state.headers.referer) headers['Referer'] = state.headers.referer;
      if (state.headers.origin) headers['Origin'] = state.headers.origin;
      const response = await fetchImpl(url, { method: 'GET', redirect: 'follow', signal: controller.signal, headers });
      if (!response || !response.ok) {
        throw Object.assign(new Error(`HTTP ${response ? response.status : 0}`), { code: 'ERR_REC_HTTP' });
      }
      return response;
    } finally {
      clearTimeout(timer);
    }
  }

  function guardSize(state) {
    if (state.bytes > state.maxBytes) {
      return Object.assign(new Error('Recording exceeded the size cap.'), { code: 'ERR_REC_TOO_LARGE' });
    }
    return null;
  }

  // A pending body read must not outlive a stop: race it against the abort
  // signal so the loop can always exit.
  function readOrAbort(state, reader) {
    let onAbort;
    const abortPromise = new Promise((_, reject) => {
      onAbort = () => reject(new Error('Recording stopped.'));
      state.controller.signal.addEventListener('abort', onAbort, { once: true });
    });
    return Promise.race([reader.read(), abortPromise]).finally(() => {
      state.controller.signal.removeEventListener('abort', onAbort);
    });
  }

  async function runDirect(state) {
    try {
      const response = await fetchWithTimeout(state, state.url, 'video/*, application/octet-stream, */*');
      const body = response.body;
      if (!body || typeof body.getReader !== 'function') throw new Error('The server sent no readable body.');
      const reader = body.getReader();
      for (;;) {
        if (state.finished || state.controller.signal.aborted) break;
        const { done, value } = await readOrAbort(state, reader);
        if (done) break;
        if (value && value.length) {
          const buffer = Buffer.from(value);
          await state.write(buffer);
          state.bytes += buffer.length;
          const tooLarge = guardSize(state);
          if (tooLarge) { await finish(state, { abortReason: 'too-large', error: tooLarge }); break; }
          if (now() - state.startedAt >= state.maxDurationSec * 1000) { await finish(state, { abortReason: 'max-duration' }); break; }
        }
      }
      if (!state.finished) await finish(state, { abortReason: 'completed' });
    } catch (error) {
      if (!state.finished) await finish(state, { error });
    }
  }

  async function runHls(state) {
    const seen = new Set();
    try {
      for (;;) {
        if (state.finished || state.controller.signal.aborted) break;
        if (now() - state.startedAt >= state.maxDurationSec * 1000) { await finish(state, { abortReason: 'max-duration' }); break; }
        const response = await fetchWithTimeout(state, state.url, 'application/vnd.apple.mpegurl, application/x-mpegurl, */*');
        const playlistText = await response.text();
        const playlist = parseMediaPlaylist(playlistText, state.url);
        if (playlist.encrypted) throw Object.assign(new Error('Encrypted HLS is not supported by the recorder.'), { code: 'ERR_REC_ENCRYPTED' });
        if (playlist.fmp4) throw Object.assign(new Error('fMP4 HLS playlists are not supported by the recorder.'), { code: 'ERR_REC_FMP4' });
        let downloaded = 0;
        for (const segment of playlist.segments) {
          if (state.finished) break;
          if (seen.has(segment.url)) continue;
          seen.add(segment.url);
          const segmentResponse = await fetchWithTimeout(state, segment.url, 'video/*, application/octet-stream, */*');
          const body = segmentResponse.body;
          if (!body || typeof body.getReader !== 'function') throw new Error('A segment had no readable body.');
          const reader = body.getReader();
          for (;;) {
            const { done, value } = await readOrAbort(state, reader);
            if (done) break;
            if (value && value.length) {
              const buffer = Buffer.from(value);
              await state.write(buffer);
              state.bytes += buffer.length;
              const tooLarge = guardSize(state);
              if (tooLarge) { await finish(state, { abortReason: 'too-large', error: tooLarge }); break; }
            }
          }
          downloaded += 1;
          if (now() - state.startedAt >= state.maxDurationSec * 1000) { await finish(state, { abortReason: 'max-duration' }); break; }
        }
        const tooLarge = guardSize(state);
        if (tooLarge) { await finish(state, { abortReason: 'too-large', error: tooLarge }); break; }
        if (state.finished) break;
        if (playlist.ended) { await finish(state, { abortReason: 'completed' }); break; }
        // Poll at the playlist pace; a quiet window never spins hot.
        await delay(Math.max(1, playlist.targetDuration) * 1000 * (downloaded > 0 ? 0.25 : 1));
      }
      if (!state.finished) await finish(state, { abortReason: 'completed' });
    } catch (error) {
      if (!state.finished) await finish(state, { error });
    }
  }

  async function start(payload = {}) {
    if (active && !active.finished) {
      return { ok: false, kind: 'busy', file: active.file };
    }
    // A finished recording stays as `active` for its summary; a new start replaces it.
    const validation = validateRemoteUrl(payload.url);
    if (!validation.ok) return { ok: false, kind: 'invalid-request' };
    const kind = recordingKindOf(validation.url);
    if (!kind) return { ok: false, kind: 'invalid-request' };
    const directory = String(payload.directory || '').trim();
    if (!directory) return { ok: false, kind: 'invalid-request' };
    const stem = String(payload.fileNameStem || 'recording').replace(/[\\/:*?"<>|\x00-\x1f]/g, ' ').replace(/\s+/g, ' ').trim().slice(0, 60) || 'recording';
    let file = '';
    // A byte-copied direct stream keeps its own container extension; a
    // concatenated HLS recording is always MPEG-TS.
    let extension = '.ts';
    if (kind === 'direct') {
      const match = /\.(mp4|mkv|ts|avi|flv|webm|mov)(?:[?#]|$)/i.exec(validation.url);
      if (match) extension = '.' + match[1].toLowerCase();
    }
    try {
      ensureDirectory(directory);
      file = path.join(directory, `${stem}-${timestampForFile(now())}${extension}`);
    } catch (error) {
      return { ok: false, kind: 'directory', error: String(error && error.message || error) };
    }
    const headers = {
      userAgent: String(payload.headers && payload.headers.userAgent || '').slice(0, 512),
      referer: String(payload.headers && payload.headers.referer || '').slice(0, 512),
      origin: String(payload.headers && payload.headers.origin || '').slice(0, 512),
    };
    const state = {
      id: `rec-${Date.now()}-${++counter}`,
      url: validation.url,
      kind,
      headers,
      file,
      bytes: 0,
      startedAt: now(),
      endedAt: 0,
      maxDurationSec: clampDurationSec(payload.maxDurationSec),
      maxBytes: clampBytes(payload.maxBytes),
      controller: new AbortController(),
      writeStream: null,
      finished: false,
      error: null,
      abortReason: '',
      summary: null,
    };
    try {
      state.writeStream = openWriteStream(file);
    } catch (error) {
      return { ok: false, kind: 'file', error: String(error && error.message || error) };
    }
    registerWriteHelpers(state);
    active = state;
    (kind === 'hls' ? runHls(state) : runDirect(state)).catch(() => { if (!state.finished) finish(state, { error: new Error('Recorder crashed.') }); });
    return { ok: true, id: state.id, file, kind, startedAt: state.startedAt };
  }

  async function stop(reason = 'user') {
    if (!active || active.finished) return { ok: false, kind: 'inactive' };
    const state = active;
    await finish(state, { abortReason: String(reason || 'user') });
    return state.summary || summarize(state);
  }

  function status() {
    if (!active) return { active: false };
    return {
      active: !active.finished,
      id: active.id,
      file: active.file,
      kind: active.kind,
      bytes: active.bytes,
      startedAt: active.startedAt,
      durationSec: Math.max(0, Math.round(now() - active.startedAt) / 1000),
      error: active.error ? String(active.error.message || active.error) : '',
      lastSummary: active.finished ? active.summary : null,
    };
  }

  return Object.freeze({ start, stop, status, recordingKindOf, parseMediaPlaylist });
}

module.exports = { createStreamRecorder, recordingKindOf, parseMediaPlaylist, clampDurationSec, clampBytes, timestampForFile };
