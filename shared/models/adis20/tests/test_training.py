from __future__ import annotations
import copy
import importlib.util
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from architecture import (GIB, TARGET, TINY, ResourceError, guard_full_training,
                          load_config, memory_plan, parameter_count, verify_meta)
from dataset import (DatasetError, check_arguments, check_schema, image_path,
                     load_jsonl, load_splits, strict_json, validate_record)
from make_demo_data import create
import train


def record():
    return {"id": "a", "split": "train", "provenance": {
        "source_kind": "authored", "source_id": "test", "license": "CC0-1.0", "training_allowed": True},
        "messages": [{"role": "user", "content": "Hi"}, {"role": "assistant", "content": "Hallo"}]}


class ArchitectureTests(unittest.TestCase):
    def test_exact_target_count(self):
        self.assertEqual(parameter_count(load_config(TARGET)), {
            "text": 89621061632, "vision": 303507456, "projector": 75513856, "total": 90000082944})

    def test_counts_scale_and_are_not_aliases(self):
        c = load_config(TINY)
        before = parameter_count(c)
        c["text_config"]["num_hidden_layers"] += 1
        self.assertGreater(parameter_count(c)["total"], before["total"])
        self.assertLess(before["total"], 1_000_000)

    def test_bias_change_invalidates_equations(self):
        c = load_config(TARGET)
        c["text_config"]["attention_bias"] = True
        with self.assertRaises(ValueError):
            parameter_count(c)

    def test_bad_image_token_refused(self):
        c = load_config(TARGET)
        c["image_token_index"] = c["text_config"]["vocab_size"]
        with self.assertRaises(ValueError):
            parameter_count(c)

    def test_bad_gqa_refused(self):
        c = load_config(TARGET)
        c["text_config"]["num_key_value_heads"] = 7
        with self.assertRaises(ValueError):
            parameter_count(c)

    def test_weight_and_adam_lower_bounds(self):
        p = memory_plan(load_config(TARGET))
        self.assertEqual(p["bf16_weights_bytes"], 180000165888)
        self.assertEqual(p["full_adamw_state_lower_bound_bytes"], 1440001327104)
        self.assertGreater(p["int4_weights_only_bytes"], 16*GIB)

    def test_laptop_refused_before_torch_import(self):
        with tempfile.TemporaryDirectory() as d:
            create(Path(d))
            args = train.parser().parse_args(["train-target", "--train", str(Path(d)/"train.jsonl"),
                "--eval", str(Path(d)/"eval.jsonl"), "--output", str(Path(d)/"output")])
            with patch("train.platform.system", return_value="Windows"), patch("train.gpu_memory", return_value=[6*GIB]), patch.dict(sys.modules, {"torch": None}):
                with self.assertRaises(ResourceError):
                    train.train(args, target=True)
            self.assertFalse((Path(d)/"output").exists())

    def test_cpu_does_not_make_90b_fit(self):
        with self.assertRaises(ResourceError):
            guard_full_training(load_config(TARGET), 6*GIB, cpu=True, ram_bytes=16*GIB)

    def test_tiny_guard_passes(self):
        self.assertEqual(guard_full_training(load_config(TINY), 0, cpu=True, ram_bytes=GIB)["parameters"],
                         parameter_count(load_config(TINY))["total"])


class DatasetTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)

    def tearDown(self):
        self.tmp.cleanup()

    def test_authored_text(self):
        self.assertEqual(validate_record(record(), self.root)["id"], "a")

    def test_missing_opt_in(self):
        r = record()
        del r["provenance"]["training_allowed"]
        with self.assertRaises(DatasetError):
            validate_record(r, self.root)

    def test_declined_opt_in(self):
        r = record()
        r["provenance"]["training_allowed"] = False
        with self.assertRaises(DatasetError):
            validate_record(r, self.root)

    def test_private_chat_needs_specific_consent(self):
        r = record()
        r["provenance"]["source_kind"] = "private_chat"
        with self.assertRaises(DatasetError):
            validate_record(r, self.root)
        r["provenance"].update(user_opt_in=True, consent_id="explicit-test-only")
        self.assertEqual(validate_record(r, self.root), r)

    def test_no_license_provenance_refused(self):
        r = record()
        del r["provenance"]["license"]
        with self.assertRaises(DatasetError):
            validate_record(r, self.root)

    def test_duplicate_json_keys(self):
        with self.assertRaises(DatasetError):
            strict_json('{"arguments":{},"arguments":[]}')

    def test_nonfinite_json(self):
        for value in ("NaN", "Infinity", "-Infinity", "1e999"):
            with self.assertRaises(DatasetError):
                strict_json('{"x":'+value+'}')

    def test_object_not_json_string_or_array(self):
        schema = {"type": "object", "properties": {"path": {"type": "string"}}, "required": ["path"]}
        check_arguments({"path": "x"}, schema)
        for invalid in ('{"path":"x"}', [], {"path": 1}, {}, {"path": "x", "extra": 1}):
            with self.assertRaises(DatasetError):
                check_arguments(invalid, schema)

    def test_boolean_is_not_integer(self):
        with self.assertRaises(DatasetError):
            check_arguments(True, {"type": "integer"})

    def test_unknown_schema_keyword_is_not_ignored(self):
        with self.assertRaises(DatasetError):
            check_schema({"type": "string", "pattern": "^x"})

    def test_nested_arrays_and_enums(self):
        schema = {"type": "array", "items": {"type": "string", "enum": ["a", "b"]}}
        check_arguments(["a", "b"], schema)
        with self.assertRaises(DatasetError):
            check_arguments(["c"], schema)

    def test_image_path_boundaries(self):
        create(self.root)
        self.assertTrue(image_path(self.root, "red.png").is_file())
        for name in ("../red.png", "https://example.test/private.png", "C:/Users/x.png", "a\\b.png", "/red.png"):
            with self.assertRaises(DatasetError):
                image_path(self.root, name)

    def test_images_and_tools_original_demo_validates(self):
        create(self.root)
        a, b = load_splits(self.root/"train.jsonl", self.root/"eval.jsonl")
        self.assertEqual((len(a), len(b)), (4, 3))
        self.assertEqual(a[2]["messages"][-1]["tool_calls"][0]["arguments"]["content"], "Hallo")

    def test_duplicate_ids(self):
        row = json.dumps(record())+"\n"
        (self.root/"a.jsonl").write_text(row+row)
        with self.assertRaises(DatasetError):
            load_jsonl(self.root/"a.jsonl")

    def test_train_eval_content_leakage(self):
        a, b = record(), record()
        b.update(id="b", split="eval")
        for name, row in (("train", a), ("eval", b)):
            (self.root/(name+".jsonl")).write_text(json.dumps(row)+"\n")
        with self.assertRaises(DatasetError):
            load_splits(self.root/"train.jsonl", self.root/"eval.jsonl")

    def test_image_alias_is_not_held_out(self):
        create(self.root)
        (self.root/"alias.png").write_bytes((self.root/"red.png").read_bytes())
        a, b = record(), record()
        a["messages"][0]["content"] = [{"type": "image", "path": "red.png"}, {"type": "text", "text": "Farbe?"}]
        b = copy.deepcopy(a)
        b.update(id="alias", split="eval")
        b["messages"][0]["content"][0]["path"] = "alias.png"
        for name, row in (("a", a), ("b", b)):
            (self.root/(name+".jsonl")).write_text(json.dumps(row)+"\n")
        with self.assertRaises(DatasetError):
            load_splits(self.root/"a.jsonl", self.root/"b.jsonl")

    def test_bad_discriminator_types_report_dataset_error(self):
        for field in ("role",):
            r = record()
            r["messages"][0][field] = []
            with self.assertRaises(DatasetError):
                validate_record(r, self.root)
        r = record()
        r["split"] = {}
        with self.assertRaises(DatasetError):
            validate_record(r, self.root)

    def test_undefined_tool(self):
        r = record()
        r["messages"][-1]["tool_calls"] = [{"id": "c", "name": "missing", "arguments": {}}]
        with self.assertRaises(DatasetError):
            validate_record(r, self.root)

    def test_orphan_tool_result(self):
        r = record()
        r["messages"].insert(1, {"role": "tool", "tool_call_id": "missing", "content": "secret"})
        with self.assertRaises(DatasetError):
            validate_record(r, self.root)

    def test_empty_target(self):
        r = record()
        r["messages"][-1]["content"] = ""
        with self.assertRaises(DatasetError):
            validate_record(r, self.root)

    def test_no_new_default_cloud_download(self):
        args = train.parser().parse_args(["train-pilot", "--train", "a", "--eval", "b", "--output", "c"])
        self.assertFalse(args.allow_download)
        self.assertEqual(args.max_length, 256)

    def test_nonempty_output_not_overwritten(self):
        (self.root/"important").write_text("keep")
        with self.assertRaises(ValueError):
            train.new_output(str(self.root))
        self.assertEqual((self.root/"important").read_text(), "keep")


@unittest.skipUnless(importlib.util.find_spec("torch") and importlib.util.find_spec("transformers"), "training dependencies not installed")
class TorchIntegrationTests(unittest.TestCase):
    def test_tiny_meta_matches_formula(self):
        self.assertEqual(verify_meta(load_config(TINY))["parameters"], parameter_count(load_config(TINY))["total"])

    def test_real_visual_optimizer_and_checkpoint_round_trip(self):
        with tempfile.TemporaryDirectory() as d:
            args = train.parser().parse_args(["smoke", "--output", str(Path(d)/"out"), "--steps", "2"])
            report = train.smoke(args)
            self.assertEqual(report["optimizer_steps"], 2)
            self.assertNotEqual(report["before_sha256"], report["after_sha256"])
            self.assertTrue(report["checkpoint_reloaded_equal"])
            self.assertGreater(report["visual_gradient_norm"], 0)


if __name__ == "__main__":
    unittest.main()
