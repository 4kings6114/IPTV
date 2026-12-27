const { app, BrowserWindow, ipcMain, dialog, shell, session, Menu, Tray, nativeImage, powerSaveBlocker, net } = require('electron');
const dns = require('dns');
const path = require('path');
const fs = require('fs');
const { spawn } = require('child_process');
const https = require('https');
const crypto = require('crypto');
const zlib = require('zlib');
const { Transform } = require('stream');
const { pipeline } = require('stream/promises');
const { createRepositoryFetcher } = require('./repository-fetch');
const fetchRepositoryFile = createRepositoryFetcher({ fetchImpl: (url, options) => net.fetch(url, options) });
const { createRemoteTextFetcher } = require('./remote-fetch');
const fetchRemoteText = createRemoteTextFetcher({ fetchImpl: (url, options) => net.fetch(url, options) }).fetchRemoteText;
const { createStreamRecorder } = require('./stream-recorder');
const streamRecorder = createStreamRecorder({ fetchImpl: (url, options) => net.fetch(url, options) });

let mainWindow = null;
let tray = null;
let isQuitting = false;
let activeStreamHeaders = {
  byHost: {},
  defaultUa: '',
  defaultReferer: '',
  defaultOrigin: '',
};
let libVlcPlayer = null;
let libVlcStatus = { available: false, reason: 'not-initialized' };
let libVlcStatusRevision = 0;
let libVlcIsPlaying = false;
let libVlcPlayerPromise = null;
let libVlcSurfaceVisible = false;
let libVlcProgressReported = false;
let libVlcRequestId = 0;
let libVlcActiveAttemptId = '';
let libVlcRequestedAttemptId = '';
let libVlcEventBinding = null;

const LIBVLC_PLAYBACK_EVENTS = ['playing', 'paused', 'stopped', 'buffering', 'error', 'endReached'];

