"""Bounded native soak: cycle locations, resize and sample process memory.

The soak drives the real bridge client through landing, facility, dialogue and
takeoff, resizes the window between cycles and records the process working
set. It is a stability gate, not a performance benchmark: no FPS threshold is
asserted, and a WARP row must not be used for performance claims.

Example:
    python render-client-rs/tests/soak_native.py --minutes 30 --backend gl
"""
from __future__ import annotations

import argparse
import ctypes
from ctypes import wintypes
import json
from pathlib import Path
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[2]
TESTS = Path(__file__).resolve().parent
sys.path.insert(0, str(TESTS))

# Import the Rust-client helpers before adding render-dx12/tests: both folders
# contain live_interactions.py, and the reference script runs on import.
import live_interactions as live  # noqa: E402

sys.path.insert(0, str(ROOT / "render-dx12" / "tests"))
from window_capture import capture_best, close_window, wait_window  # noqa: E402

user32 = ctypes.WinDLL("user32", use_last_error=True)
user32.SetWindowPos.argtypes = [
    wintypes.HWND,
    wintypes.HWND,
    ctypes.c_int,
    ctypes.c_int,
    ctypes.c_int,
    ctypes.c_int,
    wintypes.UINT,
]
user32.SetWindowPos.restype = wintypes.BOOL
SWP_NOMOVE = 0x0002
SWP_NOZORDER = 0x0004
SWP_NOACTIVATE = 0x0010


class PROCESS_MEMORY_COUNTERS(ctypes.Structure):
    _fields_ = [
        ("cb", wintypes.DWORD),
        ("PageFaultCount", wintypes.DWORD),
        ("PeakWorkingSetSize", ctypes.c_size_t),
        ("WorkingSetSize", ctypes.c_size_t),
        ("QuotaPeakPagedPoolUsage", ctypes.c_size_t),
        ("QuotaPagedPoolUsage", ctypes.c_size_t),
        ("QuotaPeakNonPagedPoolUsage", ctypes.c_size_t),
        ("QuotaNonPagedPoolUsage", ctypes.c_size_t),
        ("PagefileUsage", ctypes.c_size_t),
        ("PeakPagefileUsage", ctypes.c_size_t),
    ]


psapi = ctypes.WinDLL("psapi", use_last_error=True)
kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
kernel32.OpenProcess.argtypes = [wintypes.DWORD, wintypes.BOOL, wintypes.DWORD]
kernel32.OpenProcess.restype = wintypes.HANDLE
kernel32.CloseHandle.argtypes = [wintypes.HANDLE]
psapi.GetProcessMemoryInfo.argtypes = [
    wintypes.HANDLE,
    ctypes.POINTER(PROCESS_MEMORY_COUNTERS),
    wintypes.DWORD,
]
psapi.GetProcessMemoryInfo.restype = wintypes.BOOL
PROCESS_QUERY_LIMITED_INFORMATION = 0x1000


def working_set_bytes(pid: int) -> int | None:
    handle = kernel32.OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, False, pid)
    if not handle:
        return None
    try:
        counters = PROCESS_MEMORY_COUNTERS()
        counters.cb = ctypes.sizeof(counters)
        if not psapi.GetProcessMemoryInfo(handle, ctypes.byref(counters), counters.cb):
            return None
        return int(counters.WorkingSetSize)
    finally:
        kernel32.CloseHandle(handle)


def resize(hwnd, width: int, height: int) -> None:
    user32.SetWindowPos(
        hwnd, None, 0, 0, width, height, SWP_NOMOVE | SWP_NOZORDER | SWP_NOACTIVATE
    )


