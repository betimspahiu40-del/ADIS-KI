"""Export only reproducible public pilot metrics, never raw chat/dataset records."""
from __future__ import annotations
import argparse
import json
from pathlib import Path
from train import HERE, PILOT, PILOT_REVISION, sha256, verified_adapter, write_json


def report(adapter: Path, output: Path, merged: Path | None = None):
    adapter = adapter.resolve()
    # Public reports contain only a repository-relative private-artifact pointer.
    if not adapter.is_relative_to(HERE):
        raise ValueError("Report artifact must be under models/adis20")
    source = verified_adapter(adapter)
    if (source["dataset"]["train_sha256"] != "7b367f0796ad563ae4e4c7e21e2878380f688e890a2d9fd666cc1dbb2ce726d8"
            or source["dataset"]["eval_sha256"] != "866367ac94c82cffe22df7a0a7e7cba5d848b5d8c5c2997abc85ae6906e62d90"):
        raise ValueError("This public demonstration report accepts only the original CC0 fixture corpus")
    evaluation = json.loads((adapter / "evaluation.json").read_text(encoding="utf-8"))
    tool_cases = [x for x in evaluation["predictions"] if "tool_schema_valid" in x]
    data = {
        "id": "adis20-pilot-05b", "name": "Adis20-Pilot-0.5B",
        "status": "trained-pilot-adapter", "trained": True, "ownAdapter": True,
        "pilotOnly": True, "newFullWeightsTrained": False, "baseWeightsPretrained": True,
        "architecture": "idefics3", "baseModel": PILOT, "baseRevision": PILOT_REVISION,
        "baseLicense": "Apache-2.0", "checkpointPath": adapter.relative_to(HERE).as_posix(),
        "optimizerSteps": source["optimizer_steps"], "trainableParameters": source["trainable_parameters"],
        "visionFrozen": source["vision_frozen"], "seed": source["seed"],
        "trainLoss": source["train_metrics"]["train_loss"],
        "heldOutLoss": source["eval_metrics"]["eval_loss"],
        "generationEvaluation": {"records": evaluation["records"],
            "meanRecordLoss": evaluation["mean_record_loss"], "perplexity": evaluation["perplexity"],
            "toolSchemaCases": len(tool_cases),
            "toolSchemaValidCases": sum(x["tool_schema_valid"] for x in tool_cases),
            "imageColorSmoke": "one held-out blue square was described as blue; no broad vision benchmark"},
        "beforeWeightSha256": source["before_sha256"], "afterWeightSha256": source["after_sha256"],
        "adapterSha256": source["adapter_sha256"],
        "trainingManifestSha256": sha256(adapter / "training_manifest.json"),
        "evaluationSha256": sha256(adapter / "evaluation.json"),
        "compute": source["compute"], "versions": source["versions"],
        "dataset": {**source["dataset"], "license": "CC0-1.0", "purpose": "seven original plumbing examples only"},
        "runtimeCompatibility": {"transformers": True, "ollama": False,
            "selectableAsAgent": False, "reason": "Idefics3 export; no verified Ollama GGUF, and held-out tool JSON failed"},
        "limitations": ["Not the untrained Adis20-90B OSS target", "Not a fully pretrained new model",
            "Four training records and three held-out examples demonstrate a real learning pipeline only",
            "Held-out native tool response did not satisfy the tool JSON schema",
            "No benchmark or superiority claim; not enabled as an agent"]
    }
    if merged is not None:
        merged = merged.resolve()
        if not merged.is_relative_to(HERE):
            raise ValueError("Merged artifact must be under models/adis20")
        m = json.loads((merged / "training_manifest.json").read_text(encoding="utf-8"))
        if m["parent_manifest_sha256"] != data["trainingManifestSha256"]:
            raise ValueError("Merged export does not match trained adapter manifest")
        for name, expected in m["weights"].items():
            if Path(name).name != name or sha256(merged / name) != expected:
                raise ValueError("Merged weights changed")
        data["mergedCheckpointPath"] = merged.relative_to(HERE).as_posix()
        data["mergedWeightsSha256"] = m["weights"]
    output.parent.mkdir(parents=True, exist_ok=True)
    write_json(output, data)
    return data


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--adapter", required=True, type=Path)
    p.add_argument("--output", required=True, type=Path)
    p.add_argument("--merged", type=Path)
    args = p.parse_args()
    result = report(args.adapter, args.output, args.merged)
    print(json.dumps({"status": "public-metrics-exported", "optimizerSteps": result["optimizerSteps"],
                      "ownAdapter": result["ownAdapter"], "pilotOnly": result["pilotOnly"]}))
