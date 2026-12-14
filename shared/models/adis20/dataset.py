"""Explicitly opted-in JSONL training records; never reads application chats.

Tool schemas use a deliberately small, checked JSON-Schema subset. Unsupported
keywords are rejected instead of silently accepting invalid tool arguments.
"""
from __future__ import annotations

import hashlib
import json
import math
from pathlib import Path, PureWindowsPath
import re

MAX_LINE_BYTES = 2 * 1024**2
MAX_IMAGE_BYTES = 20 * 1024**2
SCHEMA_KEYS = {"type", "properties", "required", "additionalProperties", "items", "enum", "description", "title"}
TYPES = {"object", "array", "string", "integer", "number", "boolean", "null"}


class DatasetError(ValueError):
    pass


def strict_json(text: str):
    def pairs(items):
        result = {}
        for k, value in items:
            if k in result:
                raise DatasetError(f"Duplicate JSON key: {k}")
            result[k] = value
        return result
    def constant(value):
        raise DatasetError(f"Non-finite JSON number: {value}")
    def finite_float(value):
        result = float(value)
        if not math.isfinite(result):
            raise DatasetError("JSON floating-point overflow")
        return result
    try:
        return json.loads(text, object_pairs_hook=pairs, parse_constant=constant, parse_float=finite_float)
    except (ValueError, TypeError) as e:
        raise DatasetError(str(e)) from e


def check_schema(schema: dict, depth: int = 0) -> None:
    if depth > 16 or not isinstance(schema, dict) or set(schema) - SCHEMA_KEYS:
        raise DatasetError("Unsupported/malformed tool schema; documented subset only")
    if not isinstance(schema.get("type"), str) or schema["type"] not in TYPES:
        raise DatasetError("Tool schema requires one supported explicit type")
    if "enum" in schema and (not isinstance(schema["enum"], list) or not schema["enum"]):
        raise DatasetError("Tool enum must be a nonempty array")
    if schema["type"] == "object":
        props = schema.get("properties", {})
        required = schema.get("required", [])
        if not isinstance(props, dict) or not isinstance(required, list) or not all(isinstance(k, str) for k in required):
            raise DatasetError("Malformed tool object properties/required")
        if len(set(required)) != len(required) or set(required) - set(props):
            raise DatasetError("Required tool fields must be unique declared properties")
        if type(schema.get("additionalProperties", False)) is not bool:
            raise DatasetError("additionalProperties must be boolean")
        for child in props.values():
            check_schema(child, depth+1)
    elif schema["type"] == "array":
        check_schema(schema.get("items"), depth+1)


def check_arguments(value, schema: dict, location: str = "arguments") -> None:
    check_schema(schema)
    kind = schema["type"]
    match = {"object": type(value) is dict, "array": type(value) is list,
             "string": type(value) is str, "integer": type(value) is int,
             "number": type(value) in (float, int), "boolean": type(value) is bool,
             "null": value is None}[kind]
    if not match:
        raise DatasetError(f"{location}: expected {kind}")
    if kind == "number" and type(value) is float and not math.isfinite(value):
        raise DatasetError(f"{location}: non-finite number")
    if "enum" in schema and not any(type(value) is type(x) and value == x for x in schema["enum"]):
        raise DatasetError(f"{location}: value outside enum")
    if kind == "object":
        props = schema.get("properties", {})
        if set(schema.get("required", [])) - set(value):
            raise DatasetError(f"{location}: missing required tool fields")
        if not schema.get("additionalProperties", False) and set(value) - set(props):
            raise DatasetError(f"{location}: unknown tool fields")
        for name, child in value.items():
            if name in props:
                check_arguments(child, props[name], f"{location}.{name}")
    if kind == "array":
        for index, child in enumerate(value):
            check_arguments(child, schema["items"], f"{location}[{index}]")


