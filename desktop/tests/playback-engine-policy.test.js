const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const policy = require('../renderer/playback-engine-policy');
const { patchVlcNativeWindowsHeader } = require('../scripts/patch-vlc-native');

const desktopRoot = path.resolve(__dirname, '..');
const app = fs.readFileSync(path.join(desktopRoot, 'renderer/app.js'), 'utf8');
const html = fs.readFileSync(path.join(desktopRoot, 'renderer/index.html'), 'utf8');
const main = fs.readFileSync(path.join(desktopRoot, 'main.js'), 'utf8');
const preload = fs.readFileSync(path.join(desktopRoot, 'preload.js'), 'utf8');
const packageJson = JSON.parse(fs.readFileSync(path.join(desktopRoot, 'package.json'), 'utf8'));
const stageVlc = fs.readFileSync(path.join(desktopRoot, 'scripts/stage-vlc-runtime.ps1'), 'utf8');
const workflow = fs.readFileSync(path.join(desktopRoot, '../.github/workflows/desktop-windows.yml'), 'utf8');
const headerParserSource = app.slice(app.indexOf('function parseInlineHeaders'), app.indexOf('function splitPipeUrl'));
const parseInlineHeaders = new Function(`${headerParserSource}; return parseInlineHeaders;`)();
const safeUrlSource = app.slice(app.indexOf('function safeHttpUrl'), app.indexOf('function streamHeaderOverrideKey'));
const safeHttpUrl = new Function(`${safeUrlSource}; return safeHttpUrl;`)();

test('Windows release uses the patched Electron runtime and supported build toolchain', () => {
  assert.equal(packageJson.version, '1.14.3');
  assert.equal(packageJson.devDependencies.electron, '45.8.2');
  assert.equal(packageJson.devDependencies['electron-builder'], '26.18.0');
  assert.equal(packageJson.engines.node, '>=22.22.2');
  assert.equal(packageJson.overrides['node-gyp'], '13.2.0');
  assert.equal(packageJson.overrides.tar, '8.1.12');
  assert.equal(packageJson.overrides['@electron/rebuild'], '4.2.1');
  assert.equal(Object.hasOwn(packageJson.devDependencies, 'electron-packager'), false);
});

test('smart playback fallback retries the current HLS source with an alternate engine for eligible failures', () => {
  const base = { autoFailover: true, activeEngine: 'hls.js', isHls: true, alternativeAlreadyTried: false };
  for (const reason of ['startup-timeout', 'media', 'unsupported']) {
    assert.equal(policy.shouldAttemptAlternativeEngine({ ...base, reason }), true, `${reason} should try the alternate engine`);
  }
});

test('smart playback fallback does not loop, switch on network failure, or run when disabled', () => {
  const base = { autoFailover: true, activeEngine: 'hls.js', isHls: true, alternativeAlreadyTried: false };
  assert.equal(policy.shouldAttemptAlternativeEngine({ ...base, reason: 'network' }), false);
  assert.equal(policy.shouldAttemptAlternativeEngine({ ...base, reason: 'media', alternativeAlreadyTried: true }), false);
  assert.equal(policy.shouldAttemptAlternativeEngine({ ...base, reason: 'media', autoFailover: false }), false);
  assert.equal(policy.shouldAttemptAlternativeEngine({ ...base, reason: 'media', activeEngine: 'html5-native' }), false);
  assert.equal(policy.shouldAttemptAlternativeEngine({ ...base, reason: 'media', isHls: false }), false);
  assert.equal(policy.shouldAttemptAlternativeEngine({ ...base, reason: 'media', activeEngine: 'libvlc' }), true);
});

