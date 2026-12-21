"""Auditable Qwen3-VL adaptation. Runs only on explicitly selected CUDA runtime.

No private data, credentials, tools, telemetry or Hub publishing are used.
The upstream base remains Qwen; ADIS owns the newly trained adapter, not the base.
"""
from __future__ import annotations
import argparse
import ast
import gc
import hashlib
import json
import math
import os
from pathlib import Path
import re
import time

os.environ.update(WANDB_DISABLED="true", HF_HUB_DISABLE_IMPLICIT_TOKEN="1",
                  HF_HUB_DISABLE_TELEMETRY="1", TOKENIZERS_PARALLELISM="false")
HERE = Path(__file__).resolve().parent


def write(path, value):
    Path(path).write_text(json.dumps(value, ensure_ascii=False, indent=2, allow_nan=False) + "\n", encoding="utf-8")


def digest(path):
    h = hashlib.sha256()
    with Path(path).open("rb") as stream:
        while block := stream.read(4 * 1024 * 1024):
            h.update(block)
    return h.hexdigest()


def fingerprint(model):
    h = hashlib.sha256()
    for name, parameter in model.named_parameters():
        if parameter.requires_grad:
            h.update(name.encode())
            h.update(parameter.detach().float().cpu().contiguous().numpy().tobytes())
    return h.hexdigest()


def messages_and_images(row, root):
    from PIL import Image
    messages, images = [], []
    for message in row["messages"]:
        value = message["content"]
        if isinstance(value, str):
            blocks = [{"type": "text", "text": value}]
        else:
            blocks = []
            for block in value:
                if block["type"] == "image":
                    path = (root / block["path"]).resolve()
                    if not path.is_relative_to(root.resolve()) or path.suffix != ".png":
                        raise ValueError("Image outside authored dataset")
                    with Image.open(path) as image:
                        if image.size != (256, 256):
                            raise ValueError("Unexpected fixture dimensions")
                        images.append(image.convert("RGB"))
                    blocks.append({"type": "image"})
                else:
                    blocks.append(dict(block))
        messages.append({"role": message["role"], "content": blocks})
    return messages, images


def encode(processor, row, root, max_length, prompt_only=False):
    import torch
    messages, images = messages_and_images(row, root)
    kwargs = {"images": images} if images else {}
    prompt = processor.apply_chat_template(messages[:-1], tokenize=False, add_generation_prompt=True)
    prefix = processor(text=prompt, return_tensors="pt", **kwargs)
    if prompt_only:
        return prefix
    text = processor.apply_chat_template(messages, tokenize=False, add_generation_prompt=False)
    batch = processor(text=text, return_tensors="pt", **kwargs)
    ids, prefix_ids = batch["input_ids"], prefix["input_ids"]
    n = prefix_ids.shape[-1]
    if ids.shape[-1] > max_length or n >= ids.shape[-1] or not torch.equal(ids[:, :n], prefix_ids):
        raise ValueError(f"{row['id']}: unsafe truncation or incorrect assistant mask")
    labels = ids.clone()
    labels[:, :n] = -100
    pad = processor.tokenizer.pad_token_id
    if pad is not None:
        labels[ids == pad] = -100
    if not (labels != -100).any():
        raise ValueError("No assistant prediction targets")
    batch["labels"] = labels
    return batch


class Records:
    def __init__(self, rows, processor, root, max_length):
        self.rows, self.processor, self.root, self.max_length = rows, processor, root, max_length

    def __len__(self):
        return len(self.rows)

    def __getitem__(self, index):
        return encode(self.processor, self.rows[index], self.root, self.max_length)


def collate(features):
    if len(features) != 1:
        raise ValueError("Only single-item memory-bounded batches supported")
    return features[0]


