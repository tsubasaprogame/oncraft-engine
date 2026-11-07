"""Compare live OpenGL and DX12 clients at 1920x1080 without VSync.

OpenGL reports render-thread frame intervals for 60 seconds. DX12 has no frame
interval recorder, so this harness measures wall time for a fixed frame count;
its internal Renderer::render CPU timing is saved separately.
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
import time

ROOT = Path(__file__).resolve().parents[2]
BUILD = ROOT / "render-dx12" / "build"
EXE = BUILD / "Debug" / "oncraft-render-dx12.exe"
PORT = 4765
DX_FRAMES = 6000

user32 = ctypes.WinDLL("user32", use_last_error=True)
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
            user32.GetWindowRect.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.RECT)]
            window_rect = wintypes.RECT()
            client_rect = wintypes.RECT()
            if not user32.GetWindowRect(hwnd, ctypes.byref(window_rect)):
                raise ctypes.WinError(ctypes.get_last_error())
            if not user32.GetClientRect(hwnd, ctypes.byref(client_rect)):
                raise ctypes.WinError(ctypes.get_last_error())
            frame_width = (window_rect.right - window_rect.left) - (client_rect.right - client_rect.left)
            frame_height = (window_rect.bottom - window_rect.top) - (client_rect.bottom - client_rect.top)
            if not user32.SetWindowPos(hwnd, None, 0, 0, 1920 + frame_width, 1080 + frame_height, 0x0002 | 0x0004):
                raise ctypes.WinError(ctypes.get_last_error())
            time.sleep(0.5)
            client = wintypes.RECT()
            if not user32.GetClientRect(hwnd, ctypes.byref(client)):
                raise ctypes.WinError(ctypes.get_last_error())
            return client.right - client.left, client.bottom - client.top, started
        time.sleep(0.05)
    raise TimeoutError("DX12 window was not created")


def parse_report(path: Path) -> dict[str, str]:
    result: dict[str, str] = {}
    for token in path.read_text(encoding="utf-8").split():
        if "=" in token:
            key, value = token.split("=", 1)
            result[key] = value
    return result


environment = os.environ.copy()
environment["JAVA_HOME"] = str(Path.home() / ".jdks" / "ms-21.0.12.1")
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
                    "--console=plain",
                ],
                cwd=ROOT,
                env=environment,
                stdout=opengl_log,
                stderr=subprocess.STDOUT,
            )
            opengl.wait(timeout=100)
            if opengl.returncode != 0:
                raise RuntimeError(f"OpenGL benchmark failed with code {opengl.returncode}")
        gl_source = ROOT / "build" / "reports" / "render" / "frame.txt"
        gl_target = BUILD / "performance-opengl.txt"
        shutil.copyfile(gl_source, gl_target)
        gl_report = parse_report(gl_target)
        if gl_report.get("stopReason") != "DURATION":
            raise AssertionError(f"unexpected OpenGL stop reason: {gl_report}")
        print(f"OpenGL: {gl_report}", flush=True)

        with (BUILD / "dx12-performance.log").open("w", encoding="utf-8") as dx12_log:
            dx12 = subprocess.Popen(
                [str(EXE), "--port", str(PORT), "--frames", str(DX_FRAMES)],
                cwd=ROOT,
                stdout=dx12_log,
                stderr=subprocess.STDOUT,
            )
            width, height, started = resize_dx12_client(dx12)
            dx12.wait(timeout=150)
            elapsed = time.monotonic() - started
            if dx12.returncode != 0:
                raise RuntimeError(f"DX12 benchmark failed with code {dx12.returncode}")
        if (width, height) != (1920, 1080):
            raise AssertionError(f"unexpected DX12 client size: {width}x{height}")
        dx_cpu = parse_report(BUILD / "render-smoke.txt")
        dx_report = {
            "frames": DX_FRAMES,
            "clientWidth": width,
            "clientHeight": height,
            "vsync": False,
            "wallSecondsIncludingRendererInit": round(elapsed, 3),
            "averageWallFpsIncludingRendererInit": round(DX_FRAMES / elapsed, 3),
            "rendererCallAverageMs": dx_cpu.get("avg_ms"),
            "rendererCallP95Ms": dx_cpu.get("p95_ms"),
        }
        (BUILD / "performance-dx12.json").write_text(
            json.dumps(dx_report, indent=2) + "\n", encoding="utf-8"
        )
        print(f"DX12: {dx_report}", flush=True)
        print("performance_compare: PASS", flush=True)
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
