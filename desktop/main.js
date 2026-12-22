const { app, BrowserWindow, ipcMain, dialog, shell, session, Menu, Tray, nativeImage, powerSaveBlocker } = require('electron');
const dns = require('dns');
const path = require('path');
const fs = require('fs');
const { spawn } = require('child_process');

let mainWindow = null;
let tray = null;
let isQuitting = false;
let activeStreamHeaders = {
  byHost: {},
  defaultUa: '',
  defaultReferer: '',
  defaultOrigin: '',
};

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

  const ua = (rule && rule.ua) || activeStreamHeaders.defaultUa;
  const referer = (rule && rule.referer) || activeStreamHeaders.defaultReferer;
  const origin = (rule && rule.origin) || activeStreamHeaders.defaultOrigin;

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
      sandbox: false,
      // webSecurity intentionally left at its default (enabled): disabling it is
      // strongly discouraged (CodeQL: Disabling Electron webSecurity).
      backgroundThrottling: false,
    },
    show: false,
  });

  mainWindow.once('ready-to-show', () => {
    try { mainWindow.maximize(); } catch (_) {}
    mainWindow.show();
  });
  mainWindow.loadFile(path.join(__dirname, 'renderer', 'index.html'));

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

app.whenReady().then(() => {
  try {
    session.defaultSession.setUserAgent(
      'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 4KingsTV/1.7.1'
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

app.on('before-quit', () => { isQuitting = true; });

ipcMain.handle('set-stream-headers', (_event, payload) => {
  const next = { byHost: {}, defaultUa: '', defaultReferer: '', defaultOrigin: '' };
  if (payload && Array.isArray(payload.rules)) {
    for (const r of payload.rules) {
      if (!r || !r.host) continue;
      next.byHost[String(r.host).toLowerCase()] = {
        ua: r.ua || '',
        referer: r.referer || '',
        origin: r.origin || '',
      };
    }
  }
  if (payload) {
    next.defaultUa = payload.defaultUa || '';
    next.defaultReferer = payload.defaultReferer || '';
    next.defaultOrigin = payload.defaultOrigin || '';
  }
  activeStreamHeaders = next;
  return { ok: true };
});

ipcMain.handle('open-m3u-file', async () => {
  const owner = mainWindow || undefined;
  const res = await dialog.showOpenDialog(owner, {
    title: 'Open M3U Playlist / باز کردن پلی‌لیست M3U',
    properties: ['openFile'],
    filters: [
      { name: 'M3U Playlist', extensions: ['m3u', 'm3u8', 'txt'] },
      { name: 'All Files', extensions: ['*'] },
    ],
  });
  if (res.canceled || !res.filePaths || !res.filePaths[0]) return { canceled: true };
  const filePath = res.filePaths[0];
  const content = fs.readFileSync(filePath, 'utf-8');
  return { canceled: false, filePath, name: path.basename(filePath), content };
});

ipcMain.handle('save-text-file', async (_event, { defaultName, content, filters }) => {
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

ipcMain.handle('open-external', async (_event, url) => {
  if (typeof url === 'string' && /^https?:\/\//i.test(url)) {
    await shell.openExternal(url);
    return { ok: true };
  }
  return { ok: false };
});

ipcMain.handle('toggle-fullscreen', () => {
  if (!mainWindow) return false;
  const next = !mainWindow.isFullScreen();
  mainWindow.setFullScreen(next);
  return next;
});

ipcMain.handle('toggle-always-on-top', () => {
  if (!mainWindow) return false;
  const next = !mainWindow.isAlwaysOnTop();
  mainWindow.setAlwaysOnTop(next, 'floating');
  return next;
});

ipcMain.handle('get-always-on-top', () => {
  if (!mainWindow) return false;
  return mainWindow.isAlwaysOnTop();
});

ipcMain.handle('minimize-window', () => {
  if (!mainWindow) return false;
  mainWindow.minimize();
  return true;
});

ipcMain.handle('hide-window', () => {
  if (!mainWindow) return false;
  mainWindow.hide();
  return true;
});

ipcMain.handle('show-window', () => {
  if (!mainWindow) return false;
  mainWindow.show();
  mainWindow.focus();
  return true;
});

ipcMain.handle('quit-app', () => {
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

ipcMain.handle('set-network-preferences', (_event, prefs) => {
  applyNetworkPreferences(prefs || {});
  if (prefs && Object.prototype.hasOwnProperty.call(prefs, 'playbackActive')) {
    setPlaybackPowerLock(!!prefs.playbackActive);
  }
  return { ok: true, prefs: _networkPrefs };
});

ipcMain.handle('set-playback-active', (_event, active) => {
  setPlaybackPowerLock(!!active);
  return { ok: true, active: !!active, blocked: _powerSaveBlockerId !== null };
});
ipcMain.handle('open-in-vlc', async (_event, url) => {
  if (typeof url !== 'string' || !/^https?:\/\//i.test(url)) return { ok: false, error: 'Invalid URL' };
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
      const child = spawn(cmd, [url], { detached: true, stdio: 'ignore' });
      child.unref();
      return { ok: true, cmd };
    } catch (_) { /* try next */ }
  }
  // Fallback
  try {
    await shell.openExternal(url);
    return { ok: true, fallback: true };
  } catch (e) {
    return { ok: false, error: String(e && e.message ? e.message : e) };
  }
});
