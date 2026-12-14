"""Validation and retry-contract tests; no model weights or ML runtime needed."""
import dataclasses
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

import worker


class WorkerContractTests(unittest.TestCase):
    def request(self, **changes):
        return {"kind": "image", "prompt": "Ein Bergsee", "seed": 17,
                "cacheDir": str(Path(tempfile.gettempdir()).resolve() / "adis-model-test-cache"), **changes}

    def test_defaults_are_frozen_and_round_trip(self):
        job = worker.validate_job(self.request())
        self.assertEqual((job.width, job.height, job.steps, job.seed), (512, 512, 20, 17))
        self.assertEqual(worker.validate_job(job.to_request()), job)
        with self.assertRaises(dataclasses.FrozenInstanceError):
            job.seed = 19

    def test_rejects_non_objects_unknown_fields_and_arbitrary_models(self):
        invalid = [None, [], "prompt", self.request(kind={}), self.request(command="whoami"),
                   self.request(modelId="someone/remote-code"), self.request(revision="main")]
        for request in invalid:
            with self.subTest(request=request), self.assertRaises(worker.JobError):
                worker.validate_job(request)

    def test_physical_bounds_and_types_are_enforced(self):
        invalid = [self.request(width=2048), self.request(height=511), self.request(seed=True),
                   self.request(seed=-1), self.request(steps=10000), self.request(device="cuda:99"),
                   self.request(kind="video", frames=400), self.request(kind="video", width=1024),
                   self.request(kind="audio", durationSeconds=float("nan")),
                   self.request(kind="audio", durationSeconds=3600), self.request(cacheDir="relative/cache"),
                   self.request(cacheDir=0), self.request(kind="audio", durationSeconds=2 ** 4096),
                   self.request(prompt=""), self.request(prompt="x" * 12001)]
        for request in invalid:
            with self.subTest(request=request), self.assertRaises(worker.JobError):
                worker.validate_job(request)

    def test_prompt_is_plain_data(self):
        prompt = "$(Remove-Item C:\\*)\n<script>hello</script>; & echo test"
        self.assertEqual(worker.validate_job(self.request(prompt=prompt)).prompt, prompt)

    def test_ten_seconds_are_new_overlapping_temporal_windows_not_a_loop(self):
        windows=list(worker.temporal_windows(40))
        self.assertEqual(windows,[(0,16),(12,16),(24,16)])
        coverage=set()
        for start,count in windows:
            self.assertLessEqual(count,16)
            coverage.update(range(start,start+count))
        self.assertEqual(coverage,set(range(40)))
        self.assertEqual(list(worker.temporal_windows(8)),[(0,8)])

    def test_upscaled_resolution_never_changes_native_dimensions(self):
        job=worker.validate_job(self.request(width=512,height=288,outputWidth=3840,outputHeight=2160))
        self.assertEqual((job.width,job.height,job.output_width,job.output_height),(512,288,3840,2160))
        self.assertEqual(worker.validate_job(job.to_request()),job)
        for value in [True,4097,100000]:
            with self.assertRaises(worker.JobError):worker.validate_job(self.request(outputWidth=value))

    def test_cpu_ram_preflight_uses_physical_available_memory(self):
        job = worker.validate_job(self.request(kind="video"))
        with self.assertRaisesRegex(worker.JobError, "nicht verkleinert"):
            worker.preflight_ram(job, "cpu", available=9 * worker.GIB)
        worker.preflight_ram(job, "cpu", available=11 * worker.GIB)

    def test_pndm_warmup_does_not_report_more_than_one_hundred_percent(self):
        progress = worker.inference_progress(step=20, requested_steps=20, evaluations=21)
        self.assertEqual((progress["completed"], progress["total"], progress["percent"]), (21, 21, 100.0))
        self.assertEqual(progress["requestedSteps"], 20)

    def test_only_real_cuda_oom_gets_one_unchanged_cpu_retry(self):
        job = worker.validate_job(self.request(kind="video", frames=8))
        attempts = []
        events = []

        def runner(received, output, device, event):
            attempts.append((received, device))
            if len(attempts) == 1:
                return worker.AttemptOutcome(error={"code": "cuda_out_of_memory", "message": "oom"})
            return worker.AttemptOutcome(result={"actualDevice": "cpu", "seed": received.seed})

        result = worker.run_with_fallback(job, Path(tempfile.gettempdir()), runner, events.append)
        self.assertEqual([device for _, device in attempts], ["auto", "cpu"])
        self.assertIs(attempts[0][0], attempts[1][0])
        self.assertTrue(result["fallback"])
        self.assertEqual(result["seed"], 17)
        self.assertEqual(events[0]["reason"], "cuda_out_of_memory")

    def test_general_errors_are_not_hidden_by_retry(self):
        job = worker.validate_job(self.request())
        attempts = []

        def runner(*args):
            attempts.append(args)
            return worker.AttemptOutcome(error={"code": "model_not_cached", "message": "missing"})

        with self.assertRaisesRegex(worker.JobError, "missing"):
            worker.run_with_fallback(job, Path(tempfile.gettempdir()), runner, lambda event: None)
        self.assertEqual(len(attempts), 1)

    def test_cpu_failure_does_not_loop_or_change_dimensions(self):
        job = worker.validate_job(self.request(kind="video"))
        attempts = []

        def runner(received, output, device, event):
            attempts.append((received.width, received.height, received.frames, device))
            code = "cuda_out_of_memory" if device == "auto" else "insufficient_cpu_ram"
            return worker.AttemptOutcome(error={"code": code, "message": code})

        with self.assertRaisesRegex(worker.JobError, "insufficient_cpu_ram"):
            worker.run_with_fallback(job, Path(tempfile.gettempdir()), runner, lambda event: None)
        self.assertEqual(attempts, [(576, 320, 8, "auto"), (576, 320, 8, "cpu")])

    def test_explicit_cpu_never_retries(self):
        job = worker.validate_job(self.request(device="cpu"))
        attempts = []

        def runner(*args):
            attempts.append(args)
            return worker.AttemptOutcome(error={"code": "cuda_out_of_memory", "message": "unexpected"})

        with self.assertRaises(worker.JobError):
            worker.run_with_fallback(job, Path(tempfile.gettempdir()), runner, lambda event: None)
        self.assertEqual(len(attempts), 1)

    def test_existing_output_files_are_preserved(self):
        with tempfile.TemporaryDirectory(prefix="adis-generation-contract-") as directory:
            target = Path(directory) / "job"
            target.mkdir()
            original = target / "keep.txt"
            original.write_text("keep", encoding="utf-8")
            with self.assertRaises(worker.JobError):
                worker.reserve_output(str(target))
            self.assertEqual(original.read_text(encoding="utf-8"), "keep")
            self.assertEqual(worker.reserve_output(str(Path(directory) / "new-job")).name, "new-job")

    def test_torch_loader_cannot_enable_unsafe_pickle(self):
        calls = []

        class FakeTorch:
            @staticmethod
            def load(*args, **kwargs):
                calls.append(kwargs)
                return {}

        worker.restrict_torch_loading(FakeTorch)
        FakeTorch.load("weights.bin")
        self.assertTrue(calls[0]["weights_only"])
        with self.assertRaises(worker.JobError):
            FakeTorch.load("weights.bin", weights_only=False)

    def test_cli_rejects_invalid_job_with_machine_readable_error(self):
        with tempfile.TemporaryDirectory(prefix="adis-generation-cli-") as directory:
            private_job = Path(directory) / "private.json"
            private_job.write_text(json.dumps(self.request(modelId="unapproved/model")), encoding="utf-8")
            output = Path(directory) / "output"
            result = subprocess.run([sys.executable, worker.__file__, "--job", str(private_job), "--output", str(output)],
                                    capture_output=True, text=True, encoding="utf-8", check=False)
            self.assertNotEqual(result.returncode, 0)
            event = json.loads(result.stdout)
            self.assertEqual((event["type"], event["code"]), ("error", "model_not_allowed"))
            self.assertFalse(output.exists())


if __name__ == "__main__":
    unittest.main()
