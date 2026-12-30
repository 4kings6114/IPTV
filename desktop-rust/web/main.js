'use strict';

// Tauri v2 IPC without a bundler: prefer the global bridge
// (app.withGlobalTauri = true), fall back to the internal bridge.
async function invoke(cmd, args) {
  const tauri = window.__TAURI__;
  if (tauri && tauri.core && typeof tauri.core.invoke === 'function') {
    return tauri.core.invoke(cmd, args || {});
  }
  if (window.__TAURI_INTERNALS__ && typeof window.__TAURI_INTERNALS__.invoke === 'function') {
    return window.__TAURI_INTERNALS__.invoke(cmd, args || {});
  }
  throw new Error('Tauri IPC bridge unavailable');
}

const $ = (id) => document.getElementById(id);

function setStatus(text, isError) {
  const el = $('status');
  if (!el) return;
  el.textContent = text;
  el.classList.toggle('error', !!isError);
}

function setSourceStatus(text, isError) {
  const el = $('sourceStatus');
  if (!el) return;
  el.textContent = text;
  el.classList.toggle('error', !!isError);
}

function errorText(e) {
  return String(e && e.message ? e.message : e);
}

// The native video child window must exactly cover this placeholder.
// Report its physical rectangle whenever layout, window size or
// fullscreen state changes. The Rust side also re-asserts the rect on a
// side thread, so a missed report can never leave the surface misplaced.
async function reportRect() {
  const el = $('videoHost');
  if (!el) return;
  const r = el.getBoundingClientRect();
  const dpr = window.devicePixelRatio || 1;
  try {
    await invoke('set_video_rect', {
      x: Math.round(r.left * dpr),
      y: Math.round(r.top * dpr),
      width: Math.round(r.width * dpr),
      height: Math.round(r.height * dpr),
    });
  } catch (e) {
    // Surface not ready yet (early load); the sync thread will apply the
    // default rect and the next report will correct it.
  }
}

// ---------------------------------------------------------------------------
// Playback
// ---------------------------------------------------------------------------

let activeUrl = '';

function markActiveRow(url) {
  activeUrl = url;
  document.querySelectorAll('.channel-row').forEach((el) => {
    el.classList.toggle('active', el.title === url);
  });
}

// Plays a URL with the toolbar engine selection. In "auto" mode a
// remembered per-channel engine (stored Rust-side) wins; an explicit
// choice is remembered for next time the channel is picked.
async function playUrl(url, headers, channelName) {
  if (!url) {
    setStatus('آدرس خالی است.', true);
    return;
  }
  const select = $('engineSelect') ? $('engineSelect').value : 'auto';
  setStatus('در حال شروع پخش…');
  try {
    let engine = select;
    if (engine === 'auto') {
      const remembered = await invoke('channel_engine', { url });
      if (remembered) engine = remembered;
    }
    const result = await invoke('play_video', {
      engine,
      url,
      headers: headers || [],
    });
    if (select !== 'auto') {
      try {
        await invoke('channel_engine_remember', { url, engine: select });
      } catch (e) {
        // Engine memory is best-effort; playback itself already succeeded.
      }
    }
    setStatus((channelName ? channelName + ' — ' : '') + result);
    markActiveRow(url);
    reportRect();
  } catch (e) {
    setStatus('خطا: ' + errorText(e), true);
  }
}

async function play() {
  const urlInput = $('urlInput');
  const url = urlInput ? urlInput.value.trim() : '';
  await playUrl(url, [], null);
}

async function switchEngine() {
  setStatus('در حال تعویض موتور…');
  try {
    const result = await invoke('switch_engine', {});
    setStatus(result);
    reportRect();
  } catch (e) {
    setStatus('خطا: ' + errorText(e), true);
  }
}

async function stop() {
  try {
    await invoke('stop_video', {});
    setStatus('متوقف شد.');
  } catch (e) {
    setStatus('خطا: ' + errorText(e), true);
  }
}

// ---------------------------------------------------------------------------
// Playlist library
// ---------------------------------------------------------------------------

