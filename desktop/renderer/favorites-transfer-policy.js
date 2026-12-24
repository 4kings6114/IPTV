(function (root) {
  'use strict';

  // Small cross-platform favorites file shared with 4Kings TV (Android).
  // Only channel keys travel; names, URLs and headers stay device-local.
  const FORMAT = '4kings-tv-favorites';
  const SCHEMA = 1;
  const MAX_KEYS = 5000;
  const MAX_KEY_LENGTH = 256;

  function cleanKey(value) {
    const key = String(value == null ? '' : value).trim();
    if (!key || key.length > MAX_KEY_LENGTH || /[\x00-\x1f\x7f]/.test(key)) return '';
    return key;
  }

  function buildTransferJson(favorites, exportedAt) {
    const entries = Array.isArray(favorites)
      ? favorites
      : (favorites && typeof favorites === 'object' ? Object.values(favorites) : []);
    const sorted = entries
      .filter(channel => channel && typeof channel === 'object')
      .sort((a, b) => (Number(b.savedAt) || 0) - (Number(a.savedAt) || 0));
    const keys = [];
    const seen = new Set();
    for (const channel of sorted) {
      const key = cleanKey(channel.key);
      if (!key || seen.has(key)) continue;
      seen.add(key);
      keys.push(key);
      if (keys.length >= MAX_KEYS) break;
    }
    const payload = {
      format: FORMAT,
      schema: SCHEMA,
      app: '4Kings TV',
      platform: 'windows',
      exported_at: String(exportedAt || new Date().toISOString()),
      favorites: keys,
    };
    return { text: JSON.stringify(payload, null, 2) + '\n', count: keys.length };
  }

  function parseTransferJson(raw) {
    let payload;
    try {
      payload = JSON.parse(String(raw == null ? '' : raw));
    } catch (_) {
      throw new Error('Invalid shared favorites JSON');
    }
    if (!payload || typeof payload !== 'object' || Array.isArray(payload) || payload.format !== FORMAT) {
      throw new Error('This file is not a shared 4Kings TV favorites file');
    }
    const schema = payload.schema === undefined ? 1 : Number(payload.schema);
    if (schema !== SCHEMA) throw new Error('Unsupported shared favorites version');
    if (!Array.isArray(payload.favorites)) throw new Error('Invalid shared favorites JSON');
    const keys = [];
    const seen = new Set();
    for (const item of payload.favorites.slice(0, MAX_KEYS * 2)) {
      const key = cleanKey(typeof item === 'string' ? item : (item && typeof item === 'object' ? item.key : ''));
      if (!key || seen.has(key)) continue;
      seen.add(key);
      keys.push(key);
      if (keys.length >= MAX_KEYS) break;
    }
    return { keys, count: keys.length };
  }

  const api = Object.freeze({ FORMAT, SCHEMA, MAX_KEYS, cleanKey, buildTransferJson, parseTransferJson });
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  root.FavoritesTransferPolicy = api;
})(typeof window !== 'undefined' ? window : globalThis);
