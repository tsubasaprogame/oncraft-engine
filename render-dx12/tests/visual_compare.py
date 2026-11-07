"""Capture the same live bridge scene sequentially in OpenGL and DX12."""
from __future__ import annotations

import ctypes
from ctypes import wintypes
import os
from pathlib import Path
import socket
import subprocess
import time

from PIL import Image, ImageDraw, ImageGrab

ROOT = Path(__file__).resolve().parents[2]
BUILD = ROOT / "render-dx12" / "build"
EXE = BUILD / "Debug" / "oncraft-render-dx12.exe"
PORT = 4764
WM_CLOSE = 0x0010
SWP_NOMOVE = 0x0002
SWP_NOZORDER = 0x0004

user32 = ctypes.WinDLL("user32", use_last_error=True)
user32.SetProcessDPIAware()
EnumWindowsProc = ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
user32.GetWindowThreadProcessId.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.DWORD)]
user32.IsWindowVisible.argtypes = [wintypes.HWND]
user32.IsWindowVisible.restype = wintypes.BOOL
user32.GetWindowTextW.argtypes = [wintypes.HWND, wintypes.LPWSTR, ctypes.c_int]
user32.GetWindowTextW.restype = ctypes.c_int
user32.GetClassNameW.argtypes = [wintypes.HWND, wintypes.LPWSTR, ctypes.c_int]
user32.GetClassNameW.restype = ctypes.c_int
user32.GetWindowRect.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.RECT)]
user32.PostMessageW.argtypes = [wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM]
user32.SetWindowPos.argtypes = [wintypes.HWND, wintypes.HWND, ctypes.c_int, ctypes.c_int, ctypes.c_int, ctypes.c_int, wintypes.UINT]
user32.SetForegroundWindow.argtypes = [wintypes.HWND]


def window_text(hwnd: wintypes.HWND, class_name: bool = False) -> str:
    buffer = ctypes.create_unicode_buffer(1024)
    if class_name:
        user32.GetClassNameW(hwnd, buffer, len(buffer))
    else:
        user32.GetWindowTextW(hwnd, buffer, len(buffer))
    return buffer.value


def find_window(*, pid: int | None = None, glfw: bool = False) -> wintypes.HWND | None:
    found: list[wintypes.HWND] = []

    @EnumWindowsProc
    def visit(hwnd: wintypes.HWND, _: wintypes.LPARAM) -> bool:
        if not user32.IsWindowVisible(hwnd):
            return True
        if pid is not None:
            window_pid = wintypes.DWORD()
            user32.GetWindowThreadProcessId(hwnd, ctypes.byref(window_pid))
            if window_pid.value != pid:
                return True
        if glfw and not ("GLFW" in window_text(hwnd, True).upper() and "OnCraft" in window_text(hwnd)):
            return True
        found.append(hwnd)
        return False

    user32.EnumWindows(visit, 0)
    return found[0] if found else None


def wait_window(process: subprocess.Popen, *, pid: int | None = None, glfw: bool = False) -> wintypes.HWND:
    deadline = time.monotonic() + 60
    while time.monotonic() < deadline:
        if process.poll() is not None:
            raise RuntimeError(f"client exited early with code {process.returncode}")
        hwnd = find_window(pid=pid, glfw=glfw)
        if hwnd:
            return hwnd
        time.sleep(0.1)
    raise TimeoutError("client window was not created")


def capture(hwnd: wintypes.HWND, output: Path) -> Image.Image:
    if not user32.SetWindowPos(hwnd, None, 0, 0, 1280, 720, SWP_NOMOVE | SWP_NOZORDER):
        raise ctypes.WinError(ctypes.get_last_error())
    time.sleep(1)
    rect = wintypes.RECT()
    if not user32.GetWindowRect(hwnd, ctypes.byref(rect)):
        raise ctypes.WinError(ctypes.get_last_error())
    width, height = rect.right - rect.left, rect.bottom - rect.top

    gdi32 = ctypes.WinDLL("gdi32", use_last_error=True)
    user32.GetWindowDC.argtypes = [wintypes.HWND]
    user32.GetWindowDC.restype = wintypes.HDC
    user32.ReleaseDC.argtypes = [wintypes.HWND, wintypes.HDC]
    user32.PrintWindow.argtypes = [wintypes.HWND, wintypes.HDC, wintypes.UINT]
    user32.PrintWindow.restype = wintypes.BOOL
    gdi32.CreateCompatibleDC.argtypes = [wintypes.HDC]
    gdi32.CreateCompatibleDC.restype = wintypes.HDC
    gdi32.CreateCompatibleBitmap.argtypes = [wintypes.HDC, ctypes.c_int, ctypes.c_int]
    gdi32.CreateCompatibleBitmap.restype = wintypes.HBITMAP
    gdi32.SelectObject.argtypes = [wintypes.HDC, wintypes.HGDIOBJ]
    gdi32.SelectObject.restype = wintypes.HGDIOBJ
    gdi32.GetBitmapBits.argtypes = [wintypes.HBITMAP, wintypes.LONG, wintypes.LPVOID]
    gdi32.GetBitmapBits.restype = wintypes.LONG
    gdi32.DeleteObject.argtypes = [wintypes.HGDIOBJ]
    gdi32.DeleteDC.argtypes = [wintypes.HDC]

    window_dc = user32.GetWindowDC(hwnd)
    memory_dc = gdi32.CreateCompatibleDC(window_dc)
    bitmap = gdi32.CreateCompatibleBitmap(window_dc, width, height)
    if not window_dc or not memory_dc or not bitmap:
        raise ctypes.WinError(ctypes.get_last_error())
    old_object = gdi32.SelectObject(memory_dc, bitmap)
    try:
        if not user32.PrintWindow(hwnd, memory_dc, 2):
            raise ctypes.WinError(ctypes.get_last_error())
        data = ctypes.create_string_buffer(width * height * 4)
        copied = gdi32.GetBitmapBits(bitmap, len(data), data)
        if copied != len(data):
            raise RuntimeError(f"GetBitmapBits copied {copied} of {len(data)} bytes")
        image = Image.frombuffer("RGB", (width, height), data, "raw", "BGRX", 0, 1).copy()
    finally:
        gdi32.SelectObject(memory_dc, old_object)
        gdi32.DeleteObject(bitmap)
        gdi32.DeleteDC(memory_dc)
        user32.ReleaseDC(hwnd, window_dc)

    image.save(output, optimize=True)
    bright = sum(
        1 for red, green, blue in image.get_flattened_data()
        if max(red, green, blue) > 40 and max(red, green, blue) - min(red, green, blue) > 15
    )
    print(f"visual_compare: {output.name} {image.width}x{image.height} bright={bright}")
    if bright < 500:
        raise AssertionError(f"captured scene is blank: {output}")
    return image


