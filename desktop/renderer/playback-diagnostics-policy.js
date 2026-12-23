(function (root) {
  'use strict';

  const PROFILE_ORDER = Object.freeze(['low', 'medium', 'high']);

  function finiteNow(value) {
    const now = Number(value);
    return Number.isFinite(now) && now >= 0 ? now : Date.now();
  }

  function parseBufferSeconds(value) {
    if (typeof value === 'number') return Number.isFinite(value) && value >= 0 ? value : null;
    const match = String(value == null ? '' : value).trim().match(/^(\d+(?:\.\d+)?)\s*s?$/i);
    if (!match) return null;
    const seconds = Number(match[1]);
    return Number.isFinite(seconds) && seconds >= 0 ? seconds : null;
  }

  function recommendBufferResponse({ engine, profile, bufferAhead, constrained = false, lowBufferThresholdSeconds = 2.5 } = {}) {
    if (engine !== 'hls.js') return Object.freeze({ code: 'bufferAdviceNonHls', nextProfile: null });
    const seconds = parseBufferSeconds(bufferAhead);
    if (seconds == null) return Object.freeze({ code: 'bufferAdviceUnknown', nextProfile: null });
    if (seconds > Math.max(0, Number(lowBufferThresholdSeconds) || 0)) {
      return Object.freeze({ code: 'bufferAdviceAvailable', nextProfile: null });
    }
    if (constrained) return Object.freeze({ code: 'bufferAdviceConstrained', nextProfile: null });
    const current = PROFILE_ORDER.includes(profile) ? profile : 'medium';
    const index = PROFILE_ORDER.indexOf(current);
    const nextProfile = PROFILE_ORDER[index + 1] || null;
    return Object.freeze({ code: nextProfile ? 'bufferAdviceTryLarger' : 'bufferAdviceAtMaximum', nextProfile });
  }

  function createSession(channelKey, now = Date.now()) {
    return {
      channelKey: typeof channelKey === 'string' ? channelKey : '',
      startedAtMs: finiteNow(now),
      hasPlayed: false,
      ended: false,
      activeEngine: '',
      playingSinceMs: null,
      engineSinceMs: null,
      playingMs: 0,
      stallCount: 0,
      stallSinceMs: null,
      stallMs: 0,
      engineTimesMs: Object.create(null),
    };
  }

  function addElapsed(session, field, since, now) {
    if (Number.isFinite(Number(since))) session[field] += Math.max(0, now - Number(since));
  }

  function closePlayingInterval(session, now) {
    if (session.playingSinceMs == null) return;
    addElapsed(session, 'playingMs', session.playingSinceMs, now);
    if (session.activeEngine && session.engineSinceMs != null) {
      session.engineTimesMs[session.activeEngine] = (session.engineTimesMs[session.activeEngine] || 0) + Math.max(0, now - session.engineSinceMs);
    }
    session.playingSinceMs = null;
    session.engineSinceMs = null;
  }

  function closeStallInterval(session, now) {
    if (session.stallSinceMs == null) return;
    addElapsed(session, 'stallMs', session.stallSinceMs, now);
    session.stallSinceMs = null;
  }

  function setEngine(session, engine, now = Date.now()) {
    if (!session) return null;
    const timestamp = finiteNow(now);
    const nextEngine = typeof engine === 'string' ? engine : '';
    if (session.activeEngine === nextEngine) return session;
    closePlayingInterval(session, timestamp);
    session.activeEngine = nextEngine;
    return session;
  }

  function markPlaying(session, now = Date.now()) {
    if (!session) return null;
    const timestamp = finiteNow(now);
    closeStallInterval(session, timestamp);
    if (session.playingSinceMs == null) {
      session.hasPlayed = true;
      session.ended = false;
      session.playingSinceMs = timestamp;
      session.engineSinceMs = session.activeEngine ? timestamp : null;
    }
    return session;
  }

  function markWaiting(session, now = Date.now()) {
    if (!session || session.playingSinceMs == null || session.stallSinceMs != null) return false;
    const timestamp = finiteNow(now);
    closePlayingInterval(session, timestamp);
    session.stallCount += 1;
    session.stallSinceMs = timestamp;
    return true;
  }

  function markPaused(session, now = Date.now()) {
    if (!session) return null;
    const timestamp = finiteNow(now);
    closePlayingInterval(session, timestamp);
    closeStallInterval(session, timestamp);
    return session;
  }

  function markEnded(session, now = Date.now()) {
    if (!session) return null;
    markPaused(session, now);
    session.ended = true;
    return session;
  }

  function snapshot(session, now = Date.now()) {
    if (!session) return null;
    const timestamp = finiteNow(now);
    const playingMs = session.playingMs + (session.playingSinceMs == null ? 0 : Math.max(0, timestamp - session.playingSinceMs));
    const stallMs = session.stallMs + (session.stallSinceMs == null ? 0 : Math.max(0, timestamp - session.stallSinceMs));
    const engineTimesMs = { ...session.engineTimesMs };
    if (session.activeEngine && session.engineSinceMs != null && session.playingSinceMs != null) {
      engineTimesMs[session.activeEngine] = (engineTimesMs[session.activeEngine] || 0) + Math.max(0, timestamp - session.engineSinceMs);
    }
    return Object.freeze({
      channelKey: session.channelKey,
      startedAtMs: session.startedAtMs,
      hasPlayed: session.hasPlayed,
      ended: session.ended,
      playing: session.playingSinceMs != null,
      stalled: session.stallSinceMs != null,
      activeEngine: session.activeEngine,
      playingMs,
      stallCount: session.stallCount,
      stallMs,
      engineTimesMs: Object.freeze(engineTimesMs),
    });
  }

  const api = Object.freeze({
    parseBufferSeconds,
    recommendBufferResponse,
    createSession,
    setEngine,
    markPlaying,
    markWaiting,
    markPaused,
    markEnded,
    snapshot,
  });
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  root.PlaybackDiagnosticsPolicy = api;
})(typeof window !== 'undefined' ? window : globalThis);
