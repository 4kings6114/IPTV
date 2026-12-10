const { app, BrowserWindow, ipcMain, dialog, shell, session, Menu } = require('electron');
const path = require('path');
const fs = require('fs');

let mainWindow = null;
let activeStreamHeaders = {
  // keyed by request host (lowercase) -> { ua, referer, origin }
  byHost: {},
  // fallback applied when a request looks like media/playlist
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

  // Only override when we have an explicit value. This keeps normal requests working.
  if (ua) {
    requestHeaders['User-Agent'] = ua;
    // Also set sec-ch-ua hints off? Not necessary.
  }
  if (referer) {
    requestHeaders['Referer'] = referer;
    requestHeaders['Referrer'] = referer;
  }
  if (origin) {
    requestHeaders['Origin'] = origin;
  }

  // Some streams reject requests with weird Accept from Electron; be permissive for media.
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

  // Remove previous listener if any (hot reload / safety)
  try { ses.webRequest.onBeforeSendHeaders(null); } catch (_) { /* noop */ }

  const filter = { urls: ['*://*/*'] };
  ses.webRequest.onBeforeSendHeaders(filter, (details, callback) => {
    try {
      callback(applyHeaderRules(details));
    } catch (e) {
      callback({ requestHeaders: details.requestHeaders });
    }
  });

  // Also strip X-Frame-Options / frame-ancestors? Not needed for this app.
}

function createWindow() {
  mainWindow = new BrowserWindow({
    width: 1440,
    height: 900,
    minWidth: 1100,
    minHeight: 700,
    backgroundColor: '#000000',
    title: '4Kings TV',
    icon: path.join(__dirname, 'assets', 'icon.png'),
    autoHideMenuBar: true,
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: false,
      webSecurity: false, // needed for cross-origin M3U/HLS fetches in desktop IPTV player
      backgroundThrottling: false,
    },
    show: false,
  });

  mainWindow.once('ready-to-show', () => mainWindow.show());
  mainWindow.loadFile(path.join(__dirname, 'renderer', 'index.html'));

  mainWindow.webContents.setWindowOpenHandler(({ url }) => {
    if (/^https?:\/\//i.test(url)) shell.openExternal(url);
    return { action: 'deny' };
  });

  mainWindow.on('closed', () => { mainWindow = null; });
}

app.whenReady().then(() => {
  // A friendly UA helps with some IPTV endpoints that block empty/default UAs.
  try {
    session.defaultSession.setUserAgent(
      'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 4KingsTV/1.0'
    );
  } catch (_) { /* noop */ }

  installHeaderInterceptor();
  createWindow();

  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) createWindow();
  });
});

app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') app.quit();
});

ipcMain.handle('set-stream-headers', (_event, payload) => {
  // payload: { rules: [{host, ua, referer, origin}], defaultUa, defaultReferer, defaultOrigin }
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
    defaultPath: defaultName || 'export.m3u',
    filters: filters || [{ name: 'M3U Playlist', extensions: ['m3u'] }],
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
