export async function freshPaintSource(
  sources: { id: string; name: string }[],
  previous: ReadonlySet<number> | undefined,
  isPaint: (id: string) => Promise<boolean>,
) {
  let selected: string | undefined;
  for (const { id, name } of sources) {
    const handle = /^window:(\d+):/.exec(id);
    if (!handle || previous?.has(Number(handle[1]))) continue;
    if (!/(^|[-–—]\s*)Paint$/i.test(name) || !await isPaint(id)) continue;
    if (selected) throw new Error("Mehrere neue Paint-Fenster erkannt. Keine Zeichnung geändert.");
    selected = id;
  }
  return selected;
}

// Require a change along the stroke, not just a moving pointer or window chrome.
export function strokeChanged(
  before: Buffer, after: Buffer, width: number, height: number,
  [x,y]: [number,number], [x2,y2]: [number,number],
) {
  if (!width || !height || before.length !== width*height*4 || before.length !== after.length) return false;
  const radius = Math.min(7, Math.max(1, Math.floor(Math.hypot(x2-x,y2-y)/12)));
  let hits = 0;
  for (const fraction of [.16,.33,.5,.67,.84]) {
    const px = Math.round(x+(x2-x)*fraction);
    const py = Math.round(y+(y2-y)*fraction);
    let changed = 0;
    for (let row=Math.max(0,py-radius); row<=Math.min(height-1,py+radius); row++) {
      for (let col=Math.max(0,px-radius); col<=Math.min(width-1,px+radius); col++) {
        const i = (row*width+col)*4;
        if ([0,1,2].some(c => Math.abs(before[i+c]-after[i+c]) >= 40)) changed++;
      }
    }
    if (changed >= 2) hits++;
  }
  return hits >= 3;
}
