"""Compare native captures without demanding pixel identity.

Different wgpu backends (DX12, Vulkan, GL) rasterize the same scene with
small differences. The gate checks that the composition is the same: the
non-black coverage, the bright HUD/text amount and a coarse 32x18 luminance
grid. Exact pixels are not compared.

When benchmark reports are supplied, the scene, seed and instance counts must
match exactly; otherwise the capture has no comparable conditions.
"""
from __future__ import annotations

import argparse
import json
import math
from pathlib import Path

from PIL import Image


def analyze(path: Path) -> tuple[Image.Image, dict]:
    image = Image.open(path).convert("RGB")
    pixels = list(image.get_flattened_data())
    bright = sum(1 for red, green, blue in pixels if min(red, green, blue) > 150)
    non_black = sum(1 for red, green, blue in pixels if red + green + blue > 15)
    gray = image.convert("L").resize((32, 18), Image.Resampling.BILINEAR)
    grid = [value / 255.0 for value in gray.get_flattened_data()]
    return image, {
        "width": image.width,
        "height": image.height,
        "brightText": bright,
        "nonBlackRatio": non_black / max(1, len(pixels)),
        "grid": grid,
    }


def mean(values: list[float]) -> float:
    return sum(values) / len(values) if values else 0.0


def correlation(left: list[float], right: list[float]) -> float:
    if len(left) != len(right) or not left:
        return 0.0
    left_mean, right_mean = mean(left), mean(right)
    numerator = sum((a - left_mean) * (b - right_mean) for a, b in zip(left, right))
    left_norm = math.sqrt(sum((a - left_mean) ** 2 for a in left))
    right_norm = math.sqrt(sum((b - right_mean) ** 2 for b in right))
    if left_norm == 0.0 or right_norm == 0.0:
        return 0.0
    return numerator / (left_norm * right_norm)


def load_report(path: Path | None) -> dict | None:
    if path is None:
        return None
    return json.loads(path.read_text(encoding="utf-8"))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--reference", type=Path, required=True)
    parser.add_argument("--candidate", type=Path, required=True)
    parser.add_argument("--reference-report", type=Path, default=None)
    parser.add_argument("--candidate-report", type=Path, default=None)
    parser.add_argument("--output", type=Path, default=None)
    parser.add_argument("--min-correlation", type=float, default=0.85)
    parser.add_argument("--max-grid-mad", type=float, default=0.18)
    args = parser.parse_args()

    reference_image, reference = analyze(args.reference)
    candidate_image, candidate = analyze(args.candidate)
    deviations = [
        abs(a - b) for a, b in zip(reference["grid"], candidate["grid"])
    ]
    grid_mad = mean(deviations)
    score = correlation(reference["grid"], candidate["grid"])

    problems: list[str] = []
    if reference_image.size != candidate_image.size:
        problems.append(
            f"capture size differs: {reference_image.size} != {candidate_image.size}",
        )
    if reference["brightText"] < 500 or candidate["brightText"] < 500:
        problems.append("one capture has almost no HUD/text pixels")
    if reference["nonBlackRatio"] < 0.2 or candidate["nonBlackRatio"] < 0.2:
        problems.append("one capture is mostly empty")
    if score < args.min_correlation or grid_mad > args.max_grid_mad:
        problems.append(
            f"composition differs: correlation={score:.3f}, gridMad={grid_mad:.3f}",
        )

    reference_report = load_report(args.reference_report)
    candidate_report = load_report(args.candidate_report)
    report_checks: dict = {}
    if reference_report is not None and candidate_report is not None:
        for field in ("scene", "seed"):
            if reference_report.get(field) != candidate_report.get(field):
                problems.append(
                    f"benchmark {field} differs: "
                    f"{reference_report.get(field)!r} != {candidate_report.get(field)!r}",
                )
        for field in ("submittedInstances", "visibleInstances", "culledInstances"):
            if reference_report.get(field) != candidate_report.get(field):
                problems.append(
                    f"benchmark {field} differs: "
                    f"{reference_report.get(field)!r} != {candidate_report.get(field)!r}",
                )
        report_checks = {
            field: reference_report.get(field)
            for field in ("scene", "seed", "submittedInstances", "visibleInstances", "culledInstances")
        }

    summary = {
        "reference": str(args.reference),
        "candidate": str(args.candidate),
        "referenceMetrics": {key: value for key, value in reference.items() if key != "grid"},
        "candidateMetrics": {key: value for key, value in candidate.items() if key != "grid"},
        "gridCorrelation": round(score, 4),
        "gridMeanAbsoluteDifference": round(grid_mad, 4),
        "benchmarkFields": report_checks,
        "problems": problems,
        "passed": not problems,
    }
    output = args.output or args.candidate.with_suffix(".compare.json")
    output.write_text(json.dumps(summary, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    if problems:
        print("compare_reference: FAIL: " + "; ".join(problems), flush=True)
        return 1
    print(
        f"compare_reference: PASS correlation={score:.3f} gridMad={grid_mad:.3f} {output}",
        flush=True,
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
