(function (root) {
  'use strict';

  const DEFAULTS = Object.freeze({
    playPause: 'Space', mute: 'm', fullscreen: 'f', next: 'n', previous: 'p',
    retry: 'r', stop: 's', favorite: 'l', miniPlayer: 'i', alwaysOnTop: 't', openVlc: 'v',
  });
  const ACTIONS = Object.freeze(Object.keys(DEFAULTS));
  const LETTERS = 'abcdefghijklmnopqrstuvwxyz';

  function normalizeShortcutKey(value) {
    const raw = String(value == null ? '' : value);
    if (raw === ' ') return 'Space';
    if (/^Key[a-z]$/i.test(raw)) return raw.slice(3).toLowerCase();
    const key = raw.trim();
    if (/^[a-z]$/i.test(key)) return key.toLowerCase();
    if (/^space$/i.test(key)) return 'Space';
    return '';
  }

  function normalizeBindings(value) {
    const source = value && typeof value === 'object' && !Array.isArray(value) ? value : {};
    const result = {};
    const used = new Set();
    for (const action of ACTIONS) {
      let key = normalizeShortcutKey(source[action]);
      if (!key || used.has(key)) key = normalizeShortcutKey(DEFAULTS[action]);
      if (used.has(key)) key = LETTERS.split('').find(candidate => !used.has(candidate)) || DEFAULTS[action];
      result[action] = key;
      used.add(key);
    }
    return result;
  }

  function eventKey(value) {
    const raw = String(value == null ? '' : value);
    return normalizeShortcutKey(raw === ' ' ? 'Space' : raw);
  }

  function actionForKey(bindings, value) {
    const key = eventKey(value);
    if (!key) return '';
    const normalized = normalizeBindings(bindings);
    return ACTIONS.find(action => normalized[action] === key) || '';
  }

  function rebind(bindings, action, value) {
    if (!ACTIONS.includes(action)) return { ok: false, reason: 'unknown-action', bindings: normalizeBindings(bindings) };
    const key = normalizeShortcutKey(value);
    if (!key) return { ok: false, reason: 'unsupported-key', bindings: normalizeBindings(bindings) };
    const next = normalizeBindings(bindings);
    const existingAction = ACTIONS.find(candidate => candidate !== action && next[candidate] === key);
    if (existingAction) next[existingAction] = next[action];
    next[action] = key;
    return { ok: true, bindings: next, swappedAction: existingAction || '' };
  }

  function formatShortcutKey(value) {
    const key = normalizeShortcutKey(value);
    if (key === 'Space') return 'Space';
    return key ? key.toUpperCase() : '';
  }

  const api = Object.freeze({ DEFAULTS, ACTIONS, normalizeShortcutKey, normalizeBindings, actionForKey, rebind, formatShortcutKey });
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  root.KeyboardShortcutPolicy = api;
})(typeof window !== 'undefined' ? window : globalThis);