const MEDIA_EXT_RE = /\.(m3u8?|ts|m4s|mp4|mkv|aac|mp3|vtt|key)(\?|#|$)/i;

function isMediaRequest(details) {
  if (!details || !details.url) return false;
  const url = details.url;
  if (MEDIA_EXT_RE.test(url)) return true;
  const type = details.resourceType;
  return type === 'media' || type === 'xhr' || type === 'fetch' || type === 'other';
}

function hostOf(url) {
  try { return new URL(url).hostname.toLowerCase(); } catch { return ''; }
}

function applyHeaderRules(details) {
  const requestHeaders = { ...details.requestHeaders };
  const host = hostOf(details.url);
  const rule = activeStreamHeaders.byHost[host] || null;

  // Never send source-specific headers to unrelated hosts (including redirects/CDNs).
  const ua = rule ? rule.ua : '';
  const referer = rule ? rule.referer : '';
  const origin = rule ? rule.origin : '';

  if (ua) requestHeaders['User-Agent'] = ua;
  if (referer) {
    requestHeaders['Referer'] = referer;
    requestHeaders['Referrer'] = referer;
  }
  if (origin) requestHeaders['Origin'] = origin;

  if (isMediaRequest(details)) {
    if (!requestHeaders['Accept'] || requestHeaders['Accept'] === '*/*') {
      requestHeaders['Accept'] = '*/*';
    }
  }

  return { requestHeaders };
}

function installHeaderInterceptor() {
  const ses = session.defaultSession;
  if (!ses) return;
  try { ses.webRequest.onBeforeSendHeaders(null); } catch (_) { /* noop */ }

  const filter = { urls: ['*://*/*'] };
  ses.webRequest.onBeforeSendHeaders(filter, (details, callback) => {
    try {
      callback(applyHeaderRules(details));
    } catch (e) {
      callback({ requestHeaders: details.requestHeaders });
    }
  });
}

function createTray() {
  if (tray) return tray;
  const iconPath = path.join(__dirname, 'assets', 'icon.png');
  let img = nativeImage.createFromPath(iconPath);
  if (img.isEmpty()) img = nativeImage.createEmpty();
  tray = new Tray(img.resize({ width: 16, height: 16 }));
  tray.setToolTip('4Kings TV');
  const contextMenu = Menu.buildFromTemplate([
    { label: 'Show 4Kings TV', click: () => { if (mainWindow) { mainWindow.show(); mainWindow.focus(); } } },
    { label: 'Play/Pause', click: () => { if (mainWindow) mainWindow.webContents.send('tray-command', 'toggle-play'); } },
    { label: 'Next channel', click: () => { if (mainWindow) mainWindow.webContents.send('tray-command', 'next'); } },
    { label: 'Previous channel', click: () => { if (mainWindow) mainWindow.webContents.send('tray-command', 'prev'); } },
    { type: 'separator' },
    { label: 'Quit', click: () => { isQuitting = true; app.quit(); } },
  ]);
  tray.setContextMenu(contextMenu);
  tray.on('double-click', () => {
    if (!mainWindow) return;
    if (mainWindow.isVisible()) mainWindow.focus();
    else mainWindow.show();
  });
  return tray;
}

function libVlcStatusSnapshot() {
  return {
    ...libVlcStatus,
    playing: libVlcIsPlaying,
    attemptId: libVlcActiveAttemptId,
    revision: libVlcStatusRevision,
  };
}

function publishLibVlcStatus() {
  libVlcStatusRevision++;
  if (mainWindow && !mainWindow.isDestroyed()) {
    mainWindow.webContents.send('libvlc-engine-status', libVlcStatusSnapshot());
  }
}

function unbindLibVlcEvents(preserveRequestedAttempt = false) {
  const binding = libVlcEventBinding;
  libVlcEventBinding = null;
  libVlcActiveAttemptId = '';
  if (!preserveRequestedAttempt) libVlcRequestedAttemptId = '';
  if (binding) {
    for (const { eventName, listener } of binding.listeners) {
      try { binding.player.removeListener(eventName, listener); } catch (_) { /* player may be destroyed */ }
    }
  }
}

function bindLibVlcEvents(player, attemptId) {
  // A new play records its requested id before initialization. Keep that id
  // while removing the previous binding; bind below installs the new one.
  unbindLibVlcEvents(true);
  const id = String(attemptId || '');
  const binding = { player, listeners: [] };
  libVlcEventBinding = binding;
  libVlcActiveAttemptId = id;
  libVlcRequestedAttemptId = id;

  // Use the named events, rather than the addon's generic `event` event. VlcPlayer
  // suppresses endReached during source changes on the named event; the generic
  // event would bypass that grace period and could fail over a replacement stream.
  for (const eventName of [...LIBVLC_PLAYBACK_EVENTS, 'timeChanged']) {
    const listener = () => {
      if (libVlcEventBinding !== binding || libVlcActiveAttemptId !== id || libVlcRequestedAttemptId !== id) return;
      if (eventName === 'timeChanged') {
        if (libVlcProgressReported) return;
        libVlcProgressReported = true;
        if (mainWindow && !mainWindow.isDestroyed()) {
          mainWindow.webContents.send('libvlc-playback-event', { event: 'progress', attemptId: id });
        }
        return;
      }
      if (eventName === 'playing') libVlcIsPlaying = true;
      if (['paused', 'stopped', 'error', 'endReached'].includes(eventName)) libVlcIsPlaying = false;
      if (mainWindow && !mainWindow.isDestroyed()) {
        mainWindow.webContents.send('libvlc-playback-event', { event: eventName, attemptId: id });
      }
      publishLibVlcStatus();
    };
    binding.listeners.push({ eventName, listener });
    player.on(eventName, listener);
  }
}

function resolveLibVlcDirectory() {
  const bundledDirectory = app.isPackaged
    ? path.join(process.resourcesPath, 'vlc')
    : path.join(__dirname, 'vendor', 'vlc');
  const hasRuntime = (directory) => !!directory &&
    fs.existsSync(path.join(directory, 'libvlc.dll')) &&
    fs.existsSync(path.join(directory, 'plugins'));

  if (hasRuntime(bundledDirectory)) return { directory: bundledDirectory, bundled: true };
  // Development-only convenience. Packaged applications never depend on a separate VLC install.
  if (!app.isPackaged) {
    try {
      const { probeDefaultVlcDir } = require('electron-vlc-player');
      const detected = probeDefaultVlcDir();
      if (hasRuntime(detected)) return { directory: detected, bundled: false };
    } catch (_) { /* optional during development */ }
  }
  return null;
}

// Loading libVLC blocks the main process for seconds, so start-up only checks that the runtime is there.
function detectLibVlcRuntime() {
  if (libVlcPlayer) return;
  const runtime = resolveLibVlcDirectory();
  libVlcStatus = runtime
    ? { available: true, bundled: runtime.bundled, reason: '' }
    : { available: false, reason: app.isPackaged ? 'runtime-not-bundled' : 'runtime-not-found' };
  publishLibVlcStatus();
}

// libVLC draws into a native child window that sits above the whole page: it hides HTML video and
// takes every click in its area. Keep it hidden unless the page says the libVLC picture is on show.
function applyLibVlcSurfaceVisibility() {
  if (!libVlcPlayer || !libVlcPlayer.isEmbedded()) return;
  const { getBinding } = require('electron-vlc-player/dist/native');
  getBinding().setPlayerWindowVisible(libVlcPlayer.playerId, libVlcSurfaceVisible);
  if (libVlcSurfaceVisible) libVlcPlayer.notifyLayoutChange();
}

function setLibVlcSurfaceVisible(visible) {
  if (libVlcSurfaceVisible === visible) return;
  libVlcSurfaceVisible = visible;
  applyLibVlcSurfaceVisibility();
}

function ensureLibVlcPlayer() {
  if (libVlcPlayer) return Promise.resolve(libVlcPlayer);
  if (!libVlcPlayerPromise) {
    libVlcPlayerPromise = createLibVlcPlayer().finally(() => { libVlcPlayerPromise = null; });
  }
  return libVlcPlayerPromise;
}

async function createLibVlcPlayer() {
  const runtime = resolveLibVlcDirectory();
  if (!runtime || !mainWindow || mainWindow.isDestroyed()) return null;
  let player = null;
  try {
    const { VlcPlayer } = require('electron-vlc-player');
    player = new VlcPlayer({
      window: mainWindow,
      container: '#playerVideoWrap',
      vlcDir: runtime.directory,
      controls: false,
      autoAdvancePlaylist: false,
      hardwareAcceleration: 'any',
      locale: 'en',
    });
    await player.embed();
    if (isQuitting || !mainWindow || mainWindow.isDestroyed()) {
      player.destroy();
      return null;
    }
    libVlcPlayer = player;
    applyLibVlcSurfaceVisibility();

    // Each source gets its own forwarding listener in libvlc-play. Removing the
    // previous listener prevents an old source's late events from being tagged
    // as the new channel or engine attempt.
    return player;
  } catch (error) {
    unbindLibVlcEvents();
    try { if (player) player.destroy(); } catch (_) { /* best effort */ }
    libVlcPlayer = null;
    libVlcIsPlaying = false;
    libVlcStatus = { available: false, reason: 'initialization-failed' };
    publishLibVlcStatus();
    console.warn('[libVLC] Embedded engine initialization failed:', String(error && error.message || error));
    return null;
  }
}

function stopLibVlcPlayback(preserveRequestedAttempt = false) {
  if (!preserveRequestedAttempt) {
    libVlcRequestId++;
    libVlcRequestedAttemptId = '';
  }
  libVlcIsPlaying = false;
  unbindLibVlcEvents(preserveRequestedAttempt);
  setLibVlcSurfaceVisible(false);
  if (libVlcPlayer) libVlcPlayer.stop();
  publishLibVlcStatus();
}

function createWindow() {
  mainWindow = new BrowserWindow({
    width: 1500,
    height: 940,
    minWidth: 1100,
    minHeight: 700,
    backgroundColor: '#0a0a1a',
    title: '4Kings TV',
    icon: path.join(__dirname, 'assets', 'icon.png'),
    autoHideMenuBar: true,
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true,
      webSecurity: true,
      backgroundThrottling: true,
    },
    show: false,
  });

  mainWindow.once('ready-to-show', () => {
    try { mainWindow.maximize(); } catch (_) {}
    mainWindow.show();
  });
  mainWindow.loadFile(path.join(__dirname, 'renderer', 'index.html'));
  mainWindow.webContents.on('did-finish-load', detectLibVlcRuntime);
  // A reloaded or crashed page no longer controls the native video window.
  const releaseLibVlc = () => {
    try { stopLibVlcPlayback(); } catch (_) { /* best effort */ }
  };
  mainWindow.webContents.on('did-start-loading', releaseLibVlc);
  mainWindow.webContents.on('render-process-gone', releaseLibVlc);

  mainWindow.webContents.setWindowOpenHandler(({ url }) => {
    if (/^https?:\/\//i.test(url)) shell.openExternal(url);
    return { action: 'deny' };
  });

  mainWindow.on('close', () => {
    // User requested: closing the window should fully exit the app.
    isQuitting = true;
  });

  mainWindow.on('closed', () => { mainWindow = null; });
}

// A second copy would share the same profile folder, where Chromium locks storage,
// so its settings would not be saved. Focus the running window instead.
const hasSingleInstanceLock = app.requestSingleInstanceLock();
if (!hasSingleInstanceLock) app.quit();
app.on('second-instance', () => {
  if (!mainWindow || mainWindow.isDestroyed()) return;
  if (mainWindow.isMinimized()) mainWindow.restore();
  mainWindow.show();
  mainWindow.focus();
});

app.whenReady().then(() => {
  if (!hasSingleInstanceLock) return;
  try {
    session.defaultSession.setUserAgent(
      `Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 4KingsTV/${app.getVersion()}`
    );
  } catch (_) { /* noop */ }

  // Permissions (voice search / fullscreen)
  try {
    session.defaultSession.setPermissionRequestHandler((_wc, permission, callback) => {
      const allowed = ['media', 'microphone', 'audioCapture', 'fullscreen', 'notifications', 'clipboard-read', 'clipboard-sanitized-write'];
      callback(allowed.includes(permission));
    });
    session.defaultSession.setPermissionCheckHandler((_wc, permission) => {
      const allowed = ['media', 'microphone', 'audioCapture', 'fullscreen', 'notifications', 'clipboard-read', 'clipboard-sanitized-write'];
      return allowed.includes(permission);
    });
  } catch (_) {}

  installHeaderInterceptor();
  createWindow();
  try { createTray(); } catch (_) { /* tray may fail in some envs */ }

  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) createWindow();
    else if (mainWindow) mainWindow.show();
  });
});

