import { ui } from "./uiLanguage";
import React,{useEffect,useState} from "react";
type Prefs={imageResolution:string;videoResolution:string;videoSeconds:number;videoFps:number;quality:string;sound:boolean;narration:boolean};
export function MediaSettings(){
  const [prefs,setPrefs]=useState<Prefs>();const[busy,setBusy]=useState(false);const[message,setMessage]=useState("");
  async function load(){try{const r=await window.adis.invoke("generation.preferences.get");if(!r.ok)throw Error(r.error);setPrefs(r.value);}catch(e){setMessage((e as Error).message);}}
  useEffect(()=>{void load();},[]);
  async function save(key:keyof Prefs,value:unknown){setBusy(true);try{const r=await window.adis.invoke("generation.preferences.save",{[key]:value});if(!r.ok)throw Error(r.error);setPrefs(r.value);setMessage(ui("Gespeichert · gilt für neue Medienaufträge"));}catch(e){setMessage((e as Error).message);}finally{setBusy(false);}}
  const row=(key:keyof Prefs,label:string,values:[string,string][])=> <div className="settings-row" key={key}><label htmlFor={`media-${key}`}>{label}</label><select id={`media-${key}`} disabled={busy||!prefs} value={String(prefs?.[key]??"")} onChange={e=>void save(key,key==="videoSeconds"||key==="videoFps"?Number(e.target.value):e.target.value)}>{values.map(([value,text])=><option value={value} key={value}>{text}</option>)}</select></div>;
  return <section className="card"><h3>{ui("Bilder & Videos")}</h3>
    <p className="muted small">{ui("4K-Ausgaben werden mit KI verbessert und hochskaliert. Die native Modellauflösung ist geringer. Höhere Bildraten verwenden berechnete Zwischenbilder.")}</p>
    {row("imageResolution",ui("Bildauflösung"),[["1024","1024 × 1024"],["2048","2048 × 2048"],["4k","4K · 3840 × 2160"],["4k-square",ui("4K Quadrat · 4096 × 4096")]])}
    {row("videoResolution",ui("Videoauflösung"),[["native",ui("Modellauflösung · 576 × 320")],["720p","HD · 1280 × 720"],["1080p","Full HD · 1920 × 1080"],["4k","4K · 3840 × 2160"]])}
    {row("videoSeconds",ui("Cliplänge"),[2,5,10,15,20,30].map(n=>[String(n),`${n} Sekunden`]))}
    {row("videoFps",ui("Bildrate"),[4,8,12,24,30].map(n=>[String(n),`${n} Bilder/s${n===4?ui(" · nativ"):ui(" · interpoliert")}`]))}
    {row("quality",ui("Detailgrad"),[["balanced",ui("Ausgewogen")],["high",ui("Mehr Details · langsamer")]])}
    {([['sound',ui("Generierte Geräusche")],['narration',ui("Deutsche Erzählstimme")]] as const).map(([key,label])=><div className="settings-row" key={key}><label htmlFor={`media-${key}`}>{label}</label><input id={`media-${key}`} type="checkbox" checked={prefs?.[key]??true} disabled={busy||!prefs} onChange={e=>void save(key,e.target.checked)}/></div>)}
    <p className="muted small">{ui("Standard: 10 Sekunden. Neue Bewegung wird in überlappenden Fenstern erzeugt; längere Clips benötigen mehr Rechenzeit.")}</p>
    {message&&<p role="status" className="small">{message}</p>}{!prefs&&<button onClick={()=>void load()}>{ui("Erneut laden")}</button>}
  </section>;
}
