import { contextBridge, ipcRenderer } from "electron";
contextBridge.exposeInMainWorld("adis", {
  runtime: {
    sandboxed: process.sandboxed,
    contextIsolated: process.contextIsolated,
  },
  invoke: (method: string, args?: unknown) =>
    ipcRenderer.invoke("adis:request", method, args),
  onEvent: (callback: (event: unknown) => void) => {
    const listener = (_event: unknown, data: unknown) => callback(data);
    ipcRenderer.on("adis:event", listener);
    return () => ipcRenderer.removeListener("adis:event", listener);
  },
});
