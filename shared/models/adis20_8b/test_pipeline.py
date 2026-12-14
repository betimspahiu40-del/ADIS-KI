"""Offline integration checks; no real 8B tensors or pretrained downloads."""
import json
from pathlib import Path
import tempfile
import unittest
import pipeline
from architecture import ResourceError, guard_full_training, load_config, parameter_count
from make_demo_data import create
from dataset import load_splits
import train


class OwnPipelineTests(unittest.TestCase):
    def test_8b_shapes_and_memory_guard(self):
        cfg = load_config(pipeline.CONFIG)
        self.assertEqual(parameter_count(cfg)["total"], 7999805440)
        with self.assertRaises(ResourceError):
            guard_full_training(cfg, 6 * 1024**3)

    def test_no_borrowed_tokenizer_for_8b(self):
        with self.assertRaisesRegex(ValueError, "own locally trained tokenizer"):
            train.load_processor(target_config=load_config(pipeline.CONFIG))

    def test_own_tokenizer_text_image_tool_and_tamper(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            create(root / "data")
            path, out = root / "data/train.jsonl", root / "own-tokenizer"
            result = pipeline.tokenizer(path, out)
            self.assertFalse(result["pretrained_tokenizer_used"])
            self.assertFalse(result["model_weights_trained"])
            pipeline.verified_tokenizer(out, path)
            args = train.parser().parse_args(["train-target", "--config", str(pipeline.CONFIG),
                "--tokenizer", str(out), "--train", str(path), "--eval", str(root / "data/eval.jsonl"),
                "--output", str(root / "must-not-allocate")])
            with self.assertRaises(ResourceError):
                train.train(args, target=True)
            self.assertFalse((root / "must-not-allocate").exists())
            processor = train.load_processor(target_config=load_config(pipeline.CONFIG), tokenizer_path=out)
            records, _ = load_splits(path, root / "data/eval.jsonl")
            for record in records:
                batch = train.encode_record(processor, record, path.parent, 8192)
                self.assertTrue((batch["labels"] != -100).any())
                if record["id"] == "train-image":
                    self.assertEqual(int((batch["input_ids"] == 3).sum()), 576)
                    self.assertIn("pixel_values", batch)
            # Evaluation mutations cannot change the tokenizer training result.
            first = (out / "tokenizer.json").read_bytes()
            (root / "data/eval.jsonl").write_text("not training data", encoding="utf-8")
            pipeline.tokenizer(path, root / "other-tokenizer")
            self.assertEqual(first, (root / "other-tokenizer/tokenizer.json").read_bytes())
            data = json.loads(path.read_text(encoding="utf-8").splitlines()[0])
            data["messages"][0]["content"] += " changed"
            path.write_text(json.dumps(data) + "\n", encoding="utf-8")
            with self.assertRaises(ValueError):
                pipeline.verified_tokenizer(out, path)


if __name__ == "__main__":
    unittest.main()