def cycle_location(client, hwnd) -> str:
    live.press(hwnd, "L")
    try:
        live.wait_title(client, hwnd, "ACK REQUEST_LANDING: ACCEPTED", timeout=6)
    except TimeoutError:
        # Already on a planet/facility: leave first, the next cycle lands.
        live.press(hwnd, "T")
        return "takeoff-retry"
    live.retry_until_ack(client, hwnd, "1", "ENTER_FACILITY", timeout=20)
    live.press(hwnd, "J")
    try:
        live.wait_title(client, hwnd, "ACK START_HUB_DIALOGUE: ACCEPTED", timeout=6)
        live.press(hwnd, "1")
        live.wait_title(client, hwnd, "ACK CHOOSE_DIALOGUE: ACCEPTED", timeout=6)
    except TimeoutError:
        pass
    for _ in range(3):
        live.press(hwnd, "ESC")
        time.sleep(0.2)
    live.retry_until_ack(client, hwnd, "T", "TAKEOFF", timeout=20)
    return "space-facility-takeoff"


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--minutes", type=float, default=30.0)
    parser.add_argument("--backend", choices=("auto", "dx12", "vulkan", "gl"), default="gl")
    parser.add_argument("--output", type=Path, default=ROOT / "render-client-rs" / "target" / "soak")
    parser.add_argument("--max-growth-bytes", type=int, default=150 * 1024 * 1024)
    args = parser.parse_args()

    args.output.mkdir(parents=True, exist_ok=True)
    live.OUTPUT = args.output
    (args.output / "saves").mkdir(parents=True, exist_ok=True)
    bridge = None
    client = None
    hwnd = None
    samples: list[dict] = []
    cycles = 0
    sizes = [(1280, 720), (1600, 900), (1024, 768)]
    try:
        bridge = live.start_bridge()
        command = [
            str(live.EXE),
            "--window",
            "--port", str(live.PORT),
            "--backend", args.backend,
            "--no-audio",
            "--connect-seconds", str(int(args.minutes * 60) + 180),
        ]
        import os

        if os.environ.get("ONCRAFT_FORCE_WARP") == "1" and args.backend in ("auto", "dx12"):
            command += ["--adapter", "warp"]
        client = subprocess.Popen(command, cwd=ROOT)
        hwnd = wait_window(client, timeout=30)
        user32.ShowWindow(hwnd, 9)
        user32.SetForegroundWindow(hwnd)
        time.sleep(4.0)
        deadline = time.monotonic() + args.minutes * 60.0
        next_sample = time.monotonic()
        next_cycle = time.monotonic()
        while time.monotonic() < deadline:
            if client.poll() is not None:
                raise AssertionError(f"native client exited with {client.returncode}")
            now = time.monotonic()
            if now >= next_sample:
                samples.append(
                    {
                        "seconds": round(args.minutes * 60.0 - (deadline - now), 1),
                        "workingSetBytes": working_set_bytes(client.pid),
                    }
                )
                next_sample = now + 5.0
            if now >= next_cycle:
                cycles += 1
                outcome = cycle_location(client, hwnd)
                width, height = sizes[cycles % len(sizes)]
                resize(hwnd, width, height)
                samples.append(
                    {
                        "seconds": round(args.minutes * 60.0 - (deadline - now), 1),
                        "cycle": cycles,
                        "outcome": outcome,
                        "window": f"{width}x{height}",
                    }
                )
                next_cycle = time.monotonic() + 20.0
            time.sleep(0.5)

        image = capture_best(hwnd)
        pixels = list(image.get_flattened_data())
        bright = sum(1 for red, green, blue in pixels if min(red, green, blue) > 150)
        values = [sample["workingSetBytes"] for sample in samples if "workingSetBytes" in sample]
        baseline = values[0] if values else None
        peak = max(values) if values else None
        growth = peak - baseline if baseline is not None and peak is not None else None
        report = {
            "minutes": args.minutes,
            "backend": args.backend,
            "sandbox": bool(__import__("os").environ.get("ONCRAFT_SANDBOX_CONFIRMED")),
            "cycles": cycles,
            "samples": samples,
            "baselineWorkingSetBytes": baseline,
            "peakWorkingSetBytes": peak,
            "growthBytes": growth,
            "maxGrowthBytes": args.max_growth_bytes,
            "finalBrightPixels": bright,
            "bounded": growth is not None and growth <= args.max_growth_bytes,
            "alive": client.poll() is None,
        }
        output = args.output / "soak-report.json"
        output.write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        print(
            f"soak_native: cycles={cycles} growth={growth} bright={bright} {output}",
            flush=True,
        )
        if not report["alive"]:
            raise AssertionError("native client died during soak")
        if not report["bounded"]:
            raise AssertionError(f"working set grew by {growth} bytes")
        if bright < 500:
            raise AssertionError(f"final capture is blank: {bright}")
        print("soak_native: PASS", flush=True)
        return 0
    finally:
        if client is not None:
            close_window(client, hwnd)
        live.stop_tree(bridge)


if __name__ == "__main__":
    raise SystemExit(main())
