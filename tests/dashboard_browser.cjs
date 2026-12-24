'use strict';
// Optional dev-only DOM regression test; no browser network calls or server.
const assert = require('node:assert/strict');
const {execFileSync} = require('node:child_process');
const {createHash} = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const jsdomPath = fs.existsSync(path.resolve('tests/ui-qa/node_modules/jsdom'))
  ? path.resolve('tests/ui-qa/node_modules/jsdom')
  : path.resolve('.cache/ui-test/node_modules/jsdom');
const {JSDOM, VirtualConsole} = require(jsdomPath);
const payload = execFileSync('python', ['-B', '-c', `
import json
from datetime import datetime, timedelta, timezone
from iptv_builder.dashboard import render_dashboard
rows = [{'identity':f'id:channel{i}.us','name':f'Channel {i}', 'url':f'https://streams.test/{i}.m3u8','source':'https://source.test/playlist','country':'us','language':'en','group':'News','resolution':1080,'bitrate':4000000,'protocol':'hls','drm':False,'vod':False,'status':'healthy','cached':False,'epg':'covered'} for i in range(205)]
rows[0]['logo'] = 'https://logos.test/channel.png'
rows[2]['protocol'] = 'dash'; rows[2]['drm'] = True
rows[3]['vod'] = True
now = datetime.now(timezone.utc)
rows[0]['programmes'] = [{'start':(now-timedelta(minutes=5)).isoformat(),'stop':(now+timedelta(minutes=30)).isoformat(),'title':'Current programme'}]
rows[1]['name'] = '</script><img src=x onerror="window.injected=true">'
variants = [{'identity':'id:channel0.us','name':'Channel 0','country':'us','language':'en','resolution':height,'bitrate':rate,'protocol':'hls','drm':False,'vod':False,'status':'healthy','stability':10,'m3u':f'#EXTINF:-1 tvg-id="Channel0.us",Channel 0\\nhttps://streams.test/{height}.m3u8\\n'} for height,rate in [(1080,4000000),(360,800000)]]
variants.append({'identity':'id:unknown.us','name':'Unknown','country':'us','language':'en','resolution':480,'bitrate':0,'protocol':'hls','drm':False,'vod':False,'status':'healthy','stability':10,'m3u':'#EXTINF:-1 tvg-id="Unknown.us",Unknown\\nhttps://streams.test/unknown.m3u8\\n'})
variants.append({'identity':'id:drmvod.us','name':'DRM Channel','country':'us','language':'en','resolution':720,'bitrate':500000,'protocol':'dash','drm':True,'vod':True,'status':'healthy','stability':10,'m3u':'#EXTINF:-1 group-title="A, B" tvg-id="DrmVod.us",DRM Channel\\nhttps://streams.test/drm.mpd|User-Agent=Test\\n'})
report = {'site':{'simple_playlists':{'playlist-simple.m3u':{'entries':198,'omitted':7},'indian/playlist-simple.m3u':{'entries':1,'omitted':0}},'extra_formats':{'playlist.m3u8':205,'playlist-en-groups.m3u':205,'playlist-pipe.m3u':205,'playlist.xspf':205,'playlist-tvbox.txt':205,'channels.json':205,'channels.csv':205,'indian/playlist.m3u8':1,'indian/playlist-en-groups.m3u':1,'indian/channels.json':1},'epg_gaps_file':'epg/gaps.json','indian_alternatives':True,'compatible_playlists':['playlist-compatible.m3u','indian/playlist-compatible.m3u']},'segment_verification':{'enabled':True,'segment_probe_bytes':4096,'checked':12,'healthy':11,'failed':1,'replaced':1},'playback':{'enabled':True,'sampled':2,'total_channels':205,'summary':{'decoded':2,'timeout':0,'failed':0,'black':1,'frozen':0,'silent':0,'no_audio':0,'repeated_issues':1},'samples':[{'identity':'id:channel0.us','name':'Channel 0','status':'decoded','resolution':1080,'fps':50,'codecs':['aac','h264'],'bitrate':4500000,'tv_compat':'universal','probe_ms':2100,'anomalies':['black'],'issue_streak':2,'repeated_issue':True,'backup_status':'decoded','reason':'Short audio/video decode succeeded (anomalies: black)'}]},'indian_catalog':[{'identity':'id:india.in','name':'India Music','group':'Music','country':'in','language':'hi','programmes':[{'start':(now-timedelta(minutes=5)).isoformat(),'stop':(now+timedelta(minutes=30)).isoformat(),'title':'India programme'}]}],'alternatives':{'channels_with_alternative':12},'channels':205,'generated_at':'2026-11-09T00:00:00Z','last_run':{'generated_at':'2026-11-10T00:00:00Z','status':'unchanged'},'channel_catalog':rows,'editor':{'channels':variants,'favorites':[],'epg_urls':[],'profiles':{'slow':{'languages':[],'countries':[],'max_resolution':720,'max_bitrate':1000000,'exclude_drm':True,'live_only':True},'custom':{'languages':[],'countries':[],'max_resolution':540,'max_bitrate':1234567,'protocols':['hls'],'preferred_sources':['streams.test']}}},'personalization':{'profiles':{'slow':{'file':'profile-slow.m3u','channels':1}}}}
print(render_dashboard(report))
`], {encoding: 'utf8', maxBuffer: 10 * 1024 * 1024});
const errors = [], downloads = [];
const console = new VirtualConsole(); console.on('jsdomError', error => errors.push(error));
const dom = new JSDOM(payload, {runScripts: 'dangerously', url: 'https://example.test/IPTV/', virtualConsole: console,
  beforeParse(window) {
    window.URL.createObjectURL = () => 'blob:https://example.test/local';
    window.URL.revokeObjectURL = () => {};
    window.HTMLAnchorElement.prototype.click = function () { downloads.push(this.download); };
    // jsdom does not implement media playback; the preview logic only needs these to exist.
    window.HTMLMediaElement.prototype.pause = function () {};
    window.HTMLMediaElement.prototype.load = function () {};
    window.HTMLMediaElement.prototype.play = function () { return Promise.resolve(); };
    window.HTMLMediaElement.prototype.canPlayType = function () { return ''; };
  }});
