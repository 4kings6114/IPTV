/* Pure global-search ranking shared by the renderer and tests.
   The caller supplies the matcher helpers so this module stays dependency-free. */
(function exposeGlobalSearchPolicy(root) {
  'use strict';

  const MIN_QUERY_LENGTH = 2;
  const MAX_PER_SECTION = 14;

  // items: [{name, group, ...payload}] — already filtered by the caller's scope.
  // Scoring: exact name 0, name starts with query 1, haystack contains 2, fuzzy 3.
  function searchItems(items, query, options = {}) {
    const raw = String(query == null ? '' : query).trim();
    if (raw.length < (options.minQuery != null ? options.minQuery : MIN_QUERY_LENGTH)) return [];
    const normalize = options.normalize || (value => String(value || '').toLowerCase());
    const fuzzy = typeof options.fuzzy === 'function' ? options.fuzzy : null;
    const limit = options.limit != null ? options.limit : MAX_PER_SECTION;
    const needle = normalize(raw);
    if (!needle) return [];
    const scored = [];
    for (const item of items || []) {
      if (!item) continue;
      const name = normalize(item.name || '');
      const haystack = normalize(`${item.name || ''} ${item.group || ''}`);
      if (!name && !haystack) continue;
      let score = -1;
      if (name === needle) score = 0;
      else if (name.startsWith(needle)) score = 1;
      else if (haystack.includes(needle)) score = 2;
      else if (fuzzy && fuzzy(raw, `${item.name || ''} ${item.group || ''}`)) score = 3;
      if (score >= 0) scored.push({ item, score });
    }
    scored.sort((a, b) => a.score - b.score); // Array#sort is stable, input order breaks ties
    return scored.slice(0, limit).map(entry => entry.item);
  }

  // One result per key; the first occurrence (best score) wins because callers
  // pass sections in priority order.
  function dedupeByKey(items, getKey) {
    const seen = new Set();
    const result = [];
    for (const item of items || []) {
      const key = String(getKey ? getKey(item) : (item && item.key) || '');
      if (!key || seen.has(key)) continue;
      seen.add(key);
      result.push(item);
    }
    return result;
  }

  const api = Object.freeze({ MIN_QUERY_LENGTH, MAX_PER_SECTION, searchItems, dedupeByKey });
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  root.GlobalSearchPolicy = api;
})(typeof window !== 'undefined' ? window : globalThis);
