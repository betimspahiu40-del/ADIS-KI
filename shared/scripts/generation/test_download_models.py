import hashlib
from pathlib import Path
import tempfile
import unittest
import download_models
import worker


class DownloadIntegrityTests(unittest.TestCase):
    def test_required_files_include_safe_formats_without_duplicate_checkpoints(self):
        self.assertIn("safety_checker/model.fp16.safetensors", download_models.REQUIRED_FILES["image"])
        self.assertIn("vocoder/model.safetensors", download_models.REQUIRED_FILES["audio"])
        self.assertFalse(any("zs2_576w" in name for name in download_models.REQUIRED_FILES["video"]))
        for paths in download_models.REQUIRED_FILES.values():
            self.assertEqual(len(paths), len(set(paths)))
            self.assertFalse(any(name.startswith("/") or ".." in Path(name).parts for name in paths))

    def test_actual_sha256_is_checked_against_lfs_metadata(self):
        with tempfile.TemporaryDirectory(prefix="adis-download-hash-") as directory:
            path = Path(directory) / "weights"
            path.write_bytes(b"actual bytes")
            metadata = {"size": 12, "lfs": {"sha256": hashlib.sha256(b"actual bytes").hexdigest()}}
            result = download_models.verified_file(path, metadata, "unet/weights.bin")
            self.assertTrue(result["verified"])
            metadata["lfs"]["sha256"] = "0" * 64
            with self.assertRaises(worker.JobError):
                download_models.verified_file(path, metadata, "unet/weights.bin")

    def test_small_config_uses_git_blob_and_size_check(self):
        with tempfile.TemporaryDirectory(prefix="adis-download-config-") as directory:
            path = Path(directory) / "config.json"
            data = b"{}"
            path.write_bytes(data)
            metadata = {"size": 2, "blob_id": hashlib.sha1(b"blob 2\0" + data).hexdigest()}
            self.assertTrue(download_models.verified_file(path, metadata, "config.json")["verified"])
            metadata["size"] = 3
            with self.assertRaises(worker.JobError):
                download_models.verified_file(path, metadata, "config.json")

    def test_live_download_lock_blocks_second_process(self):
        with tempfile.TemporaryDirectory(prefix="adis-download-lock-") as directory:
            lock_path = Path(directory) / ".download.lock"
            with download_models.DownloadLock(lock_path):
                with self.assertRaisesRegex(worker.JobError, "bereits"):
                    with download_models.DownloadLock(lock_path):
                        self.fail("A duplicate download lock was acquired")
            self.assertFalse(lock_path.exists())


if __name__ == "__main__":
    unittest.main()
