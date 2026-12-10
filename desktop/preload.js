const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('desktopAPI', {
  setStreamHeaders: (payload) => ipcRenderer.invoke('set-stream-headers', payload),
  openM3uFile: () => ipcRenderer.invoke('open-m3u-file'),
  saveTextFile: (opts) => ipcRenderer.invoke('save-text-file', opts),
  getAppVersion: () => ipcRenderer.invoke('get-app-version'),
  openExternal: (url) => ipcRenderer.invoke('open-external', url),
  toggleFullscreen: () => ipcRenderer.invoke('toggle-fullscreen'),
  platform: process.platform,
});
