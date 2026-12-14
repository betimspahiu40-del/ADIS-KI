"""Explicit resumable download and integrity verification of pinned foundations.

Requires huggingface-hub only, in its own environment. Never imports ML runtime.
"""
from __future__ import annotations

import argparse
import ctypes
import hashlib
import json
import logging
from logging.handlers import RotatingFileHandler
import os
from pathlib import Path, PurePosixPath
import shutil
import sys
from datetime import datetime, timezone
from typing import Any
from worker import MODELS, JobError, is_reparse

CONFIG_FILES = ["README.md", "model_index.json", "scheduler/scheduler_config.json",
                "text_encoder/config.json", "unet/config.json", "vae/config.json",
                "tokenizer/merges.txt", "tokenizer/special_tokens_map.json",
                "tokenizer/tokenizer_config.json", "tokenizer/vocab.json"]
REQUIRED_FILES = {
    "image": CONFIG_FILES + ["feature_extractor/preprocessor_config.json", "safety_checker/config.json",
                             "safety_checker/model.fp16.safetensors", "text_encoder/model.fp16.safetensors",
                             "unet/diffusion_pytorch_model.fp16.safetensors", "vae/diffusion_pytorch_model.fp16.safetensors"],
    "video": CONFIG_FILES + ["text_encoder/pytorch_model.bin", "unet/diffusion_pytorch_model.bin",
                             "vae/diffusion_pytorch_model.bin"],
    "audio": CONFIG_FILES + ["tokenizer/tokenizer.json", "text_encoder/model.safetensors",
                             "unet/diffusion_pytorch_model.safetensors", "vae/diffusion_pytorch_model.safetensors",
                             "vocoder/config.json", "vocoder/model.safetensors"],
}


def utc_now() -> str:
    return datetime.now(timezone.utc).isoformat(timespec="seconds").replace("+00:00", "Z")


def field(value: Any, name: str, default: Any = None) -> Any:
    return value.get(name, default) if isinstance(value, dict) else getattr(value, name, default)


def file_hashes(path: Path) -> tuple[str, str]:
    sha256 = hashlib.sha256()
    git_blob = hashlib.sha1(f"blob {path.stat().st_size}\0".encode("ascii"))
    with path.open("rb") as source:
        while chunk := source.read(4 * 1024 * 1024):
            sha256.update(chunk)
            git_blob.update(chunk)
    return sha256.hexdigest(), git_blob.hexdigest()


def verified_file(path: Path, metadata: Any, repo_path: str) -> dict[str, Any]:
    if not path.is_file():
        raise JobError("missing_file", f"Eine erforderliche Datei fehlt: {repo_path}")
    size = path.stat().st_size
    if field(metadata, "size") is None or size != int(field(metadata, "size")):
        raise JobError("checksum_mismatch", f"Die Dateigröße stimmt nicht: {repo_path}")
    sha256, git_blob = file_hashes(path)
    expected_sha = field(field(metadata, "lfs"), "sha256")
    expected_blob = field(metadata, "blob_id")
    if expected_sha:
        if sha256.lower() != expected_sha.lower():
            raise JobError("checksum_mismatch", f"Die SHA-256-Prüfung ist fehlgeschlagen: {repo_path}")
    elif expected_blob:
        if git_blob.lower() != expected_blob.lower():
            raise JobError("checksum_mismatch", f"Die Git-Blob-Prüfung ist fehlgeschlagen: {repo_path}")
    else:
        raise JobError("metadata_missing", f"Es fehlt eine prüfbare Herkunftssumme: {repo_path}")
    return {"path": repo_path, "bytes": size, "sha256": sha256,
            "expectedSha256": expected_sha, "gitBlobSha1": expected_blob,
            "verified": True, "verifiedAt": utc_now()}


def write_manifest(path: Path, manifest: dict[str, Any]) -> None:
    manifest["updatedAt"] = utc_now()
    temporary = path.with_name(path.name + f".tmp-{os.getpid()}")
    with temporary.open("w", encoding="utf-8", newline="\n") as target:
        json.dump(manifest, target, ensure_ascii=False, indent=2, allow_nan=False)
        target.write("\n")
        target.flush()
        os.fsync(target.fileno())
    os.replace(temporary, path)


def process_alive(pid: int) -> bool:
    if pid < 1:
        return False
    if os.name == "nt":
        from ctypes import wintypes
        kernel = ctypes.WinDLL("kernel32", use_last_error=True)
        kernel.OpenProcess.argtypes = [wintypes.DWORD, wintypes.BOOL, wintypes.DWORD]
        kernel.OpenProcess.restype = wintypes.HANDLE
        kernel.WaitForSingleObject.argtypes = [wintypes.HANDLE, wintypes.DWORD]
        kernel.WaitForSingleObject.restype = wintypes.DWORD
        kernel.CloseHandle.argtypes = [wintypes.HANDLE]
        handle = kernel.OpenProcess(0x00100000, False, pid)
        if not handle:
            return ctypes.get_last_error() == 5
        try:
            return kernel.WaitForSingleObject(handle, 0) == 258
        finally:
            kernel.CloseHandle(handle)
    try:
        os.kill(pid, 0)
        return True
    except PermissionError:
        return True
    except ProcessLookupError:
        return False


