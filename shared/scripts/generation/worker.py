"""Offline, one-job media generator. Stdout is a JSON-lines protocol only.

Run with the isolated media Python, never with the backend's Python environment.
The supervisor uses a fresh subprocess per attempt so a CUDA OOM really releases
the CUDA pipeline before an unchanged job is retried on the CPU.
"""
from __future__ import annotations

import argparse
import contextlib
import ctypes
import dataclasses
import gc
import json
import math
import os
from pathlib import Path
import secrets
import shutil
import stat
import subprocess
import sys
import time
from typing import Any, Callable


GIB = 1024 ** 3
MAX_JOB_BYTES = 256 * 1024
MODELS = {
    "image": {
        "id": "stable-diffusion-v1-5/stable-diffusion-v1-5",
        "revision": "451f4fe16113bff5a5d2269ed5ad43b0592e9a14",
        "license": "creativeml-openrail-m",
        "source": "https://huggingface.co/stable-diffusion-v1-5/stable-diffusion-v1-5",
        "cpu_ram_gib": 7.0,
        "offload_ram_gib": 3.5,
    },
    "video": {
        "id": "cerspense/zeroscope_v2_576w",
        "revision": "6963642a64dbefa93663d1ecebb4ceda2d9ecb28",
        "license": "cc-by-nc-4.0",
        "source": "https://huggingface.co/cerspense/zeroscope_v2_576w",
        "cpu_ram_gib": 10.0,
        "offload_ram_gib": 4.5,
    },
    "audio": {
        "id": "cvssp/audioldm-s-full-v2",
        "revision": "feeb3d14203495a4b6ac0893cbdedb2159b4819c",
        "license": "cc-by-nc-sa-4.0",
        "source": "https://huggingface.co/cvssp/audioldm-s-full-v2",
        "cpu_ram_gib": 4.0,
        "offload_ram_gib": 2.0,
    },
}
ALLOWED_FIELDS = {
    "kind", "prompt", "seed", "width", "height", "frames", "steps", "device",
    "cacheDir", "modelId", "revision", "durationSeconds", "fps", "outputWidth", "outputHeight", "outputFps",
}


class JobError(Exception):
    def __init__(self, code: str, message: str):
        super().__init__(message)
        self.code = code


@dataclasses.dataclass(frozen=True)
class Job:
    kind: str
    prompt: str
    seed: int
    width: int
    height: int
    frames: int
    steps: int
    device: str
    cache_dir: str
    model_id: str
    revision: str
    duration_seconds: float
    fps: int
    output_width: int
    output_height: int
    output_fps: int

    def to_request(self) -> dict[str, Any]:
        return {
            "kind": self.kind, "prompt": self.prompt, "seed": self.seed,
            "width": self.width, "height": self.height, "frames": self.frames,
            "steps": self.steps, "device": self.device, "cacheDir": self.cache_dir,
            "modelId": self.model_id, "revision": self.revision,
            "durationSeconds": self.duration_seconds, "fps": self.fps,
            "outputWidth":self.output_width,"outputHeight":self.output_height,"outputFps":self.output_fps,
        }


def integer(value: Any, field: str, low: int, high: int) -> int:
    if isinstance(value, bool) or not isinstance(value, int) or not low <= value <= high:
        raise JobError("invalid_job", f"{field} muss eine ganze Zahl zwischen {low} und {high} sein.")
    return value