def score(row, text, schemas):
    from data import validate
    e = row["evaluation"]
    result = {"id": row["id"], "family": row["family"], "kind": e["kind"], "output": text, "passed": False}
    try:
        if e["kind"] == "tool":
            match = re.fullmatch(r"\s*<tool_call>\s*(.*?)\s*</tool_call>\s*", text, re.S)
            if not match:
                return result
            call = json.loads(match[1])
            validate(call["arguments"], schemas[call["name"]])
            result["schemaValid"] = True
            result["passed"] = call == {"name": e["name"], "arguments": e["arguments"]}
        elif e["kind"] == "exact":
            result["passed"] = text.strip().lower().strip(".!") == e["answer"]
        elif e["kind"] == "python":
            match = re.fullmatch(r"\s*```python\s*\n(.*?)```\s*", text, re.S)
            if not match or len(match[1]) > 4000:
                return result
            tree = ast.parse(match[1])
            allowed = (ast.Module, ast.FunctionDef, ast.arguments, ast.arg, ast.Return, ast.BinOp,
                       ast.Add, ast.Mult, ast.Div, ast.Mod, ast.Compare, ast.Eq, ast.Call, ast.Name,
                       ast.Load, ast.Constant, ast.Subscript, ast.Slice, ast.UnaryOp, ast.USub,
                       ast.IfExp, ast.List, ast.Tuple)
            builtins = {"sum": sum, "len": len, "set": set, "min": min, "max": max}
            if any(not isinstance(node, allowed) for node in ast.walk(tree)):
                return result
            if any(isinstance(node, ast.Call) and (not isinstance(node.func, ast.Name) or node.func.id not in builtins) for node in ast.walk(tree)):
                return result
            if len(tree.body) != 1 or not isinstance(tree.body[0], ast.FunctionDef):
                return result
            # The AST excludes imports, attributes, loops and external side effects.
            scope = {"__builtins__": builtins}
            exec(compile(tree, "heldout-generated.py", "exec"), scope)
            exec(compile(e["tests"], "heldout-tests.py", "exec"), scope)
            result["passed"] = True
        else:
            # Grounding is reported for human review, never auto-rated as success.
            result["passed"] = None
    except (ValueError, TypeError, KeyError, SyntaxError, AssertionError, NameError, ZeroDivisionError):
        pass
    return result


