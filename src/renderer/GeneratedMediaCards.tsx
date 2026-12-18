import { ui, deviceLanguage } from "./uiLanguage";
import React, { useState } from "react";
import { Download, Package, FileArchive } from "lucide-react";
import { buildArtifact, mediaType, mediaUrl } from "../shared/generatedMedia";

export function GeneratedMediaCards({ message, save }: { message: any; save: (name: string) => Promise<unknown> }) {
  const [errors, setErrors] = useState<Record<string, string>>({});
  const files = Array.isArray(message.artifacts) ? message.artifacts : [];
  const builds = files.filter((f: any) => typeof f?.name === "string" && buildArtifact(f.name));
  return <>
    {builds.length > 0 && <section className="build-downloads" aria-label={ui("Ergebnisse")}>
      {builds.map((file: any) => {
        const archive = /\.(zip|tar\.gz)$/i.test(file.name);
        return <div key={file.name}>
          <div className="build-header">
            {archive ? <FileArchive size={23}/> : <Package size={28}/>}
            <strong>{file.name}</strong>
            {Number.isFinite(file.size) && <small>{new Intl.NumberFormat(deviceLanguage, {maximumFractionDigits: 1}).format(file.size / 1024)} KB</small>}
          </div>
          <button className={archive ? "archive" : ""} onClick={async () => {
            setErrors(prev => ({ ...prev, [file.name]: "" }));
            try { await save(file.name); }
            catch (error) { setErrors(prev => ({ ...prev, [file.name]: (error as Error).message })); }
          }}><Download size={15}/>{archive ? ui("Archiv") : file.name.split(".").pop().toUpperCase()} {ui("herunterladen")}</button>
          {errors[file.name] && <p role="status">{errors[file.name]}</p>}
        </div>;
      })}
    </section>}
    {files.map((file: any) => {
    if (typeof file?.name !== "string") return null;
    const type = mediaType(file.name), url = mediaUrl(file.name);
    if (!type || !url) return null;
    const provenance = file.generation || message.generation;
    return <section className="generated-media" key={file.name} aria-label={type.startsWith("video/") ? ui("Generiertes Video") : ui("Generiertes Bild")}>
      {type.startsWith("video/")
        ? <video controls preload="metadata" src={url} onError={() => setErrors(e => ({ ...e, [file.name]: ui("Video konnte nicht geladen werden. Backend-Verbindung prüfen.") }))} />
        : <img loading="lazy" src={url} alt={file.name} onError={() => setErrors(e => ({ ...e, [file.name]: ui("Bild konnte nicht geladen werden. Backend-Verbindung prüfen.") }))} />}
      <div className="generated-media-info"><strong>{file.name}</strong><span>{Number.isFinite(file.size) ? `${(file.size / 1048576).toFixed(1)} MB` : ""}</span></div>
      {provenance?.ownWeights === false && <small>{ui("Profil auf Basis von")} {provenance.baseModel || ui("lokalem Basismodell")} {ui("· keine neu trainierten Gewichte")}</small>}
      {errors[file.name] && <p role="status">{errors[file.name]}</p>}
      <button onClick={() => void save(file.name).catch(error => setErrors(e => ({ ...e, [file.name]: (error as Error).message })))}><Download size={14} /> {ui("Speichern")}</button>
    </section>;
  })}</>;
}