app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') app.quit();
});

app.on('before-quit', () => {
  isQuitting = true;
  unbindLibVlcEvents();
  try { if (libVlcPlayer) libVlcPlayer.destroy(); } catch (_) { /* best effort */ }
  libVlcPlayer = null;
  libVlcIsPlaying = false;
});

ipcMain.handle('set-stream-headers', (event, payload) => {
  if (!isTrustedRenderer(event)) return { ok: false, error: 'Untrusted renderer.' };
  const next = { byHost: {}, defaultUa: '', defaultReferer: '', defaultOrigin: '' };
  if (payload && Array.isArray(payload.rules)) {
    for (const rule of payload.rules.slice(0, 64)) {
      if (!rule || typeof rule !== 'object') continue;
      const host = cleanHeaderHost(rule.host);
      if (!host) continue;
      next.byHost[host] = {
        ua: cleanStreamHeaderValue(rule.ua, 512),
        referer: cleanHeaderUrl(rule.referer),
        origin: cleanHeaderUrl(rule.origin, true),
      };
    }
  }
  if (payload && typeof payload === 'object') {
    next.defaultUa = cleanStreamHeaderValue(payload.defaultUa, 512);
    next.defaultReferer = cleanHeaderUrl(payload.defaultReferer);
    next.defaultOrigin = cleanHeaderUrl(payload.defaultOrigin, true);
  }
  activeStreamHeaders = next;
  return { ok: true };
});

function safeDialogExtensions(input, defaults) {
  const allowed = new Set(defaults);
  if (Array.isArray(input)) {
    for (const item of input.slice(0, 20)) {
      const extension = String(item || '').trim().toLowerCase();
      if (/^[a-z0-9]{1,8}$/.test(extension)) allowed.add(extension);
    }
  }
  return [...allowed].slice(0, 20);
}

async function readBoundedFile(filePath, maxBytes, errorMessage) {
  const handle = await fs.promises.open(filePath, 'r');
  try {
    const stat = await handle.stat();
    if (!stat.isFile() || stat.size > maxBytes) throw new Error(errorMessage);
    const content = Buffer.allocUnsafe(stat.size + 1);
    let total = 0;
    while (total < content.length) {
      const { bytesRead } = await handle.read(content, total, content.length - total, null);
      if (bytesRead === 0) break;
      total += bytesRead;
      if (total > stat.size || total > maxBytes) throw new Error(errorMessage);
    }
    if (total !== stat.size) throw new Error('File changed while it was being read.');
    return content.subarray(0, total);
  } finally {
    await handle.close();
  }
}

function gunzipBounded(input, maxBytes) {
  return new Promise((resolve, reject) => {
    zlib.gunzip(input, { maxOutputLength: maxBytes }, (error, output) => {
      if (error) reject(error);
      else if (output.length > maxBytes) reject(new Error('Expanded EPG file exceeds its limit.'));
      else resolve(output);
    });
  });
}

function gzipBuffer(input) {
  return new Promise((resolve, reject) => {
    zlib.gzip(input, (error, output) => error ? reject(error) : resolve(output));
  });
}

