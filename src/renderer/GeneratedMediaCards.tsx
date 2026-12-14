import React, { useState } from "react";
import { Download, Package, FileArchive } from "lucide-react";
import { buildArtifact, mediaType, mediaUrl } from "../shared/generatedMedia";

export function GeneratedMediaCards({ message, save }: { message: any; save: (name: string) => Promise<unknown> }) {
  const [errors, setErrors] = useState<Record<string, string>>({});
  const files = Array.isArray(message.artifacts) ? message.artifacts : [];
  const builds = files.filter((f: any) => typeof f?.name === "string" && buildArtifact(f.name));
  return <>
    {builds.length > 0 && <section className="build-downloads" aria-label="Ergebnisse">
      {builds.map((file: any) => {
        const archive = /\.(zip|tar\.gz)$/i.test(file.name);
        return <div key={file.name}>
          <div className="build-header">
            {archive ? <FileArchive size={23}/> : <Package size={28}/>}
            <strong>{file.name}</strong>
            {Number.isFinite(file.size) && <small>{new Intl.NumberFormat("de-DE", {maximumFractionDigits: 1}).format(file.size / 1024)} KB</small>}
          </div>
          <button className={archive ? "archive" : ""} onClick={async () => {
            setErrors(prev => ({ ...prev, [file.name]: "" }));
            try { await save(file.name); }
            catch (error) { setErrors(prev => ({ ...prev, [file.name]: (error as Error).message })); }
          }}><Download size={15}/>{archive ? "Archiv" : file.name.split(".").pop().toUpperCase()} herunterladen</button>
          {errors[file.name] && <p role="status">{errors[file.name]}</p>}
        </div>;
      })}
    </section>}
    {files.map((file: any) => {
    if (typeof file?.name !== "string") return null;
    const type = mediaType(file.name), url = mediaUrl(file.name);
    if (!type || !url) return null;
    const provenance = file.generation || message.generation;
    return <section className="generated-media" key={file.name} aria-label={type.startsWith("video/") ? "Generiertes Video" : "Generiertes Bild"}>
      {type.startsWith("video/")
        ? <video controls preload="metadata" src={url} onError={() => setErrors(e => ({ ...e, [file.name]: "Video konnte nicht geladen werden. Backend-Verbindung prüfen." }))} />
        : <img loading="lazy" src={url} alt={file.name} onError={() => setErrors(e => ({ ...e, [file.name]: "Bild konnte nicht geladen werden. Backend-Verbindung prüfen." }))} />}
      <div className="generated-media-info"><strong>{file.name}</strong><span>{Number.isFinite(file.size) ? `${(file.size / 1048576).toFixed(1)} MB` : ""}</span></div>
      {provenance?.ownWeights === false && <small>Profil auf Basis von {provenance.baseModel || "lokalem Basismodell"} · keine neu trainierten Gewichte</small>}
      {errors[file.name] && <p role="status">{errors[file.name]}</p>}
      <button onClick={() => void save(file.name).catch(error => setErrors(e => ({ ...e, [file.name]: (error as Error).message })))}><Download size={14} /> Speichern</button>
    </section>;
  })}</>;
}
