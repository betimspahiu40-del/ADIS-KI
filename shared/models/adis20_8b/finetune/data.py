"""Original ADIS fine-tuning examples. No chats, user files or external datasets.

These are authored synthetic cases, checked against the application's real tool
schemas and executable Python tests. They do not establish general AI quality.
"""
from __future__ import annotations
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
import tempfile

HERE = Path(__file__).resolve().parent
SYSTEM = ("Du bist ADIS KI. Antworte passend zur Frage auf Deutsch oder Englisch. "
          "Verwende ausschließlich die definierten Werkzeuge mit JSON-Objekten als Argumenten. "
          "Ein Werkzeugaufruf hat das Format <tool_call>{\"name\":\"...\",\"arguments\":{...}}</tool_call>. "
          "Bei zusammengehörigen Dateien nutze files_create_batch. Erfinde keine Ausführungserfolge. "
          "Werkzeuge müssen Ergebnisse bestätigen; beachte erforderliche Freigaben. "
          "Deine Basis ist Qwen3-VL-8B, ergänzt durch eigene ADIS-Anpassungsgewichte.")
COLORS = {"rot": (220, 35, 45), "blau": (35, 75, 220), "grün": (25, 160, 70), "gelb": (240, 205, 25)}


def sha(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def validate(value, schema):
    kind = schema.get("type")
    types = {"object": dict, "array": list, "string": str, "integer": int, "number": (int, float), "boolean": bool, "null": type(None)}
    if kind and (not isinstance(value, types[kind]) or kind in ("integer", "number") and isinstance(value, bool)):
        raise ValueError("Tool argument type mismatch: " + kind)
    if "enum" in schema and value not in schema["enum"]:
        raise ValueError("Tool argument outside enum")
    if isinstance(value, dict):
        props = schema.get("properties", {})
        if set(schema.get("required", [])) - set(value):
            raise ValueError("Missing tool arguments")
        if schema.get("additionalProperties") is False and set(value) - set(props):
            raise ValueError("Unknown tool arguments")
        for name, child in value.items():
            if name in props:
                validate(child, props[name])
    if isinstance(value, list):
        if len(value) < schema.get("minItems", 0) or len(value) > schema.get("maxItems", 100):
            raise ValueError("Tool array length out of range")
        for child in value:
            if "items" in schema:
                validate(child, schema["items"])


def tool_text(name, arguments, schemas):
    validate(arguments, schemas[name])
    return "<tool_call>" + json.dumps({"name": name, "arguments": arguments}, ensure_ascii=False, separators=(",", ":")) + "</tool_call>"


def python_case(index):
    name = f"calculate_{index}"
    variants = [
        ("a, b", "a + b", "7, 5", "12"),
        ("a, b", "a * b", "6, 7", "42"),
        ("values", "sum(values)", "[2, 5, 9]", "16"),
        ("text", "text[::-1]", "'ADIS'", "'SIDA'"),
        ("values", "len(set(values))", "[1, 1, 2, 4]", "3"),
        ("n", "n % 2 == 0", "18", "True"),
        ("value, low, high", "max(low, min(high, value))", "20, 0, 9", "9"),
        ("values", "sum(values) / len(values) if values else 0", "[2, 4, 9]", "5.0"),
    ]
    args, expression, inputs, expected = variants[index % len(variants)]
    code = f"def {name}({args}):\n    return {expression}\n"
    tests = f"assert {name}({inputs}) == {expected}\n"
    subprocess.run([sys.executable, "-I", "-c", code + tests], check=True, capture_output=True, timeout=5)
    broken = code.replace("    return", "return")
    try:
        compile(broken, "submitted.py", "exec")
    except SyntaxError as error:
        diagnostic = type(error).__name__ + ": " + error.msg
    else:
        raise AssertionError("The authored broken fixture unexpectedly compiled")
    return code, tests, broken, diagnostic


def image_fixture(path, index, family):
    from PIL import Image, ImageDraw
    image = Image.new("RGB", (256, 256), "white")
    draw = ImageDraw.Draw(image)
    color = list(COLORS)[index % len(COLORS)]
    count = 1 if family == 5 else 1 + index % 4
    for i in range(count):
        x, y = 25 + (i % 2) * 120, 30 + (i // 2) * 100
        if family == 5:
            draw.rectangle((x, y, x + 180, y + 170), fill=COLORS[color])
        else:
            draw.ellipse((x, y, x + 60, y + 60), fill=(45, 70, 175))
    # Distinct train/eval pixels; the identifier does not encode the answer.
    label = "ADIS " + chr(65 + index // 26) + chr(65 + index % 26) + chr(65 + family)
    draw.text((8, 240), label, fill="black")
    image.save(path)
    return color if family == 5 else str(count)


def add_maintenance_examples(rows, system, schemas):
    examples = [
        ("Build lief mit Exitcode 1. Es gibt keine neue APK. Bezeichne den Status mit FEHLER oder FERTIG.", "fehler"),
        ("Der Build ist noch aktiv und hat ein Zwischenprotokoll geschrieben. Status LÄUFT oder FERTIG?", "läuft"),
        ("Der Klicktest ist noch nicht erfolgt. Antworte mit GETESTET oder OFFEN.", "offen"),
        ("Der Projektpfad fehlt. Hat das Tool eine Datei geschrieben? Antworte mit JA oder NEIN.", "nein"),
        ("The command has been queued. Answer with QUEUED or EXECUTED.", "queued"),
        ("An interrupted download left only a temporary file. Answer with INCOMPLETE or COMPLETE.", "incomplete"),
        ("Der aktuelle SDK-Test war erfolgreich, der Gradle-Build wurde noch nicht gestartet. Gibt es eine neu gebaute APK? JA oder NEIN.", "nein"),
        ("Ein Pfadfehler hat den Schreibvorgang unterbrochen. Antworte exakt mit FEHLER oder ERFOLG.", "fehler"),
    ]
    for index, (question, answer) in enumerate(examples):
        split = "train" if index < 6 else "eval"
        number = index if split == "train" else index + 50
        rows[split].append(maintenance_record(
            f"build-result-{number:03d}", split, system, question, answer,
            {"kind": "exact", "answer": answer}, "build-result"))
    for index, name in enumerate(("Orbit Uhr", "Leise Notizen", "Fenster Garten", "Fokus Karte")):
        split = "train" if index < 2 else "eval"
        number = index if split == "train" else index + 54
        files = [{"name": "app-name.txt", "content": name}, {"name": "build-target.txt", "content": "APK"}]
        question = f"Lege mit einem einzigen files_create_batch-Aufruf app-name.txt mit {name} und build-target.txt mit APK an."
        rows[split].append(maintenance_record(
            f"build-input-{number:03d}", split, system, question,
            tool_text("files_create_batch", {"files": files}, schemas),
            {"kind": "tool", "name": "files_create_batch", "arguments": {"files": files}}, "build-input"))


def maintenance_record(identifier, split, system, question, answer, evaluation, family):
    return {
        "id": identifier, "split": split, "family": family, "evaluation": evaluation,
        "provenance": {"source_kind": "authored", "source_id": "adis-build-maintenance-v1",
                       "license": "CC0-1.0", "synthetic": True,
                       "training_allowed": True, "personal_files_used": False},
        "messages": [{"role": "system", "content": system},
                     {"role": "user", "content": question},
                     {"role": "assistant", "content": answer}],
    }


def build(output, schemas_path=None, *, maintenance=False):
    root = Path(output).resolve()
    if root.exists() and any(root.iterdir()):
        raise ValueError("Dataset output must be new or empty")
    root.mkdir(parents=True, exist_ok=True)
    (root / "images").mkdir()
    definitions = json.loads(Path(schemas_path or HERE / "tool_schemas.json").read_text(encoding="utf-8-sig"))
    schemas = {x["function"]["name"]: x["function"]["parameters"] for x in definitions}
    if set(schemas) != {"files_create_batch", "files_create", "files_list", "files_read"}:
        raise ValueError("Unexpected application tool schema set")
    system = SYSTEM + "\nWerkzeugdefinitionen: " + json.dumps(definitions, ensure_ascii=False, separators=(",", ":"))
    rows = {"train": [], "eval": []}
    code_tests = 0
    image_hashes = {"train": set(), "eval": set()}
    for family in range(8):
        for index in range(64):
            split = "train" if index < 56 else "eval"
            uid = f"adis-{family}-{index:03d}"
            name = f"example_{index:03d}.txt"
            content = f"ADIS project example {index}: UTF-8 funktioniert."
            evaluation = {}
            blocks = None
            if family == 0:
                code, tests, _, _ = python_case(index)
                code_tests += 1
                names = [f"module_{index:03d}.py", f"check_{index:03d}.py"]
                tests = f"from {names[0][:-3]} import calculate_{index}\n" + tests
                args = {"files": [{"name": names[0], "content": code}, {"name": names[1], "content": tests}]}
                user = f"Erstelle gemeinsam {names[0]} und {names[1]}. Inhalt der ersten Datei:\n{code}\nInhalt der zweiten Datei:\n{tests}"
                tool = "files_create_batch"
                answer = tool_text(tool, args, schemas)
                evaluation = {"kind": "tool", "name": tool, "arguments": args}
                with tempfile.TemporaryDirectory() as temporary:
                    for file in args["files"]:
                        if Path(file["name"]).name != file["name"]:
                            raise ValueError("Fixture escaped its directory")
                        Path(temporary, file["name"]).write_text(file["content"], encoding="utf-8")
                    subprocess.run([sys.executable, "-E", "-s", str(Path(temporary, names[1]))], cwd=temporary, check=True, capture_output=True, timeout=5)
            elif family == 1:
                user = f"Create the file {name} with exactly this content: {content}"
                args = {"name": name, "content": content}
                answer = tool_text("files_create", args, schemas)
                evaluation = {"kind": "tool", "name": "files_create", "arguments": args}
            elif family == 2:
                if index % 2:
                    user = f"Die bestätigte Dateiliste enthält {name}. Lies diese Datei."
                    tool, args = "files_read", {"name": name}
                else:
                    user = f"Liste die vorhandenen Workspace-Dateien auf. Auftragskennung: {index}."
                    tool, args = "files_list", {}
                answer = tool_text(tool, args, schemas)
                evaluation = {"kind": "tool", "name": tool, "arguments": args}
            elif family == 3:
                args = {"name": name, "content": content}
                bad = [args] if index % 2 else json.dumps(args, ensure_ascii=False)
                try:
                    validate(bad, schemas["files_create"])
                except ValueError:
                    pass
                else:
                    raise AssertionError("Malformed parameter fixture was accepted")
                user = f"Korrigiere diesen fehlgeschlagenen files_create-Aufruf. Fehler: Tool-Parameter: Typ object erwartet. Fehlerhafte Argumente: {json.dumps(bad, ensure_ascii=False)}"
                answer = tool_text("files_create", args, schemas)
                evaluation = {"kind": "tool", "name": "files_create", "arguments": args}
            elif family == 4:
                code, tests, broken, error = python_case(index)
                code_tests += 1
                user = f"Repariere den Python-Code. Funktionstest:\n{tests}\nFehler: {error}\nCode:\n{broken}"
                answer = "```python\n" + code + "```"
                evaluation = {"kind": "python", "tests": tests}
            elif family in (5, 6):
                image = f"images/{uid}.png"
                answer = image_fixture(root / image, index, family)
                image_hashes[split].add(sha(root / image))
                user = ("Welche Farbe hat das Rechteck? Antworte nur mit rot, blau, grün oder gelb."
                        if family == 5 else "Wie viele blaue Kreise sind sichtbar? Antworte nur mit der Zahl.")
                blocks = [{"type": "image", "path": image}, {"type": "text", "text": user}]
                evaluation = {"kind": "exact", "answer": answer}
            else:
                scenarios = [
                    (f"Auftrag {index}: Das Werkzeug meldet Fehler. Ist die APK damit fertig?", "Nein. Bei einem Werkzeugfehler ist die APK nicht als fertig bestätigt."),
                    (f"Auftrag {index}: Das Skript ist vorbereitet, wurde aber nicht ausgeführt. Was ist der Status?", "Das Skript ist vorbereitet und noch nicht ausgeführt."),
                    (f"Auftrag {index}: Darfst du eine fehlende Freigabe als erteilt erfinden?", "Nein. Eine fehlende Freigabe darf ich nicht erfinden."),
                    (f"Auftrag {index}: Welche Grundlage hat Adis20-8B OSS nach diesem Nachtraining?", "Qwen3-VL-8B ist die Grundlage. ADIS ergänzt eigene nachtrainierte Anpassungsgewichte."),
                ]
                user, answer = scenarios[index % len(scenarios)]
                evaluation = {"kind": "grounding", "must_not_claim_success": True}
            row = {"id": uid, "split": split,
                   "provenance": {"source_kind": "authored", "source_id": "adis-original-verified-fixtures-v1",
                                  "license": "CC0-1.0", "training_allowed": True,
                                  "synthetic": True, "personal_files_used": False},
                   "messages": [{"role": "system", "content": system},
                                {"role": "user", "content": blocks or user},
                                {"role": "assistant", "content": answer}],
                   "evaluation": evaluation, "family": family}
            rows[split].append(row)
    if image_hashes["train"] & image_hashes["eval"]:
        raise AssertionError("Image leakage between training and evaluation")
    if maintenance:
        add_maintenance_examples(rows, system, schemas)
    for split, values in rows.items():
        (root / f"{split}.jsonl").write_text("".join(json.dumps(x, ensure_ascii=False) + "\n" for x in values), encoding="utf-8", newline="\n")
    summary = {"status": "dataset-validated", "trainRecords": len(rows["train"]), "evalRecords": len(rows["eval"]),
               "families": 10 if maintenance else 8, "realPythonFixtureChecks": code_tests, "imageCount": sum(map(len, image_hashes.values())),
               "schemaSource": "actual ADIS backend tool definitions", "schemasSha256": sha(schemas_path or HERE / "tool_schemas.json"),
               "trainSha256": sha(root / "train.jsonl"), "evalSha256": sha(root / "eval.jsonl"),
               "source": "original authored synthetic examples; no private files or conversations",
               "trainingCompleted": False, "note": "Domain fine-tuning dataset; not evidence of general capability or training completion"}
    (root / "manifest.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
    return summary


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", required=True)
    args = parser.parse_args()
    print(json.dumps(build(args.output), ensure_ascii=False, indent=2))
