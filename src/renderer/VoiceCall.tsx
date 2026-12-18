import { ui } from "./uiLanguage";
import React, { useEffect, useRef, useState } from "react";
import { Mic, MicOff, PhoneOff, X } from "lucide-react";
import { speechChunks } from "../shared/speechText";
type Phase = "starting" | "listening" | "thinking" | "speaking" | "paused" | "ending";
export function VoiceCall({ invoke, send, close }: { invoke: (method: string, args?: any) => Promise<any>; send: (text: string) => Promise<string>; close: () => void }) {
  const callId = useRef(crypto.randomUUID()).current;
  const generation = useRef(0);
  const voice = (method: string, args?: any) => invoke(method, { ...args, callId });
  const [phase, setPhase] = useState<Phase>("starting");
  const [error, setError] = useState("");
  const [heard, setHeard] = useState("");
  const [draft, setDraft] = useState("");
  const acceptUtterance = useRef<(text: string) => void>(() => {});
  const alive = useRef(true), speaking = useRef(false), ending = useRef(false), processing = useRef(false);
  const audio = useRef<HTMLAudioElement | undefined>(undefined);
  const sendRef = useRef(send); sendRef.current = send;
  const cancelAudio = useRef<(() => void) | undefined>(undefined);
  const url = useRef("");
  const clearAudio = () => { const player = audio.current; audio.current = undefined; if (player) { player.onended = null; player.onerror = null; player.pause(); } const cancel = cancelAudio.current; cancelAudio.current = undefined; cancel?.(); if (url.current) URL.revokeObjectURL(url.current); url.current = ""; };
  const speak = async (text: string, goodbye = false, token = generation.current) => {
    const parts = speechChunks(text, 420);
    const fetch = (part: string) => voice("voice.speak", { text: part })
      .then(value => ({ value }), error => ({ error }));
    let next = parts[0] && fetch(parts[0]);
    for (let index = 0; index < parts.length; index++) {
    if (!alive.current || token !== generation.current || (ending.current && !goodbye)) return;
    const clip = await next;
    if (!clip || "error" in clip) throw clip && "error" in clip ? clip.error : new Error(ui("Sprachausgabe fehlt"));
    if (!alive.current || token !== generation.current || (ending.current && !goodbye)) return;
    clearAudio();
    const bytes = Uint8Array.from(atob(clip.value.wave), c => c.charCodeAt(0));
    url.current = URL.createObjectURL(new Blob([bytes], { type: "audio/wav" }));
    const player = new Audio(url.current); audio.current = player;
    next = parts[index+1] && fetch(parts[index+1]);
    await new Promise<void>((resolve, reject) => { cancelAudio.current = resolve; player.onended = () => resolve(); player.onerror = () => reject(new Error(ui("Sprachausgabe kann nicht abgespielt werden"))); void player.play().catch(reject); });
    }
  };
  const resume = async (token = generation.current) => { if (!alive.current || ending.current || token !== generation.current) return; await voice("voice.resume"); if (alive.current && !ending.current && token === generation.current) setPhase("listening"); };
  useEffect(() => {
    alive.current = true; ending.current = false;
    const token = ++generation.current;
    const current = () => alive.current && !ending.current && generation.current === token;
    void (async () => {
      const status = await voice("voice.status");
      if (!current()) return;
      if (!status.recognition.ready) throw new Error(status.recognition.message || ui("Deutsche Windows-Spracherkennung fehlt"));
      if (!status.synthesis.ready) throw new Error(ui("Lokale Piper-Stimme am Backend ist nicht bereit"));
      if (current()) { await voice("voice.open"); if (current()) setPhase("listening"); }
    })().catch(e => { if (current()) { setError(e.message); setPhase("paused"); } });
    acceptUtterance.current = (text: string) => {
      if (!current() || processing.current) return;
      processing.current = true; setDraft(""); setHeard(text); setError(""); setPhase("thinking");
      void (async () => {
        await voice("voice.pause");
        if (!current()) return;
        const reply = await sendRef.current(text);
        if (!current()) return;
        if (!reply.trim()) throw new Error(ui("Keine abgeschlossene Sprachantwort erhalten"));
        speaking.current = true; setPhase("speaking"); await speak(reply, false, token); speaking.current = false;
        await resume(token);
      })().catch(e => { if (current()) { setError(e.message); setPhase("paused"); } }).finally(() => { if (generation.current === token) processing.current = false; });
    };
    const off = window.adis.onEvent((event: any) => {
      if (event.type !== "voice" || event.callId !== callId || !current()) return;
      if (event.kind === "error") { setError(event.message); setPhase("paused"); return; }
      if (event.kind !== "text" || !event.text?.trim() || processing.current) return;
      if (typeof event.confidence === "number" && event.confidence < 0.55) {
        setDraft(event.text); setHeard(event.text); setPhase("paused"); setError(ui("Nicht sicher verstanden. Prüfe den Text oder sprich noch einmal."));
        void voice("voice.pause").catch(() => {}); return;
      }
      acceptUtterance.current(event.text);
    });
    return () => { generation.current++; alive.current = false; ending.current = true; acceptUtterance.current = () => {}; off(); clearAudio(); void voice("voice.close").catch(() => {}); };
  }, []);
  const end = async () => {
    if (ending.current) return; ending.current = true; const token = ++generation.current; setPhase("ending");
    clearAudio(); await voice("voice.close").catch(() => {});
    if (processing.current && !speaking.current) await invoke("agent.stop").catch(() => {});
    try { await Promise.race([speak(ui("Tschüss! Bis bald."), true, token), new Promise(resolve => setTimeout(resolve, 2500))]); } catch { /* Closing always remains available. */ }
    close();
  };
  const labels: Record<Phase,string> = { starting: ui("Sprachmodus startet …"), listening: ui("Ich höre dir zu"), thinking: ui("ADIS arbeitet …"), speaking: ui("ADIS spricht"), paused: ui("Mikrofon pausiert"), ending: ui("Bis bald!") };
  return <div className="voice-backdrop" data-call-id={callId} role="dialog" aria-modal="true" aria-label={ui("Mit ADIS KI telefonieren")}>
    <div className="voice-call"><button className="voice-x" aria-label={ui("Anruf beenden")} onClick={() => void end()}><X /></button>
      <span className="voice-eyebrow">{ui("ADIS KI · Sprachgespräch")}</span>
      <div className={`voice-orb ${phase}`} aria-label={labels[phase]}><i/><i/><i/></div>
      <h2>{labels[phase]}</h2><p className="voice-heard">{heard || ui("Sprich ganz natürlich. Mikrofon und Stimme laufen lokal.")}</p>
      {error && <p role="alert" className="voice-error">{error}</p>}
      {draft && <div className="voice-draft"><input aria-label={ui("Erkannten Text prüfen")} value={draft} onChange={e => setDraft(e.target.value)}/><button onClick={() => acceptUtterance.current(draft)} disabled={!draft.trim()}>{ui("Nachricht senden")}</button></div>}
      <div className="voice-controls"><button disabled={phase !== "listening" && phase !== "paused"} aria-label={phase === "listening" ? ui("Mikrofon pausieren") : ui("Mikrofon fortsetzen")} onClick={() => { void (phase === "listening" ? voice("voice.pause").then(() => setPhase("paused")) : resume()).catch(e => setError(e.message)); }}>{phase === "listening" ? <Mic/> : <MicOff/>}</button><button className="voice-hangup" aria-label={ui("Auflegen")} onClick={() => void end()}><PhoneOff/></button></div>
      <small>{ui("Zum Beenden auflegen. Anschließend kannst du weiterschreiben.")}</small>
    </div>
  </div>;
}
