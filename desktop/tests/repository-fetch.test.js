'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { EventEmitter } = require('node:events');
const { Readable } = require('node:stream');
const packageJson = require('../package.json');
const mainSource = require('node:fs').readFileSync(require('node:path').join(__dirname, '..', 'main.js'), 'utf8');
const preloadSource = require('node:fs').readFileSync(require('node:path').join(__dirname, '..', 'preload.js'), 'utf8');
const {
  createRepositoryFetcher,
  isAllowedRedirect,
  makeUrl,
  validateRepositoryRequest,
} = require('../repository-fetch');

function mockResponseFetch(responses, seen = []) {
  return async (url, options) => {
    seen.push({ url: new URL(url).toString(), options });
    const spec = responses.shift();
    const bytes = Buffer.from(spec.body || '');
    let read = false;
    return {
      status: spec.statusCode || 200,
      headers: { get: name => (spec.headers || {})[name.toLowerCase()] || null },
      body: {
        getReader: () => ({
          read: async () => {
            if (read) return { done: true };
            read = true;
            return { done: false, value: new Uint8Array(bytes) };
          },
          cancel: async () => {},
        }),
        cancel: async () => {},
      },
    };
  };
}

function mockHttps(responses, seen = []) {
  return (url, options, callback) => {
    seen.push({ url: new URL(url).toString(), options });
    const request = new EventEmitter();
    request.setTimeout = () => {};
    request.destroy = error => { if (error) queueMicrotask(() => request.emit('error', error)); };
    const responseSpec = responses.shift();
    queueMicrotask(() => {
      if (responseSpec instanceof Error) {
        request.emit('error', responseSpec);
        return;
      }
      const response = Readable.from([Buffer.from(responseSpec.body || '')]);
      response.statusCode = responseSpec.statusCode || 200;
      response.headers = responseSpec.headers || {};
      callback(response);
    });
    return request;
  };
}

