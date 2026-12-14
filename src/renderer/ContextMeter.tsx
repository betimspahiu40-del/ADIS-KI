import React, { useEffect, useRef, useState } from "react";
import type { ContextUsage } from "../shared/protocol";

export function ContextMeter({ value, capacity }: { value?: ContextUsage; capacity?: number }) {
  const [open, setOpen] = useState(false);
  const root = useRef<HTMLDivElement>(null);
  const percent = Math.max(0, Math.min(100, Number(value?.percent) || 0));
  useEffect(() => {
    if (!open) return;
    const outside = (event: MouseEvent) => { if (!root.current?.contains(event.target as Node)) setOpen(false); };
    const escape = (event: KeyboardEvent) => { if (event.key === "Escape") setOpen(false); };
    document.addEventListener("mousedown", outside);
    document.addEventListener("keydown", escape);
    return () => { document.removeEventListener("mousedown", outside); document.removeEventListener("keydown", escape); };
  }, [open]);
  const number = (n: number) => Math.max(0, Math.round(n)).toLocaleString("de-DE");
  return <div className="context-meter" ref={root}>
    <button type="button" className={`context-ring ${percent >= 90 ? "near-full" : ""} ${value?.phase === "compacting" ? "compacting" : ""}`} data-testid="context-meter" aria-label="Kontextnutzung anzeigen" aria-expanded={open} aria-haspopup="dialog" onClick={() => setOpen(v => !v)} title="Kontextnutzung">
      <svg viewBox="0 0 36 36" aria-hidden="true"><circle cx="18" cy="18" r="15" className="context-track" /><circle cx="18" cy="18" r="15" pathLength="100" className="context-progress" strokeDasharray="100" strokeDashoffset={100 - percent} /></svg>
      <span>{value ? `${Math.round(percent)}%` : "—"}</span>
    </button>
    {open && <section className="context-popover" role="dialog" aria-label="Kontextnutzung">
      <div className="context-heading"><strong>Kontext</strong><span>{value?.phase === "compacting" ? "Wird komprimiert …" : "Automatisch verwaltet"}</span></div>
      <div className="context-total">{value ? number(value.usedTokens) : "—"}<small> / {number(value?.capacityTokens || capacity || 0)} Tokens</small></div>
      {!!value && !!capacity && capacity !== value.capacityTokens && <p>Aktuelle Einstellung für neue Anfragen · {number(capacity)} Tokens</p>}
      <p>{value ? `${value.estimated ? "Geschätzte" : "Vom Modell gemeldete"} Nutzung · ${percent.toLocaleString("de-DE")}%` : "Die Nutzung wird bei der nächsten Antwort ermittelt."}</p>
      <div className="context-policy"><span className="context-policy-dot" />Bei 90% wird automatisch komprimiert.</div>
      <p>Der vollständige Chat bleibt erhalten. Frühere Details kann die KI gezielt nachlesen. STOPP bleibt jederzeit verfügbar.</p>
      {!!value?.compactions && <div className="context-history">{number(value.compactions)}× komprimiert{value.compactedAt ? ` · zuletzt ${new Date(value.compactedAt).toLocaleTimeString("de-DE", { hour: "2-digit", minute: "2-digit" })}` : ""}</div>}
    </section>}
  </div>;
}
