# Adis20 training sources

**Adis20-90B OSS is an untrained custom architecture, not an installed or trained
90B assistant.** This directory also contains a separate, genuinely executable
small-model LoRA training pipeline. A successful small run must be called
**Adis20-Pilot-0.5B**, not Adis20-90B.

Nothing here changes the Android/desktop/backend startup, downloads models at
import, exports app chats, contacts a training server, or starts training by itself.

## Architecture and physical limits

`configs/adis20_90b_vision.json` describes official Transformers classes:

- Llama decoder: 115 layers, hidden 8192, feed-forward 25280, 64 attention
  heads, 8 KV heads, 128 dimensions/head, untied vocabulary 49280.
- CLIP vision: 24 layers, hidden 1024, intermediate 4096, 16 heads,
  336×336 input, 14×14 patches, 576 image tokens.
- LLaVA projector: 1024→8192→8192 with bias and GELU.
- Tokenizer provenance: SmolVLM tokenizer, pinned revision below; image token
  49190 is inside the vocabulary. No pretrained decoder or vision weights are
  silently renamed as the 90B model. The target starts from random weights.

Exact count: **90,000,082,944** = 89,621,061,632 text + 303,507,456 vision +
75,513,856 projector. `architecture.py` calculates every embedding, bias and
normalization parameter. `meta` constructs the real Transformers model on the
meta device and checks the count without allocating the 90B tensor storage.

Memory lower bounds:

| Item | Bytes | Approx. GiB |
|---|---:|---:|
| BF16 weights alone | 180,000,165,888 | 167.64 |
| 4-bit weights alone, no quantization metadata | 45,000,041,472 | 41.91 |
| Full AdamW model/gradient/master/state estimate | 1,440,001,327,104 | 1341.11 |

The training guard adds 20% to the last estimate and requires measured GPU
capacity for the GPU recipe. Activations/communications can require considerably
more. This laptop's 16 GB RAM and 6 GB VRAM cannot hold or train this 90B target;
CPU fallback does not create additional RAM. No bypass flag invents hardware.

The model has an 8192-position architecture; this is a configuration, not proof
of trained long-context, coding, multilingual, vision, reasoning or tool ability.
Those require substantial licensed data, compute and held-out benchmarks. Image
understanding is not image/video generation.

## Install training dependencies in a separate environment

