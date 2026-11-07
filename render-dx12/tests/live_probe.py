"""Run an isolated render-bridge and verify live DX12 snapshots and frames."""
from __future__ import annotations

from pathlib import Path
import os
import socket
import subprocess
import time

ROOT = Path(__file__).resolve().parents[2]
BUILD = ROOT / "render-dx12" / "build"
EXE = BUILD / "Debug" / "oncraft-render-dx12.exe"
LOG = BUILD / "bridge-live.log"


def wait_for_bridge(process: subprocess.Popen, timeout: float = 120) -> None:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if process.poll() is not None:
            raise RuntimeError(f"bridge exited early with code {process.returncode}; see {LOG}")
        try:
            with socket.create_connection(("127.0.0.1", 4747), timeout=0.25):
                return
        except OSError:
            time.sleep(0.25)
    raise TimeoutError("bridge did not open port 4747")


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


environment = os.environ.copy()
environment["JAVA_HOME"] = str(Path.home() / ".jdks" / "ms-21.0.12.1")

with LOG.open("w", encoding="utf-8") as log:
    bridge = subprocess.Popen(
        ["cmd", "/c", "gradlew.bat", ":render-bridge:run", "--console=plain"],
        cwd=ROOT,
        env=environment,
        stdout=log,
        stderr=subprocess.STDOUT,
    )
    try:
        wait_for_bridge(bridge)
        subprocess.run([str(EXE), "--probe", "2"], cwd=ROOT, check=True, timeout=15)
        probe = (ROOT / "probe-result.txt").read_text(encoding="utf-8")
        print(probe)
        if "PROBE: OK" not in probe or "received_total: 0" in probe:
            raise AssertionError("no live snapshots received")
        subprocess.run([str(EXE), "--frames", "120"], cwd=ROOT, check=True, timeout=30)
        print("live_probe: PASS: 120 live DX12 frames")
    finally:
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
