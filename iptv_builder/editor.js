const editor = report.editor || {channels: [], favorites: [], profiles: {}, epg_urls: []};
const editorChannels = (() => {
  if (!Array.isArray(editor.packed)) return editor.channels || [];
  const srcs = editor.sources || [], exts = editor.ext || [], grps = editor.groups || [];
  return editor.packed.map(r => {
    const extIdx = r[9], flags = r[7];
    const m3u = extIdx >= 0 ? exts[extIdx] + ',' + r[10] + '\n' + r[11] + '\n' : r[10];
    const reqUrl = extIdx >= 0 ? r[11].split('|', 1)[0] : r[11];
    const grp = typeof r[12] === 'number' ? (grps[r[12]] || '') : '';
    const status = r.length > 13 ? r[13] : (typeof r[12] === 'string' ? r[12] : ((flags & 4) ? 'unchecked' : 'healthy'));
    const name = extIdx >= 0 ? r[10] : (m3u.split('\n', 1)[0].split(',').slice(1).join(',') || r[0]);
    return {
      identity: r[0],
      name: name,
      source: srcs[r[1]] || '',
      country: r[2],
      language: r[3],
      group: grp,
      resolution: r[4],
      bitrate: r[5],
      protocol: r[6],
      drm: Boolean(flags & 1),
      vod: Boolean(flags & 2),
      status: status,
      stability: r[8],
      request_url: reqUrl,
      m3u: m3u,
    };
  });
})();
const FAV_STORAGE_KEY = 'iptv_dashboard_favorites_v1';
const favoritesSet = new Set(editor.favorites || []);
const rememberBox = $('edit-remember-favs');
function loadStoredFavorites() {
  try {
    const raw = window.localStorage.getItem(FAV_STORAGE_KEY);
    if (!raw) return false;
    const arr = JSON.parse(raw);
    if (Array.isArray(arr) && arr.length <= 5000 && arr.every(v => typeof v === 'string')) {
      for (const id of arr) favoritesSet.add(id);
      return true;
    }
  } catch (e) {}
  return false;
}
function saveStoredFavorites() {
  if (!rememberBox) return;
  try {
    if (rememberBox.checked) {
      window.localStorage.setItem(FAV_STORAGE_KEY, JSON.stringify([...favoritesSet].sort()));
    } else {
      window.localStorage.removeItem(FAV_STORAGE_KEY);
    }
  } catch (e) {}
}
if (rememberBox) {
  if (loadStoredFavorites()) rememberBox.checked = true;
  rememberBox.addEventListener('change', () => { saveStoredFavorites(); updateEditor(); });
}
const extraResolutions = new Set();
let activePreferredSources = [];
let activeProtocols = [];
const iso3 = {eng: 'en', fas: 'fa', per: 'fa', fra: 'fr', fre: 'fr', deu: 'de', ger: 'de', spa: 'es', ita: 'it', rus: 'ru', tur: 'tr', ara: 'ar', por: 'pt', nld: 'nl', dut: 'nl', pol: 'pl', ukr: 'uk', ron: 'ro', rum: 'ro', ell: 'el', gre: 'el', ces: 'cs', cze: 'cs', swe: 'sv', nor: 'no', dan: 'da', fin: 'fi', hun: 'hu'};
const langCode = value => { const code = String(value || '').trim().toLowerCase(); return iso3[code] || code; };
const countryCode = value => { const code = String(value || '').trim().toLowerCase(); return code === 'gb' ? 'uk' : code; };
const safeUrl = value => { try { const u = new URL(value); return (u.protocol === 'http:' || u.protocol === 'https:') && !/[\r\n\0"]/.test(value); } catch (e) { return false; } };
const isRawIpUrl = value => {
  try {
    const h = new URL(value).hostname.replace(/^\[|\]$/g, '');
    return /^\d{1,3}(?:\.\d{1,3}){3}$/.test(h) || h.includes(':');
  } catch (e) { return false; }
};
const catalogChno = new Map();
for (const r of (report.channel_catalog || [])) {
  if (r && r.identity && r.chno && !catalogChno.has(r.identity)) catalogChno.set(r.identity, String(r.chno));
}
const extractAttr = (m3u, key) => {
  const m = String(m3u || '').match(new RegExp(key + '="([^"]*)"', 'i'));
  return m ? m[1] : '';
};
const isNot247 = name => String(name || '').toLowerCase().includes('not 24/7');
const normBaseName = name => String(name || '')
  .replace(/\s*\((?:\d{3,4}p|4k|hd|sd|uhd|fhd)\)/ig, '')
  .replace(/\s*\[[^\]]+\]/g, '')
  .toLowerCase()
  .replace(/[^\p{L}\p{N}]+/gu, '');
const cleanChannelId = value => {
  const parts = String(value || '').trim().split('@');
  let base = parts[0].trim();
  const suffix = parts.length > 1 ? parts.slice(1).join('@').trim() : '';
  const dot = base.lastIndexOf('.');
  if (dot > 0) base = base.slice(0, dot + 1) + countryCode(base.slice(dot + 1));
  return suffix && !/^(sd|hd|fhd|uhd|4k)$/i.test(suffix) ? base + '@' + suffix : base;
};
const canonicalId = value => {
  const clean = String(value || '').trim();
  return clean.toLowerCase().startsWith('id:') ? 'id:' + cleanChannelId(clean.slice(3)).toLowerCase() : 'id:' + cleanChannelId(clean).toLowerCase();
};
const selectedValues = id => {
  const el = $(id);
  return el ? [...el.selectedOptions].map(o => o.value).filter(Boolean) : [];
};
const protocolRank = p => (p === 'hls' ? 0 : p === 'dash' ? 2 : p === 'smooth' ? 3 : 1);
function sourceRank(channel, preferences) {
  for (let i = 0; i < preferences.length; i++) {
    const pref = preferences[i];
    for (const value of [channel.source || '', channel.request_url || '']) {
      try {
        const parsed = new URL(value);
        if (!pref.includes('://')) {
          if (pref.toLowerCase() === parsed.host.toLowerCase() || pref.toLowerCase() === parsed.hostname.toLowerCase()) return i;
        } else {
          const prefix = new URL(pref);
          if (parsed.protocol === prefix.protocol && parsed.host === prefix.host && parsed.pathname.startsWith(prefix.pathname)) return i;
        }
      } catch (e) {}
    }
  }
  return preferences.length;
}
function fillMulti(id, values) {
  const el = $(id);
  if (!el) return;
  for (const value of [...new Set(values.filter(Boolean))].sort()) {
    const option = node('option', value);
    option.value = value;
    el.append(option);
  }
}
function populateEditor() {
  fillMulti('edit-language', editorChannels.map(c => langCode(c.language)));
  fillMulti('edit-country', editorChannels.map(c => countryCode(c.country)));
  fillMulti('edit-group', editorChannels.map(c => c.group));
  const select = $('edit-profile');
  select.append(node('option', 'سفارشی'));
  select.options[0].value = '';
  for (const name of Object.keys(editor.profiles || {}).sort()) {
    const option = node('option', name);
    option.value = name;
    select.append(option);
  }
}
function setResolutionOption(value) {
  const select = $('edit-resolution');
  const text = String(value || 0);
  if (![...select.options].some(o => o.value === text)) {
    const option = node('option', text + 'p (پروفایل)');
    option.value = text;
    select.append(option);
    extraResolutions.add(text);
  }
  select.value = text;
}
function applyProfile() {
  const name = $('edit-profile').value;
  const profile = (editor.profiles || {})[name];
  if (!profile) { activePreferredSources = []; activeProtocols = []; updateEditor(); return; }
  $('edit-name').value = name;
  const langs = new Set((profile.languages || []).map(langCode));
  const countries = new Set((profile.countries || []).map(countryCode));
  const groups = new Set(profile.groups || []);
  for (const o of $('edit-language').options) o.selected = langs.has(o.value);
  for (const o of $('edit-country').options) o.selected = countries.has(o.value);
  if ($('edit-group')) for (const o of $('edit-group').options) o.selected = groups.has(o.value);
  setResolutionOption(profile.max_resolution || 0);
  if ($('edit-min-resolution')) $('edit-min-resolution').value = String(profile.min_resolution || 0);
  $('edit-bitrate').value = profile.max_bitrate ? Math.round(profile.max_bitrate / 1000 * 1000) / 1000 : 0;
  $('edit-unknown-quality').checked = Boolean(profile.include_unknown_resolution);
  $('edit-unknown-bitrate').checked = Boolean(profile.include_unknown_bitrate);
  $('edit-favorites-only').checked = Boolean(profile.favorites_only);
  $('edit-exclude-drm').checked = Boolean(profile.exclude_drm);
  $('edit-live-only').checked = Boolean(profile.live_only);
  $('edit-https-only').checked = Boolean(profile.https_only);
  if ($('edit-exclude-raw-ip')) $('edit-exclude-raw-ip').checked = Boolean(profile.exclude_raw_ip);
  if ($('edit-exclude-not-24-7')) $('edit-exclude-not-24-7').checked = Boolean(profile.exclude_not_24_7);
  if ($('edit-dedupe-names')) $('edit-dedupe-names').checked = Boolean(profile.dedupe_names);
  activePreferredSources = Array.isArray(profile.preferred_sources) ? [...profile.preferred_sources] : [];
  activeProtocols = Array.isArray(profile.protocols) ? [...profile.protocols] : [];
  updateEditor();
}
function editorOptions() {
  const kbps = Number($('edit-bitrate').value || 0);
  const maxBitrate = Number.isFinite(kbps) && kbps > 0 ? Math.min(1000000000, Math.round(kbps * 1000)) : 0;
  const minRes = $('edit-min-resolution') ? (Number($('edit-min-resolution').value || 0) || 0) : 0;
  const groups = selectedValues('edit-group');
  const opts = {
    languages: selectedValues('edit-language'),
    countries: selectedValues('edit-country'),
    max_resolution: Number($('edit-resolution').value || 0) || 0,
    include_unknown_resolution: $('edit-unknown-quality').checked,
    max_bitrate: maxBitrate,
    include_unknown_bitrate: $('edit-unknown-bitrate').checked,
    favorites_only: $('edit-favorites-only').checked,
    exclude_drm: $('edit-exclude-drm').checked,
    live_only: $('edit-live-only').checked,
    https_only: $('edit-https-only').checked,
    ...(activeProtocols.length ? {protocols: [...activeProtocols]} : {}),
    ...(activePreferredSources.length ? {preferred_sources: [...activePreferredSources]} : {}),
  };
  if (groups.length) opts.groups = groups;
  if (minRes > 0) opts.min_resolution = minRes;
  if ($('edit-exclude-raw-ip') && $('edit-exclude-raw-ip').checked) opts.exclude_raw_ip = true;
  if ($('edit-exclude-not-24-7') && $('edit-exclude-not-24-7').checked) opts.exclude_not_24_7 = true;
  if ($('edit-dedupe-names') && $('edit-dedupe-names').checked) opts.dedupe_names = true;
  return opts;
}
function personalSelection() {
  const options = editorOptions();
  const allowUnchecked = $('edit-unchecked').checked;
  const groups = new Map(), seen = new Set();
  const dropped = {res: new Set(), minRes: new Set(), noRes: new Set(), br: new Set(), noBr: new Set(), drm: new Set(), vod: new Set(), http: new Set(), rawIp: new Set(), not247: new Set(), proto: new Set()};
  const allowedProtos = new Set((options.protocols || []).map(p => String(p).toLowerCase()));
  const allowedGroups = new Set((options.groups || []).map(g => g.toLowerCase()));
  for (const ch of editorChannels) {
    if (ch.status === 'unchecked' && !allowUnchecked) continue;
    if (options.favorites_only && !favoritesSet.has(ch.identity)) continue;
    if (options.languages.length && !options.languages.includes(langCode(ch.language))) continue;
    if (options.countries.length && !options.countries.includes(countryCode(ch.country))) continue;
    if (allowedGroups.size && !allowedGroups.has(String(ch.group || '').toLowerCase())) continue;
    if (options.exclude_drm && ch.drm) { dropped.drm.add(ch.identity); continue; }
    if (options.live_only && ch.vod) { dropped.vod.add(ch.identity); continue; }
    if (options.https_only && !String(ch.request_url || '').toLowerCase().startsWith('https://')) { dropped.http.add(ch.identity); continue; }
    if (options.exclude_raw_ip && isRawIpUrl(ch.request_url || '')) { dropped.rawIp.add(ch.identity); continue; }
    if (options.exclude_not_24_7 && isNot247(ch.name)) { dropped.not247.add(ch.identity); continue; }
    if (allowedProtos.size && !allowedProtos.has(String(ch.protocol || '').toLowerCase())) { dropped.proto.add(ch.identity); continue; }
    if (options.max_bitrate && !ch.bitrate && !options.include_unknown_bitrate) { dropped.noBr.add(ch.identity); continue; }
    if (options.max_bitrate && ch.bitrate > options.max_bitrate) { dropped.br.add(ch.identity); continue; }
    if ((options.max_resolution || options.min_resolution) && !ch.resolution && !options.include_unknown_resolution) { dropped.noRes.add(ch.identity); continue; }
    if (options.max_resolution && ch.resolution > options.max_resolution) { dropped.res.add(ch.identity); continue; }
    if (options.min_resolution && ch.resolution && ch.resolution < options.min_resolution) { dropped.minRes.add(ch.identity); continue; }
    if (!groups.has(ch.identity)) groups.set(ch.identity, []);
    groups.get(ch.identity).push(ch);
  }
  const prefs = options.preferred_sources || [];
  let selected = [];
  for (const id of [...groups.keys()].sort()) {
    const items = groups.get(id).sort((a, b) =>
      sourceRank(a, prefs) - sourceRank(b, prefs)
      || Number(Boolean(a.drm)) - Number(Boolean(b.drm))
      || Number(Boolean(a.vod)) - Number(Boolean(b.vod))
      || (b.stability - a.stability)
      || (b.resolution - a.resolution)
      || protocolRank(a.protocol) - protocolRank(b.protocol)
      || Number(!String(a.request_url || '').toLowerCase().startsWith('https://')) - Number(!String(b.request_url || '').toLowerCase().startsWith('https://'))
      || a.m3u.localeCompare(b.m3u)
    );
    const chosen = items.find(item => !seen.has(item.m3u.split('\n').slice(-2, -1)[0]));
    if (chosen) { seen.add(chosen.m3u.split('\n').slice(-2, -1)[0]); selected.push(chosen); }
  }
  if (options.dedupe_names) {
    const seenNames = new Set();
    selected = selected.filter(ch => {
      const k = normBaseName(ch.name);
      if (!k) return true;
      if (seenNames.has(k)) return false;
      seenNames.add(k);
      return true;
    });
  }
  const kept = new Set(selected.map(item => item.identity));
  const count = set => [...set].filter(id => !kept.has(id)).length;
  return {selected, options, omitted: {res: count(dropped.res), minRes: count(dropped.minRes), noRes: count(dropped.noRes), br: count(dropped.br), noBr: count(dropped.noBr), drm: count(dropped.drm), vod: count(dropped.vod), http: count(dropped.http), rawIp: count(dropped.rawIp), not247: count(dropped.not247), proto: count(dropped.proto)}};
}
function channelChno(item, fallbackIdx) {
  return extractAttr(item.m3u, 'tvg-chno') || catalogChno.get(item.identity) || String(fallbackIdx);
}
function isHdItem(item) {
  if ((item.resolution || 0) >= 720) return true;
  if (/\b(?:2160p|1440p|1080p|720p|4k|uhd)\b/i.test(item.name || '')) return true;
  try {
    const p = new URL(item.request_url || '').pathname;
    return /(?:^|[/_.-])(?:(?:2160|1440|1080|720)(?:50|60)?p|uhd|4k)(?:$|[/_.-])/i.test(p);
  } catch (e) { return false; }
}
function safeAttr(value) {
  return String(value || '').replace(/"/g, "'").replace(/[\r\n]+/g, ' ').trim();
}
function personalPlaylist() {
  const epg = (editor.epg_urls || []).filter(safeUrl);
  const header = epg.length ? `#EXTM3U url-tvg="${epg.join(',')}"\n` : '#EXTM3U\n';
  return header + personalSelection().selected.map(item => item.m3u).join('');
}
function personalDvrPlaylist() {
  const epg = 'epg/guide.xml.gz';
  const lines = [`#EXTM3U x-tvg-url="${epg}" url-tvg="${epg}"\n`];
  const items = personalSelection().selected;
  items.forEach((item, idx) => {
    const chno = safeAttr(channelChno(item, idx + 1));
    const tvgId = safeAttr(extractAttr(item.m3u, 'tvg-id') || item.identity);
    const logo = safeAttr(extractAttr(item.m3u, 'tvg-logo'));
    const grp = safeAttr(item.group || extractAttr(item.m3u, 'group-title'));
    const urlLine = item.m3u.split('\n').slice(-2, -1)[0] || item.request_url || '';
    const attrs = [
      `channel-id="${tvgId}"`,
      `channel-number="${chno}"`,
      `tvg-chno="${chno}"`,
      `tvg-id="${tvgId}"`,
      `tvg-name="${safeAttr(item.name)}"`,
      `tvc-guide-stationid="${tvgId}"`,
    ];
    if (logo) attrs.push(`tvg-logo="${logo}"`);
    if (grp) attrs.push(`group-title="${grp}"`);
    lines.push(`#EXTINF:-1 ${attrs.join(' ')},${item.name}\n${urlLine}\n`);
  });
  return lines.join('');
}
function personalLineupJson() {
  const rows = personalSelection().selected.map((item, idx) => {
    const chno = String(channelChno(item, idx + 1));
    const urlLine = item.m3u.split('\n').slice(-2, -1)[0] || item.request_url || '';
    return {
      GuideNumber: chno,
      GuideName: item.name,
      URL: urlLine,
      HD: isHdItem(item) ? 1 : 0,
      Favorite: favoritesSet.has(item.identity) || (/^\d+$/.test(chno) && Number(chno) >= 1 && Number(chno) < 100) ? 1 : 0,
      Tags: item.group ? [item.group] : [],
      TvgId: extractAttr(item.m3u, 'tvg-id'),
    };
  });
  rows.sort((a, b) => {
    const da = /^\d+$/.test(a.GuideNumber), db = /^\d+$/.test(b.GuideNumber);
    if (da && db) return Number(a.GuideNumber) - Number(b.GuideNumber) || a.GuideName.localeCompare(b.GuideName);
    if (da !== db) return da ? -1 : 1;
    return a.GuideNumber.localeCompare(b.GuideNumber);
  });
  return JSON.stringify(rows, null, 2) + '\n';
}
function triggerDownload(filename, content, type) {
  const blob = new Blob([content], {type});
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url; a.download = filename;
  document.body.append(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
function updateEditor() {
  $('editor-error').textContent = '';
  const state = personalSelection();
  const omit = state.omitted;
  const parts = [
    `کانال‌های انتخاب‌شده: ${state.selected.length}`,
    `علاقه‌مندی‌ها: ${favoritesSet.size}`,
    editor.private_identities_omitted ? `خصوصی/حذف‌شده از ویرایشگر: ${editor.private_identities_omitted}` : '',
    omit.res ? `بالاتر از سقف کیفیت: ${omit.res}` : '',
    omit.minRes ? `پایین‌تر از کف کیفیت: ${omit.minRes}` : '',
    omit.noRes ? `کیفیت نامشخص: ${omit.noRes}` : '',
    omit.br ? `بالاتر از سقف بیت‌ریت: ${omit.br}` : '',
    omit.noBr ? `بیت‌ریت نامشخص: ${omit.noBr}` : '',
    omit.drm ? `حذف‌شده (DRM): ${omit.drm}` : '',
    omit.vod ? `حذف‌شده (VOD): ${omit.vod}` : '',
    omit.http ? `حذف‌شده (HTTP): ${omit.http}` : '',
    omit.rawIp ? `حذف‌شده (IP خام): ${omit.rawIp}` : '',
    omit.not247 ? `حذف‌شده (Not 24/7): ${omit.not247}` : '',
    omit.proto ? `حذف‌شده (پروتکل): ${omit.proto}` : '',
  ].filter(Boolean);
  $('editor-status').textContent = parts.join(' · ');
  const preview = $('editor-preview');
  if (preview) {
    preview.replaceChildren();
    const sorted = [...state.selected].sort((a, b) => {
      const fa = favoritesSet.has(a.identity) ? 0 : 1, fb = favoritesSet.has(b.identity) ? 0 : 1;
      if (fa !== fb) return fa - fb;
      const ca = Number(channelChno(a, 999999)) || 999999, cb = Number(channelChno(b, 999999)) || 999999;
      return ca - cb || a.name.localeCompare(b.name);
    });
    for (const item of sorted.slice(0, 12)) {
      const card = node('div', undefined, 'ep-item');
      const left = node('div');
      const chno = channelChno(item, '');
      const star = favoritesSet.has(item.identity) ? '★ ' : '';
      left.append(node('span', `${star}${chno ? '#' + chno + ' · ' : ''}${item.name}`));
      const meta = [item.group || '—', item.resolution ? item.resolution + 'p' : ''].filter(Boolean).join(' · ');
      left.append(node('span', meta, 'ep-meta'));
      card.append(left);
      if (isHdItem(item)) card.append(node('span', 'HD', 'badge good'));
      preview.append(card);
    }
  }
}
function favoriteButton(row) {
  const star = node('button', favoritesSet.has(row.identity) ? '★' : '☆', 'tiny');
  star.type = 'button';
  star.title = 'علاقه‌مندی شخصی در همین مرورگر';
  star.setAttribute('aria-pressed', favoritesSet.has(row.identity) ? 'true' : 'false');
  star.addEventListener('click', () => {
    if (favoritesSet.has(row.identity)) favoritesSet.delete(row.identity);
    else favoritesSet.add(row.identity);
    saveStoredFavorites();
    star.textContent = favoritesSet.has(row.identity) ? '★' : '☆';
    star.setAttribute('aria-pressed', favoritesSet.has(row.identity) ? 'true' : 'false');
    updateEditor();
    if (typeof drawGuide === 'function' && $('guide-favs-only') && $('guide-favs-only').checked) drawGuide();
  });
  return star;
}
populateEditor();
updateEditor();
$('edit-profile').addEventListener('change', applyProfile);
for (const id of ['edit-language', 'edit-country', 'edit-group', 'edit-resolution', 'edit-min-resolution', 'edit-bitrate', 'edit-unknown-quality', 'edit-unknown-bitrate', 'edit-favorites-only', 'edit-exclude-drm', 'edit-live-only', 'edit-https-only', 'edit-exclude-raw-ip', 'edit-exclude-not-24-7', 'edit-dedupe-names', 'edit-unchecked']) {
  const el = $(id);
  if (el) el.addEventListener('change', updateEditor);
}
$('download-favorites').addEventListener('click', () => triggerDownload('favorites.json', JSON.stringify({channels: [...favoritesSet].sort()}, null, 2) + '\n', 'application/json'));
$('download-profile').addEventListener('click', () => {
  const name = $('edit-name').value.trim();
  if (!/^[a-z0-9][a-z0-9-]{0,39}$/.test(name)) {
    $('editor-error').textContent = 'نام پروفایل باید فقط حروف کوچک انگلیسی، عدد و خط تیره باشد (۱ تا ۴۰ نویسه).';
    return;
  }
  const opts = editorOptions();
  if (opts.max_resolution && opts.min_resolution && opts.min_resolution > opts.max_resolution) {
    $('editor-error').textContent = 'حداقل کیفیت نمی‌تواند از حداکثر کیفیت بیشتر باشد.';
    return;
  }
  const profiles = {...(editor.profiles || {}), [name]: opts};
  triggerDownload('profiles.json', JSON.stringify({profiles}, null, 2) + '\n', 'application/json');
});
$('download-personal').addEventListener('click', () => triggerDownload('personal.m3u', personalPlaylist(), 'audio/x-mpegurl'));
if ($('download-personal-dvr')) $('download-personal-dvr').addEventListener('click', () => triggerDownload('personal-dvr.m3u', personalDvrPlaylist(), 'audio/x-mpegurl'));
if ($('download-personal-lineup')) $('download-personal-lineup').addEventListener('click', () => triggerDownload('personal-lineup.json', personalLineupJson(), 'application/json'));
$('import-favorites').addEventListener('change', async event => {
  const file = event.target.files[0];
  if (!file) return;
  if (file.size > 1048576) { $('editor-error').textContent = 'حجم فایل نباید بیش از ۱ مگابایت باشد.'; return; }
  try {
    const data = JSON.parse(await file.text());
    if (!data || !Array.isArray(data.channels) || data.channels.length > 5000 || !data.channels.every(item => typeof item === 'string' && item.trim() && item.length <= 200)) throw new Error('bad');
    for (const item of data.channels) favoritesSet.add(canonicalId(item));
    saveStoredFavorites();
    draw(); updateEditor();
  } catch (e) { $('editor-error').textContent = 'فایل favorites.json معتبر نیست.'; }
});
window.iptvEditor = {personalSelection, personalPlaylist, personalDvrPlaylist, personalLineupJson, favoritesSet, editorOptions};
