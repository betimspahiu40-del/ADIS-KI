"""Real training CLI. No model download, weight allocation or training at import."""
from __future__ import annotations

import argparse
from collections import Counter
import hashlib
import json
import math
import os
from pathlib import Path
import platform
import sys
import time

from architecture import (GIB, HERE, PILOT, TARGET, TINY, ResourceError,
                          as_transformers_config, gpu_memory, guard_full_training,
                          load_config, memory_plan, parameter_count, physical_ram,
                          verify_meta)
from dataset import DatasetError, load_jsonl, load_splits, strict_json, check_arguments

PILOT_REVISION = "753c1752602b5e739af7a7fa6947a635051897a3"


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with Path(path).open("rb") as f:
        while block := f.read(1024**2):
            h.update(block)
    return h.hexdigest()


def write_json(path: Path, value: dict) -> None:
    path.write_text(json.dumps(value, indent=2, ensure_ascii=False, allow_nan=False)+"\n", encoding="utf-8")


def new_output(path: str) -> Path:
    out = Path(path).resolve()
    if out.exists() and any(out.iterdir()):
        raise ValueError(f"Output is not empty: {out}. Select a new directory.")
    out.mkdir(parents=True, exist_ok=True)
    return out


def versions() -> dict:
    from importlib.metadata import version
    return {x: version(x) for x in ("torch", "transformers", "peft", "accelerate", "safetensors")}


def tensor_fingerprint(model, *, trainable_only=True) -> str:
    """For the small smoke/pilot only; never copies a 90B state to this host."""
    h = hashlib.sha256()
    for name, p in model.named_parameters():
        if not trainable_only or p.requires_grad:
            h.update(name.encode())
            h.update(p.detach().float().cpu().contiguous().numpy().tobytes())
    return h.hexdigest()


def smoke(args) -> dict:
    import torch
    from transformers import AutoModelForImageTextToText
    cfg = load_config(TINY)
    guard_full_training(cfg, 0, cpu=True, ram_bytes=physical_ram())
    torch.manual_seed(20)
    model = AutoModelForImageTextToText.from_config(as_transformers_config(cfg), attn_implementation="eager")
    assert sum(p.numel() for p in model.parameters()) == parameter_count(cfg)["total"]
    optimizer = torch.optim.AdamW(model.parameters(), lr=0.002)
    # Deterministic artificial token/pixel fixture validates the REAL visual
    # forward/backward and checkpoint plumbing. It is not a useful trained model.
    ids = torch.tensor([[1, 5, 31, 31, 31, 31, 6, 7, 8, 2]])
    labels = ids.clone()
    labels[:, :7] = -100
    pixels = torch.rand(1, 3, 16, 16)
    before = tensor_fingerprint(model)
    losses = []
    visual_gradient = None
    model.train()
    for _ in range(args.steps):
        optimizer.zero_grad(set_to_none=True)
        loss = model(input_ids=ids, attention_mask=torch.ones_like(ids), pixel_values=pixels,
                     labels=labels, use_cache=False).loss
        if not torch.isfinite(loss):
            raise RuntimeError("Non-finite smoke loss")
        loss.backward()
        visual_gradient = float(model.model.multi_modal_projector.linear_1.weight.grad.norm())
        if not math.isfinite(visual_gradient) or visual_gradient <= 0:
            raise RuntimeError("Image projector received no finite nonzero gradient")
        optimizer.step()
        losses.append(float(loss.detach()))
    after = tensor_fingerprint(model)
    if before == after:
        raise RuntimeError("Optimizer did not modify any real weights")
    out = new_output(args.output)
    model.save_pretrained(out, safe_serialization=True)
    torch.save(optimizer.state_dict(), out / "optimizer.pt")
    reloaded = AutoModelForImageTextToText.from_pretrained(out, local_files_only=True, use_safetensors=True)
    if tensor_fingerprint(reloaded) != after:
        raise RuntimeError("Saved checkpoint does not reproduce updated weights")
    report = {"status": "pipeline-smoke-only", "usable_assistant": False,
              "architecture": "LLaVA tiny, random initialization", "parameters": parameter_count(cfg),
              "optimizer_steps": args.steps, "losses": losses, "visual_gradient_norm": visual_gradient,
              "before_sha256": before, "after_sha256": after,
              "checkpoint_reloaded_equal": True,
              "model_sha256": sha256(out / "model.safetensors"), "versions": versions()}
    write_json(out / "training_manifest.json", report)
    return report


