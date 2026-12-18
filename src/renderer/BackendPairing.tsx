import { ui } from "./uiLanguage";
import React, { useEffect, useState } from "react";
import QRCode from "qrcode";
import { QrCode, X } from "lucide-react";

export function BackendPairing({ invoke }: { invoke: (method: string) => Promise<unknown> }) {
  const [image, setImage] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [expires, setExpires] = useState(0);
  useEffect(() => {
    if (!expires) return;
    const discard = () => { setImage(""); setExpires(0); };
    const timer = window.setTimeout(discard, Math.max(0, expires - Date.now()));
    const wake = () => { if (Date.now() >= expires) discard(); };
    window.addEventListener("focus", wake);
    return () => { clearTimeout(timer); window.removeEventListener("focus", wake); };
  }, [expires]);
  async function issue() {
    setBusy(true);
    setError("");
    try {
      const ticket = await invoke("backend.pair") as { expires: string };
      const qr = await QRCode.toDataURL(JSON.stringify(ticket), { width: 720, margin: 4, errorCorrectionLevel: "M" });
      setExpires(Date.parse(ticket.expires));
      setImage(qr);
    } catch (e) { setError((e as Error).message); }
    finally { setBusy(false); }
  }
  return <section className="backend-pairing">
    {image ? <>
      <p>{ui("In ADIS KI auf Android unter Einstellungen den QR-Code scannen. Nur deinem Handy zeigen. Der Code erlaubt Zugriff auf dein Backend.")}</p>
      <img alt={ui("Android-Kopplung")} src={image} width="338" height="338" style={{ maxWidth: "100%", height: "auto", borderRadius: 12 }} />
      <p className="muted">{ui("Gültig bis")} {new Date(expires).toLocaleTimeString()}</p>
      <button className="outline" onClick={() => { setImage(""); setExpires(0); }}><X size={14} />{ui("Ausblenden")}</button>
    </> : <button className="outline" disabled={busy} onClick={() => void issue()}>
      <QrCode size={14} />{ui("Android verbinden")}
    </button>}
    {error && <p role="alert">{error}</p>}
  </section>;
}
