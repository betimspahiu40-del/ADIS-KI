from pathlib import Path
from datetime import datetime, timezone
import subprocess
import tempfile
import unittest
from unittest.mock import patch

from data import add_maintenance_examples
from maintenance import read, train_candidate, training_capacity, write, current_adapter, current_week, no_regression, small_candidate
from train import digest, score


class MaintenanceTests(unittest.TestCase):
    def test_second_launch_keeps_same_weeks_approved_adapter(self):
        from light_training import signature
        with tempfile.TemporaryDirectory() as folder:
            model_hash = "a" * 64
            previous = dict(run="first", curriculum=signature(model_hash, 2), week=2,
                            testCases=34, baselineCorrect=33, candidateCorrect=34)
            with patch("maintenance.current_week", return_value=2), \
                    patch("maintenance.current_adapter", return_value=previous), \
                    patch("light_training.extract") as extractor:
                status = small_candidate(Path(folder) / "second", [], model_hash)
            self.assertEqual(status["training"], "candidate-already-evaluated")
            self.assertEqual(status["previousCandidate"], "first")
            extractor.assert_not_called()

    def test_week_and_holdout_are_independent(self):
        from tool_curriculum import rows
        self.assertEqual(current_week(datetime(2026,12,22,tzinfo=timezone.utc)), 0)
        self.assertEqual(current_week(datetime(2026,12,26,tzinfo=timezone.utc)), 1)
        held = [r for r in rows() if r["split"] == "test"]
        self.assertEqual(len(held), 34)
        for i in range(8):
            dataset = list(rows(i))
            self.assertEqual(len(dataset), 136)
            self.assertEqual(len(set(r["question"] for r in dataset)), len(dataset))
            self.assertEqual([r for r in dataset if r["split"] == "test"], held)
            self.assertTrue(all(r["name"] in r["options"] for r in dataset))
        self.assertNotEqual(list(rows(0)), list(rows(1)))

    def test_one_lost_prior_tool_case_prevents_approval_even_if_another_is_fixed(self):
        good = {"expected":"read", "passed":True}
        bad = {"expected":"read","passed":False}
        self.assertTrue(no_regression([good,bad], [good,good]))
        self.assertFalse(no_regression([good,bad], [bad,good]))
        self.assertFalse(no_regression([good], []))
        self.assertFalse(no_regression([], []))

    def test_adapter_receipt_must_match_local_model_and_file(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            run = root / "20261222-000000-00aa00aa"
            run.mkdir()
            f = run / "tool-adapter.gguf"
            f.write_bytes(b"GGUF fixture")
            receipt = {"modelSha256":"a"*64,"adapterSha256":digest(f),"run":run.name,"approved":True,
                       "candidateEvaluationLoss":0.2,"candidateCorrect":34,"baselineCorrect":33,
                       "decodedBefore":33,"decodedAfter":34,"training":"adapter-approved","testCases":34,
                       "candidateSmokeTests":6,"heldOutPassed":True, "optimizerSteps":120, "week":0,
                       "recipe":"adis-tool-projection-v1","trainedTensor":"output.weight","curriculum":"b"*64}
            index = root/"active-tool-adapter.json"
            write(index,receipt)
            self.assertEqual(current_adapter(root, "a"*64),receipt)
            self.assertIsNone(current_adapter(root, "c"*64))
            write(index,{**receipt, "run":"../broken"})
            self.assertIsNone(current_adapter(root,"a"*64))
            write(index,receipt)
            f.write_bytes(b"GGUF changed")
            self.assertIsNone(current_adapter(root,"a"*64))

    def test_fitting_updates_selected_logits_without_reading_test_labels(self):
        import numpy as np
        from light_training import fit, task_scores
        x = np.array([[1.,0.,1.],[0.,1.,1.],[1.,0.,1.2],[0.,1.,1.2]])
        y = np.array([0,1,0,1])
        before = np.zeros((4,2))
        a,b = fit(x,before,y)
        self.assertLess(task_scores(before + x @ a.T @ b.T,y)[1],task_scores(before,y)[1])
        with self.assertRaises(ValueError):
            fit(x * np.nan,before,y)

    def test_laptop_cannot_start_the_14_gib_recipe(self):
        response = subprocess.CompletedProcess("nvidia-smi", 0, stdout="0, 6141, 4790\n")
        with patch("maintenance.subprocess.run", return_value=response):
            self.assertEqual(training_capacity(), ("insufficient-vram", None, 6141))

    def test_only_a_supported_available_gpu_and_runtime_enable_training(self):
        response = subprocess.CompletedProcess("nvidia-smi", 0, stdout="0, 24576, 6144\n1, 16384, 15000\n")
        with patch("maintenance.subprocess.run", return_value=response), patch("maintenance.importlib.util.find_spec", return_value=None):
            self.assertEqual(training_capacity(), ("training-runtime-missing", None, 24576))
        with patch("maintenance.subprocess.run", return_value=response), patch("maintenance.importlib.util.find_spec", return_value=True):
            self.assertEqual(training_capacity(), ("ready", 1, 24576))

    def test_authored_maintenance_cases_have_distinct_ids_and_validate(self):
        source = Path(__file__).with_name("tool_schemas.json")
        schemas = {row["function"]["name"]: row["function"]["parameters"] for row in read(source)}
        rows = {"train": [], "eval": []}
        add_maintenance_examples(rows, "fixture", schemas)
        self.assertEqual({name: len(split) for name, split in rows.items()}, {"train": 8, "eval": 4})
        train_ids = {row["id"] for row in rows["train"]}
        self.assertFalse(train_ids.intersection(row["id"] for row in rows["eval"]))
        for row in rows["train"] + rows["eval"]:
            self.assertFalse(row["provenance"]["personal_files_used"])
            self.assertTrue(score(row, row["messages"][-1]["content"], schemas)["passed"])

    def test_candidate_receipt_preserves_live_adapter_and_prevents_repeated_training(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            adapter = root / "adapter_model.safetensors"
            adapter.write_bytes(b"fixture of deployed weights")
            active = digest(adapter)
            manifest = {"adapterSha256": active, "trainDatasetSha256": "old"}
            run = root / "run"
            run.mkdir()
            candidate = run / "candidate" / "adapter" / adapter.name
            dataset = {"trainSha256": "new-train", "evalSha256": "new-eval"}

            def trainer(arguments, **kwargs):
                self.assertIn("--offline", arguments)
                self.assertIn("--adapter-only", arguments)
                candidate.parent.mkdir(parents=True)
                candidate.write_bytes(b"fixture of different trained weights")
                write(candidate.parent.parent / "training_manifest.json",
                      {"optimizerSteps": 256, "initialAdapterSha256": active, "adapterSha256": digest(candidate),
                       "domainQualityGatePassed": False, "baselineEvalLoss": 0.1, "afterEvalLoss": 0.2})

            with patch("maintenance.build", return_value=dataset), patch("maintenance.subprocess.run", side_effect=trainer) as invoked:
                status = train_candidate(run, adapter, manifest, 0)
                self.assertEqual(status["training"], "candidate-quality-gate-failed")
                self.assertEqual(train_candidate(run, adapter, manifest, 0)["training"], "candidate-already-evaluated")
                self.assertEqual(invoked.call_count, 1)
            self.assertEqual(digest(adapter), active)


if __name__ == "__main__":
    unittest.main()
