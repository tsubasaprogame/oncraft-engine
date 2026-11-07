"""Capture the demo window for visual inspection, then close only that process."""
from __future__ import annotations

import ctypes
from ctypes import wintypes
from pathlib import Path
import subprocess
import sys
import time

from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
EXE = ROOT / "render-dx12" / "build" / "Debug" / "oncraft-render-dx12.exe"
OUTPUT = ROOT / "render-dx12" / "build" / "demo.png"
WM_CLOSE = 0x0010
WM_MOUSEMOVE = 0x0200
WM_RBUTTONDOWN = 0x0204
WM_RBUTTONUP = 0x0205
WM_MOUSEWHEEL = 0x020A
MK_RBUTTON = 0x0002
SWP_NOMOVE = 0x0002
SWP_NOZORDER = 0x0004
PW_RENDERFULLCONTENT = 2

user32 = ctypes.WinDLL("user32", use_last_error=True)
gdi32 = ctypes.WinDLL("gdi32", use_last_error=True)
user32.SetProcessDPIAware()

EnumWindowsProc = ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
user32.GetWindowThreadProcessId.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.DWORD)]
user32.IsWindowVisible.argtypes = [wintypes.HWND]
user32.IsWindowVisible.restype = wintypes.BOOL
user32.GetWindowRect.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.RECT)]
user32.PostMessageW.argtypes = [wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM]
user32.SetWindowPos.argtypes = [wintypes.HWND, wintypes.HWND, ctypes.c_int, ctypes.c_int, ctypes.c_int, ctypes.c_int, wintypes.UINT]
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


def find_window(pid: int) -> wintypes.HWND | None:
    found: list[wintypes.HWND] = []

    @EnumWindowsProc
    def visit(hwnd: wintypes.HWND, _: wintypes.LPARAM) -> bool:
        window_pid = wintypes.DWORD()
        user32.GetWindowThreadProcessId(hwnd, ctypes.byref(window_pid))
        if window_pid.value == pid and user32.IsWindowVisible(hwnd):
            found.append(hwnd)
            return False
        return True

    user32.EnumWindows(visit, 0)
    return found[0] if found else None


def capture_window(hwnd: wintypes.HWND) -> Image.Image:
    rect = wintypes.RECT()
    if not user32.GetWindowRect(hwnd, ctypes.byref(rect)):
        raise ctypes.WinError(ctypes.get_last_error())
    width, height = rect.right - rect.left, rect.bottom - rect.top
    window_dc = user32.GetWindowDC(hwnd)
    memory_dc = gdi32.CreateCompatibleDC(window_dc)
    bitmap = gdi32.CreateCompatibleBitmap(window_dc, width, height)
    if not window_dc or not memory_dc or not bitmap:
        raise ctypes.WinError(ctypes.get_last_error())
    old_object = gdi32.SelectObject(memory_dc, bitmap)
    try:
        if not user32.PrintWindow(hwnd, memory_dc, PW_RENDERFULLCONTENT):
            raise ctypes.WinError(ctypes.get_last_error())
        data = ctypes.create_string_buffer(width * height * 4)
        copied = gdi32.GetBitmapBits(bitmap, len(data), data)
        if copied != len(data):
            raise RuntimeError(f"GetBitmapBits copied {copied} of {len(data)} bytes")
        return Image.frombuffer("RGB", (width, height), data, "raw", "BGRX", 0, 1).copy()
    finally:
        gdi32.SelectObject(memory_dc, old_object)
        gdi32.DeleteObject(bitmap)
        gdi32.DeleteDC(memory_dc)
        user32.ReleaseDC(hwnd, window_dc)


FEATURES = ROOT / "render-dx12" / "build" / "render-features.txt"
FEATURES.unlink(missing_ok=True)
process = subprocess.Popen([str(EXE), "--demo"], cwd=ROOT)
try:
    hwnd = None
    for _ in range(100):
        if process.poll() is not None:
            raise RuntimeError(f"demo exited early with code {process.returncode}")
        hwnd = find_window(process.pid)
        if hwnd:
            break
        time.sleep(0.05)
    if not hwnd:
        raise RuntimeError("demo window was not created")
    time.sleep(1.0)
    if "--require-sky" in sys.argv:
        feature_text = FEATURES.read_text(encoding="utf-8") if FEATURES.exists() else ""
        if "SKY OK textures=3" not in feature_text or "STARS OK count=49454" not in feature_text:
            raise AssertionError(f"sky/star features unavailable: {feature_text}")
        print("capture_demo: SKY OK / STARS OK")
    image = capture_window(hwnd)
    image.save(OUTPUT, optimize=True)
    client = image.crop((30, 60, image.width - 30, image.height - 30))
    bright_pixels = sum(
        1 for red, green, blue in client.get_flattened_data()
        if max(red, green, blue) > 40 and max(red, green, blue) - min(red, green, blue) > 15
    )
    print(f"capture_demo: {OUTPUT} {image.width}x{image.height} bright={bright_pixels}")
    if bright_pixels < 500:
        raise AssertionError(f"demo scene is blank: only {bright_pixels} colored pixels")
    right_edge = image.crop((image.width - 100, 60, image.width, image.height - 100))
    bottom_edge = image.crop((30, image.height - 100, image.width - 100, image.height))
    edge_brightness = max(
        channel_max
        for edge in (right_edge, bottom_edge)
        for _, channel_max in edge.getextrema()
    )
    if edge_brightness <= 10:
        raise AssertionError("DPI scaling leaves black bands at the window edges")

    start = (300 << 16) | 400
    finish = (320 << 16) | 500
    user32.PostMessageW(hwnd, WM_RBUTTONDOWN, MK_RBUTTON, start)
    user32.PostMessageW(hwnd, WM_MOUSEMOVE, MK_RBUTTON, finish)
    user32.PostMessageW(hwnd, WM_RBUTTONUP, 0, finish)
    user32.PostMessageW(hwnd, WM_MOUSEWHEEL, 120 << 16, 0)
    time.sleep(0.5)
    controlled = capture_window(hwnd)
    controlled_output = OUTPUT.with_name("demo-controls.png")
    controlled.save(controlled_output, optimize=True)
    if controlled.tobytes() == image.tobytes():
        raise AssertionError("camera drag and wheel did not change the rendered frame")
    print(f"capture_demo: camera controls changed frame: {controlled_output}")

    if not user32.SetWindowPos(hwnd, None, 0, 0, 960, 640, SWP_NOMOVE | SWP_NOZORDER):
        raise ctypes.WinError(ctypes.get_last_error())
    time.sleep(0.5)
    resized = capture_window(hwnd)
    resized_output = OUTPUT.with_name("demo-resized.png")
    resized.save(resized_output, optimize=True)
    resized_client = resized.crop((30, 60, resized.width - 30, resized.height - 30))
    resized_bright = sum(
        1 for red, green, blue in resized_client.get_flattened_data()
        if max(red, green, blue) > 40 and max(red, green, blue) - min(red, green, blue) > 15
    )
    print(f"capture_demo: {resized_output} {resized.width}x{resized.height} bright={resized_bright}")
    if resized_bright < 500:
        raise AssertionError(f"resized scene is blank: only {resized_bright} colored pixels")
finally:
    if process.poll() is None:
        hwnd = find_window(process.pid)
        if hwnd:
            user32.PostMessageW(hwnd, WM_CLOSE, 0, 0)
        try:
            process.wait(timeout=5)
        except subprocess.TimeoutExpired:
            process.terminate()
            process.wait(timeout=5)
    print(f"capture_demo: demo exit={process.returncode}")
