"""Drive real DX12 window input and verify bridge ACKs and ship movement."""
from __future__ import annotations

import ctypes
from ctypes import wintypes
import json
import os
from pathlib import Path
import socket
import subprocess
import threading
import time

ROOT = Path(__file__).resolve().parents[2]
BUILD = ROOT / "render-dx12" / "build"
EXE = BUILD / "Debug" / "oncraft-render-dx12.exe"
LOG = BUILD / "bridge-commands.log"
PORT = 4763
WM_CLOSE = 0x0010
WM_KEYDOWN = 0x0100
WM_KEYUP = 0x0101
WM_LBUTTONDOWN = 0x0201
WM_LBUTTONUP = 0x0202
VK_SPACE = 0x20

user32 = ctypes.WinDLL("user32", use_last_error=True)
EnumWindowsProc = ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
user32.GetWindowThreadProcessId.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.DWORD)]
user32.IsWindowVisible.argtypes = [wintypes.HWND]
user32.IsWindowVisible.restype = wintypes.BOOL
user32.GetWindowTextW.argtypes = [wintypes.HWND, wintypes.LPWSTR, ctypes.c_int]
user32.GetWindowTextW.restype = ctypes.c_int
user32.GetClientRect.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.RECT)]
user32.PostMessageW.argtypes = [wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM]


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


def window_title(hwnd: wintypes.HWND) -> str:
    buffer = ctypes.create_unicode_buffer(1024)
    user32.GetWindowTextW(hwnd, buffer, len(buffer))
    return buffer.value


def wait_for_bridge(process: subprocess.Popen, timeout: float = 120) -> None:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if process.poll() is not None:
            raise RuntimeError(f"bridge exited early with code {process.returncode}; see {LOG}")
        try:
            with socket.create_connection(("127.0.0.1", PORT), timeout=0.25):
                return
        except OSError:
            time.sleep(0.25)
    raise TimeoutError(f"bridge did not open port {PORT}")


def stop_tree(process: subprocess.Popen) -> None:
    if process.poll() is not None:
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


class SnapshotMonitor:
    def __init__(self) -> None:
        self.socket = socket.create_connection(("127.0.0.1", PORT), timeout=5)
        self.socket.settimeout(1)
        self.latest: dict = {}
        self.lock = threading.Lock()
        self.running = True
        self.thread = threading.Thread(target=self._read, daemon=True)
        self.thread.start()

    def _read(self) -> None:
        pending = b""
        while self.running:
            try:
                chunk = self.socket.recv(65536)
                if not chunk:
                    return
                pending += chunk
                while b"\n" in pending:
                    raw, pending = pending.split(b"\n", 1)
                    message = json.loads(raw)
                    if "ships" in message and "sequence" in message:
                        with self.lock:
                            self.latest = message
            except socket.timeout:
                continue
            except (OSError, ValueError):
                if self.running:
                    raise

    def snapshot(self) -> dict:
        with self.lock:
            return json.loads(json.dumps(self.latest))

    def wait_for(self, predicate, timeout: float = 15) -> dict:
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            current = self.snapshot()
            if current and predicate(current):
                return current
            time.sleep(0.05)
        raise TimeoutError(f"snapshot condition not met; latest={self.snapshot()}")

    def close(self) -> None:
        self.running = False
        try:
            self.socket.shutdown(socket.SHUT_RDWR)
        except OSError:
            pass
        self.socket.close()
        self.thread.join(timeout=2)


def player_position(snapshot: dict) -> tuple[float, float]:
    player = next(ship for ship in snapshot["ships"] if ship.get("player"))
    return float(player["position"]["x"]), float(player["position"]["y"])


def wait_for_title(process: subprocess.Popen, hwnd: wintypes.HWND, kind: str, timeout: float = 10) -> str:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if process.poll() is not None:
            raise RuntimeError(f"DX12 exited early with code {process.returncode}")
        title = window_title(hwnd)
        if f"ACK {kind}" in title:
            if "REJECTED" in title:
                raise AssertionError(f"{kind} was rejected: {title}")
            return title
        time.sleep(0.05)
    raise TimeoutError(f"no accepted {kind} ACK in window title; title={window_title(hwnd)!r}")


environment = os.environ.copy()
environment["JAVA_HOME"] = str(Path.home() / ".jdks" / "ms-21.0.12.1")
bridge = None
client = None
monitor = None
hwnd = None

try:
    with LOG.open("w", encoding="utf-8") as log:
        bridge = subprocess.Popen(
            ["cmd", "/c", "gradlew.bat", ":render-bridge:run", f"-Doncraft.render.port={PORT}", "--console=plain"],
            cwd=ROOT,
            env=environment,
            stdout=log,
            stderr=subprocess.STDOUT,
        )
        wait_for_bridge(bridge)
        monitor = SnapshotMonitor()
        initial = monitor.wait_for(lambda snapshot: any(ship.get("player") for ship in snapshot["ships"]))
        start_x, start_y = player_position(initial)
        monitor.close()
        monitor = None

        client = subprocess.Popen([str(EXE), "--port", str(PORT)], cwd=ROOT)
        deadline = time.monotonic() + 10
        while not hwnd and time.monotonic() < deadline:
            if client.poll() is not None:
                raise RuntimeError(f"DX12 exited early with code {client.returncode}")
            hwnd = find_window(client.pid)
            time.sleep(0.05)
        if not hwnd:
            raise RuntimeError("DX12 window was not created")
        # Wait until renderer initialization and the first live snapshot are done.
        time.sleep(2)

        rect = wintypes.RECT()
        if not user32.GetClientRect(hwnd, ctypes.byref(rect)):
            raise ctypes.WinError(ctypes.get_last_error())
        click_x = int((rect.right - rect.left) * 0.65)
        click_y = int((rect.bottom - rect.top) * 0.55)
        coordinates = (click_y << 16) | click_x
        user32.PostMessageW(hwnd, WM_LBUTTONDOWN, 1, coordinates)
        user32.PostMessageW(hwnd, WM_LBUTTONUP, 0, coordinates)
        print(wait_for_title(client, hwnd, "SET_AUTOPILOT"))

        user32.PostMessageW(hwnd, WM_KEYDOWN, VK_SPACE, 0x00390001)
        user32.PostMessageW(hwnd, WM_KEYUP, VK_SPACE, 0xC0390001)
        print(wait_for_title(client, hwnd, "START_TURN"))

        # The bridge is single-client. Close DX12 before reconnecting the monitor.
        time.sleep(5)
        user32.PostMessageW(hwnd, WM_CLOSE, 0, 0)
        client.wait(timeout=5)
        monitor = SnapshotMonitor()
        moved = monitor.wait_for(
            lambda snapshot: any(ship.get("player") for ship in snapshot["ships"])
            and (lambda position: abs(position[0] - start_x) + abs(position[1] - start_y) > 0.5)(player_position(snapshot)),
            timeout=20,
        )
        end_x, end_y = player_position(moved)
        print(f"live_commands: PASS: player moved ({start_x:.1f},{start_y:.1f}) -> ({end_x:.1f},{end_y:.1f})")
finally:
    if client is not None and client.poll() is None:
        if hwnd:
            user32.PostMessageW(hwnd, WM_CLOSE, 0, 0)
        try:
            client.wait(timeout=5)
        except subprocess.TimeoutExpired:
            client.terminate()
            client.wait(timeout=5)
    if monitor is not None:
        monitor.close()
    if bridge is not None:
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