def evaluate_generation(model, processor, rows, root, max_length, schemas):
    import torch
    from unsloth import FastVisionModel
    FastVisionModel.for_inference(model)
    results = []
    # Two unseen examples per family; the full 64-case split is used for loss.
    selected = [row for row in rows if int(row["id"].rsplit("-", 1)[1]) in (56, 57)]
    for row in selected:
        batch = encode(processor, row, root, max_length, prompt_only=True).to("cuda")
        with torch.inference_mode():
            output = model.generate(**batch, max_new_tokens=320, do_sample=False,
                                    use_cache=True, pad_token_id=processor.tokenizer.pad_token_id)
        text = processor.batch_decode(output[:, batch["input_ids"].shape[-1]:], skip_special_tokens=True)[0]
        results.append(score(row, text, schemas))
        print("ADIS_HELDOUT", row["id"], results[-1]["passed"], flush=True)
        del batch, output
    return results


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", required=True)
    parser.add_argument("--data", required=True)
    parser.add_argument("--adapter-only", action="store_true", help="Save and validate own weights before starting a separate export")
    parser.add_argument("--resume-checkpoint", help="Resume only an authenticated checkpoint created by this training pipeline")
    parser.add_argument("--initial-adapter", type=Path, help="Continue from an existing, verified ADIS adapter")
    parser.add_argument("--offline", action="store_true", help="Require the pinned model to be cached locally")
    args = parser.parse_args()
    if args.initial_adapter and args.resume_checkpoint:
        parser.error("Choose either an initial adapter or a training checkpoint")
    if args.offline:
        os.environ.update(HF_HUB_OFFLINE="1", TRANSFORMERS_OFFLINE="1")
    config = json.loads((HERE / "config.json").read_text(encoding="utf-8-sig"))
    root, output = Path(args.data).resolve(), Path(args.output).resolve()
    if output.exists() and any(output.iterdir()):
        raise ValueError("Training output must be new")
    output.mkdir(parents=True, exist_ok=True)
    # Import Unsloth before Transformers, as required by its documented patching.
    from unsloth import FastVisionModel
    import torch
    from transformers import Trainer, TrainingArguments, TrainerCallback
    if not torch.cuda.is_available() or torch.cuda.get_device_properties(0).total_memory < 14 * 1024**3:
        raise RuntimeError("The selected 8B recipe needs a CUDA runtime with at least 14 GiB VRAM")
    train = [json.loads(line) for line in (root / "train.jsonl").read_text(encoding="utf-8").splitlines()]
    evaluation = [json.loads(line) for line in (root / "eval.jsonl").read_text(encoding="utf-8").splitlines()]
    if set(row["id"] for row in train) & set(row["id"] for row in evaluation):
        raise ValueError("Train/eval identifier overlap")
    definitions = json.loads((HERE / "tool_schemas.json").read_text(encoding="utf-8-sig"))
    schemas = {item["function"]["name"]: item["function"]["parameters"] for item in definitions}
    print("ADIS_LOADING_PINNED_8B", config["runtimeBase"], config["runtimeRevision"], flush=True)
    model, processor = FastVisionModel.from_pretrained(
        config["runtimeBase"], revision=config["runtimeRevision"], load_in_4bit=True,
        use_gradient_checkpointing="unsloth", trust_remote_code=False, use_safetensors=True,
        **({"local_files_only": True} if args.offline else {}))
    model = FastVisionModel.get_peft_model(model, finetune_vision_layers=True,
        finetune_language_layers=True, finetune_attention_modules=True, finetune_mlp_modules=True,
        r=config["rank"], lora_alpha=config["rank"], lora_dropout=0,
        bias="none", random_state=config["seed"])
    starting_adapter = None
    if args.initial_adapter:
        starting_adapter = load_initial_adapter(model, args.initial_adapter.resolve(), config)
    # Validate every assistant mask before the first optimizer step.
    lengths = [encode(processor, row, root, config["maxLength"])["input_ids"].shape[-1] for row in train + evaluation]
    print("ADIS_DATA_MASKS_VALID", len(lengths), "maxTokens", max(lengths), flush=True)
    before = fingerprint(model)
    baseline = evaluate_generation(model, processor, evaluation, root, config["maxLength"], schemas)
    write(output / "baseline-generations.json", baseline)
    FastVisionModel.for_training(model)

    class Progress(TrainerCallback):
        def on_log(self, arguments, state, control, logs=None, **kwargs):
            if logs:
                print("ADIS_TRAIN_PROGRESS", json.dumps({"step": state.global_step, **logs}), flush=True)
                write(output / "progress.json", {"step": state.global_step, "target": config["steps"], "logs": logs})
        def on_save(self, arguments, state, control, **kwargs):
            checkpoint=Path(arguments.output_dir) / ("checkpoint-"+str(state.global_step))
            weights=checkpoint / "adapter_model.safetensors"
            if not weights.is_file():
                raise RuntimeError("Saved checkpoint has no adaptation weights")
            write(checkpoint / "adis-checkpoint-complete.json", {"optimizerSteps":state.global_step,
                  "adapterSha256":digest(weights),"source":"this ADIS training process"})

    training = TrainingArguments(output_dir=str(output / "checkpoints"),
        max_steps=config["steps"], per_device_train_batch_size=1, per_device_eval_batch_size=1,
        gradient_accumulation_steps=config["gradientAccumulation"], learning_rate=config["learningRate"],
        warmup_steps=10, weight_decay=0.01, lr_scheduler_type="linear", optim="adamw_8bit",
        fp16=not torch.cuda.is_bf16_supported(), bf16=torch.cuda.is_bf16_supported(),
        logging_steps=4, save_strategy="steps", save_steps=64, save_total_limit=1,
        seed=config["seed"], report_to="none", remove_unused_columns=False,
        dataloader_num_workers=0, label_names=["labels"], prediction_loss_only=True)
    trainer = Trainer(model=model, args=training,
        train_dataset=Records(train, processor, root, config["maxLength"]),
        eval_dataset=Records(evaluation, processor, root, config["maxLength"]),
        data_collator=collate, callbacks=[Progress()])
    baseline_loss = trainer.evaluate()["eval_loss"]
    result = trainer.train(resume_from_checkpoint=args.resume_checkpoint)
    after_loss = trainer.evaluate()["eval_loss"]
    after = fingerprint(model)
    if trainer.state.global_step != config["steps"] or before == after:
        raise RuntimeError("Required real optimizer updates were not completed")
    adapter = output / "adapter"
    model.save_pretrained(adapter, safe_serialization=True)
    processor.save_pretrained(adapter)
    if not (adapter / "adapter_model.safetensors").is_file():
        raise RuntimeError("Missing trained adaptation weights")
    after_generations = evaluate_generation(model, processor, evaluation, root, config["maxLength"], schemas)
    write(output / "after-generations.json", after_generations)
    before_scored = [row for row in baseline if row["passed"] is not None]
    after_scored = [row for row in after_generations if row["passed"] is not None]
    before_correct, after_correct = sum(x["passed"] for x in before_scored), sum(x["passed"] for x in after_scored)
    manifest = {"status": "trained-adapter", "fromScratch": False, "initialAdapterSha256": starting_adapter,
        "upstreamModel": config["upstreamModel"], "upstreamRevision": config["upstreamRevision"],
        "quantizedRuntimeBase": config["runtimeBase"], "runtimeRevision": config["runtimeRevision"],
        "baseLicense": config["baseLicense"], "name": config["name"], "optimizerSteps": trainer.state.global_step,
        "trainableParameters": sum(p.numel() for p in model.parameters() if p.requires_grad),
        "beforeTensorSha256": before, "afterTensorSha256": after,
        "adapterSha256": digest(adapter / "adapter_model.safetensors"),
        "baselineEvalLoss": baseline_loss, "afterEvalLoss": after_loss,
        "baselineCorrect": before_correct, "afterCorrect": after_correct, "generationCases": len(after_scored),
        "domainQualityGatePassed": bool(math.isfinite(after_loss) and after_loss < baseline_loss and after_correct >= before_correct),
        "generalQualityProven": False, "iphoneOrAndroidInstalled": False,
        "trainDatasetSha256": digest(root / "train.jsonl"), "evalDatasetSha256": digest(root / "eval.jsonl"),
        "gpu": torch.cuda.get_device_name(0), "trainMetrics": result.metrics}
    write(output / "training_manifest.json", manifest)
    import zipfile
    # The deployable adaptation does not need duplicate optimizer checkpoints.
    # Keeping this bundle small also makes its browser transfer more reliable.
    with zipfile.ZipFile(output.parent / "ADIS-8B-trained-adapter.zip", "x",
                         compression=zipfile.ZIP_DEFLATED, compresslevel=1) as archive:
        for source in sorted((output / "adapter").rglob("*")):
            if source.is_file():
                archive.write(source, source.relative_to(output).as_posix())
        for name in ("training_manifest.json", "baseline-generations.json", "after-generations.json", "progress.json"):
            archive.write(output / name, name)
    print("ADIS_ADAPTER_SAVED", json.dumps(manifest), flush=True)
    if args.adapter_only:
        print("ADIS_ADAPTER_ONLY_COMPLETE: retrieve and verify weights locally before export",flush=True)
        return
    if not manifest["domainQualityGatePassed"]:
        print("ADIS_QUALITY_REVIEW_REQUIRED: adapter retained; no automatic activation", flush=True)
        return
    # A real merged GGUF is exported only from the trained, validated model.
    FastVisionModel.for_inference(model)
    del trainer
    gc.collect()
    torch.cuda.empty_cache()
    print("ADIS_GGUF_EXPORT_START", flush=True)
    model.save_pretrained_gguf(str(output / "gguf"), processor, quantization_method="q4_k_m")
    from finalize_export import finish
    exported = finish(output)
    print("ADIS_GGUF_EXPORT_COMPLETE", json.dumps(exported), flush=True)


