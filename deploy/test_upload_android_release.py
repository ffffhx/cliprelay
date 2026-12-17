import contextlib
import hashlib
import io
import json
from pathlib import Path
import tempfile
import unittest
import urllib.error
from unittest.mock import Mock, patch

from upload_android_release import (
    BASE_URL,
    fetch_manifest,
    publication_needed,
    read_manifest,
    upload,
    verify_cloud,
    verify_package,
)


class _FakeResponse:
    def __init__(self, payload):
        self._stream = io.BytesIO(payload)

    def read(self, size=-1):
        return self._stream.read(size)

    def __enter__(self):
        return self

    def __exit__(self, exc_type, exc, tb):
        return False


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

    @patch("upload_android_release.time.sleep")
    @patch("upload_android_release.urllib.request.urlopen")
    def test_fetch_manifest_retries_transient_errors_and_keeps_stdout_clean(self, urlopen, sleep):
        payload = json.dumps(self.info).encode("utf-8")
        urlopen.side_effect = [
            urllib.error.URLError(TimeoutError("_ssl.c:1063: The handshake operation timed out")),
            TimeoutError("read timed out"),
            _FakeResponse(payload),
        ]
        stdout, stderr = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
            result = fetch_manifest()
        self.assertEqual(self.info, result)
        self.assertEqual(3, urlopen.call_count)
        self.assertEqual([5, 10], [call.args[0] for call in sleep.call_args_list])
        self.assertEqual("", stdout.getvalue())
        self.assertIn("Manifest fetch attempt 1/4 failed", stderr.getvalue())
        self.assertIn("Manifest fetch attempt 2/4 failed", stderr.getvalue())

    @patch("upload_android_release.time.sleep")
    @patch("upload_android_release.urllib.request.urlopen")
    def test_fetch_manifest_returns_none_on_404_without_retry(self, urlopen, sleep):
        urlopen.side_effect = urllib.error.HTTPError(
            BASE_URL + "/update.json", 404, "Not Found", hdrs=None, fp=io.BytesIO()
        )
        self.assertIsNone(fetch_manifest())
        urlopen.assert_called_once()
        sleep.assert_not_called()

    @patch("upload_android_release.time.sleep")
    @patch("upload_android_release.urllib.request.urlopen")
    def test_fetch_manifest_retries_5xx_and_fails_fast_on_non_retryable_4xx(self, urlopen, sleep):
        payload = json.dumps(self.info).encode("utf-8")
        urlopen.side_effect = [
            urllib.error.HTTPError(
                BASE_URL + "/update.json", 503, "Service Unavailable", hdrs=None, fp=io.BytesIO()
            ),
            _FakeResponse(payload),
        ]
        with contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(self.info, fetch_manifest())
        self.assertEqual(2, urlopen.call_count)
        sleep.assert_called_once_with(5)

        urlopen.reset_mock()
        sleep.reset_mock()
        urlopen.side_effect = urllib.error.HTTPError(
            BASE_URL + "/update.json", 403, "Forbidden", hdrs=None, fp=io.BytesIO()
        )
        with self.assertRaises(urllib.error.HTTPError) as raised:
            fetch_manifest()
        raised.exception.close()
        urlopen.assert_called_once()
        sleep.assert_not_called()

    @patch("upload_android_release.time.sleep")
    @patch("upload_android_release.urllib.request.urlopen")
    def test_fetch_manifest_raises_after_exhausting_retries(self, urlopen, sleep):
        urlopen.side_effect = urllib.error.URLError(
            TimeoutError("_ssl.c:1063: The handshake operation timed out")
        )
        with contextlib.redirect_stderr(io.StringIO()):
            with self.assertRaises(urllib.error.URLError):
                fetch_manifest(attempts=3, retry_delay=2)
        self.assertEqual(3, urlopen.call_count)
        self.assertEqual([2, 4], [call.args[0] for call in sleep.call_args_list])

    @patch("upload_android_release.time.sleep")
    @patch("upload_android_release.urllib.request.urlopen")
    @patch("upload_android_release.fetch_manifest")
    def test_verify_cloud_retries_transient_apk_download_errors(self, mock_fetch, urlopen, sleep):
        apk_bytes = b"signed apk payload"
        info = dict(self.info, sha256=hashlib.sha256(apk_bytes).hexdigest())
        mock_fetch.return_value = dict(
            info, apkUrl=f"{BASE_URL}/ClipRelay-{info['versionName']}.apk"
        )
        urlopen.side_effect = [
            urllib.error.URLError(TimeoutError("_ssl.c:1063: The handshake operation timed out")),
            _FakeResponse(apk_bytes),
        ]
        with contextlib.redirect_stderr(io.StringIO()):
            verify_cloud(info)
        self.assertEqual(2, urlopen.call_count)
        sleep.assert_called_once_with(5)

    @patch("upload_android_release.time.sleep")
    @patch("upload_android_release.time.monotonic")
    @patch("upload_android_release.urllib.request.urlopen")
    @patch("upload_android_release.fetch_manifest")
    def test_verify_cloud_does_not_retry_past_overall_deadline(
        self, mock_fetch, urlopen, monotonic, sleep
    ):
        apk_bytes = b"signed apk payload"
        info = dict(self.info, sha256=hashlib.sha256(apk_bytes).hexdigest())
        mock_fetch.return_value = dict(
            info, apkUrl=f"{BASE_URL}/ClipRelay-{info['versionName']}.apk"
        )
        monotonic.side_effect = [0, 301]
        urlopen.return_value = _FakeResponse(apk_bytes)
        with self.assertRaises(TimeoutError):
            verify_cloud(info, deadline_seconds=300)
        urlopen.assert_called_once()
        sleep.assert_not_called()


if __name__ == "__main__":
    unittest.main()
