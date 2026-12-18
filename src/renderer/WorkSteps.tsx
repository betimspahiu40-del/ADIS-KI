import { ui } from "./uiLanguage";
import React from "react";
import { Check, ChevronDown, Copy, TerminalSquare } from "lucide-react";

export type WorkStep = { id: string; started?: string; label: string; script?: string; detail?: string; note?: string; durationMs?: number; phase: "requested" | "finished" | "failed" };

export function stepGroups(steps: WorkStep[]) {
  const groups: { steps: WorkStep[]; note?: string }[] = [];
  let pending: WorkStep[] = [];
  let previous = "";
  for (const step of steps) {
    pending.push(step);
    const note = step.phase === "finished" ? step.note?.trim() : "";
    if (note && note !== previous) {
      groups.push({ steps: pending, note });
      previous = note;
      pending = [];
    }
  }
  if (pending.length) groups.push({ steps: pending });
  return groups;
}

function CopyDetail({ value }: { value: string }) {
  const [state, setState] = React.useState("");
  return <button type="button" className="copy-work-detail" onClick={async () => {
    try {
      const result = await window.adis.invoke("clipboard.write", { text: value });
      setState(result.ok ? ui("Kopiert") : ui("Kopieren fehlgeschlagen"));
    } catch { setState(ui("Kopieren fehlgeschlagen")); }
  }}>{state === ui("Kopiert") ? <Check size={14} /> : <Copy size={14} />}{state || ui("Fehler kopieren")}</button>;
}

export function WorkSteps({ steps }: { steps?: WorkStep[] }) {
  if (!steps?.length) return null;
  return <div className="work-timeline">{stepGroups(steps).map(group =>
    <React.Fragment key={group.steps[0].id}>
      <StepGroup steps={group.steps} />
      {group.note && <p className="work-note">{group.note}</p>}
    </React.Fragment>
  )}</div>;
}

function StepGroup({ steps }: { steps: WorkStep[] }) {
  const active = steps?.find(step => step.phase === "requested");
  const [now, setNow] = React.useState(Date.now);
  React.useEffect(() => {
    if (!active?.started) return;
    setNow(Date.now());
    const timer = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(timer);
  }, [active?.started]);
  const start = Date.parse(active?.started || "");
  const failures = steps.filter(s => s.phase === "failed").length;
  const caption = active ? ui(active.label) : steps.length === 1 ? ui(steps[0].label) : steps.length + ui(" Arbeitsschritte");
  return <details className="work-step">
    <summary><TerminalSquare size={16}/><span role="status">{caption}
      {active ? ui(" läuft") : failures ? " · " + failures + ui(" fehlgeschlagen") : steps.length === 1 ? ui(" · erledigt") : ""}
      </span>{Number.isFinite(start) && <time> · {Math.max(0, Math.floor((now-start)/1000))} s</time>}<ChevronDown size={15}/></summary>
    <ol className="work-step-list">{steps.map(step => <li key={step.id} data-phase={step.phase}>
      <TerminalSquare size={14}/> <span>{ui(step.label)} · {step.phase === "finished" ? ui("Erledigt") : step.phase === "failed" ? ui("Fehler") : ui("Läuft")}
        {typeof step.durationMs === "number" && step.durationMs >= 1000 ? " · " + Math.floor(step.durationMs / 1000) + " s" : ""}</span>
      {step.detail && <div>{step.detail}</div>}
      {step.phase === "failed" && step.detail && <CopyDetail value={step.detail} />}
      {step.script && <details><summary><TerminalSquare size={14}/> {ui("Skript")}</summary><pre>{step.script}</pre></details>}
    </li>)}</ol>
  </details>;
}