ipcMain.handle('open-m3u-file', async (event, requestedExtensions) => {
  if (!isTrustedRenderer(event)) return { canceled: true };
  const owner = mainWindow || undefined;
  const extensions = safeDialogExtensions(requestedExtensions, ['m3u', 'm3u8', 'txt']);
  const res = await dialog.showOpenDialog(owner, {
    title: 'Open M3U Playlist / باز کردن پلی‌لیست M3U',
    properties: ['openFile'],
    filters: [
      { name: 'M3U Playlist', extensions },
      { name: 'All Files', extensions: ['*'] },
    ],
  });
  if (res.canceled || !res.filePaths || !res.filePaths[0]) return { canceled: true };
  const filePath = res.filePaths[0];
  const content = (await readBoundedFile(filePath, 100 * 1024 * 1024, 'M3U file exceeds 100 MB.')).toString('utf-8');
  return { canceled: false, filePath, name: path.basename(filePath), content };
});

ipcMain.handle('save-text-file', async (event, { defaultName, content, filters } = {}) => {
  if (!isTrustedRenderer(event)) return { canceled: true };
  const owner = mainWindow || undefined;
  const res = await dialog.showSaveDialog(owner, {
    title: 'Save file',
    defaultPath: defaultName || 'export.json',
    filters: filters || [{ name: 'JSON', extensions: ['json'] }, { name: 'M3U Playlist', extensions: ['m3u'] }],
  });
  if (res.canceled || !res.filePath) return { canceled: true };
  fs.writeFileSync(res.filePath, content || '', 'utf-8');
  return { canceled: false, filePath: res.filePath };
});

ipcMain.handle('get-app-version', () => app.getVersion());

function isTrustedRenderer(event) {
  return !!(mainWindow && !mainWindow.isDestroyed() && event.sender === mainWindow.webContents && event.senderFrame === event.sender.mainFrame);
}

ipcMain.handle('fetch-repository-file', async (event, payload = {}) => {
  if (!isTrustedRenderer(event)) return { ok: false, kind: 'untrusted-renderer', elapsedMs: 0 };
  return fetchRepositoryFile(payload);
});

// Plain text from user-supplied servers (Xtream panel APIs, their XMLTV guide):
// the renderer's own fetch would be blocked by the missing CORS headers there.
ipcMain.handle('fetch-remote-text', async (event, payload = {}) => {
  if (!isTrustedRenderer(event)) return { ok: false, kind: 'untrusted-renderer', elapsedMs: 0 };
  return fetchRemoteText(payload);
});

// Recording writes the current or a scheduled stream straight to disk in the
// main process, independent of what the player is doing.
function recordingsDirectory() {
  let base = app.getPath('videos');
  if (!base) base = app.getPath('userData');
  return path.join(base, '4KingsTV-Recordings');
}

ipcMain.handle('recording-start', async (event, payload = {}) => {
  if (!isTrustedRenderer(event)) return { ok: false, kind: 'untrusted-renderer' };
  try {
    return await streamRecorder.start({ ...payload, directory: recordingsDirectory() });
  } catch (error) {
    return { ok: false, kind: 'error', error: String(error && error.message || error) };
  }
});

ipcMain.handle('recording-stop', async (event, payload = {}) => {
  if (!isTrustedRenderer(event)) return { ok: false, kind: 'untrusted-renderer' };
  try {
    const reason = payload && payload.reason === 'schedule-end' ? 'schedule-end' : 'user';
    return await streamRecorder.stop(reason);
  } catch (error) {
    return { ok: false, kind: 'error', error: String(error && error.message || error) };
  }
});

ipcMain.handle('recording-status', (event) => {
  if (!isTrustedRenderer(event)) return { active: false };
  return streamRecorder.status();
});

ipcMain.handle('open-recordings-folder', async (event) => {
  if (!isTrustedRenderer(event)) return { ok: false, kind: 'untrusted-renderer' };
  try {
    const dir = recordingsDirectory();
    fs.mkdirSync(dir, { recursive: true });
    const result = await shell.openPath(dir);
    return { ok: !result, error: result || '' };
  } catch (error) {
    return { ok: false, error: String(error && error.message || error) };
  }
});

function cleanStreamHeaderValue(value, maxLength = 2048) {
  return String(value || '').replace(/[\x00-\x1f\x7f]/g, '').slice(0, maxLength).trim();
}

function cleanHeaderUrl(value, originOnly = false) {
  const raw = cleanStreamHeaderValue(value, 2048);
  if (!raw || /\s/.test(raw)) return '';
  try {
    const parsed = new URL(raw);
    if (!['http:', 'https:'].includes(parsed.protocol) || !parsed.hostname || parsed.username || parsed.password) return '';
    return originOnly ? parsed.origin : raw;
  } catch (_) {
    return '';
  }
}

