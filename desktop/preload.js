const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('desktopAPI', {
  setStreamHeaders: (payload) => ipcRenderer.invoke('set-stream-headers', payload),
  fetchRepositoryFile: (payload) => ipcRenderer.invoke('fetch-repository-file', payload),
  fetchRemoteText: (payload) => ipcRenderer.invoke('fetch-remote-text', payload),
  recordingStart: (payload) => ipcRenderer.invoke('recording-start', payload),
  recordingStop: (payload = {}) => ipcRenderer.invoke('recording-stop', payload),
  recordingStatus: () => ipcRenderer.invoke('recording-status'),
  openRecordingsFolder: () => ipcRenderer.invoke('open-recordings-folder'),
  openM3uFile: (extensions) => ipcRenderer.invoke('open-m3u-file', extensions),
  saveTextFile: (opts) => ipcRenderer.invoke('save-text-file', opts),
  getAppVersion: () => ipcRenderer.invoke('get-app-version'),
  openExternal: (url) => ipcRenderer.invoke('open-external', url),
  toggleFullscreen: () => ipcRenderer.invoke('toggle-fullscreen'),
  toggleAlwaysOnTop: () => ipcRenderer.invoke('toggle-always-on-top'),
  getAlwaysOnTop: () => ipcRenderer.invoke('get-always-on-top'),
  minimizeWindow: () => ipcRenderer.invoke('minimize-window'),
  hideWindow: () => ipcRenderer.invoke('hide-window'),
  showWindow: () => ipcRenderer.invoke('show-window'),
  quitApp: () => ipcRenderer.invoke('quit-app'),
  openInVlc: (url) => ipcRenderer.invoke('open-in-vlc', url),
  getLibVlcStatus: () => ipcRenderer.invoke('get-libvlc-status'),
  playLibVlc: (payload) => ipcRenderer.invoke('libvlc-play', payload),
  controlLibVlc: (payload) => ipcRenderer.invoke('libvlc-control', payload),
  toggleLibVlcPageFullscreen: (attemptId) => attemptId
    ? ipcRenderer.invoke('libvlc-toggle-page-fullscreen', { attemptId })
    : ipcRenderer.invoke('libvlc-toggle-page-fullscreen'),
  exitLibVlcFullscreen: (attemptId) => attemptId
    ? ipcRenderer.invoke('libvlc-exit-fullscreen', { attemptId })
    : ipcRenderer.invoke('libvlc-exit-fullscreen'),
  setLibVlcSurfaceVisible: (visible, attemptId) => attemptId
    ? ipcRenderer.invoke('libvlc-set-surface-visible', { visible: !!visible, attemptId })
    : ipcRenderer.invoke('libvlc-set-surface-visible', !!visible),
  notifyLibVlcLayoutChange: (attemptId) => attemptId
    ? ipcRenderer.invoke('libvlc-layout-changed', { attemptId })
    : ipcRenderer.invoke('libvlc-layout-changed'),
  onLibVlcPlaybackEvent: (cb) => {
    if (typeof cb !== 'function') return () => {};
    const listener = (_event, payload) => cb(payload);
    ipcRenderer.on('libvlc-playback-event', listener);
    return () => ipcRenderer.removeListener('libvlc-playback-event', listener);
  },
  onLibVlcStatus: (cb) => {
    if (typeof cb !== 'function') return () => {};
    const listener = (_event, status) => cb(status);
    ipcRenderer.on('libvlc-engine-status', listener);
    return () => ipcRenderer.removeListener('libvlc-engine-status', listener);
  },
  setNetworkPreferences: (prefs) => ipcRenderer.invoke('set-network-preferences', prefs),
  setPlaybackActive: (active) => ipcRenderer.invoke('set-playback-active', active),
  getResourceUsage: () => ipcRenderer.invoke('get-resource-usage'),
  downloadVerifiedUpdate: (payload) => ipcRenderer.invoke('download-verified-update', payload),
  onUpdateDownloadProgress: (cb) => {
    if (typeof cb !== 'function') return () => {};
    const listener = (_event, progress) => cb(progress);
    ipcRenderer.on('update-download-progress', listener);
    return () => ipcRenderer.removeListener('update-download-progress', listener);
  },
  openEpgFile: (extensions) => ipcRenderer.invoke('open-epg-file', extensions),
  getCachedEpg: () => ipcRenderer.invoke('get-cached-epg'),
  cacheEpg: (content) => ipcRenderer.invoke('cache-epg', content),
  onTrayCommand: (cb) => {
    if (typeof cb !== 'function') return () => {};
    const listener = (_event, cmd) => cb(cmd);
    ipcRenderer.on('tray-command', listener);
    return () => ipcRenderer.removeListener('tray-command', listener);
  },
  platform: process.platform,
});
