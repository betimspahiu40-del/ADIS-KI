import { ui } from "./uiLanguage";
import { useState } from "react";
import { Download, FolderOpen } from "lucide-react";

type PluginItem = { id:string; name:string; version:string; kind:string; manifest:string; installed:boolean };
type Preview = { token:string; items:PluginItem[]; issues:string[] };

export function PluginImport({ invoke, onAdded }: {
  invoke: (method:string, args?: unknown) => Promise<any>;
  onAdded: () => Promise<unknown>;
}) {
  const [preview, setPreview] = useState<Preview | null>(null);
  const [selected, setSelected] = useState<string[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  async function inspect(mode: "file" | "folder") {
    setBusy(true);
    setError("");
    try {
      const next: Preview | null = await invoke("plugin.preview", {mode});
      if (next) {
        setPreview(next);
        setSelected(next.items.filter(item => !item.installed).map(item => item.id));
      }
    } catch (e) { setPreview(null); setError((e as Error).message); }
    finally { setBusy(false); }
  }
  async function add() {
    if (!preview || !selected.length) return;
    setBusy(true);
    setError("");
    try {
      await invoke("plugin.add",{token:preview.token, ids:selected});
      setPreview(null);
      await onAdded();
    } catch (e) { setError((e as Error).message); }
    finally { setBusy(false); }
  }
  return <section className="card plugin-import">
    <h3>{ui("Plugins importieren")}</h3>
    <div className="plugin-import-actions">
      <button className="outline" disabled={busy} onClick={() => void inspect("file")}><Download size={15}/> {ui("JSON oder ZIP")}</button>
      <button className="outline" disabled={busy} onClick={() => void inspect("folder")}><FolderOpen size={15}/> {ui("Ordner")}</button>
    </div>
    {error && <p role="alert">{error}</p>}
    {preview && <div aria-live="polite">
      <p>{preview.items.length} {preview.items.length === 1 ? ui("Plugin gefunden") : ui("Plugins gefunden")}</p>
      <ul className="plugin-preview-list">
        {preview.items.map(item => <li key={item.id}>
          <label>
            <input type="checkbox" disabled={item.installed || busy} checked={selected.includes(item.id)}
              onChange={event => setSelected(current => event.target.checked ? [...current,item.id] : current.filter(id => id !== item.id))}/>
            <span>{item.name} <small>· {item.version} · MCP{item.installed ? ui(" · vorhanden") : ""}</small><small>{item.manifest}</small></span>
          </label>
        </li>)}
      </ul>
      {preview.issues.map(issue => <p className="muted small" key={issue}>{issue}</p>)}
      <div className="plugin-import-actions">
        <button className="primary" disabled={busy || !selected.length} onClick={() => void add()}>{ui("Hinzufügen")}{selected.length > 1 ? " (" + selected.length + ")" : ""}</button>
        <button className="outline" disabled={busy} onClick={() => setPreview(null)}>{ui("Abbrechen")}</button>
      </div>
    </div>}
  </section>;
}