def validate_job(raw: Any) -> Job:
    if not isinstance(raw, dict):
        raise JobError("invalid_job", "Der Auftrag muss ein JSON-Objekt sein.")
    unexpected = set(raw) - ALLOWED_FIELDS
    if unexpected:
        raise JobError("invalid_job", "Unbekannte Auftragsfelder: " + ", ".join(sorted(unexpected)))
    kind = raw.get("kind")
    if not isinstance(kind, str) or kind not in MODELS:
        raise JobError("invalid_job", "kind muss image, video oder audio sein.")
    prompt = raw.get("prompt")
    if not isinstance(prompt, str) or not prompt.strip() or len(prompt) > 12000 or "\0" in prompt:
        raise JobError("invalid_job", "prompt muss 1 bis 12000 Zeichen enthalten.")
    device = raw.get("device", "auto")
    if device not in ("auto", "cpu"):
        raise JobError("invalid_job", "device muss auto oder cpu sein.")
    model = MODELS[kind]
    if raw.get("modelId", model["id"]) != model["id"]:
        raise JobError("model_not_allowed", "Dieses Modell ist für den Auftrag nicht freigegeben.")
    if raw.get("revision", model["revision"]) != model["revision"]:
        raise JobError("model_not_allowed", "Nur die festgelegte Modellrevision ist freigegeben.")
    seed = integer(raw.get("seed", secrets.randbits(63)), "seed", 0, 2 ** 63 - 1)
    width = integer(raw.get("width", 576 if kind == "video" else 512), "width", 128, 576 if kind == "video" else 512)
    height = integer(raw.get("height", 320 if kind == "video" else 512), "height", 128, 320 if kind == "video" else 512)
    if width % 8 or height % 8:
        raise JobError("invalid_job", "width und height müssen durch 8 teilbar sein.")
    frames = integer(raw.get("frames", 8), "frames", 4, 120)
    steps = integer(raw.get("steps", 10 if kind == "audio" else 20), "steps", 1, 50 if kind != "video" else 40)
    fps = integer(raw.get("fps", 8), "fps", 1, 30)
    duration = raw.get("durationSeconds", 5.0)
    if isinstance(duration, bool) or not isinstance(duration, (int, float)) or not 0.5 <= duration <= 30 or not math.isfinite(duration):
        raise JobError("invalid_job", "durationSeconds muss zwischen 0,5 und 30 liegen.")
    output_width=integer(raw.get('outputWidth',width),'outputWidth',128,4096)
    output_height=integer(raw.get('outputHeight',height),'outputHeight',128,4096)
    output_fps=integer(raw.get('outputFps',fps),'outputFps',1,30)
    if output_width%2 or output_height%2 or output_width*output_height>4096*4096:
        raise JobError('invalid_job','Ausgabeabmessungen müssen gerade sein und dürfen 4096 × 4096 nicht überschreiten.')
    cache = raw.get("cacheDir")
    if cache is None:
        cache = os.environ.get("ADIS_MODELS_CACHE") or str(Path(os.environ.get("LOCALAPPDATA", str(Path.home()))) / "AdisKiModels" / "cache")
    if not isinstance(cache, str) or not cache.strip() or "\0" in cache:
        raise JobError("invalid_job", "cacheDir muss ein absoluter lokaler Pfad sein.")
    cache_path = Path(cache).expanduser()
    if not cache_path.is_absolute() or str(cache_path).startswith(("\\\\", "//")):
        raise JobError("invalid_job", "cacheDir muss ein absoluter lokaler Pfad sein.")
    return Job(kind, prompt, seed, width, height, frames, steps, device,
               str(cache_path.resolve()), model["id"], model["revision"], float(duration), fps,output_width,output_height,output_fps)

def temporal_windows(frames: int, maximum=16, overlap=4):
    """Bound VRAM, reuse common noise in overlapping real temporal generation windows."""
    start=0
    while True:
        count=min(maximum,frames-start)
        yield start,count
        if start+count>=frames: break
        start+=maximum-overlap


