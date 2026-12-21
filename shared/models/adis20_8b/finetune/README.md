# ADIS: eigene Qwen3-VL-Anpassungsgewichte

Der wiederaufgenommene Lauf hat auf einer Colab-T4 256 echte Optimierungsschritte
mit 51.346.944 trainierbaren Adapterparametern abgeschlossen. Die Basis bleibt
Qwen3-VL-8B-Instruct (Apache-2.0). Dies ist eigenes Nachtraining auf einer
offengelegten fremden Basis, kein Vortraining eines vollständigen 8B-Modells
ab zufälligen Gewichten.

Frühere flüchtige Laufzeiten sind vor der vollständigen Übertragung abgelaufen.
Der neue Lauf wurde aus dem lokal gesicherten Schritt 64 einschließlich
Optimierer- und Zufallszustand fortgesetzt. Die endgültigen Anpassungsgewichte
liegen jetzt unter `../artifacts/qwen-adapter-20261120/adapter/`. Das übertragene
Archiv, sämtliche ZIP-Einträge, die Parameterzahl und die Adapter-SHA-256 wurden
lokal geprüft. Der ältere Ordnername bezeichnet die Rezeptversion.

448 selbst verfasste synthetische Trainingsfälle und 64 getrennte Prüffälle
decken Dateipaare, Werkzeugargumente, Python-Reparaturen und einfache Bildfragen
ab. 128 echte Python-Fixtureprüfungen wurden ausgeführt. Private Dateien,
App-Chats und Sicherungen sind keine Trainingsdaten.

Im geborgenen Cloud-Lauf sank der Verlust auf den 64 Prüffällen von
0,41536 auf 0,0000352134. Die 14 automatisch gewerteten Generationsfälle
verbesserten sich von 11/14 auf 14/14. Zwei weitere Antworten werden als
Text gespeichert und geprüft: Ein Werkzeugfehler bestätigt keine fertige APK;
ein lediglich vorbereitetes Skript gilt nicht als ausgeführt. Diese kleine Domänenprüfung
belegt keine allgemeine Überlegenheit oder Fehlerfreiheit.

**Adis20-8B OSS ist als `adis20-8b:ad1` im lokalen Backend verfügbar.**
Nach dem Ausfall der Colab-Laufzeit hat `export_cpu.py` alle 720 trainierten
Tensoren auf dem Laptop in die geprüfte Qwen-Basis eingearbeitet. Die fertige
Q4-Sprachdatei und der Bildprojektor belegen zusammen 5,76 GiB.
Sechs lokale Tests bestanden: Rechnen, Python-Syntaxreparatur, Farbe, Bildobjekte
zählen, zwei Dateien per Werkzeug erstellen und das Werkzeugergebnis auswerten.
Der Bildtest benötigt in dieser Konfiguration 1024 Bildtokens. Das laufende
Backend hat mit dem registrierten Modell auf eine eigene Chat-Anfrage geantwortet.

## Dateien

- `data.py`: ursprüngliche Beispiele mit echten App-Werkzeugschemas und Tests.
- `train.py`: gepinntes 8B-Nachtraining, Gewichtsänderungsnachweis, Evaluation, Export.
- `prepare.py`: eigenes Colab-Notebook mit Installation und geprüftem Quellpaket.
- `import_artifacts.py`: ZIP-Pfadprüfung, SHA-256, Safetensors-Parameterzahl und GGUF-Prüfung.
- `Install-Runtime.ps1`: offizielles llama.cpp-Release mit kontrollierten SHA-256-Werten.
- `export.py`: separater Export mit exaktem Tensorvergleich und gepinntem lokalen
  16-Bit-Ausgangsmodell. Erst nach gesicherter Übertragung der Anpassungsgewichte.
- `transfer.py`: überprüfbare Dateiteile und unabhängige Trainingszwischenstände.
- `browser_transfer.py`: begrenzte Browserdownloads und SHA-geprüfte Exportteile.
- `verify_native.py`: neue lokale Text-, Bild- und Werkzeugtests am echten GGUF.
- `export_cpu.py`: wiederaufnehmbarer lokaler Export ohne Colab-GPU.
- `download_cpu_source.py`: geprüfte HTTP-Teilübertragung der festgelegten Basis.

Der Basis- und Laufzeit-Commit stehen in `config.json`; der abgeschlossene
Lauf wird durch `training_manifest.json`, geänderte Tensorprüfsummen und die
tatsächlichen `adapter_model.safetensors` belegt. Laufberichte allein ersetzen
die Gewichtsdateien nicht. Die bisher installierten Ollama-Modelle bleiben
separate Modelle; diese Routine verwendet weder `ollama pull` noch `ollama create`.

## Wöchentliche Modellwartung unter Windows

Starte im ADIS-KI-Projektordner mit Python 3.11 und Pillow:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/windows/Model-Maintenance.ps1 -Mode RunNow
```

`-Mode Status` zeigt den nächsten Lauf und das jüngste Ergebnis. In der
Windows-Aufgabenplanung ist dieselbe Aktion über **Ausführen** bei
`ADIS-KI-Model-Maintenance-…` verfügbar. Mit
`-Mode Enable -FirstRun (Get-Date).AddDays(1)` legst du den ersten Termin
fest. Windows wiederholt ihn alle sieben Tage in deinem Benutzerkonto.
`-Mode Disable` hält die Wiederholung an. Der Rechner muss angemeldet sein
und genügend Speicher haben. `-Mode Check` prüft die Trainingsvoraussetzungen
ohne Modellstart.

Die Wartung prüft die angemeldete ADIS-Modellversion mit sechs lokalen
Aufgaben zu Text, Bildern und Werkzeugen. Ergebnisse stehen unter
`.data/model-maintenance`. Die Aufgaben verwenden synthetische Beispiele.
Trainingsdialoge, private Dateien und Zugangsdaten gelangen nicht in diese
Läufe.

Das 8B-Nachtraining braucht ein CUDA-Gerät mit mindestens 14 GiB freiem
Grafikspeicher und die bereits lokal installierte Unsloth-Umgebung mit
dem gepinnten Basis-Checkpoint. Verwende dafür `-PythonPath` mit der
passenden lokalen `python.exe`. Sind die Voraussetzungen erfüllt, trainiert
die Wartung neue Adaptergewichte aus dem aktuellen geprüften Adapter.
Jeder Kandidat erhält einen Bericht zu Gewichtsänderungen, Trainingsschritten
und separaten Prüffällen. Die installierte Version bleibt aktiv. Bei einer
unveränderten Trainingsbasis und unveränderten Daten überspringt die Wartung
einen bereits ausgewerteten Kandidaten.

Quellen: [Qwen3-VL-8B-Instruct](https://huggingface.co/Qwen/Qwen3-VL-8B-Instruct),
[Unsloth Qwen3-VL](https://unsloth.ai/docs/models/tutorials/qwen3-how-to-run-and-fine-tune/qwen3-vl-how-to-run-and-fine-tune),
[GGUF-Export](https://unsloth.ai/docs/basics/inference-and-deployment/saving-to-gguf),
[llama.cpp](https://github.com/ggml-org/llama.cpp).
