import { BrowserWindow, screen } from "electron";
let overlays: BrowserWindow[] = [];
let generation = 0;
export function hideObservationOverlay() {
  generation++;
  for (const w of overlays) if (!w.isDestroyed()) w.destroy();
  overlays = [];
}
export async function showObservationOverlay(displayId?: string) {
  hideObservationOverlay();
  const current = generation;
  const displays = displayId
    ? screen.getAllDisplays().filter((d) => String(d.id) === displayId)
    : screen.getAllDisplays();
  for (const d of displays) {
    if (current !== generation) return;
    const w = new BrowserWindow({
      ...d.bounds,
      frame: false,
      transparent: true,
      resizable: false,
      movable: false,
      focusable: false,
      skipTaskbar: true,
      alwaysOnTop: true,
      show: false,
      title: "ADIS Bildschirmfreigabe",
      hasShadow: false,
      webPreferences: {
        sandbox: true,
        contextIsolation: true,
        nodeIntegration: false,
        webSecurity: true,
      },
    });
    w.setIgnoreMouseEvents(true);
    w.setAlwaysOnTop(true, "screen-saver");
    overlays.push(w);
    await w.loadURL(
      "data:text/html," +
        encodeURIComponent(`<!doctype html><meta http-equiv="Content-Security-Policy" content="default-src 'none';style-src 'unsafe-inline'"><style>
      html,body{margin:0;width:100%;height:100%;overflow:hidden;background:transparent;pointer-events:none}
      .dot{position:fixed;left:12px;top:50%;width:13px;height:13px;border-radius:50%;background:#51a6ff;box-shadow:0 0 0 7px #2987ff33,0 0 24px #2987ff;animation:pulse 1.1s ease-in-out infinite,fade .5s 3.7s both}
      .edge{position:fixed;inset:1px;border:3px solid #4a9fff;border-radius:14px;box-shadow:inset 0 0 18px #2987ff99;opacity:0;animation:edge-in .7s 4s forwards,glow 2.5s 4.7s ease-in-out infinite alternate}
      @keyframes pulse{50%{transform:scale(.75);box-shadow:0 0 0 12px #2987ff11,0 0 20px #2987ff}}
      @keyframes fade{to{opacity:0}}@keyframes edge-in{to{opacity:.85}}@keyframes glow{to{opacity:.5;box-shadow:inset 0 0 30px #2987ff77}}
      @media(prefers-reduced-motion:reduce){.dot{animation:fade .1s 4s both}.edge{animation:edge-in .1s 4s forwards}}
      </style><div class="dot"></div><div class="edge"></div>`),
    );
    if (current !== generation) {
      if (!w.isDestroyed()) w.destroy();
      return;
    }
    if (!w.isDestroyed()) w.showInactive();
  }
}