def load_initial_adapter(model, adapter, config):
    """Load the saved ADIS tensors without creating a second set of LoRA layers."""
    import torch
    from peft import get_peft_model_state_dict, set_peft_model_state_dict
    from safetensors.torch import load_file

    manifest = json.loads((adapter.parent / "training_manifest.json").read_text(encoding="utf-8-sig"))
    weights = adapter / "adapter_model.safetensors"
    weight_hash = digest(weights)
    if (manifest.get("status") != "trained-adapter" or not manifest.get("domainQualityGatePassed")
            or manifest.get("adapterSha256") != weight_hash
            or any(manifest.get(key) != config[key] for key in ("upstreamModel", "upstreamRevision", "runtimeRevision"))):
        raise ValueError("Initial adapter does not match the verified ADIS training recipe")
    supplied = load_file(str(weights), device="cpu")
    expected = get_peft_model_state_dict(model)
    if (set(supplied) != set(expected) or sum(tensor.numel() for tensor in supplied.values()) != manifest["trainableParameters"]
            or any(value.shape != expected[key].shape for key, value in supplied.items())):
        raise ValueError("Initial adapter tensors do not match the ADIS recipe")
    result = set_peft_model_state_dict(model, supplied)
    if result.unexpected_keys:
        raise ValueError("Some ADIS adapter tensors could not be loaded")
    restored = get_peft_model_state_dict(model)
    if any(not torch.equal(restored[key].detach().cpu(), value.to(restored[key].dtype)) for key, value in supplied.items()):
        raise ValueError("Loaded tensors differ from the verified ADIS adapter")
    return weight_hash


if __name__ == "__main__":
    main()
