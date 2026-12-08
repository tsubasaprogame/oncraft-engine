"""Capture the Rust/wgpu native window for composition acceptance.

The screenshot is not compared pixel by pixel with the reference: different
backends produce small raster differences. It proves that the shared scene,
camera, models, textures and B8 HUD actually reach the window instead of a
black surface, and produces an artifact for `compare_reference.py`.

The DX12 backend must run in Windows Sandbox with WARP per the project rule;
the script only launches the client with the requested backend.
"""
from __future__ import annotations

import argparse
import ctypes
from ctypes import wintypes
import os
from pathlib import Path
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[2]
DEFAULT_EXE = ROOT / "render-client-rs" / "target" / "release" / "oncraft-native.exe"
DEBUG_EXE = ROOT / "render-client-rs" / "target" / "debug" / "oncraft-native.exe"
DX12_EXE = ROOT / "render-dx12" / "build" / "Debug" / "oncraft-render-dx12.exe"
DEMO_SNAPSHOT = ROOT / "render-client-rs" / "fixtures" / "demo-scene-v1.json"
OUTPUT = ROOT / "render-client-rs" / "target" / "captures"

sys.path.insert(0, str(ROOT / "render-dx12" / "tests"))
from window_capture import (  # noqa: E402
    capture_best,
    capture_screen_region,
    capture_window,
    close_window,
    describe_window,
    wait_window,
)

user32 = ctypes.WinDLL("user32", use_last_error=True)
user32.ShowWindow.argtypes = [wintypes.HWND, ctypes.c_int]
user32.SetForegroundWindow.argtypes = [wintypes.HWND]
user32.SetForegroundWindow.restype = wintypes.BOOL


def executable(path: Path | None) -> Path:
    if path is not None:
        if not path.exists():
            raise SystemExit(f"capture_native: client is missing: {path}")
        return path
    if DEFAULT_EXE.exists():
        return DEFAULT_EXE
    if DEBUG_EXE.exists():
        return DEBUG_EXE
    raise SystemExit("capture_native: build oncraft-native first")


def scene_argument(scene: str) -> tuple[str, Path | None]:
    if scene in ("demo", "default"):
        return "demo", None
    path = Path(scene)
    if path.exists():
        return path.stem, path
    raise SystemExit(f"capture_native: scene is neither 'demo' nor a file: {scene}")


