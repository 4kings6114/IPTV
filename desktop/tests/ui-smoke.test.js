const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');
const bufferProfilePolicy = require('../renderer/buffer-profile-policy');

const root = path.resolve(__dirname, '..');
const app = fs.readFileSync(path.join(root, 'renderer/app.js'), 'utf8');
const html = fs.readFileSync(path.join(root, 'renderer/index.html'), 'utf8');
const main = fs.readFileSync(path.join(root, 'main.js'), 'utf8');
const css = fs.readFileSync(path.join(root, 'renderer/compact-ui.css'), 'utf8');
const styles = fs.readFileSync(path.join(root, 'renderer/styles.css'), 'utf8');
const appIcon = fs.readFileSync(path.join(root, 'assets/icon.png'));
const windowsIcon = fs.readFileSync(path.join(root, 'assets/icon.ico'));

function extractBlock(startMarker, endMarker) {
  const start = app.indexOf(startMarker);
  const end = app.indexOf(endMarker, start);
  assert.notEqual(start, -1, `missing ${startMarker}`);
  assert.notEqual(end, -1, `missing ${endMarker}`);
  return app.slice(start, end).trim();
}

test('visible diagnostics and About buttons have click handlers', () => {
  const bindings = {
    btnPlaylistAudit: 'auditButton.addEventListener',
    btnMirrorTrendReport: 'mirrorTrendButton.addEventListener',
    btnSuggestEpgMappings: 'epgSuggestionButton.addEventListener',
    btnProbePlaylistLinks: 'linkProbeButton.addEventListener',
    btnCreateCleanPlaylist: 'cleanPlaylistButton.addEventListener',
    btnCopyDiag: 'el.btnCopyDiag.addEventListener',
    btnClearDiag: 'el.btnClearDiag.addEventListener',
    btnShowPlaylistChanges: 'playlistChangeButton.addEventListener',
    btnOpenRepo: 'el.btnOpenRepo.addEventListener',
    btnOpenReleases: 'el.btnOpenReleases.addEventListener',
    btnStreamHeaders: 'el.btnStreamHeaders.addEventListener',
    btnApplySettings: 'el.btnApplySettings.addEventListener',
    btnExportFavoritesM3u: 'el.btnExportFavoritesM3u.addEventListener',
    btnToggleSmartHome: 'el.btnToggleSmartHome.addEventListener',
  };
  for (const [id, binding] of Object.entries(bindings)) {
    assert.match(html, new RegExp(`id="${id}"`), `${id} exists in the UI`);
    assert.ok(app.includes(binding), `${id} is click-bound`);
  }
  assert.match(app, /el\.btnOpenRepo\.addEventListener\('click',[\s\S]{0,100}openExternal\(REPO_WEB\)/);
  assert.match(app, /el\.btnOpenReleases\.addEventListener\('click',[\s\S]{0,120}openExternal\(RELEASES_URL\)/);
  assert.match(main, /ipcMain\.handle\('open-external',[\s\S]{0,200}\^https\?:/);
});

test('HLS buffer settings use the bounded profile policy and expose live buffer diagnostics', () => {
  assert.match(app, /BufferProfilePolicy\.getHlsBufferConfig/);
  assert.match(app, /bufferAheadSeconds\(ranges/);
  assert.match(app, /hls\.liveSyncPosition/);
  assert.match(app, /liveLatency/);
  assert.match(html, /bufferProfileDesc/);
  assert.match(html, /buffer-profile-policy\.js/);
});

test('playback stats stay scoped to the active engine and label unavailable values explicitly', () => {
  assert.match(app, /function emptyPlayStats\(engine = ''\)/);
  assert.match(app, /state\.playStats = emptyPlayStats\(engine\)/);
  assert.match(app, /function setPlayStatsFreshness\(freshness\)/);
  assert.match(app, /setPlayStatsFreshness\('paused'\)/);
  assert.match(app, /setPlayStatsFreshness\('ended'\)/);
  assert.match(app, /setPlayStatsFreshness\('current'\)/);
  assert.match(app, /if \(s\.freshness === 'paused'\) parts\.push\(t\('statsPausedLastSample'\)\)/);
  assert.match(app, /statsActiveEngine/);
  assert.match(app, /statsUnknown/);
  assert.match(app, /statsBitrate: 'Declared bitrate'/);
  const hlsStats = extractBlock('function updatePlayStatsFromHls(hls)', '\n  function updatePlayStatsFromNativeVideo');
  assert.match(hlsStats, /state\.playing\.activeEngine !== 'hls\.js'/);
  const nativeStats = extractBlock('function updatePlayStatsFromNativeVideo()', '\n  async function copyDiagnostics');
  assert.match(nativeStats, /state\.playing\.activeEngine !== 'html5-native'/);
  assert.match(nativeStats, /state\.playStats\.bitrate = null/);
  assert.match(nativeStats, /state\.playStats\.codec = null/);
  assert.match(nativeStats, /state\.playStats\.liveLatency = null/);
  assert.doesNotMatch(nativeStats, /\.seekable/);
  assert.match(app, /state\.playStats = emptyPlayStats\(engine\)/);
});

test('buffering advice and session summary are playback-event driven and session-local', () => {
  assert.match(html, /id="bufferingAdvice"/);
  assert.match(html, /id="playbackSessionSummary"/);
  assert.match(html, /playback-diagnostics-policy\.js/);
  assert.match(app, /PlaybackDiagnosticsPolicy\.createSession\(channelKey/);
  assert.match(app, /PlaybackDiagnosticsPolicy\.recommendBufferResponse/);
  assert.match(app, /PlaybackDiagnosticsPolicy\.markWaiting/);
  assert.match(app, /PlaybackDiagnosticsPolicy\.snapshot/);
  assert.match(app, /recordPlaybackWaiting\(\)/);
  assert.match(app, /profile: window\.BufferProfilePolicy\.normalizeBufferProfile/);
  assert.match(app, /constrained: !!\(state\.settings && \(state\.settings\.weakNetworkMode/);
  const advice = extractBlock('function renderBufferingAdvice()', '\n  function recordPlaybackWaiting');
  assert.doesNotMatch(advice, /fetch\s*\(|XMLHttpRequest|\.loadSource\s*\(/);
  assert.match(app, /sessionEngineBreakdown/);
});

test('player controls are grouped by frequency and remain responsive and accessible', () => {
  assert.match(html, /class="player-control-main"/);
  assert.match(html, /id="playerOptionsDisclosure"/);
  assert.match(html, /data-i18n="playerQualityEngineGroup"/);
  assert.match(html, /data-i18n="playerTracksGroup"/);
  assert.match(html, /id="qualitySelect"/);
  assert.match(html, /id="btnStreamHeaders"/);
  assert.match(html, /id="playStats"/);
  assert.match(styles, /\.player-options-content/);
  assert.match(styles, /@media \(max-width: 760px\)[\s\S]*\.player-control-main/);
  assert.match(styles, /\.player-controls \[hidden\] \{ display: none !important; \}/);
  assert.match(styles, /grid-template-areas: "mute slider reset"/);
  assert.match(styles, /grid-template-columns: 40px minmax\(48px, 1fr\) max-content/);
  assert.match(styles, /\.player-volume-group \.player-volume-reset \{[\s\S]*white-space: nowrap/);
  assert.match(styles, /@media \(max-width: 760px\)[\s\S]*\.player-controls \.player-control-main \{ flex-direction: column; align-items: center;/);
});

test('settings inspector includes a visual preview, responsive section navigation, and active navigation semantics', () => {
  assert.match(html, /<nav class="settings-inspector-nav glass" aria-label="Settings sections">/);
  assert.match(html, /class="settings-preview-demo"/);
  assert.match(html, /data-i18n="previewChannel"/);
  assert.match(styles, /\.settings-preview-demo/);
  assert.match(styles, /@media \(max-width: 1100px\)[\s\S]*\.settings-inspector-nav[\s\S]*overflow-x: auto/);
  assert.match(styles, /\.settings-nav-item:focus-visible/);
  assert.match(app, /button\.setAttribute\('aria-current', 'page'\)/);
  assert.match(app, /button\.setAttribute\('aria-controls'/);
});

test('selected Aurora settings redesign uses responsive section tiles and theme-aware cards', () => {
  assert.match(styles, /Settings redesign, selected concept 8: Aurora cards \+ tile navigation/);
  assert.match(styles, /\.settings-inspector-nav \{[\s\S]*grid-template-columns: repeat\(4, minmax\(0, 1fr\)\)/);
  assert.match(styles, /\.settings-nav-item\.active \{[\s\S]*var\(--accent-glow/);
  assert.match(styles, /\.settings-panel \{[\s\S]*radial-gradient\(ellipse at 100% 0%/);
  assert.match(styles, /:root\[data-theme="light"\] \.settings-panel/);
  assert.match(styles, /@media \(max-width: 540px\)[\s\S]*\.settings-inspector-nav \{ grid-template-columns: repeat\(2/);
});

test('large playlists yield between parse chunks and Settings paints before work starts', () => {
  assert.match(app, /function\* parseM3uChunks\(text, yieldEveryLines = 0\)/);
  assert.match(app, /yieldEveryLines > 0 && i > 0 && i % yieldEveryLines === 0/);
  assert.match(app, /async function parseM3uAsync\(text, linesPerChunk = 4000\)/);
  assert.match(app, /await new Promise\(resolve => setTimeout\(resolve, 0\)\)/);
  assert.match(app, /const primaryEntries = await parseM3uAsync\(primaryRes\.text\)/);
  assert.match(app, /altText \? parseM3uAsync\(altText\)/);
  assert.match(app, /async function comparePlaylistText\([\s\S]*await Promise\.all\(/);
  const settings = extractBlock('function showSettings()', '\n  function hideSettingsShowMain');
  assert.ok(settings.indexOf('requestAnimationFrame') < settings.indexOf('applySettingsToUI();'));
  assert.match(settings, /requestAnimationFrame\(\(\) => requestAnimationFrame\(/);
  assert.match(settings, /renderSettings\(\{ applyControls: false, includeDetails: false \}\)/);
  assert.match(settings, /requestIdleCallback\(renderDetails/);
  assert.match(app, /function renderSettings\(options = \{\}\)[\s\S]*options\.includeDetails === false/);
  assert.match(app, /let channelLookupSource = null;[\s\S]*channelLookup\.get\(key\)/);
});

test('Windows desktop pack catalog excludes and clears the retired Indian pack', () => {
  const packCatalog = extractBlock('const PACKS = [', '\n  const I18N =');
  assert.doesNotMatch(packCatalog, /indian|Indian|هند/);
  assert.match(app, /clearRetiredIndianPackCache\(\)/);
  assert.match(app, /objectStore\('packs'\)\.delete\('indian'\)/);
  assert.match(app, /localStorage\.removeItem\(packCacheKey\('indian'\)\)/);
  assert.match(app, /if \(!exists\) \{\s*state\.activePackId = 'full';\s*persist\(\);/);
});

test('libVLC fullscreen and mini-player changes resync the native child-window layout', () => {
  assert.match(app, /activeEngine === 'libvlc'[\s\S]{0,260}toggleLibVlcPageFullscreen\(attemptId\)/);
  assert.match(app, /function toggleMiniPlayer\(\)[\s\S]*?notifyLibVlcLayoutChange\(attemptId\)/);
  assert.match(app, /requestAnimationFrame\(\(\) => requestAnimationFrame\(\(\) =>/);
  assert.match(app, /exitLibVlcFullscreen\(attemptId\)\.then/);
  assert.match(main, /ipcMain\.handle\('libvlc-toggle-page-fullscreen'[\s\S]*?setLibVlcFullscreen\(fullscreen, attemptId, requestId\)/);
  assert.match(main, /async function setLibVlcFullscreen\(on,[^)]*\)[^{]*\{[\s\S]*?setPageFullscreen\(on\)[\s\S]*?mainWindow\.setFullScreen\(on\)/);
  assert.match(main, /ipcMain\.handle\('libvlc-exit-fullscreen'[\s\S]*?isFullScreen\(\)[\s\S]*?setFullScreen\(false\)[\s\S]*?setLibVlcFullscreen\(false, attemptId, requestId\)/);
  assert.match(main, /ipcMain\.handle\('libvlc-layout-changed'[\s\S]*?notifyLayoutChange\(\)/);
  const preload = fs.readFileSync(path.join(root, 'preload.js'), 'utf8');
  assert.match(preload, /toggleLibVlcPageFullscreen: \(attemptId\) => attemptId[\s\S]*?ipcRenderer\.invoke\('libvlc-toggle-page-fullscreen', \{ attemptId \}\)/);
  assert.match(preload, /notifyLibVlcLayoutChange: \(attemptId\) => attemptId[\s\S]*?ipcRenderer\.invoke\('libvlc-layout-changed', \{ attemptId \}\)/);
  assert.match(preload, /: ipcRenderer\.invoke\('libvlc-toggle-page-fullscreen'\)/);
  assert.match(preload, /: ipcRenderer\.invoke\('libvlc-layout-changed'\)/);
});

test('playback stats render the selected engine and explicit unknown fields', () => {
  const block = extractBlock('function emptyPlayStats(engine = \'\')', '\n  let codecCapabilityCheckGeneration');
  const labels = {
    statsActiveEngine: 'Active engine', statsResolution: 'Resolution', statsBitrate: 'Declared bitrate',
    statsBufferAhead: 'Buffer ahead', statsLiveLatency: 'Live latency', statsCodec: 'Codec',
    statsDroppedFrames: 'Dropped frames', statsUnknown: 'Unknown',
    statsPausedLastSample: 'Paused — last sample', statsEndedLastSample: 'Playback ended — last sample',
    engineHtml5Native: 'HTML5 native',
    engineLibVlc: 'Embedded libVLC', engineLibVlcFailed: 'libVLC failed',
    enginePlaybackFailed: 'Playback failed', engineStopped: 'Stopped', engineNotStarted: 'Not started',
  };
  const context = {
    state: { lang: 'en', playing: { activeEngine: 'libvlc' }, playStats: { engine: 'libvlc', freshness: 'paused' } },
    el: { playStats: { innerHTML: '' } },
    window: { BufferProfilePolicy: bufferProfilePolicy },
    refreshCurrentCodecCapabilityMatch: () => {},
    t: key => labels[key] || key,
    escapeHtml: value => String(value),
  };
  vm.runInNewContext(`${block}; this.renderPlayStats = renderPlayStats; this.setPlayStatsFreshness = setPlayStatsFreshness;`, context);
  context.renderPlayStats();
  assert.match(context.el.playStats.innerHTML, /Active engine:<\/strong> Embedded libVLC/);
  assert.match(context.el.playStats.innerHTML, /Paused — last sample/);
  assert.match(context.el.playStats.innerHTML, /Resolution: Unknown/);
  assert.match(context.el.playStats.innerHTML, /Buffer ahead: Unknown/);
  assert.match(context.el.playStats.innerHTML, /data-level="unknown" aria-hidden="true"/);
  context.setPlayStatsFreshness('current');
  assert.doesNotMatch(context.el.playStats.innerHTML, /Paused — last sample/);
  context.setPlayStatsFreshness('ended');
  assert.match(context.el.playStats.innerHTML, /Playback ended — last sample/);

  context.state.playStats = { engine: 'html5-native', freshness: 'current', resolution: '1920x1080', buffer: '3.5s' };
  context.renderPlayStats();
  assert.doesNotMatch(context.el.playStats.innerHTML, /Paused — last sample/);
  assert.match(context.el.playStats.innerHTML, /HTML5 native/);
  assert.match(context.el.playStats.innerHTML, /Resolution: 1920x1080/);
  assert.match(context.el.playStats.innerHTML, /Declared bitrate: Unknown/);
  assert.match(context.el.playStats.innerHTML, /role="meter"/);
  assert.match(context.el.playStats.innerHTML, /data-level="low"/);
  assert.match(context.el.playStats.innerHTML, /aria-valuenow="3.5"/);
});

test('codec capability report compares local APIs with reported stream codec after playback starts', () => {
  assert.match(html, /id="btnCheckCodecSupport"/);
  assert.match(html, /id="codecCapabilityResults"[^>]*aria-live="polite"/);
  assert.match(html, /codec-capability-policy\.js/);
  assert.match(app, /btnCheckCodecSupport\.addEventListener\('click', checkLocalCodecCapabilities\)/);
  assert.match(app, /if \(!codecCapabilityCheckStarted\)[\s\S]{0,100}void checkLocalCodecCapabilities\(\)/);
  assert.match(app, /mediaSource\.isTypeSupported/);
  assert.match(app, /canPlayType\(codec\.mime\)/);
  assert.match(app, /mediaCapabilities\.decodingInfo/);
  assert.match(app, /summarizeCapability\(/);
  assert.match(app, /matchReportedCodecFamilies\(reported\)/);
  assert.match(app, /data-codec-current-match/);
  assert.match(app, /codecFamilyMatchNote/);
  assert.match(app, /codecSupportNote/);
  const handler = extractBlock('async function checkLocalCodecCapabilities()', '\n  function setActivePlaybackEngine');
  assert.doesNotMatch(handler, /fetch\s*\(|XMLHttpRequest|\.loadSource\s*\(|healthCheckCurrentChannel/);
});

test('playback engine can be overridden per channel and restarts the active stream', () => {
  assert.match(app, /playbackEnginesByChannel:\s*\{\}/);
  assert.match(app, /preferredPlaybackEngineForChannel\(channel\.key\)/);
  assert.match(app, /setEngineForChannel\(\s*state\.settings\.playbackEnginesByChannel/);
  assert.match(app, /clearEngineForChannel\(\s*state\.settings\.playbackEnginesByChannel/);
  assert.match(app, /key === 'playbackEnginesByChannel'/);
  assert.match(app, /playChannelByKey\(channelKey, \{ forceRestart: true \}\)/);
  assert.match(html, /id="channelPlaybackEngineSelect"/);
  assert.match(html, /channel-playback-engine-policy\.js/);
});

test('volume slider remembers per-channel levels and supports reset to a global default', () => {
  assert.match(app, /defaultVolume:\s*100/);
  assert.match(app, /volumeByChannel:\s*\{\}/);
  assert.match(app, /rememberCurrentVolumePreference\(percent\)/);
  assert.match(app, /setVolumeForChannel\(\s*state\.settings\.volumeByChannel/);
  assert.match(app, /clearVolumeForChannel\(\s*state\.settings\.volumeByChannel/);
  assert.match(app, /key === 'volumeByChannel'/);
  assert.match(html, /id="btnResetChannelVolume"/);
  assert.match(html, /id="settingDefaultVolume"/);
  assert.match(html, /channel-volume-policy\.js/);
});

test('video fit can use a global default with bounded channel overrides', () => {
  assert.match(app, /videoFitMode:\s*'contain'/);
  assert.match(app, /function applyVideoFitForCurrentChannel\(\)/);
  assert.match(app, /setVideoFitModeForChannel\(\s*state\.settings\.videoFitByChannel/);
  assert.match(app, /clearVideoFitModeForChannel\(\s*state\.settings\.videoFitByChannel/);
  assert.match(app, /key === 'videoFitByChannel'/);
  assert.match(html, /id="videoFitSelect"/);
  assert.match(html, /id="settingVideoFitDefault"/);
  assert.match(html, /video-fit-policy\.js/);
});

test('audio track selection is stored per channel and default restores the global preference', () => {
  assert.match(app, /audioLanguagesByChannel:\s*\{\}/);
  assert.match(app, /function preferredAudioLanguageForCurrentChannel\(\)/);
  assert.match(app, /findPreferredSubtitleIndex\(audioTracks, prefAudio\)/);
  assert.match(app, /function nativeAudioTracks\(\)/);
  assert.match(app, /audioTracks\.addEventListener\('addtrack', refreshNativeAudioTracks\)/);
  assert.match(app, /setSubtitleLanguageForChannel\(\s*state\.settings\.audioLanguagesByChannel/);
  assert.match(app, /clearSubtitleLanguageForChannel\(\s*state\.settings\.audioLanguagesByChannel/);
  assert.match(app, /key === 'audioLanguagesByChannel' \|\| key === 'subtitleLanguagesByChannel'/);
  assert.match(html, /audioChannelPreferenceNote/);
});

test('subtitle size supports per-channel overrides and restores the global default', () => {
  assert.match(app, /subtitleSizesByChannel:\s*\{\}/);
  assert.match(app, /effectiveSubtitleSizeForCurrentChannel\(\)/);
  assert.match(app, /setSubtitleSizeForChannel\(/);
  assert.match(app, /clearSubtitleSizeForChannel\(/);
  assert.match(app, /key === 'subtitleSizesByChannel'/);
  assert.match(html, /id="settingChannelSubtitleSize"/);
});

test('subtitle delay supports per-channel overrides and restores the global default', () => {
  assert.match(app, /subtitleDelayByChannel:\s*\{\}/);
  assert.match(app, /effectiveSubtitleDelayForCurrentChannel\(\)/);
  assert.match(app, /setSubtitleDelayForChannel\(/);
  assert.match(app, /clearSubtitleDelayForChannel\(/);
  assert.match(app, /key === 'subtitleDelayByChannel'/);
  assert.match(html, /id="settingChannelSubtitleDelay"/);
  assert.match(html, /id="btnResetChannelSubtitleDelay"/);
});

test('subtitle language defaults can be overridden per channel and restored', () => {
  assert.match(html, /<option value="default" data-i18n="subtitleDefault"/);
  assert.match(app, /s\.subtitleLanguagesByChannel = window\.SubtitleTrackPolicy\.normalizeSubtitleLanguagePreferences/);
  assert.match(app, /preferredSubtitleLanguageForChannel\(/);
  assert.match(app, /clearSubtitleLanguageForChannel\(/);
  assert.match(app, /setSubtitleLanguageForChannel\(/);
});

test('keyboard shortcut guide opens from the button or ? and suppresses shortcuts while visible', () => {
  for (const id of ['btnKeyboardHelp', 'keyboardShortcutsModal', 'keyboardShortcutsBackdrop', 'keyboardShortcutsClose']) {
    assert.match(html, new RegExp(`id="${id}"`), `${id} exists in the UI`);
  }
  assert.match(app, /el\.btnKeyboardHelp\.addEventListener\('click',[^\n]*setKeyboardShortcutsOpen\(true\)/);
  assert.match(app, /e\.key === '\?'[\s\S]{0,100}setKeyboardShortcutsOpen\(true\)/);
  assert.match(app, /keyboardShortcutsModal\.classList\.contains\('show'\)\) return/);
  assert.match(html, /data-i18n="shortcutChannelNumber"/);
  assert.match(html, /data-i18n="shortcutSeek"/);
  assert.match(styles, /\.shortcut-list[^{]*\{[^}]*display: grid/);
});

test('keyboard shortcuts can be remapped, reset, and stored locally', () => {
  assert.match(html, /src="\.\/keyboard-shortcut-policy\.js"/);
  assert.match(html, /data-shortcut-action="playPause"/);
  assert.match(html, /id="btnResetKeyboardShortcuts"/);
  assert.match(app, /s\.keyboardShortcuts = window\.KeyboardShortcutPolicy\.normalizeBindings/);
  assert.match(app, /document\.addEventListener\('keydown', handleKeyboardShortcutRecording, true\)/);
  assert.match(app, /el\.btnResetKeyboardShortcuts\.addEventListener\('click', resetKeyboardShortcuts\)/);
  assert.match(app, /actionForKey\(state\.settings\.keyboardShortcuts, e\.code\)/);
});

test('fired reminders can be snoozed for validated intervals and retrigger in-app', () => {
  assert.match(app, /reminderSnoozeState\(r, now\)/);
  assert.match(app, /snoozeReminder\(reminder, btn\.getAttribute\('data-reminder-snooze'\)\)/);
  assert.match(app, /data-reminder-snooze="15"/);
  assert.match(app, /snoozedUntilMs/);
  assert.match(html, /remindersList/);
});

test('reminder lead time setting controls local alerts and calendar alarms', () => {
  assert.match(html, /id="settingReminderLeadSeconds"/);
  assert.match(html, /<option value="1800" data-i18n="reminderLead30m"/);
  assert.match(app, /s\.reminderLeadSeconds = window\.ReminderCalendarPolicy\.normalizeReminderLeadSeconds/);
  assert.match(app, /start - leadMs/);
  assert.match(app, /leadSeconds: state\.settings\.reminderLeadSeconds/);
});

test('calendar reminder export is wired to the bounded local calendar policy', () => {
  assert.match(html, /id="btnExportRemindersIcs"/);
  assert.match(html, /src="\.\/reminder-calendar-policy\.js"/);
  const code = extractBlock('function exportRemindersIcs()', '\n  function renderRemindersList');
  assert.match(code, /buildReminderCalendar\(state\.reminders/);
  assert.match(code, /downloadBlob\(result\.text,[\s\S]{0,100}\.ics/);
  assert.match(app, /btnExportRemindersIcs\.addEventListener\('click', exportRemindersIcs\)/);
});

test('favorites M3U export is wired through the safe local export policy', () => {
  assert.match(html, /id="btnExportFavoritesM3u"/);
  assert.match(html, /src="\.\/favorites-export-policy\.js"/);
  const code = extractBlock('function exportFavoritesM3u()', '\n  function exportData()');
  assert.match(code, /buildFavoritesM3u\(state\.favorites\)/);
  assert.match(code, /downloadBlob\(result\.text,[\s\S]{0,100}\.m3u/);
  assert.match(app, /el\.btnExportFavoritesM3u\.addEventListener\('click', exportFavoritesM3u\)/);
});

test('About external-link action invokes the desktop bridge', async () => {
  const code = extractBlock('async function openExternal(url)', '\n  function refreshActivePlaylistOnStartup');
  const calls = [];
  const context = { window: { desktopAPI: { openExternal: async url => { calls.push(url); return { ok: true }; } } } };
  vm.runInNewContext(`${code}; this.openExternal = openExternal;`, context);
  await context.openExternal('https://github.com/4kings6114/IPTV');
  await context.openExternal('https://github.com/4kings6114/IPTV/releases');
  assert.deepEqual(calls, ['https://github.com/4kings6114/IPTV', 'https://github.com/4kings6114/IPTV/releases']);
});

test('repository playlists are fetched with a short timeout and checked against the publication manifest', async () => {
  assert.match(app, /PLAYLIST_REQUEST_TIMEOUT_MS = 12000/);
  assert.match(app, /MANIFEST_REQUEST_TIMEOUT_MS = 6000/);
  assert.match(app, /fetchPublicationManifest\(force, diagnostics\)/);
  assert.match(app, /fetchTextWithFallback\(pack\.path, PLAYLIST_REQUEST_TIMEOUT_MS, \{ \.\.\.fetchOptions, stage: 'primary' \}\)/);
  assert.match(app, /Main list is ready; mirror files are still downloading in the background/);
  assert.match(app, /fetchRepositoryFile\(\{ \.\.\.repoRequest, timeoutMs \}\)/);
  assert.match(html, /id="btnTestRepository"/);
  assert.match(app, /Loaded last-good playlist bundle from local cache/);
  assert.match(app, /totalLength > 8000000/);
  assert.match(app, /function openPlaylistCacheDb\(/);
  assert.match(app, /alternativesText/);
  assert.match(app, /backupText/);

  const code = extractBlock('function countM3uEntries(', '\n  async function fetchPublicationManifest');
  const { webcrypto, createHash } = require('node:crypto');
  const { TextEncoder } = require('node:util');
  const text = '#EXTM3U\n#EXTINF:-1,One\nhttps://example.invalid/one.m3u8\n';
  const bytes = new TextEncoder().encode(text);
  const context = { crypto: webcrypto, TextEncoder };
  vm.runInNewContext(`${code}; this.validatePublishedPlaylist = validatePublishedPlaylist; this.freshCachedTextOrNull = freshCachedTextOrNull;`, context);
  const manifest = { revision: 'test-revision', files: { 'playlist.m3u': {
    bytes: bytes.byteLength,
    channels: 1,
    sha256: createHash('sha256').update(bytes).digest('hex'),
  } } };
  const valid = await context.validatePublishedPlaylist(text, 'playlist.m3u', manifest);
  assert.equal(valid.channelCount, 1);
  assert.equal(valid.revision, 'test-revision');
  await assert.rejects(() => context.validatePublishedPlaylist(text + ' ', 'playlist.m3u', manifest), /size does not match/);
  await assert.rejects(() => context.validatePublishedPlaylist(text, 'playlist.m3u', {
    ...manifest, files: { 'playlist.m3u': { ...manifest.files['playlist.m3u'], sha256: '0'.repeat(64) } },
  }), /checksum does not match/);
  await assert.rejects(() => context.validatePublishedPlaylist('#EXTM3U\n', 'playlist.m3u', null), /no complete channel entries/);

  // A cached body byte-identical to the manifest record is fresh enough to skip
  // re-download; a tampered body or a missing record must fail closed (null).
  assert.equal(await context.freshCachedTextOrNull(text, 'playlist.m3u', manifest), text);
  assert.equal(await context.freshCachedTextOrNull(text + ' ', 'playlist.m3u', manifest), null);
  assert.equal(await context.freshCachedTextOrNull(text, 'playlist.m3u', null), null);
  assert.equal(await context.freshCachedTextOrNull(text, 'playlist.m3u', { revision: 'x', files: {} }), null);
  assert.equal(await context.freshCachedTextOrNull('', 'playlist.m3u', manifest), null);
});

test('repository diagnostic button checks only publication metadata, never channel streams', () => {
  const code = extractBlock('async function testRepositoryConnection()', '\n    async function refreshChannelsFromRepo');
  assert.match(code, /candidateUrls\('publication\.json'\)/);
  assert.match(code, /fetchTextRequest\(/);
  assert.doesNotMatch(code, /\.m3u|playChannel|probePlaylist|playback/i);
  assert.match(app, /The repository host could not be resolved/);
  assert.match(app, /A secure TLS connection to the repository failed/);
  assert.match(app, /Safe request diagnostics/);
});

test('repository diagnostics name the stage and response class without leaking full URLs', () => {
  const code = extractBlock('function formatRepositoryDiagnostic(', '\n  function countM3uEntries');
  const context = { state: { lang: 'en' } };
  vm.runInNewContext(`${code}; this.formatRepositoryDiagnostic = formatRepositoryDiagnostic;`, context);
  const line = context.formatRepositoryDiagnostic({ stage: 'primary', source: 'raw', kind: 'http', statusCode: 503, elapsedMs: 850 });
  assert.match(line, /main playlist/);
  assert.match(line, /GitHub Raw/);
  assert.match(line, /HTTP 503/);
  assert.match(line, /850 ms/);
  assert.doesNotMatch(line, /https?:\/\//);
});

test('repository URL parser rejects arbitrary hosts and path traversal before using the trusted bridge', () => {
  const code = extractBlock('function repositoryRequestFromUrl(', '\n  function repositoryDiagnostic');
  const context = { URL };
  vm.runInNewContext(`${code}; this.repositoryRequestFromUrl = repositoryRequestFromUrl;`, context);
  assert.deepEqual(JSON.parse(JSON.stringify(context.repositoryRequestFromUrl('https://4kings6114.github.io/IPTV/playlist.m3u'))),
    { source: 'pages', path: 'playlist.m3u', cacheBust: '' });
  assert.equal(context.repositoryRequestFromUrl('https://example.invalid/IPTV/playlist.m3u'), null);
  assert.equal(context.repositoryRequestFromUrl('https://raw.githubusercontent.com/other/repo/main/playlist.m3u'), null);
  assert.deepEqual(JSON.parse(JSON.stringify(context.repositoryRequestFromUrl('https://raw.githubusercontent.com/4kings6114/IPTV/main/playlist.m3u?_refresh=12345'))),
    { source: 'raw', path: 'playlist.m3u', cacheBust: '12345' });
  assert.equal(context.repositoryRequestFromUrl('https://4kings6114.github.io/IPTV/playlist.m3u?_refresh=oops'), null);
  assert.equal(context.repositoryRequestFromUrl('https://4kings6114.github.io/IPTV/../private'), null);
});

test('repository files use the restricted main-process bridge instead of renderer fetch', async () => {
  const code = extractBlock('function repositoryRequestFromUrl(', '\n  function compactRepositoryDiagnostics');
  const calls = [];
  const context = {
    URL,
    Date,
    Math,
    PLAYLIST_REQUEST_TIMEOUT_MS: 12000,
    window: { desktopAPI: { fetchRepositoryFile: async payload => {
      calls.push(payload);
      return { ok: true, text: '{"schema_version":1}', statusCode: 200, elapsedMs: 4 };
    } } },
    fetch: async () => { throw new Error('renderer fetch should not be used for repository files'); },
  };
  vm.runInNewContext(`${code}; this.fetchTextRequest = fetchTextRequest;`, context);
  const result = await context.fetchTextRequest('https://4kings6114.github.io/IPTV/publication.json?_refresh=123', 6000, 'connection-test');
  assert.equal(result.text, '{"schema_version":1}');
  assert.deepEqual(JSON.parse(JSON.stringify(calls[0])),
    { source: 'pages', path: 'publication.json', cacheBust: '123', timeoutMs: 5000 });
  assert.equal(result.diagnostic.kind, 'ok');
  assert.equal(result.diagnostic.elapsedMs, 4);
});

test('primary playlist is rendered before optional mirror downloads finish and enrichment does not restart playback', () => {
  const code = extractBlock('async function loadAndShowActivePack(', '\n  function showFavorites');
  assert.match(code, /firstRenderComplete/);
  assert.match(code, /onEnrichment: enriched/);
  assert.match(code, /if \(!firstRenderComplete\) pendingEnrichedChannels = enriched/);
  assert.doesNotMatch(code, /function applyEnrichedChannels[\s\S]*?playChannelByKey\(/);
  const loadPack = extractBlock('async function loadPack(', '\n  async function loadCustomPack');
  assert.match(loadPack, /Promise\.allSettled\([\s\S]*?return baseChannels;/);
  assert.doesNotMatch(loadPack, /await Promise\.allSettled\(/, 'optional mirror fetches must not block first render');
  assert.match(loadPack, /alternativesText: '', backupText: ''/);
});

test('playlist refresh keeps the current list until a complete replacement is ready', () => {
  const code = extractBlock('async function loadAndShowActivePack(', '\n  function showFavorites');
  assert.match(code, /const keepCurrentList = state\.nav === 'home' && state\.loadedPackId === pack\.id/);
  assert.match(code, /if \(!keepCurrentList\) \{[\s\S]*?state\.channels = \[\]/);
  assert.match(code, /const groups = computeGroups\(channels\);[\s\S]*?state\.channels = channels;/);
  assert.match(code, /kind: 'stale-current'/);
  assert.match(code, /The previous list was kept/);
  assert.match(code, /restoreChannelSelection\(pack\)/);
  assert.match(app, /if \(target\) selectChannel\(target\.key, false\)/);
  assert.doesNotMatch(code, /playChannelByKey\(/, 'refresh must never issue a playback command');
});

test('playlist connection status displays endpoint, revision, integrity and sanitized errors', () => {
  assert.match(html, /id="playlistConnectionStatus"[^>]*aria-live="polite"/);
  const code = extractBlock('function playlistSourceLabel(', '\n  async function loadPack');
  const box = { textContent: '', className: '' };
  const context = {
    state: { lang: 'en', playlistSync: { kind: 'stale-current', sourceHost: 'raw.githubusercontent.com',
      revision: '1234567890abcdef', verifiedCount: 2, fileCount: 3, at: Date.UTC(2026, 0, 1), error: 'checksum verification failed' } },
    document: { getElementById: id => id === 'playlistConnectionStatus' ? box : null },
  };
  vm.runInNewContext(`${code}; this.renderPlaylistSyncStatus = renderPlaylistSyncStatus;`, context);
  context.renderPlaylistSyncStatus();
  assert.match(box.textContent, /GitHub Raw/);
  assert.match(box.textContent, /1234567890ab/);
  assert.match(box.textContent, /2\/3/);
  assert.match(box.textContent, /checksum verification failed/);
  assert.match(box.className, /warn/);
  assert.doesNotMatch(box.textContent, /https?:\/\//, 'status must not expose stream/source URLs');
});

test('IndexedDB playlist cache stores and restores all verified mirror files', async () => {
  const code = extractBlock('function openPlaylistCacheDb(', '\n  const PROFILE_SCOPED_FIELDS');
  const records = new Map();
  const stores = new Set();
  const db = {
    objectStoreNames: { contains: name => stores.has(name) },
    createObjectStore(name) { stores.add(name); },
    close() {},
    transaction() {
      const tx = {};
      tx.objectStore = () => ({
        put(value, key) { records.set(key, JSON.parse(JSON.stringify(value))); queueMicrotask(() => tx.oncomplete && tx.oncomplete()); },
        get(key) { const req = {}; queueMicrotask(() => { req.result = records.get(key) || null; req.onsuccess && req.onsuccess(); }); return req; },
        clear() { records.clear(); queueMicrotask(() => tx.oncomplete && tx.oncomplete()); },
      });
      return tx;
    },
  };
  const indexedDB = { open() {
    const request = {};
    queueMicrotask(() => { request.result = db; request.onupgradeneeded && request.onupgradeneeded(); request.onsuccess && request.onsuccess(); });
    return request;
  } };
  const local = new Map();
  const localStorage = {
    get length() { return local.size; },
    key(index) { return Array.from(local.keys())[index] || null; },
    getItem(key) { return local.get(key) || null; },
    setItem(key,value) { local.set(key,String(value)); },
    removeItem(key) { local.delete(key); },
  };
  const context = { indexedDB, localStorage };
  vm.runInNewContext(`${code}; this.saveCachedPackText = saveCachedPackText; this.loadCachedPackText = loadCachedPackText; this.clearPackTextCache = clearPackTextCache;`, context);
  await context.saveCachedPackText('full', '#EXTM3U\nprimary', {
    alternativesText: '#EXTM3U\nalternatives', backupText: '#EXTM3U\nbackup', revision: 'rev-1', verified: true,
  });
  const restored = await context.loadCachedPackText('full');
  assert.equal(restored.text, '#EXTM3U\nprimary');
  assert.equal(restored.alternativesText, '#EXTM3U\nalternatives');
  assert.equal(restored.backupText, '#EXTM3U\nbackup');
  assert.equal(restored.revision, 'rev-1');
  await context.clearPackTextCache();
  assert.equal(await context.loadCachedPackText('full'), null);
});

test('recommendation feedback adjusts rank and explains the reason', () => {
  assert.match(app, /feedbackBoost = vote === 'up' \? 55 : vote === 'down' \? -140/);
  assert.match(app, /Because you rated this suggestion helpful/);
  assert.match(app, /Based on your recent viewing/);
});

test('recommendation panel is collapsed on first load and explicitly toggleable', () => {
  assert.match(app, /smartHomeExpanded: false/);
  assert.match(app, /state\.smartHomeExpanded = !state\.smartHomeExpanded/);
  assert.match(html, /id="btnToggleSmartHome"[^>]*aria-expanded="false"/);
});

test('mirror stability report offers 7, 30, 90 day and all-data periods', () => {
  assert.match(html, /id="mirrorTrendPeriod"[\s\S]*value="7"[\s\S]*value="30"[\s\S]*value="90"[\s\S]*value="all"/);
  assert.match(app, /Date\.now\(\) - days \* 24 \* 60 \* 60 \* 1000/);
  assert.match(app, /mirrorTrendPeriod\.addEventListener\('change', renderMirrorStabilityReport\)/);
});

test('approved EPG mappings can be reviewed and removed; suggestions require approval', () => {
  assert.match(app, /state\.epgMappings\[channelKey\] = epgKey/);
  assert.match(app, /data-epg-confirm=/);
  assert.match(app, /data-epg-remove=/);
  assert.match(app, /delete state\.epgMappings\[key\]/);
});

test('playlist change comparison emits filtered, URL-free change rows', async () => {
  const code = extractBlock('async function comparePlaylistText(', '\n  function announcePlaylistChanges');
  const context = {
    state: { lang: 'en' },
    indexPlaylistEntries(text) {
      const groups = new Map();
      for (const entry of JSON.parse(text)) {
        const matches = groups.get(entry.id) || [];
        matches.push(entry);
        groups.set(entry.id, matches);
      }
      return groups;
    },
  };
  vm.runInNewContext(`${code}; this.comparePlaylistText = comparePlaylistText;`, context);
  const before = JSON.stringify([
    { id: 'one', name: 'News', url: 'https://private.invalid/old', quality: 'HD' },
    { id: 'gone', name: 'Removed', url: 'https://private.invalid/gone', quality: '' },
  ]);
  const after = JSON.stringify([
    { id: 'one', name: 'News HD', url: 'https://private.invalid/new', quality: 'FHD' },
    { id: 'new', name: '<b>Added</b>', url: 'https://private.invalid/new2', quality: '' },
  ]);
  const result = await context.comparePlaylistText(before, after);
  assert.deepEqual({ added: result.added, removed: result.removed, updated: result.updated }, { added: 1, removed: 1, updated: 1 });
  assert.deepEqual(Array.from(result.changes, change => change.type).sort(), ['added', 'removed', 'updated']);
  assert.ok(!JSON.stringify(result.changes).includes('private.invalid'), 'diff rows never disclose stream URLs');

  const renderCode = extractBlock('function renderPlaylistChanges(', '\n  function makeSource');
  class FakeNode {
    constructor() { this.children = []; this.textContent = ''; this.className = ''; }
    replaceChildren() { this.children = []; }
    appendChild(child) { this.children.push(child); }
  }
  const output = new FakeNode();
  const select = { value: 'added' };
  const renderContext = {
    state: { lang: 'en', lastPlaylistChanges: result },
    document: {
      getElementById(id) { return id === 'playlistChangeReport' ? output : id === 'playlistChangeFilter' ? select : null; },
      createElement() { return new FakeNode(); },
    },
  };
  vm.runInNewContext(`${renderCode}; this.renderPlaylistChanges = renderPlaylistChanges;`, renderContext);
  renderContext.renderPlaylistChanges();
  const rendered = output.children.map(node => node.textContent).join('\n');
  const renderedRows = output.children.slice(1).map(node => node.textContent).join('\n');
  assert.match(rendered, /Added: 1/);
  assert.match(renderedRows, /Added: <b>Added<\/b>/, 'M3U text is rendered as plain text, not HTML');
  assert.doesNotMatch(renderedRows, /Removed:/);
  assert.doesNotMatch(rendered, /private\.invalid/);
});

test('brand and channel logos use efficient assets and preserve full logo artwork', () => {
  assert.equal(appIcon.toString('ascii', 1, 4), 'PNG');
  assert.equal(appIcon.readUInt32BE(16), 512);
  assert.equal(appIcon.readUInt32BE(20), 512);
  assert.ok(appIcon.length < 250_000, 'app icon stays small enough for quick UI and startup loading');
  const iconCount = windowsIcon.readUInt16LE(4);
  const iconSizes = Array.from({ length: iconCount }, (_, index) => {
    const width = windowsIcon[6 + index * 16] || 256;
    const height = windowsIcon[7 + index * 16] || 256;
    return `${width}x${height}`;
  });
  for (const size of ['16x16', '32x32', '48x48', '64x64', '128x128', '256x256']) assert.ok(iconSizes.includes(size));
  assert.match(styles, /\.channel-logo img\s*\{[^}]*object-fit:\s*contain;[^}]*padding:\s*4px/s);
  assert.match(styles, /\.brand-icon img\s*\{[^}]*object-fit:\s*contain/s);
  assert.match(app, /loading="lazy" decoding="async"/);
  assert.match(html, /id="nowLogoImg"[^>]*decoding="async"/);
});

test('virtualized channel rows recalculate after window resize', () => {
  assert.match(app, /const viewport = Math\.max\(200, el\.channelList\.clientHeight \|\| 600\);[\s\S]{0,160}const count = Math\.ceil\(viewport \/ rowHeight\)/);
  assert.match(app, /window\.addEventListener\('resize',[\s\S]{0,260}channelListResizeFrame[\s\S]{0,260}_onScrollMore/);
});

test('category pills wrap without an internal scroll area; compact first-screen rules exist', () => {
  assert.match(css, /\.group-pills\s*\{[^}]*max-height:\s*none;[^}]*overflow:\s*visible/s);
  assert.match(css, /\.topbar\s*\{[^}]*padding:\s*10px 14px/s);
  assert.match(css, /\.player-controls\.glass\s*\{[^}]*padding:\s*8px 10px/s);
  assert.match(html, /compact-ui\.css/);
});

test('desktop EPG uses per-day guide files with full-guide fallback', () => {
  const planBlock = extractBlock('function epgDayStamp(', 'async function dailyEpgPlan(');
  const plan = new Function(planBlock + '\nreturn { epgDayStamp, epgDayPath };')();
  assert.equal(plan.epgDayStamp(new Date(Date.UTC(2026, 11, 27, 15))), '2026-12-27');

  const dailyBlock = extractBlock('async function dailyEpgPlan(', 'async function decodeGzipBytes(');
  assert.match(dailyBlock, /manifest\.artifacts/);
  assert.match(dailyBlock, /Math\.floor\(nowMs \/ 86400000\)/);
  assert.match(dailyBlock, /-1, 0, 1, 2/);

  const fetchBlock = extractBlock('async function fetchEpg(', 'function epgOffsetMs(');
  assert.match(fetchBlock, /tryDailyEpgFetch/);
  assert.ok(
    fetchBlock.indexOf('tryDailyEpgFetch') < fetchBlock.indexOf('for (const url of candidates)'),
    'daily path is attempted before the full guide download'
  );
  assert.match(fetchBlock, /guideResponse\.ok/);

  const mergeBlock = extractBlock('function mergeXmltvDayTexts(', 'async function tryDailyEpgFetch(');
  const merge = new Function(mergeBlock + '\nreturn mergeXmltvDayTexts;')();
  const day1 = '<tv><channel id="a"><display-name>A</display-name></channel>'
    + '<programme channel="a" start="20261227120000 +0000" stop="20261227130000 +0000"><title>News</title></programme>'
    + '<programme channel="a"><title>Undated</title></programme></tv>';
  const day2 = '<tv><channel id="a"><display-name>A</display-name></channel><channel id="b"><display-name>B</display-name></channel>'
    + '<programme channel="b" start="20261228120000 +0000" stop="20261228130000 +0000"><title>Show</title></programme>'
    + '<programme channel="a"><title>Undated</title></programme></tv>';
  const merged = merge([day1, day2]);
  assert.match(merged, /^<\?xml[^>]*><tv>/);
  assert.equal((merged.match(/<channel /g) || []).length, 2, 'channels deduplicated by id');
  assert.equal((merged.match(/Undated/g) || []).length, 1, 'repeated undated programme kept once');
  assert.equal((merged.match(/<programme /g) || []).length, 3, 'all dated programmes kept');
  assert.ok(merged.endsWith('</tv>'));
});
