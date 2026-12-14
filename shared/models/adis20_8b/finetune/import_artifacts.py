"""Import the actual Colab outputs. Never signs off native inference on its own."""
import argparse
import hashlib
import json
import math
from pathlib import Path
import shutil
import struct
import zipfile

HERE = Path(__file__).resolve().parent


def sha(path):
    value = hashlib.sha256()
    with Path(path).open("rb") as stream:
        while block := stream.read(4 * 1024**2):
            value.update(block)
    return value.hexdigest()


def checked_training(manifest):
    config = json.loads((HERE / "config.json").read_text(encoding="utf-8-sig"))
    for key, expected in (("status", "trained-adapter"), ("fromScratch", False),
                          ("upstreamModel", config["upstreamModel"]), ("upstreamRevision", config["upstreamRevision"]),
                          ("runtimeRevision", config["runtimeRevision"]), ("optimizerSteps", config["steps"]),
                          ("domainQualityGatePassed", True)):
        if manifest.get(key) != expected:
            raise ValueError("Training manifest check failed: " + key)
    if manifest["beforeTensorSha256"] == manifest["afterTensorSha256"]:
        raise ValueError("No changed adaptation weights")
    if not math.isfinite(manifest["afterEvalLoss"]) or not manifest["afterEvalLoss"] < manifest["baselineEvalLoss"]:
        raise ValueError("Held-out loss did not improve")
    if manifest["afterCorrect"] < manifest["baselineCorrect"]:
        raise ValueError("Held-out generation gate regressed")


def import_adapter(archive_path, destination):
    destination.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(archive_path) as archive:
        manifest = json.loads(archive.read("training_manifest.json"))
        checked_training(manifest)
        wanted = [name for name in archive.namelist() if not name.endswith("/") and (name.startswith("adapter/") or name in
                  ("training_manifest.json", "baseline-generations.json", "after-generations.json", "progress.json"))]
        if "adapter/adapter_model.safetensors" not in wanted:
            raise ValueError("Trained adapter absent from archive")
        for name in wanted:
            entry = archive.getinfo(name)
            target = (destination / name).resolve()
            if not target.is_relative_to(destination.resolve()) or "\\" in name or entry.file_size > 600 * 1024**2:
                raise ValueError("Unsafe or unexpectedly large adapter archive entry")
            if (entry.external_attr >> 16) & 0o170000 == 0o120000:
                raise ValueError("Symlink adapter archive entry")
            if target.exists():
                raise ValueError("Refusing to overwrite existing model artifact: " + name)
            target.parent.mkdir(parents=True, exist_ok=True)
            with archive.open(entry) as source, target.open("xb") as output:
                shutil.copyfileobj(source, output, 4 * 1024**2)
    weights = destination / "adapter/adapter_model.safetensors"
    if sha(weights) != manifest["adapterSha256"]:
        raise ValueError("Adapter SHA-256 differs from actual training output")
    with weights.open("rb") as stream:
        length = struct.unpack("<Q", stream.read(8))[0]
        if not 0 < length < 16 * 1024**2:
            raise ValueError("Invalid safetensors header length")
        header = json.loads(stream.read(length))
    count = sum(math.prod(tensor["shape"]) for name, tensor in header.items() if name != "__metadata__")
    if count != manifest["trainableParameters"]:
        raise ValueError("Saved adapter parameter count differs from actual trainer")
    print(json.dumps({"status": "trained-adapter-imported", "path": str(destination), "parameters": count,
                      "adapterSha256": manifest["adapterSha256"], "nativeInferenceVerified": False}))


def import_gguf(paths, destination, manifest_path):
    manifest = json.loads(Path(manifest_path).read_text(encoding="utf-8"))
    checked_training(manifest)
    expected = {item["name"]: item for item in manifest["ggufFiles"]}
    selected = {Path(path).name for path in paths}
    if not selected.issubset(expected) or len(selected) != len(paths):
        raise ValueError("Unexpected or duplicate exported GGUF file")
    language = [name for name in selected if "q4_k_m" in name.lower() and "mmproj" not in name.lower()]
    projectors = [name for name in selected if "mmproj" in name.lower()]
    if len(language) != 1 or len(projectors) != 1 or len(selected) != 2:
        raise ValueError("Select the Q4_K_M model and its exported vision projector; retain intermediate F16 files in the cloud")
    output = destination / "gguf"
    output.mkdir(parents=True, exist_ok=True)
    for source in map(Path, paths):
        entry = expected[source.name]
        with source.open("rb") as stream:
            magic, version = struct.unpack("<4sI", stream.read(8))
        if magic != b"GGUF" or version not in (2, 3) or source.stat().st_size != entry["bytes"] or sha(source) != entry["sha256"]:
            raise ValueError("GGUF header, length or SHA-256 differs: " + source.name)
        target = output / source.name
        if target.exists():
            raise ValueError("Refusing to overwrite an existing GGUF")
        shutil.copyfile(source, target)
        if sha(target) != entry["sha256"]:
            raise ValueError("Local GGUF copy verification failed")
    # Preserve the initial manifest and add its export-verified successor.
    (destination / "export_manifest.json").write_text(json.dumps(manifest, indent=2), encoding="utf-8")
    print(json.dumps({"status": "export-imported", "files": len(selected), "nativeInferenceVerified": False}))


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--adapter-zip")
    parser.add_argument("--gguf", nargs="+")
    parser.add_argument("--export-manifest")
    parser.add_argument("--destination", default=str(HERE.parent / "artifacts/qwen-adapter-20261120"))
    args = parser.parse_args()
    if args.adapter_zip:
        import_adapter(Path(args.adapter_zip), Path(args.destination))
    elif args.gguf and args.export_manifest:
        import_gguf(args.gguf, Path(args.destination), args.export_manifest)
    else:
        parser.error("Select --adapter-zip or --gguf with --export-manifest")
