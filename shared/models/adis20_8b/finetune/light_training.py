"""CPU training of an output-projection LoRA on the deployed, frozen ADIS GGUF.

The forward pass can split layers between CUDA and CPU. Only selected vocabulary
rows and the last hidden state of each synthetic example enter the optimizer.
No private chat, images, credentials or user documents enter the training set.
"""
import hashlib
import json
import os
from pathlib import Path
from urllib.request import Request

import numpy as np

from tool_curriculum import rows, messages
from verify_native import LOOPBACK

RECIPE = "adis-tool-projection-v1"
HIDDEN = 4096
MAX_STEPS = 120
PREFIX = '{"name":"'


def signature(model_hash, cycle=0):
    raw = json.dumps([(row, messages(row)) for row in rows(cycle)], sort_keys=True, ensure_ascii=False)
    return hashlib.sha256((RECIPE + model_hash + raw).encode()).hexdigest()


def query(endpoint, key, path, **body):
    origin = endpoint.split("/v1/")[0]
    if not origin.startswith("http://127.0.0.1:") or not origin.split(":")[-1].isdigit():
        raise ValueError("Expected the private ADIS evaluator")
    request = Request(origin + "/" + path, json.dumps(body).encode(),
                      {"Content-Type": "application/json", "Authorization": "Bearer " + key})
    with LOOPBACK.open(request, timeout=100) as response:
        return json.load(response)


def examples(endpoint, key, corpus):
    cache = {}

    def encode(text):
        return query(endpoint, key, "tokenize", content=text, parse_special=True, add_special=False)["tokens"]

    for row in corpus:
        group = row["group"]
        if group not in cache:
            prefix = encode(PREFIX + group)
            ids = {}
            for name in row["options"]:
                full = encode(PREFIX + name + '"}')
                if full[:len(prefix)] != prefix:
                    raise ValueError("Tool name prefix tokenization changed for " + name)
                ids[name] = full[len(prefix)]
            if len(set(ids.values())) != len(ids):
                raise ValueError("Ambiguous decision tokens")
            cache[group] = prefix, ids
        prefix, ids = cache[group]
        text = query(endpoint, key, "apply-template", messages=messages(row))["prompt"]
        prompt = encode(text) + prefix
        if not (1 <= len(prompt) <= 480):
            raise ValueError("Unexpected local prompt size")
        yield prompt, ids


def extract(files, output, model_hash, evaluator, progress=print, cycle=0):
    """Extract once per curriculum and model. All fitted parameters use train rows only."""
    identity = signature(model_hash, cycle)
    location = output / ("features-" + identity + ".npz")
    corpus = list(rows(cycle))
    if location.exists():
        with np.load(location, allow_pickle=False) as cache:
            x, tokens, targets = cache["hidden"], cache["tokens"], cache["targets"]
        if (x.shape == (len(corpus), HIDDEN) and np.isfinite(x).all()
                and tokens.shape == (len(corpus), max(len(r["options"]) for r in corpus))
                and targets.shape == (len(corpus),)):
            return x, tokens, targets
        raise ValueError("Unexpected dimensions in cached ADIS features")
    features, tokens, targets = [], [], []
    width = max(len(row["options"]) for row in corpus)
    with evaluator(files, output / "embedding.log", embeddings=True) as (endpoint, key):
        for i, (prompt, ids) in enumerate(examples(endpoint, key, corpus)):
            reply = query(endpoint, key, "embeddings", content=prompt)
            vectors = reply[0]["embedding"]
            if len(vectors) != len(prompt):
                raise ValueError("Runtime must provide one embedding per token")
            h = np.asarray(vectors[-1], dtype=np.float32)
            if h.shape != (HIDDEN,) or not np.isfinite(h).all() or np.linalg.norm(h) <= 0:
                raise ValueError("Invalid hidden state")
            features.append(h)
            tokens.append(list(ids.values()) + [-1] * (width - len(ids)))
            targets.append(ids[corpus[i]["name"]])
            if i == 0 or (i + 1) % 12 == 0 or i + 1 == len(corpus):
                progress(f"Merkmale {i+1}/{len(corpus)}")
    x = np.stack(features)
    tokens, targets = np.asarray(tokens), np.asarray(targets)
    staged = location.with_suffix(".tmp")
    with staged.open("wb") as stream:
        np.savez(stream, hidden=x, tokens=tokens, targets=targets)
    os.replace(staged, location)
    return x, tokens, targets