def available_ram_bytes() -> int:
    if os.name == "nt":
        class MemoryStatus(ctypes.Structure):
            _fields_ = [("length", ctypes.c_ulong), ("memory_load", ctypes.c_ulong),
                        ("total_phys", ctypes.c_ulonglong), ("avail_phys", ctypes.c_ulonglong),
                        ("total_page", ctypes.c_ulonglong), ("avail_page", ctypes.c_ulonglong),
                        ("total_virtual", ctypes.c_ulonglong), ("avail_virtual", ctypes.c_ulonglong),
                        ("avail_extended_virtual", ctypes.c_ulonglong)]
        status = MemoryStatus()
        status.length = ctypes.sizeof(status)
        if not ctypes.windll.kernel32.GlobalMemoryStatusEx(ctypes.byref(status)):
            raise JobError("memory_check_failed", "Der freie physische Arbeitsspeicher konnte nicht geprüft werden.")
        return int(status.avail_phys)
    # Linux development/tests; MemAvailable excludes actively used memory.
    meminfo = Path("/proc/meminfo")
    if meminfo.exists():
        for line in meminfo.read_text(encoding="ascii").splitlines():
            if line.startswith("MemAvailable:"):
                return int(line.split()[1]) * 1024
    if hasattr(os, "sysconf"):
        return int(os.sysconf("SC_AVPHYS_PAGES")) * int(os.sysconf("SC_PAGE_SIZE"))
    raise JobError("memory_check_failed", "Der freie physische Arbeitsspeicher konnte nicht geprüft werden.")


def preflight_ram(job: Job, device: str, available: int | None = None) -> None:
    free = available_ram_bytes() if available is None else available
    required = MODELS[job.kind]["cpu_ram_gib" if device == "cpu" else "offload_ram_gib"]
    if free < required * GIB:
        raise JobError("insufficient_cpu_ram",
                       f"Für {job.kind} auf {device} sind vorsichtig mindestens {required:g} GiB freier physischer RAM erforderlich; verfügbar: {free / GIB:.2f} GiB. Der Auftrag wurde nicht verkleinert.")


def inference_progress(step: int, requested_steps: int, evaluations: int) -> dict[str, Any]:
    # PNDM may perform an extra warm-up evaluation for a requested step count.
    # Report the actual scheduler evaluation count instead of exceeding 100%.
    total = max(1, evaluations)
    completed = min(max(0, step + 1), total)
    return {"completed": completed, "total": total, "requestedSteps": requested_steps,
            "percent": round(completed / total * 100, 1)}


def is_reparse(path: Path) -> bool:
    info = path.lstat()
    return stat.S_ISLNK(info.st_mode) or bool(getattr(info, "st_file_attributes", 0) & getattr(stat, "FILE_ATTRIBUTE_REPARSE_POINT", 0x400))


def reserve_output(raw_path: str) -> Path:
    output = Path(raw_path).expanduser()
    if not output.is_absolute():
        raise JobError("invalid_output", "Der Ausgabeordner muss ein absoluter Pfad sein.")
    for ancestor in (output, *output.parents):
        if ancestor.exists() and is_reparse(ancestor):
            raise JobError("invalid_output", "Der Ausgabeordner darf keine symbolischen Links oder Junctions enthalten.")
    if output.exists() and (not output.is_dir() or any(output.iterdir())):
        raise JobError("invalid_output", "Der eigene Ausgabeordner muss neu oder leer sein.")
    output.mkdir(parents=True, exist_ok=True)
    return output.resolve()


def emit(event: dict[str, Any]) -> None:
    print(json.dumps(event, ensure_ascii=False, allow_nan=False), flush=True)


@dataclasses.dataclass
class AttemptOutcome:
    result: dict[str, Any] | None = None
    error: dict[str, Any] | None = None