def rendered_messages(record: dict) -> list[dict]:
    """Tool actions are supervised JSON text; training NEVER executes a tool."""
    result = []
    if record.get("tools"):
        definitions = json.dumps(record["tools"], ensure_ascii=False, separators=(",", ":"))
        result.append({"role": "system", "content": [{"type": "text", "text":
            'Available tools: '+definitions+'\nFor a tool action reply with JSON: {"tool_calls":[{"id":"...","name":"...","arguments":{...}}]}.'}]})
    for m in record["messages"]:
        blocks = ([{"type": "text", "text": m.get("content", "")}]
                  if isinstance(m.get("content", ""), str) else
                  [{"type": "image"} if b["type"] == "image" else dict(b) for b in m["content"]])
        if m.get("tool_calls"):
            blocks.append({"type": "text", "text": json.dumps({"tool_calls": m["tool_calls"]}, ensure_ascii=False, separators=(",", ":"))})
        if m["role"] == "tool":
            blocks.insert(0, {"type": "text", "text": "Tool result "+m["tool_call_id"]+": "})
        if m["role"] == "system" and result and result[-1]["role"] == "system":
            result[-1]["content"].extend(blocks)
        else:
            result.append({"role": m["role"], "content": blocks})
    return result


def load_images(record: dict, root: Path) -> list:
    from PIL import Image
    from dataset import image_path
    result = []
    for m in record["messages"]:
        if isinstance(m.get("content"), list):
            for b in m["content"]:
                if b["type"] == "image":
                    path = image_path(root, b["path"])
                    with Image.open(path) as image:
                        if image.width * image.height > 16_000_000:
                            raise DatasetError("Training image exceeds 16 million pixels")
                        result.append(image.convert("RGB"))
    return result


def encode_record(processor, record: dict, root: Path, max_length: int, *, prompt_only=False):
    import torch
    messages = rendered_messages(record)
    images = load_images(record, root)
    kwargs = {"images": [images]} if images else {}
    prompt = processor.apply_chat_template(messages[:-1], tokenize=False, add_generation_prompt=True)
    prefix = processor(text=prompt, return_tensors="pt", **kwargs)
    if prompt_only:
        if prefix["input_ids"].shape[1] >= max_length:
            raise DatasetError(f"{record['id']}: prompt already fills max_length; shorten record explicitly")
        return prefix
    full = processor.apply_chat_template(messages, tokenize=False, add_generation_prompt=False)
    batch = processor(text=full, return_tensors="pt", **kwargs)
    ids, prompt_ids = batch["input_ids"], prefix["input_ids"]
    n = prompt_ids.shape[1]
    if ids.shape[1] > max_length:
        raise DatasetError(f"{record['id']}: {ids.shape[1]} tokens exceed max_length={max_length}; no silent truncation of images/targets")
    if n >= ids.shape[1] or not torch.equal(ids[:, :n], prompt_ids):
        raise DatasetError(f"{record['id']}: processor prompt is not a token-exact prefix; refusing incorrect label masks")
    labels = ids.clone()
    labels[:, :n] = -100
    # Model-specific image and padding tokens must never become prediction targets.
    for token in (processor.tokenizer.pad_token_id, getattr(processor, "image_token_id", None)):
        if token is not None:
            labels[ids == token] = -100
    if not (labels != -100).any():
        raise DatasetError(f"{record['id']}: no supervised assistant tokens")
    batch["labels"] = labels
    return batch


class Records:
    def __init__(self, records, root, processor, max_length):
        self.records, self.root, self.processor, self.max_length = records, root, processor, max_length

    def __len__(self):
        return len(self.records)

    def __getitem__(self, index):
        return encode_record(self.processor, self.records[index], self.root, self.max_length)


