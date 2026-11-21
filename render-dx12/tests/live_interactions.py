"""Drive landing, facility, dialogue and activities through the real bridge."""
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

from window_capture import capture_window, close_window, wait_window

ROOT = Path(__file__).resolve().parents[2]
BUILD = ROOT / "render-dx12" / "build"
EXE = BUILD / "Debug" / "oncraft-render-dx12.exe"
LOG = BUILD / "bridge-interactions.log"
PORT = 4765
WM_KEYDOWN = 0x0100
WM_KEYUP = 0x0101
WM_LBUTTONDOWN = 0x0201
WM_LBUTTONUP = 0x0202

user32 = ctypes.WinDLL("user32", use_last_error=True)
user32.GetWindowTextW.argtypes = [wintypes.HWND, wintypes.LPWSTR, ctypes.c_int]
user32.GetWindowTextW.restype = ctypes.c_int
user32.GetClientRect.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.RECT)]
user32.GetClientRect.restype = wintypes.BOOL
user32.PostMessageW.argtypes = [wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM]


def window_title(hwnd) -> str:
    buffer = ctypes.create_unicode_buffer(1024)
    user32.GetWindowTextW(hwnd, buffer, len(buffer))
    return buffer.value


def key(hwnd, value: int) -> None:
    user32.PostMessageW(hwnd, WM_KEYDOWN, value, 0x00010001)
    user32.PostMessageW(hwnd, WM_KEYUP, value, 0xC0010001)


def wait_for_title(process, hwnd, kinds, timeout: float = 15, optional: bool = False) -> str | None:
    if isinstance(kinds, str):
        kinds = (kinds,)
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if process.poll() is not None:
            raise RuntimeError(f"DX12 exited early with code {process.returncode}")
        title = window_title(hwnd)
        if any(f"ACK {kind}" in title for kind in kinds):
            if "REJECTED" in title:
                raise AssertionError(f"command was rejected: {title}")
            return title
        time.sleep(0.05)
    if optional:
        return None
    raise TimeoutError(f"no accepted {kinds} ACK; title={window_title(hwnd)!r}")


def wait_for_bridge(process, timeout: float = 120) -> None:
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


def stop_tree(process) -> None:
    if process.poll() is not None:
        return
    subprocess.run(["taskkill", "/PID", str(process.pid), "/T", "/F"],
                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=False)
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

    def wait_for(self, predicate, timeout: float = 20) -> dict:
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