def run_with_fallback(job: Job, output: Path, runner: Callable[..., AttemptOutcome], event: Callable[[dict[str, Any]], None] = emit) -> dict[str, Any]:
    first = runner(job, output, job.device, event)
    if first.result is not None:
        return {**first.result, "fallback": False}
    failure = first.error or {"code": "worker_failed", "message": "Der Medienprozess wurde ohne Ergebnis beendet."}
    if job.device != "auto" or failure.get("code") != "cuda_out_of_memory":
        raise JobError(str(failure.get("code", "worker_failed")), str(failure.get("message", "Medienerzeugung fehlgeschlagen.")))
    event({"type": "progress", "stage": "fallback", "device": "cpu", "fallback": True,
           "reason": "cuda_out_of_memory", "message": "CUDA-Speicher voll. GPU-Prozess beendet; derselbe Auftrag wird einmal unverändert auf der CPU versucht."})
    second = runner(job, output, "cpu", event)
    if second.result is not None:
        return {**second.result, "fallback": True, "fallbackReason": "cuda_out_of_memory"}
    failure = second.error or {"code": "worker_failed", "message": "Der CPU-Prozess wurde ohne Ergebnis beendet."}
    raise JobError(str(failure.get("code", "worker_failed")), str(failure.get("message", "CPU-Wiederholung fehlgeschlagen.")))


def subprocess_attempt(job: Job, output: Path, device: str, event: Callable[[dict[str, Any]], None]) -> AttemptOutcome:
    flags = getattr(subprocess, "CREATE_NO_WINDOW", 0) if os.name == "nt" else 0
    process = subprocess.Popen([sys.executable, str(Path(__file__).resolve()), "--internal-attempt", device, "--output", str(output)],
                               stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=None,
                               text=True, encoding="utf-8", errors="replace", creationflags=flags)
    outcome = AttemptOutcome()
    try:
        assert process.stdin is not None and process.stdout is not None
        process.stdin.write(json.dumps(job.to_request(), ensure_ascii=False))
        process.stdin.close()
        for line in process.stdout:
            try:
                item = json.loads(line)
            except json.JSONDecodeError:
                print("Medienbibliothek schrieb eine unerwartete Diagnose auf stdout.", file=sys.stderr)
                continue
            if not isinstance(item, dict):
                continue
            if item.get("type") == "attempt_result":
                outcome.result = {key: value for key, value in item.items() if key != "type"}
            elif item.get("type") == "attempt_error":
                outcome.error = {key: value for key, value in item.items() if key != "type"}
            elif item.get("type") == "progress":
                event(item)
        returncode = process.wait()
        if returncode != 0:
            outcome.result = None
            if outcome.error is None:
                outcome.error = {"code": "worker_failed", "message": f"Medienprozess beendet (Exit-Code {returncode})."}
        elif outcome.result is None:
            outcome.error = outcome.error or {"code": "worker_failed", "message": "Der Medienprozess lieferte keine Ergebnisdatei."}
        return outcome
    finally:
        if process.poll() is None:
            process.terminate()
            try:
                process.wait(timeout=10)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()
        if process.stdout is not None:
            process.stdout.close()


def configure_offline(cache: str) -> None:
    os.environ["HF_HUB_OFFLINE"] = "1"
    os.environ["TRANSFORMERS_OFFLINE"] = "1"
    os.environ["HF_HUB_DISABLE_TELEMETRY"] = "1"
    os.environ["TOKENIZERS_PARALLELISM"] = "false"
    os.environ["HF_HUB_CACHE"] = cache
    os.environ["HF_ENABLE_PARALLEL_LOADING"] = "false"


def restrict_torch_loading(torch: Any) -> None:
    # Zeroscope's official repository only supplies PyTorch state dictionaries.
    # Never opt out of the restricted unpickler for those .bin files.
    original_load = torch.load

    def restricted_load(*args: Any, **kwargs: Any) -> Any:
        if kwargs.get("weights_only") is False:
            raise JobError("unsafe_weights", "Unsicheres Laden von Pickle-Modellen ist deaktiviert.")
        kwargs["weights_only"] = True
        return original_load(*args, **kwargs)

    torch.load = restricted_load


