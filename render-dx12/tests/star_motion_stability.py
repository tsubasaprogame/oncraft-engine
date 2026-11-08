"""Regression capture: small camera rotations must not make stars flicker."""
from __future__ import annotations

import copy
import json
from pathlib import Path

import numpy as np
from PIL import Image, ImageChops, ImageDraw, ImageStat

from sky_visual_compare import BUILD, ROOT, capture_dx12, metrics

MAX_BRIGHT_PIXEL_RANGE = 0.06
MAX_HALO_ARTIFACT_PIXELS = 4
MAX_CRESCENT_ASYMMETRY = 8.0


def halo_artifact_pixels(image: Image.Image) -> int:
    """Faint arcs outside a stable star at (454, 82) are cell-boundary artifacts."""
    luminance = np.asarray(image.convert("L"), dtype=np.uint8)
    cx, cy = 454, 82
    yy, xx = np.mgrid[cy - 26:cy + 27, cx - 26:cx + 27]
    radius = np.hypot(xx - cx, yy - cy)
    region = luminance[cy - 26:cy + 27, cx - 26:cx + 27]
    annulus = (radius >= 12) & (radius <= 26)
    return int(np.count_nonzero((region > 6) & annulus))


def crescent_asymmetry(image: Image.Image) -> float:
    """A star at (480, 704) must stay radial, not become a clipped crescent."""
    luminance = np.asarray(image.convert("L"), dtype=np.float32)
    cx, cy = 480, 704
    differences: list[float] = []
    for radius in range(4, 13):
        angles = np.linspace(0, np.pi, 36, endpoint=False)
        xs = np.rint(cx + np.cos(angles) * radius).astype(int)
        ys = np.rint(cy + np.sin(angles) * radius).astype(int)
        opposite_x = np.rint(cx - np.cos(angles) * radius).astype(int)
        opposite_y = np.rint(cy - np.sin(angles) * radius).astype(int)
        differences.extend(np.abs(luminance[ys, xs] - luminance[opposite_y, opposite_x]).tolist())
    return float(np.mean(differences))


def main() -> None:
    source = ROOT / "render-dx12" / "assets" / "render" / "sky-profile.json"
    profile = json.loads(source.read_text(encoding="utf-8"))
    profile["layeredSky"]["galaxy"]["enabled"] = False
    profile["layeredSky"]["layers"] = [
        {"enabled": False, "depth": depth}
        for depth in (12.0, 7.0, 4.0, 2.0)
    ]
    profile_path = BUILD / "sky-stars-motion.json"
    profile_path.write_text(json.dumps(profile, indent=2) + "\n", encoding="utf-8")

    frames: list[Image.Image] = []
    reports: list[dict[str, object]] = []
    for index in range(9):
        yaw = 0.600 + index * 0.002
        output = BUILD / f"star-motion-{index}.png"
        image = capture_dx12("layered", "high", profile_path, 30, yaw, 0.7, output)
        frames.append(image)
        # Rotating the camera legitimately adds and removes stars at the frame edges.
        # Measure flicker only where the same star field remains visible.
        interior = image.crop((48, 48, image.width - 48, image.height - 48))
        report: dict[str, object] = {"index": index, "yaw": yaw, **metrics(interior)}
        if index:
            difference = ImageStat.Stat(ImageChops.difference(frames[index - 1], image)).mean
            report["meanAbsoluteRgbDifferenceFromPrevious"] = difference
        reports.append(report)

    sheet = Image.new("RGB", (1920, 1110), (5, 8, 14))
    draw = ImageDraw.Draw(sheet)
    for index, image in enumerate(frames):
        x = (index % 3) * 640
        y = (index // 3) * 370
        sheet.paste(image.resize((640, 360), Image.Resampling.LANCZOS), (x, y + 10))
        draw.text((x + 8, y + 2), f"yaw {0.600 + index * 0.002:.3f}", fill=(230, 235, 245))
    sheet_path = BUILD / "star-motion-sheet.png"
    sheet.save(sheet_path, optimize=True)

    bright = [int(report["brightPixels"]) for report in reports]
    average = sum(bright) / len(bright)
    relative_range = (max(bright) - min(bright)) / average
    halo_artifacts = halo_artifact_pixels(frames[0])
    crescent = crescent_asymmetry(frames[0])
    report = {
        "brightPixels": bright,
        "relativeBrightPixelRange": relative_range,
        "maximumAllowedRange": MAX_BRIGHT_PIXEL_RANGE,
        "haloArtifactPixels": halo_artifacts,
        "maximumHaloArtifactPixels": MAX_HALO_ARTIFACT_PIXELS,
        "crescentAsymmetry": crescent,
        "maximumCrescentAsymmetry": MAX_CRESCENT_ASYMMETRY,
        "frames": reports,
        "comparison": str(sheet_path),
    }
    (BUILD / "star-motion-metrics.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    if relative_range > MAX_BRIGHT_PIXEL_RANGE:
        raise AssertionError(
            f"star flicker: bright-pixel range {relative_range:.3%} exceeds "
            f"{MAX_BRIGHT_PIXEL_RANGE:.0%}: {bright}; see {sheet_path}"
        )
    if halo_artifacts > MAX_HALO_ARTIFACT_PIXELS or crescent > MAX_CRESCENT_ASYMMETRY:
        raise AssertionError(
            f"star shape artifacts: halo pixels {halo_artifacts} > {MAX_HALO_ARTIFACT_PIXELS} "
            f"or crescent asymmetry {crescent:.3f} > {MAX_CRESCENT_ASYMMETRY:.3f}; "
            f"see {frames[0]}"
        )
    print(f"star_motion_stability: PASS: {json.dumps(report)}")


if __name__ == "__main__":
    main()
