"""Protocol parity between the Rust client and the two reference clients.

The script does not trust a second decoder written in Python. It compares:

1. the Rust dump of the canonical ``snapshot-v1.json`` fixture against the
   fixture itself (the Rust decoder must reproduce the contract fields);
2. a raw JSON-lines snapshot read from a live bridge against the Rust
   client's normalized dump of the same frozen world;
3. a live decode probe from a reference client (DX12 or OpenGL) against the
   same bridge.

The DX12 probe uses ``--probe``, which only reads the TCP socket. It does not
create a D3D12 device, so the script is safe on the host; GPU acceptance still
belongs to Windows Sandbox. The OpenGL probe uses ``oncraft.render.probe``,
which does not create a GLFW window or a GL context.

Usage:
    python render-client-rs/tests/protocol_parity.py --reference dx12
    python render-client-rs/tests/protocol_parity.py --reference opengl
"""
from __future__ import annotations

import argparse
import json
import os
from pathlib import Path
import socket
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[2]
RUST_EXE = ROOT / "render-client-rs" / "target" / "debug" / "oncraft-native.exe"
DX12_EXE = ROOT / "render-dx12" / "build" / "Debug" / "oncraft-render-dx12.exe"
FIXTURE = ROOT / "render-client-rs" / "fixtures" / "snapshot-v1.json"
OUTPUT = ROOT / "render-client-rs" / "target" / "protocol-parity"
PORT = 4769
READ_LIMIT = 8 * 1024 * 1024


def fail(message: str) -> None:
    print(f"protocol_parity: FAIL: {message}", file=sys.stderr)
    raise SystemExit(1)


def wait_for_bridge(process: subprocess.Popen, timeout: float = 120) -> None:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if process.poll() is not None:
            fail(f"bridge exited early with code {process.returncode}")
        try:
            with socket.create_connection(("127.0.0.1", PORT), timeout=0.25):
                return
        except OSError:
            time.sleep(0.25)
    fail("bridge did not open its port")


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


def bridge_command() -> list[str]:
    bridge_exe = os.environ.get("ONCRAFT_BRIDGE_EXE")
    if bridge_exe:
        return [bridge_exe]
    installed = ROOT / "render-bridge" / "build" / "install" / "render-bridge" / "bin" / "render-bridge.bat"
    if installed.exists():
        return [str(installed)]
    return [
        "cmd", "/c", "gradlew.bat", ":render-bridge:run",
        f"-Doncraft.render.port={PORT}", "--console=plain",
    ]


def java_environment() -> dict[str, str]:
    environment = os.environ.copy()
    if "JAVA_HOME" not in environment:
        candidate = Path.home() / ".jdks" / "ms-21.0.12.1"
        if candidate.exists():
            environment["JAVA_HOME"] = str(candidate)
    saves = OUTPUT / "saves"
    saves.mkdir(parents=True, exist_ok=True)
    options = environment.get("JAVA_OPTS", "")
    environment["JAVA_OPTS"] = (
        f"{options} -Doncraft.render.port={PORT} "
        f"-Doncraft.templates.dir={ROOT / 'content' / 'templates'} "
        f"-Doncraft.systems.dir={ROOT / 'content' / 'systems'} "
        f"-Doncraft.saves.dir={saves}"
    ).strip()
    return environment


def read_wire_snapshot() -> dict:
    client = socket.create_connection(("127.0.0.1", PORT), timeout=10)
    client.settimeout(20)
    buffer = b""
    try:
        while len(buffer) <= READ_LIMIT:
            chunk = client.recv(65536)
            if not chunk:
                fail("bridge closed the connection before a snapshot")
            buffer += chunk
            while b"\n" in buffer:
                raw, buffer = buffer.split(b"\n", 1)
                if not raw.strip():
                    continue
                message = json.loads(raw)
                if message.get("type") == "SNAPSHOT":
                    return message
    except socket.timeout:
        fail("timed out waiting for a SNAPSHOT line")
    finally:
        client.close()
    fail("no SNAPSHOT line in the first 8 MiB")


def run_reference_probe(reference: str, seconds: int, environment: dict[str, str]) -> str:
    if reference == "dx12":
        if not DX12_EXE.exists():
            fail(f"DX12 reference client is missing: {DX12_EXE}")
        command = [str(DX12_EXE), "--probe", str(seconds), "--port", str(PORT)]
        completed = subprocess.run(
            command, cwd=ROOT, capture_output=True, text=True, timeout=seconds + 60,
        )
        output = completed.stdout + completed.stderr
    else:
        command = [
            "cmd", "/c", "gradlew.bat", ":render-lwjgl:run",
            f"-Doncraft.render.port={PORT}",
            f"-Doncraft.render.probe={seconds}",
            "--console=plain",
        ]
        completed = subprocess.run(
            command, cwd=ROOT, env=environment, capture_output=True, text=True,
            timeout=seconds + 180,
        )
        output = completed.stdout + completed.stderr
    if "PROBE: OK" not in output:
        fail(f"{reference} probe did not decode a snapshot:\n{output[-2000:]}")
    return output


