"""Тесты валидатора и компаратора отчётов бенчмарка."""

from __future__ import annotations

import json
import unittest
from pathlib import Path

try:
    from . import render_benchmark as rb
except ImportError:  # прямой запуск из каталога tools/
    import render_benchmark as rb

SCENES_DIR = Path(__file__).resolve().parent / "render_scenes"


def minimal_report(**overrides):
    """Отчёт с полным набором обязательных полей и без метрик."""
    report = {
        "renderBenchmarkVersion": 1,
        "client": "reference-lwjgl",
        "backend": "opengl33",
        "scene": "typical-30",
        "seed": 20261113,
        "commit": "0123456",
        "os": "Windows 11",
        "gpu": "AMD Radeon RX 9070 XT",
        "runtime": "jvm",
        "vsync": False,
        "presentMode": "immediate",
        "warmupMs": 10_000,
        "durationMs": 60_000,
        "frames": 3_600,
        "stopReason": "DURATION",
        "renderedAverageFps": 164.0,
        "presentedAverageFps": 160.0,
        "frameP50Ms": 6.0,
        "frameP95Ms": 7.2,
        "frameP99Ms": 9.0,
        "limitations": [],
    }
    report.update(overrides)
    return report


class ValidateTest(unittest.TestCase):

    def test_minimal_report_passes(self):
        report = minimal_report()
        self.assertIs(rb.validate_report(report), report)

    def test_missing_required_field_is_reported(self):
        report = minimal_report()
        del report["durationMs"]
        with self.assertRaises(rb.BenchmarkError) as ctx:
            rb.validate_report(report)
        self.assertIn("durationMs", str(ctx.exception))

    def test_wrong_version_is_rejected(self):
        with self.assertRaises(rb.BenchmarkError) as ctx:
            rb.validate_report(minimal_report(renderBenchmarkVersion=2))
        self.assertIn("renderBenchmarkVersion", str(ctx.exception))

    def test_field_outside_schema_is_rejected(self):
        # Клиент не должен дописывать удобные ему поля: схема — контракт,
        # а не отправная точка для импровизации.
        with self.assertRaises(rb.BenchmarkError) as ctx:
            rb.validate_report(minimal_report(ships=30, bodies=4))
        self.assertIn("поля вне схемы", str(ctx.exception))
        self.assertIn("ships", str(ctx.exception))

    def test_zero_frames_is_rejected(self):
        # Отчёт без кадров выглядит успешным, но ничего не измеряет.
        with self.assertRaises(rb.BenchmarkError) as ctx:
            rb.validate_report(minimal_report(frames=0))
        self.assertIn("frames=0", str(ctx.exception))

    def test_zero_duration_is_rejected(self):
        with self.assertRaises(rb.BenchmarkError):
            rb.validate_report(minimal_report(durationMs=0))

    def test_unordered_percentiles_are_rejected(self):
        report = minimal_report(frameP50Ms=10.0, frameP95Ms=5.0, frameP99Ms=20.0)
        with self.assertRaises(rb.BenchmarkError) as ctx:
            rb.validate_report(report)
        self.assertIn("перцентили не упорядочены", str(ctx.exception))

    def test_null_gpu_metrics_are_allowed(self):
        # Клиент без GPU-таймеров обязан писать null, а не ноль.
        report = minimal_report(gpuP50Ms=None, gpuP95Ms=None, gpuSamples=0)
        rb.validate_report(report)

    def test_nan_is_rejected(self):
        with self.assertRaises(rb.BenchmarkError):
            rb.validate_report(minimal_report(frameP95Ms=float("nan")))

    def test_empty_limitation_entry_is_rejected(self):
        with self.assertRaises(rb.BenchmarkError):
            rb.validate_report(minimal_report(limitations=[""]))

    def test_visible_plus_culled_must_equal_input(self):
        report = minimal_report(visibleInstances=900, culledInstances=50, submittedPlusCulled=1000)
        with self.assertRaises(rb.BenchmarkError) as ctx:
            rb.validate_report(report)
        self.assertIn("потерялась", str(ctx.exception))

    def test_consistent_instance_counts_pass(self):
        rb.validate_report(
            minimal_report(visibleInstances=900, culledInstances=100, submittedPlusCulled=1000),
        )


