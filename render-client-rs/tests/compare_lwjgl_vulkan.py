"""Capture the same live bridge scene in LWJGL (OpenGL) and Rust/wgpu Vulkan.

The bridge serves one client at a time, so the clients are captured
sequentially with the same camera and scene. The script records the snapshot
tick and body positions for both captures, builds a side-by-side image and a
coarse difference report. It does not require pixel identity: the goal is to
find composition, HUD and lighting differences between the reference and the
unified client.

Both backends run on the host: OpenGL and Vulkan are not D3D12, so the sandbox
rule in AGENTS.md does not apply.

Note: the capture path needs a host where the LWJGL window actually presents.
After the dxgmms2 incident the host WGL readback returned a stale desktop
frame; in that case run this gate on a healthy machine or in a permitted VM.
"""
from __future__ import annotations

import argparse
import ctypes
from ctypes import wintypes
import json
import os
from pathlib import Path
import socket
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[2]
RUST_EXE = ROOT / "render-client-rs" / "target" / "release" / "oncraft-native.exe"
DEFAULT_OUTPUT = ROOT / "render-client-rs" / "target" / "parity"
PORT = 4772
WM_CLOSE = 0x0010

sys.path.insert(0, str(ROOT / "render-dx12" / "tests"))
from PIL import Image, ImageChops, ImageDraw, ImageStat  # noqa: E402
from window_capture import (  # noqa: E402
    capture_best,
    close_window,
    wait_window,
)

user32 = ctypes.WinDLL("user32", use_last_error=True)
user32.GetWindowTextW.argtypes = [wintypes.HWND, wintypes.LPWSTR, ctypes.c_int]
user32.GetWindowTextW.restype = ctypes.c_int
user32.GetClassNameW.argtypes = [wintypes.HWND, wintypes.LPWSTR, ctypes.c_int]
user32.GetClassNameW.restype = ctypes.c_int
user32.PostMessageW.argtypes = [wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM]
EnumWindowsProc = ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)


def window_text(hwnd, class_name: bool = False) -> str:
    buffer = ctypes.create_unicode_buffer(512)
    if class_name:
        user32.GetClassNameW(hwnd, buffer, len(buffer))
    else:
        user32.GetWindowTextW(hwnd, buffer, len(buffer))
    return buffer.value


def find_glfw_window() -> wintypes.HWND | None:
    found: list[wintypes.HWND] = []

    @EnumWindowsProc
    def visit(hwnd, _):
        # The Gradle-launched Java process is a child, so search by title and
        # class instead of by our own PID.
        if "OnCraft" in window_text(hwnd) and "GLFW" in window_text(
            hwnd, class_name=True
        ).upper():
            found.append(hwnd)
            return False
        return True

    user32.EnumWindows(visit, 0)
    return found[0] if found else None


def wait_glfw_window(process: subprocess.Popen, timeout: float = 90) -> wintypes.HWND:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if process.poll() is not None:
            raise RuntimeError(f"LWJGL exited early with {process.returncode}")
        hwnd = find_glfw_window()
        if hwnd:
            return hwnd
        time.sleep(0.1)
    raise TimeoutError("LWJGL window was not created")


def read_snapshot() -> dict:
    with socket.create_connection(("127.0.0.1", PORT), timeout=5) as connection:
        connection.settimeout(5)
        pending = b""
        while b"\n" not in pending:
            chunk = connection.recv(65536)
            if not chunk:
                raise RuntimeError("bridge closed before sending a snapshot")
            pending += chunk
    return json.loads(pending.split(b"\n", 1)[0])


def wait_port(process: subprocess.Popen, timeout: float = 180) -> None:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if process.poll() is not None:
            raise RuntimeError(f"process exited early with {process.returncode}")
        try:
            with socket.create_connection(("127.0.0.1", PORT), timeout=0.25):
                return
        except OSError:
            time.sleep(0.25)
    raise TimeoutError(f"port {PORT} did not open")


def stop_tree(process: subprocess.Popen | None) -> None:
    if process is None or process.poll() is not None:
        return
    subprocess.run(
        ["taskkill", "/PID", str(process.pid), "/T", "/F"],
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
        check=False,
    )
    try:
        process.wait(timeout=10)
    except subprocess.TimeoutExpired:
        pass


