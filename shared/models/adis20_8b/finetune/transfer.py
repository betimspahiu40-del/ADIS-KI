"""Export own training artifacts through explicit, hash-checked download links.

The notebook remains idle while training runs in its separate process. No
private files, tokens, Drive access or public file server are used.
"""
import base64
import hashlib
import html
import json
from pathlib import Path
import zipfile

ROOT = Path("/content/adis-owned-finetune")


def sha(path):
    value = hashlib.sha256()
    with Path(path).open("rb") as stream:
        while block := stream.read(4 * 1024**2):
            value.update(block)
    return value.hexdigest()


def file_path(relative):
    root = ROOT.resolve()
    path = (root / relative).resolve()
    if not path.is_relative_to(root) or not path.is_file() or path.is_symlink():
        raise ValueError("The requested artifact is not a regular own-run file")
    return path


def snapshot_checkpoint(step):
    if not isinstance(step, int) or step not in (64, 128, 192, 256):
        raise ValueError("Unknown training checkpoint")
    checkpoint = ROOT / "result/checkpoints" / ("checkpoint-" + str(step))
    marker = json.loads((checkpoint / "adis-checkpoint-complete.json").read_text())
    if marker["optimizerSteps"] != step or sha(checkpoint / "adapter_model.safetensors") != marker["adapterSha256"]:
        raise ValueError("Checkpoint has not finished writing or its weights changed")
    directory = ROOT / "snapshots"
    directory.mkdir(exist_ok=True)
    archive = directory / ("ADIS-checkpoint-" + str(step) + ".zip")
    if not archive.exists():
        with zipfile.ZipFile(archive, "x", compression=zipfile.ZIP_STORED, allowZip64=True) as output:
            for source in sorted(checkpoint.rglob("*")):
                if source.is_symlink():
                    raise ValueError("Checkpoint contains a symlink")
                if source.is_file():
                    output.write(source, source.relative_to(checkpoint).as_posix())
    metadata = {"relativePath": archive.relative_to(ROOT).as_posix(), "bytes": archive.stat().st_size,
                "sha256": sha(archive), "optimizerSteps": step, "adapterSha256": marker["adapterSha256"],
                "completeAssistantValidated": False, "purpose": "recoverable own training checkpoint"}
    (directory / (archive.name + ".json")).write_text(json.dumps(metadata, indent=2), encoding="utf-8")
    print("ADIS_CHECKPOINT_SNAPSHOT", json.dumps(metadata), flush=True)
    return metadata


def chunk(relative, index, *, chunk_mib=16):
    from IPython.display import HTML, display
    if not isinstance(index, int) or index < 0 or chunk_mib not in (4, 8, 16, 32, 64):
        raise ValueError("Invalid transfer chunk")
    path = file_path(relative)
    length = chunk_mib * 1024**2
    offset = index * length
    size = path.stat().st_size
    if offset >= size:
        raise ValueError("Transfer chunk beyond artifact")
    with path.open("rb") as stream:
        stream.seek(offset)
        value = stream.read(length)
    metadata = {"name": path.name, "index": index, "offset": offset, "bytes": len(value),
                "totalBytes": size, "parts": (size + length - 1) // length,
                "sha256": hashlib.sha256(value).hexdigest()}
    name = path.name + ".part-" + str(index).zfill(4)
    link = '<a download="' + html.escape(name, quote=True) + '" href="data:application/octet-stream;base64,'
    link += base64.b64encode(value).decode() + '">ADIS-Dateiteil ' + str(index) + '</a>'
    # The bytes are the explicit file-download link, never notebook hidden state.
    display(HTML('<pre id="adis-transfer-metadata">' + html.escape(json.dumps(metadata)) + '</pre>' + link))
    return metadata
