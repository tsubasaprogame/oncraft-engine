"""Drive the Rust client through the real bridge interaction gate.

The gate checks the same commands as `render-dx12/tests/live_interactions.py`:
landing, facility, hub dialogue, a dialogue choice and takeoff. ACKs are read
from the window title, which the native client updates from the client-core
runtime event; no second TCP client is used because the bridge is single-client.
"""
from __future__ import annotations

import argparse
import ctypes
from ctypes import wintypes
import os
from pathlib import Path
import socket
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[2]
EXE = ROOT / "render-client-rs" / "target" / "release" / "oncraft-native.exe"
OUTPUT = ROOT / "render-client-rs" / "target" / "live"
PORT = 4768

sys.path.insert(0, str(ROOT / "render-dx12" / "tests"))
from window_capture import capture_best, close_window, wait_window  # noqa: E402

user32 = ctypes.WinDLL("user32", use_last_error=True)
user32.GetWindowTextW.argtypes = [wintypes.HWND, wintypes.LPWSTR, ctypes.c_int]
user32.GetWindowTextW.restype = ctypes.c_int
user32.PostMessageW.argtypes = [wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM]
user32.MapVirtualKeyW.argtypes = [wintypes.UINT, wintypes.UINT]
user32.MapVirtualKeyW.restype = wintypes.UINT
user32.ShowWindow.argtypes = [wintypes.HWND, ctypes.c_int]
user32.SetForegroundWindow.argtypes = [wintypes.HWND]
user32.SetForegroundWindow.restype = wintypes.BOOL
WM_KEYDOWN = 0x0100
WM_KEYUP = 0x0101
KEYS = {"L": 0x4C, "T": 0x54, "J": 0x4A, "1": 0x31, "2": 0x32, "ESC": 0x1B}


def title(hwnd) -> str:
    buffer = ctypes.create_unicode_buffer(1024)
    user32.GetWindowTextW(hwnd, buffer, len(buffer))
    return buffer.value


def press(hwnd, key: str) -> None:
    code = KEYS[key]
    # winit derives PhysicalKey::Code from the scancode in lParam, not from
    # wParam. A zero scancode produces no KeyboardInput event at all.
    scancode = user32.MapVirtualKeyW(code, 0) & 0xFF
    user32.PostMessageW(hwnd, WM_KEYDOWN, code, 1 | (scancode << 16))
    user32.PostMessageW(hwnd, WM_KEYUP, code, 1 | (scancode << 16) | (1 << 30) | (1 << 31))


def wait_title(process, hwnd, needle: str, timeout: float = 20.0) -> str:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if process.poll() is not None:
            raise AssertionError(f"native client exited with {process.returncode}")
        current = title(hwnd)
        if needle in current:
            if "REJECTED" in current:
                raise AssertionError(f"command was rejected: {current}")
            return current
        time.sleep(0.05)
    raise TimeoutError(f"no {needle!r} ACK; title={title(hwnd)!r}")


def retry_until_ack(process, hwnd, key: str, kind: str, timeout: float = 25.0) -> str:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        press(hwnd, key)
        try:
            return wait_title(process, hwnd, f"ACK {kind}: ACCEPTED", timeout=1.0)
        except TimeoutError:
            continue
    raise TimeoutError(f"no accepted {kind} ACK; title={title(hwnd)!r}")


def wait_for_frame(process, hwnd, name: str, timeout: float = 20.0) -> dict:
    deadline = time.monotonic() + timeout
    last = None
    while time.monotonic() < deadline:
        if process.poll() is not None:
            raise AssertionError(f"native client exited with {process.returncode}")
        # Re-raise every iteration: the foreground can be stolen by the
        # console while the gate waits, and an occluded flip-model window
        # makes PrintWindow return a stale black frame.
        user32.ShowWindow(hwnd, 9)
        user32.SetForegroundWindow(hwnd)
        image = capture_best(hwnd)
        last = image
        pixels = list(image.get_flattened_data())
        bright = sum(1 for red, green, blue in pixels if min(red, green, blue) > 150)
        if bright >= 500:
            path = OUTPUT / f"rust-{name}.png"
            image.save(path, optimize=True)
            ratio = sum(1 for red, green, blue in pixels if red + green + blue > 15) / max(1, len(pixels))
            print(f"live_interactions: {name} bright={bright} ratio={ratio:.4f} {path}", flush=True)
            return {"name": name, "bright": bright, "ratio": ratio, "path": str(path)}
        time.sleep(0.5)
    if last is not None:
        last.save(OUTPUT / f"rust-{name}-blank.png", optimize=True)
    raise AssertionError(f"{name} capture stayed blank")

def capture(hwnd, name: str) -> dict:
    user32.ShowWindow(hwnd, 9)
    user32.SetForegroundWindow(hwnd)
    image = capture_best(hwnd)
    path = OUTPUT / f"rust-{name}.png"
    image.save(path, optimize=True)
    pixels = list(image.get_flattened_data())
    bright = sum(1 for red, green, blue in pixels if min(red, green, blue) > 150)
    ratio = sum(1 for red, green, blue in pixels if red + green + blue > 15) / max(1, len(pixels))
    if bright < 500:
        raise AssertionError(f"{name} capture is blank: bright={bright}")
    print(f"live_interactions: {name} bright={bright} ratio={ratio:.4f} {path}", flush=True)
    return {"name": name, "bright": bright, "ratio": ratio, "path": str(path)}


