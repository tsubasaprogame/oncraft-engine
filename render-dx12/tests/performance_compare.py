"""Compare live OpenGL and DX12 clients near 1920x1080 without VSync.

Both clients now write the common benchmark report v1. The harness validates
each report with ``tools/render_benchmark.py`` and compares the metrics only
after checking that the metadata differs solely in the fields that must differ
between the clients (``client`` and ``runtime``). A scene, seed, resolution or
present-mode mismatch is an error, not a warning.

The window manager may reduce the DX12 client height to fit the desktop, so
the script records the real client size and rejects an unexpected one.
"""
from __future__ import annotations

import ctypes
from ctypes import wintypes
import json
import os
from pathlib import Path
import shutil
import socket
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[2]
BUILD = ROOT / "render-dx12" / "build"
EXE = BUILD / "Debug" / "oncraft-render-dx12.exe"
PORT = 4765
BENCHMARK_SECONDS = 60
BENCHMARK_WARMUP_SECONDS = 5
SCENE = "live-bridge"

sys.path.insert(0, str(ROOT))
from tools import render_benchmark as rb  # noqa: E402

user32 = ctypes.WinDLL("user32", use_last_error=True)
user32.SetProcessDPIAware()
EnumWindowsProc = ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
user32.GetWindowThreadProcessId.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.DWORD)]
user32.IsWindowVisible.argtypes = [wintypes.HWND]
user32.IsWindowVisible.restype = wintypes.BOOL
user32.SetWindowPos.argtypes = [wintypes.HWND, wintypes.HWND, ctypes.c_int, ctypes.c_int, ctypes.c_int, ctypes.c_int, wintypes.UINT]
user32.GetClientRect.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.RECT)]
user32.AdjustWindowRect.argtypes = [ctypes.POINTER(wintypes.RECT), wintypes.DWORD, wintypes.BOOL]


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


def wait_for_bridge(process: subprocess.Popen) -> None:
    deadline = time.monotonic() + 120
    while time.monotonic() < deadline:
        if process.poll() is not None:
            raise RuntimeError("bridge exited before opening its port")
        try:
            with socket.create_connection(("127.0.0.1", PORT), timeout=0.25):
                return
        except OSError:
            time.sleep(0.25)
    raise TimeoutError("bridge did not open its port")


def find_window(pid: int) -> wintypes.HWND | None:
    found: list[wintypes.HWND] = []

    @EnumWindowsProc
    def visit(hwnd: wintypes.HWND, _: wintypes.LPARAM) -> bool:
        if not user32.IsWindowVisible(hwnd):
            return True
        window_pid = wintypes.DWORD()
        user32.GetWindowThreadProcessId(hwnd, ctypes.byref(window_pid))
        if window_pid.value == pid:
            found.append(hwnd)
            return False
        return True

    user32.EnumWindows(visit, 0)
    return found[0] if found else None


def resize_dx12_client(process: subprocess.Popen) -> tuple[int, int, float]:
    deadline = time.monotonic() + 30
    while time.monotonic() < deadline:
        if process.poll() is not None:
            raise RuntimeError(f"DX12 exited early with code {process.returncode}")
        hwnd = find_window(process.pid)
        if hwnd:
            started = time.monotonic()
            user32.GetWindowLongW.argtypes = [wintypes.HWND, ctypes.c_int]
            user32.GetWindowLongW.restype = ctypes.DWORD
            style = user32.GetWindowLongW(hwnd, -16)
            window_rect = wintypes.RECT(0, 0, 1920, 1080)
            if not user32.AdjustWindowRect(ctypes.byref(window_rect), style, False):
                raise ctypes.WinError(ctypes.get_last_error())
            if not user32.SetWindowPos(
                hwnd, None, window_rect.left, window_rect.top,
                window_rect.right - window_rect.left, window_rect.bottom - window_rect.top,
                0x0004,
            ):
                raise ctypes.WinError(ctypes.get_last_error())
            time.sleep(0.5)
            client = wintypes.RECT()
            if not user32.GetClientRect(hwnd, ctypes.byref(client)):
                raise ctypes.WinError(ctypes.get_last_error())
            return client.right - client.left, client.bottom - client.top, started
        time.sleep(0.05)
    raise TimeoutError("DX12 window was not created")


def git_commit() -> str:
    result = subprocess.run(
        ["git", "rev-parse", "HEAD"],
        cwd=ROOT,
        capture_output=True,
        text=True,
        check=True,
    )
    return result.stdout.strip()


def require_report(path: Path) -> dict:
    if not path.exists():
        raise RuntimeError(f"benchmark report was not written: {path}")
    return rb.validate_report(rb.load_report(path))


