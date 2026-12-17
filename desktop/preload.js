const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('desktopAPI', {
  setStreamHeaders: (payload) => ipcRenderer.invoke('set-stream-headers', payload),
  openM3uFile: () => ipcRenderer.invoke('open-m3u-file'),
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
  setNetworkPreferences: (prefs) => ipcRenderer.invoke('set-network-preferences', prefs),
  setPlaybackActive: (active) => ipcRenderer.invoke('set-playback-active', active),
  onTrayCommand: (cb) => {
    if (typeof cb !== 'function') return () => {};
    const listener = (_event, cmd) => cb(cmd);
    ipcRenderer.on('tray-command', listener);
    return () => ipcRenderer.removeListener('tray-command', listener);
  },
  platform: process.platform,
});