def normalize(snapshot: dict) -> dict:
    ships = []
    for ship in sorted(snapshot.get("ships", []), key=lambda item: item.get("id", "")):
        position = ship.get("position") or {}
        ships.append({
            "id": ship.get("id"),
            "player": bool(ship.get("player")),
            "position": [round(float(position.get("x", 0.0)), 5),
                         round(float(position.get("y", 0.0)), 5)],
            "heading": round(float(ship.get("heading", 0.0)), 5),
            "hullHp": ship.get("hullHp"),
            "maxHullHp": ship.get("maxHullHp"),
            "modelId": ship.get("modelId"),
        })
    bodies = []
    for body in sorted(snapshot.get("bodies", []), key=lambda item: item.get("id", "")):
        position = body.get("position") or {}
        bodies.append({
            "id": body.get("id"),
            "kind": body.get("kind"),
            "position": [round(float(position.get("x", 0.0)), 5),
                         round(float(position.get("y", 0.0)), 5)],
            "radius": round(float(body.get("radius", 0.0)), 5),
            "modelId": body.get("modelId"),
        })
    location = snapshot.get("location") or {}
    return {
        "schemaVersion": snapshot.get("schemaVersion"),
        "systemId": snapshot.get("systemId"),
        "worldPhase": snapshot.get("worldPhase"),
        "type": snapshot.get("type", "SNAPSHOT"),
        "location": {
            "kind": location.get("kind"),
            "systemId": location.get("systemId"),
            "planetId": location.get("planetId"),
            "facilityId": location.get("facilityId"),
            "facilityCount": len(location.get("facilities") or []),
        },
        "ships": ships,
        "bodies": bodies,
    }


def compare(label: str, expected: dict, actual: dict) -> None:
    left = normalize(expected)
    right = normalize(actual)
    if left != right:
        for key in left:
            if left[key] != right[key]:
                fail(
                    f"{label}: field {key!r} differs\n"
                    f"  reference={json.dumps(left[key], ensure_ascii=False)}\n"
                    f"  rust={json.dumps(right[key], ensure_ascii=False)}",
                )
    print(f"protocol_parity: {label} OK (ships={len(left['ships'])}, bodies={len(left['bodies'])})")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--reference", choices=("dx12", "opengl"), default="dx12")
    parser.add_argument("--seconds", type=int, default=3)
    args = parser.parse_args()
    if args.seconds <= 0:
        fail("--seconds must be positive")
    if not RUST_EXE.exists():
        fail(f"Rust client is missing: {RUST_EXE} (run cargo build -p oncraft-native)")
    OUTPUT.mkdir(parents=True, exist_ok=True)

    # 1. Fixture decode: the normalized dump must carry the same contract fields.
    fixture_dump = OUTPUT / "fixture-dump.json"
    completed = subprocess.run(
        [str(RUST_EXE), "--snapshot", str(FIXTURE), "--dump-snapshot", str(fixture_dump)],
        cwd=ROOT, capture_output=True, text=True, timeout=60,
    )
    if completed.returncode != 0:
        fail(f"Rust fixture decode failed:\n{completed.stdout}{completed.stderr}")
    compare("fixture", json.loads(FIXTURE.read_text(encoding="utf-8")),
            json.loads(fixture_dump.read_text(encoding="utf-8")))

    # 2. Live bridge: reference probe, raw wire snapshot, Rust dump.
    environment = java_environment()
    bridge = None
    bridge_log = None
    try:
        bridge_log = (OUTPUT / "bridge.log").open("w", encoding="utf-8")
        bridge = subprocess.Popen(
            bridge_command(), cwd=ROOT, env=environment,
            stdout=bridge_log, stderr=subprocess.STDOUT,
        )
        wait_for_bridge(bridge)

        reference_output = run_reference_probe(args.reference, args.seconds, environment)
        (OUTPUT / f"reference-{args.reference}.log").write_text(reference_output, encoding="utf-8")
        # The bridge serves one client at a time; its reader needs a moment to
        # observe the disconnect before the next connection is admitted.
        time.sleep(1.0)

        wire = read_wire_snapshot()
        (OUTPUT / "wire-snapshot.json").write_text(
            json.dumps(wire, ensure_ascii=False, indent=2) + "\n", encoding="utf-8",
        )
        time.sleep(1.0)

        rust_dump = OUTPUT / "bridge-dump.json"
        completed = subprocess.run(
            [
                str(RUST_EXE), "--port", str(PORT),
                "--connect-seconds", str(args.seconds),
                "--frames", "1",
                "--dump-snapshot", str(rust_dump),
            ],
            cwd=ROOT, capture_output=True, text=True, timeout=args.seconds + 60,
        )
        if completed.returncode != 0:
            fail(f"Rust bridge decode failed:\n{completed.stdout}{completed.stderr}")
        (OUTPUT / "rust-bridge.log").write_text(
            completed.stdout + completed.stderr, encoding="utf-8",
        )
        rust_snapshot = json.loads(rust_dump.read_text(encoding="utf-8"))
        if wire.get("worldPhase") != "PLANNING":
            fail(
                "the bridge left PLANNING; entity positions are no longer frozen, "
                "so sequential snapshots cannot be compared field by field",
            )
        compare("live", wire, rust_snapshot)
    finally:
        stop_tree(bridge)
        if bridge_log is not None:
            bridge_log.close()

    print(f"protocol_parity: PASS reference={args.reference} artifacts={OUTPUT}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
