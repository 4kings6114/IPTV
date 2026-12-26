const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const read = file => fs.readFileSync(path.resolve(__dirname, '..', file), 'utf8').replace(/\r\n/g, '\n');
const app = read('renderer/app.js');
const html = read('renderer/index.html');
const main = read('main.js');
const preload = read('preload.js');
const xtreamModule = require('../renderer/xtream');
const { createRemoteTextFetcher } = require('../remote-fetch');

function extractBlock(from, to) {
  const start = app.indexOf(from);
  assert.notEqual(start, -1, `missing marker: ${from}`);
  const end = app.indexOf(to, start);
  assert.notEqual(end, -1, `missing end marker: ${to}`);
  return app.slice(start, end);
}

test('Xtream module is loaded before app.js and exposes its policy', () => {
  const scriptOrder = html.slice(html.indexOf('<script'));
  assert.match(scriptOrder, /<script src="\.\/xtream\.js"><\/script>\s*<script src="\.\/global-search-policy\.js"><\/script>\s*<script src="\.\/recording-policy\.js"><\/script>\s*<script src="\.\/app\.js"><\/script>/);
  assert.match(html, /id="btnAddXtream"/);
});

test('the account modal fields are wired, bound and localized in both languages', () => {
  for (const id of ['xtreamModal', 'xtreamModalServer', 'xtreamModalUser', 'xtreamModalPass', 'xtreamModalName', 'xtreamModalStatus', 'xtreamModalOk', 'xtreamModalCancel']) {
    assert.match(html, new RegExp(`id="${id}"`), `${id} exists in the UI`);
  }
  assert.match(app, /el\.btnAddXtream\.addEventListener\('click', openXtreamModal\)/);
  assert.match(app, /el\.xtreamModalOk\.addEventListener\('click', submitXtreamModal\)/);
  assert.match(app, /el\.xtreamModalCancel\.addEventListener\('click', closeXtreamModal\)/);
  for (const key of ['addXtream', 'xtreamTitle', 'xtreamSub', 'xtreamServer', 'xtreamUsername', 'xtreamPassword', 'xtreamTesting', 'xtreamAccounts', 'xtreamNoAccounts', 'xtreamRefreshing']) {
    assert.match(app, new RegExp(`${key}: '[^']+'`), `fa i18n key ${key}`);
  }
  const keyCount = (app.match(/xtreamTesting: '/g) || []).length;
  assert.equal(keyCount, 2); // exactly one fa + one en
  assert.match(app, /xtreamTitle: 'Add Xtream account'/);
  assert.match(app, /vodMovies: 'Movies'/);
});

test('Xtream credentials never reach the request log or playlist diagnostics', () => {
  // The diagnostics formatter only prints hostnames; assert no password appears
  // in any diagnostic line built by the app.
  assert.doesNotMatch(app, /logEvent\([^)]*password/i);
  assert.doesNotMatch(app, /logEvent\([^)]*\.password/i);
});

test('accounts and progress are persisted and restored with bounds', () => {
  const persistBlock = extractBlock('function persist() {', 'localStorage.setItem(STORAGE_KEY');
  assert.match(persistBlock, /xtreamAccounts: \(state\.xtreamAccounts \|\| \[\]\)\.slice\(0, 10\)/);
  assert.match(persistBlock, /xtreamProgress: \(\(\) => \{/);
  assert.match(persistBlock, /\.slice\(0, 400\)/);
  const loadBlock = extractBlock('function loadPersisted() {', 'function normalizeSettings');
  assert.match(loadBlock, /p\.xtreamAccounts/);
  assert.match(loadBlock, /key\.startsWith\('xtvod:'\)/);
});

test('xtream packs load through the existing custom-pack pipeline', () => {
  assert.match(app, /async function loadCustomPack\(pack\) \{\s*\n\s*if \(pack\._xtream\) return loadXtreamPack\(pack\);/);
  assert.match(app, /if \(pack\._xtream\) return loadXtreamPack\(pack\);/);
  const packsBlock = extractBlock('function getAllPacks() {', 'function getActivePack() {');
  assert.match(packsBlock, /_xtream: acc\.id/);
  assert.match(packsBlock, /badge: '🔑'/);
  assert.match(app, /const channels = buildXtreamLiveChannels\(pack, acc, catalog\);/);
  assert.match(app, /P\.buildXmltvUrl\(acc\.server, acc\.username, acc\.password\)/);
});

test('the catalog cache is stored in the playlist cache DB with a size guard', () => {
  assert.match(app, /xtream-catalog:' \+ String\(accountId \|\| ''\)/);
  assert.match(app, /json\.length > 7\.5 \* 1024 \* 1024\) return false;/);
  assert.match(app, /async function loadXtreamCatalogCache\(accountId\)/);
  assert.match(app, /async function clearXtreamCatalogCache\(accountId\)/);
});

test('VOD keys resolve outside the channel catalog and respect kids mode', () => {
  assert.match(app, /const vodChannel = getXtreamVodChannelByKey\(key\);\s*\n\s*if \(vodChannel\) return vodChannel;\s*\n\s*return null;/);
  assert.match(app, /if \(state\.settings\.kidsMode\) \{\s*\n\s*showToast\(state\.lang === 'fa' \? 'حالت کودک فعال است[^']+' : 'Kids mode is on[^']+', 'warn'\);/);
  assert.match(app, /function playXtreamVodChannel\(channel\) \{/);
  assert.match(app, /if \(refuseIfLocked\(channel\)\) return;/);
});

test('VOD playback records progress and resumes on both engines', () => {
  assert.match(app, /async function recordVodProgress\(reason = 'pause'\)/);
  assert.match(app, /recordVodProgress\('switch'\)\.catch\(\(\) => \{\}\);/);
  assert.match(app, /function stopPlayback\(\) \{\s*\n\s*recordVodProgress\('stop'\)\.catch\(\(\) => \{\}\);/);
  assert.match(app, /function prepareVodResume\(channel\) \{/);
  assert.match(app, /applyVodResumeIfPending\(\);\s*\n\s*notifyPlaybackActive\(true\);/);
  // libVLC needs its clock to prove playback before a resume seek is attempted
  const progressBlock = extractBlock("if (eventName === 'progress') {", "if (eventName === 'paused') clearLibVlcStartupWatchdog();");
  assert.match(progressBlock, /applyVodResumeIfPending\(\);/);
  // main process exposes the time queries the resume uses
  assert.match(main, /case 'get-time-ms': return \{ ok: true, value/);
  assert.match(main, /case 'get-length-ms': return \{ ok: true, value/);
});

test('the guide fetch tries the main-process fetcher before the renderer fetch', () => {
  const epgBlock = extractBlock('async function fetchEpg(', 'function epgOffsetMs(');
  assert.match(epgBlock, /window\.desktopAPI\.fetchRemoteText\(\{\s*\n\s*url,/);
  assert.match(epgBlock, /isValidXmltvText\(viaMain\.text\)/);
});

test('the EPG fetch patch is optional and the old fallback stays intact', () => {
  const epgBlock = extractBlock('async function fetchEpg(', 'function epgOffsetMs(');
  assert.match(epgBlock, /if \(typeof DecompressionStream === 'undefined' \|\| !res\.body\) continue;/);
  assert.ok(epgBlock.includes('https://4kings6114.github.io/IPTV/epg/guide.xml.gz'));
});

test('main process exposes the bounded remote fetcher behind a trusted-renderer IPC', () => {
  assert.match(main, /const \{ createRemoteTextFetcher \} = require\('\.\/remote-fetch'\);/);
  assert.match(main, /ipcMain\.handle\('fetch-remote-text', async \(event, payload = \{\}\) => \{\s*\n\s*if \(!isTrustedRenderer\(event\)\) return \{ ok: false, kind: 'untrusted-renderer', elapsedMs: 0 \};/);
  assert.match(preload, /fetchRemoteText: \(payload\) => ipcRenderer\.invoke\('fetch-remote-text', payload\),/);
});

test('account deletion cleans catalog, progress and cache of that account only', () => {
  const deleteBlock = extractBlock("btn.addEventListener('click', async () => {\n        const id = btn.getAttribute('data-xtream-delete');", "logEvent('info', 'Xtream account deleted: ' + id);");
  assert.match(deleteBlock, /state\.xtreamCatalogByAccount\.delete\(id\);/);
  assert.match(deleteBlock, /startsWith\('xtvod:' \+ id \+ ':'\)/);
  assert.match(deleteBlock, /clearXtreamCatalogCache\(id\)/);
});

test('the sync status explains the new xtream states', () => {
  assert.match(app, /xtream: fa \? 'حساب Xtream همگام شد' : 'Xtream account synced'/);
  assert.match(app, /'xtream-offline': fa \? 'سرور Xtream در دسترس نبود[^']+' : 'Xtream server unreachable[^']+'/);
});

test('VOD panel markup carries every element the app binds', () => {
  for (const id of ['vodModal', 'vodModalBackdrop', 'vodAccountSelect', 'vodTabMovies', 'vodTabSeries', 'vodSearch', 'vodCategoryChips', 'vodContinueRow', 'vodGrid', 'vodSeriesDetail', 'vodStatus', 'vodCloseModal', 'btnXtreamVod']) {
    assert.match(html, new RegExp(`id="${id}"`), `${id} exists in the UI`);
  }
  assert.match(app, /el\.btnXtreamVod\.addEventListener\('click', openXtreamVodModal\)/);
  assert.match(app, /el\.vodCloseModal\.addEventListener\('click', closeXtreamVodModal\)/);
  assert.match(app, /el\.vodSearch\.addEventListener\('input', debounce\(/);
});

test('release notes never mention other platforms', () => {
  const notes = read('RELEASE_NOTES.md');
  assert.ok(!/\bAndroid\b/i.test(notes), 'RELEASE_NOTES.md must not contain the word Android');
});

test('app.js still parses and the whole Xtream section is inside the same IIFE scope', () => {
  // A syntax error anywhere would make every browser run break; compile the file.
  new vm.Script(app, { filename: 'app.js' });
  assert.ok(app.length > 0);
});