def start_bridge() -> subprocess.Popen:
    environment = os.environ.copy()
    if "JAVA_HOME" not in environment:
        candidate = Path.home() / ".jdks" / "ms-21.0.12.1"
        if candidate.exists():
            environment["JAVA_HOME"] = str(candidate)
    saves = OUTPUT / "saves"
    saves.mkdir(parents=True, exist_ok=True)
    environment["JAVA_OPTS"] = (
        f"-Doncraft.render.port={PORT} "
        f"-Doncraft.templates.dir={ROOT / 'content' / 'templates'} "
        f"-Doncraft.systems.dir={ROOT / 'content' / 'systems'} "
        f"-Doncraft.saves.dir={saves} "
        "-Doncraft.render.startNear=earth"
    )
    installed = ROOT / "render-bridge" / "build" / "install" / "render-bridge" / "bin" / "render-bridge.bat"
    command = [str(installed)] if installed.exists() else [
        "cmd", "/c", "gradlew.bat", ":render-bridge:run",
        f"-Doncraft.render.port={PORT}", "-Doncraft.render.startNear=earth",
        "--console=plain",
    ]
    log = (OUTPUT / "bridge.log").open("w", encoding="utf-8")
    process = subprocess.Popen(
        command, cwd=ROOT, env=environment, stdout=log, stderr=subprocess.STDOUT,
    )
    deadline = time.monotonic() + 180
    while time.monotonic() < deadline:
        if process.poll() is not None:
            raise RuntimeError("bridge exited before opening its port")
        try:
            with socket.create_connection(("127.0.0.1", PORT), timeout=0.25):
                # Let the bridge release the probe connection before the real
                # client arrives; it serves one client at a time.
                time.sleep(1.5)
                return process
        except OSError:
            time.sleep(0.25)
    raise TimeoutError("bridge did not open its port")


def stop_tree(process: subprocess.Popen | None) -> None:
    if process is None or process.poll() is not None:
        return
    subprocess.run(
        ["taskkill", "/PID", str(process.pid), "/T", "/F"],
        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=False,
    )


def main() -> int:
    global OUTPUT, PORT
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--backend", choices=("auto", "dx12", "vulkan", "gl"), default="auto")
    parser.add_argument(
        "--output",
        type=Path,
        default=None,
        help="artifact directory; the sandbox maps a writable results folder",
    )
    parser.add_argument(
        "--port",
        type=int,
        default=PORT,
        help="loopback port; separate ports allow parallel acceptance runs",
    )
    args = parser.parse_args()
    if args.output is not None:
        OUTPUT = args.output
    PORT = args.port
    if not EXE.exists():
        raise SystemExit(f"live_interactions: build the release client first: {EXE}")
    OUTPUT.mkdir(parents=True, exist_ok=True)
    bridge = None
    client = None
    hwnd = None
    try:
        bridge = start_bridge()
        command = [
            str(EXE), "--window", "--port", str(PORT), "--backend", args.backend,
            "--no-audio", "--connect-seconds", "90",
        ]
        if os.environ.get("ONCRAFT_FORCE_WARP") == "1" and args.backend in ("auto", "dx12"):
            command += ["--adapter", "warp"]
        client = subprocess.Popen(command, cwd=ROOT)
        hwnd = wait_window(client, timeout=30)
        # A flip-model window that is occluded returns a stale frame from
        # PrintWindow, so every capture below needs a foreground window.
        user32.ShowWindow(hwnd, 9)  # SW_RESTORE
        user32.SetForegroundWindow(hwnd)
        time.sleep(4.0)
        captures = [wait_for_frame(client, hwnd, "space")]

        press(hwnd, "L")
        wait_title(client, hwnd, "ACK REQUEST_LANDING: ACCEPTED", timeout=20)
        # The bridge completes the pending landing itself; retry entering the
        # facility until the PLANET snapshot arrives.
        retry_until_ack(client, hwnd, "1", "ENTER_FACILITY", timeout=30)
        time.sleep(0.5)
        captures.append(capture(hwnd, "facility"))

        press(hwnd, "J")
        wait_title(client, hwnd, "ACK START_HUB_DIALOGUE: ACCEPTED", timeout=20)
        time.sleep(0.5)
        captures.append(capture(hwnd, "dialogue"))

        press(hwnd, "1")
        wait_title(client, hwnd, "ACK CHOOSE_DIALOGUE: ACCEPTED", timeout=20)
        time.sleep(0.5)
        captures.append(capture(hwnd, "dialogue-choice"))

        # Close the dialogue/facility, then take off from the planet screen.
        for _ in range(3):
            press(hwnd, "ESC")
            time.sleep(0.4)
        retry_until_ack(client, hwnd, "T", "TAKEOFF", timeout=25)
        time.sleep(0.5)
        captures.append(capture(hwnd, "takeoff"))
    finally:
        if client is not None:
            close_window(client, hwnd)
        stop_tree(bridge)
    print(f"live_interactions: PASS captures={len(captures)}", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
