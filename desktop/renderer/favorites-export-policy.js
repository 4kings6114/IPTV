(function (root) {
  'use strict';

  function cleanAttribute(value, limit = 240) {
    return String(value == null ? '' : value)
      .replace(/[\x00-\x1f\x7f"\\]/g, ' ')
      .replace(/\s+/g, ' ')
      .trim()
      .slice(0, limit);
  }

  function safeHttpUrl(value, limit = 4096) {
    const raw = String(value == null ? '' : value).trim();
    if (!raw || raw.length > limit || /[\x00-\x20\x7f]/.test(raw)) return '';
    try {
      const parsed = new URL(raw);
      if (!['http:', 'https:'].includes(parsed.protocol) || !parsed.hostname || parsed.username || parsed.password) return '';
      return raw;
    } catch (_) {
      return '';
    }
  }

  function buildFavoritesM3u(favorites) {
    const entries = Array.isArray(favorites)
      ? favorites
      : (favorites && typeof favorites === 'object' ? Object.values(favorites) : []);
    const lines = ['#EXTM3U'];
    let exported = 0;
    for (const channel of entries.slice(0, 5000)) {
      if (!channel || typeof channel !== 'object') continue;
      const sources = Array.isArray(channel.sources) ? channel.sources : [];
      const primaryUrl = sources.map(source => safeHttpUrl(source && (source.url || source))).find(Boolean);
      if (!primaryUrl) continue;
      const name = cleanAttribute(channel.name || channel.tvgName || 'Channel');
      const tvgId = cleanAttribute(channel.tvgId || channel.originalTvgId, 180);
      const tvgName = cleanAttribute(channel.tvgName || channel.name, 240);
      const logo = safeHttpUrl(channel.logoUrl, 2048);
      const group = cleanAttribute(channel.group || 'Favorites', 120);
      const number = Number(channel.number);
      const attrs = [
        `tvg-id="${tvgId}"`,
        `tvg-name="${tvgName}"`,
        `group-title="${group}"`,
      ];
      if (logo) attrs.push(`tvg-logo="${logo}"`);
      if (Number.isFinite(number) && number > 0) attrs.push(`tvg-chno="${Math.floor(number)}"`);
      lines.push(`#EXTINF:-1 ${attrs.join(' ')},${name}`);
      lines.push(primaryUrl);
      exported += 1;
    }
    return { text: exported ? `${lines.join('\n')}\n` : '', count: exported };
  }

  const api = Object.freeze({ cleanAttribute, safeHttpUrl, buildFavoritesM3u });
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  root.FavoritesExportPolicy = api;
})(typeof window !== 'undefined' ? window : globalThis);