Use Python 3.11. Create a new venv. Install compatible torch/torchvision from
[PyTorch's official installer](https://pytorch.org/get-started/locally/), then:

```powershell
& $trainingPython -m pip install -r models/adis20/requirements-training.txt
```

Verified here: PyTorch 2.11.0+cu128. Torchvision is optional for this pinned slow
Pillow processor; if installed, use its matching official build. DeepSpeed is optional, only for an external
Linux multi-GPU host; it is not a Windows requirement. The basic plan and data
checks use only Python's standard library.

## Check architecture, dataset, and a real tiny optimizer

Run from the repository root:

```powershell
python models/adis20/train.py plan
python models/adis20/make_demo_data.py --output models/adis20/.local/demo
python models/adis20/train.py validate-data --train models/adis20/.local/demo/train.jsonl --eval models/adis20/.local/demo/eval.jsonl
& $trainingPython models/adis20/train.py meta
& $trainingPython models/adis20/train.py smoke --output models/adis20/.local/tiny-checkpoint --steps 2
& $trainingPython -m pytest models/adis20/tests -q
```

The tiny smoke uses the real LLaVA model, visual forward pass, nonzero visual
projector gradients, AdamW updates and a safetensors checkpoint reload. Its
random token/pixel fixture only tests plumbing. It is **not** a capable assistant
and must never be offered to users as trained 90B weights.

## Actual local pilot training

Base: [HuggingFaceTB/SmolVLM-500M-Instruct](https://huggingface.co/HuggingFaceTB/SmolVLM-500M-Instruct),
Apache-2.0, pinned commit `753c1752602b5e739af7a7fa6947a635051897a3`.
Architecture: Idefics3, pretrained SigLIP image tower and SmolLM2 text decoder.
This existing base is honestly recorded in every adapter/export manifest.

The local profile freezes the vision tower and trains only text attention q/v
LoRA rank 8, alpha 16, batch 1, max 256 tokens, one 512px image, no image splitting,
BF16 on supported CUDA hardware, FP32 on CPU. This is a conservative starting
profile, **not a promise that every example fits 6GB**. Long records are rejected
before training rather than cutting images or assistant targets. Prompt and
image tokens are masked from loss; only the final assistant response is trained.

```powershell
# The download flag is deliberately explicit. The pinned model is about 1GB.
& $trainingPython models/adis20/train.py train-pilot --train models/adis20/.local/demo/train.jsonl --eval models/adis20/.local/demo/eval.jsonl --output models/adis20/.local/pilot --steps 20 --allow-download
& $trainingPython models/adis20/train.py evaluate --adapter models/adis20/.local/pilot --eval models/adis20/.local/demo/eval.jsonl
& $trainingPython models/adis20/train.py export --adapter models/adis20/.local/pilot --output models/adis20/.local/pilot-merged
```

Without `--allow-download`, loading is local-only. A run writes `trained-adapter`
only after real completed optimizer steps, changed adapter weight hashes and a
finite held-out loss. It saves model/adapter/processor, dataset SHA256 hashes,
versions, code hash and lineage. Export checks those hashes, merges the actual
adapter into the genuine base on CPU and saves Idefics3 safetensors. It does not
fabricate a GGUF or claim automatic Ollama support. Keep Apache notices when
distributing derivatives. No private raw dataset is copied into an export.

The seven original CC0 colored-square/text/tool examples are useful for testing
the pipeline only. They do not demonstrate general quality or superiority.

### Actual verification, 2026-11-19

- **33/33 Python tests passed**, including actual tiny visual optimizer updates
  and checkpoint reload; all 90B tensors were meta-only and the exact parameter
  count matched the equations.
- The same Trainer path trained a random 3,181,792-parameter architecture for 2
  steps on CPU and saved a real checkpoint, held-out loss 10.81076. This is named
  `Adis20-Architecture-Smoke`, never 90B.
- **The pilot really trained 20 CUDA optimizer steps**, 819,200 LoRA parameters,
  frozen vision tower, 4 original CC0 training examples and 3 held-out examples.
  Training loss 2.20719; held-out Trainer loss 2.36965. Adapter before/after hashes
  differ and a safetensors adapter was saved. Peak allocated GPU memory was
  1,168,900,096 bytes, reserved 1,289,748,480 bytes on the RTX 4050.
- Separate generation evaluation described the blue fixture as blue. German
  wording was weak. The held-out tool response was a Markdown filename,
  **not valid tool JSON (0/1)**. This pilot is **not enabled as an app agent**.
- An actual merged Idefics3 export was saved as two safetensors shards and
  hashed. It has its original pretrained base plus newly trained LoRA changes;
  it is neither 90B nor a new fully pretrained foundation model.

Public reproducible metrics, provenance and hashes are in
[`artifacts/pilot-20261119-manifest.json`](artifacts/pilot-20261119-manifest.json).
Actual weights/checkpoints remain under ignored `.local/` and are excluded from
source publishing. The manifest uses relative local artifact pointers and does
not include raw chat records. `create_report.py` accepts only the known original
CC0 fixture corpus when generating this demonstration report.

## Dataset contract and consent

Each JSONL line must be an object with `id`, `split` (`train`/`eval`),
`provenance` and `messages`; optional `tools` declare tool functions. Run
`make_demo_data.py` to see complete valid records.

Required provenance: `source_kind` (`authored`, `licensed`, `private_chat`),
`source_id`, `license`, and explicit `training_allowed: true`. Private chats also
need explicit `user_opt_in: true` and `consent_id` on every record. No backend
chats are automatically discovered or exported. Metadata asserts ownership and
consent; users must ensure it is truthful and have the relevant rights.

Text is a string or typed text blocks. Images are user blocks with
`{"type":"image","path":"relative.png"}`; paths must resolve to real images
inside the selected dataset folder, including after symlink resolution. Remote
URLs, absolute paths and traversal are refused. Pilot permits one image/record.
The final message must be a nonempty assistant target, or an assistant tool call.
Tools are *training examples only*; no scripts or tools are executed by training.

`tool_calls` require `id`, declared `name`, and **object `arguments`**, never an
encoded JSON string or array. The checked schema subset supports `type`, nested
`properties`, `required`, boolean `additionalProperties`, `items`, `enum`,
`description`, `title`. Omitted `additionalProperties` is intentionally strict
false in this dataset contract. Unsupported keywords fail validation. Full
JSON-Schema features should be converted explicitly, not silently dropped.
Duplicate JSON keys, NaN/Infinity, duplicate record IDs, orphan tool results and
train/eval content/ID leakage are refused.

## Full target recipe, external GPU host only

First validate the same Trainer/processor path using the small *random*
architecture and tokenizer-compatible vocabulary:

```powershell
& $trainingPython models/adis20/train.py train-target --config models/adis20/configs/recipe_smoke.json --train models/adis20/.local/demo/train.jsonl --eval models/adis20/.local/demo/eval.jsonl --output models/adis20/.local/recipe-smoke --steps 2 --max-length 256 --cpu
```

This produces `Adis20-Architecture-Smoke`, not a 90B checkpoint. To train the
actual90B target, prepare a Linux cluster with sufficient measured aggregate
GPU memory, compatible official PyTorch/CUDA/DeepSpeed, a much larger authorized
dataset and an independent validation suite. Start with `torchrun`:

```text
torchrun --nproc_per_node=<GPUs> --nnodes=<hosts> --node_rank=<rank> --master_addr=<host> --master_port=29500 models/adis20/train.py train-target --config models/adis20/configs/adis20_90b_vision.json --deepspeed models/adis20/configs/deepspeed_zero3.json --train /dataset/train.jsonl --eval /dataset/eval.jsonl --output /checkpoints/adis20-90b --steps <planned-optimizer-steps> --max-length 2048 --accumulation 8 --allow-download
```

The code measures capacity collectively before constructing model weights.
TrainingArguments establishes the Transformers ZeRO3 initialization context,
then `AutoModelForImageTextToText.from_config` initializes the new weights already
partitioned. Full AdamW states use ZeRO3, real Trainer optimizer/checkpointing and
held-out loss. Zero3 checkpoints are resumable training states; for inference
export use the official DeepSpeed checkpoint-consolidation workflow on a host
with enough RAM. `stage3_gather_16bit_weights_on_model_save` is false to avoid an
unplanned full90B gather. This distributed recipe has not been proven on a90B
cluster here; there is no such training server attached.

## Primary references

- [Transformers LLaVA model API](https://huggingface.co/docs/transformers/v4.57.1/en/model_doc/llava)
- [Pinned LLaVA implementation](https://github.com/huggingface/transformers/blob/v4.57.6/src/transformers/models/llava/modeling_llava.py)
- [Pinned Idefics3 implementation](https://github.com/huggingface/transformers/blob/v4.57.6/src/transformers/models/idefics3/modeling_idefics3.py)
- [Pinned Idefics3 processor](https://github.com/huggingface/transformers/blob/v4.57.6/src/transformers/models/idefics3/processing_idefics3.py)
- [PEFT LoRA](https://huggingface.co/docs/peft/en/package_reference/lora)
- [Transformers DeepSpeed integration](https://huggingface.co/docs/transformers/v4.57.1/en/deepspeed)
- [DeepSpeed checkpoint export](https://deepspeed.readthedocs.io/en/latest/model-checkpointing.html)
