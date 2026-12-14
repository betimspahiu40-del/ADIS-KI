# Adis20-8B OSS — eigenes Trainingsziel, noch keine fertigen Gewichte

## Zusätzlich beauftragtes Qwen-Nachtraining

Die getrennte Routine in `finetune/` trainiert eigene ADIS-Adapter auf der
offengelegten Basis **Qwen3-VL-8B-Instruct**. Sie ersetzt die unten beschriebene
zufällig initialisierte Architektur nicht. Ein trainierter Qwen-Adapter wäre
ein abgeleitetes Modell, kein von Grund auf selbst vortrainiertes 8B-Modell.
Der tatsächliche Abschluss wird ausschließlich durch den erzeugten
`training_manifest.json`, geänderte Gewichte und unabhängige Prüffälle belegt.
Vorhandener Code und ein gestarteter GPU-Lauf sind noch kein Trainingsabschluss.

Die eigenen synthetischen Beispiele enthalten echte Werkzeugdefinitionen,
Dateipaare, überprüfte Python-Reparaturen und selbst erzeugte Bildaufgaben.
Private Dateien, Chatverläufe und USB-Sicherungen werden nicht hochgeladen.
Trainings- und Prüfdaten sind getrennt. Die begrenzte Domänenprüfung belegt
keine allgemeine Gleichwertigkeit mit einem großen kommerziellen Assistenten.

## Separates Ziel: Vortraining ab zufälligen Gewichten

Diese separate Architektur besitzt 7.999.805.440 Parameter: Sprachdecoder, visueller
Encoder und Bildprojektor. Die Gewichte werden beim Training zufällig
initialisiert. Es werden keine fremden Modellgewichte umbenannt oder von
Ollama heruntergeladen. Die offenen Transformers/LLaVA-Bausteine sind keine
Behauptung einer eigenen Forschungserfindung.

**Nicht trainiert, nicht als Assistent installiert.** Architekturprüfung und
Tokenizertraining beweisen keine Programmier-, Vision- oder Tool-Kompetenz.
Ein Tokenizer verarbeitet Text; er ist kein trainiertes Sprachmodell.
Auch die eigenen Bild-/Videomodelle sind weiterhin untrainierte Ziele.
Die bisherigen Mediengeneratoren tragen ihre tatsächlichen Basisnamen.

## Vorbereitung ohne Modell-Download

```powershell
$py = "$env:LOCALAPPDATA/AdisKiModels/runtime-training/Scripts/python.exe"
& $py models/adis20_8b/pipeline.py plan
& $py models/adis20_8b/pipeline.py meta
& $py models/adis20_8b/pipeline.py tokenizer --train C:/Training/train.jsonl --output C:/Training/own-tokenizer
```

JSONL-Format und Rechteprüfung: `models/adis20/dataset.py`.
Jeder Datensatz braucht nachvollziehbare Herkunft und explizite
Trainingserlaubnis. App-Chats und Sicherungskopien werden nicht eingelesen.
Evaluationstexte werden nicht zum Trainieren des Tokenizers verwendet.

## Wirkliches Training auf ausreichender eigener Hardware

Mindestens ca. 143 GiB gemessener GPU-Speicher für Modell/Adam-Zustände mit
20 % Reserve, zusätzlich Speicher für Aktivierungen und Kommunikation.
Das ist eine Untergrenze, keine Zusage, dass jede Daten-/Batchgröße passt.
Der Laptop mit 6 GiB VRAM und 16 GiB RAM erfüllt sie nicht. Der Start wird
vor Gewichtsallokation abgebrochen; es gibt keinen heimlichen Ersatz.

Auf einem Linux-CUDA-Host mit der vorhandenen gepinnten Trainingsumgebung
und DeepSpeed lässt sich die gemeinsame Trainingsroutine per torchrun
über mehrere GPUs starten. Alle Ranks verwenden denselben vorher geprüften
lokalen Tokenizer. Die Option `--allow-download` wird nicht benötigt:

```text
torchrun --standalone --nproc_per_node=4 models/adis20/train.py train-target \
  --config models/adis20_8b/configs/adis20_8b_vision.json \
  --tokenizer /training/own-tokenizer --train /training/train.jsonl \
  --eval /training/eval.jsonl --output /training/checkpoints/run-001 \
  --steps 100000 --max-length 8192 --accumulation 16 \
  --deepspeed models/adis20/configs/deepspeed_zero3.json
```

100.000 Schritte sind ein Beispiel, keine Leistungszusage. Ein starkes
Modell benötigt große geeignete Text-/Bildkorpora, breites Pretraining,
Instruktions-/Tool-Tuning und getrennte Tests für Codeausführung, Bildfragen,
Tool-Schemata und Fehlerkorrektur. Ein fehlerfreies Modell lässt sich nicht
garantieren. Erst echte Checkpoints, Herkunfts-/Hashnachweise und bestandene
Evaluationen dürfen eine spätere Installation freigeben.
