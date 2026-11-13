import React, { useState } from "react";
import { ChevronDown, RotateCcw, Zap } from "lucide-react";
import type { SpeedMode } from "../shared/chatCommands";
const levels = ["light", "medium", "high", "ultra"];
const labels = ["Leicht", "Mittel", "Hoch", "Ultra"];
export function EffortPicker({ level, model, mode, disabled, onLevel, onMode }: { level: string; model: string; mode: SpeedMode; disabled: boolean; onLevel: (v: string) => void; onMode: (v: SpeedMode) => void }) {
  const [open, setOpen] = useState(false);
  const index = Math.max(0, levels.indexOf(level));
  return <div className="effort-control" onBlur={e => { if (!e.currentTarget.contains(e.relatedTarget)) setOpen(false); }} onKeyDown={e => { if (e.key === "Escape") setOpen(false); }}>
    <button className={mode !== "normal" ? "speed-active" : ""} title="Schnellprojektmodus für den nächsten Auftrag" aria-label="Schnellmodus" aria-pressed={mode !== "normal"} disabled={disabled} onClick={() => onMode(mode === "normal" ? "fastdai" : "normal")}><Zap size={16} /></button>
    <button className="effort-trigger" aria-expanded={open} aria-haspopup="dialog" aria-label="Reasoning-Stufe auswählen" disabled={disabled} onClick={() => setOpen(!open)}>{labels[index]}<ChevronDown size={13} /></button>
    {open && <section className="effort-popover" role="dialog" aria-label="Denkaufwand">
      <div className="effort-head"><Zap size={16} /><div><strong>{labels[index]}</strong><small>{model}</small></div><button title="Auf Mittel zurücksetzen" onClick={() => onLevel("medium")}><RotateCcw size={15} /></button></div>
      <div className="effort-slider"><div className="effort-dots">{levels.map((v,i) => <i key={v} style={{ visibility:i===index?"hidden":"visible" }} />)}</div><input aria-label="Reasoning-Stufe" type="range" min="0" max="3" step="1" value={index} onChange={e => onLevel(levels[Number(e.target.value)])} style={{ background: `linear-gradient(90deg,#3986fa ${index / 3 * 100}%,#494a4d 0)` }} /></div>
      <div className="effort-labels"><span>Leicht</span><span>Ultra</span></div>
    </section>}
  </div>;
}