class DownloadLock:
    def __init__(self, path: Path):
        self.path, self.owned = path, False

    def __enter__(self):
        for attempt in range(2):
            try:
                with self.path.open("x", encoding="utf-8") as lock:
                    json.dump({"pid": os.getpid(), "startedAt": utc_now()}, lock)
                self.owned = True
                return self
            except FileExistsError:
                if is_reparse(self.path):
                    raise JobError("invalid_lock", "Die Download-Sperre ist kein regulärer eigener Pfad.")
                try:
                    pid = int(json.loads(self.path.read_text(encoding="utf-8"))["pid"])
                except (ValueError, KeyError, TypeError):
                    raise JobError("invalid_lock", "Die vorhandene Download-Sperre konnte nicht sicher geprüft werden.")
                if process_alive(pid):
                    raise JobError("download_running", f"Der Downloadprozess läuft bereits (PID {pid}); kein zweiter wird gestartet.")
                if attempt == 0:
                    self.path.unlink()  # Only the exact, verified stale lock file.
        raise JobError("download_running", "Die Download-Sperre ist belegt.")

    def __exit__(self, exc_type, exc_value, traceback):
        if self.owned and self.path.is_file() and not is_reparse(self.path):
            if json.loads(self.path.read_text(encoding="utf-8")).get("pid") == os.getpid():
                self.path.unlink()


def setup_logger(path: Path) -> logging.Logger:
    path.parent.mkdir(parents=True, exist_ok=True)
    logger = logging.getLogger("adis.model-download")
    logger.setLevel(logging.INFO)
    logger.handlers.clear()
    handler = RotatingFileHandler(path, maxBytes=1024 * 1024, backupCount=1, encoding="utf-8")
    handler.setFormatter(logging.Formatter("%(message)s"))
    logger.addHandler(handler)
    return logger


def provision(kind: str, cache: Path, manifest_path: Path, manifest: dict[str, Any], event) -> None:
    from huggingface_hub import HfApi, hf_hub_download, try_to_load_from_cache
    model = MODELS[kind]
    entry = {"ready": False, "state": "downloading", "kind": kind,
             "modelId": model["id"], "revision": model["revision"], "license": model["license"],
             "source": model["source"], "ownWeights": False, "files": [],
             "expectedBytes": 0, "verifiedBytes": 0, "snapshotPath": None}
    manifest["models"][kind] = entry
    write_manifest(manifest_path, manifest)
    try:
        info = HfApi(endpoint="https://huggingface.co", token=False).model_info(
            model["id"], revision=model["revision"], files_metadata=True)
        if info.sha != model["revision"]:
            raise JobError("revision_mismatch", "Der Server meldet eine abweichende Modellrevision.")
        metadata = {item.rfilename: item for item in info.siblings}
        for name in REQUIRED_FILES[kind]:
            if name not in metadata:
                raise JobError("metadata_missing", f"Die festgelegte Datei fehlt im offiziellen Modell: {name}")
        entry["expectedBytes"] = sum(int(field(metadata[name], "size", 0)) for name in REQUIRED_FILES[kind])
        missing_bytes = sum(int(field(metadata[name], "size", 0)) for name in REQUIRED_FILES[kind]
                            if not isinstance(try_to_load_from_cache(model["id"], name, cache_dir=str(cache), revision=model["revision"]), str))
        if shutil.disk_usage(cache).free < missing_bytes + 2 * 1024 ** 3:
            raise JobError("insufficient_disk", "Für fehlende Modelldateien und 2 GiB Reserve fehlt Speicherplatz.")
        write_manifest(manifest_path, manifest)
        event({"type": "model_start", "kind": kind, "modelId": model["id"],
               "revision": model["revision"], "expectedBytes": entry["expectedBytes"]})
        for name in REQUIRED_FILES[kind]:
            event({"type": "download_file", "kind": kind, "path": name,
                   "expectedBytes": field(metadata[name], "size")})
            for verification_attempt in range(2):
                local = Path(hf_hub_download(repo_id=model["id"], filename=name, revision=model["revision"],
                                            cache_dir=str(cache), endpoint="https://huggingface.co", token=False,
                                            force_download=verification_attempt > 0))
                entry["state"] = "verifying"
                write_manifest(manifest_path, manifest)
                try:
                    verified = verified_file(local, metadata[name], name)
                    break
                except JobError as error:
                    if error.code != "checksum_mismatch" or verification_attempt > 0:
                        raise
                    event({"type": "verification_retry", "kind": kind, "path": name,
                           "message": "Prüfsumme abweichend; genau diese Datei wird einmal erneut geladen."})
            snapshot = local
            for _ in PurePosixPath(name).parts:
                snapshot = snapshot.parent
            entry["snapshotPath"] = str(snapshot.absolute())
            entry["files"].append(verified)
            entry["verifiedBytes"] += verified["bytes"]
            entry["state"] = "downloading"
            write_manifest(manifest_path, manifest)
            event({"type": "file_verified", "kind": kind, "path": name,
                   "verifiedBytes": entry["verifiedBytes"], "expectedBytes": entry["expectedBytes"]})
        entry.update(ready=True, state="ready", verifiedAt=utc_now())
        write_manifest(manifest_path, manifest)
        event({"type": "model_ready", "kind": kind, "modelId": model["id"],
               "verifiedBytes": entry["verifiedBytes"], "snapshotPath": entry["snapshotPath"]})
    except Exception as error:
        code = error.code if isinstance(error, JobError) else "download_failed"
        if type(error).__name__ == "GatedRepoError":
            code = "gated_auth_required"
        entry.update(ready=False, state="error", error={"code": code, "message": str(error)[:1200]})
        write_manifest(manifest_path, manifest)
        event({"type": "model_error", "kind": kind, **entry["error"]})
        raise