test('renderer fallback is a bounded same-source retry and does not probe in the background', () => {
  assert.match(app, /tryAlternativePlaybackFallback\(channel, idx, 'media'\)/);
  assert.match(app, /tryLibVlcPlaybackFallback\(/);
  assert.match(app, /playLibVlc\(/);
  assert.match(app, /playCurrentSource\(channel, \{ forceNativeFallback: true, playbackRequestId: requestId \}\)/);
  assert.match(app, /libVlcFallbackSources\.add\(sourceIndex\)/);
  assert.match(html, /playback-engine-policy\.js/);
  const fallback = app.slice(app.indexOf('function tryLibVlcPlaybackFallback'), app.indexOf('function getSourceLabel'));
  assert.doesNotMatch(fallback, /fetch\s*\(/);
});

test('libVLC is an embedded optional adapter with trusted IPC and bundled-runtime lookup', () => {
  assert.equal(packageJson.dependencies['electron-vlc-player'], '1.0.2');
  assert.ok(packageJson.build.extraResources.some(resource => resource.from === 'vendor/vlc' && resource.to === 'vlc'));
  assert.match(main, /path\.join\(process\.resourcesPath, 'vlc'\)/);
  assert.match(main, /new VlcPlayer\(\{/);
  assert.match(main, /if \(!isTrustedRenderer\(event\)\) return \{ ok: false/);
  assert.match(main, /\['http:', 'https:'\]\.includes\(parsed\.protocol\)/);
  assert.match(preload, /getLibVlcStatus/);
  assert.match(preload, /playLibVlc/);
  assert.match(preload, /controlLibVlc/);
});

test('M3U inline header parsing preserves query separators and decodes percent-encoded values', () => {
  assert.deepEqual(parseInlineHeaders('User-Agent=Example%2F1&Referer=https://provider.example/live?sig=a%2Bb&part=2&Origin=https://provider.example/path'), [
    ['User-Agent', 'Example/1'],
    ['Referer', 'https://provider.example/live?sig=a+b&part=2'],
    ['Origin', 'https://provider.example/path'],
  ]);
});

test('stream URL validation preserves signed query bytes and order', () => {
  const signedUrl = 'https://ExAmple.test/live%2Fmain.m3u8?b=2&a=1+2&token=AbC%2f';
  assert.equal(safeHttpUrl(signedUrl), signedUrl);
  assert.equal(safeHttpUrl('file:///etc/passwd'), '');
  assert.equal(safeHttpUrl('https://user:pass@example.test/live.m3u8'), '');
});

test('per-source playback headers are editable, persisted locally, validated, and passed to supported engines', () => {
  assert.match(html, /id="btnStreamHeaders"/);
  assert.match(html, /id="streamHeadersModal"/);
  assert.match(html, /streamHeadersSafety/);
  assert.match(app, /streamHeaderOverrides: \{\}/);
  assert.match(app, /function streamHeaderOverrideKey\(/);
  assert.match(app, /return raw;/);
  assert.match(app, /keep the playlist's original query bytes\/order intact \(signed URLs\)/);
  assert.match(app, /function getEffectiveStreamHeaders\(/);
  assert.match(app, /function saveStreamHeaders\(/);
  assert.match(app, /function resetStreamHeaders\(/);
  assert.match(app, /headers\.userAgent/);
  assert.match(app, /headers\.referer/);
  assert.match(main, /if \(!isTrustedRenderer\(event\)\) return \{ ok: false, error: 'Untrusted renderer\.' \}/);
  assert.match(main, /cleanHeaderUrl\(rule\.origin, true\)/);
  assert.match(main, /cleanStreamHeaderValue\(rule\.ua, 512\)/);
  assert.match(main, /Never send source-specific headers to unrelated hosts/);
  assert.match(app, /Split only at recognized header names so '&' in a Referer query is preserved/);
  assert.match(app, /http-401/);
  assert.match(app, /http-403/);
});

test('Windows build stages only the pinned official VLC runtime and verifies its SHA-256', () => {
  assert.equal(packageJson.scripts['stage:vlc'], 'pwsh -NoProfile -File scripts/stage-vlc-runtime.ps1');
  assert.match(stageVlc, /\$version = '3\.0\.24'/);
  assert.match(stageVlc, /https:\/\/download\.videolan\.org\/pub\/videolan\/vlc\/\$version\/win64\/\$archiveName/);
  assert.match(stageVlc, /FCF30850371AD10C9373CC4F0F4501E7DEE49E3E9AE9F20C72FB2661A1CA6323/);
  assert.match(stageVlc, /Get-FileHash -Path \$archivePath -Algorithm SHA256/);
  assert.match(stageVlc, /VLC-RUNTIME-NOTICE\.txt/);
  assert.match(workflow, /Download and verify VLC runtime payload[\s\S]*?npm run stage:vlc/);
});

test('Windows native VLC rebuild applies an idempotent min/max header compatibility patch', t => {
  assert.equal(packageJson.scripts['prerebuild:vlc'], 'node scripts/patch-vlc-native.js');
  const addonRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'electron-vlc-player-fixture-'));
  t.after(() => fs.rmSync(addonRoot, { recursive: true, force: true }));
  const nativeRoot = path.join(addonRoot, 'src', 'native');
  fs.mkdirSync(nativeRoot, { recursive: true });
  fs.writeFileSync(path.join(addonRoot, 'package.json'), JSON.stringify({ version: '1.0.2' }));
  const sourcePath = path.join(nativeRoot, 'embed_win.cc');
  fs.writeFileSync(sourcePath, '#define WIN32_LEAN_AND_MEAN\r\n#include <windows.h>\r\nconst size_t copy_len = std::min(len, sizeof(uintptr_t));\r\n');

  assert.equal(patchVlcNativeWindowsHeader(addonRoot), true);
  const patched = fs.readFileSync(sourcePath, 'utf8');
  assert.match(patched, /#define NOMINMAX\r\n#define WIN32_LEAN_AND_MEAN\r\n#include <windows\.h>/);
  assert.equal(patchVlcNativeWindowsHeader(addonRoot), false);

  fs.writeFileSync(path.join(addonRoot, 'package.json'), JSON.stringify({ version: '1.0.3' }));
  assert.throws(() => patchVlcNativeWindowsHeader(addonRoot), /Review the Windows source patch before upgrading/);
});