class CompareTest(unittest.TestCase):

    def test_different_client_requires_explicit_mismatch_override(self):
        reference = minimal_report()
        candidate = minimal_report(client="rust-wgpu-native", runtime="native",
                                   frameP95Ms=6.0)
        with self.assertRaises(rb.BenchmarkError):
            rb.compare_reports(reference, candidate)
        result = rb.compare_reports(reference, candidate, allow_metadata_mismatch=True)
        # client и runtime входят в сравнимые поля: без override их нельзя
        # сравнивать, а с override расхождение должно быть записано.
        self.assertFalse(result["comparable"])
        self.assertIn("client", result["metadataMismatches"])
        self.assertIn("runtime", result["metadataMismatches"])

    def test_same_client_compares_and_reports_delta(self):
        reference = minimal_report(frameP95Ms=7.2)
        candidate = minimal_report(frameP95Ms=6.8)
        result = rb.compare_reports(reference, candidate)
        self.assertTrue(result["comparable"])
        self.assertEqual([], result["metadataMismatches"])
        self.assertAlmostEqual(result["deltas"]["frameP95Ms"]["absolute"], -0.4, places=6)

    def test_scene_mismatch_blocks_comparison(self):
        reference = minimal_report()
        candidate = minimal_report(scene="dense-10000")
        with self.assertRaises(rb.BenchmarkError) as ctx:
            rb.compare_reports(reference, candidate)
        self.assertIn("несравнимы", str(ctx.exception))

    def test_seed_mismatch_blocks_comparison(self):
        with self.assertRaises(rb.BenchmarkError):
            rb.compare_reports(minimal_report(), minimal_report(seed=1))

    def test_quality_hash_mismatch_blocks_comparison(self):
        reference = minimal_report(resolvedQualityHash="aaa")
        candidate = minimal_report(resolvedQualityHash="bbb")
        with self.assertRaises(rb.BenchmarkError):
            rb.compare_reports(reference, candidate)

    def test_allow_metadata_mismatch_records_the_difference(self):
        reference = minimal_report()
        candidate = minimal_report(scene="dense-10000")
        result = rb.compare_reports(reference, candidate, allow_metadata_mismatch=True)
        self.assertFalse(result["comparable"])
        self.assertEqual(["scene"], result["metadataMismatches"])

    def test_null_metric_yields_null_delta(self):
        reference = minimal_report(gpuP95Ms=None)
        candidate = minimal_report(gpuP95Ms=None)
        result = rb.compare_reports(reference, candidate)
        self.assertIsNone(result["deltas"]["gpuP95Ms"])


class PercentileTest(unittest.TestCase):

    def test_hundredth_percentile_is_maximum(self):
        self.assertEqual(rb.percentile([1, 2, 3, 4], 1.0), 4)

    def test_matches_kotlin_nearest_rank(self):
        # p95 из десяти значений — второе с конца при nearest-rank.
        values = list(range(1, 11))
        self.assertEqual(rb.percentile(values, 0.95), 10)
        self.assertEqual(rb.percentile(values, 0.5), 5)

    def test_empty_is_rejected(self):
        with self.assertRaises(rb.BenchmarkError):
            rb.percentile([], 0.95)

    def test_fraction_out_of_range_is_rejected(self):
        with self.assertRaises(rb.BenchmarkError):
            rb.percentile([1, 2], 0)


class SceneTest(unittest.TestCase):
    """Сцены — это вход сравнения, поэтому они тоже под контрактом."""

    def _scenes(self):
        return sorted(SCENES_DIR.glob("*.json"))

    def test_all_named_scenes_exist(self):
        names = {path.stem for path in self._scenes()}
        self.assertEqual(
            {"typical-30", "mixed-1000", "dense-10000", "planet-100k", "dense-sky"},
            names,
        )

    def test_scene_fields_are_positive_and_finite(self):
        for path in self._scenes():
            with self.subTest(scene=path.name):
                data = json.loads(path.read_text(encoding="utf-8"))
                self.assertEqual(1, data["sceneVersion"])
                self.assertEqual(path.stem, data["name"])
                self.assertGreater(data["ships"]["count"], 0)
                self.assertGreater(data["bodies"]["count"], 0)
                self.assertGreater(data["camera"]["zoom"], 0)
                self.assertFalse(data["domainAiSimulated"],
                                 "сцена обязана быть снапшотной: иначе число кадров "
                                 "зависит от ИИ, а не от рендера")

    def test_ship_proportions_sum_to_one(self):
        for path in self._scenes():
            with self.subTest(scene=path.name):
                data = json.loads(path.read_text(encoding="utf-8"))
                proportions = data["ships"]["proportions"]
                self.assertAlmostEqual(1.0, sum(proportions.values()), places=6)

    def test_scene_names_are_unique(self):
        names = [json.loads(p.read_text(encoding="utf-8"))["name"] for p in self._scenes()]
        self.assertEqual(len(names), len(set(names)))


if __name__ == "__main__":
    unittest.main(verbosity=2)
