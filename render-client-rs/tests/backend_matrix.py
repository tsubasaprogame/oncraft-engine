"""Run the native backend matrix and record actual adapters.

The DX12 row is allowed only inside Windows Sandbox with WARP per the project
rule (AGENTS.md); on the host it is reported as skipped, not silently passed.
A WARP row is never a performance acceptance row: it is marked
`performanceValid: false`. Pixel identity is not compared here; each row must
produce a non-empty capture with HUD pixels.

Examples:
    python render-client-rs/tests/backend_matrix.py --backends gl
    # inside Windows Sandbox:
    python render-client-rs/tests/backend_matrix.py --backends dx12
"""
from __future__ import annotations

import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
CAPTURE = ROOT / "render-client-rs" / "tests" / "capture_native.py"
DEFAULT_OUTPUT = ROOT / "render-client-rs" / "target" / "matrix"
BACKENDS = ("gl", "dx12", "vulkan")


def sandboxed() -> bool:
    return os.environ.get("ONCRAFT_SANDBOX_CONFIRMED") == "1"


def parse_adapter(log_path: Path) -> dict:
    text = log_path.read_text(encoding="utf-8", errors="replace") if log_path.exists() else ""
    match = re.search(r"renderer: backend=(\w+) adapter=(.+?) type=(\w+)", text)
    if not match:
        return {}
    return {
        "backend": match.group(1).lower(),
        "adapter": match.group(2),
        "deviceType": match.group(3),
    }


def wgpu_name(backend: str) -> str:
    return {"gl": "gl", "dx12": "dx12", "vulkan": "vulkan"}[backend]


def run_row(backend: str, output: Path, allow_physical_dx12: bool) -> dict:
    png = output / f"matrix-{backend}.png"
    command = [
        sys.executable,
        str(CAPTURE),
        "--client", "rust",
        "--backend", backend,
        "--scene", "demo",
        "--output", str(png),
        "--width", "1600",
        "--height", "900",
    ]
    log = output / f"matrix-{backend}.log"
    with log.open("w", encoding="utf-8") as stream:
        code = subprocess.run(
            command, cwd=ROOT, stdout=stream, stderr=subprocess.STDOUT
        ).returncode
    adapter = parse_adapter(png.with_suffix(".client.log"))
    is_warp = "basic render driver" in adapter.get("adapter", "").lower()
    return {
        "backend": backend,
        "requested": wgpu_name(backend),
        "actual": adapter.get("backend"),
        "adapter": adapter.get("adapter"),
        "deviceType": adapter.get("deviceType"),
        "capture": str(png),
        "passed": code == 0,
        "performanceValid": code == 0 and not is_warp,
        "note": (
            "software WARP adapter: functional smoke only"
            if is_warp
            else "" if code == 0 else f"capture failed with exit code {code}"
        ),
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--backends", default="gl,dx12")
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    parser.add_argument(
        "--allow-physical-dx12",
        action="store_true",
        help="confirm that another security review allowed a host D3D12 device",
    )
    args = parser.parse_args()

    wanted = [name.strip() for name in args.backends.split(",") if name.strip()]
    unknown = sorted(set(wanted) - set(BACKENDS))
    if unknown:
        raise SystemExit(f"backend_matrix: unknown backends: {', '.join(unknown)}")

    args.output.mkdir(parents=True, exist_ok=True)
    rows = []
    for backend in wanted:
        if backend == "dx12" and not (sandboxed() or args.allow_physical_dx12):
            rows.append(
                {
                    "backend": backend,
                    "passed": False,
                    "skipped": True,
                    "performanceValid": False,
                    "note": "DX12 only in Windows Sandbox with WARP (AGENTS.md)",
                }
            )
            continue
        if backend == "vulkan" and sandboxed():
            rows.append(
                {
                    "backend": backend,
                    "passed": False,
                    "skipped": True,
                    "performanceValid": False,
                    "note": "WARP provides no Vulkan adapter",
                }
            )
            continue
        rows.append(run_row(backend, args.output, args.allow_physical_dx12))

    report = {
        "sandbox": sandboxed(),
        "rows": rows,
        "passed": all(row["passed"] for row in rows),
    }
    output = args.output / "backend-matrix.json"
    output.write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    for row in rows:
        state = "PASS" if row["passed"] else "SKIP" if row.get("skipped") else "FAIL"
        print(
            f"backend_matrix: {state} {row['backend']} "
            f"actual={row.get('actual')} adapter={row.get('adapter')}",
            flush=True,
        )
    print(f"backend_matrix: {'PASS' if report['passed'] else 'FAIL'} {output}", flush=True)
    return 0 if report["passed"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
