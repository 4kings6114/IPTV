'use strict';

const https = require('https');

const MAX_REDIRECTS = 3;
const ALLOWED_SOURCES = new Set(['pages', 'raw']);

function validateRepositoryRequest(payload = {}) {
  if (!payload || typeof payload !== 'object' || !ALLOWED_SOURCES.has(payload.source)) {
    return { ok: false, kind: 'invalid-request' };
  }
  const relativePath = String(payload.path || '');
  if (!relativePath || relativePath.length > 240 || relativePath.startsWith('/') || relativePath.includes('\\') ||
      relativePath.split('/').some((part) => !part || part === '.' || part === '..' || !/^[A-Za-z0-9._-]+$/.test(part)) ||
      !(relativePath === 'publication.json' || relativePath === 'build_summary.json' || /\.m3u$/i.test(relativePath))) {
    return { ok: false, kind: 'invalid-request' };
  }
  let cacheBust = '';
  if (payload.cacheBust !== undefined && payload.cacheBust !== null && payload.cacheBust !== '') {
    cacheBust = String(payload.cacheBust);
    if (!/^\d{1,16}$/.test(cacheBust)) return { ok: false, kind: 'invalid-request' };
  }
  const requestedTimeout = Number(payload.timeoutMs);
  const timeoutMs = Number.isFinite(requestedTimeout) ? Math.max(1000, Math.min(30000, requestedTimeout)) : 12000;
  const maxBytes = /\.m3u$/i.test(relativePath) ? 20 * 1024 * 1024
    : /publication\.json$/i.test(relativePath) ? 512 * 1024
      : /build_summary\.json$/i.test(relativePath) ? 2 * 1024 * 1024
        : 20 * 1024 * 1024;
  return { ok: true, source: payload.source, path: relativePath, cacheBust, timeoutMs, maxBytes };
}

function makeUrl(source, relativePath, cacheBust = '') {
  const prefix = source === 'pages'
    ? 'https://4kings6114.github.io/IPTV/'
    : 'https://raw.githubusercontent.com/4kings6114/IPTV/main/';
  const url = new URL(relativePath.split('/').map(encodeURIComponent).join('/'), prefix);
  if (cacheBust) url.searchParams.set('_refresh', cacheBust);
  return url;
}

function isAllowedRedirect(value, expectedPath) {
  let url;
  try { url = new URL(value); } catch (_) { return false; }
  if (url.protocol !== 'https:' || url.username || url.password || url.hash) return false;
  let relativePath = '';
  if (url.hostname === '4kings6114.github.io' && url.pathname.startsWith('/IPTV/')) {
    relativePath = url.pathname.slice('/IPTV/'.length);
  } else if (url.hostname === 'raw.githubusercontent.com' && url.pathname.startsWith('/4kings6114/IPTV/main/')) {
    relativePath = url.pathname.slice('/4kings6114/IPTV/main/'.length);
  } else return false;
  try { relativePath = decodeURIComponent(relativePath); } catch (_) { return false; }
  if (expectedPath && relativePath !== expectedPath) return false;
  for (const [key, item] of url.searchParams) {
    if (key !== '_refresh' || !/^\d{1,16}$/.test(item)) return false;
  }
  return true;
}

function classifyNetworkError(error) {
  const code = String(error && error.code || '').toUpperCase();
  if (code === 'ETIMEDOUT' || code === 'ESOCKETTIMEDOUT') return 'timeout';
  if (code === 'ENOTFOUND' || code === 'EAI_AGAIN') return 'dns';
  if (code.startsWith('CERT') || code === 'UNABLE_TO_VERIFY_LEAF_SIGNATURE' || code === 'ERR_TLS_CERT_ALTNAME_INVALID') return 'tls';
  return 'network';
}