def image_path(root: Path, relative: str) -> Path:
    if not isinstance(relative, str) or not relative or ":" in relative or "\\" in relative:
        raise DatasetError("Image path must be a relative portable path, not a URL or Windows path")
    rel = Path(relative)
    if rel.is_absolute() or PureWindowsPath(relative).is_absolute() or ".." in rel.parts:
        raise DatasetError("Image path traversal is not allowed")
    base = root.resolve()
    path = (base / rel).resolve()
    if not path.is_relative_to(base) or not path.is_file():
        raise DatasetError("Image must exist inside the explicitly selected dataset directory")
    if path.suffix.lower() not in {".png", ".jpg", ".jpeg", ".webp"} or path.stat().st_size > MAX_IMAGE_BYTES:
        raise DatasetError("Image type/size outside training limits")
    return path


def validate_record(record: dict, root: Path) -> dict:
    if not isinstance(record, dict):
        raise DatasetError("Each record must be a JSON object")
    if not isinstance(record.get("id"), str) or not record["id"].strip():
        raise DatasetError("Record needs a nonempty id")
    if not isinstance(record.get("split"), str) or record["split"] not in {"train", "eval"}:
        raise DatasetError("Record split must be train or eval")
    p = record.get("provenance")
    if not isinstance(p, dict) or p.get("training_allowed") is not True:
        raise DatasetError("Training requires an explicit per-record training_allowed=true")
    if not isinstance(p.get("source_kind"), str) or p["source_kind"] not in {"authored", "licensed", "private_chat"}:
        raise DatasetError("Provenance source_kind is required")
    if not all(isinstance(p.get(k), str) and p[k].strip() for k in ("source_id", "license")):
        raise DatasetError("Provenance source_id and license are required")
    if p["source_kind"] == "private_chat" and (p.get("user_opt_in") is not True or not p.get("consent_id")):
        raise DatasetError("Private chats require explicit user_opt_in=true and consent_id")
    tools = record.get("tools", [])
    if not isinstance(tools, list):
        raise DatasetError("tools must be an array")
    by_name = {}
    for tool in tools:
        if not isinstance(tool, dict) or set(tool) - {"name", "description", "parameters"}:
            raise DatasetError("Invalid tool definition")
        name = tool.get("name", "")
        if not isinstance(name, str) or not re.fullmatch(r"[A-Za-z_][A-Za-z0-9_.-]{0,127}", name) or name in by_name:
            raise DatasetError("Tool names must be valid and unique")
        check_schema(tool.get("parameters"))
        if tool["parameters"]["type"] != "object":
            raise DatasetError("Top-level tool parameters must be an object")
        by_name[name] = tool
    messages = record.get("messages")
    if not isinstance(messages, list) or len(messages) < 2 or len(messages) > 128:
        raise DatasetError("Records need 2..128 messages")
    if not isinstance(messages[-1], dict) or messages[-1].get("role") != "assistant":
        raise DatasetError("Final message must be the supervised assistant target")
    user_seen = False
    images = 0
    pending = set()
    seen_calls = set()
    for index, message in enumerate(messages):
        if not isinstance(message, dict) or set(message) - {"role", "content", "tool_calls", "tool_call_id"}:
            raise DatasetError("Invalid message object")
        role = message.get("role")
        if not isinstance(role, str) or role not in {"system", "user", "assistant", "tool"}:
            raise DatasetError("Unknown message role")
        if role != "tool" and pending:
            raise DatasetError("Pending tool calls need results before the next conversation turn")
        if role == "system" and index != 0:
            raise DatasetError("System message must be first")
        if role == "user":
            user_seen = True
        if role == "assistant" and not user_seen:
            raise DatasetError("Assistant target needs a prior user instruction")
        content = message.get("content", "")
        if not isinstance(content, (str, list)):
            raise DatasetError("content must be text or typed blocks")
        if isinstance(content, list):
            for block in content:
                if not isinstance(block, dict):
                    raise DatasetError("Invalid content block")
                if block.get("type") == "text" and set(block) == {"type", "text"} and isinstance(block["text"], str):
                    continue
                if block.get("type") == "image" and set(block) == {"type", "path"} and role == "user":
                    image_path(root, block["path"])
                    images += 1
                else:
                    raise DatasetError("Only user image paths and text content blocks are supported")
        calls = message.get("tool_calls", [])
        if not isinstance(calls, list) or (calls and role != "assistant"):
            raise DatasetError("Only assistant messages may contain tool_calls arrays")
        for call in calls:
            if not isinstance(call, dict) or set(call) != {"id", "name", "arguments"}:
                raise DatasetError("tool_calls require id, name and arguments")
            if not isinstance(call["id"], str) or not call["id"] or call["id"] in seen_calls:
                raise DatasetError("Tool call ids must be nonempty and unique")
            if not isinstance(call["name"], str) or call["name"] not in by_name:
                raise DatasetError("Tool call references an undeclared tool")
            check_arguments(call["arguments"], by_name[call["name"]]["parameters"])
            pending.add(call["id"])
            seen_calls.add(call["id"])
        if role == "tool":
            call_id = message.get("tool_call_id")
            if not isinstance(call_id, str) or call_id not in pending:
                raise DatasetError("Tool result must reference a pending tool call")
            pending.remove(call_id)
        elif "tool_call_id" in message:
            raise DatasetError("Only tool results may have tool_call_id")
    if not user_seen or images > 1:
        raise DatasetError("This local training profile supports at most one image per record")
    last = messages[-1]
    if not last.get("content") and not last.get("tool_calls"):
        raise DatasetError("Empty supervised assistant target")
    return record


