"""Small Win32 window capture helpers for native render acceptance tests."""
from __future__ import annotations

import ctypes
from ctypes import wintypes
import time

from PIL import Image

WM_CLOSE = 0x0010
PW_RENDERFULLCONTENT = 2
SRCCOPY = 0x00CC0020
user32 = ctypes.WinDLL("user32", use_last_error=True)
gdi32 = ctypes.WinDLL("gdi32", use_last_error=True)
user32.SetProcessDPIAware()
EnumWindowsProc = ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
user32.GetWindowThreadProcessId.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.DWORD)]
user32.GetClassNameW.argtypes = [wintypes.HWND, wintypes.LPWSTR, ctypes.c_int]
user32.GetClassNameW.restype = ctypes.c_int
user32.GetWindowTextLengthW.argtypes = [wintypes.HWND]
user32.GetWindowTextLengthW.restype = ctypes.c_int
user32.GetWindowTextW.argtypes = [wintypes.HWND, wintypes.LPWSTR, ctypes.c_int]
user32.GetWindowTextW.restype = ctypes.c_int
user32.IsWindowVisible.argtypes = [wintypes.HWND]
user32.IsWindowVisible.restype = wintypes.BOOL
user32.GetWindowRect.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.RECT)]
user32.GetClientRect.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.RECT)]
user32.ClientToScreen.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.POINT)]
user32.PostMessageW.argtypes = [wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM]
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
gdi32.BitBlt.argtypes = [
    wintypes.HDC,
    ctypes.c_int,
    ctypes.c_int,
    ctypes.c_int,
    ctypes.c_int,
    wintypes.HDC,
    ctypes.c_int,
    ctypes.c_int,
    wintypes.DWORD,
]
gdi32.BitBlt.restype = wintypes.BOOL
user32.GetDC.argtypes = [wintypes.HWND]
user32.GetDC.restype = wintypes.HDC
user32.ReleaseDC.restype = ctypes.c_int
user32.ShowWindow.argtypes = [wintypes.HWND, ctypes.c_int]
user32.SetForegroundWindow.argtypes = [wintypes.HWND]
user32.SetForegroundWindow.restype = wintypes.BOOL


def find_window(pid: int) -> wintypes.HWND | None:
    """Вернуть самое крупное окно процесса, кроме его консоли.

    Консольный window host тоже принадлежит запущенному exe, поэтому простой
    фильтр по pid возвращал окно консоли вместо окна игры.
    """
    found: list[tuple[int, wintypes.HWND]] = []
    buffer = ctypes.create_unicode_buffer(256)

    @EnumWindowsProc
    def visit(hwnd: wintypes.HWND, _: wintypes.LPARAM) -> bool:
        window_pid = wintypes.DWORD()
        user32.GetWindowThreadProcessId(hwnd, ctypes.byref(window_pid))
        if window_pid.value != pid or not user32.IsWindowVisible(hwnd):
            return True
        if user32.GetWindowTextLengthW(hwnd) == 0:
            return True
        if user32.GetClassNameW(hwnd, buffer, len(buffer)):
            if buffer.value in ("ConsoleWindowClass", "CASCADIA_HOSTING_WINDOW_CLASS"):
                return True
        rect = wintypes.RECT()
        if not user32.GetWindowRect(hwnd, ctypes.byref(rect)):
            return True
        area = max(0, rect.right - rect.left) * max(0, rect.bottom - rect.top)
        found.append((area, hwnd))
        return True

    user32.EnumWindows(visit, 0)
    if not found:
        return None
    return max(found, key=lambda item: item[0])[1]


def wait_window(process, timeout: float = 20) -> wintypes.HWND:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if process.poll() is not None:
            raise RuntimeError(f"client exited early with code {process.returncode}")
        hwnd = find_window(process.pid)
        if hwnd:
            return hwnd
        time.sleep(0.05)
    raise TimeoutError("client window was not created")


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
        image = Image.frombuffer(
            "RGB", (width, height), data, "raw", "BGRX", 0, 1
        ).copy()
        return crop_client_area(hwnd, image, rect)
    finally:
        gdi32.SelectObject(memory_dc, old_object)
        gdi32.DeleteObject(bitmap)
        gdi32.DeleteDC(memory_dc)
        user32.ReleaseDC(hwnd, window_dc)


