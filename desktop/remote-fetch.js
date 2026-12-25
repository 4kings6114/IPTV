'use strict';

/* Main-process helper that fetches plain text (JSON, XMLTV, playlists) from
   user-supplied servers such as Xtream panels. The renderer cannot do this
   itself: those servers usually send no CORS headers. Every request is
   bounded: http(s) only, a hard timeout, a byte cap and a redirect cap. */

const MAX_REDIRECTS = 3;

function clampTimeout(value) {
  const requested = Number(value);
  if (!Number.isFinite(requested)) return 20000;
  return Math.max(2000, Math.min(120000, Math.round(requested)));
}

function clampMaxBytes(value) {
  const requested = Number(value);
  if (!Number.isFinite(requested)) return 40 * 1024 * 1024;
  return Math.max(1024, Math.min(64 * 1024 * 1024, Math.round(requested)));
}

// The renderer builds full Xtream URLs, so credentials in the query are
// expected here; what must stay out are spaces, credentials inside the URL
// authority and anything that is not http(s).
function validateRemoteUrl(input) {
  const raw = String(input || '').trim();
  if (!raw || raw.length > 2048 || /\s/.test(raw)) return { ok: false, kind: 'invalid-request' };
  let parsed;
  try { parsed = new URL(raw); } catch (_) { return { ok: false, kind: 'invalid-request' }; }
  if (!['http:', 'https:'].includes(parsed.protocol)) return { ok: false, kind: 'invalid-request' };
  if (!parsed.hostname) return { ok: false, kind: 'invalid-request' };
  if (parsed.username || parsed.password) return { ok: false, kind: 'invalid-request' };
  return { ok: true, url: parsed.toString() };
}

function isGzipBuffer(buffer) {
  return Buffer.isBuffer(buffer) && buffer.length > 2 && buffer[0] === 0x1f && buffer[1] === 0x8b;
}

async function readBodyWithCap(response, maxBytes) {
  if (!response || !response.body || typeof response.body.getReader !== 'function') {
    const text = await response.text();
    const buffer = Buffer.from(text);
    if (buffer.length > maxBytes) {
      throw Object.assign(new Error('Response exceeded the size limit.'), { code: 'ERR_REMOTE_TOO_LARGE' });
    }
    return buffer;
  }
  const reader = response.body.getReader();
  const chunks = [];
  let received = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    if (value && value.length) {
      received += value.length;
      if (received > maxBytes) {
        try { await reader.cancel(); } catch (_) { /* already done */ }
        throw Object.assign(new Error('Response exceeded the size limit.'), { code: 'ERR_REMOTE_TOO_LARGE' });
      }
      chunks.push(Buffer.from(value));
    }
  }
  return Buffer.concat(chunks);
}

function createRemoteTextFetcher({ fetchImpl = null, gunzipImpl = null } = {}) {
  const doFetch = fetchImpl || ((url, options) => fetch(url, options));
  const gunzip = gunzipImpl || ((buffer) => require('zlib').gunzipSync(buffer));

  async function fetchRemoteText(payload = {}) {
    const startedAt = Date.now();
    const firstValidation = validateRemoteUrl(payload.url);
    if (!firstValidation.ok) return { ok: false, kind: firstValidation.kind, elapsedMs: 0 };
    const timeoutMs = clampTimeout(payload.timeoutMs);
    const maxBytes = clampMaxBytes(payload.maxBytes);
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      // Follow redirects by hand so the chain stays short and still http(s).
      let currentUrl = firstValidation.url;
      let redirects = 0;
      let response;
      for (;;) {
        response = await doFetch(currentUrl, {
          method: 'GET',
          redirect: 'manual',
          signal: controller.signal,
          headers: {
            Accept: 'application/json, text/xml, text/plain, */*;q=0.8',
            'Accept-Encoding': 'gzip, identity',
          },
        });
        const status = response ? response.status : 0;
        if ([301, 302, 303, 307, 308].includes(status)) {
          redirects += 1;
          if (redirects > MAX_REDIRECTS) return { ok: false, kind: 'redirect', elapsedMs: Date.now() - startedAt };
          const location = response.headers && response.headers.get ? response.headers.get('location') : '';
          let nextUrl = '';
          try { nextUrl = location ? new URL(location, currentUrl).toString() : ''; } catch (_) { nextUrl = ''; }
          const nextValidation = validateRemoteUrl(nextUrl);
          if (!nextValidation.ok) return { ok: false, kind: 'redirect', elapsedMs: Date.now() - startedAt };
          currentUrl = nextValidation.url;
          continue;
        }
        break;
      }
      if (!response || !response.ok) {
        return { ok: false, kind: 'http', statusCode: response ? response.status : 0, elapsedMs: Date.now() - startedAt };
      }
      let buffer = await readBodyWithCap(response, maxBytes);
      const contentType = String(response.headers && response.headers.get ? response.headers.get('content-encoding') || '' : '').toLowerCase();
      const looksGzipped = contentType.includes('gzip') || /\.gz(?:[?#]|$)/i.test(currentUrl) || isGzipBuffer(buffer);
      let decompressed = false;
      if (looksGzipped && isGzipBuffer(buffer)) {
        try { buffer = gunzip(buffer); decompressed = true; } catch (_) {
          return { ok: false, kind: 'gzip', elapsedMs: Date.now() - startedAt };
        }
      }
      return {
        ok: true,
        text: buffer.toString('utf8'),
        statusCode: response.status || 200,
        bytes: buffer.length,
        decompressed,
        elapsedMs: Date.now() - startedAt,
      };
    } catch (error) {
      const name = String(error && error.name || '');
      const code = String(error && error.code || '');
      if (code === 'ERR_REMOTE_TOO_LARGE') return { ok: false, kind: 'too-large', elapsedMs: Date.now() - startedAt };
      if (name === 'AbortError') return { ok: false, kind: 'timeout', elapsedMs: Date.now() - startedAt };
      if (code === 'ENOTFOUND' || code === 'EAI_AGAIN') return { ok: false, kind: 'dns', elapsedMs: Date.now() - startedAt };
      if (code.startsWith('CERT') || code === 'UNABLE_TO_VERIFY_LEAF_SIGNATURE' || code === 'ERR_TLS_CERT_ALTNAME_INVALID') {
        return { ok: false, kind: 'tls', elapsedMs: Date.now() - startedAt };
      }
      return { ok: false, kind: 'network', elapsedMs: Date.now() - startedAt };
    } finally {
      clearTimeout(timer);
    }
  }

  return Object.freeze({ fetchRemoteText, validateRemoteUrl, MAX_REDIRECTS });
}

module.exports = { createRemoteTextFetcher, validateRemoteUrl, clampTimeout, clampMaxBytes, isGzipBuffer, MAX_REDIRECTS };
