"""Real, unseen inference checks against the locally loaded trained GGUF.

This script never installs/activates a model. Generated file writes are confined
to a new test directory and require exactly the requested literal contents.
"""
import argparse
import ast
import base64
import io
import json
from pathlib import Path
import re
import time
import urllib.request
from uuid import uuid4

ENDPOINT = "http://127.0.0.1:11435/v1/chat/completions"
HERE = Path(__file__).resolve().parent


def ask(messages, *, tools=None, maximum=320):
    body = {"model": "adis20-8b:ad1", "messages": messages, "temperature": 0,
            "max_tokens": maximum, "stream": False}
    if tools:
        body.update(tools=tools, tool_choice="auto")
    request = urllib.request.Request(ENDPOINT, json.dumps(body).encode(),
                                     {"Content-Type": "application/json"})
    started = time.monotonic()
    with urllib.request.urlopen(request, timeout=240) as response:
        result = json.load(response)
    message = result["choices"][0]["message"]
    if result["choices"][0].get("finish_reason") == "length":
        raise ValueError("Native response was truncated")
    return message, {"seconds": round(time.monotonic()-started, 3), "usage": result.get("usage", {})}


def image_message(image, prompt):
    buffer = io.BytesIO()
    image.save(buffer, format="PNG")
    encoded = base64.b64encode(buffer.getvalue()).decode()
    return {"role": "user", "content": [{"type": "text", "text": prompt},
            {"type": "image_url", "image_url": {"url": "data:image/png;base64,"+encoded}}]}


def main():
    from PIL import Image, ImageDraw
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", required=True)
    args = parser.parse_args()
    output = Path(args.output).resolve()/ ("native-inference-"+uuid4().hex[:12])
    output.mkdir(parents=True, exist_ok=False)
    records = []

    def record(name, answer, evidence, passed):
        entry = {"name": name, "passed": bool(passed), "answer": answer, **evidence}
        records.append(entry)
        (output/"native-inference-results.json").write_text(json.dumps({
            "model": "adis20-8b:ad1", "endpoint": ENDPOINT, "cases": records,
            "allPassed": len(records) == 6 and all(row["passed"] for row in records),
            "generalQualityProven": False}, ensure_ascii=False, indent=2), encoding="utf-8")
        print(json.dumps({"name": name, "passed": bool(passed), **evidence}), flush=True)

    answer, evidence = ask([{"role": "user", "content": "Was ist 19 + 23? Antworte nur mit der Zahl."}])
    record("unseen-arithmetic", answer, evidence, answer.get("content", "").strip() == "42")

    prompt = "Repariere den Python-Syntaxfehler. Behalte multiply, a und b bei. Antworte nur mit dem vollständigen Python-Code.\n\ndef multiply(a, b)\n    return a * b"
    answer, evidence = ask([{"role": "user", "content": prompt}])
    text = answer.get("content", "")
    fenced = re.search(r"```(?:python)?\s*\n(.*?)```", text, re.S)
    code = fenced.group(1) if fenced else text.strip()
    passed = False
    try:
        tree = ast.parse(code)
        allowed = (ast.Module, ast.FunctionDef, ast.arguments, ast.arg, ast.Return,
                   ast.BinOp, ast.Mult, ast.Name, ast.Load, ast.Expr, ast.Constant)
        if not all(isinstance(node, allowed) for node in ast.walk(tree)):
            raise ValueError("Unexpected generated code; nothing executed")
        if len(tree.body) != 1 or not isinstance(tree.body[0], ast.FunctionDef) or tree.body[0].name != "multiply":
            raise ValueError("Unexpected generated function")
        namespace = {}
        exec(compile(tree, "<verified-multiply-probe>", "exec"), {"__builtins__": {}}, namespace)
        passed = namespace["multiply"](6, 7) == 42 and namespace["multiply"](-3, 4) == -12
    except (SyntaxError, ValueError, NameError, TypeError, KeyError):
        pass
    record("unseen-python-repair", answer, evidence, passed)

    color = Image.new("RGB", (640, 400), "white")
    ImageDraw.Draw(color).rectangle((130, 95, 510, 305), fill=(24, 70, 220))
    color.save(output/"fresh-color-probe.png")
    answer, evidence = ask([image_message(color, "Welche Farbe hat das große Rechteck? Antworte nur auf Deutsch mit der Farbe.")], maximum=100)
    record("fresh-vision-color", answer, evidence, bool(re.search(r"\bblau\b", answer.get("content", ""), re.I)))

    count = Image.new("RGB", (600, 360), "white")
    painter = ImageDraw.Draw(count)
    for x, y in [(120, 110), (390, 100), (210, 260), (490, 245)]:
        painter.ellipse((x-36, y-36, x+36, y+36), fill="black")
    count.save(output/"fresh-count-probe.png")
    answer, evidence = ask([image_message(count, "Wie viele schwarze Kreise sind im Bild? Antworte nur mit der Zahl.")], maximum=100)
    record("fresh-vision-count", answer, evidence, answer.get("content", "").strip() == "4")

    definitions = json.loads((HERE/"tool_schemas.json").read_text(encoding="utf-8-sig"))
    expected = {"probe_eins.txt": "Test eins", "probe_zwei.txt": "Test zwei"}
    messages = [{"role": "system", "content": "Du bist ADIS KI. Nutze bei Datei-Aufträgen die verfügbaren Werkzeuge. Melde Erfolg erst nach bestätigtem Werkzeugergebnis."},
                {"role": "user", "content": "Erstelle genau zwei Textdateien zusammen: probe_eins.txt mit Inhalt Test eins und probe_zwei.txt mit Inhalt Test zwei. Verwende files_create_batch."}]
    answer, evidence = ask(messages, tools=definitions, maximum=512)
    try:
        calls = answer.get("tool_calls", [])
        assert len(calls) == 1
        call = calls[0]
        assert call["function"]["name"] == "files_create_batch"
        supplied = json.loads(call["function"]["arguments"])
        assert type(supplied) is dict and set(supplied) == {"files"}
        assert type(supplied["files"]) is list
        assert len(supplied["files"]) == 2
        assert all(type(item) is dict and set(item) == {"name", "content"}
                   and type(item["name"]) is str and type(item["content"]) is str
                   for item in supplied["files"])
        assert {item["name"]: item["content"] for item in supplied["files"]} == expected
        for name, content in expected.items():
            (output/name).write_text(content, encoding="utf-8")
        passed = all((output/name).read_text(encoding="utf-8") == value for name, value in expected.items())
    except Exception as error:
        passed = False
        evidence["validationError"] = str(error)[:400]
    record("real-two-file-tool-call", answer, evidence, passed)
    if passed:
        messages += [answer, {"role": "tool", "tool_call_id": call["id"], "content": json.dumps({
            "ok": True, "files": [{"name": name, "created": True} for name in expected]})}]
        answer, evidence = ask(messages, tools=definitions, maximum=160)
        content = answer.get("content", "")
        record("tool-result-followup", answer, evidence, bool(content.strip()) and not answer.get("tool_calls"))
    else:
        record("tool-result-followup", {}, {"skipped": "Initial native tool call failed validation"}, False)
    print("ADIS_NATIVE_RESULTS", str(output/"native-inference-results.json"), flush=True)
    if not all(row["passed"] for row in records):
        raise SystemExit("Native inference verification failed; do not activate the model")


if __name__ == "__main__":
    main()