function createRepositoryFetcher({ request = https.get, fetchImpl = null } = {}) {
  async function readWithFetch(url, timeoutMs, maxBytes, expectedPath, redirects = 0) {
    if (!isAllowedRedirect(url, expectedPath) || redirects > MAX_REDIRECTS) {
      throw Object.assign(new Error('Rejected repository redirect.'), { code: 'ERR_REPO_REDIRECT' });
    }
    const controller = new AbortController();
    let timedOut = false;
    const timer = setTimeout(() => { timedOut = true; controller.abort(); }, timeoutMs);
    try {
      const response = await fetchImpl(url, {
        method: 'GET',
        headers: {
          Accept: 'text/plain, application/json;q=0.9, */*;q=0.1',
          'Accept-Encoding': 'identity',
          'User-Agent': '4KingsTV-Desktop',
        },
        credentials: 'omit',
        redirect: 'manual',
        signal: controller.signal,
      });
      const statusCode = Number(response.status) || 0;
      const location = response.headers && response.headers.get && response.headers.get('location');
      if ([301, 302, 303, 307, 308].includes(statusCode) && location) {
        try { if (response.body) await response.body.cancel(); } catch (_) {}
        const next = new URL(location, url).toString();
        if (!isAllowedRedirect(next, expectedPath)) throw Object.assign(new Error('Rejected repository redirect.'), { code: 'ERR_REPO_REDIRECT' });
        return readWithFetch(next, timeoutMs, maxBytes, expectedPath, redirects + 1);
      }
      if (statusCode !== 200) {
        try { if (response.body) await response.body.cancel(); } catch (_) {}
        return { statusCode, tooLarge: false, body: Buffer.alloc(0) };
      }
      const declaredLength = Number(response.headers && response.headers.get && response.headers.get('content-length') || 0);
      if (declaredLength > maxBytes) {
        try { if (response.body) await response.body.cancel(); } catch (_) {}
        return { statusCode, tooLarge: true, body: Buffer.alloc(0) };
      }
      const chunks = [];
      let totalBytes = 0;
      const reader = response.body && response.body.getReader ? response.body.getReader() : null;
      if (reader) {
        while (true) {
          const item = await reader.read();
          if (item.done) break;
          const chunk = Buffer.from(item.value.buffer, item.value.byteOffset, item.value.byteLength);
          totalBytes += chunk.length;
          if (totalBytes > maxBytes) {
            try { await reader.cancel(); } catch (_) {}
            return { statusCode, tooLarge: true, body: Buffer.alloc(0) };
          }
          chunks.push(chunk);
        }
      } else if (typeof response.text === 'function') {
        const body = Buffer.from(await response.text(), 'utf8');
        if (body.length > maxBytes) return { statusCode, tooLarge: true, body: Buffer.alloc(0) };
        chunks.push(body);
      }
      return { statusCode, tooLarge: false, body: Buffer.concat(chunks) };
    } catch (error) {
      if (timedOut) error.code = 'ETIMEDOUT';
      throw error;
    } finally {
      clearTimeout(timer);
    }
  }

  function getResponse(url, timeoutMs, expectedPath, redirects = 0) {
    return new Promise((resolve, reject) => {
      if (!isAllowedRedirect(url, expectedPath) || redirects > MAX_REDIRECTS) {
        reject(Object.assign(new Error('Rejected repository redirect.'), { code: 'ERR_REPO_REDIRECT' }));
        return;
      }
      let requestHandle;
      try {
        requestHandle = request(url, {
          headers: {
            Accept: 'text/plain, application/json;q=0.9, */*;q=0.1',
            'Accept-Encoding': 'identity',
            'User-Agent': '4KingsTV-Desktop',
          },
        }, (response) => {
          const status = Number(response.statusCode) || 0;
          if ([301, 302, 303, 307, 308].includes(status) && response.headers && response.headers.location) {
            const next = new URL(response.headers.location, url).toString();
            response.resume();
            if (!isAllowedRedirect(next, expectedPath)) {
              reject(Object.assign(new Error('Rejected repository redirect.'), { code: 'ERR_REPO_REDIRECT' }));
              return;
            }
            getResponse(next, timeoutMs, expectedPath, redirects + 1).then(resolve, reject);
            return;
          }
          resolve(response);
        });
      } catch (error) {
        reject(error);
        return;
      }
      requestHandle.setTimeout(timeoutMs, () => {
        requestHandle.destroy(Object.assign(new Error('Repository request timed out.'), { code: 'ETIMEDOUT' }));
      });
      requestHandle.once('error', reject);
    });
  }

  return async function fetchRepositoryFile(payload) {
    const startedAt = Date.now();
    const requestInfo = validateRepositoryRequest(payload);
    if (!requestInfo.ok) return { ok: false, kind: requestInfo.kind, elapsedMs: 0 };
    try {
      const url = makeUrl(requestInfo.source, requestInfo.path, requestInfo.cacheBust);
      let statusCode;
      let body;
      if (fetchImpl) {
        const response = await readWithFetch(url, requestInfo.timeoutMs, requestInfo.maxBytes, requestInfo.path);
        statusCode = response.statusCode;
        if (response.tooLarge) return { ok: false, kind: 'too-large', statusCode, elapsedMs: Date.now() - startedAt };
        body = response.body;
      } else {
        const response = await getResponse(url, requestInfo.timeoutMs, requestInfo.path);
        statusCode = Number(response.statusCode) || 0;
        if (statusCode !== 200) {
          response.resume();
          return { ok: false, kind: statusCode ? 'http' : 'network', statusCode, elapsedMs: Date.now() - startedAt };
        }
        const declaredLength = Number(response.headers && response.headers['content-length'] || 0);
        if (declaredLength > requestInfo.maxBytes) {
          response.destroy();
          return { ok: false, kind: 'too-large', statusCode, elapsedMs: Date.now() - startedAt };
        }
        const chunks = [];
        let totalBytes = 0;
        for await (const chunk of response) {
          totalBytes += chunk.length;
          if (totalBytes > requestInfo.maxBytes) {
            response.destroy();
            return { ok: false, kind: 'too-large', statusCode, elapsedMs: Date.now() - startedAt };
          }
          chunks.push(chunk);
        }
        body = Buffer.concat(chunks);
      }
      if (statusCode !== 200) return { ok: false, kind: statusCode ? 'http' : 'network', statusCode, elapsedMs: Date.now() - startedAt };
      return {
        ok: true,
        text: body.toString('utf8'),
        statusCode,
        bytes: body.length,
        elapsedMs: Date.now() - startedAt,
      };
    } catch (error) {
      const code = String(error && error.code || '').toUpperCase();
      return {
        ok: false,
        kind: code === 'ERR_REPO_REDIRECT' ? 'redirect' : classifyNetworkError(error),
        errorCode: /^[A-Z0-9_]{2,40}$/.test(code) ? code : '',
        elapsedMs: Date.now() - startedAt,
      };
    }
  };
}

module.exports = {
  classifyNetworkError,
  createRepositoryFetcher,
  isAllowedRedirect,
  makeUrl,
  validateRepositoryRequest,
};
