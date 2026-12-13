import hashlib
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch

from upload_android_release import publication_needed, read_manifest, upload, verify_package


class AndroidUploadTests(unittest.TestCase):
    def setUp(self):
        self.info = dict(versionCode=59, versionName="0.10.29", sha256="a" * 64)

    def test_missing_or_stale_cloud_needs_publication(self):
        self.assertTrue(publication_needed(self.info, None))
        self.assertTrue(publication_needed(self.info, dict(self.info, versionCode=57)))

    def test_same_or_newer_cloud_is_preserved(self):
        self.assertFalse(publication_needed(self.info, self.info.copy()))
        self.assertFalse(publication_needed(self.info, dict(self.info, versionCode=60)))

    def test_same_version_cannot_be_replaced(self):
        for field, value in (("sha256", "b" * 64), ("versionName", "0.10.30")):
            with self.assertRaises(ValueError):
                publication_needed(self.info, dict(self.info, **{field: value}))

    def test_corrupted_apk_is_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "app.apk"
            path.write_bytes(b"signed APK fixture")
            info = dict(self.info, sha256=hashlib.sha256(path.read_bytes()).hexdigest())
            verify_package(path, info)
            path.write_bytes(b"corrupted")
            with self.assertRaises(ValueError):
                verify_package(path, info)

    def test_invalid_manifest_is_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "update.json"
            path.write_text(json.dumps(self.info), encoding="utf-8")
            self.assertEqual(self.info, read_manifest(Path(directory)))
            for field, value in (("versionName", "../other"), ("versionCode", True), ("sha256", "invalid")):
                path.write_text(json.dumps(dict(self.info, **{field: value})), encoding="utf-8")
                with self.assertRaises(ValueError):
                    read_manifest(Path(directory))

    @patch("upload_android_release.time.sleep")
    @patch("upload_android_release.subprocess.Popen")
    def test_failed_connection_is_retried(self, popen, _sleep):
        popen.side_effect = [Mock(returncode=1, poll=Mock(return_value=1)),
                             Mock(returncode=0, poll=Mock(return_value=0))]
        with tempfile.TemporaryDirectory() as directory:
            archive = Path(directory) / "release.tar"
            archive.write_bytes(b"archive")
            upload(archive, Path("key"), Path("hosts"))
        self.assertEqual(2, popen.call_count)

    def test_continuous_progress_survives_the_previous_fifteen_minute_limit(self):
        elapsed = 0
        process = Mock(returncode=0)

        def start(_command, *, stdin, **_options):
            def advance_transfer():
                nonlocal elapsed
                elapsed += 100
                return None if stdin.read(1) else 0
            process.poll.side_effect = advance_transfer
            return process

        with tempfile.TemporaryDirectory() as directory:
            archive = Path(directory) / "release.tar"
            archive.write_bytes(bytes(12))
            with patch("upload_android_release.subprocess.Popen", side_effect=start), \
                 patch("upload_android_release.time.monotonic", side_effect=lambda: elapsed), \
                 patch("upload_android_release.time.sleep"):
                upload(archive, Path("key"), Path("hosts"))
        self.assertGreater(elapsed, 900)
        process.kill.assert_not_called()

    def test_exhausted_total_budget_prevents_another_attempt(self):
        process = Mock(returncode=None)
        process.poll.side_effect = lambda: process.returncode
        process.kill.side_effect = lambda: setattr(process, "returncode", -9)
        with tempfile.TemporaryDirectory() as directory:
            archive = Path(directory) / "release.tar"
            archive.write_bytes(b"archive")
            with patch("upload_android_release.subprocess.Popen", return_value=process) as popen, \
                 patch("upload_android_release.time.monotonic", side_effect=[0, 0, 0, 60, 65]), \
                 patch("upload_android_release.time.sleep"):
                with self.assertRaises(RuntimeError):
                    upload(archive, Path("key"), Path("hosts"), timeout=60)
        popen.assert_called_once()
        process.kill.assert_called_once()

    @patch("upload_android_release.time.sleep")
    @patch("upload_android_release.time.monotonic")
    @patch("upload_android_release.subprocess.Popen")
    def test_stalled_transfer_is_killed_and_retries_are_bounded(self, popen, monotonic, _sleep):
        ticks = iter(range(0, 2000, 70))
        monotonic.side_effect = lambda: next(ticks)
        processes = [Mock(returncode=None), Mock(returncode=None)]
        for process in processes:
            process.poll.side_effect = lambda p=process: p.returncode
            process.kill.side_effect = lambda p=process: setattr(p, "returncode", -9)
        popen.side_effect = processes
        with tempfile.TemporaryDirectory() as directory:
            archive = Path(directory) / "release.tar"
            archive.write_bytes(b"archive")
            with self.assertRaises(RuntimeError):
                upload(archive, Path("key"), Path("hosts"))
        self.assertEqual(2, popen.call_count)
        for process in processes:
            process.kill.assert_called_once()

    @patch("upload_android_release.subprocess.Popen")
    def test_upload_disables_ssh_compression_and_dscp_qos(self, popen):
        popen.return_value = Mock(returncode=0, poll=Mock(return_value=0))
        with tempfile.TemporaryDirectory() as directory:
            archive = Path(directory) / "release.tar"
            archive.write_bytes(b"archive")
            upload(archive, Path("key"), Path("hosts"))
        command = popen.call_args[0][0]
        self.assertIn("Compression=no", command)
        self.assertIn("IPQoS=none", command)


if __name__ == "__main__":
    unittest.main()
