"""Prepare only authored source for the approved ephemeral Colab session."""
import argparse
import base64
import hashlib
import io
import json
from pathlib import Path
import zipfile

HERE = Path(__file__).resolve().parent


def prepare(output, *, background=False, adapter_only=False, resume_archive_sha256=None, auto_download=False):
    if auto_download and background:
        raise ValueError("Automatic browser downloads require the visible parent monitor")
    if resume_archive_sha256 and (len(resume_archive_sha256) != 64 or any(c not in "0123456789abcdef" for c in resume_archive_sha256)):
        raise ValueError("Expected the SHA-256 of an authenticated own checkpoint archive")
    root = Path(output).resolve()
    root.mkdir(parents=True, exist_ok=True)
    buffer = io.BytesIO()
    names = ("config.json", "tool_schemas.json", "data.py", "train.py", "finalize_export.py",
             "transfer.py", "browser_transfer.py", "export.py", "import_artifacts.py")
    hashes = {}
    with zipfile.ZipFile(buffer, "w", zipfile.ZIP_DEFLATED) as archive:
        for name in names:
            content = (HERE / name).read_bytes()
            hashes[name] = hashlib.sha256(content).hexdigest()
            archive.writestr(name, content)
    encoded = base64.b64encode(buffer.getvalue()).decode()
    code = '''import base64, hashlib, io, json, os, pathlib, subprocess, sys, time, zipfile
os.environ.update(HF_HUB_DISABLE_IMPLICIT_TOKEN="1", HF_HUB_DISABLE_TELEMETRY="1", WANDB_DISABLED="true")
root=pathlib.Path("/content/adis-owned-finetune")
root.mkdir(exist_ok=True)
hashes=HASHES
payload=base64.b64decode("PAYLOAD")
with zipfile.ZipFile(io.BytesIO(payload)) as archive:
    if set(archive.namelist()) != set(hashes): raise ValueError("Unexpected source archive")
    for name, expected in hashes.items():
        value=archive.read(name)
        if hashlib.sha256(value).hexdigest()!=expected: raise ValueError("Source hash mismatch")
        (root/name).write_bytes(value)
print("ADIS_AUTHORED_SOURCE_VERIFIED",hashes,flush=True)
data=root/"dataset"
if not data.exists():
    subprocess.run([sys.executable,str(root/"data.py"),"--output",str(data)],check=True)
manifest=json.loads((data/"manifest.json").read_text())
if manifest["trainSha256"]!="TRAIN_HASH" or manifest["evalSha256"]!="EVAL_HASH": raise ValueError("Cloud/local data mismatch")
print("ADIS_DATA_IDENTICAL_TO_LOCAL",flush=True)
resume_hash=RESUME_HASH
resume_checkpoint=None
if resume_hash:
    source=pathlib.Path("/content/ADIS-checkpoint-64.zip")
    value=hashlib.sha256()
    with source.open("rb") as stream:
        while block:=stream.read(4*1024**2): value.update(block)
    if value.hexdigest()!=resume_hash: raise ValueError("Uploaded checkpoint archive differs from the verified local copy")
    resume_checkpoint=root/"resume/checkpoint-64"
    resume_checkpoint.mkdir(parents=True,exist_ok=False)
    with zipfile.ZipFile(source) as archive:
        if archive.testzip() is not None: raise ValueError("Checkpoint component CRC mismatch")
        for entry in archive.infolist():
            target=(resume_checkpoint/entry.filename).resolve()
            if not target.is_relative_to(resume_checkpoint.resolve()) or "\\\\" in entry.filename or ((entry.external_attr>>16)&0o170000)==0o120000:
                raise ValueError("Unsafe checkpoint path")
        archive.extractall(resume_checkpoint)
    marker=json.loads((resume_checkpoint/"adis-checkpoint-complete.json").read_text())
    if marker["optimizerSteps"]!=64: raise ValueError("Unexpected resume step")
    with (resume_checkpoint/"adapter_model.safetensors").open("rb") as stream:
        value=hashlib.file_digest(stream,"sha256").hexdigest()
    if value!=marker["adapterSha256"]: raise ValueError("Resume weights differ")
    print("ADIS_AUTHENTICATED_RESUME",64,resume_hash,flush=True)
log=root/"training.log"
if (root/"training.pid").exists(): raise RuntimeError("A training launch is already recorded; inspect it before restarting")
command=[sys.executable,"-u",str(root/"train.py"),"--data",str(data),"--output",str(root/"result")]
if ADAPTER_ONLY: command.append("--adapter-only")
if resume_checkpoint is not None: command.extend(["--resume-checkpoint",str(resume_checkpoint)])
requested_steps=set()
if AUTO_DOWNLOAD:
    sys.path.insert(0,str(root))
    from transfer import snapshot_checkpoint
    from google.colab import files
with log.open("w") as stream:
    process=subprocess.Popen(command,stdout=stream,stderr=subprocess.STDOUT,start_new_session=True)
    (root/"training.pid").write_text(str(process.pid))
    print("ADIS_TRAINING_PROCESS",process.pid,flush=True)
    previous=""
    while not BACKGROUND and process.poll() is None:
        time.sleep(20)
        tail=log.read_text(errors="replace")[-2400:]
        if tail!=previous:
            print(tail,flush=True)
            previous=tail
        if AUTO_DOWNLOAD:
            for marker in sorted((root/"result/checkpoints").glob("*/adis-checkpoint-complete.json")):
                step=json.loads(marker.read_text())["optimizerSteps"]
                if step not in requested_steps:
                    snapshot=snapshot_checkpoint(step)
                    files.download(str(root/snapshot["relativePath"]))
                    requested_steps.add(step)
                    print("ADIS_BROWSER_CHECKPOINT_DOWNLOAD_REQUESTED",step,flush=True)
    if not BACKGROUND:
        print(log.read_text(errors="replace")[-12000:],flush=True)
        if process.returncode: raise RuntimeError("ADIS training stopped; exit="+str(process.returncode))
        if AUTO_DOWNLOAD:
            files.download(str(root/"ADIS-8B-trained-adapter.zip"))
            print("ADIS_BROWSER_FINAL_ADAPTER_DOWNLOAD_REQUESTED",flush=True)
print("ADIS_BACKGROUND_STARTED" if BACKGROUND else "ADIS_TRAINING_PROCESS_COMPLETE",flush=True)
'''
    manifest = json.loads((root / "dataset-v2" / "manifest.json").read_text(encoding="utf-8"))
    code = code.replace("HASHES", repr(hashes)).replace("PAYLOAD", encoded).replace("TRAIN_HASH", manifest["trainSha256"]).replace("EVAL_HASH", manifest["evalSha256"])
    code = code.replace("if ADAPTER_ONLY:", "if "+repr(adapter_only)+":")
    code = code.replace("RESUME_HASH",repr(resume_archive_sha256)).replace("AUTO_DOWNLOAD",repr(auto_download))
    code = code.replace("not BACKGROUND", "not "+repr(background)).replace(" if BACKGROUND else", " if "+repr(background)+" else")
    compile(code, "colab-bootstrap.py", "exec")
    (root / "colab-bootstrap.py").write_text(code, encoding="utf-8", newline="\n")
    notebook = {"nbformat": 4, "nbformat_minor": 5, "metadata": {"accelerator": "GPU", "kernelspec": {"display_name": "Python 3", "name": "python3"}},
                "cells": [{"cell_type": "markdown", "metadata": {}, "source": ["# ADIS own QLoRA adaptation\n", "Qwen3-VL-8B base, own synthetic training data and own adaptation weights. No private data.\n"]},
                          {"cell_type": "code", "metadata": {}, "source": (HERE / "install.py").read_text(encoding="utf-8").splitlines(keepends=True), "outputs": [], "execution_count": None},
                          {"cell_type": "code", "metadata": {}, "source": code.splitlines(keepends=True), "outputs": [], "execution_count": None}]}
    (root / "ADIS-8B-Own-Finetune.ipynb").write_text(json.dumps(notebook, indent=2), encoding="utf-8")
    (root / "source-hashes.json").write_text(json.dumps(hashes, indent=2), encoding="utf-8")
    print(json.dumps({"bootstrapBytes": len(code.encode()), "sourceHashes": hashes}))


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", required=True)
    parser.add_argument("--background", action="store_true")
    parser.add_argument("--adapter-only", action="store_true")
    parser.add_argument("--resume-archive-sha256")
    parser.add_argument("--auto-download", action="store_true")
    args=parser.parse_args()
    prepare(args.output, background=args.background, adapter_only=args.adapter_only,
            resume_archive_sha256=args.resume_archive_sha256, auto_download=args.auto_download)
