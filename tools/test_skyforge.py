import hashlib
import json
from pathlib import Path
import tempfile
import unittest

import numpy as np

from tools.skyforge import generate_sky, write_sky


class SkyforgeTest(unittest.TestCase):
    def test_seed_is_deterministic_and_outputs_are_bounded(self):
        first = generate_sky(96, 48, seed=1337)
        second = generate_sky(96, 48, seed=1337)

        np.testing.assert_array_equal(first.color, second.color)
        np.testing.assert_array_equal(first.depth, second.depth)
        self.assertEqual(first.color.shape, (48, 96, 3))
        self.assertEqual(first.depth.shape, (48, 96))
        self.assertTrue(np.isfinite(first.color).all())
        self.assertTrue(np.isfinite(first.depth).all())
        self.assertGreaterEqual(float(first.color.min()), 0.0)
        self.assertLessEqual(float(first.color.max()), 1.0)
        self.assertGreaterEqual(float(first.depth.min()), 0.0)
        self.assertLessEqual(float(first.depth.max()), 1.0)

    def test_longitude_has_no_hard_seam(self):
        image = generate_sky(256, 128, seed=1337)

        error = np.abs(image.color[:, 0] - image.color[:, -1]).mean()

        self.assertLess(float(error), 0.035)

    def test_write_sky_saves_images_and_manifest_hashes(self):
        with tempfile.TemporaryDirectory() as temporary:
            output = Path(temporary)
            images = generate_sky(32, 16, seed=7)
            write_sky(output, images.color, images.depth, images.manifest())
            manifest = json.loads((output / "manifest.json").read_text(encoding="utf-8"))
            self.assertEqual(manifest["width"], 32)
            self.assertEqual(manifest["height"], 16)
            self.assertEqual(manifest["seed"], 7)
            for name in ("layered-color.png", "layered-depth.png"):
                self.assertEqual(
                    manifest["sha256"][name],
                    hashlib.sha256((output / name).read_bytes()).hexdigest(),
                )


if __name__ == "__main__":
    unittest.main()