def export_mp4(frames: Any, path: Path, fps: int) -> None:
    from PIL import Image
    import numpy as np

    ffmpeg = shutil.which("ffmpeg.exe") or shutil.which("ffmpeg")
    if ffmpeg is None:
        raise JobError("ffmpeg_missing", "FFmpeg ist nicht installiert oder nicht im PATH.")
    prepared = []
    for frame in frames:
        if isinstance(frame, Image.Image):
            prepared.append(frame.convert("RGB"))
        else:
            array = np.asarray(frame)
            if np.issubdtype(array.dtype, np.floating):
                array = np.clip(array * 255.0, 0, 255).astype(np.uint8)
            prepared.append(Image.fromarray(array.astype(np.uint8)).convert("RGB"))
    if not prepared or any(frame.size != prepared[0].size for frame in prepared):
        raise JobError("invalid_model_output", "Das Videomodell lieferte keine gültige gleich große Bildfolge.")
    width, height = prepared[0].size
    args = [ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin", "-y", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s:v", f"{width}x{height}", "-r", str(fps), "-i", "pipe:0", "-an", "-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p", "-movflags", "+faststart", str(path)]
    process = subprocess.Popen(args, stdin=subprocess.PIPE, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE,
                               creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0) if os.name == "nt" else 0)
    try:
        assert process.stdin is not None
        for frame in prepared:
            process.stdin.write(frame.tobytes())
        process.stdin.close()
        process.stdin = None
        _, diagnostic = process.communicate()
        if process.returncode:
            raise JobError("video_encode_failed", "FFmpeg konnte das generierte Video nicht kodieren: " + diagnostic.decode("utf-8", errors="replace")[:500])
    finally:
        if process.poll() is None:
            process.kill()
            process.wait()


def configure_video_chunking(unet: Any) -> None:
    from diffusers.models.transformers.transformer_temporal import TransformerTemporalModel

    # Spatial transformers have many spatial tokens but only a small frame batch.
    # Temporal transformers have the opposite layout. Chunk the small dimension
    # of each rather than dispatching thousands of single-token GPU kernels.
    # These are the installed Diffusers 0.35.1 chunking APIs, not model rewrites.
    unet.enable_forward_chunking(chunk_size=1, dim=0)
    temporal_count = 0
    for module in unet.modules():
        if isinstance(module, TransformerTemporalModel):
            for block in module.transformer_blocks:
                block.set_chunk_feed_forward(chunk_size=1, dim=1)
                temporal_count += 1
    if not temporal_count:
        raise JobError("incompatible_runtime", "Das festgelegte Videomodell besitzt keine erwarteten temporalen Transformerblöcke.")