def batch_one(features):
    if len(features) != 1:
        raise ValueError("The memory-bounded profile requires batch_size=1")
    return features[0]


def load_processor(*, target_config=None, allow_download=False, tokenizer_path=None):
    from transformers import AutoProcessor, AutoTokenizer, CLIPImageProcessor, LlavaProcessor
    kw = dict(revision=PILOT_REVISION, local_files_only=not allow_download, trust_remote_code=False)
    if target_config is None:
        processor = AutoProcessor.from_pretrained(PILOT, **kw)
        processor.image_processor.size = {"longest_edge": 512}
        processor.image_processor.max_image_size = {"longest_edge": 512}
        processor.image_processor.do_image_splitting = False
        return processor
    if tokenizer_path is not None:
        tokenizer = AutoTokenizer.from_pretrained(str(Path(tokenizer_path).resolve()), local_files_only=True, trust_remote_code=False)
    else:
        if target_config.get("adis_profile_name") == "Adis20-8B OSS":
            raise ValueError("Adis20-8B requires --tokenizer with its own locally trained tokenizer; no base tokenizer is substituted")
        tokenizer = AutoTokenizer.from_pretrained(PILOT, **kw)
    if tokenizer.convert_tokens_to_ids("<image>") != target_config["image_token_index"]:
        raise RuntimeError("Target tokenizer image id does not match architecture")
    if len(tokenizer) > target_config["text_config"]["vocab_size"]:
        raise RuntimeError("Target vocabulary cannot contain the selected tokenizer")
    v = target_config["vision_config"]
    image_processor = CLIPImageProcessor(size={"shortest_edge": v["image_size"]},
                                        crop_size={"height": v["image_size"], "width": v["image_size"]})
    return LlavaProcessor(image_processor=image_processor, tokenizer=tokenizer,
                          patch_size=v["patch_size"], num_additional_image_tokens=1,
                          vision_feature_select_strategy="default", image_token="<image>",
                          chat_template=tokenizer.chat_template)


def load_pilot(*, allow_download=False, device="cpu"):
    import torch
    from transformers import AutoModelForImageTextToText
    dtype = torch.bfloat16 if device == "cuda" and torch.cuda.is_bf16_supported() else torch.float32
    model = AutoModelForImageTextToText.from_pretrained(
        PILOT, revision=PILOT_REVISION, local_files_only=not allow_download,
        trust_remote_code=False, use_safetensors=True, torch_dtype=dtype, attn_implementation="sdpa")
    return model.to(device)


def add_pilot_lora(model):
    from peft import LoraConfig, TaskType, get_peft_model
    model.requires_grad_(False)
    lora = LoraConfig(r=8, lora_alpha=16, lora_dropout=0.05, bias="none",
                      target_modules=r".*\.text_model\.layers\.\d+\.self_attn\.(q_proj|v_proj)",
                      task_type=TaskType.CAUSAL_LM)
    model = get_peft_model(model, lora)
    trainable = [(name, p) for name, p in model.named_parameters() if p.requires_grad]
    if not trainable or any(".text_model." not in name or "lora_" not in name for name, _ in trainable):
        raise RuntimeError("LoRA escaped the text-only q/v profile")
    if any(p.requires_grad for n, p in model.named_parameters() if "vision_model" in n):
        raise RuntimeError("Vision tower must remain frozen")
    return model


def align_tokens(model, processor):
    """Adapter files do not carry the base generation config; retain EOS at reload."""
    for name in ("bos_token_id", "eos_token_id", "pad_token_id"):
        value = getattr(processor.tokenizer, name)
        if value is not None:
            setattr(model.config, name, value)
            if hasattr(model.config, "text_config"):
                setattr(model.config.text_config, name, value)
            if getattr(model, "generation_config", None) is not None:
                setattr(model.generation_config, name, value)


def dataset_manifest(train_path, eval_path, records):
    return {"train_sha256": sha256(train_path), "eval_sha256": sha256(eval_path),
            "train_records": sum(r["split"] == "train" for r in records),
            "eval_records": sum(r["split"] == "eval" for r in records),
            "source_kinds": dict(Counter(r["provenance"]["source_kind"] for r in records)),
            "all_records_explicitly_opted_in": True,
            "raw_dataset_exported": False}


