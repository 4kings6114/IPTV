/*
 * XMLTV parser that runs in a Web Worker. A TV guide is often tens of megabytes; parsing it on the
 * page's own thread froze the whole window for seconds. DOMParser does not exist in workers,
 * so this scans the few elements the guide needs.
 */
(function exposeEpgParser(root) {
  'use strict';

  // Self-contained: its source text is also the body of the worker.
  function createParser() {
    const ENTITIES = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'" };

    function decode(value) {
      const text = String(value || '');
      if (!text.includes('&')) return text;
      return text.replace(/&(?:#(\d+)|#x([0-9a-f]+)|(\w+));/gi, (match, decimal, hex, name) => {
        if (name) return Object.prototype.hasOwnProperty.call(ENTITIES, name) ? ENTITIES[name] : match;
        const code = decimal ? parseInt(decimal, 10) : parseInt(hex, 16);
        return code <= 0x10ffff ? String.fromCodePoint(code) : match;
      });
    }

    function textOf(value) {
      return String(value || '').split(/(<!\[CDATA\[[\s\S]*?\]\]>)/)
        .map(part => (part.startsWith('<![CDATA[') ? part.slice(9, -3) : decode(part)))
        .join('').trim();
    }

    function attribute(attributes, name) {
      const match = new RegExp(`(?:^|\\s)${name}\\s*=\\s*(?:"([^"]*)"|'([^']*)')`).exec(attributes);
      return match ? decode(match[1] === undefined ? match[2] : match[1]) : '';
    }

    function firstText(body, name) {
      const match = new RegExp(`<${name}(?:\\s[^>]*)?>([\\s\\S]*?)</${name}\\s*>`).exec(body);
      return match ? textOf(match[1]) : '';
    }

    function normalizeKey(value) {
      return String(value || '').toLowerCase().replace(/[^a-z0-9\u0600-\u06ff]+/g, '').trim();
    }

    function simplifyId(value) {
      // Drop an XMLTV quality suffix (@SD) and a trailing country code (.ir).
      return String(value || '').trim().replace(/@[A-Za-z0-9]+$/, '').replace(/\.[a-z]{2,3}$/i, '');
    }

    function parseDate(value) {
      const match = String(value || '').trim().match(/^(\d{4})(\d{2})(\d{2})(\d{2})(\d{2})(\d{2})?\s*([+-]\d{4})?/);
      if (!match) return NaN;
      const zone = match[7] ? `${match[7].slice(0, 3)}:${match[7].slice(3)}` : 'Z';
      return Date.parse(`${match[1]}-${match[2]}-${match[3]}T${match[4]}:${match[5]}:${match[6] || '00'}${zone}`);
    }

    // Returns one entry per channel: { keys, items }, with items sorted by start time.
    function parse(xml, maxRecords) {
      const text = String(xml || '');
      // A cut-off download has no closing tag and must not replace a complete guide.
      if (!/<tv[\s>]/i.test(text) || !/<\/tv\s*>/i.test(text.slice(-4096))) throw new Error('Invalid XMLTV document');
      const element = /<!--[\s\S]*?-->|<(channel|programme)\b((?:"[^"]*"|'[^']*'|[^>"'])*?)(?:\/>|>([\s\S]*?)<\/\1\s*>)/g;
      const names = new Map();
      const programmes = new Map();
      let count = 0;
      for (let match = element.exec(text); match; match = element.exec(text)) {
        if (!match[1]) continue;
        const body = match[3] || '';
        if (match[1] === 'channel') {
          const id = attribute(match[2], 'id');
          if (!id) continue;
          const found = [...body.matchAll(/<display-name(?:\s[^>]*)?>([\s\S]*?)<\/display-name\s*>/g)].map(item => textOf(item[1])).filter(Boolean);
          if (found.length) names.set(id, found);
          continue;
        }
        if (++count > maxRecords) throw new RangeError(`Input exceeds ${maxRecords} records for xmltv.`);
        const channel = attribute(match[2], 'channel');
        const start = parseDate(attribute(match[2], 'start'));
        const stop = parseDate(attribute(match[2], 'stop'));
        const title = firstText(body, 'title');
        if (!channel || !title || Number.isNaN(start)) continue;
        if (!programmes.has(channel)) programmes.set(channel, []);
        programmes.get(channel).push({ s: start, e: stop, t: title, d: firstText(body, 'desc') });
      }
      const channels = [];
      for (const [id, items] of programmes) {
        items.sort((a, b) => a.s - b.s);
        // XMLTV allows a programme without a stop time: it lasts until the next one starts.
        items.forEach((item, index) => {
          if (!Number.isNaN(item.e)) return;
          const next = items.slice(index + 1).find(other => other.s > item.s);
          item.e = Math.min(next ? next.s : item.s + 3600000, item.s + 6 * 3600000);
        });
        const keys = [...new Set([id, simplifyId(id), ...(names.get(id) || [])].map(normalizeKey).filter(Boolean))];
        if (keys.length) channels.push({ keys, items });
      }
      return { channels, count };
    }

    return { parse, parseDate, normalizeKey, simplifyId };
  }

  function addChannels(map, channels) {
    for (const { keys, items } of channels) {
      for (const key of keys) {
        map[key] = map[key] ? map[key].concat(items).sort((a, b) => a.s - b.s) : items;
      }
    }
  }

  function workerMain() {
    self.onmessage = event => {
      try {
        const { channels, count } = createParser().parse(event.data.xml, event.data.maxRecords);
        // Small batches keep each message cheap for the page to receive.
        let batch = [];
        let size = 0;
        for (const channel of channels) {
          batch.push(channel);
          size += channel.items.length;
          if (size >= 3000) { self.postMessage({ channels: batch }); batch = []; size = 0; }
        }
        self.postMessage({ channels: batch, count, done: true });
      } catch (error) {
        self.postMessage({ error: String(error && error.message || error) });
      }
    };
  }

  function parseInWorker(xml, maxRecords) {
    return new Promise((resolve, reject) => {
      const source = `${createParser}\n(${workerMain})();`;
      const url = URL.createObjectURL(new Blob([source], { type: 'text/javascript' }));
      const worker = new Worker(url);
      const map = Object.create(null);
      // A guide built to be slow to scan must not keep the worker busy for good.
      const timer = setTimeout(() => finish(reject, new Error('EPG parsing timed out')), 60000);
      const finish = (settle, value) => { clearTimeout(timer); worker.terminate(); URL.revokeObjectURL(url); settle(value); };
      worker.onerror = event => finish(reject, new Error(event.message || 'EPG worker failed'));
      worker.onmessage = ({ data }) => {
        if (data.error) { finish(reject, new Error(data.error)); return; }
        addChannels(map, data.channels);
        if (data.done) finish(resolve, { map, count: data.count });
      };
      worker.postMessage({ xml, maxRecords });
    });
  }

  const api = Object.freeze({ ...createParser(), addChannels, parseInWorker });
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  if (root) root.EpgParser = api;
})(typeof globalThis !== 'undefined' ? globalThis : this);
