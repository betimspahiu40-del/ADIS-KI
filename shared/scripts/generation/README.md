# Offline media worker

The existing backend launches this worker with the isolated media Python. It does
not install dependencies, download weights, contact a paid service, or execute
prompt text as code. Model setup is a separate explicit operation.

Explicit setup uses `download_models.py` in a separate environment containing
`huggingface-hub>=0.34,<1`. It downloads only fixed required files, resumes Hugging
Face partial downloads, checks sizes and official LFS SHA-256 or Git blob hashes,
and atomically writes `%LOCALAPPDATA%/AdisKiModels/manifest.json`. Each
`models.image|video|audio.ready` is true only after every required file passes
verification. The manifest includes per-file SHA-256, exact revision, license,
source and `ownWeights:false`. A live process lock prevents duplicate downloads.
The default rotating log is `desktop/.local/media-model-download-20261118.log`
(at most two 1 MiB files). No paid service or model login is requested.

```powershell
$downloadPython = Join-Path $env:LOCALAPPDATA 'AdisKiModels/runtime-download/Scripts/python.exe'
& $downloadPython scripts/generation/download_models.py --kinds image video audio
```

```powershell
$mediaPython = Join-Path $env:LOCALAPPDATA 'AdisKiModels/runtime-media/Scripts/python.exe'
& $mediaPython scripts/generation/worker.py --job C:/private/job.json --output C:/private/owned-empty-job-directory
```

The JSON file is private input and is not modified. The output directory must be
new or empty, absolute, and free of symlinks/junctions. Only actual generated media
is written there. The caller must serialize GPU/model jobs, unload competing
Ollama models, authenticate downloads, keep prompts out of public directories,
and terminate the complete process tree when cancelling a job.

## Request

```json
{
  "kind": "image",
  "prompt": "A mountain lake, natural morning light, photographic detail",
  "seed": 42,
  "device": "auto",
  "steps": 20,
  "width": 512,
  "height": 512,
  "cacheDir": "C:/Users/your-name/AppData/Local/AdisKiModels/cache"
}
```

`kind` is `image`, `video`, or `audio`. `device` is `auto` or `cpu`. Defaults:
image 512×512; video 576×320, 8 frames, 8 fps; audio 5 seconds at 16 kHz. Audio
accepts `durationSeconds` from 0.5 to 10. Video accepts 4–16 frames; image dimensions
are at most 512×512 and video dimensions at most 576×320. Dimensions must be
multiples of 8. These are resource bounds, not promises of GPU fit or unlimited
generation. The trained video resolution is 576×320; other sizes are previews
whose visual quality can be worse.

`modelId` and `revision` are optional but must match the worker's fixed per-kind
allowlist. No arbitrary model, moving branch, custom Python module, or remote
code is accepted. Missing cache data is an error; inference is always offline.

## Foundations and exact revisions

| Kind | Foundation | Immutable revision | License |
| --- | --- | --- | --- |
| image | [Stable Diffusion 1.5](https://huggingface.co/stable-diffusion-v1-5/stable-diffusion-v1-5) | `451f4fe16113bff5a5d2269ed5ad43b0592e9a14` | CreativeML OpenRAIL-M |
| video | [Zeroscope v2 576w](https://huggingface.co/cerspense/zeroscope_v2_576w) | `6963642a64dbefa93663d1ecebb4ceda2d9ecb28` | CC-BY-NC 4.0 |
| audio | [AudioLDM small v2](https://huggingface.co/cvssp/audioldm-s-full-v2) | `feeb3d14203495a4b6ac0893cbdedb2159b4819c` | CC-BY-NC-SA 4.0 |

SD1.5 uses the fp16 Safetensors component files, including its safety checker
(approximately 2.74 GB). Zeroscope's required Diffusers `.bin` components total
approximately 3.67 GB; exclude the unused `zs2_576w` copy. AudioLDM's components
total approximately 1.68 GB and use Safetensors. Zeroscope `.bin` dictionaries are
loaded with PyTorch's restricted `weights_only=True` loader. Unsafe Pickle fallback is
disabled. Use a maintained PyTorch version, at least 2.6, with the matching
official CUDA wheel.

This worker targets Diffusers 0.35.1 with its versioned TextToVideoSDPipeline and
AudioLDMPipeline APIs. Runtime compatibility and real generation must be tested
in the isolated environment before deployment. The validation tests require no
ML dependencies:

```powershell
python -m unittest discover -s scripts/generation -p test_worker.py -v
```

## JSON-lines protocol

Stdout contains JSON objects, one per line. Library diagnostics go to stderr.

* `{"type":"progress","stage":"starting",...}` announces the model and seed.
* Progress stages include `loading`, `inference`, and `fallback`.
* `{"type":"result","file":"C:/.../generated-image.png",...}` is emitted
  only after a real nonempty result is written. Additional fields include
  `actualDevice`, `fallback`, `seed`, `modelId`, `revision`, `license`, `source`,
  `ownWeights:false`, dimensions and media properties.
* `{"type":"error","code":"insufficient_cpu_ram","message":"..."}` is
  terminal and returns a nonzero process exit code. Never display it as success.

Each attempt has a separate subprocess. Only a real CUDA out-of-memory exception
permits one CPU retry, using exactly the same prompt, seed, dimensions, steps and
frames. The failed GPU subprocess exits before CPU loading begins. CPU inference
uses float32. Conservative free-physical-RAM preflights currently require image
7 GiB, video 10 GiB, or audio 4 GiB. GPU CPU-offload also checks host RAM. These
are lower bounds rather than guaranteed fits; unavailable RAM remains a real
resource error. Jobs are never silently reduced, converted to slideshows, or
repeated indefinitely.

CPU/GPU retries retain the seed and request, but floating-point differences mean
their resulting pixels or samples need not be identical. Actual smoke results
and current hardware measurements are recorded in `smoke-results-20261119.json`.

Video is generated by an actual temporal diffusion model, not animation of a
still image. It is silent. An orchestrator can request AudioLDM sound separately
and mux it with FFmpeg; exact spoken narration can use the existing Piper
service. Such a result is composed video plus separately generated audio, not a
jointly trained audiovisual model. Foundation identities and licenses must remain
visible. These weights are not a newly trained ADIS model or a 90B model.
