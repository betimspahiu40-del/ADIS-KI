"""Local Piper speech worker. Settings arrive over private stdio."""
from collections import OrderedDict
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import wave

import onnxruntime
from piper import PiperVoice, SynthesisConfig
from piper.config import PiperConfig

sys.stdin.reconfigure(encoding="utf-8")
sys.stdout.reconfigure(encoding="utf-8")
default_model = Path(sys.argv[1])
cache = Path(sys.argv[2]).resolve()
cache.mkdir(parents=True, exist_ok=True)
ffmpeg = Path(sys.argv[3]) if len(sys.argv) > 3 else None
models = {
    "male": default_model,
    "female": default_model.with_name("de_DE-kerstin-medium.onnx"),
    "emotional": default_model.with_name("de_DE-thorsten_emotional-medium.onnx"),
}
tones = {"friendly": "amused", "calm": "sleepy", "angry": "angry"}
voices = OrderedDict()
options = onnxruntime.SessionOptions()
options.intra_op_num_threads = 2
options.inter_op_num_threads = 1


def select_voice(preferences):
    preset = preferences.get("preset", "male")
    custom = preset == "custom"
    tone = preferences["tone"] if custom else preset
    base = preferences["base"] if custom else ("female" if preset == "female" else "male")
    model = models["emotional" if tone in tones else base]
    if not model.is_file():
        raise ValueError("Diese Piper-Stimme ist am Laptop noch nicht eingerichtet.")
    if model not in voices:
        config = PiperConfig.from_dict(json.loads(model.with_suffix(".onnx.json").read_text(encoding="utf-8")))
        session = onnxruntime.InferenceSession(str(model), sess_options=options, providers=["CPUExecutionProvider"])
        voices[model] = PiperVoice(config=config, session=session, download_dir=model.parent)
        if len(voices) > 2:
            voices.popitem(last=False)
    voices.move_to_end(model)
    voice = voices[model]
    speaker = voice.config.speaker_id_map[tones[tone]] if tone in tones else None
    return model, voice, speaker


def process(request):
    text = request["text"]
    if not isinstance(text, str) or not 1 <= len(text) <= 2000:
        raise ValueError("Ungültige Textlänge")
    prefs = request.get("preferences", {})
    model, voice, speaker = select_voice(prefs)
    custom = prefs.get("preset") == "custom"
    pitch = float(prefs["pitch"]) if custom else 0
    speed = float(prefs["speed"]) if custom else (0.91 if prefs.get("preset") == "calm" else 0.96)
    volume = float(prefs["volume"]) if custom else 1.0
    emphasis = float(prefs["emphasis"]) if custom else 1.0
    if not (-4 <= pitch <= 4 and .8 <= speed <= 1.2 and .65 <= volume <= 1.25 and .7 <= emphasis <= 1.3):
        raise ValueError("Stimmeinstellungen außerhalb des Bereichs.")
    if pitch and not (ffmpeg and ffmpeg.is_file()):
        raise ValueError("Tonhöhe benötigt FFmpeg auf dem Laptop.")
    key = json.dumps(["v2", model.name, model.stat().st_mtime_ns, speaker, pitch, speed, volume, emphasis, bool(ffmpeg), text])
    name = hashlib.sha256(key.encode()).hexdigest()
    path = cache / (name + ".wav")
    if not path.is_file():
        raw = cache / (name + ".raw.part")
        cooked = cache / (name + ".out.part")
        try:
            config = SynthesisConfig(speaker_id=speaker, length_scale=1 / speed, noise_scale=.57,
                                     noise_w_scale=.68 * emphasis, volume=1.0 if ffmpeg else min(volume, 1.0))
            with wave.open(str(raw), "wb") as output:
                voice.synthesize_wav(text, output, syn_config=config)
            if ffmpeg and ffmpeg.is_file():
                filters = ["highpass=f=70"]
                if pitch:
                    filters.append(f"rubberband=pitch={2**(pitch/12):.6f}:formant=preserved")
                filters += [f"volume={volume:.3f}", "alimiter=limit=0.93:level=false:latency=true"]
                subprocess.run([str(ffmpeg), "-nostdin", "-v", "error", "-y", "-i", str(raw),
                                "-af", ",".join(filters), "-c:a", "pcm_s16le", "-f", "wav", str(cooked)],
                               capture_output=True, check=True, timeout=20,
                               creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
                os.replace(cooked, path)
            else:
                os.replace(raw, path)
        finally:
            raw.unlink(missing_ok=True)
            cooked.unlink(missing_ok=True)
    os.utime(path, None)
    files = sorted(cache.glob("*.wav"), key=lambda p: p.stat().st_mtime_ns, reverse=True)
    for old in files[24:]:
        if not old.is_symlink():
            old.unlink(missing_ok=True)
    return str(path)


for line in sys.stdin:
    try:
        print(json.dumps({"ok": True, "file": process(json.loads(line))}), flush=True)
    except Exception as error:
        print(json.dumps({"ok": False, "error": str(error)}), flush=True)
