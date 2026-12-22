/* Versioned host-side guardrails for built-in import/EPG adapters. This does not load user code. */
(function exposeImportAdapterApi(root) {
  'use strict';

  const API_VERSION = 1;
  const ADAPTERS = Object.freeze({
    m3u: Object.freeze({ kind: 'playlist-import', maxBytes: 100 * 1024 * 1024, maxRecords: 100000 }),
    xmltv: Object.freeze({ kind: 'epg-import', maxBytes: 100 * 1024 * 1024, maxRecords: 500000 }),
  });

  function getAdapter(id) {
    const key = String(id || '').toLowerCase();
    return Object.prototype.hasOwnProperty.call(ADAPTERS, key)
      ? Object.freeze({ id: key, apiVersion: API_VERSION, ...ADAPTERS[key] })
      : null;
  }

  function utf8ByteLength(value) {
    if (typeof TextEncoder !== 'undefined') return new TextEncoder().encode(value).byteLength;
    if (typeof Buffer !== 'undefined') return Buffer.byteLength(value, 'utf8');
    return unescape(encodeURIComponent(value)).length;
  }

  function assertTextInput(id, value) {
    const adapter = getAdapter(id);
    if (!adapter) throw new TypeError('Unsupported import adapter.');
    if (typeof value !== 'string') throw new TypeError('Adapter input must be text.');
    const bytes = utf8ByteLength(value);
    if (bytes > adapter.maxBytes) throw new RangeError(`Input exceeds ${adapter.maxBytes} bytes for ${adapter.id}.`);
    return { adapter, bytes };
  }

  function assertRecordCount(id, count) {
    const adapter = getAdapter(id);
    if (!adapter) throw new TypeError('Unsupported import adapter.');
    const records = Number(count);
    if (!Number.isSafeInteger(records) || records < 0 || records > adapter.maxRecords) {
      throw new RangeError(`Record count exceeds the supported limit for ${adapter.id}.`);
    }
    return records;
  }

  // Manifests are configuration only. They can select a built-in parser but never provide code.
  function validateManifest(input) {
    if (!input || typeof input !== 'object' || Array.isArray(input)) throw new TypeError('Adapter manifest must be an object.');
    const allowedKeys = new Set(['apiVersion', 'id', 'name', 'kind', 'parser', 'extensions']);
    if (Object.keys(input).some(key => !allowedKeys.has(key))) throw new TypeError('Adapter manifest contains unsupported fields.');
    if (input.apiVersion !== API_VERSION) throw new TypeError('Unsupported adapter API version.');
    const id = String(input.id || '').trim().toLowerCase();
    if (!/^[a-z0-9][a-z0-9.-]{1,63}$/.test(id)) throw new TypeError('Invalid adapter manifest ID.');
    const name = String(input.name || '').trim();
    if (!name || name.length > 80) throw new TypeError('Invalid adapter display name.');
    const parser = String(input.parser || '').toLowerCase();
    const adapter = getAdapter(parser);
    if (!adapter || input.kind !== adapter.kind) throw new TypeError('Manifest must select a compatible built-in parser.');
    if (!Array.isArray(input.extensions) || input.extensions.length < 1 || input.extensions.length > 5) {
      throw new TypeError('Manifest must declare between one and five file extensions.');
    }
    const extensions = [...new Set(input.extensions.map(value => String(value || '').trim().toLowerCase()))];
    if (extensions.some(value => !/^[a-z0-9]{1,8}$/.test(value))) throw new TypeError('Invalid file extension.');
    return Object.freeze({ apiVersion: API_VERSION, id, name, kind: adapter.kind, parser, extensions: Object.freeze(extensions) });
  }

  function normalizeManifests(input) {
    if (!Array.isArray(input) || input.length > 20) throw new TypeError('Invalid adapter manifest list.');
    const ids = new Set();
    const normalized = [];
    for (const item of input) {
      const manifest = validateManifest(item);
      if (ids.has(manifest.id)) throw new TypeError('Duplicate adapter manifest ID.');
      ids.add(manifest.id);
      normalized.push(manifest);
    }
    return normalized;
  }

  function createManifestRegistry() {
    const manifests = new Map();
    return Object.freeze({
      register(input) {
        const manifest = validateManifest(input);
        if (manifests.has(manifest.id)) throw new TypeError('Duplicate adapter manifest ID.');
        manifests.set(manifest.id, manifest);
        return manifest;
      },
      get(id) { return manifests.get(String(id || '').toLowerCase()) || null; },
      list() { return [...manifests.values()]; },
    });
  }

  const api = Object.freeze({ API_VERSION, getAdapter, assertTextInput, assertRecordCount, validateManifest, normalizeManifests, createManifestRegistry });
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  if (root) root.ImportAdapterAPI = api;
})(typeof globalThis !== 'undefined' ? globalThis : this);
