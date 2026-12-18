import { ui, deviceLanguage } from "./uiLanguage";
import React, { useEffect, useState } from "react";
import { RefreshCw } from "lucide-react";
import { changedChatPreferences, type ChatPreferences } from "../shared/chatPreferences";

type Props = {
  invoke: (method: string, args?: unknown) => Promise<ChatPreferences>;
  onCapacity: (capacity: number) => void;
};

const tokens = new Intl.NumberFormat(deviceLanguage);
export function ChatPreferencesCard({ invoke, onCapacity }: Props) {
  const [saved, setSaved] = useState<ChatPreferences>();
  const [draft, setDraft] = useState<ChatPreferences>();
  const [busy, setBusy] = useState(true);
  const [message, setMessage] = useState("");
  const [reload, setReload] = useState(0);
  useEffect(() => {
    let active = true;
    setBusy(true);
    setMessage("");
    void invoke("chat.preferences.get").then((value) => {
      if (!active) return;
      setSaved(value);
      setDraft(value);
      onCapacity(value.num_ctx);
    }).catch((error: Error) => {
      if (active) setMessage(error.message);
    }).finally(() => { if (active) setBusy(false); });
    return () => { active = false; };
  }, [invoke, onCapacity, reload]);

  const patch = saved && draft ? changedChatPreferences(saved, draft) : {};
  const dirty = Object.keys(patch).length > 0;
  const options = [...new Set([512, 1024, 2048, 4096, 8192, 12288, 16384, ...(draft ? [draft.num_ctx] : [])])].sort((a,b) => a - b);
  async function save() {
    if (busy || !dirty) return;
    setBusy(true);
    setMessage("");
    try {
      const value = await invoke("chat.preferences.save", patch);
      setSaved(value);
      setDraft(value);
      onCapacity(value.num_ctx);
      setMessage(ui("Gespeichert. Gilt ab der nächsten Anfrage."));
    } catch (error) {
      setMessage((error as Error).message);
    } finally {
      setBusy(false);
    }
  }
  return <section className="card chat-preferences" aria-labelledby="chat-preferences-heading">
    <h3 id="chat-preferences-heading">{ui("Antworten & Kontext")}</h3>
    <p className="muted small">{ui("Diese Einstellungen gelten für alle Geräte an diesem Backend. Ein Projektprompt ergänzt deine allgemeinen Vorgaben.")}</p>
    {draft && <>
      <div className="settings-row">
        <div>
          <label htmlFor="context-capacity">{ui("Kontextfenster")}</label>
          <span>{ui("Ab 90 % fasst ADIS frühere Inhalte zusammen. Der Chat bleibt erhalten.")}</span>
        </div>
        <select id="context-capacity" disabled={busy} value={draft.num_ctx} onChange={(event) => {
          setDraft({ ...draft, num_ctx: Number(event.target.value) });
          setMessage("");
        }}>
          {options.map(n => <option value={n} key={n}>{tokens.format(n)} {ui("Tokens")}</option>)}
        </select>
      </div>
      <label htmlFor="global-prompt">{ui("Allgemeiner Systemprompt")}</label>
      <textarea id="global-prompt" rows={5} maxLength={8000} disabled={busy} value={draft.systemPrompt}
        onChange={(event) => { setDraft({ ...draft, systemPrompt: event.target.value }); setMessage(""); }} />
      <div className="chat-preference-actions">
        <button type="button" className="primary" disabled={!dirty || busy} onClick={() => void save()}>{ui("Antwortverhalten speichern")}</button>
        <span className="muted small">{tokens.format(draft.systemPrompt.length)} {ui("/ 8.000 Zeichen")}</span>
      </div>
    </>}
    {!draft && !busy && <button className="outline" type="button" onClick={() => setReload(v => v + 1)}><RefreshCw size={15}/> {ui("Erneut laden")}</button>}
    {message && <p role="status" className="small">{message}</p>}
  </section>;
}
