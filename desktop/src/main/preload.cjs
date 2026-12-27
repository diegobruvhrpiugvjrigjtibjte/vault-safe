// The only door between the window and the app: named calls and events, nothing else.
const { contextBridge, ipcRenderer, webUtils } = require('electron');

contextBridge.exposeInMainWorld('safe', {
  call: (name, ...args) => ipcRenderer.invoke('call', String(name), args),
  on: (fn) => { ipcRenderer.on('event', (_e, name, data) => fn(name, data)); },
  paths: (files) => [...files].map((f) => webUtils.getPathForFile(f)).filter(Boolean),
});
