"""Render a custom twelve-panorama sky and verify the uploaded DX12 array."""
from __future__ import annotations

import json
from pathlib import Path

from sky_visual_compare import BUILD, capture_dx12, metrics


def main() -> None:
    layers = []
    for index in range(12):
        layers.append({
            "depth": (12 - index) * 50,
            "opacity": 0.08 + (index % 4) * 0.025,
            "rotationDegreesPerSecond": (index - 5.5) * 0.0002,
            "driftPerSecond": [
                (index % 3 - 1) * 0.0001,
                (index % 2) * 0.00005,
                ((index + 1) % 3 - 1) * 0.0001,
            ],
            "blend": "additive" if index % 2 else "alpha",
        })
    profile_path = BUILD / "sky-array-12-profile.json"
    profile_path.write_text(
        json.dumps({"version": 1, "layeredSky": {"layers": layers}}, indent=2),
        encoding="utf-8",
    )
    output = BUILD / "sky-array-12-dx12.png"
    image = capture_dx12(
        "layered", "high", profile_path, 30, 0.6, 0.7, output, pipeline="gpu")
    image_metrics = metrics(image)
    if image_metrics["standardDeviation"] < 4:
        raise AssertionError(f"blank or flat twelve-layer sky: {image_metrics}")
    features = (BUILD / "render-features.txt").read_text(encoding="utf-8")
    if "BACKGROUND OK mode=LAYERED textures=5 slices=12" not in features:
        raise AssertionError(f"twelve-slice array unavailable: {features}")
    warnings = (BUILD / "render-warnings.txt").read_text(encoding="utf-8")
    if "Sky profile was not loaded" in warnings:
        raise AssertionError(f"custom profile rejected: {warnings}")
    report = {
        "status": "PASS",
        "panorama_layers": len(layers),
        "composition_objects": len(layers) + 4,
        "array_slices": 12,
        "fullscreen_draws": 1,
        "image": str(output),
        "metrics": image_metrics,
    }
    report_path = BUILD / "sky-array-12-report.json"
    report_path.write_text(json.dumps(report, indent=2), encoding="utf-8")
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
