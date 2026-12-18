import { ui } from "./uiLanguage";
import { useEffect, useRef, useState } from "react";

type Settings = {
  preset: string; base: string; tone: string;
  pitch: number; speed: number; volume: number; emphasis: number;
};
type Catalog = {
  ready: boolean;
  pitchAvailable: boolean;
  presets: { id: string; label: string }[];
  available: string[];
  preferences: Settings;
};
const tones = [["neutral", ui("Klar")], ["friendly", ui("Freundlich")], ["calm", ui("Ruhig")], ["angry", ui("Verärgert")]];
const sliders = [
  { key: "pitch", label: ui("Tonhöhe"), min: -4, max: 4, scale: 1, unit: " HT" },
  { key: "speed", label: ui("Tempo"), min: 80, max: 120, scale: 100, unit: " %" },
  { key: "volume", label: ui("Lautstärke"), min: 65, max: 125, scale: 100, unit: " %" },
  { key: "emphasis", label: ui("Betonung"), min: 70, max: 130, scale: 100, unit: " %" },
] as const;

export function VoicePreferences({ invoke }: { invoke: (method: string, args?: object) => Promise<any> }) {
  const [open, setOpen] = useState(false);
  const [catalog, setCatalog] = useState<Catalog>();
  const [settings, setSettings] = useState<Settings>();
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState("");
  const audio = useRef<HTMLAudioElement | undefined>(undefined);
  const generation = useRef(0);

  useEffect(() => () => {
    generation.current++;
    audio.current?.pause();
  }, []);

  async function toggle() {
    const token = ++generation.current;
    audio.current?.pause();
    setBusy(false);
    setOpen(!open);
    if (open) return;
    setCatalog(undefined);
    setSettings(undefined);
    setMessage(ui("Stimmen werden geladen …"));
    try {
      const result: Catalog = await invoke("voice.preferences");
      if (token !== generation.current) return;
      if (!result.presets || !result.preferences) throw new Error(ui("Das Backend benötigt das Stimmen-Update."));
      setCatalog(result);
      setSettings(result.preferences);
      setMessage(result.ready ? "" : ui("Piper muss am Laptop eingerichtet sein."));
    } catch (error) {
      if (token === generation.current) setMessage(String(error instanceof Error ? error.message : error));
    }
  }

  async function act(preview: boolean) {
    if (!settings) return;
    const token = ++generation.current;
    setBusy(true);
    setMessage(preview ? ui("Hörprobe wird vorbereitet …") : "");
    try {
      if (preview) {
        const { wave } = await invoke("voice.speak", { text: ui("Hallo, ich bin ADIS. Schön, dass du da bist."), preferences: settings });
        if (token !== generation.current) return;
        const player = new Audio("data:audio/wav;base64," + wave);
        audio.current = player;
        await new Promise<void>((resolve, reject) => {
          player.onended = () => resolve();
          player.onpause = () => resolve();
          player.onerror = () => reject(new Error(ui("Hörprobe konnte nicht abgespielt werden.")));
          void player.play().catch(reject);
        });
        if (token === generation.current) setMessage("");
      } else {
        const saved: Settings = await invoke("voice.savePreferences", { preferences: settings });
        if (token === generation.current) {
          setSettings(saved);
          setMessage(ui("Stimme gespeichert"));
        }
      }
    } catch (error) {
      if (token === generation.current) setMessage(String(error instanceof Error ? error.message : error));
    } finally {
      if (token === generation.current) setBusy(false);
    }
  }

  return <div className="card">
    <button type="button" className="secondary" aria-expanded={open} onClick={() => void toggle()}>{ui("Stimme ändern")}</button>
    {open && <div className="voice-preferences">
      {catalog && settings && <fieldset disabled={busy || !catalog.ready}>
        <label>{ui("Stimme")}
          <select value={settings.preset} onChange={e => setSettings({ ...settings, preset: e.target.value })}>
            {catalog.presets.map(preset => <option key={preset.id} value={preset.id} disabled={!catalog.available.includes(preset.id)}>{preset.label}</option>)}
            <option value="custom">{ui("Eigene Stimme einstellen")}</option>
          </select>
        </label>
        {settings.preset === "custom" && <>
          <label>{ui("Grundstimme")}
            <select value={settings.base} onChange={e => setSettings({ ...settings, base: e.target.value, tone: "neutral" })}>
              <option value="male">Thorsten</option>
              <option value="female" disabled={!catalog.available.includes("female")}>Kerstin</option>
            </select>
          </label>
          {settings.base === "male" && <label>{ui("Stimmung")}
            <select value={settings.tone} onChange={e => setSettings({ ...settings, tone: e.target.value })}>
              {tones.map(([id, label]) => <option key={id} value={id} disabled={id !== "neutral" && !catalog.available.includes(id)}>{label}</option>)}
            </select>
          </label>}
          {sliders.filter(slider => slider.key !== "pitch" || catalog.pitchAvailable).map(slider => {
            const value = Math.round(settings[slider.key] * slider.scale);
            return <label key={slider.key}>{slider.label}<output>{value}{slider.unit}</output>
              <input aria-label={slider.label} type="range" min={slider.min} max={slider.max} step={1} value={value}
                onChange={e => setSettings({ ...settings, [slider.key]: e.target.valueAsNumber / slider.scale })} />
            </label>;
          })}
        </>}
        <div className="voice-preferences-actions">
          <button type="button" className="secondary" onClick={() => void act(true)}>{ui("Hörprobe")}</button>
          <button type="button" className="primary" onClick={() => void act(false)}>{ui("Speichern")}</button>
        </div>
      </fieldset>}
      {message && <p role="status">{message}</p>}
    </div>}
  </div>;
}
