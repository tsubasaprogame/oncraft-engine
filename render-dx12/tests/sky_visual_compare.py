"""Capture the same layered or textured sky in OpenGL and DX12."""
from __future__ import annotations

import argparse
import ctypes
from ctypes import wintypes
import json
import os
from pathlib import Path
import subprocess
import time

from PIL import Image, ImageChops, ImageDraw, ImageStat
from window_capture import capture_window, close_window, user32, wait_window

ROOT = Path(__file__).resolve().parents[2]
BUILD = ROOT / "render-dx12" / "build"
EXE = BUILD / "Debug" / "oncraft-render-dx12.exe"
ENVIRONMENT = os.environ.copy()
ENVIRONMENT["JAVA_HOME"] = str(Path.home() / ".jdks" / "ms-21.0.12.1")


def stop_gradle() -> None:
    subprocess.run(
        ["cmd", "/c", "gradlew.bat", "--stop", "--console=plain"],
        cwd=ROOT,
        env=ENVIRONMENT,
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
        timeout=30,
        check=False,
    )


def capture_dx12(
    mode: str,
    quality: str,
    profile: Path | None,
    tick: int,
    yaw: float,
    height_factor: float,
    output: Path,
    distance: float = 25.0,
    pipeline: str = "auto",
) -> Image.Image:
    command = [
        str(EXE), "--demo-scene", "sky", "--no-audio",
        "--sky-mode", mode, "--sky-quality", quality,
        "--pipeline", pipeline, "--gpu-occlusion", "off",
        "--demo-tick", str(tick), "--camera-yaw", str(yaw),
        "--camera-height-factor", str(height_factor),
        "--camera-distance", str(distance),
    ]
    if profile:
        command += ["--sky-profile", str(profile.resolve())]
    process = subprocess.Popen(command, cwd=ROOT)
    hwnd = None
    try:
        hwnd = wait_window(process, timeout=45)
        user32.GetWindowLongW.argtypes = [wintypes.HWND, ctypes.c_int]
        user32.GetWindowLongW.restype = wintypes.DWORD
        user32.AdjustWindowRect.argtypes = [ctypes.POINTER(wintypes.RECT), wintypes.DWORD, wintypes.BOOL]
        user32.SetWindowPos.argtypes = [wintypes.HWND, wintypes.HWND, ctypes.c_int, ctypes.c_int, ctypes.c_int, ctypes.c_int, wintypes.UINT]
        style = user32.GetWindowLongW(hwnd, -16)
        adjusted = wintypes.RECT(0, 0, 1280, 720)
        if not user32.AdjustWindowRect(ctypes.byref(adjusted), style, False):
            raise ctypes.WinError(ctypes.get_last_error())
        user32.SetWindowPos(
            hwnd, None, 30, 30, adjusted.right - adjusted.left,
            adjusted.bottom - adjusted.top, 0x0004,
        )
        time.sleep(2)
        window = capture_window(hwnd)
        client = wintypes.RECT()
        point = wintypes.POINT(0, 0)
        user32.GetClientRect.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.RECT)]
        user32.ClientToScreen.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.POINT)]
        user32.GetWindowRect.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.RECT)]
        outer = wintypes.RECT()
        user32.GetClientRect(hwnd, ctypes.byref(client))
        user32.ClientToScreen(hwnd, ctypes.byref(point))
        user32.GetWindowRect(hwnd, ctypes.byref(outer))
        left, top = point.x - outer.left, point.y - outer.top
        image = window.crop((left, top, left + client.right, top + client.bottom))
        if image.size != (1280, 720):
            raise AssertionError(f"unexpected DX12 client size: {image.size}")
        image.save(output, optimize=True)
        return image
    finally:
        close_window(process, hwnd)