environment = os.environ.copy()
environment["JAVA_HOME"] = str(Path.home() / ".jdks" / "ms-21.0.12.1")
commit = git_commit()
bridge = None
opengl = None
dx12 = None

try:
    with (BUILD / "bridge-performance.log").open("w", encoding="utf-8") as bridge_log:
        bridge = subprocess.Popen(
            ["cmd", "/c", "gradlew.bat", ":render-bridge:run", f"-Doncraft.render.port={PORT}", "--console=plain"],
            cwd=ROOT,
            env=environment,
            stdout=bridge_log,
            stderr=subprocess.STDOUT,
        )
        wait_for_bridge(bridge)

        with (BUILD / "opengl-performance.log").open("w", encoding="utf-8") as opengl_log:
            opengl = subprocess.Popen(
                [
                    "cmd", "/c", "gradlew.bat", ":render-lwjgl:run",
                    f"-Doncraft.render.port={PORT}",
                    "-Doncraft.render.benchmark=true",
                    "-Doncraft.render.vsync=false",
                    f"-Doncraft.render.scene={SCENE}",
                    "-Doncraft.render.seed=0",
                    f"-Doncraft.render.commit={commit}",
                    "--console=plain",
                ],
                cwd=ROOT,
                env=environment,
                stdout=opengl_log,
                stderr=subprocess.STDOUT,
            )
            opengl.wait(timeout=180)
            if opengl.returncode != 0:
                raise RuntimeError(f"OpenGL benchmark failed with code {opengl.returncode}")
        gl_source = ROOT / "build" / "reports" / "render" / "frame.txt"
        shutil.copyfile(gl_source, BUILD / "performance-opengl.txt")
        gl_json_source = ROOT / "build" / "reports" / "render" / "frame.json"
        shutil.copyfile(gl_json_source, BUILD / "performance-opengl.json")
        gl_report = require_report(BUILD / "performance-opengl.json")
        if gl_report.get("stopReason") != "DURATION":
            raise AssertionError(f"unexpected OpenGL stop reason: {gl_report.get('stopReason')}")
        print(f"OpenGL: {json.dumps(gl_report, ensure_ascii=False)}", flush=True)

        with (BUILD / "dx12-performance.log").open("w", encoding="utf-8") as dx12_log:
            dx12 = subprocess.Popen(
                [
                    str(EXE),
                    "--port", str(PORT),
                    "--benchmark-seconds", str(BENCHMARK_SECONDS),
                    "--warmup-seconds", str(BENCHMARK_WARMUP_SECONDS),
                    "--benchmark-scene", SCENE,
                    "--benchmark-seed", "0",
                    "--benchmark-report", str(BUILD / "performance-dx12.json"),
                ],
                cwd=ROOT,
                stdout=dx12_log,
                stderr=subprocess.STDOUT,
            )
            width, height, started = resize_dx12_client(dx12)
            dx12.wait(timeout=240)
            elapsed = time.monotonic() - started
            if dx12.returncode != 0:
                raise RuntimeError(f"DX12 benchmark failed with code {dx12.returncode}")
        if width != 1920 or not 1000 <= height <= 1080:
            raise AssertionError(f"unexpected DX12 client size: {width}x{height}")
        dx_report = require_report(BUILD / "performance-dx12.json")
        if dx_report.get("stopReason") != "DURATION":
            raise AssertionError(f"unexpected DX12 stop reason: {dx_report.get('stopReason')}")
        print(f"DX12: {json.dumps(dx_report, ensure_ascii=False)}", flush=True)

        # client/runtime differ by construction; everything else must match.
        comparison = rb.compare_reports(
            gl_report, dx_report, allow_metadata_mismatch=True,
        )
        unexpected = set(comparison["metadataMismatches"]) - {"client", "runtime"}
        if unexpected:
            raise AssertionError(
                "reports are not comparable: " + ", ".join(sorted(unexpected)),
            )
        summary = {
            "wallSecondsIncludingRendererInit": round(elapsed, 3),
            "metadataMismatches": comparison["metadataMismatches"],
            "deltas": comparison["deltas"],
        }
        (BUILD / "performance-dx12-summary.json").write_text(
            json.dumps(summary, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
        )
        print(f"performance_compare: PASS {json.dumps(summary, ensure_ascii=False)}", flush=True)
finally:
    stop_tree(dx12)
    stop_tree(opengl)
    stop_tree(bridge)
    subprocess.run(
        ["cmd", "/c", "gradlew.bat", "--stop", "--console=plain"],
        cwd=ROOT,
        env=environment,
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
        check=False,
        timeout=30,
    )
