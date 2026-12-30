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

async function play() {
  const urlInput = $('urlInput');
  const url = urlInput ? urlInput.value.trim() : '';
  const engine = $('engineSelect') ? $('engineSelect').value : 'auto';
  if (!url) {
    setStatus('آدرس خالی است.', true);
    return;
  }
  setStatus('در حال شروع پخش…');
  try {
    const result = await invoke('play_video', { engine, url });
    setStatus(result);
    reportRect();
  } catch (e) {
    setStatus('خطا: ' + errorText(e), true);
  }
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

  if ('ResizeObserver' in window) {
    new ResizeObserver(() => reportRect()).observe($('videoHost'));
  }
  window.addEventListener('resize', reportRect);
  document.addEventListener('fullscreenchange', () => setTimeout(reportRect, 250));

  reportRect();
});