def train(args, *, target=False) -> dict:
    # Data ownership is checked before importing torch or downloading anything.
    a, b = load_splits(Path(args.train), Path(args.eval))
    cfg = load_config(Path(args.config)) if target else None
    if target and cfg.get("adis_profile_name") == "Adis20-8B OSS":
        # The direct torchrun entry point must enforce the same own-tokenizer
        # provenance as the preparation wrapper; a local path alone proves none.
        own = getattr(args, "tokenizer", None)
        if not own:
            raise ValueError("Adis20-8B requires its own locally trained tokenizer")
        proof = strict_json((Path(own) / "tokenizer-training.json").read_text(encoding="utf-8"))
        if (proof.get("status") != "own-tokenizer-trained" or proof.get("pretrained_tokenizer_used") is not False
                or proof.get("tokenizer_sha256") != sha256(Path(own) / "tokenizer.json")
                or proof.get("train_sha256") != sha256(Path(args.train))):
            raise ValueError("Own tokenizer provenance does not match the training data")
    if target:
        # Fail before even importing torch on this Windows laptop. The supported
        # 90B recipe shards GPU state and does not silently spill it into RAM.
        if platform.system() == "Windows" and parameter_count(cfg)["total"] > 1_000_000_000:
            guard_full_training(cfg, sum(gpu_memory()))
        if not args.deepspeed and parameter_count(cfg)["total"] > 1_000_000_000:
            guard_full_training(cfg, sum(gpu_memory()))
    import torch
    from transformers import AutoModelForImageTextToText, Trainer, TrainingArguments, set_seed
    set_seed(args.seed)
    device = "cuda" if torch.cuda.is_available() and not args.cpu else "cpu"
    if device == "cuda":
        torch.cuda.reset_peak_memory_stats()
    if target and args.deepspeed and device != "cuda":
        raise ResourceError("DeepSpeed ZeRO3 profile requires CUDA on an external Linux GPU host")
    if target:
        capacity = sum(gpu_memory())
        # torchrun across nodes: each process contributes ONLY its own rank's GPU.
        # The collective is initialized before model construction, never before
        # the local Windows refusal above. No declared/fake capacity is accepted.
        if int(os.environ.get("WORLD_SIZE", "1")) > 1:
            import torch.distributed as dist
            if not dist.is_initialized():
                dist.init_process_group("nccl")
            rank = int(os.environ.get("LOCAL_RANK", "0"))
            torch.cuda.set_device(rank)
            cap = torch.tensor(torch.cuda.get_device_properties(rank).total_memory, device=f"cuda:{rank}", dtype=torch.int64)
            dist.all_reduce(cap)
            capacity = int(cap.item())
        guard_full_training(cfg, capacity, cpu=device == "cpu", ram_bytes=physical_ram())
    out = new_output(args.output) if int(os.environ.get("RANK", "0")) == 0 else Path(args.output).resolve()
    # TrainingArguments establishes the official Transformers/DeepSpeed ZeRO3
    # init context BEFORE AutoModel.from_config, so weights are partitioned at init.
    training_args = TrainingArguments(
        output_dir=str(out), per_device_train_batch_size=1, per_device_eval_batch_size=1,
        gradient_accumulation_steps=args.accumulation, max_steps=args.steps,
        learning_rate=args.learning_rate, warmup_ratio=0.03,
        logging_steps=1, save_steps=args.steps, save_strategy="steps",
        eval_strategy="no", report_to=[], remove_unused_columns=False,
        gradient_checkpointing=True, gradient_checkpointing_kwargs={"use_reentrant": False},
        bf16=device == "cuda" and torch.cuda.is_bf16_supported(), fp16=False,
        use_cpu=device == "cpu", dataloader_num_workers=0,
        optim="adamw_torch", seed=args.seed, dataloader_pin_memory=device == "cuda",
        deepspeed=args.deepspeed if target else None)
    processor = load_processor(target_config=cfg, allow_download=args.allow_download,
                               tokenizer_path=getattr(args, "tokenizer", None))
    if target:
        model = AutoModelForImageTextToText.from_config(as_transformers_config(cfg),
                   torch_dtype=torch.bfloat16 if device == "cuda" else torch.float32, attn_implementation="sdpa")
    else:
        model = add_pilot_lora(load_pilot(allow_download=args.allow_download, device=device))
    align_tokens(model, processor)
    model.config.use_cache = False
    before = tensor_fingerprint(model) if not target else None
    train_set = Records(a, Path(args.train).resolve().parent, processor, args.max_length)
    eval_set = Records(b, Path(args.eval).resolve().parent, processor, args.max_length)
    # Preflight ALL records before first optimizer step; never silently truncate.
    for rows in (train_set, eval_set):
        for i in range(len(rows)):
            rows[i]
    trainer = Trainer(model=model, args=training_args, train_dataset=train_set,
                      eval_dataset=eval_set, data_collator=batch_one, processing_class=processor)
    start = time.time()
    result = trainer.train()
    metrics = trainer.evaluate()
    if not math.isfinite(float(metrics["eval_loss"])) or trainer.state.global_step < 1:
        raise RuntimeError("No completed optimizer step or invalid held-out loss")
    after = tensor_fingerprint(model) if not target else None
    if not target and before == after:
        raise RuntimeError("Pilot adapter did not change: no training claim will be written")
    trainer.save_model(str(out))
    if trainer.is_world_process_zero():
        processor.save_pretrained(out)
        name = (cfg.get("adis_profile_name") or ("Adis20-90B OSS" if parameter_count(cfg)["total"] == 90000082944 else "Adis20-Architecture-Smoke")) if target else "Adis20-Pilot-0.5B"
        local_tokenizer = getattr(args, "tokenizer", None) if target else None
        manifest = {"name": name,
            "status": "training-checkpoint" if target else "trained-adapter",
            "lineage": ("random initialized LLaVA; own local tokenizer" if local_tokenizer else "random initialized LLaVA; borrowed tokenizer only") if target else "LoRA derivative of "+PILOT,
            "base_model": None if target else PILOT, "base_revision": None if target else PILOT_REVISION,
            "own_adapter": not target, "pilot_only": not target,
            "new_full_weights_trained": target, "base_weights_pretrained": not target,
            "tokenizer_source": "own-local-tokenizer" if local_tokenizer else PILOT,
            "tokenizer_revision": None if local_tokenizer else PILOT_REVISION,
            "tokenizer_sha256": sha256(Path(local_tokenizer) / "tokenizer.json") if local_tokenizer else None,
            "optimizer_steps": trainer.state.global_step, "seed": args.seed,
            "elapsed_seconds": time.time()-start, "train_metrics": result.metrics, "eval_metrics": metrics,
            "trainable_parameters": sum(p.numel() for p in model.parameters() if p.requires_grad) if not target else None,
            "before_sha256": before, "after_sha256": after,
            "versions": versions(), "dataset": dataset_manifest(Path(args.train), Path(args.eval), a+b),
            "code_sha256": sha256(Path(__file__)),
            "quality_claim": "Pipeline/learning evidence only; no superiority, production or multilingual capability claim",
            "vision_frozen": not target, "max_length": args.max_length}
        manifest["compute"] = {"device": device,
            "gpu_name": torch.cuda.get_device_name() if device == "cuda" else None,
            "peak_gpu_allocated_bytes": torch.cuda.max_memory_allocated() if device == "cuda" else 0,
            "peak_gpu_reserved_bytes": torch.cuda.max_memory_reserved() if device == "cuda" else 0}
        if not target:
            manifest["adapter_sha256"] = sha256(out / "adapter_model.safetensors")
        else:
            manifest["architecture"] = cfg
            manifest["parameters"] = parameter_count(cfg)
            manifest["export_note"] = ("ZeRO3 checkpoints require official DeepSpeed consolidation before single-file inference export"
                                       if args.deepspeed else "Native Transformers safetensors, small recipe smoke only")
        write_json(out / "training_manifest.json", manifest)
        return manifest
    return {"status": "worker-complete"}