def environment() -> dict:
    env = os.environ.copy()
    if "JAVA_HOME" not in env:
        candidate = Path.home() / ".jdks" / "ms-21.0.12.1"
        if candidate.exists():
            env["JAVA_HOME"] = str(candidate)
    return env


def start_bridge(log) -> subprocess.Popen:
    env = environment()
    env["JAVA_OPTS"] = (
        f"-Doncraft.render.port={PORT} "
        f"-Doncraft.render.startNear=earth "
        f"-Doncraft.templates.dir={ROOT / 'content' / 'templates'} "
        f"-Doncraft.systems.dir={ROOT / 'content' / 'systems'} "
        f"-Doncraft.saves.dir={DEFAULT_OUTPUT / 'saves'}"
    )
    installed = (
        ROOT
        / "render-bridge"
        / "build"
        / "install"
        / "render-bridge"
        / "bin"
        / "render-bridge.bat"
    )
    command = (
        [str(installed)]
        if installed.exists()
        else [
            "cmd",
            "/c",
            "gradlew.bat",
            ":render-bridge:run",
            f"-Doncraft.render.port={PORT}",
            "-Doncraft.render.startNear=earth",
            "--console=plain",
        ]
    )
    process = subprocess.Popen(
        command, cwd=ROOT, env=env, stdout=log, stderr=subprocess.STDOUT
    )
    wait_port(process)
    time.sleep(1.5)
    return process


def capture_lwjgl(log) -> tuple[Image.Image, dict]:
    process = subprocess.Popen(
        [
            "cmd",
            "/c",
            "gradlew.bat",
            ":render-lwjgl:run",
            f"-Doncraft.render.port={PORT}",
            "--console=plain",
        ],
        cwd=ROOT,
        env=environment(),
        stdout=log,
        stderr=subprocess.STDOUT,
    )
    hwnd = wait_glfw_window(process)
    try:
        time.sleep(3.0)
        image = capture_best(hwnd)
    finally:
        user32.PostMessageW(hwnd, WM_CLOSE, 0, 0)
        try:
            process.wait(timeout=20)
        except subprocess.TimeoutExpired:
            stop_tree(process)
    # The bridge serves one client at a time: probe after the window closed.
    snapshot = read_snapshot()
    state = {
        "tick": snapshot.get("tick"),
        "sequence": snapshot.get("sequence"),
        "location": snapshot.get("location", {}).get("kind"),
        "bodies": {
            body.get("id"): body.get("position") for body in snapshot.get("bodies", [])
        },
    }
    return image, state


def capture_rust(log) -> tuple[Image.Image, dict]:
    process = subprocess.Popen(
        [
            str(RUST_EXE),
            "--window",
            "--backend",
            "vulkan",
            "--port",
            str(PORT),
            "--no-audio",
            "--no-vsync",
            "--width",
            "1280",
            "--height",
            "720",
            # LWJGL OrbitCamera defaults: yaw 0.6, distance 70.
            "--camera-yaw",
            "0.6",
            "--camera-distance",
            "70",
            "--connect-seconds",
            "20",
        ],
        cwd=ROOT,
        stdout=log,
        stderr=subprocess.STDOUT,
    )
    hwnd = wait_window(process, timeout=60)
    try:
        time.sleep(3.0)
        image = capture_best(hwnd)
    finally:
        user32.PostMessageW(hwnd, WM_CLOSE, 0, 0)
        try:
            process.wait(timeout=10)
        except subprocess.TimeoutExpired:
            stop_tree(process)
    snapshot = read_snapshot()
    state = {
        "tick": snapshot.get("tick"),
        "sequence": snapshot.get("sequence"),
        "location": snapshot.get("location", {}).get("kind"),
        "bodies": {
            body.get("id"): body.get("position") for body in snapshot.get("bodies", [])
        },
    }
    return image, state


def grid(image: Image.Image) -> list[float]:
    gray = image.convert("L").resize((32, 18), Image.Resampling.BILINEAR)
    return [value / 255.0 for value in gray.get_flattened_data()]


def correlation(left: list[float], right: list[float]) -> float:
    if len(left) != len(right) or not left:
        return 0.0
    left_mean = sum(left) / len(left)
    right_mean = sum(right) / len(right)
    numerator = sum((a - left_mean) * (b - right_mean) for a, b in zip(left, right))
    left_norm = sum((a - left_mean) ** 2 for a in left) ** 0.5
    right_norm = sum((b - right_mean) ** 2 for b in right) ** 0.5
    return numerator / (left_norm * right_norm) if left_norm and right_norm else 0.0