async function loadPlaylist(manual) {
  const sourceInput = $('sourceInput');
  const source = sourceInput ? sourceInput.value.trim() : '';
  if (!source) {
    setSourceStatus('آدرس پلی‌لیست خالی است.', true);
    return;
  }
  setSourceStatus('در حال بارگذاری پلی‌لیست…');
  try {
    const summary = await invoke('load_playlist', { source });
    const groupSelect = $('groupSelect');
    groupSelect.innerHTML = '';
    const allOpt = document.createElement('option');
    allOpt.value = '';
    allOpt.textContent = 'همه گروه‌ها (' + summary.total + ')';
    groupSelect.appendChild(allOpt);
    for (const pair of summary.groups || []) {
      const opt = document.createElement('option');
      opt.value = pair[0];
      opt.textContent = (pair[0] || 'بدون گروه') + ' (' + pair[1] + ')';
      groupSelect.appendChild(opt);
    }
    groupSelect.value = '';
    setSourceStatus(
      'بارگذاری شد: ' + summary.total + ' کانال' +
      (summary.groups ? ' در ' + summary.groups.length + ' گروه' : '') + '.'
    );
    await refreshList();
  } catch (e) {
    setSourceStatus('خطا در بارگذاری پلی‌لیست: ' + errorText(e), true);
    if (manual) setStatus('خطا در بارگذاری پلی‌لیست: ' + errorText(e), true);
  }
}

async function refreshList() {
  const groupSelect = $('groupSelect');
  const searchInput = $('searchInput');
  const group = groupSelect ? groupSelect.value : '';
  const query = searchInput ? searchInput.value : '';
  try {
    const channels = await invoke('list_channels', { group, query });
    renderChannels(channels || []);
  } catch (e) {
    setSourceStatus('خطا در نمایش کانال‌ها: ' + errorText(e), true);
  }
}

function renderChannels(channels) {
  const list = $('channelList');
  if (!list) return;
  list.innerHTML = '';
  if (!channels.length) {
    const empty = document.createElement('div');
    empty.className = 'list-empty';
    empty.textContent = 'کانالی پیدا نشد. عبارت جستجو یا گروه انتخاب‌شده را تغییر بده.';
    list.appendChild(empty);
    return;
  }
  let lastGroup = null;
  for (const ch of channels) {
    if (ch.group !== lastGroup) {
      lastGroup = ch.group;
      const head = document.createElement('div');
      head.className = 'group-head';
      head.textContent = ch.group || 'بدون گروه';
      list.appendChild(head);
    }
    const row = document.createElement('div');
    row.className = 'channel-row' + (ch.url === activeUrl ? ' active' : '');
    row.title = ch.url;
    const nameEl = document.createElement('div');
    nameEl.textContent = ch.name || ch.url;
    row.appendChild(nameEl);
    row.addEventListener('click', () => playUrl(ch.url, ch.headers || [], ch.name));
    list.appendChild(row);
  }
}

// ---------------------------------------------------------------------------
// Wiring
// ---------------------------------------------------------------------------

document.addEventListener('DOMContentLoaded', () => {
  $('playBtn').addEventListener('click', play);
  $('switchBtn').addEventListener('click', switchEngine);
  $('stopBtn').addEventListener('click', stop);

  $('fsBtn').addEventListener('click', async () => {
    try {
      if (document.fullscreenElement) {
        await document.exitFullscreen();
      } else {
        await $('stage').requestFullscreen();
      }
    } catch (e) {
      setStatus('تمام‌صفحه در دسترس نیست: ' + errorText(e), true);
    }
  });

  document.querySelectorAll('[data-url]').forEach((btn) => {
    btn.addEventListener('click', () => {
      $('urlInput').value = btn.dataset.url;
      play();
    });
  });

  $('urlInput').addEventListener('keydown', (e) => {
    if (e.key === 'Enter') play();
  });

  // Playlist bar
  $('loadBtn').addEventListener('click', () => loadPlaylist(true));
  $('sourceInput').addEventListener('keydown', (e) => {
    if (e.key === 'Enter') loadPlaylist(true);
  });

  // Library filters (search debounced so typing never floods IPC)
  let searchTimer = null;
  $('searchInput').addEventListener('input', () => {
    clearTimeout(searchTimer);
    searchTimer = setTimeout(refreshList, 250);
  });
  $('groupSelect').addEventListener('change', refreshList);

  if ('ResizeObserver' in window) {
    new ResizeObserver(() => reportRect()).observe($('videoHost'));
  }
  window.addEventListener('resize', reportRect);
  document.addEventListener('fullscreenchange', () => setTimeout(reportRect, 250));

  reportRect();

  // Restore the last playlist source from persisted settings, if any.
  (async () => {
    try {
      const view = await invoke('settings_view', {});
      if (view && view.last_source) {
        $('sourceInput').value = view.last_source;
        loadPlaylist(false);
      }
    } catch (e) {
      // First run (no settings file yet) - nothing to restore.
    }
  })();
});
