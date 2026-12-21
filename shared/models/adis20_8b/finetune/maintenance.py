"""Verify the deployed ADIS GGUF and optionally train an offline candidate."""

import argparse
from contextlib import contextmanager
from datetime import datetime, timezone
import importlib.util
import json
import os
from pathlib import Path
import secrets
import shutil
import socket
import subprocess
import sys
import time
from urllib.error import URLError
from urllib.request import Request
from uuid import uuid4

from data import build
from train import digest
from verify_native import LOOPBACK, MODEL, verify

HERE = Path(__file__).resolve().parent
ACTIVE = HERE.parent / "artifacts" / "qwen-adapter-20261120"
TRAIN_MIN_MIB = 14 * 1024


def read(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def write(path, value):
    pending = path.with_suffix(".tmp")
    pending.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    pending.replace(path)


def utc_now():
    return datetime.now(timezone.utc).isoformat()


def artifacts(active):
    registration = read(active / "local-runtime.json")
    manifest = read(active / "training_manifest.json")
    if (not all(registration.get(key) is True for key in ("inferenceVerified", "toolsVerified", "visionVerified"))
            or manifest.get("domainQualityGatePassed") is not True):
        raise ValueError("Current ADIS model is missing verified registration")
    runtime_root = (Path(os.environ["LOCALAPPDATA"]) / "AdisKiModels").resolve()
    files = []
    for path, root, expected in (
        (Path(registration["server"]), runtime_root, registration["serverSha256"]),
        (active / registration["model"], active, registration["modelSha256"]),
        (active / registration["projector"], active, registration["projectorSha256"]),
        (active / "adapter" / "adapter_model.safetensors", active, manifest["adapterSha256"]),
    ):
        path = path.resolve(strict=True)
        if not path.is_relative_to(root) or not path.is_file() or digest(path) != expected.lower():
            raise ValueError("Current ADIS artifacts differ from their registered hashes")
        files.append(path)
    if files[0].name.lower() != "llama-server.exe":
        raise ValueError("Unexpected local runtime executable")
    return files, registration["modelSha256"], manifest


@contextmanager
def local_evaluator(files, log):
    with socket.socket() as reserve:
        reserve.bind(("127.0.0.1", 0))
        port = reserve.getsockname()[1]
    server, model, projector, _ = files
    address = f"http://127.0.0.1:{port}"
    api_key = secrets.token_urlsafe(32)
    auth = {"Authorization": "Bearer " + api_key}
    runtime_env = {key: value for key, value in os.environ.items()
                   if not key.upper().startswith(("LLAMA_ARG_", "LLAMA_API_KEY"))}
    runtime_env["LLAMA_API_KEY"] = api_key
    command = [str(server), "--model", str(model), "--mmproj", str(projector),
               "--alias", MODEL, "--host", "127.0.0.1", "--port", str(port),
               "--ctx-size", "4096", "--fit-ctx", "4096", "--parallel", "1",
               "--gpu-layers", "auto", "--fit-target", "1024", "--no-mmproj-offload",
               "--image-min-tokens", "1024", "--image-max-tokens", "1024", "--jinja"]
    with log.open("wb") as stream:
        process = subprocess.Popen(command, stdout=stream, stderr=subprocess.STDOUT, env=runtime_env,
                                   creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        try:
            deadline = time.monotonic() + 180
            while time.monotonic() < deadline:
                if process.poll() is not None:
                    raise RuntimeError("The isolated ADIS runtime stopped before becoming ready")
                try:
                    with LOOPBACK.open(Request(address + "/v1/models", headers=auth), timeout=3) as response:
                        names = {row["id"] for row in json.load(response)["data"]}
                    if names != {MODEL}:
                        raise RuntimeError("The local evaluator did not load the ADIS model")
                    break
                except URLError:
                    time.sleep(1)
            else:
                raise TimeoutError("The isolated ADIS runtime did not start in time")
            yield address + "/v1/chat/completions", api_key
        finally:
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=15)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait(timeout=15)


def training_capacity():
    try:
        query = subprocess.run(
            ["nvidia-smi", "--query-gpu=index,memory.total,memory.free", "--format=csv,noheader,nounits"],
            check=True, capture_output=True, text=True, timeout=10,
            creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        gpus = [tuple(int(field.strip()) for field in row.split(",")) for row in query.stdout.splitlines()]
    except (OSError, ValueError, subprocess.SubprocessError):
        return "cuda-unavailable", None, 0
    total = max((gpu[1] for gpu in gpus), default=0)
    free = [gpu for gpu in gpus if gpu[1] >= TRAIN_MIN_MIB and gpu[2] >= TRAIN_MIN_MIB]
    if total < TRAIN_MIN_MIB:
        return "insufficient-vram", None, total
    if not free:
        return "gpu-busy", None, total
    if not all(importlib.util.find_spec(name) for name in ("unsloth", "torch", "transformers", "peft", "bitsandbytes")):
        return "training-runtime-missing", None, total
    return "ready", max(free, key=lambda gpu: gpu[2])[0], total


def train_candidate(run, adapter, manifest, gpu):
    dataset = run / "dataset"
    corpus = build(dataset, maintenance=True)
    if corpus["trainSha256"] == manifest["trainDatasetSha256"]:
        return {"training": "dataset-already-used"}
    index = run.parent / "last-candidate.json"
    if index.exists():
        previous = read(index)
        if (previous.get("initialAdapterSha256") == manifest["adapterSha256"]
                and previous.get("trainDatasetSha256") == corpus["trainSha256"]
                and previous.get("evalDatasetSha256") == corpus["evalSha256"]):
            return {"training": "candidate-already-evaluated", "previousCandidate": previous["run"]}
    receipt = run / "candidate" / "training_manifest.json"
    env = {**os.environ, "CUDA_VISIBLE_DEVICES": str(gpu), "HF_HUB_OFFLINE": "1",
           "TRANSFORMERS_OFFLINE": "1", "HF_HUB_DISABLE_TELEMETRY": "1"}
    with (run / "training.log").open("wb") as stream:
        subprocess.run(
            [sys.executable, "-u", str(HERE / "train.py"), "--data", str(dataset), "--output",
             str(receipt.parent), "--adapter-only", "--offline", "--initial-adapter", str(adapter.parent)],
            cwd=run, env=env, stdout=stream, stderr=subprocess.STDOUT, check=True, timeout=3 * 3600)
    candidate = read(receipt)
    candidate_hash = digest(receipt.parent / "adapter" / adapter.name)
    if (candidate.get("optimizerSteps", 0) <= 0 or candidate.get("initialAdapterSha256") != manifest["adapterSha256"]
            or candidate_hash != candidate.get("adapterSha256") or candidate_hash == manifest["adapterSha256"]):
        raise ValueError("Candidate has no verified optimizer update from the active ADIS adapter")
    result = {
        "training": "candidate-ready" if candidate["domainQualityGatePassed"] else "candidate-quality-gate-failed",
        "optimizerSteps": candidate["optimizerSteps"],
        "candidateAdapterSha256": candidate_hash,
        "baselineEvaluationLoss": candidate["baselineEvalLoss"],
        "candidateEvaluationLoss": candidate["afterEvalLoss"],
    }
    write(index, {"run": run.name, "initialAdapterSha256": manifest["adapterSha256"],
                  "trainDatasetSha256": corpus["trainSha256"], "evalDatasetSha256": corpus["evalSha256"], **result})
    return result


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--check-prerequisites", action="store_true")
    args = parser.parse_args()
    output = args.output.resolve()
    output.mkdir(parents=True, exist_ok=True)
    run = output / (datetime.now().strftime("%Y%m%d-%H%M%S") + "-" + uuid4().hex[:8])
    run.mkdir()
    state = {"started": utc_now(), "model": MODEL, "run": run.name, "activeWeightsChanged": False,
             "requiredTrainingMiB": TRAIN_MIN_MIB, "evaluation": "pending", "training": "not-started"}
    report = output / ("prerequisites.json" if args.check_prerequisites else "last-run.json")
    write(report, state)
    exit_code = 0
    try:
        capacity, gpu, total = training_capacity()
        state.update(training=capacity, installedGpuMiB=total)
        if args.check_prerequisites:
            state["evaluation"] = "prerequisites-only"
        else:
            files, model_hash, manifest = artifacts(ACTIVE.resolve())
            state["deployedModelSha256"] = model_hash
            with local_evaluator(files, run / "llama.log") as (endpoint, api_key):
                evidence = verify(run / "current", endpoint=endpoint, api_key=api_key)
            passed = sum(case["passed"] for case in evidence)
            state.update(evaluation="passed" if passed == len(evidence) else "failed",
                         passed=passed, cases=len(evidence))
            if passed != len(evidence):
                state["training"] = "baseline-needs-review"
                exit_code = 1
            elif capacity == "ready":
                if shutil.disk_usage(run).free < 4 * 1024**3:
                    state["training"] = "insufficient-disk"
                else:
                    write(report, state)
                    state.update(train_candidate(run, files[3], manifest, gpu))
    except (OSError, RuntimeError, KeyError, ValueError, subprocess.SubprocessError) as error:
        if state["evaluation"] == "pending":
            state["evaluation"] = "failed"
        elif state["training"] == "ready":
            state["training"] = "failed"
        state["error"] = str(error)[:450]
        exit_code = 1
    finally:
        state["finished"] = utc_now()
        write(run / "result.json", state)
        write(report, state)
    print(json.dumps(state, ensure_ascii=False, indent=2), flush=True)
    return exit_code


if __name__ == "__main__":
    raise SystemExit(main())