def generate(job: Job, output: Path, requested_device: str, event: Callable[[dict[str, Any]], None]) -> dict[str, Any]:
    started_at = time.monotonic()
    configure_offline(job.cache_dir)
    if job.kind in ('image','video') and (job.output_width,job.output_height)!=(job.width,job.height):
        from enhance import ensure_weights
        ensure_weights(Path(job.cache_dir))
    import torch

    restrict_torch_loading(torch)
    device = "cuda" if requested_device == "auto" and torch.cuda.is_available() else "cpu"
    preflight_ram(job, device)
    if job.kind == "video" and not (shutil.which("ffmpeg.exe") or shutil.which("ffmpeg")):
        raise JobError("ffmpeg_missing", "FFmpeg ist für MP4-Ausgaben erforderlich.")
    dtype = torch.float16 if device == "cuda" else torch.float32
    event({"type": "progress", "stage": "loading", "device": device,
           "message": "Festgelegte Modellgewichte werden ausschließlich aus dem lokalen Cache geladen.",
           "modelId": job.model_id, "revision": job.revision})
    common = dict(revision=job.revision, cache_dir=job.cache_dir, local_files_only=True,
                  torch_dtype=dtype, low_cpu_mem_usage=True)
    if job.kind == "image":
        from diffusers import StableDiffusionPipeline
        pipe = StableDiffusionPipeline.from_pretrained(job.model_id, variant="fp16", use_safetensors=True, **common)
        if pipe.safety_checker is None:
            raise JobError("safety_checker_missing", "Im lokalen Bildmodell fehlt die vorgesehene Sicherheitsprüfung.")
        pipe.enable_vae_slicing()
    elif job.kind == "video":
        from diffusers import TextToVideoSDPipeline
        pipe = TextToVideoSDPipeline.from_pretrained(job.model_id, use_safetensors=False, **common)
        configure_video_chunking(pipe.unet)
        pipe.enable_vae_slicing()
    else:
        from diffusers import AudioLDMPipeline
        pipe = AudioLDMPipeline.from_pretrained(job.model_id, use_safetensors=True, **common)
    if device == "cuda":
        pipe.enable_model_cpu_offload()
    else:
        pipe.to("cpu")
    pipe.set_progress_bar_config(disable=True)
    generator = torch.Generator(device="cpu").manual_seed(job.seed)
    last_progress = 0.0
    progress_index,progress_windows=0,1

    def callback(step: int, timestep: Any, latents: Any) -> None:
        nonlocal last_progress
        now = time.monotonic()
        evaluations = len(pipe.scheduler.timesteps)
        if now - last_progress >= 0.25 or step + 1 >= evaluations:
            progress=inference_progress(step, job.steps, evaluations)
            progress['completed']+=progress_index*evaluations;progress['total']*=progress_windows
            progress['percent']=round(progress['completed']/progress['total']*100,1)
            event({"type": "progress", "stage": "inference", "device": device,**progress})
            last_progress = now

    def image_callback(pipeline: Any, step: int, timestep: Any, values: dict[str, Any]) -> dict[str, Any]:
        callback(step, timestep, None)
        return values

    extension = {"image": "png", "video": "mp4", "audio": "wav"}[job.kind]
    destination = output / f"generated-{job.kind}.{extension}"
    temporary = output / f".attempt-{device}.{extension}"
    if destination.exists():
        raise JobError("output_exists", "Die Ergebnisdatei existiert bereits und wird nicht überschrieben.")
    enhancement=None;windows_count=1
    try:
        with torch.inference_mode():
            if job.kind == "image":
                result = pipe(prompt=job.prompt, height=job.height, width=job.width,
                              negative_prompt='pixelated, blurry, low resolution, jpeg artifacts, blocky textures',
                              num_inference_steps=job.steps, generator=generator,
                              callback_on_step_end=image_callback)
                if result.nsfw_content_detected and any(result.nsfw_content_detected):
                    raise JobError("content_filtered", "Die modellseitige Sicherheitsprüfung hat diese Bildausgabe zurückgehalten.")
                result.images[0].save(temporary, format="PNG")
            elif job.kind == "video":
                import numpy as np
                from PIL import Image
                windows=list(temporal_windows(job.frames));progress_windows=windows_count=len(windows)
                noise=torch.randn((1,pipe.unet.config.in_channels,job.frames,job.height//pipe.vae_scale_factor,job.width//pipe.vae_scale_factor),generator=generator,dtype=dtype,device='cpu')
                frames=[]
                for progress_index,(start,count) in enumerate(windows):
                    event({'type':'progress','stage':'temporal-window','device':device,'message':f'Bewegungsfenster {progress_index+1}/{len(windows)} wird neu generiert'})
                    result=pipe(prompt=job.prompt,negative_prompt='pixelated, low resolution, blurry, jpeg artifacts, distorted textures',height=job.height,width=job.width,num_frames=count,num_inference_steps=job.steps,latents=noise[:,:,start:start+count].clone(),generator=generator,callback=callback,callback_steps=1)
                    part=[np.asarray(frame,dtype=np.float32) for frame in result.frames[0]]
                    if len(part)!=count: raise JobError('invalid_model_output','Unvollständiges generiertes Bewegungsfenster')
                    common=len(frames)-start
                    for index in range(common):
                        weight=(index+1)/(common+1)
                        frames[start+index]=frames[start+index]*(1-weight)+part[index]*weight
                    frames.extend(part[common:])
                if len(frames)!=job.frames: raise JobError('invalid_model_output','Zeitliche Bildfolge hat eine falsche Länge')
                frames=[Image.fromarray(np.clip(frame*255,0,255).astype(np.uint8)) for frame in frames]
                del pipe,result;gc.collect()
                if device=='cuda': torch.cuda.empty_cache()
                if (job.output_width,job.output_height,job.output_fps)!=(job.width,job.height,job.fps):
                    from enhance import video
                    enhancement=video(frames,temporary,job.cache_dir,device,job.output_width,job.output_height,job.fps,job.output_fps,event)
                else: export_mp4(frames,temporary,job.fps)
            else:
                import numpy as np
                from scipy.io import wavfile
                progress_windows=math.ceil(job.duration_seconds/10);parts=[]
                for progress_index in range(progress_windows):
                    seconds=min(10,job.duration_seconds-progress_index*10)
                    result = pipe(prompt=job.prompt, audio_length_in_s=seconds,num_inference_steps=job.steps, generator=generator,callback=callback, callback_steps=1)
                    parts.append(np.asarray(result.audios[0],dtype=np.float32)[:round(seconds*16000)])
                samples=np.concatenate(parts)
                if samples.size == 0 or not np.all(np.isfinite(samples)):
                    raise JobError("invalid_model_output", "Das Audiomodell lieferte keine gültigen Audiodaten.")
                wavfile.write(str(temporary), 16000, (np.clip(samples, -1, 1) * 32767).astype(np.int16))
        if job.kind=='image' and (job.output_width,job.output_height)!=(job.width,job.height):
            del pipe,result;gc.collect()
            if device=='cuda': torch.cuda.empty_cache()
            from enhance import image
            enhancement=image(temporary,temporary,job.cache_dir,device,job.output_width,job.output_height,event)
        if not temporary.is_file() or temporary.stat().st_size == 0:
            raise JobError("invalid_model_output", "Das Modell hat keine gültige Ergebnisdatei erzeugt.")
        os.replace(temporary, destination)
    finally:
        # Only this attempt's exact private temporary path can be removed.
        if temporary.exists() and temporary.is_file() and not is_reparse(temporary):
            temporary.unlink()
    model = MODELS[job.kind]
    return {
        "kind": job.kind, "file": str(destination), "output": str(destination),
        "bytes": destination.stat().st_size, "modelId": job.model_id,
        "revision": job.revision, "license": model["license"], "source": model["source"],
        "ownWeights": False, "baseModel": job.model_id, "actualDevice": device, "seed": job.seed,
        "elapsedSeconds": round(time.monotonic() - started_at, 3),
        "peakCudaAllocatedBytes": torch.cuda.max_memory_allocated() if device == "cuda" else 0,
        "peakCudaReservedBytes": torch.cuda.max_memory_reserved() if device == "cuda" else 0,
        "width": job.output_width if job.kind != "audio" else None,
        "height": job.output_height if job.kind != "audio" else None,
        "frames": round(job.frames/job.fps*job.output_fps) if job.kind == "video" else None,
        "fps": job.output_fps if job.kind == "video" else None,
        "nativeWidth":job.width,"nativeHeight":job.height,"nativeFrames":job.frames if job.kind=='video' else None,
        "nativeFps":job.fps if job.kind=='video' else None,"durationSeconds":job.frames/job.fps if job.kind=='video' else job.duration_seconds if job.kind=='audio' else None,
        "temporalWindows":windows_count,"enhancement":enhancement,
        "audioIncluded": job.kind == "audio", "audioGeneration": "AudioLDM" if job.kind == "audio" else None,
        "forwardChunking": {"spatialDimension": 0, "temporalDimension": 1, "chunkSize": 1} if job.kind == "video" else None,
        "note": "Generatives Videomodell; ohne Ton. Separat erzeugter Ton kann anschließend gemischt werden." if job.kind == "video" else "Aus offen dokumentierten Basisgewichten erzeugt; kein neu trainiertes ADIS-Grundmodell.",
    }


def internal_attempt(args: argparse.Namespace) -> int:
    protocol_stdout = sys.stdout
    actual_device = None

    def event(item: dict[str, Any]) -> None:
        nonlocal actual_device
        if item.get("type") == "progress" and item.get("device") in ("cuda", "cpu"):
            actual_device = item["device"]
        protocol_stdout.write(json.dumps(item, ensure_ascii=False, allow_nan=False) + "\n")
        protocol_stdout.flush()

    try:
        raw = sys.stdin.read(MAX_JOB_BYTES + 1)
        if len(raw.encode("utf-8")) > MAX_JOB_BYTES:
            raise JobError("invalid_job", "Die Auftragsdatei ist zu groß.")
        job = validate_job(json.loads(raw))
        output = Path(args.output).resolve(strict=True)
        if not output.is_dir() or is_reparse(output):
            raise JobError("invalid_output", "Der reservierte Ausgabeordner ist ungültig.")
        # Third-party libraries occasionally print status; keep it off stdout.
        with contextlib.redirect_stdout(sys.stderr):
            result = generate(job, output, args.internal_attempt, event)
        event({"type": "attempt_result", **result})
        return 0
    except Exception as error:
        torch = sys.modules.get("torch")
        oom_class = getattr(torch, "OutOfMemoryError", ()) if torch is not None else ()
        if oom_class and isinstance(error, oom_class) and args.internal_attempt == "auto" and actual_device == "cuda":
            code, message = "cuda_out_of_memory", "Der CUDA-Arbeitsspeicher ist während der tatsächlichen Modellausführung vollgelaufen."
        elif isinstance(error, JobError):
            code, message = error.code, str(error)
        elif isinstance(error, (ImportError, ModuleNotFoundError)):
            code, message = "runtime_missing", "Die isolierte Medien-Laufzeit ist unvollständig: " + str(error)
        elif isinstance(error, OSError) and ("local_files_only" in str(error) or "cached" in str(error) or "offline" in str(error).lower()):
            code, message = "model_not_cached", "Die festgelegten Modellgewichte fehlen im lokalen Cache. Erst den ausdrücklich vorgesehenen Setup-Schritt ausführen. " + str(error)[:400]
        else:
            code, message = "generation_failed", str(error)[:1000] or type(error).__name__
        event({"type": "attempt_error", "code": code, "message": message})
        return 42 if code == "cuda_out_of_memory" else 1


def main(argv: list[str] | None = None) -> int:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
        sys.stderr.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--job", help="Private JSON-Auftragsdatei; wird nicht verändert.")
    parser.add_argument("--output", required=True, help="Neuer oder leerer eigener Ausgabeordner.")
    parser.add_argument("--internal-attempt", choices=("auto", "cpu"), help=argparse.SUPPRESS)
    args = parser.parse_args(argv)
    if args.internal_attempt is not None:
        return internal_attempt(args)
    try:
        if not args.job:
            raise JobError("invalid_job", "--job fehlt.")
        job_file = Path(args.job)
        if not job_file.is_file() or job_file.stat().st_size > MAX_JOB_BYTES:
            raise JobError("invalid_job", "Die private Auftragsdatei fehlt oder ist zu groß.")
        job = validate_job(json.loads(job_file.read_text(encoding="utf-8-sig")))
        output = reserve_output(args.output)
        emit({"type": "progress", "stage": "starting", "kind": job.kind,
              "seed": job.seed, "modelId": job.model_id, "revision": job.revision})
        result = run_with_fallback(job, output, subprocess_attempt)
        emit({"type": "result", **result})
        return 0
    except (JobError, ValueError, OSError) as error:
        emit({"type": "error", "code": error.code if isinstance(error, JobError) else "invalid_job",
              "message": str(error)[:1200]})
        return 1
    except KeyboardInterrupt:
        emit({"type": "error", "code": "cancelled", "message": "Medienerzeugung abgebrochen."})
        return 130


if __name__ == "__main__":
    raise SystemExit(main())
