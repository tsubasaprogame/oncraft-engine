"""Drive DX12 combat input against the real combat stand and verify snapshots."""
from __future__ import annotations

import ctypes
from ctypes import wintypes
import json
import math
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
LOG = BUILD / "bridge-combat.log"
IMAGE = BUILD / "live-combat.png"
PORT = 4764
WM_KEYDOWN = 0x0100
WM_KEYUP = 0x0101
WM_LBUTTONDOWN = 0x0201
WM_LBUTTONUP = 0x0202
VK_SPACE = 0x20

user32 = ctypes.WinDLL("user32", use_last_error=True)
user32.GetWindowTextW.argtypes = [wintypes.HWND, wintypes.LPWSTR, ctypes.c_int]
user32.GetWindowTextW.restype = ctypes.c_int
user32.GetClientRect.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.RECT)]
user32.PostMessageW.argtypes = [wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM]


def window_title(hwnd) -> str:
    buffer = ctypes.create_unicode_buffer(1024)
    user32.GetWindowTextW(hwnd, buffer, len(buffer))
    return buffer.value


def wait_for_title(process, hwnd, kind: str, timeout: float = 12) -> str:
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
    raise TimeoutError(f"no accepted {kind} ACK; title={window_title(hwnd)!r}")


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
    subprocess.run(
        ["taskkill", "/PID", str(process.pid), "/T", "/F"],
        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=False,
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


def normalize(vector):
    length = math.sqrt(sum(value * value for value in vector))
    return tuple(value / length for value in vector)


def dot(left, right):
    return sum(a * b for a, b in zip(left, right))


def project_enemy(snapshot: dict, enemy: dict, width: int, height: int) -> tuple[int, int]:
    player = next(ship for ship in snapshot["ships"] if ship.get("player"))
    target = (player["position"]["x"] / 10, 0.0, -player["position"]["y"] / 10)
    yaw, distance = 0.6, 70.0
    eye = (target[0] + math.sin(yaw) * distance, distance * 0.7, target[2] + math.cos(yaw) * distance)
    z_axis = normalize(tuple(eye[index] - target[index] for index in range(3)))
    x_axis = normalize((z_axis[2], 0.0, -z_axis[0]))
    y_axis = (
        z_axis[1] * x_axis[2] - z_axis[2] * x_axis[1],
        z_axis[2] * x_axis[0] - z_axis[0] * x_axis[2],
        z_axis[0] * x_axis[1] - z_axis[1] * x_axis[0],
    )
    world = (enemy["position"]["x"] / 10, 0.65, -enemy["position"]["y"] / 10)
    relative = tuple(world[index] - eye[index] for index in range(3))
    depth = -dot(z_axis, relative)
    tangent = math.tan(math.radians(30))
    ndc_x = dot(x_axis, relative) / (depth * tangent * width / height)
    ndc_y = dot(y_axis, relative) / (depth * tangent)
    return round((ndc_x + 1) * width / 2), round((1 - ndc_y) * height / 2)


environment = os.environ.copy()
environment["JAVA_HOME"] = str(Path.home() / ".jdks" / "ms-21.0.12.1")
bridge = client = monitor = None
hwnd = None
try:
    with LOG.open("w", encoding="utf-8") as log:
        bridge = subprocess.Popen(
            ["cmd", "/c", "gradlew.bat", ":render-bridge:run", f"-Doncraft.render.port={PORT}",
             "-Doncraft.render.startNear=earth", "-Doncraft.render.combatStand=true", "--console=plain"],
            cwd=ROOT, env=environment, stdout=log, stderr=subprocess.STDOUT,
        )
        wait_for_bridge(bridge)
        monitor = SnapshotMonitor()
        initial = monitor.wait_for(lambda snapshot: sum(not ship.get("player") for ship in snapshot["ships"]) > 0)
        player = next(ship for ship in initial["ships"] if ship.get("player"))
        enemy = min(
            (ship for ship in initial["ships"] if not ship.get("player")),
            key=lambda ship: (ship["position"]["x"] - player["position"]["x"]) ** 2
            + (ship["position"]["y"] - player["position"]["y"]) ** 2,
        )
        initial_hull = {ship["id"]: ship["hullHp"] for ship in initial["ships"]}
        monitor.close()
        monitor = None

        client = subprocess.Popen([str(EXE), "--port", str(PORT)], cwd=ROOT)
        hwnd = wait_window(client)
        time.sleep(2)
        rect = wintypes.RECT()
        if not user32.GetClientRect(hwnd, ctypes.byref(rect)):
            raise ctypes.WinError(ctypes.get_last_error())
        width, height = rect.right - rect.left, rect.bottom - rect.top
        click_x, click_y = project_enemy(initial, enemy, width, height)
        if not (0 <= click_x < width and 0 <= click_y < height):
            raise AssertionError(f"enemy projection outside client: {(click_x, click_y)} vs {(width, height)}")

        user32.PostMessageW(hwnd, WM_KEYDOWN, ord("A"), 0x001E0001)
        user32.PostMessageW(hwnd, WM_KEYUP, ord("A"), 0xC01E0001)
        coordinates = (click_y << 16) | click_x
        user32.PostMessageW(hwnd, WM_LBUTTONDOWN, 1, coordinates)
        user32.PostMessageW(hwnd, WM_LBUTTONUP, 0, coordinates)
        print(wait_for_title(client, hwnd, "SET_WEAPON_TARGET"))

        user32.PostMessageW(hwnd, WM_KEYDOWN, VK_SPACE, 0x00390001)
        user32.PostMessageW(hwnd, WM_KEYUP, VK_SPACE, 0xC0390001)
        print(wait_for_title(client, hwnd, "START_TURN"))
        time.sleep(0.15)
        capture_window(hwnd).save(IMAGE, optimize=True)
        close_window(client, hwnd)
        client = None

        monitor = SnapshotMonitor()
        resolved = monitor.wait_for(lambda snapshot: snapshot.get("combat") and snapshot["combat"].get("lastShots"))
        assignments = resolved["combat"].get("weaponTargets", [])
        if not any(target.get("targetId") == enemy["id"] for target in assignments):
            raise AssertionError(f"enemy target missing after combat: {assignments}")
        final_hull = {ship["id"]: ship["hullHp"] for ship in resolved["ships"]}
        print(
            f"live_combat: PASS shots={len(resolved['combat']['lastShots'])} "
            f"target={enemy['id']} hull={initial_hull[enemy['id']]}->{final_hull.get(enemy['id'], 0)} image={IMAGE}"
        )
finally:
    if client is not None:
        close_window(client, hwnd)
    if monitor is not None:
        monitor.close()
    if bridge is not None:
        stop_tree(bridge)
    subprocess.run(
        ["cmd", "/c", "gradlew.bat", "--stop", "--console=plain"],
        cwd=ROOT, env=environment, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
        check=False, timeout=30,
    )
