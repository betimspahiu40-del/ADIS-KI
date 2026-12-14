"""Allocation-free architecture planning. Heavy libraries are lazy imports."""
from __future__ import annotations

import ctypes
import json
import os
from pathlib import Path
import subprocess

HERE = Path(__file__).resolve().parent
TARGET = HERE / "configs" / "adis20_90b_vision.json"
TINY = HERE / "configs" / "tiny_smoke.json"
PILOT = "HuggingFaceTB/SmolVLM-500M-Instruct"
GIB = 1024 ** 3


class ResourceError(ValueError):
    pass


def load_config(path: Path = TARGET) -> dict:
    config = json.loads(Path(path).read_text(encoding="utf-8"))
    validate_config(config)
    return config


def validate_config(c: dict) -> None:
    if c.get("model_type") != "llava":
        raise ValueError("Only the documented LLaVA architecture is supported")
    t, v = c["text_config"], c["vision_config"]
    if t.get("model_type") != "llama" or v.get("model_type") != "clip_vision_model":
        raise ValueError("Parameter equations require Llama + CLIPVisionModel")
    for cfg, keys in [(t, ("vocab_size", "hidden_size", "intermediate_size", "num_hidden_layers", "num_attention_heads", "num_key_value_heads", "head_dim")),
                      (v, ("hidden_size", "intermediate_size", "num_hidden_layers", "num_attention_heads", "image_size", "patch_size", "num_channels"))]:
        if any(type(cfg.get(k)) is not int or cfg[k] < 1 for k in keys):
            raise ValueError("All architecture dimensions must be positive integers")
    if t["hidden_size"] != t["num_attention_heads"] * t["head_dim"]:
        raise ValueError("Text heads do not divide hidden size")
    if t["num_attention_heads"] % t["num_key_value_heads"]:
        raise ValueError("Grouped query head count must divide attention heads")
    if v["hidden_size"] % v["num_attention_heads"] or v["image_size"] % v["patch_size"]:
        raise ValueError("Invalid vision heads or patch dimensions")
    if any(t.get(k, False) for k in ("attention_bias", "mlp_bias", "tie_word_embeddings")) or c.get("tie_word_embeddings", False):
        raise ValueError("Count assumes untied Llama embeddings and no attention/MLP biases")
    if not c.get("multimodal_projector_bias", True) or type(c.get("vision_feature_layer")) is not int:
        raise ValueError("Count assumes two biased projector layers and one vision feature layer")
    if c.get("vision_feature_select_strategy") != "default":
        raise ValueError("Image sequence excludes the CLIP class token")
    if c.get("image_seq_length") != (v["image_size"] // v["patch_size"]) ** 2:
        raise ValueError("Image token count does not match patch grid")
    if type(c.get("image_token_index")) is not int or not 0 <= c["image_token_index"] < t["vocab_size"]:
        raise ValueError("Image token must already exist inside the text vocabulary")


def parameter_count(c: dict) -> dict:
    """Exact for the validated Transformers 4.57.6 classes, including biases."""
    validate_config(c)
    t, v = c["text_config"], c["vision_config"]
    h, i, layers = t["hidden_size"], t["intermediate_size"], t["num_hidden_layers"]
    kv = t["num_key_value_heads"] * t["head_dim"]
    per_decoder = 2*h*h + 2*h*kv + 3*h*i + 2*h
    text = layers*per_decoder + 2*t["vocab_size"]*h + h
    d, vi, vl = v["hidden_size"], v["intermediate_size"], v["num_hidden_layers"]
    positions = (v["image_size"] // v["patch_size"]) ** 2 + 1
    vision = (v["num_channels"]*v["patch_size"]**2*d + d + positions*d + 4*d
              + vl*(4*d*d + 2*d*vi + vi + 9*d))
    projector = d*h + h*h + 2*h
    return {"text": text, "vision": vision, "projector": projector,
            "total": text + vision + projector}


def memory_plan(c: dict) -> dict:
    n = parameter_count(c)["total"]
    return {"parameters": n, "bf16_weights_bytes": 2*n,
            "int4_weights_only_bytes": (n+1)//2,
            "full_adamw_state_lower_bound_bytes": 16*n,
            "assumptions": "16 B/parameter: 2 weight + 2 gradient + 4 master + 8 Adam states; excludes activations, communication, workspaces, allocator, quantization metadata"}


def physical_ram() -> int:
    if os.name == "nt":
        class Status(ctypes.Structure):
            _fields_ = [("length", ctypes.c_ulong), ("load", ctypes.c_ulong),
                        ("total", ctypes.c_ulonglong), ("avail", ctypes.c_ulonglong),
                        ("page_total", ctypes.c_ulonglong), ("page_avail", ctypes.c_ulonglong),
                        ("virt_total", ctypes.c_ulonglong), ("virt_avail", ctypes.c_ulonglong),
                        ("extended", ctypes.c_ulonglong)]
        status = Status()
        status.length = ctypes.sizeof(Status)
        if not ctypes.windll.kernel32.GlobalMemoryStatusEx(ctypes.byref(status)):
            raise ResourceError("Cannot measure physical RAM")
        return int(status.total)
    return int(os.sysconf("SC_PHYS_PAGES")) * int(os.sysconf("SC_PAGE_SIZE"))


def gpu_memory() -> list[int]:
    try:
        result = subprocess.run(["nvidia-smi", "--query-gpu=memory.total", "--format=csv,noheader,nounits"],
                                check=True, capture_output=True, text=True, timeout=10)
        return [int(x.strip()) * 1024**2 for x in result.stdout.splitlines() if x.strip()]
    except (OSError, ValueError, subprocess.SubprocessError):
        return []


def guard_full_training(c: dict, gpu_bytes: int, *, cpu: bool = False,
                        ram_bytes: int = 0) -> dict:
    """No override flag. Call BEFORE creating weights. GPU path has no CPU offload."""
    plan = memory_plan(c)
    required = (plan["full_adamw_state_lower_bound_bytes"] * 6 + 4) // 5
    available = ram_bytes if cpu else gpu_bytes
    if available < required:
        raise ResourceError(f"Refusing allocation: at least {required/GIB:.1f} GiB "
                            f"{'RAM' if cpu else 'aggregate GPU memory'} needed for model/state + 20% margin; "
                            f"measured {available/GIB:.1f} GiB. Activations may need more.")
    return plan


def as_transformers_config(c: dict):
    validate_config(c)
    from transformers import LlavaConfig
    return LlavaConfig.from_dict(c)


def verify_meta(c: dict) -> dict:
    """Build shapes on the meta device only: no 90B real tensors are allocated."""
    import torch
    from transformers import AutoModelForImageTextToText
    with torch.device("meta"):
        model = AutoModelForImageTextToText.from_config(as_transformers_config(c))
    assert all(p.device.type == "meta" for p in model.parameters())
    actual = sum(p.numel() for p in model.parameters())
    expected = parameter_count(c)["total"]
    if actual != expected:
        raise RuntimeError(f"Analytical count {expected} != Transformers meta count {actual}")
    return {"parameters": actual, "all_parameters_meta": True, "allocated_weight_bytes": 0}