def output_weights(model, active):
    import gguf
    reader = gguf.GGUFReader(str(model))
    if reader.get_field("general.architecture").contents() != "qwen3vl":
        raise ValueError("Unexpected ADIS model architecture")
    tensor = next((t for t in reader.tensors if t.name == "output.weight"), None)
    if (tensor is None or tensor.shape[0] != HIDDEN or not len(active)
            or min(active) < 0 or max(active) >= tensor.shape[1]):
        raise ValueError("Missing or incompatible model output projection")
    return (gguf.dequantize(tensor.data[active], tensor.tensor_type).astype(np.float64),
            int(tensor.shape[1]))


def task_scores(logits, truth):
    loss = np.logaddexp.reduce(logits, axis=1) - logits[np.arange(len(truth)), truth]
    return int(np.sum(np.argmax(logits, axis=1) == truth)), float(loss.mean())


def fit(hidden, logits, truth):
    """Train a low-rank softmax residual on CPU. Keep the existing weights frozen."""
    n = len(hidden)
    if n < 2 or not np.isfinite(hidden).all():
        raise ValueError("Insufficient or invalid training examples")
    x = hidden.astype(np.float64)
    # Remove the common prompt direction to avoid a constant token preference.
    avg = x.mean(axis=0)
    avg /= max(np.linalg.norm(avg), 1e-10)
    x -= np.outer(x @ avg, avg)
    scale = np.sqrt(np.square(x).sum(axis=1).mean())
    if not np.isfinite(scale) or scale < 1e-6:
        raise ValueError("No useful distinction between the training examples")
    x /= scale
    labels = np.eye(logits.shape[1])[truth]
    # The right singular vectors of the supervised features form the fixed
    # low-rank input basis. Optimize the output factor using cross entropy.
    _, _, basis = np.linalg.svd(labels.T @ x, full_matrices=False)
    rank = min(16, len(basis))
    a = basis[:rank].copy()
    a -= np.outer(a @ avg, avg)
    a /= scale
    features = hidden @ a.T
    weights = np.zeros((logits.shape[1], rank), dtype=np.float64)
    m, v = np.zeros_like(weights), np.zeros_like(weights)
    for step in range(1, MAX_STEPS + 1):
        loss_logits = logits + features @ weights.T
        probabilities = np.exp(loss_logits - loss_logits.max(axis=1, keepdims=True))
        probabilities /= probabilities.sum(axis=1, keepdims=True)
        gradient = (probabilities - labels).T @ features / n + 0.00015 * weights
        m = 0.9 * m + 0.1 * gradient
        v = 0.999 * v + 0.001 * gradient ** 2
        weights -= 0.045 * (m / (1 - 0.9**step)) / (np.sqrt(v / (1 - 0.999**step)) + 1e-8)
    peak = np.max(np.abs(features @ weights.T))
    weights *= min(1., 3.0 / max(peak, 1e-9))
    if not np.isfinite(weights).all() or not np.any(weights):
        raise ValueError("No valid change in adapter weights")
    return a.astype(np.float32), weights.astype(np.float32)