def read_latest_snapshot() -> dict:
    import json

    with socket.create_connection(("127.0.0.1", PORT), timeout=5) as connection:
        connection.settimeout(5)
        pending = b""
        while b"\n" not in pending:
            chunk = connection.recv(65536)
            if not chunk:
                raise RuntimeError("bridge closed before sending a snapshot")
            pending += chunk
    return json.loads(pending.split(b"\n", 1)[0])


def wait_for_bridge(process: subprocess.Popen, timeout: float = 120) -> None:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if process.poll() is not None:
            raise RuntimeError(f"bridge exited early with code {process.returncode}")
        try:
            with socket.create_connection(("127.0.0.1", PORT), timeout=0.25):
                return
        except OSError:
            time.sleep(0.25)
    raise TimeoutError(f"bridge did not open port {PORT}")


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


environment = os.environ.copy()
environment["JAVA_HOME"] = str(Path.home() / ".jdks" / "ms-21.0.12.1")
bridge = None
opengl = None
dx12 = None

try:
    with (BUILD / "bridge-visual.log").open("w", encoding="utf-8") as bridge_log:
        bridge = subprocess.Popen(
            ["cmd", "/c", "gradlew.bat", ":render-bridge:run", f"-Doncraft.render.port={PORT}", "--console=plain"],
            cwd=ROOT,
            env=environment,
            stdout=bridge_log,
            stderr=subprocess.STDOUT,
        )
        wait_for_bridge(bridge)

        with (BUILD / "opengl-visual.log").open("w", encoding="utf-8") as opengl_log:
            opengl = subprocess.Popen(
                ["cmd", "/c", "gradlew.bat", ":render-lwjgl:run", f"-Doncraft.render.port={PORT}", "--console=plain"],
                cwd=ROOT,
                env=environment,
                stdout=opengl_log,
                stderr=subprocess.STDOUT,
            )
            gl_hwnd = wait_window(opengl, glfw=True)
            time.sleep(2)
            gl_image = capture(gl_hwnd, BUILD / "live-opengl.png")
            user32.PostMessageW(gl_hwnd, WM_CLOSE, 0, 0)
            try:
                opengl.wait(timeout=15)
            except subprocess.TimeoutExpired:
                stop_tree(opengl)
        gl_snapshot = read_latest_snapshot()

        dx12 = subprocess.Popen([str(EXE), "--port", str(PORT)], cwd=ROOT)
        dx_hwnd = wait_window(dx12, pid=dx12.pid)
        time.sleep(2)
        dx_image = capture(dx_hwnd, BUILD / "live-dx12.png")
        user32.PostMessageW(dx_hwnd, WM_CLOSE, 0, 0)
        dx12.wait(timeout=5)
        dx_snapshot = read_latest_snapshot()

    for label, snapshot in (("OpenGL", gl_snapshot), ("DX12", dx_snapshot)):
        positions = {body["id"]: body["position"] for body in snapshot["bodies"]}
        print(f"visual_compare: {label} sequence={snapshot['sequence']} tick={snapshot['tick']} phase={snapshot['worldPhase']} bodies={positions}")

    from PIL import ImageStat

    def planet_luma(image: Image.Image) -> float:
        red, green, blue = ImageStat.Stat(image.crop((825, 180, 875, 225))).mean
        return 0.2126 * red + 0.7152 * green + 0.0722 * blue

    gl_luma = planet_luma(gl_image)
    dx_luma = planet_luma(dx_image)
    print(f"visual_compare: planet luma OpenGL={gl_luma:.3f} DX12={dx_luma:.3f}")
    if dx_luma < gl_luma * 0.70:
        raise AssertionError(
            f"DX12 planet lighting is too dark: OpenGL={gl_luma:.3f}, DX12={dx_luma:.3f}"
        )

    comparison = Image.new("RGB", (gl_image.width + dx_image.width, max(gl_image.height, dx_image.height) + 30), (12, 16, 24))
    comparison.paste(gl_image, (0, 30))
    comparison.paste(dx_image, (gl_image.width, 30))
    draw = ImageDraw.Draw(comparison)
    draw.text((12, 8), "OpenGL - same bridge, sequential capture", fill=(230, 235, 245))
    draw.text((gl_image.width + 12, 8), "DX12 - same bridge, sequential capture", fill=(230, 235, 245))
    comparison.save(BUILD / "live-comparison.png", optimize=True)
    print(f"visual_compare: PASS: captures ready: {BUILD / 'live-comparison.png'}")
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
