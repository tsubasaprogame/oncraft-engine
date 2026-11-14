import tempfile
import unittest
from pathlib import Path

try:
    from . import verify_earth_import
except ImportError:  # прямой запуск из каталога tools/
    import verify_earth_import

validate_capture = verify_earth_import.validate_capture


class VerifyEarthImportTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.png = Path(self.temp.name) / "day.png"
        self.png.write_bytes(b"png" + bytes(60_000))
        self.report = {
            "width": 1920,
            "height": 1080,
            "renderedFrames": 180,
            "frames": 120,
            "averageFps": 300.0,
            "p95FrameMs": 3.0,
            "gpuRenderer": "AMD Radeon RX 9070 XT",
            "gpuVendor": "ATI Technologies Inc.",
            "glError": 0,
        }

    def tearDown(self):
        self.temp.cleanup()

    def test_valid_capture_is_accepted(self):
        result = validate_capture("day", self.png, self.report, "BUILD SUCCESSFUL")
        self.assertEqual("day", result["mode"])
        self.assertEqual(180, result["renderedFrames"])

    def test_fallback_or_disabled_clouds_fail_verification(self):
        for message in ("Model habitable unavailable", "Volumetric clouds disabled"):
            with self.subTest(message=message), self.assertRaisesRegex(ValueError, message):
                validate_capture("day", self.png, self.report, message)

    def test_wrong_size_missing_frames_and_gl_errors_fail(self):
        for change in (
            {"width": 1280},
            {"renderedFrames": 120},
            {"glError": 1},
            {"averageFps": 0},
        ):
            with self.subTest(change=change), self.assertRaises(ValueError):
                validate_capture("day", self.png, self.report | change, "BUILD SUCCESSFUL")

    def test_blank_capture_is_rejected(self):
        self.png.write_bytes(b"tiny")
        with self.assertRaisesRegex(ValueError, "empty"):
            validate_capture("day", self.png, self.report, "BUILD SUCCESSFUL")

    def test_bridge_bind_failure_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "Address already in use"):
            verify_earth_import.validate_bridge_log(
                "Exception in thread main: Address already in use: bind\nBUILD FAILED"
            )
        verify_earth_import.validate_bridge_log("Bridge ready\nBUILD SUCCESSFUL")

    def test_bridge_readiness_uses_log_without_consuming_single_client_socket(self):
        class RunningProcess:
            returncode = None

            def poll(self):
                return None

        log = Path(self.temp.name) / "bridge.log"
        log.write_text("OnCraft headless bridge: system=sol, loopback port=54122\n", encoding="utf-8")
        verify_earth_import._wait_for_bridge(RunningProcess(), 54122, 0.01, log)


if __name__ == "__main__":
    unittest.main()
