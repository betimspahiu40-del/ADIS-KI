"""Export the verified ADIS adaptation in a separate, restartable process.

The exact trained tensors are reloaded and compared before merging. The 16-bit
merge source is a pinned local Qwen snapshot, never an implicit moving branch.
No model publishing, Ollama installation or private training data is involved.
"""
import argparse
import gc
import json
import os
from pathlib import Path

os.environ.update(WANDB_DISABLED="true", HF_HUB_DISABLE_IMPLICIT_TOKEN="1",
                  HF_HUB_DISABLE_TELEMETRY="1", TOKENIZERS_PARALLELISM="false")
HERE = Path(__file__).resolve().parent


def pinned_merge_source(config):
    from huggingface_hub import snapshot_download
    snapshot = Path(snapshot_download(
        repo_id=config["upstreamModel"], revision=config["upstreamRevision"],
        allow_patterns=["*.json", "*.safetensors", "*.jinja", "*.txt", "*.model", "LICENSE"],
        token=False)).resolve()
    if snapshot.name != config["upstreamRevision"]:
        raise ValueError("The merge source is not the pinned upstream snapshot")
    base_config = json.loads((snapshot / "config.json").read_text())
    if base_config.get("quantization_config"):
        raise ValueError("The merge source must be the original 16-bit checkpoint")
    index = json.loads((snapshot / "model.safetensors.index.json").read_text())
    if not index.get("weight_map") or not all((snapshot / name).is_file()
                                               for name in set(index["weight_map"].values())):
        raise ValueError("The pinned merge source is incomplete")
    print("ADIS_PINNED_MERGE_SOURCE_READY", str(snapshot), flush=True)
    return snapshot


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--result", required=True)
    parser.add_argument("--prewarm-only", action="store_true")
    args = parser.parse_args()
    config = json.loads((HERE / "config.json").read_text(encoding="utf-8-sig"))
    snapshot = pinned_merge_source(config)
    if args.prewarm_only:
        return
    # Import before Transformers/PEFT, as required by Unsloth.
    from unsloth import FastVisionModel
    import torch
    from peft import get_peft_model_state_dict, set_peft_model_state_dict
    from safetensors.torch import load_file
    from import_artifacts import checked_training
    from train import digest, fingerprint, write
    from finalize_export import finish

    root = Path(args.result).resolve()
    manifest = json.loads((root / "training_manifest.json").read_text())
    checked_training(manifest)
    weights = root / "adapter/adapter_model.safetensors"
    if digest(weights) != manifest["adapterSha256"]:
        raise ValueError("The trained weights do not match their completed run")
    model, processor = FastVisionModel.from_pretrained(
        config["runtimeBase"], revision=config["runtimeRevision"], load_in_4bit=True,
        use_gradient_checkpointing="unsloth", trust_remote_code=False, use_safetensors=True)
    model = FastVisionModel.get_peft_model(model, finetune_vision_layers=True,
        finetune_language_layers=True, finetune_attention_modules=True, finetune_mlp_modules=True,
        r=config["rank"], lora_alpha=config["rank"], lora_dropout=0,
        bias="none", random_state=config["seed"])
    state = load_file(str(weights), device="cpu")
    set_peft_model_state_dict(model, state, adapter_name="default", ignore_mismatched_sizes=False)
    restored = get_peft_model_state_dict(model, adapter_name="default")
    if set(state) != set(restored) or any(not torch.equal(value, restored[name].detach().cpu())
                                        for name, value in state.items()):
        raise ValueError("Not every saved trained tensor was restored exactly")
    if fingerprint(model) != manifest["afterTensorSha256"]:
        raise ValueError("Reloaded trained parameters differ from the actual training process")
    write(root / "export_reload_verification.json", {
        "trainedAdapterSha256": manifest["adapterSha256"], "allSavedTensorsEqual": True,
        "restoredTensorCount": len(state), "trainedFingerprintEqual": True,
        "mergeSourceModel": config["upstreamModel"], "mergeSourceRevision": config["upstreamRevision"],
        "runtimeBase": config["runtimeBase"], "runtimeRevision": config["runtimeRevision"]})
    del state, restored
    gc.collect()
    torch.cuda.empty_cache()
    # Unsloth explicitly supports config._name_or_path pointing to a local
    # original checkpoint for its streamed 16-bit LoRA merge (issue #2140).
    # Only the in-memory export object changes; saved adaptation files remain intact.
    model.config._name_or_path = str(snapshot)
    model.peft_config["default"].base_model_name_or_path = str(snapshot)
    FastVisionModel.for_inference(model)
    print("ADIS_GGUF_EXPORT_START_FROM_VERIFIED_TRAINED_TENSORS", flush=True)
    model.save_pretrained_gguf(str(root / "gguf"), processor, quantization_method="q4_k_m")
    print("ADIS_GGUF_EXPORT_COMPLETE", json.dumps(finish(root)), flush=True)


if __name__ == "__main__":
    main()