def write_adapter(destination, active, a, b, vocab):
    import gguf
    rank = a.shape[0]
    full_b = np.zeros((vocab, rank), dtype=np.float32)
    full_b[active] = b
    writer = gguf.GGUFWriter(destination, "qwen3vl")
    writer.add_type(gguf.GGUFType.ADAPTER)
    writer.add_string(gguf.Keys.Adapter.TYPE, "lora")
    writer.add_float32(gguf.Keys.Adapter.LORA_ALPHA, float(rank))
    writer.add_name("ADIS tool selection")
    writer.add_tensor("output.weight.lora_a", np.ascontiguousarray(a))
    writer.add_tensor("output.weight.lora_b", full_b)
    writer.write_header_to_file()
    writer.write_kv_data_to_file()
    writer.write_tensors_to_file()
    writer.close()
    reader = gguf.GGUFReader(str(destination))
    expected = {"output.weight.lora_a": a, "output.weight.lora_b": full_b}
    if len(reader.tensors) != 2 or not all(
            t.name in expected and np.array_equal(t.data, expected[t.name]) for t in reader.tensors):
        raise ValueError("GGUF adapter did not pass read-back")


def optimize(model, features, destination):
    x, tokens, targets = features
    train = np.array([row["split"] == "train" for row in rows()])
    if (len(train) != len(x) or not np.isfinite(x).all() or np.any(targets < 0)
            or not np.all((tokens == targets[:, None]).sum(axis=1) == 1)):
        raise ValueError("Training data do not match tool choices")
    active = np.unique(tokens[train][tokens[train] >= 0])
    head, vocab = output_weights(model, active)
    mask = (active[None, None, :] == tokens[:, :, None]).any(axis=1)
    target_index = np.searchsorted(active, targets)
    if np.any(target_index >= len(active)) or not np.array_equal(active[target_index], targets):
        raise ValueError("Unseen tool branch")
    logits = np.where(mask, x @ head.T, -np.inf)
    a, b = fit(x[train], logits[train], target_index[train])
    delta = (x @ a.T) @ b.T
    new_logits = logits + delta
    base_hits, base_loss = task_scores(logits[~train], target_index[~train])
    new_hits, new_loss = task_scores(new_logits[~train], target_index[~train])
    base_train = task_scores(logits[train], target_index[train])[1]
    new_train = task_scores(new_logits[train], target_index[train])[1]
    write_adapter(destination, active, a, b, vocab)
    return dict(recipe=RECIPE, trainCases=int(train.sum()), testCases=int((~train).sum()),
                optimizerSteps=MAX_STEPS, rank=len(a), trainableParameters=b.size,
                trainedTensor="output.weight", vocabularyRows=len(active),
                baselineTrainLoss=base_train, candidateTrainLoss=new_train,
                baselineCorrect=base_hits, candidateCorrect=new_hits,
                baselineEvaluationLoss=base_loss, candidateEvaluationLoss=new_loss,
                maxLogitChange=float(np.abs(delta).max()),
                heldOutPassed=bool(new_train < base_train and new_hits >= base_hits
                                   and new_loss < base_loss and np.abs(delta).max() <= 4.0))


def check_tools(endpoint, key, *, scale=None, progress=print):
    """Ask the actual server to decode complete tool names. Do not execute them."""
    outcomes = []
    for row in rows():
        if row["split"] != "test":
            continue
        schema = dict(type="object", properties={"name": dict(type="string", enum=list(row["options"]))},
                      required=["name"], additionalProperties=False)
        extra = {} if scale is None else {"lora": [dict(id=0, scale=scale)]}
        value = query(endpoint, key, "v1/chat/completions", messages=messages(row),
                      response_format={"type": "json_schema", "json_schema": {"name": "adis_response", "schema": schema}},
                      temperature=0, max_tokens=40, **extra)
        choice = value["choices"][0]
        if choice["finish_reason"] != "stop":
            raise ValueError("Incomplete tool-selection comparison")
        answer = json.loads(choice["message"]["content"])
        if set(answer) != {"name"} or answer["name"] not in row["options"]:
            raise ValueError("Tool-selection comparison received an invalid tool")
        outcomes.append({"expected": row["name"], "received": answer["name"],
                         "passed": answer["name"] == row["name"]})
        if len(outcomes) % 10 == 0:
            progress("Werkzeugtests " + str(len(outcomes)))
    return outcomes