def region_stats(
    reference: Image.Image, candidate: Image.Image, box: tuple[int, int, int, int]
) -> dict:
    left_mean = ImageStat.Stat(reference.crop(box)).mean
    right_mean = ImageStat.Stat(candidate.crop(box)).mean
    return {
        "referenceMean": [round(value, 2) for value in left_mean],
        "candidateMean": [round(value, 2) for value in right_mean],
        "delta": [round(c - r, 2) for r, c in zip(left_mean, right_mean)],
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    parser.add_argument("--min-correlation", type=float, default=0.80)
    args = parser.parse_args()
    if not RUST_EXE.exists():
        raise SystemExit(f"compare_lwjgl_vulkan: build the release client first: {RUST_EXE}")
    args.output.mkdir(parents=True, exist_ok=True)
    (args.output / "saves").mkdir(parents=True, exist_ok=True)
    bridge = None
    try:
        with (args.output / "bridge.log").open("w", encoding="utf-8") as bridge_log:
            bridge = start_bridge(bridge_log)
            with (args.output / "lwjgl.log").open("w", encoding="utf-8") as log:
                lwjgl_image, lwjgl_state = capture_lwjgl(log)
            lwjgl_image.save(args.output / "lwjgl.png", optimize=True)
            with (args.output / "rust.log").open("w", encoding="utf-8") as log:
                rust_image, rust_state = capture_rust(log)
            rust_image.save(args.output / "rust-vulkan.png", optimize=True)
    finally:
        stop_tree(bridge)
        subprocess.run(
            ["cmd", "/c", "gradlew.bat", "--stop", "--console=plain"],
            cwd=ROOT,
            env=environment(),
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
            check=False,
            timeout=30,
        )

    problems: list[str] = []
    if lwjgl_image.size != rust_image.size:
        problems.append(f"size differs: {lwjgl_image.size} != {rust_image.size}")
    left_grid = grid(lwjgl_image)
    right_grid = grid(rust_image)
    score = correlation(left_grid, right_grid)
    mad = sum(abs(a - b) for a, b in zip(left_grid, right_grid)) / len(left_grid)

    width, height = lwjgl_image.size
    regions = {
        "topHud": (0, 0, width, max(1, height // 8)),
        "center": (width // 8, height // 8, width - width // 8, height - height // 4),
        "bottomHud": (0, height - height // 4, width, height),
    }
    stats = {
        name: region_stats(lwjgl_image, rust_image, box)
        for name, box in regions.items()
    }
    ImageChops.difference(lwjgl_image, rust_image).save(
        args.output / "difference.png", optimize=True
    )
    side = Image.new("RGB", (width * 2 + 12, height + 30), (12, 16, 24))
    side.paste(lwjgl_image, (0, 30))
    side.paste(rust_image, (width + 12, 30))
    draw = ImageDraw.Draw(side)
    draw.text(
        (12, 8),
        f"LWJGL OpenGL — tick {lwjgl_state.get('tick')}",
        fill=(230, 235, 245),
    )
    draw.text(
        (width + 24, 8),
        f"Rust Vulkan — tick {rust_state.get('tick')}",
        fill=(230, 235, 245),
    )
    side.save(args.output / "side-by-side.png", optimize=True)

    report = {
        "lwjgl": {"image": str(args.output / "lwjgl.png"), **lwjgl_state},
        "rust": {"image": str(args.output / "rust-vulkan.png"), **rust_state},
        "gridCorrelation": round(score, 4),
        "gridMeanAbsoluteDifference": round(mad, 4),
        "regions": stats,
        "problems": problems,
        "passed": not problems and score >= args.min_correlation,
    }
    (args.output / "parity-report.json").write_text(
        json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
    )
    for name, value in stats.items():
        print(f"parity: {name} delta={value['delta']}", flush=True)
    print(
        f"parity: correlation={score:.3f} gridMad={mad:.3f} "
        f"lwjglTick={lwjgl_state.get('tick')} rustTick={rust_state.get('tick')}",
        flush=True,
    )
    print(f"parity: {'PASS' if report['passed'] else 'FAIL'} {args.output}", flush=True)
    return 0 if report["passed"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