def capture_opengl(
    mode: str,
    quality: str,
    profile: Path | None,
    tick: int,
    yaw: float,
    height_factor: float,
    output: Path,
) -> Image.Image:
    environment = ENVIRONMENT.copy()
    environment["ONCRAFT_SKY_CAPTURE"] = str(output)
    environment["ONCRAFT_SKY_MODE"] = mode
    environment["ONCRAFT_SKY_QUALITY"] = quality
    environment["ONCRAFT_SKY_TICK"] = str(tick)
    environment["ONCRAFT_SKY_YAW"] = str(yaw)
    environment["ONCRAFT_SKY_HEIGHT_FACTOR"] = str(height_factor)
    if profile:
        environment["ONCRAFT_SKY_PROFILE"] = str(profile.resolve())
    output.unlink(missing_ok=True)
    log_path = BUILD / f"sky-capture-{mode}-opengl.log"
    with log_path.open("w", encoding="utf-8") as log:
        result = subprocess.run(
            [
                "cmd", "/c", "gradlew.bat", ":render-lwjgl:test",
                "--tests", "org.oncraft.render.lwjgl.SkyVisualCaptureTest", "--console=plain", "--rerun-tasks",
            ],
            cwd=ROOT,
            env=environment,
            stdout=log,
            stderr=subprocess.STDOUT,
            timeout=120,
            check=False,
        )
    if result.returncode != 0 or not output.exists():
        raise RuntimeError(f"OpenGL sky capture failed with code {result.returncode}; see {log_path}")
    return Image.open(output).convert("RGB")


def metrics(image: Image.Image) -> dict[str, float]:
    luminance = image.convert("L")
    bright = sum(1 for value in luminance.get_flattened_data() if value > 100)
    return {
        "meanLuminance": round(ImageStat.Stat(luminance).mean[0], 3),
        "standardDeviation": round(ImageStat.Stat(luminance).stddev[0], 3),
        "brightPixels": bright,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--mode", choices=("layered", "texture"), default="layered")
    parser.add_argument("--quality", choices=("high", "lite"), default="high")
    parser.add_argument("--profile", type=Path)
    parser.add_argument("--label", default="")
    parser.add_argument("--tick", type=int, default=30)
    parser.add_argument("--yaw", type=float, default=0.6)
    parser.add_argument("--height-factor", type=float, default=0.7)
    parser.add_argument("--pipeline", choices=("auto", "gpu", "legacy"), default="auto")
    parser.add_argument("--allow-flat", action="store_true", help="Allow isolated layers with low luminance variance")
    args = parser.parse_args()
    if args.profile and not args.profile.is_file():
        raise FileNotFoundError(f"sky profile does not exist: {args.profile}")
    prefix = args.label or args.mode
    BUILD.mkdir(parents=True, exist_ok=True)
    gl_path = BUILD / f"{prefix}-opengl.png"
    dx_path = BUILD / f"{prefix}-dx12.png"
    try:
        gl_image = capture_opengl(
            args.mode, args.quality, args.profile, args.tick, args.yaw, args.height_factor, gl_path)
        dx_image = capture_dx12(
            args.mode, args.quality, args.profile, args.tick, args.yaw, args.height_factor,
            dx_path, pipeline=args.pipeline)
        gl_metrics = metrics(gl_image)
        dx_metrics = metrics(dx_image)
        if not args.allow_flat and min(gl_metrics["standardDeviation"], dx_metrics["standardDeviation"]) < 4:
            raise AssertionError(f"blank or flat sky: OpenGL={gl_metrics}, DX12={dx_metrics}")
        difference = ImageStat.Stat(ImageChops.difference(gl_image, dx_image)).mean
        if max(difference) > 0.25:
            raise AssertionError(f"OpenGL/DX12 sky mismatch: {difference}")
        comparison = Image.new("RGB", (2560, 750), (6, 9, 16))
        comparison.paste(gl_image, (0, 30))
        comparison.paste(dx_image, (1280, 30))
        draw = ImageDraw.Draw(comparison)
        camera_label = f"tick {args.tick} | yaw {args.yaw:.3f} | height {args.height_factor:.3f}"
        draw.text((12, 8), f"OpenGL | {args.mode} | {args.quality} | {camera_label}", fill=(230, 235, 245))
        draw.text((1292, 8), f"DX12 | {args.mode} | {args.quality} | {camera_label}", fill=(230, 235, 245))
        output = BUILD / f"{prefix}-comparison.png"
        comparison.save(output, optimize=True)
        report = {
            "mode": args.mode,
            "quality": args.quality,
            "tick": args.tick,
            "camera": {
                "yaw": args.yaw,
                "heightFactor": args.height_factor,
                "distance": 25,
                "fovDegrees": 60,
            },
            "openGL": gl_metrics,
            "dx12": dx_metrics,
            "meanAbsoluteRgbDifference": [round(value, 3) for value in difference],
            "comparison": str(output),
        }
        (BUILD / f"{prefix}-metrics.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
        print(f"sky_visual_compare: PASS: {json.dumps(report)}")
    finally:
        stop_gradle()


if __name__ == "__main__":
    main()