test('production package exposes the bounded repository fetch through trusted IPC', () => {
  assert.ok(packageJson.build.files.includes('repository-fetch.js'));
  assert.match(mainSource, /ipcMain\.handle\('fetch-repository-file',[\s\S]*?isTrustedRenderer\(event\)/);
  assert.match(mainSource, /createRepositoryFetcher\(\{ fetchImpl: \(url, options\) => net\.fetch\(url, options\) \}\)/);
  assert.match(preloadSource, /fetchRepositoryFile: \(payload\) => ipcRenderer\.invoke\('fetch-repository-file', payload\)/);
});

test('Electron network transport omits credentials and uses manual, validated redirects', async () => {
  const seen = [];
  const fetchRepositoryFile = createRepositoryFetcher({ fetchImpl: mockResponseFetch([
    { statusCode: 302, headers: { location: 'https://raw.githubusercontent.com/4kings6114/IPTV/main/publication.json' } },
    { body: '{"schema_version":1}' },
  ], seen) });
  const result = await fetchRepositoryFile({ source: 'pages', path: 'publication.json' });
  assert.equal(result.ok, true);
  assert.equal(result.text, '{"schema_version":1}');
  assert.equal(seen.length, 2);
  assert.equal(seen[0].options.credentials, 'omit');
  assert.equal(seen[0].options.redirect, 'manual');
});

test('repository requests accept only known public source names and safe relative paths', () => {
  assert.equal(validateRepositoryRequest({ source: 'pages', path: 'playlist.m3u' }).ok, true);
  assert.equal(validateRepositoryRequest({ source: 'raw', path: 'indian/playlist.m3u' }).ok, true);
  for (const path of ['/playlist.m3u', '../secret', 'a/../b', 'a\\b', 'a//b', 'x?y=1', '.git/config']) {
    assert.equal(validateRepositoryRequest({ source: 'pages', path }).ok, false, path);
  }
  assert.equal(validateRepositoryRequest({ source: 'other', path: 'playlist.m3u' }).ok, false);
  assert.equal(validateRepositoryRequest({ source: 'pages', path: 'playlist.m3u', cacheBust: '1&host=evil' }).ok, false);
});

test('repository URL construction pins both hosts and expected repository paths', () => {
  assert.equal(makeUrl('pages', 'indian/playlist.m3u', '123').toString(),
    'https://4kings6114.github.io/IPTV/indian/playlist.m3u?_refresh=123');
  assert.equal(makeUrl('raw', 'playlist.m3u').toString(),
    'https://raw.githubusercontent.com/4kings6114/IPTV/main/playlist.m3u');
  assert.equal(isAllowedRedirect('https://4kings6114.github.io/IPTV/playlist.m3u'), true);
  assert.equal(isAllowedRedirect('https://raw.githubusercontent.com/4kings6114/IPTV/main/playlist.m3u'), true);
  assert.equal(isAllowedRedirect('https://example.com/playlist.m3u'), false);
  assert.equal(isAllowedRedirect('http://raw.githubusercontent.com/4kings6114/IPTV/main/playlist.m3u'), false);
  assert.equal(isAllowedRedirect('https://4kings6114.github.io/IPTV/other.m3u', 'playlist.m3u'), false);
});

test('repository fetch returns bounded text and safe endpoint timing', async () => {
  const seen = [];
  const fetchRepositoryFile = createRepositoryFetcher({ request: mockHttps([{ body: '#EXTM3U\n' }], seen) });
  const result = await fetchRepositoryFile({ source: 'pages', path: 'playlist.m3u', timeoutMs: 12000 });
  assert.equal(result.ok, true);
  assert.equal(result.text, '#EXTM3U\n');
  assert.equal(result.statusCode, 200);
  assert.ok(Number.isFinite(result.elapsedMs));
  assert.equal(new URL(seen[0].url).hostname, '4kings6114.github.io');
  assert.equal(seen[0].options.headers['Accept-Encoding'], 'identity');
});

test('repository fetch follows only approved redirects', async () => {
  const seen = [];
  const fetchRepositoryFile = createRepositoryFetcher({ request: mockHttps([
    { statusCode: 302, headers: { location: 'https://raw.githubusercontent.com/4kings6114/IPTV/main/publication.json' } },
    { body: '{"schema_version":1}' },
  ], seen) });
  const result = await fetchRepositoryFile({ source: 'pages', path: 'publication.json' });
  assert.equal(result.ok, true);
  assert.equal(result.text, '{"schema_version":1}');
  assert.equal(seen.length, 2);

  const blocked = createRepositoryFetcher({ request: mockHttps([
    { statusCode: 302, headers: { location: 'https://example.com/steal' } },
  ]) });
  const denied = await blocked({ source: 'pages', path: 'publication.json' });
  assert.equal(denied.ok, false);
  assert.equal(denied.kind, 'redirect');
});

test('repository fetch rejects oversized metadata responses before reading the body', async () => {
  const fetchRepositoryFile = createRepositoryFetcher({ request: mockHttps([
    { statusCode: 200, headers: { 'content-length': String(1024 * 1024) }, body: 'too large' },
  ]) });
  const result = await fetchRepositoryFile({ source: 'pages', path: 'publication.json' });
  assert.equal(result.ok, false);
  assert.equal(result.kind, 'too-large');
});

test('repository fetch reports HTTP and network failures without raw URL details', async () => {
  const http = createRepositoryFetcher({ request: mockHttps([{ statusCode: 503 }]) });
  assert.deepEqual((({ kind, statusCode }) => ({ kind, statusCode }))(
    await http({ source: 'raw', path: 'publication.json' })), { kind: 'http', statusCode: 503 });

  const network = createRepositoryFetcher({ request: mockHttps([Object.assign(new Error('dns lookup failed'), { code: 'EAI_AGAIN' })]) });
  const result = await network({ source: 'pages', path: 'publication.json' });
  assert.equal(result.kind, 'dns');
  assert.equal(result.errorCode, 'EAI_AGAIN');
  assert.equal(Object.hasOwn(result, 'url'), false);
});
