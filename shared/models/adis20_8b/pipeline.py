"""Adis20-8B from-scratch preparation. No pretrained weights or Ollama calls.

Architecture verification is allocation-free. Training requires an explicitly
provided dataset, a tokenizer trained here and sufficient measured hardware.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys

HERE = Path(__file__).resolve().parent
SHARED = HERE.parent / "adis20"
CONFIG = HERE / "configs" / "adis20_8b_vision.json"
sys.path.insert(0, str(SHARED))
from architecture import load_config, parameter_count, memory_plan, physical_ram, gpu_memory, verify_meta, guard_full_training
from dataset import load_jsonl, load_splits

SPECIAL = ["<unk>", "<s>", "</s>", "<image>", "<pad>", "<system>", "<user>", "<assistant>", "<tool>"]
CHAT_TEMPLATE = """{{ bos_token }}{% for message in messages %}{{ '<' + message['role'] + '>' }}{% if message['content'] is string %}{{ message['content'] }}{% else %}{% for block in message['content'] %}{% if block['type'] == 'image' %}{{ '<image>' }}{% elif block['type'] == 'text' %}{{ block['text'] }}{% endif %}{% endfor %}{% endif %}{{ eos_token }}{% endfor %}{% if add_generation_prompt %}{{ '<assistant>' }}{% endif %}"""


def digest(path):
    h = hashlib.sha256()
    with Path(path).open("rb") as stream:
        while block := stream.read(1024 * 1024):
            h.update(block)
    return h.hexdigest()


def write(path, value):
    Path(path).write_text(json.dumps(value, ensure_ascii=False, indent=2, allow_nan=False) + "\n", encoding="utf-8")


def texts(records):
    """Only explicit training records; never evaluation data or app histories."""
    for record in records:
        if record.get("tools"):
            yield json.dumps(record["tools"], ensure_ascii=False)
        for message in record["messages"]:
            body = message.get("content", "")
            if isinstance(body, str):
                yield body
            else:
                for block in body:
                    if block["type"] == "text":
                        yield block["text"]
            if message.get("tool_calls"):
                yield json.dumps(message["tool_calls"], ensure_ascii=False)


def tokenizer(train_path, output):
    records = load_jsonl(Path(train_path), expected_split="train")
    destination = Path(output).resolve()
    if destination.exists() and any(destination.iterdir()):
        raise ValueError("Tokenizer destination must be new or empty")
    cfg = load_config(CONFIG)
    from tokenizers import Tokenizer, models, pre_tokenizers, decoders, trainers
    from transformers import PreTrainedTokenizerFast
    native = Tokenizer(models.BPE(unk_token="<unk>"))
    native.pre_tokenizer = pre_tokenizers.ByteLevel(add_prefix_space=False)
    native.decoder = decoders.ByteLevel()
    trainer = trainers.BpeTrainer(vocab_size=cfg["text_config"]["vocab_size"], min_frequency=2,
                                 special_tokens=SPECIAL, initial_alphabet=pre_tokenizers.ByteLevel.alphabet(),
                                 show_progress=False)
    native.train_from_iterator(texts(records), trainer=trainer)
    fast = PreTrainedTokenizerFast(tokenizer_object=native, unk_token="<unk>", bos_token="<s>",
                                  eos_token="</s>", pad_token="<pad>", additional_special_tokens=SPECIAL[3:],
                                  model_max_length=cfg["text_config"]["max_position_embeddings"],
                                  chat_template=CHAT_TEMPLATE)
    if [fast.convert_tokens_to_ids(x) for x in SPECIAL] != list(range(len(SPECIAL))):
        raise ValueError("Special-token IDs do not match the architecture")
    destination.mkdir(parents=True, exist_ok=True)
    fast.save_pretrained(destination)
    report = {"status": "own-tokenizer-trained", "pretrained_tokenizer_used": False,
              "train_records": len(records), "train_sha256": digest(train_path),
              "tokenizer_sha256": digest(destination / "tokenizer.json"),
              "vocabulary_size": len(fast), "architecture_vocabulary_capacity": cfg["text_config"]["vocab_size"],
              "special_token_ids": {x: fast.convert_tokens_to_ids(x) for x in SPECIAL},
              "model_weights_trained": False,
              "note": "A tokenizer is not an assistant. Small input data cannot establish useful 8B capabilities."}
    write(destination / "tokenizer-training.json", report)
    return report


def verified_tokenizer(path, train_path):
    root = Path(path).resolve()
    manifest = json.loads((root / "tokenizer-training.json").read_text(encoding="utf-8"))
    if (manifest.get("status") != "own-tokenizer-trained" or manifest.get("pretrained_tokenizer_used") is not False
            or manifest.get("tokenizer_sha256") != digest(root / "tokenizer.json")
            or manifest.get("train_sha256") != digest(train_path)):
        raise ValueError("Own tokenizer provenance/hash does not match this training dataset")
    from transformers import AutoTokenizer
    t = AutoTokenizer.from_pretrained(root, local_files_only=True, trust_remote_code=False)
    cfg = load_config(CONFIG)
    if (len(t) > cfg["text_config"]["vocab_size"] or t.chat_template != CHAT_TEMPLATE
            or [t.convert_tokens_to_ids(x) for x in SPECIAL] != list(range(len(SPECIAL)))):
        raise ValueError("Local tokenizer does not match the checked architecture/template")
    return manifest


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("plan")
    commands.add_parser("meta")
    tok = commands.add_parser("tokenizer")
    tok.add_argument("--train", required=True)
    tok.add_argument("--output", required=True)
    tr = commands.add_parser("train")
    for name in ("train", "eval", "tokenizer", "output"):
        tr.add_argument("--" + name, required=True)
    tr.add_argument("--steps", type=int, required=True)
    tr.add_argument("--max-length", type=int, default=8192)
    tr.add_argument("--accumulation", type=int, default=16)
    tr.add_argument("--deepspeed", default=str(SHARED / "configs" / "deepspeed_zero3.json"))
    args = parser.parse_args(argv)
    try:
        cfg = load_config(CONFIG)
        if args.command == "plan":
            result = {"name": "Adis20-8B OSS", "trained": False, "ownWeightsPresent": False,
                      "parameters": parameter_count(cfg), "memory": memory_plan(cfg),
                      "hostRamBytes": physical_ram(), "gpuMemoryBytes": gpu_memory(),
                      "requires": "owned multimodal corpus, from-scratch pretraining, instruction/tool tuning, held-out evaluations"}
        elif args.command == "meta":
            result = {"name": "Adis20-8B OSS", "trained": False, "architecture": verify_meta(cfg)}
        elif args.command == "tokenizer":
            result = tokenizer(args.train, args.output)
        else:
            if min(args.steps, args.max_length, args.accumulation) < 1 or args.max_length > 8192:
                raise ValueError("Training dimensions must be positive and context at most 8192")
            load_splits(Path(args.train), Path(args.eval))
            verified_tokenizer(args.tokenizer, args.train)
            # No sharding override or invented capacity can allocate this model on the laptop.
            guard_full_training(cfg, sum(gpu_memory()))
            env = {**os.environ, "HF_HUB_OFFLINE": "1", "TRANSFORMERS_OFFLINE": "1", "HF_HUB_DISABLE_TELEMETRY": "1"}
            command = [sys.executable, str(SHARED / "train.py"), "train-target", "--config", str(CONFIG)]
            for name in ("train", "eval", "tokenizer", "output", "steps", "max_length", "accumulation", "deepspeed"):
                command += ["--" + name.replace("_", "-"), str(getattr(args, name))]
            return subprocess.call(command, env=env)
        print(json.dumps(result, indent=2, ensure_ascii=False, allow_nan=False))
        return 0
    except (ValueError, OSError, RuntimeError, ImportError) as error:
        print(json.dumps({"status": "not-trained", "error": str(error)}, ensure_ascii=False), file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
