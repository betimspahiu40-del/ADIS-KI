"""Resolve the export directory actually used by the installed Unsloth version."""
import argparse
import hashlib
import json
from pathlib import Path


def finish(root):
    root = Path(root).resolve()
    manifest = json.loads((root / "training_manifest.json").read_text())
    if manifest.get("status") != "trained-adapter" or not manifest.get("domainQualityGatePassed"):
        raise ValueError("No completed, validated adaptation")
    paths = sorted({path.resolve() for directory in (root / "gguf", root / "gguf_gguf")
                    if directory.is_dir() for path in directory.rglob("*.gguf")
                    if "q4_k_m" in path.name.lower() or "mmproj" in path.name.lower()})
    if not any("q4_k_m" in path.name.lower() and "mmproj" not in path.name.lower() for path in paths):
        raise ValueError("The trained Q4_K_M language model was not exported")
    if not any("mmproj" in path.name.lower() for path in paths):
        raise ValueError("The trained vision projector was not exported")
    exported = []
    for path in paths:
        if not path.is_relative_to(root) or path.is_symlink():
            raise ValueError("Export escaped its result folder")
        value = hashlib.sha256()
        with path.open("rb") as stream:
            if stream.read(4) != b"GGUF":
                raise ValueError("Invalid GGUF file")
            stream.seek(0)
            while block := stream.read(4 * 1024**2):
                value.update(block)
        exported.append({"name": path.name, "relativePath": path.relative_to(root).as_posix(),
                         "bytes": path.stat().st_size, "sha256": value.hexdigest()})
    manifest["ggufFiles"] = exported
    (root / "training_manifest.json").write_text(json.dumps(manifest, indent=2), encoding="utf-8")
    print("ADIS_VERIFIED_EXPORT", json.dumps(exported), flush=True)
    return exported


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--result", required=True)
    finish(parser.parse_args().result)