def content_fingerprint(record: dict, root: Path | None = None) -> str:
    data = {"messages": record["messages"], "tools": record.get("tools", [])}
    if root is not None:
        # Resolve image aliases too; merely renaming the same image must not
        # turn a training example into a supposedly held-out sample.
        data = json.loads(json.dumps(data))
        for message in data["messages"]:
            if isinstance(message.get("content"), list):
                for block in message["content"]:
                    if block["type"] == "image":
                        block["path"] = "sha256:"+hashlib.sha256(image_path(root, block["path"]).read_bytes()).hexdigest()
    canonical = json.dumps(data,
                           sort_keys=True, ensure_ascii=False, separators=(",", ":"))
    return hashlib.sha256(canonical.encode()).hexdigest()


def load_jsonl(path: Path, *, expected_split: str | None = None) -> list[dict]:
    path = Path(path).resolve()
    records, ids = [], set()
    with path.open("rb") as f:
        line_no = 0
        while line := f.readline(MAX_LINE_BYTES+1):
            line_no += 1
            if len(line) > MAX_LINE_BYTES:
                raise DatasetError(f"{path.name}:{line_no}: record exceeds 2 MiB")
            if not line.strip():
                continue
            try:
                record = validate_record(strict_json(line.decode("utf-8")), path.parent)
                if expected_split is not None and record["split"] != expected_split:
                    raise DatasetError(f"Expected split {expected_split}")
                if record["id"] in ids:
                    raise DatasetError("Duplicate record id")
                ids.add(record["id"])
                records.append(record)
            except (ValueError, UnicodeError) as e:
                raise DatasetError(f"{path.name}:{line_no}: {e}") from e
    if not records:
        raise DatasetError("Dataset is empty")
    return records


def load_splits(train: Path, evaluation: Path) -> tuple[list[dict], list[dict]]:
    a, b = load_jsonl(train, expected_split="train"), load_jsonl(evaluation, expected_split="eval")
    if {r["id"] for r in a} & {r["id"] for r in b}:
        raise DatasetError("Train/eval id leakage")
    if ({content_fingerprint(r, Path(train).resolve().parent) for r in a}
            & {content_fingerprint(r, Path(evaluation).resolve().parent) for r in b}):
        raise DatasetError("Train/eval content leakage")
    return a, b