def verified_adapter(path: Path) -> dict:
    manifest = strict_json((path / "training_manifest.json").read_text(encoding="utf-8"))
    if (manifest.get("status") != "trained-adapter" or manifest.get("base_model") != PILOT
            or manifest.get("base_revision") != PILOT_REVISION or manifest.get("optimizer_steps", 0) < 1
            or manifest.get("before_sha256") == manifest.get("after_sha256")
            or manifest.get("adapter_sha256") != sha256(path / "adapter_model.safetensors")):
        raise ValueError("Checkpoint lacks verified pilot training provenance or adapter hash changed")
    return manifest


def export(args) -> dict:
    from peft import PeftModel
    from transformers import AutoProcessor
    adapter = Path(args.adapter).resolve()
    provenance = verified_adapter(adapter)
    # CPU merge is small only for the pilot. Target90B is never loaded here.
    if physical_ram() < 8 * GIB:
        raise ResourceError("Pilot merge needs at least 8 GiB host physical RAM")
    out = new_output(args.output)
    base = load_pilot(allow_download=args.allow_download, device="cpu")
    model = PeftModel.from_pretrained(base, adapter, local_files_only=True).merge_and_unload(safe_merge=True)
    processor = AutoProcessor.from_pretrained(adapter, local_files_only=True, trust_remote_code=False)
    align_tokens(model, processor)
    model.save_pretrained(out, safe_serialization=True, max_shard_size="2GB")
    processor.save_pretrained(out)
    report = {"name": "Adis20-Pilot-0.5B", "status": "merged-trained-pilot",
              "parent_manifest_sha256": sha256(adapter / "training_manifest.json"),
              "lineage": provenance["lineage"], "base_model": PILOT, "base_revision": PILOT_REVISION,
              "own_adapter": True, "pilot_only": True,
              "new_full_weights_trained": False, "base_weights_pretrained": True,
              "optimizer_steps": provenance["optimizer_steps"],
              "weights": {p.name: sha256(p) for p in out.glob("*.safetensors")},
              "note": "Transformers Idefics3 export, NOT a trained 90B or automatically Ollama-compatible GGUF"}
    write_json(out / "training_manifest.json", report)
    return report


