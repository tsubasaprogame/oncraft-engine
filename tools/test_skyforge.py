import hashlib
import json
from pathlib import Path
import tempfile
import unittest

import numpy as np

try:
    from .skyforge import generate_sky, write_sky
except ImportError:  # прямой запуск из каталога tools/
    from skyforge import generate_sky, write_sky


class SkyforgeTest(unittest.TestCase):
    def test_seed_is_deterministic_and_outputs_are_bounded(self):
        first = generate_sky(96, 48, seed=1337)
        second = generate_sky(96, 48, seed=1337)

        np.testing.assert_array_equal(first.color, second.color)
        np.testing.assert_array_equal(first.depth, second.depth)
        self.assertEqual(first.color.shape, (48, 96, 3))
        self.assertEqual(first.depth.shape, (48, 96))
        for name in ("color", "depth"):
            layer = getattr(first, name)
            self.assertTrue(np.isfinite(layer).all())
            self.assertGreaterEqual(float(layer.min()), 0.0)
            self.assertLessEqual(float(layer.max()), 1.0)
        for name in ("far_haze", "main_emission", "dust", "near_filaments", "galaxy"):
            self.assertTrue(hasattr(first, name), f"missing generated layer: {name}")
            layer = getattr(first, name)
            np.testing.assert_array_equal(layer, getattr(second, name))
            self.assertEqual(layer.shape[-1], 4)
            self.assertTrue(np.isfinite(layer).all())
            self.assertGreaterEqual(float(layer.min()), 0.0)
            self.assertLessEqual(float(layer.max()), 1.0)
        self.assertEqual(first.far_haze.shape, (48, 96, 4))
        self.assertEqual(first.galaxy.shape, (96, 96, 4))

    def test_longitude_has_no_hard_seam(self):
        image = generate_sky(256, 128, seed=1337)

        self.assertLess(float(np.abs(image.color[:, 0] - image.color[:, -1]).mean()), 0.035)
        for name in ("far_haze", "main_emission", "dust", "near_filaments"):
            self.assertTrue(hasattr(image, name), f"missing generated layer: {name}")
            layer = getattr(image, name)
            self.assertLess(float(np.abs(layer[:, 0] - layer[:, -1]).mean()), 0.035)

    def test_galaxy_has_transparent_edges_and_bright_core(self):
        image = generate_sky(96, 48, seed=1337)
        self.assertTrue(hasattr(image, "galaxy"), "missing generated galaxy")
        galaxy = image.galaxy

        self.assertEqual(float(galaxy[0, :, 3].max()), 0.0)
        self.assertEqual(float(galaxy[-1, :, 3].max()), 0.0)
        self.assertEqual(float(galaxy[:, 0, 3].max()), 0.0)
        self.assertEqual(float(galaxy[:, -1, 3].max()), 0.0)
        center = galaxy[40:56, 40:56, :3].mean()
        ring = galaxy[28:36, 28:36, :3].mean()
        self.assertGreater(float(center), float(ring))

    def test_write_sky_saves_images_and_manifest_hashes(self):
        with tempfile.TemporaryDirectory() as temporary:
            output = Path(temporary)
            images = generate_sky(32, 16, seed=7, galaxy_size=24)
            self.assertEqual(images.galaxy.shape, (24, 24, 4))
            write_sky(output, images)
            manifest = json.loads((output / "manifest.json").read_text(encoding="utf-8"))
            self.assertEqual(manifest["width"], 32)
            self.assertEqual(manifest["height"], 16)
            self.assertEqual(manifest["seed"], 7)
            self.assertEqual(manifest["galaxyWidth"], images.galaxy.shape[1])
            self.assertEqual(manifest["galaxyHeight"], images.galaxy.shape[0])
            names = (
                "layered-color.png", "layered-depth.png", "far-haze.png",
                "main-emission.png", "dust.png", "near-filaments.png", "galaxy.png",
            )
            for name in names:
                self.assertEqual(
                    manifest["sha256"][name],
                    hashlib.sha256((output / name).read_bytes()).hexdigest(),
                )


if __name__ == "__main__":
    unittest.main()
