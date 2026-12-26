/* Pure recording decisions shared by the renderer and tests.
   The recorder itself lives in desktop/stream-recorder.js (main process). */
(function exposeRecordingPolicy(root) {
  'use strict';

  const MAX_DURATION_SEC = 4 * 3600;   // one recording never runs longer than 4 hours
  const MAX_BYTES = 8 * 1024 * 1024 * 1024; // 8 GiB safety cap
  const MIN_SCHEDULED_RECORD_SEC = 30; // never auto-start for a window shorter than this
  const STATUS_POLL_MS = 5000;

  // 'hls' needs the playlist/segment recorder, 'direct' is a byte-stream copy,
  // '' means the URL cannot be recorded at all.
  function recordingUrlKind(url) {
    const raw = String(url || '').trim();
    if (!/^https?:\/\//i.test(raw)) return '';
    if (/\s/.test(raw)) return '';
    const lower = raw.toLowerCase();
    if (lower.includes('.m3u8') || lower.includes('.m3u') || lower.includes('format=m3u8') || lower.includes('output=m3u8')) return 'hls';
    return 'direct';
  }

  // Pick the mirror that records most reliably: a direct byte copy first
  // (Xtream TS mirror), an HLS playlist second, nothing for unsupported URLs.
  function pickRecordingSource(channel) {
    const sources = (channel && Array.isArray(channel.sources)) ? channel.sources : [];
    let best = null;
    sources.forEach((source, index) => {
      if (!source || !source.url) return;
      const kind = recordingUrlKind(source.url);
      if (!kind) return;
      const score = kind === 'direct' ? 0 : 1;
      if (!best || score < best.score) best = { index, url: source.url, kind, score, source };
    });
    return best ? { index: best.index, url: best.url, kind: best.kind, source: best.source } : null;
  }

  // A file name the OS accepts: no separators, control chars, reserved
  // characters or trailing dots/spaces.
  function sanitizeRecordingName(name, maxLength = 60) {
    const cleaned = String(name == null ? '' : name)
      .replace(/[\x00-\x1f\x7f]/g, ' ')
      .replace(/[\\/:*?"<>|]/g, ' ')
      .replace(/\s+/g, ' ')
      .trim()
      .replace(/[.\s]+$/, '');
    return (cleaned || 'recording').slice(0, maxLength);
  }

  function isRecordableReminder(reminder) {
    return !!(reminder && reminder.record === true && Number(reminder.startMs) > 0 && Number(reminder.stopMs) > Number(reminder.startMs));
  }

  // Scheduled start: inside the programme window with enough left to be worth it.
  function shouldAutoStartRecording(reminder, now) {
    if (!isRecordableReminder(reminder)) return false;
    const startMs = Number(reminder.startMs);
    const stopMs = Number(reminder.stopMs);
    const at = Number(now);
    return at >= startMs && at <= Math.max(startMs, stopMs - MIN_SCHEDULED_RECORD_SEC * 1000);
  }

  function scheduledRecordingRemainingSec(reminder, now) {
    if (!isRecordableReminder(reminder) || !Number.isFinite(Number(now))) return 0;
    return Math.max(0, Math.ceil((Number(reminder.stopMs) - Number(now)) / 1000));
  }

  // Duration requested for a scheduled recording: the rest of the programme
  // plus a short grace period. The renderer caps the actual request separately
  // so a four-hour programme is not rejected just because of that grace period.
  function scheduledRecordingDurationSec(reminder, now) {
    const remainingSec = scheduledRecordingRemainingSec(reminder, now);
    return remainingSec > 0 ? Math.max(MIN_SCHEDULED_RECORD_SEC, remainingSec + 30) : 0;
  }

  function canRecordWholeReminder(reminder) {
    if (!isRecordableReminder(reminder)) return false;
    const programmeSec = Math.ceil((Number(reminder.stopMs) - Number(reminder.startMs)) / 1000);
    return programmeSec <= MAX_DURATION_SEC;
  }

  // Scheduled stop: a grace period after the programme end.
  function shouldAutoStopRecording(reminder, now) {
    if (!isRecordableReminder(reminder)) return false;
    return Number(now) >= Number(reminder.stopMs) + 5000;
  }

  function formatRecordingDuration(seconds) {
    const total = Math.max(0, Math.round(Number(seconds) || 0));
    const h = Math.floor(total / 3600);
    const m = Math.floor((total % 3600) / 60);
    const s = total % 60;
    const two = value => String(value).padStart(2, '0');
    return h > 0 ? `${h}:${two(m)}:${two(s)}` : `${two(m)}:${two(s)}`;
  }

  const api = Object.freeze({
    MAX_DURATION_SEC, MAX_BYTES, MIN_SCHEDULED_RECORD_SEC, STATUS_POLL_MS,
    recordingUrlKind, pickRecordingSource, sanitizeRecordingName,
    isRecordableReminder, shouldAutoStartRecording, shouldAutoStopRecording,
    scheduledRecordingRemainingSec, scheduledRecordingDurationSec, canRecordWholeReminder, formatRecordingDuration,
  });
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  root.RecordingPolicy = api;
})(typeof window !== 'undefined' ? window : globalThis);
