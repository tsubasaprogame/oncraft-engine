"""Verify frozen animation and depth-driven translation in the layered DX12 sky."""
from __future__ import annotations

import copy
import json
from pathlib import Path

from PIL import Image, ImageChops, ImageStat

from sky_visual_compare import BUILD, ROOT, capture_dx12


def write_profile(name: str, profile: dict) -> Path:
    path = BUILD / name
    path.write_text(json.dumps(profile, indent=2) + "\n", encoding="utf-8")
    return path


def capture(profile: Path, name: str, tick: int = 30, distance: float = 25.0) -> Image.Image:
    return capture_dx12("layered", "high", profile, tick, 0.6, 0.7, BUILD / name, distance)


def mean_difference(first: Image.Image, second: Image.Image) -> list[float]:
    return ImageStat.Stat(ImageChops.difference(first, second)).mean


def isolated_layer(source: dict, selected: int) -> dict:
    profile = copy.deepcopy(source)
    profile["layeredSky"]["galaxy"]["enabled"] = False
    profile["layeredSky"]["stars"] = [
        {"enabled": False, "depth": depth}
        for depth in (20.0, 9.0, 3.0)
    ]
    profile["layeredSky"]["layers"] = [
        {"enabled": index == selected, "depth": depth}
        for index, depth in enumerate((12.0, 7.0, 4.0, 2.0))
    ]
    return profile


def main() -> None:
    source = json.loads(
        (ROOT / "render-dx12" / "assets" / "render" / "sky-profile.json").read_text(encoding="utf-8"))

    frozen = copy.deepcopy(source)
    frozen["animationSpeed"] = 0.0
    frozen_path = write_profile("layered-frozen.json", frozen)
    frozen_first = capture(frozen_path, "layered-frozen-tick30.png", tick=30)
    frozen_second = capture(frozen_path, "layered-frozen-tick3600.png", tick=3600)
    frozen_equal = frozen_first.tobytes() == frozen_second.tobytes()

    without_parallax = copy.deepcopy(source)
    without_parallax["parallaxStrength"] = 0.0
    zero_path = write_profile("layered-zero-parallax.json", without_parallax)
    zero_origin = capture(zero_path, "layered-zero-parallax-near.png", distance=25.0)
    zero_moved = capture(zero_path, "layered-zero-parallax-far.png", distance=100.0)
    zero_parallax_equal = zero_origin.tobytes() == zero_moved.tobytes()

    default_path = write_profile("layered-default-parallax.json", source)
    default_origin = capture(default_path, "layered-default-parallax-near.png", distance=25.0)
    default_moved = capture(default_path, "layered-default-parallax-far.png", distance=100.0)
    translation_visible = default_origin.tobytes() != default_moved.tobytes()

    layer_differences: dict[str, list[float]] = {}
    for name, index in (("far-haze", 0), ("near-filaments", 3)):
        layer_path = write_profile(f"layered-isolate-{name}.json", isolated_layer(source, index))
        origin = capture(layer_path, f"layered-{name}-near.png", distance=25.0)
        moved = capture(layer_path, f"layered-{name}-far.png", distance=100.0)
        layer_differences[name] = mean_difference(origin, moved)
    near_moves_more = max(layer_differences["near-filaments"]) > max(layer_differences["far-haze"])

    report = {
        "frozenAnimationByteIdentical": frozen_equal,
        "zeroParallaxByteIdentical": zero_parallax_equal,
        "defaultParallaxChangesFrame": translation_visible,
        "isolatedLayerMeanAbsoluteRgbDifference": layer_differences,
        "nearFilamentsMoveMoreThanFarHaze": near_moves_more,
    }
    (BUILD / "layered-invariants-metrics.json").write_text(
        json.dumps(report, indent=2) + "\n", encoding="utf-8")
    if not all((frozen_equal, zero_parallax_equal, translation_visible, near_moves_more)):
        raise AssertionError(f"layered motion invariant failed: {report}")
    print(f"layered_motion_invariants: PASS: {json.dumps(report)}")


if __name__ == "__main__":
    main()
