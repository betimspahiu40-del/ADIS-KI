import { ui } from "./uiLanguage";
import React, { useEffect, useState } from "react";
import QRCode from "qrcode";
import { Laptop, Link2, X } from "lucide-react";

type Invitation = { code: string; qr: string; expires: string };
type Link = { id: string; created: string };

export function PhoneConnectPanel({ invoke }: { invoke: (method: string, args?: any) => Promise<any> }) {
  const [open, setOpen] = useState(false);
  const [invitation, setInvitation] = useState<Invitation>();
  const [qr, setQr] = useState("");
  const [links, setLinks] = useState<Link[]>([]);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  async function issue() {
    setBusy(true);
    setError("");
    setInvitation(undefined);
    setQr("");
    try {
      const next: Invitation = await invoke("phone.connect.issue");
      setQr(await QRCode.toDataURL(next.qr, { width: 256, margin: 4 }));
      setInvitation(next);
    } catch (e) {
      setError((e as Error).message);
    } finally { setBusy(false); }
  }
  useEffect(() => {
    if (!open) return;
    let active = true;
    const refresh = async () => {
      try {
        const next: Link[] = await invoke("phone.connect.links");
        if (active) setLinks(next);
      } catch (e) { if (active) setError((e as Error).message); }
    };
    void refresh();
    const timer = window.setInterval(() => {
      void refresh();
      setInvitation(value => value && Date.parse(value.expires) <= Date.now() ? undefined : value);
    }, 3000);
    return () => { active = false; window.clearInterval(timer); };
  }, [open, invoke]);

  return <section className="card">
    <h3>Phone Connect</h3>
    <p className="muted">{ui("Desktop-Chats, Fortschritt und Skripte auf deinem verbundenen Android-Gerät ansehen.")}</p>
    <button className="outline" onClick={() => {
      if (open) { setOpen(false); setInvitation(undefined); setQr(""); }
      else { setOpen(true); void issue(); }
    }}>{open ? <X size={16}/> : <Laptop size={16}/>} {open ? ui("Schließen") : ui("Handy koppeln")}</button>
    {open && <div className="phone-connect-content">
      <p>{ui("Öffne in ADIS KI Android das Laptop-Symbol. Scanne den QR-Code oder gib die drei Ziffern ein.")}</p>
      {invitation ? <div className="phone-connect-code">
        <img src={qr} width={180} height={180} alt={ui("Phone-Connect-Kopplungscode")}/>
        <div><strong>{invitation.code}</strong><p className="muted">{ui("Einmalig · zwei Minuten gültig")}</p></div>
      </div> : <button className="outline" disabled={busy} onClick={() => void issue()}>
        <Link2 size={16}/> {busy ? ui("Code wird erstellt …") : ui("Neuen Code erstellen")}
      </button>}
      {links.map((link, index) => <div className="settings-row" key={link.id}>
        <span>{ui("Android-Gerät")} {index+1} {ui("verbunden")}</span>
        <button className="outline" onClick={() => {
          void invoke("phone.connect.unlink", { id: link.id })
            .then(() => setLinks(values => values.filter(value => value.id !== link.id)))
            .catch(e => setError(e.message));
        }}>{ui("Trennen")}</button>
      </div>)}
      {error && <p role="alert">{error}</p>}
    </div>}
  </section>;
}