environment = os.environ.copy()
environment.setdefault("JAVA_HOME", str(Path.home() / ".jdks" / "ms-21.0.12.1"))
bridge = client = monitor = None
hwnd = None
try:
    with LOG.open("w", encoding="utf-8") as log:
        bridge_exe = os.environ.get("ONCRAFT_BRIDGE_EXE")
        if bridge_exe:
            # Sandbox: no Gradle, run the prebuilt application distribution.
            properties = f" -Doncraft.render.port={PORT} -Doncraft.render.startNear=earth"
            environment["JAVA_OPTS"] = environment.get("JAVA_OPTS", "") + properties
            bridge_command = [bridge_exe]
            bridge_cwd = os.environ.get("ONCRAFT_BRIDGE_CWD", str(ROOT))
        else:
            bridge_command = [
                "cmd", "/c", "gradlew.bat", ":render-bridge:run", f"-Doncraft.render.port={PORT}",
                "-Doncraft.render.startNear=earth", "--console=plain",
            ]
            bridge_cwd = ROOT
        bridge = subprocess.Popen(
            bridge_command,
            cwd=bridge_cwd, env=environment, stdout=log, stderr=subprocess.STDOUT,
        )
        wait_for_bridge(bridge)
        monitor = SnapshotMonitor()
        initial = monitor.wait_for(lambda snapshot: snapshot.get("location", {}).get("kind") == "SPACE")
        monitor.close()
        monitor = None

        client_command = [str(EXE), "--port", str(PORT)]
        if os.environ.get("ONCRAFT_FORCE_WARP") == "1":
            client_command += ["--adapter", "warp"]
        client = subprocess.Popen(client_command, cwd=ROOT)
        hwnd = wait_window(client)
        time.sleep(1)
        key(hwnd, ord("L"))
        print(wait_for_title(client, hwnd, "REQUEST_LANDING"))
        # Мост single-client и завершает pending docking сам. Второй
        # SnapshotMonitor во время работы клиента выбил бы его соединение,
        # а COMPLETE_LANDING может не появиться вовсе. Ждём PLANET по
        # поведению клиента: `1` уходит в ENTER_FACILITY только из PLANET.
        landing_ack = wait_for_title(
            client, hwnd, "COMPLETE_LANDING", timeout=4, optional=True,
        )
        print(landing_ack or "live_interactions: bridge completed landing directly")
        deadline = time.monotonic() + 25
        while True:
            key(hwnd, ord("1"))
            facility_ack = wait_for_title(
                client, hwnd, "ENTER_FACILITY", timeout=1, optional=True,
            )
            if facility_ack:
                print(facility_ack)
                break
            if time.monotonic() >= deadline:
                raise TimeoutError(
                    f"facility did not open; title={window_title(hwnd)!r}"
                )
        time.sleep(0.5)
        key(hwnd, ord("J"))
        print(wait_for_title(client, hwnd, "START_HUB_DIALOGUE"))
        time.sleep(0.5)
        capture_window(hwnd).save(BUILD / "live-dialogue.png", optimize=True)

        rect = wintypes.RECT()
        if not user32.GetClientRect(hwnd, ctypes.byref(rect)):
            raise ctypes.WinError(ctypes.get_last_error())
        # One 44 px choice with 24 px padding: its centre is height - 70.
        click_x, click_y = 100, rect.bottom - rect.top - 70
        coordinates = (click_y << 16) | click_x
        user32.PostMessageW(hwnd, WM_LBUTTONDOWN, 1, coordinates)
        user32.PostMessageW(hwnd, WM_LBUTTONUP, 0, coordinates)
        print(wait_for_title(client, hwnd, "CHOOSE_DIALOGUE"))
        key(hwnd, 0x09)  # Tab
        time.sleep(0.5)
        capture_window(hwnd).save(BUILD / "live-activities.png", optimize=True)
        key(hwnd, ord("1"))
        activity_ack = wait_for_title(
            client, hwnd, ("ACCEPT_ACTIVITY", "TURN_IN_ACTIVITY", "CHOOSE_ACTIVITY"),
            timeout=4, optional=True,
        )
        print(activity_ack or "live_interactions: no available activity action (allowed)")

        for _ in range(3):
            key(hwnd, 0x1B)  # Escape
            time.sleep(0.4)
        key(hwnd, ord("T"))
        print(wait_for_title(client, hwnd, "TAKEOFF"))
        close_window(client, hwnd)
        client = None

        monitor = SnapshotMonitor()
        final = monitor.wait_for(lambda snapshot: snapshot.get("sequence", 0) > initial["sequence"])
        if final.get("location", {}).get("kind") != "SPACE":
            raise AssertionError(f"takeoff did not return to space: {final.get('location')}")
        print(
            f"live_interactions: PASS sequence={initial['sequence']}->{final['sequence']} "
            f"activity_action={bool(activity_ack)} images=live-dialogue.png,live-activities.png"
        )
finally:
    if client is not None:
        close_window(client, hwnd)
    if monitor is not None:
        monitor.close()
    if bridge is not None:
        stop_tree(bridge)
    if not os.environ.get("ONCRAFT_BRIDGE_EXE"):
        subprocess.run(["cmd", "/c", "gradlew.bat", "--stop", "--console=plain"],
                       cwd=ROOT, env=environment, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                       check=False, timeout=30)