def evaluate(args) -> dict:
    import torch
    from peft import PeftModel
    from transformers import AutoProcessor
    adapter = Path(args.adapter).resolve()
    provenance = verified_adapter(adapter)
    records = load_jsonl(Path(args.eval), expected_split="eval")
    if sha256(Path(args.eval)) != provenance["dataset"]["eval_sha256"]:
        raise ValueError("Evaluation file differs from the held-out dataset in the training manifest")
    device = "cuda" if torch.cuda.is_available() and not args.cpu else "cpu"
    base = load_pilot(allow_download=args.allow_download, device=device)
    model = PeftModel.from_pretrained(base, adapter, local_files_only=True).eval()
    processor = AutoProcessor.from_pretrained(adapter, local_files_only=True, trust_remote_code=False)
    align_tokens(model, processor)
    losses, generated = [], []
    with torch.no_grad():
        for record in records:
            batch = encode_record(processor, record, Path(args.eval).resolve().parent, provenance["max_length"])
            batch = {k: v.to(device) for k, v in batch.items()}
            losses.append(float(model(**batch).loss))
            prompt = encode_record(processor, record, Path(args.eval).resolve().parent, provenance["max_length"], prompt_only=True)
            prompt = {k: v.to(device) for k, v in prompt.items()}
            response = model.generate(**prompt, max_new_tokens=args.max_new_tokens, do_sample=False)
            text = processor.batch_decode(response[:, prompt["input_ids"].shape[1]:], skip_special_tokens=True)[0]
            entry = {"id": record["id"], "prediction": text}
            if record["messages"][-1].get("tool_calls"):
                try:
                    value = strict_json(text)
                    tools = {t["name"]: t for t in record["tools"]}
                    calls = value["tool_calls"]
                    if not isinstance(calls, list) or not calls:
                        raise ValueError("Expected nonempty tool_calls")
                    for call in calls:
                        check_arguments(call["arguments"], tools[call["name"]]["parameters"])
                    entry["tool_schema_valid"] = True
                except (ValueError, KeyError, TypeError):
                    entry["tool_schema_valid"] = False
            generated.append(entry)
    mean = sum(losses)/len(losses)
    report = {"status": "evaluated-pilot", "records": len(records), "mean_record_loss": mean,
              "perplexity": math.exp(mean) if mean < 700 else None,
              "predictions": generated, "note": "Small held-out examples are not a general capability benchmark"}
    write_json(adapter / "evaluation.json", report)
    return report


