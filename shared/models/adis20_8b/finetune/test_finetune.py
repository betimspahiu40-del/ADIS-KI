"""Offline validation: never loads model weights or connects to a service."""
import json
from pathlib import Path
import tempfile
import unittest
from data import build, validate
from train import score


class FineTuneDataTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory()
        cls.root = Path(cls.temp.name) / "data"
        cls.manifest = build(cls.root)
        cls.splits = {split: [json.loads(line) for line in (cls.root / (split + ".jsonl")).read_text(encoding="utf-8").splitlines()] for split in ("train", "eval")}
        definitions = json.loads(Path(__file__).with_name("tool_schemas.json").read_text(encoding="utf-8-sig"))
        cls.schemas = {x["function"]["name"]: x["function"]["parameters"] for x in definitions}

    @classmethod
    def tearDownClass(cls):
        cls.temp.cleanup()

    def test_split_and_provenance(self):
        self.assertEqual([len(self.splits[x]) for x in ("train", "eval")], [448, 64])
        self.assertFalse({r["id"] for r in self.splits["train"]} & {r["id"] for r in self.splits["eval"]})
        self.assertEqual(self.manifest["realPythonFixtureChecks"], 128)
        for rows in self.splits.values():
            for row in rows:
                self.assertTrue(row["provenance"]["training_allowed"])
                self.assertFalse(row["provenance"]["personal_files_used"])

    def test_authored_targets_pass_actual_schemas_and_code(self):
        for rows in self.splits.values():
            for row in rows:
                self.assertIsNot(score(row, row["messages"][-1]["content"], self.schemas)["passed"], False, row["id"])

    def test_malformed_call_and_unsafe_generated_code_fail(self):
        row = self.splits["eval"][0]
        self.assertFalse(score(row, '<tool_call>{"name":"files_create","arguments":[]}</tool_call>', self.schemas)["passed"])
        row = next(r for r in self.splits["eval"] if r["family"] == 4)
        self.assertFalse(score(row, '```python\nimport os\nos.remove("private")\n```', self.schemas)["passed"])


if __name__ == "__main__":
    unittest.main()
