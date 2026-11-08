"""Regression capture: small camera rotations must not make stars flicker."""
from __future__ import annotations

import copy
import json
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw, ImageStat

from sky_visual_compare import BUILD, ROOT, capture_dx12, metrics

MAX_BRIGHT_PIXEL_RANGE = 0.06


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
        report: dict[str, object] = {"index": index, "yaw": yaw, **metrics(image)}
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
    report = {
        "brightPixels": bright,
        "relativeBrightPixelRange": relative_range,
        "maximumAllowedRange": MAX_BRIGHT_PIXEL_RANGE,
        "frames": reports,
        "comparison": str(sheet_path),
    }
    (BUILD / "star-motion-metrics.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    if relative_range > MAX_BRIGHT_PIXEL_RANGE:
        raise AssertionError(
            f"star flicker: bright-pixel range {relative_range:.3%} exceeds "
            f"{MAX_BRIGHT_PIXEL_RANGE:.0%}: {bright}; see {sheet_path}"
        )
    print(f"star_motion_stability: PASS: {json.dumps(report)}")


if __name__ == "__main__":
    main()