def wait_for_first_frame(log_path: Path, timeout: float, process=None) -> None:
    """Wait until the client reports a presented frame.

    A created window can stay an empty gray surface for many seconds while
    WARP compiles shaders; a brightness threshold alone accepts that surface.
    """
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if process is not None and process.poll() is not None:
            tail = ""
            if log_path.exists():
                tail = log_path.read_text(encoding="utf-8", errors="replace")[-800:]
            raise AssertionError(
                f"client exited with {process.returncode} before its first frame: {tail}"
            )
        if log_path.exists():
            text = log_path.read_text(encoding="utf-8", errors="replace")
            if "first frame presented" in text or "FRAME: first presented" in text:
                return
        time.sleep(0.2)
    raise AssertionError(f"client did not present its first frame in {timeout:.0f}s")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--client", choices=("rust", "cpp"), default="rust")
    parser.add_argument("--backend", choices=("auto", "dx12", "vulkan", "gl"), default="dx12")
    parser.add_argument("--scene", default="demo", help="'demo' or a SNAPSHOT JSON file")
    parser.add_argument("--exe", type=Path, default=None)
    parser.add_argument("--output", type=Path, default=None)
    parser.add_argument("--width", type=int, default=1600)
    parser.add_argument("--height", type=int, default=900)
    parser.add_argument("--settle-seconds", type=float, default=2.0)
    parser.add_argument("--capture-timeout", type=float, default=30.0)
    parser.add_argument("--first-frame-timeout", type=float, default=90.0)
    parser.add_argument("--min-bright-pixels", type=int, default=500)
    parser.add_argument("--min-color-pixels", type=int, default=2000)
    parser.add_argument("--min-non-black-ratio", type=float, default=0.20)
    args = parser.parse_args()

    scene_name, scene_path = scene_argument(args.scene)
    output = args.output or OUTPUT / f"{args.client}-{args.backend}-{scene_name}.png"
    output.parent.mkdir(parents=True, exist_ok=True)
    report_path = output.with_suffix(".txt")

    snapshot_path = scene_path or DEMO_SNAPSHOT
    if args.client == "cpp":
        exe = args.exe or DX12_EXE
        if not exe.exists():
            raise SystemExit(f"capture_native: C++ client is missing: {exe}")
        command = [
            str(exe),
            "--snapshot", str(snapshot_path),
            "--no-audio",
            "--benchmark-seconds", "120",
            "--width", str(args.width),
            "--height", str(args.height),
            "--camera-yaw", "0",
            "--camera-distance", "30",
            "--benchmark-scene", scene_name,
        ]
    else:
        command = [
            str(executable(args.exe)),
            "--window",
            "--backend", args.backend,
            "--demo",
            *(["--scene", str(snapshot_path)] if scene_path is not None else []),
            "--no-audio",
            # The capture loop retries a black PrintWindow for up to
            # --capture-timeout; the client must outlive that window.
            "--connect-seconds", "120",
            "--width", str(args.width),
            "--height", str(args.height),
            "--no-vsync",
        ]
    if os.environ.get("ONCRAFT_FORCE_WARP") == "1" and args.backend in ("auto", "dx12"):
        command += ["--adapter", "warp"]

    client_log_path = output.with_suffix(".client.log")
    client_log = client_log_path.open("w", encoding="utf-8")
    process = subprocess.Popen(command, cwd=ROOT, stdout=client_log, stderr=subprocess.STDOUT)
    hwnd = None
    try:
        hwnd = wait_window(process, timeout=30)
        if args.client == "rust":
            try:
                wait_for_first_frame(client_log_path, args.first_frame_timeout, process)
            except AssertionError as error:
                # Save what the window actually shows: a dialog or an empty
                # gray surface is the usual reason for a missing first frame.
                try:
                    timeout_shot = capture_window(hwnd)
                except OSError:
                    timeout_shot = capture_screen_region(hwnd)
                timeout_shot.save(output.with_suffix(".timeout.png"), optimize=True)
                raise AssertionError(f"{error}; {describe_window(hwnd)}") from None
        else:
            # The C++ reference is a Windows-subsystem executable: its stdout
            # and stderr handles are not inherited, so only the window can
            # prove that a frame was presented. The color threshold below
            # rejects the empty gray surface.
            time.sleep(args.settle_seconds)
        # A background/occluded flip-model window may not be composited, so
        # PrintWindow would return a stale frame. Bring it to the foreground.
        user32.ShowWindow(hwnd, 9)  # SW_RESTORE
        user32.SetForegroundWindow(hwnd)
        # Let the first frames, texture upload and HUD atlas settle.
        time.sleep(args.settle_seconds)
        if process.poll() is not None:
            raise AssertionError(f"client exited before capture: {process.returncode}")
        # WARP may need several seconds for shader compilation and the first
        # present; a black PrintWindow is not yet a failed capture.
        deadline = time.monotonic() + args.capture_timeout
        while True:
            try:
                # Always compare PrintWindow with the visible screen frame:
                # a flip-model window can return a valid but scaled-down
                # frame whose color count still passes the minimum.
                image = capture_best(hwnd)
            except OSError:
                # A destroyed window is the client exiting; report that
                # instead of leaking WinError 1400 from GetWindowRect.
                if process.poll() is not None:
                    raise AssertionError(
                        f"client exited before capture: {process.returncode}"
                    ) from None
                raise
            pixels = list(image.get_flattened_data())
            bright_text = sum(1 for red, green, blue in pixels if min(red, green, blue) > 150)
            colorful = sum(
                1
                for red, green, blue in pixels
                if max(red, green, blue) - min(red, green, blue) > 40
            )
            non_black = sum(1 for red, green, blue in pixels if red + green + blue > 15)
            ready = (
                bright_text >= args.min_bright_pixels
                and colorful >= args.min_color_pixels
            )
            if ready or time.monotonic() >= deadline:
                break
            if process.poll() is not None:
                raise AssertionError(f"client exited before a non-black frame: {process.returncode}")
            time.sleep(0.5)
        image.save(output, optimize=True)
        ratio = non_black / max(1, len(pixels))
        summary = (
            f"client={args.client} backend={args.backend} scene={scene_name} width={image.width} "
            f"height={image.height} bright_text={bright_text} colorful={colorful} "
            f"non_black_ratio={ratio:.4f}\n"
        )
        report_path.write_text(summary, encoding="utf-8")
        print(f"capture_native: {summary.strip()} {output}", flush=True)
        if bright_text < args.min_bright_pixels:
            raise AssertionError(f"scene/HUD is blank: bright_text={bright_text}")
        if colorful < args.min_color_pixels:
            raise AssertionError(
                f"scene did not render (empty gray surface): colorful={colorful}"
            )
        if ratio < args.min_non_black_ratio:
            raise AssertionError(f"frame is mostly empty: non_black_ratio={ratio:.4f}")
    finally:
        close_window(process, hwnd)
        client_log.close()

    print("capture_native: PASS", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