def parser():
    p = argparse.ArgumentParser(description=__doc__)
    commands = p.add_subparsers(dest="command", required=True)
    plan = commands.add_parser("plan", help="allocation-free architecture/resource report")
    plan.add_argument("--config", default=str(TARGET))
    meta = commands.add_parser("meta", help="compare exact analytical count with meta tensors")
    meta.add_argument("--config", default=str(TARGET))
    data = commands.add_parser("validate-data")
    data.add_argument("--train", required=True)
    data.add_argument("--eval", required=True)
    sm = commands.add_parser("smoke", help="real tiny visual optimizer + checkpoint round trip; no model downloads")
    sm.add_argument("--output", required=True)
    sm.add_argument("--steps", type=int, default=2)
    for name in ("train-pilot", "train-target"):
        tr = commands.add_parser(name)
        tr.add_argument("--train", required=True)
        tr.add_argument("--eval", required=True)
        tr.add_argument("--output", required=True)
        tr.add_argument("--steps", type=int, default=20)
        tr.add_argument("--max-length", type=int, default=256 if name == "train-pilot" else 2048)
        tr.add_argument("--accumulation", type=int, default=1)
        tr.add_argument("--learning-rate", type=float, default=0.0001)
        tr.add_argument("--seed", type=int, default=20)
        tr.add_argument("--allow-download", action="store_true", help="explicitly permit official pinned base/tokenizer downloads")
        tr.add_argument("--cpu", action="store_true")
        if name == "train-target":
            tr.add_argument("--config", default=str(TARGET))
            tr.add_argument("--deepspeed", default=None)
            tr.add_argument("--tokenizer", default=None, help="local tokenizer trained on explicitly permitted data; no download")
    for name in ("export", "evaluate"):
        ep = commands.add_parser(name)
        ep.add_argument("--adapter", required=True)
        ep.add_argument("--allow-download", action="store_true")
        if name == "export":
            ep.add_argument("--output", required=True)
        else:
            ep.add_argument("--eval", required=True)
            ep.add_argument("--cpu", action="store_true")
            ep.add_argument("--max-new-tokens", type=int, default=96)
    return p


def main(argv=None) -> int:
    args = parser().parse_args(argv)
    try:
        for name in ("steps", "max_length", "accumulation", "max_new_tokens"):
            if hasattr(args, name) and getattr(args, name) < 1:
                raise ValueError(f"{name} must be positive")
        if args.command == "plan":
            c = load_config(Path(args.config))
            result = {"status": "untrained-architecture", "parameters": parameter_count(c),
                      "memory": memory_plan(c), "host_ram_bytes": physical_ram(), "gpu_memory_bytes": gpu_memory()}
        elif args.command == "meta":
            result = verify_meta(load_config(Path(args.config)))
        elif args.command == "validate-data":
            a, b = load_splits(Path(args.train), Path(args.eval))
            result = {"status": "valid", "train_records": len(a), "eval_records": len(b)}
        elif args.command == "smoke":
            result = smoke(args)
        elif args.command.startswith("train-"):
            result = train(args, target=args.command == "train-target")
        elif args.command == "export":
            result = export(args)
        else:
            result = evaluate(args)
        print(json.dumps(result, indent=2, ensure_ascii=False, allow_nan=False))
        return 0
    except (ValueError, OSError, RuntimeError, ImportError) as e:
        print(json.dumps({"status": "failed", "error": str(e)}, ensure_ascii=False), file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