def crop_client_area(
    hwnd: wintypes.HWND, image: Image.Image, window_rect: wintypes.RECT
) -> Image.Image:
    """Оставить в снимке только клиентскую область окна.

    PrintWindow возвращает всё окно с заголовком, а клиенты задают размер
    именно клиентской области. Без обрезки Rust (winit) и C++ (Win32)
    снимки одного кадра имели бы разные размеры и сдвиг композиции.
    """
    client = wintypes.RECT()
    if not user32.GetClientRect(hwnd, ctypes.byref(client)):
        return image
    origin = wintypes.POINT(0, 0)
    if not user32.ClientToScreen(hwnd, ctypes.byref(origin)):
        return image
    offset_x = origin.x - window_rect.left
    offset_y = origin.y - window_rect.top
    width = client.right - client.left
    height = client.bottom - client.top
    if (width, height) == image.size:
        return image
    if width <= 0 or height <= 0:
        return image
    if (
        offset_x < 0
        or offset_y < 0
        or offset_x + width > image.width
        or offset_y + height > image.height
    ):
        return image
    return image.crop((offset_x, offset_y, offset_x + width, offset_y + height))


def capture_screen_region(hwnd: wintypes.HWND) -> Image.Image:
    """Снять видимую область окна с экрана.

    Для flip-model swap chain PrintWindow иногда возвращает пустую серую
    поверхность. Экранный BitBlt видит уже показанный кадр; окно должно быть
    на переднем плане, иначе в снимок попадёт перекрывающее окно.
    """
    rect = wintypes.RECT()
    if not user32.GetWindowRect(hwnd, ctypes.byref(rect)):
        raise ctypes.WinError(ctypes.get_last_error())
    width, height = rect.right - rect.left, rect.bottom - rect.top
    screen_dc = user32.GetDC(None)
    memory_dc = gdi32.CreateCompatibleDC(screen_dc)
    bitmap = gdi32.CreateCompatibleBitmap(screen_dc, width, height)
    if not screen_dc or not memory_dc or not bitmap:
        raise ctypes.WinError(ctypes.get_last_error())
    old_object = gdi32.SelectObject(memory_dc, bitmap)
    try:
        if not gdi32.BitBlt(
            memory_dc, 0, 0, width, height, screen_dc, rect.left, rect.top, SRCCOPY
        ):
            raise ctypes.WinError(ctypes.get_last_error())
        data = ctypes.create_string_buffer(width * height * 4)
        copied = gdi32.GetBitmapBits(bitmap, len(data), data)
        if copied != len(data):
            raise RuntimeError(f"GetBitmapBits copied {copied} of {len(data)} bytes")
        image = Image.frombuffer(
            "RGB", (width, height), data, "raw", "BGRX", 0, 1
        ).copy()
        return crop_client_area(hwnd, image, rect)
    finally:
        gdi32.SelectObject(memory_dc, old_object)
        gdi32.DeleteObject(bitmap)
        gdi32.DeleteDC(memory_dc)
        user32.ReleaseDC(None, screen_dc)


def colorful_pixels(image: Image.Image) -> int:
    return sum(
        1
        for red, green, blue in image.get_flattened_data()
        if max(red, green, blue) - min(red, green, blue) > 40
    )


def capture_best(hwnd: wintypes.HWND, prefer_visible: bool = True) -> Image.Image:
    """PrintWindow, а при лучшем результате — снимок видимой области.

    PrintWindow для flip-model swap chain иногда возвращает пустую серую
    поверхность или кадр в уменьшенном масштабе. Экранный BitBlt видит уже
    показанный кадр, поэтому из двух снимков берётся тот, где больше цветных
    пикселей. Окно перед вызовом должно быть на переднем плане.
    """
    image = capture_window(hwnd)
    if not prefer_visible:
        return image
    # SW_RESTORE, not SW_SHOW: a minimized window keeps its DWM thumbnail,
    # and PrintWindow then renders a small scaled frame on a gray background.
    user32.ShowWindow(hwnd, 9)
    user32.SetForegroundWindow(hwnd)
    time.sleep(0.1)
    try:
        visible = capture_screen_region(hwnd)
    except OSError:
        return image
    return visible if colorful_pixels(visible) > colorful_pixels(image) else image


def describe_window(hwnd: wintypes.HWND) -> str:
    """Класс и заголовок окна для диагностики зависшего запуска."""
    class_buffer = ctypes.create_unicode_buffer(256)
    title_buffer = ctypes.create_unicode_buffer(512)
    user32.GetClassNameW(hwnd, class_buffer, len(class_buffer))
    user32.GetWindowTextW(hwnd, title_buffer, len(title_buffer))
    return f"class={class_buffer.value!r} title={title_buffer.value!r}"


def close_window(process, hwnd=None) -> None:
    if process.poll() is not None:
        return
    hwnd = hwnd or find_window(process.pid)
    if hwnd:
        user32.PostMessageW(hwnd, WM_CLOSE, 0, 0)
    try:
        process.wait(timeout=5)
    except Exception:
        process.terminate()
        process.wait(timeout=5)