function cleanHeaderHost(value) {
  const host = cleanStreamHeaderValue(value, 260).toLowerCase();
  if (!host || host.length > 253 || /[\s/?#@]/.test(host)) return '';
  try { return new URL(`http://${host}`).hostname.toLowerCase() === host ? host : ''; } catch (_) { return ''; }
}

function cleanVlcHeader(value) {
  return cleanStreamHeaderValue(value, 512);
}

ipcMain.handle('get-libvlc-status', (event) => {
  if (!isTrustedRenderer(event)) return { available: false, reason: 'untrusted-renderer' };
  return libVlcStatusSnapshot();
});

// Network streams only: libVLC must never be handed a local file or capture device by a playlist.
const LIBVLC_PROTOCOLS = ['http:', 'https:', 'rtsp:', 'rtmp:', 'udp:', 'rtp:'];

ipcMain.handle('libvlc-play', async (event, payload = {}) => {
  if (!isTrustedRenderer(event)) return { ok: false, error: 'Untrusted renderer.' };
  if (!libVlcStatus.available) return { ok: false, error: 'Embedded libVLC is unavailable.' };
  const source = String(payload.url || '');
  const attemptId = String(payload.attemptId || '');
  if (!attemptId || attemptId.length > 128 || /[\x00-\x1f\x7f]/.test(attemptId)) {
    return { ok: false, error: 'Invalid playback attempt.' };
  }
  let parsed;
  try { parsed = new URL(source); } catch (_) { return { ok: false, error: 'Invalid stream URL.' }; }
  if (!LIBVLC_PROTOCOLS.includes(parsed.protocol)) return { ok: false, error: 'Unsupported stream URL.' };

  const mediaOptions = [':network-caching=2500'];
  const userAgent = cleanVlcHeader(payload.userAgent);
  const referer = cleanVlcHeader(payload.referer);
  if (userAgent) mediaOptions.push(`:http-user-agent=${userAgent}`);
  if (referer) mediaOptions.push(`:http-referrer=${referer}`);
  // Keep the requested id while initialization is pending. A delayed stop or
  // control for an older attempt must not invalidate this newer request.
  libVlcRequestedAttemptId = attemptId;
  const requestId = ++libVlcRequestId;
  const player = await ensureLibVlcPlayer();
  if (!player) {
    if (libVlcRequestedAttemptId === attemptId) libVlcRequestedAttemptId = libVlcActiveAttemptId;
    return { ok: false, error: 'Embedded libVLC is unavailable.' };
  }
  if (requestId !== libVlcRequestId) return { ok: false, error: 'Playback request was replaced.' };
  try {
    libVlcIsPlaying = false;
    libVlcProgressReported = false;
    bindLibVlcEvents(player, attemptId);
    player.setSource(source, { mediaOptions });
    publishLibVlcStatus();
    return { ok: true, attemptId };
  } catch (_) {
    if (libVlcRequestedAttemptId === attemptId) {
      if (libVlcActiveAttemptId === attemptId) unbindLibVlcEvents();
      libVlcRequestedAttemptId = libVlcActiveAttemptId;
    }
    return { ok: false, error: 'libVLC could not open this source.' };
  }
});

function isCurrentLibVlcControlAttempt(payload, action) {
  const attemptId = String(payload.attemptId || '');
  // Untagged commands remain supported for older preload/renderer combinations.
  // New renderer commands always carry the id captured when they were issued.
  if (!attemptId) return true;
  const requestedAttemptId = libVlcRequestedAttemptId || libVlcActiveAttemptId;
  if (attemptId !== requestedAttemptId) return false;
  // Surface/layout commands may describe a source whose initialization is still
  // pending. Playback and fullscreen controls must target the bound source;
  // stop is also allowed while that source is still being initialized.
  return ['stop', 'surface', 'layout'].includes(action) || attemptId === libVlcActiveAttemptId;
}

function stopSupersededLibVlcPlayback(payload, action) {
  const attemptId = String(payload.attemptId || '');
  if (action !== 'stop' || !attemptId) return false;
  const requestedAttemptId = libVlcRequestedAttemptId || libVlcActiveAttemptId;
  if (attemptId === requestedAttemptId) return false;
  // If an older source is still bound while a newer play is pending, stop only
  // that old source. Preserve the newer request id so its initialization continues.
  if (libVlcActiveAttemptId && libVlcActiveAttemptId !== requestedAttemptId) {
    stopLibVlcPlayback(true);
  }
  return true;
}

ipcMain.handle('libvlc-control', (event, payload = {}) => {
  if (!isTrustedRenderer(event)) return { ok: false, error: 'Untrusted renderer.' };
  const action = String(payload.action || '');
  if (stopSupersededLibVlcPlayback(payload, action)) return { ok: false, stale: true };
  if (!isCurrentLibVlcControlAttempt(payload, action)) return { ok: false, stale: true };
  if (!libVlcPlayer && action !== 'stop') return { ok: false, error: 'Embedded libVLC is unavailable.' };
  try {
    switch (action) {
      case 'play': libVlcPlayer.play(); break;
      case 'pause': libVlcPlayer.pause(); break;
      case 'toggle': libVlcPlayer.togglePause(); break;
      case 'stop': stopLibVlcPlayback(); break;
      case 'set-volume': libVlcPlayer.setVolume(Math.max(0, Math.min(100, Math.round(Number(payload.value) || 0)))); break;
      case 'set-mute': libVlcPlayer.setMute(!!payload.value); break;
      case 'set-time-ms': libVlcPlayer.setTime(Math.max(0, Math.round(Number(payload.value) || 0))); break;
      case 'seek-by-ms': libVlcPlayer.setTime(Math.max(0, libVlcPlayer.getTime() + Math.round(Number(payload.value) || 0))); break;
      case 'get-time-ms': return { ok: true, value: Math.max(0, Math.round(Number(libVlcPlayer.getTime()) || 0)) };
      case 'get-length-ms': return { ok: true, value: Math.max(0, Math.round(Number(libVlcPlayer.getLength()) || 0)) };
      default: return { ok: false, error: 'Unsupported libVLC control.' };
    }
    return { ok: true };
  } catch (_) {
    return { ok: false, error: 'libVLC control failed.' };
  }
});

// The addon's page fullscreen only fills the window. Take the window itself to the full screen too, like
// the other engines do, and give it back in the state it had.
let windowWasFullscreen = false;
async function setLibVlcFullscreen(on, attemptId = '', requestId = libVlcRequestId) {
  const wasFullscreen = on ? mainWindow.isFullScreen() : windowWasFullscreen;
  if (on) windowWasFullscreen = wasFullscreen;
  await libVlcPlayer.setPageFullscreen(on);
  if (requestId !== libVlcRequestId ||
      (attemptId && !isCurrentLibVlcControlAttempt({ attemptId }, 'fullscreen'))) return false;
  if (!wasFullscreen) mainWindow.setFullScreen(on);
  libVlcPlayer.notifyLayoutChange();
  return true;
}

ipcMain.handle('libvlc-toggle-page-fullscreen', async (event, payload = {}) => {
  if (!isTrustedRenderer(event)) return { ok: false, error: 'Untrusted renderer.' };
  if (!libVlcPlayer || !libVlcStatus.available) return { ok: false, error: 'Embedded libVLC is unavailable.' };
  if (!isCurrentLibVlcControlAttempt(payload, 'fullscreen')) return { ok: false, stale: true };
  const attemptId = String(payload.attemptId || '');
  const requestId = libVlcRequestId;
  try {
    const fullscreen = !libVlcPlayer.isPageFullscreen();
    const updated = await setLibVlcFullscreen(fullscreen, attemptId, requestId);
    if (!updated) return { ok: false, stale: true };
    return { ok: true, fullscreen };
  } catch (_) {
    return { ok: false, error: 'Could not update embedded video fullscreen layout.' };
  }
});

ipcMain.handle('libvlc-exit-fullscreen', async (event, payload = {}) => {
  if (!isTrustedRenderer(event)) return { ok: false, handled: false };
  if (!libVlcPlayer || !libVlcStatus.available) return { ok: false, handled: false };
  if (!isCurrentLibVlcControlAttempt(payload, 'fullscreen')) return { ok: false, handled: false, stale: true };
  const attemptId = String(payload.attemptId || '');
  const requestId = libVlcRequestId;
  const isCurrent = () => requestId === libVlcRequestId &&
    (!attemptId || isCurrentLibVlcControlAttempt({ attemptId }, 'fullscreen'));
  try {
    let handled = false;
    if (libVlcPlayer.isFullScreen()) {
      await libVlcPlayer.setFullScreen(false);
      if (!isCurrent()) return { ok: false, handled: false, stale: true };
      handled = true;
    } else if (libVlcPlayer.isPageFullscreen()) {
      const updated = await setLibVlcFullscreen(false, attemptId, requestId);
      if (!updated) return { ok: false, handled: false, stale: true };
      handled = true;
    }
    if (!isCurrent()) return { ok: false, handled: false, stale: true };
    if (handled) libVlcPlayer.notifyLayoutChange();
    return { ok: true, handled };
  } catch (_) {
    return { ok: false, handled: false, error: 'Could not exit embedded video fullscreen.' };
  }
});

ipcMain.handle('libvlc-set-surface-visible', (event, payload) => {
  if (!isTrustedRenderer(event)) return false;
  const legacyBoolean = typeof payload === 'boolean';
  const visible = legacyBoolean ? payload : !!(payload && payload.visible);
  const attempt = legacyBoolean ? {} : (payload || {});
  if (!isCurrentLibVlcControlAttempt(attempt, 'surface')) return false;
  try {
    setLibVlcSurfaceVisible(visible);
    return true;
  } catch (_) {
    return false;
  }
});

ipcMain.handle('libvlc-layout-changed', (event, payload = {}) => {
  if (!isTrustedRenderer(event)) return false;
  if (!libVlcPlayer || !libVlcStatus.available) return false;
  if (!isCurrentLibVlcControlAttempt(payload, 'layout')) return false;
  try {
    libVlcPlayer.notifyLayoutChange();
    return true;
  } catch (_) {
    return false;
  }
});

ipcMain.handle('get-resource-usage', (event) => {
  if (!isTrustedRenderer(event)) return { ok: false };
  const metrics = app.getAppMetrics();
  const processes = metrics.map((metric) => ({
    type: metric.type,
    cpuPercent: Number(metric.cpu && metric.cpu.percentCPUUsage) || 0,
    workingSetMb: Math.max(0, Number(metric.memory && metric.memory.workingSetSize) || 0) / 1024,
  }));
  return {
    ok: true,
    cpuPercent: processes.reduce((sum, metric) => sum + metric.cpuPercent, 0),
    workingSetMb: processes.reduce((sum, metric) => sum + metric.workingSetMb, 0),
    processCount: processes.length,
    rendererCount: processes.filter((metric) => metric.type === 'Tab').length,
    gpuCount: processes.filter((metric) => metric.type === 'GPU').length,
  };
});

function trustedReleaseAssetUrl(value, tag, expectedName) {
  try {
    const url = new URL(String(value || ''));
    return url.protocol === 'https:' && url.hostname === 'github.com' &&
      url.pathname === `/4kings6114/IPTV/releases/download/${tag}/${expectedName}`;
  } catch (_) { return false; }
}

function getTrustedResponse(url, redirects = 0) {
  return new Promise((resolve, reject) => {
    const parsed = new URL(url);
    const allowedHosts = new Set(['github.com', 'release-assets.githubusercontent.com', 'objects.githubusercontent.com']);
    if (parsed.protocol !== 'https:' || !allowedHosts.has(parsed.hostname) || redirects > 5) {
      reject(new Error('Rejected update download host or redirect.'));
      return;
    }
    const request = https.get(parsed, { headers: { 'User-Agent': `4KingsTV/${app.getVersion()}`, Accept: 'application/octet-stream' } }, (response) => {
      if ([301, 302, 303, 307, 308].includes(response.statusCode) && response.headers.location) {
        response.resume();
        const nextUrl = new URL(response.headers.location, parsed).toString();
        getTrustedResponse(nextUrl, redirects + 1).then(resolve, reject);
        return;
      }
      resolve(response);
    });
    request.setTimeout(30000, () => request.destroy(new Error('Update download timed out.')));
    request.on('error', reject);
  });
}

async function downloadUpdateAsset(url, destination, maxBytes, onProgress) {
  const response = await getTrustedResponse(url);
  if (response.statusCode !== 200) {
    response.resume();
    throw new Error(`Update server returned HTTP ${response.statusCode || 0}.`);
  }
  const declaredLength = Number(response.headers['content-length'] || 0);
  if (declaredLength > maxBytes) {
    response.resume();
    throw new Error('Update asset exceeds the allowed size.');
  }
  let received = 0;
  const hash = crypto.createHash('sha256');
  const meter = new Transform({
    transform(chunk, _encoding, callback) {
      received += chunk.length;
      if (received > maxBytes) return callback(new Error('Update asset exceeds the allowed size.'));
      hash.update(chunk);
      if (onProgress) onProgress(received, declaredLength);
      callback(null, chunk);
    },
  });
  try {
    await pipeline(response, meter, fs.createWriteStream(destination, { flags: 'wx' }));
  } catch (error) {
    try { fs.unlinkSync(destination); } catch (_) {}
    throw error;
  }
  return { sha256: hash.digest('hex'), bytes: received };
}

async function downloadSmallUpdateAsset(url, maxBytes) {
  const response = await getTrustedResponse(url);
  if (response.statusCode !== 200) {
    response.resume();
    throw new Error(`Checksum server returned HTTP ${response.statusCode || 0}.`);
  }
  const chunks = [];
  let bytes = 0;
  for await (const chunk of response) {
    bytes += chunk.length;
    if (bytes > maxBytes) throw new Error('Checksum file is unexpectedly large.');
    chunks.push(chunk);
  }
  return Buffer.concat(chunks).toString('utf8');
}

ipcMain.handle('download-verified-update', async (event, payload = {}) => {
  if (!isTrustedRenderer(event)) return { ok: false, error: 'Untrusted renderer.' };
  const version = String(payload.version || '');
  if (!/^\d+\.\d+\.\d+$/.test(version)) return { ok: false, error: 'Invalid release version.' };
  const tag = `desktop-v${version}`;
  const installerName = `4KingsTV-Desktop-${version}-Setup.exe`;
  const installerUrl = String(payload.installerUrl || '');
  const checksumUrl = String(payload.checksumUrl || '');
  if (!trustedReleaseAssetUrl(installerUrl, tag, installerName) || !trustedReleaseAssetUrl(checksumUrl, tag, 'SHA256SUMS.txt')) {
    return { ok: false, error: 'Update assets are not from the official release.' };
  }
  const sender = event.sender;
  let checksumText;
  try { checksumText = await downloadSmallUpdateAsset(checksumUrl, 64 * 1024); }
  catch (error) { return { ok: false, error: String(error && error.message || error) }; }
  const escapedName = installerName.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const checksumMatch = checksumText.match(new RegExp(`^([a-f0-9]{64})\\s+${escapedName}\\s*$`, 'im'));
  if (!checksumMatch) return { ok: false, error: 'Installer checksum is missing from SHA256SUMS.txt.' };

  const downloadDir = path.join(app.getPath('temp'), '4KingsTV-updates');
  fs.mkdirSync(downloadDir, { recursive: true });
  const installerPath = path.join(downloadDir, installerName);
  try { fs.unlinkSync(installerPath); } catch (_) {}
  try {
    const result = await downloadUpdateAsset(installerUrl, installerPath, 500 * 1024 * 1024, (received, total) => {
      if (!sender.isDestroyed()) sender.send('update-download-progress', { received, total });
    });
    if (result.sha256.toLowerCase() !== checksumMatch[1].toLowerCase()) {
      fs.unlinkSync(installerPath);
      return { ok: false, error: 'SHA-256 verification failed; the installer was deleted.' };
    }
    const choice = await dialog.showMessageBox(mainWindow, {
      type: 'info',
      buttons: ['Run verified installer', 'Cancel'],
      defaultId: 0,
      cancelId: 1,
      title: '4Kings TV update verified',
      message: `Version ${version} downloaded and its SHA-256 checksum matches.`,
      detail: 'The Windows installer will open normally and may request administrator approval. No silent installation will occur.',
    });
    if (choice.response !== 0) return { ok: true, verified: true, cancelled: true };
    const openError = await shell.openPath(installerPath);
    if (openError) return { ok: false, error: openError };
    return { ok: true, verified: true, launched: true };
  } catch (error) {
    try { fs.unlinkSync(installerPath); } catch (_) {}
    return { ok: false, error: String(error && error.message || error) };
  }
});

ipcMain.handle('open-epg-file', async (event, requestedExtensions) => {
  if (!isTrustedRenderer(event)) return { canceled: true };
  const extensions = safeDialogExtensions(requestedExtensions, ['xml', 'xmltv', 'gz']);
  const result = await dialog.showOpenDialog(mainWindow, {
    title: 'Open XMLTV / EPG file',
    properties: ['openFile'],
    filters: [{ name: 'XMLTV files', extensions }, { name: 'All files', extensions: ['*'] }],
  });
  if (result.canceled || !result.filePaths[0]) return { canceled: true };
  const input = await readBoundedFile(result.filePaths[0], 30 * 1024 * 1024, 'EPG file exceeds 30 MB.');
  const xmlBuffer = /\.gz$/i.test(result.filePaths[0])
    ? await gunzipBounded(input, 100 * 1024 * 1024)
    : input;
  if (xmlBuffer.length > 100 * 1024 * 1024) throw new Error('Expanded EPG file exceeds 100 MB.');
  const xml = xmlBuffer.toString('utf8');
  if (!/<tv\b/i.test(xml)) throw new Error('Selected file is not valid XMLTV.');
  return { canceled: false, name: path.basename(result.filePaths[0]), content: xml };
});

ipcMain.handle('get-cached-epg', async (event) => {
  if (!isTrustedRenderer(event)) return null;
  const cachePath = path.join(app.getPath('userData'), 'epg-cache.xml.gz');
  try {
    const compressed = await readBoundedFile(cachePath, 30 * 1024 * 1024, 'Cached EPG exceeds its limit.');
    const xml = (await gunzipBounded(compressed, 100 * 1024 * 1024)).toString('utf8');
    return /<tv\b/i.test(xml) ? xml : null;
  } catch (_) {
    return null;
  }
});

ipcMain.handle('cache-epg', async (event, content) => {
  if (!isTrustedRenderer(event) || typeof content !== 'string' || Buffer.byteLength(content, 'utf8') > 100 * 1024 * 1024 || !/<tv\b/i.test(content)) return { ok: false };
  const cachePath = path.join(app.getPath('userData'), 'epg-cache.xml.gz');
  const tempPath = `${cachePath}.tmp`;
  try {
    const compressed = await gzipBuffer(Buffer.from(content, 'utf8'));
    if (compressed.length > 30 * 1024 * 1024) return { ok: false };
    await fs.promises.writeFile(tempPath, compressed);
    await fs.promises.rename(tempPath, cachePath);
    return { ok: true };
  } catch (_) {
    try { await fs.promises.unlink(tempPath); } catch (_) {}
    return { ok: false };
  }
});

ipcMain.handle('open-external', async (event, url) => {
  if (!isTrustedRenderer(event)) return { ok: false };
  if (typeof url === 'string' && /^https?:\/\//i.test(url)) {
    await shell.openExternal(url);
    return { ok: true };
  }
  return { ok: false };
});

ipcMain.handle('toggle-fullscreen', (event) => {
  if (!mainWindow || !isTrustedRenderer(event)) return false;
  const next = !mainWindow.isFullScreen();
  mainWindow.setFullScreen(next);
  return next;
});

ipcMain.handle('toggle-always-on-top', (event) => {
  if (!mainWindow || !isTrustedRenderer(event)) return false;
  const next = !mainWindow.isAlwaysOnTop();
  mainWindow.setAlwaysOnTop(next, 'floating');
  return next;
});

ipcMain.handle('get-always-on-top', () => {
  if (!mainWindow) return false;
  return mainWindow.isAlwaysOnTop();
});

ipcMain.handle('minimize-window', (event) => {
  if (!mainWindow || !isTrustedRenderer(event)) return false;
  mainWindow.minimize();
  return true;
});

ipcMain.handle('hide-window', (event) => {
  if (!mainWindow || !isTrustedRenderer(event)) return false;
  mainWindow.hide();
  return true;
});

ipcMain.handle('show-window', (event) => {
  if (!mainWindow || !isTrustedRenderer(event)) return false;
  mainWindow.show();
  mainWindow.focus();
  return true;
});

ipcMain.handle('quit-app', (event) => {
  if (!isTrustedRenderer(event)) return false;
  isQuitting = true;
  app.quit();
  return true;
});


let _powerSaveBlockerId = null;
let _networkPrefs = { preferIpv4: false, wifiPerfLock: false, dscpWmm: true };

function applyNetworkPreferences(prefs = {}) {
  _networkPrefs = { ..._networkPrefs, ...(prefs || {}) };
  try {
    if (dns && typeof dns.setDefaultResultOrder === 'function') {
      dns.setDefaultResultOrder(_networkPrefs.preferIpv4 ? 'ipv4first' : 'verbatim');
    }
  } catch (_) {}
}

function setPlaybackPowerLock(active) {
  try {
    const shouldBlock = !!active && !!_networkPrefs.wifiPerfLock;
    if (shouldBlock) {
      if (_powerSaveBlockerId === null || !powerSaveBlocker.isStarted(_powerSaveBlockerId)) {
        _powerSaveBlockerId = powerSaveBlocker.start('prevent-app-suspension');
      }
    } else {
      if (_powerSaveBlockerId !== null && powerSaveBlocker.isStarted(_powerSaveBlockerId)) {
        powerSaveBlocker.stop(_powerSaveBlockerId);
      }
      _powerSaveBlockerId = null;
    }
  } catch (_) {}
}

ipcMain.handle('set-network-preferences', (event, prefs) => {
  if (!isTrustedRenderer(event)) return { ok: false };
  applyNetworkPreferences(prefs || {});
  if (prefs && Object.prototype.hasOwnProperty.call(prefs, 'playbackActive')) {
    setPlaybackPowerLock(!!prefs.playbackActive);
  }
  return { ok: true, prefs: _networkPrefs };
});

ipcMain.handle('set-playback-active', (event, active) => {
  if (!isTrustedRenderer(event)) return { ok: false };
  setPlaybackPowerLock(!!active);
  return { ok: true, active: !!active, blocked: _powerSaveBlockerId !== null };
});
ipcMain.handle('open-in-vlc', async (event, url) => {
  if (!isTrustedRenderer(event)) return { ok: false, error: 'Untrusted renderer.' };
  if (typeof url !== 'string' || !/^(?:https?|rtsp|rtmp|udp|rtp):\/\//i.test(url)) return { ok: false, error: 'Invalid URL' };
  // Best-effort: try common VLC paths, else fall back to shell.openExternal
  const candidates = process.platform === 'win32'
    ? [
        'C:\\Program Files\\VideoLAN\\VLC\\vlc.exe',
        'C:\\Program Files (x86)\\VideoLAN\\VLC\\vlc.exe',
      ]
    : process.platform === 'darwin'
      ? ['/Applications/VLC.app/Contents/MacOS/VLC']
      : ['vlc', '/usr/bin/vlc', '/usr/bin/vlc-wrapper'];

  for (const cmd of candidates) {
    try {
      if (cmd.includes('\\') || cmd.includes('/Applications')) {
        if (!fs.existsSync(cmd)) continue;
      }
      // A missing or blocked executable is reported through 'error', not thrown.
      await new Promise((resolve, reject) => {
        const child = spawn(cmd, [url], { detached: true, stdio: 'ignore' });
        child.once('error', reject);
        child.once('spawn', () => { child.unref(); resolve(); });
      });
      return { ok: true, cmd };
    } catch (_) { /* try next */ }
  }
  // Fallback
  if (!/^https?:/i.test(url)) return { ok: false, error: 'VLC was not found.' };
  try {
    await shell.openExternal(url);
    return { ok: true, fallback: true };
  } catch (e) {
    return { ok: false, error: String(e && e.message ? e.message : e) };
  }
});
