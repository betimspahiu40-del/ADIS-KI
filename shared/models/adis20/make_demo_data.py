"""Create original, explicitly licensed plumbing examples; no chat export.

This tiny corpus tests text, code, tool JSON and image input. It cannot train a
generally capable assistant. The colored-square PNGs are authored test fixtures.
"""
from __future__ import annotations
import argparse
import json
from pathlib import Path
import struct
import zlib


def png(rgb: tuple[int, int, int], size=64) -> bytes:
    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xffffffff)
    scanlines = b"".join(b"\0" + bytes(rgb)*size for _ in range(size))
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", size, size, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(scanlines)) + chunk(b"IEND", b""))


def create(out: Path) -> dict:
    out.mkdir(parents=True, exist_ok=True)
    for name in ("train.jsonl", "eval.jsonl", "red.png", "blue.png"):
        if (out / name).exists():
            raise ValueError(f"Refusing to overwrite {out / name}")
    provenance = {"source_kind": "authored", "source_id": "adis20-original-plumbing-examples-v1",
                  "license": "CC0-1.0", "training_allowed": True}
    tool = {"name": "files_create", "description": "Create one text file.", "parameters": {
        "type": "object", "properties": {"path": {"type": "string"}, "content": {"type": "string"}},
        "required": ["path", "content"], "additionalProperties": False}}
    def row(name, split, user, answer, *, tools=None, calls=None):
        result = {"id": name, "split": split, "provenance": dict(provenance), "messages": [
            {"role": "user", "content": user}, {"role": "assistant", "content": answer}]}
        if tools:
            result["tools"] = tools
        if calls:
            result["messages"][-1]["tool_calls"] = calls
        return result
    train = [
        row("train-de", "train", "Antworte freundlich auf Deutsch: Hallo!", "Hallo! Wobei kann ich dir helfen?"),
        row("train-code", "train", "Python: Addiere a und b in einer Funktion.", "def add(a, b):\n    return a + b"),
        row("train-tool", "train", "Erstelle gruss.txt mit dem Inhalt Hallo.", "", tools=[tool], calls=[
            {"id": "c1", "name": "files_create", "arguments": {"path": "gruss.txt", "content": "Hallo"}}]),
        row("train-image", "train", [{"type": "image", "path": "red.png"},
            {"type": "text", "text": "Welche Farbe hat diese Fläche?"}], "Die Fläche ist rot.")]
    evaluation = [
        row("eval-de", "eval", "Begrüße mich kurz auf Deutsch.", "Hallo, schön dich zu sehen!"),
        row("eval-image", "eval", [{"type": "image", "path": "blue.png"},
            {"type": "text", "text": "Nenne die Farbe dieser Fläche."}], "Die Fläche ist blau."),
        row("eval-tool", "eval", "Erstelle test.txt mit dem Inhalt Test.", "", tools=[tool], calls=[
            {"id": "e1", "name": "files_create", "arguments": {"path": "test.txt", "content": "Test"}}])]
    for name, rows in (("train.jsonl", train), ("eval.jsonl", evaluation)):
        (out / name).write_text("".join(json.dumps(r, ensure_ascii=False)+"\n" for r in rows), encoding="utf-8")
    (out / "red.png").write_bytes(png((230, 25, 35)))
    (out / "blue.png").write_bytes(png((25, 65, 230)))
    return {"train": str(out / "train.jsonl"), "eval": str(out / "eval.jsonl"),
            "license": "CC0-1.0", "note": "Original plumbing examples; not a capability-training corpus"}


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--output", required=True)
    print(json.dumps(create(Path(p.parse_args().output).resolve()), indent=2))