def main(argv: list[str] | None = None) -> int:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
        sys.stderr.reconfigure(encoding="utf-8")
    home = Path(os.environ.get("LOCALAPPDATA", str(Path.home()))) / "AdisKiModels"
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--kinds", nargs="+", choices=tuple(MODELS), default=list(MODELS))
    parser.add_argument("--cache", type=Path, default=home / "cache")
    parser.add_argument("--manifest", type=Path, default=home / "manifest.json")
    parser.add_argument("--log", type=Path, default=Path(__file__).resolve().parents[2] / "desktop" / ".local" / "media-model-download-20261118.log")
    args = parser.parse_args(argv)
    logger = setup_logger(args.log.absolute())

    def event(item: dict[str, Any]) -> None:
        line = json.dumps({"time": utc_now(), **item}, ensure_ascii=False, allow_nan=False)
        logger.info(line)
        print(line, flush=True)

    cache, manifest_path = args.cache.absolute(), args.manifest.absolute()
    try:
        for path in (cache, manifest_path.parent):
            if any(parent.exists() and is_reparse(parent) for parent in (path, *path.parents)):
                raise JobError("invalid_cache", "Cache und Manifest dürfen keine Junctions oder symbolischen Links als Eltern enthalten.")
            path.mkdir(parents=True, exist_ok=True)
        os.environ["HF_HUB_DISABLE_XET"] = "1"
        os.environ["HF_HUB_DISABLE_TELEMETRY"] = "1"
        os.environ["HF_HUB_DISABLE_PROGRESS_BARS"] = "1"
        os.environ["HF_HUB_DOWNLOAD_TIMEOUT"] = "120"
        os.environ.pop("HF_HUB_OFFLINE", None)
        os.environ.pop("TRANSFORMERS_OFFLINE", None)
        from huggingface_hub.utils import disable_progress_bars
        disable_progress_bars()
        with DownloadLock(manifest_path.with_name(".download.lock")):
            manifest = {"schemaVersion": 1, "cacheDir": str(cache), "models": {}}
            if manifest_path.is_file():
                previous = json.loads(manifest_path.read_text(encoding="utf-8"))
                if previous.get("schemaVersion") == 1 and previous.get("cacheDir") == str(cache) and isinstance(previous.get("models"), dict):
                    manifest["models"] = previous["models"]
            failed = []
            for kind in dict.fromkeys(args.kinds):
                try:
                    provision(kind, cache, manifest_path, manifest, event)
                except Exception:
                    failed.append(kind)
            try:
                from enhance import ensure_weights,MODEL_SHA256,MODEL_URL,MODEL_SIZE
                upscaler=ensure_weights(cache,download=True)
                manifest['upscaler']={'ready':True,'path':str(upscaler),'sha256':MODEL_SHA256,'bytes':MODEL_SIZE,'source':MODEL_URL,'license':'BSD-3-Clause','ownWeights':False}
                write_manifest(manifest_path,manifest)
                event({'type':'model_ready','kind':'upscaler','bytes':MODEL_SIZE,'sha256':MODEL_SHA256})
            except Exception as error:
                failed.append('upscaler');event({'type':'model_error','kind':'upscaler','message':str(error)[:600]})
            event({"type": "complete", "readyKinds": [kind for kind, entry in manifest["models"].items() if entry.get("ready")],
                   "failedKinds": failed, "manifest": str(manifest_path)})
            return 1 if failed else 0
    except Exception as error:
        event({"type": "error", "code": error.code if isinstance(error, JobError) else "setup_failed", "message": str(error)[:1200]})
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