const window = dom.window, document = window.document, $ = id => document.getElementById(id);
function change(id, value) { $(id).value = value; $(id).dispatchEvent(new window.Event('change')); }
function tick() { return new Promise(resolve => setTimeout(resolve, 0)); }
(async () => {
  assert.equal(errors.length, 0, errors.map(error => error.stack).join('\n'));
  assert.equal(window.injected, undefined);
  assert.equal(document.querySelectorAll('img').length, 0, 'metadata is never turned into executable markup');
  assert.equal(document.querySelectorAll('#channels tr').length, 100);
  assert.match($('channels').textContent, /Current programme/);
  assert.match($('indian-rows').textContent, /India programme/);
  assert.ok(document.querySelector('a[href="indian/playlist.m3u"]'));
  assert.match(document.querySelector('a[href="playlist-simple.m3u"]').textContent, /198.*7/);
  assert.match(document.querySelector('a[href="indian/playlist-simple.m3u"]').textContent, /1.*0/);
  assert.ok(document.querySelector('a[href="playlist-compatible.m3u"]'));
  assert.ok(document.querySelector('a[href="indian/playlist-compatible.m3u"]'));
  assert.equal(document.querySelector('a[href="playlist-alternatives-compatible.m3u"]'), null);
  for (const extra of ['gaming.m3u', 'playlist.m3u8', 'playlist-en-groups.m3u', 'playlist-pipe.m3u', 'playlist.xspf', 'playlist-tvbox.txt', 'channels.json', 'channels.csv', 'indian/playlist.m3u8', 'indian/playlist-en-groups.m3u', 'indian/channels.json']) {
    assert.ok(document.querySelector(`a[href="${extra}"]`), `missing extra download link ${extra}`);
  }
  assert.ok(document.querySelector('a[href="epg/gaps.json"]'));
  assert.match($('playback').textContent, /12 بررسی.*11 سالم.*1 ناموفق.*1 جایگزینی/);
  assert.match($('playback').textContent, /2 سالم/);
  assert.match($('playback').textContent, /1080p · 50fps · aac\+h264 · 4\.5 Mbps/);
  assert.match($('playback').textContent, /صفحه سیاه/);
  assert.match($('playback').textContent, /تکراری ×2/);
  assert.match($('playback').textContent, /بکاپ: decoded/);
  assert.match($('channels').textContent, /DRM/);
  assert.match($('channels').textContent, /VOD/);
  change('protocol', 'dash');
  assert.equal(document.querySelectorAll('#channels tr').length, 1);
  change('protocol', '');
  $('filter-no-drm').checked = true; $('filter-no-drm').dispatchEvent(new window.Event('change'));
  assert.match($('count').textContent, /204 از 205/);
  $('filter-live-only').checked = true; $('filter-live-only').dispatchEvent(new window.Event('change'));
  assert.match($('count').textContent, /203 از 205/);
  $('filter-no-drm').checked = false; $('filter-live-only').checked = false;
  $('filter-live-only').dispatchEvent(new window.Event('change'));
  $('indian-search').value='nothing'; $('indian-search').dispatchEvent(new window.Event('input'));
  assert.match($('indian-count').textContent, /0 از 1/);
  $('show-logos').checked=true; $('show-logos').dispatchEvent(new window.Event('change'));
  assert.equal(document.querySelectorAll('#channels img').length,1);
  $('show-logos').checked=false; $('show-logos').dispatchEvent(new window.Event('change'));
  assert.equal(document.querySelectorAll('#channels img').length,0);
  $('next').click(); assert.equal($('page').textContent, '2 / 3');
  $('search').value = 'Channel 120'; $('search').dispatchEvent(new window.Event('input'));
  assert.equal(document.querySelectorAll('#channels tr').length, 1);
  assert.match($('count').textContent, /1 از 205/);
  $('search').value = ''; $('search').dispatchEvent(new window.Event('input'));
  change('country', 'us'); assert.equal(document.querySelectorAll('#channels tr').length, 100);
  assert.ok(document.querySelector('a[href="profile-slow.m3u"]'), 'managed profile download link works');
  assert.match(document.querySelector('a[href="playlist-alternatives.m3u"]').textContent, /12/);
  assert.notEqual($('published').textContent, $('last-run').textContent);
  assert.ok(payload.includes('"packed":[['), 'editor rows are packed inside index.html');
  assert.deepEqual([...$('edit-resolution').options].map(o => o.value), ['0', '2160', '1080', '720', '480', '360']);
  assert.equal(window.iptvEditor.personalSelection().selected.length, 3);
  assert.match(window.iptvEditor.personalPlaylist(), /group-title="A, B" tvg-id="DrmVod\.us",DRM Channel\nhttps:\/\/streams\.test\/drm\.mpd\|User-Agent=Test\n/);
  $('edit-exclude-drm').checked = true; $('edit-exclude-drm').dispatchEvent(new window.Event('change'));
  assert.equal(window.iptvEditor.personalSelection().selected.length, 2);
  $('edit-exclude-drm').checked = false; $('edit-exclude-drm').dispatchEvent(new window.Event('change'));
  change('edit-profile', 'slow');
  assert.equal($('edit-exclude-drm').checked, true);
  assert.equal($('edit-live-only').checked, true);
  let list = window.iptvEditor.personalPlaylist();
  assert.match(list, /360\.m3u8/); assert.doesNotMatch(list, /1080\.m3u8|unknown\.m3u8|drm\.mpd/);
  assert.equal(window.iptvEditor.personalSelection().selected.length, 1);
  $('edit-unknown-bitrate').checked = true; $('edit-unknown-bitrate').dispatchEvent(new window.Event('change'));
  assert.match(window.iptvEditor.personalPlaylist(), /unknown\.m3u8/);
  document.querySelector('#channels button[aria-pressed]').click();
  assert.equal(window.iptvEditor.favoritesSet.size, 1);
  $('edit-favorites-only').checked = true; $('edit-favorites-only').dispatchEvent(new window.Event('change'));
  assert.equal(window.iptvEditor.personalSelection().selected.length, 1);
  $('download-personal').click(); $('download-favorites').click(); $('download-profile').click();
  assert.deepEqual(downloads, ['personal.m3u', 'favorites.json', 'profiles.json']);
  $('edit-name').value = '../../bad'; $('download-profile').click();
  assert.equal(downloads.length, 3); assert.ok($('editor-error').textContent);
  change('edit-profile', 'custom');
  assert.equal(window.iptvEditor.editorOptions().max_resolution, 540);
  assert.equal(window.iptvEditor.editorOptions().max_bitrate, 1234567);
  assert.deepEqual([...window.iptvEditor.editorOptions().protocols], ['hls']);
  assert.deepEqual([...window.iptvEditor.editorOptions().preferred_sources], ['streams.test']);
  assert.equal(window.iptvEditor.editorOptions().https_only, false);
  $('edit-https-only').checked = true; $('edit-https-only').dispatchEvent(new window.Event('change'));
  assert.equal(window.iptvEditor.editorOptions().https_only, true);
  $('edit-https-only').checked = false; $('edit-https-only').dispatchEvent(new window.Event('change'));
  $('download-profile').click();
  assert.deepEqual([...window.iptvEditor.editorOptions().preferred_sources], ['streams.test']);
  const file = {size: 32, text: async () => JSON.stringify({channels: ['Channel0.gb@HD', 'Local.us@East']})};
  Object.defineProperty($('import-favorites'), 'files', {configurable: true, value: [file]});
  $('import-favorites').dispatchEvent(new window.Event('change')); await tick();
  assert.ok(window.iptvEditor.favoritesSet.has('id:channel0.uk'));
  assert.ok(window.iptvEditor.favoritesSet.has('id:local.us@east'));
  const before = window.iptvEditor.favoritesSet.size;
  Object.defineProperty($('import-favorites'), 'files', {configurable: true, value: [{size: 1048577}]});
  $('import-favorites').dispatchEvent(new window.Event('change')); await tick();
  assert.equal(window.iptvEditor.favoritesSet.size, before);
  assert.ok($('editor-error').textContent);
  const script = payload.split('<script>')[1].split('</script>')[0];
  const hash = createHash('sha256').update(script).digest('base64');
  assert.ok(payload.includes(`script-src 'sha256-${hash}'`));
  // Verify new UX upgrades: theme toggle, offline SVG QR dialog, TV Guide panel, sorting, group editor, localStorage opt-in.
  assert.ok($('app-setup-guide'));
  assert.ok(document.querySelector('a[href="guide.html"]'), 'full Persian user guide linked from dashboard');
  assert.match($('guide-grid').textContent, /Current programme/);
  assert.match($('guide-grid').textContent, /India programme/);
  $('theme-toggle').click();
  assert.ok(['light', 'dark'].includes(document.documentElement.getAttribute('data-theme')));
  const qrBtn = document.querySelector('#downloads button[title="نمایش کد QR"]');
  assert.ok(qrBtn, 'QR button rendered next to download link');
  qrBtn.click();
  assert.ok(document.querySelector('#qr-box svg path'), 'offline SVG QR path generated');
  document.querySelector('button.sort-btn[data-sort="name"]').click();
  assert.equal(document.querySelector('button.sort-btn[data-sort="name"]').parentElement.getAttribute('aria-sort'), 'ascending');
  $('edit-remember-favs').checked = true;
  $('edit-remember-favs').dispatchEvent(new window.Event('change'));
  assert.ok(window.localStorage.getItem('iptv_dashboard_favorites_v1'));
  $('edit-remember-favs').checked = false;
  $('edit-remember-favs').dispatchEvent(new window.Event('change'));
  assert.equal(window.localStorage.getItem('iptv_dashboard_favorites_v1'), null);
  // Verify Phase 2 UX additions: #guide-favs-only, #editor-preview, personal-dvr.m3u, personal-lineup.json.
  assert.ok($('editor-preview'), 'editor preview container rendered');
  assert.ok($('guide-favs-only'), 'guide favorites toggle rendered');
  $('guide-favs-only').checked = true;
  $('guide-favs-only').dispatchEvent(new window.Event('change'));
  $('guide-favs-only').checked = false;
  $('guide-favs-only').dispatchEvent(new window.Event('change'));
  const dvrText = window.iptvEditor.personalDvrPlaylist();
  assert.ok(dvrText.startsWith('#EXTM3U x-tvg-url="epg/guide.xml.gz"'));
  const lineupRows = JSON.parse(window.iptvEditor.personalLineupJson());
  assert.ok(Array.isArray(lineupRows));
  const dlBefore = downloads.length;
  $('download-personal-dvr').click();
  $('download-personal-lineup').click();
  assert.deepEqual(downloads.slice(dlBefore), ['personal-dvr.m3u', 'personal-lineup.json']);
  // Opt-in playback preview: guards, honest labels, no autoplay, clean stop.
  assert.ok($('player-dialog'), 'player dialog rendered');
  assert.ok($('detail-preview'), 'detail preview button rendered');
  const video = $('player-video');
  assert.ok(video, 'video element rendered');
  assert.equal(video.hasAttribute('autoplay'), false, 'preview is never automatic');
  assert.equal(video.getAttribute('preload'), 'none');
  assert.equal(video.getAttribute('playsinline'), '');
  assert.match(document.querySelector('.notice').textContent, /پیش‌نمایش پخش فقط با کلیک صریح شما/);
  assert.match($('guide-grid').textContent, /Current programme/);
  const guidePreviewButtons = document.querySelectorAll('#guide-grid button[title]');
  assert.ok(guidePreviewButtons.length >= 1, 'guide card offers opt-in preview button');
  // Guards called directly (classic script top-level functions are on window).
  window.openPreview({name: 'No URL', url: ''});
  assert.notEqual($('player-status').textContent, 'در حال آماده‌سازی…', 'empty url never starts');
  window.openPreview({name: 'DRM Channel', url: 'https://streams.test/drm.mpd', drm: true});
  assert.match($('player-status').textContent, /DRM دارد/);
  window.openPreview({name: 'Channel 0', chno: 1, url: 'https://streams.test/0.m3u8', drm: false, protocol: 'hls'});
  assert.match($('player-title').textContent, /Channel 0/);
  assert.match($('player-status').textContent, /در حال آماده‌سازی|در حال بارگیری/);
  assert.equal(video.hasAttribute('src'), false, 'no direct src while the lazy player loads');
  assert.ok(document.querySelector('script[src="hls.min.js"]'), 'hls.js requested same-origin only after the click');
  $('player-stop').click();
  assert.match($('player-status').textContent, /پخش متوقف شد/);
  assert.equal(video.hasAttribute('src'), false);
  $('close-player').click();
  assert.equal(video.hasAttribute('src'), false);
  assert.equal(errors.length, 0, errors.map(error => error.stack).join('\n'));
  process.stdout.write('Dashboard DOM, filtering, pagination, local favorites/profile/M3U downloads, QR, theme, guide, sorting, cap semantics, import limits, injection, CSP hash and opt-in preview: PASS\n');
  window.close();
})().catch(error => { process.stderr.write(error.stack + '\n'); window.close(); process.exitCode = 1; });
