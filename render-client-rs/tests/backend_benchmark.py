"""Run the same scene on several native backends and compare the reports.

Both runs use the same snapshot, camera, resolution, warm-up and duration, so
the deltas describe the backend only. Rows with a software adapter (WARP) are
marked invalid for performance acceptance; they remain useful as smoke data.

Example:
    python render-client-rs/tests/backend_benchmark.py --backends gl,vulkan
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
EXE = ROOT / "render-client-rs" / "target" / "release" / "oncraft-native.exe"
DEFAULT_OUTPUT = ROOT / "render-client-rs" / "target" / "bench"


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


def run(backend: str, args, output: Path) -> dict:
    report_path = output / f"{backend}-report.json"
    client_log = output / f"{backend}.log"
    command = [
        str(EXE),
        "--window",
        "--backend", backend,
        "--demo",
        "--no-audio",
        "--no-vsync",
        "--width", str(args.width),
        "--height", str(args.height),
        "--connect-seconds", str(args.warmup + args.seconds + 120),
        "--warmup-seconds", str(args.warmup),
        "--benchmark-seconds", str(args.seconds),
        "--benchmark-report", str(report_path),
        "--benchmark-scene", args.scene,
    ]
    if os.environ.get("ONCRAFT_FORCE_WARP") == "1" and backend in ("auto", "dx12"):
        command += ["--adapter", "warp"]
    with client_log.open("w", encoding="utf-8") as stream:
        code = subprocess.run(
            command, cwd=ROOT, stdout=stream, stderr=subprocess.STDOUT
        ).returncode
    adapter = parse_adapter(client_log)
    row = {
        "backend": backend,
        "exitCode": code,
        "adapter": adapter.get("adapter"),
        "deviceType": adapter.get("deviceType"),
        "report": str(report_path),
        "performanceValid": False,
    }
    if code != 0 or not report_path.exists():
        row["error"] = f"client exit {code}; report exists={report_path.exists()}"
        return row
    report = json.loads(report_path.read_text(encoding="utf-8"))
    for field in (
        "frames",
        "durationMs",
        "frameP50Ms",
        "frameP95Ms",
        "frameP99Ms",
        "renderedAverageFps",
        "presentedAverageFps",
        "onePercentLowFps",
        "gpuP50Ms",
        "gpuP95Ms",
        "submittedInstances",
        "visibleInstances",
        "culledInstances",
        "stopReason",
        "scene",
        "seed",
        "commit",
    ):
        row[field] = report.get(field)
    row["limitations"] = report.get("limitations", [])
    software = "basic render driver" in (row["adapter"] or "").lower()
    row["performanceValid"] = not software
    return row


def relative(reference: float | None, candidate: float | None) -> float | None:
    if reference is None or candidate is None or reference == 0:
        return None
    return (candidate - reference) / reference


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--backends", default="gl,vulkan")
    parser.add_argument("--scene", default="demo")
    parser.add_argument("--seconds", type=int, default=30)
    parser.add_argument("--warmup", type=int, default=3)
    parser.add_argument("--width", type=int, default=1280)
    parser.add_argument("--height", type=int, default=720)
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    args = parser.parse_args()
    if not EXE.exists():
        raise SystemExit(f"backend_benchmark: build the release client first: {EXE}")

    args.output.mkdir(parents=True, exist_ok=True)
    backends = [name.strip() for name in args.backends.split(",") if name.strip()]
    rows = [run(backend, args, args.output) for backend in backends]

    valid = [row for row in rows if row["performanceValid"]]
    comparisons = []
    for reference in valid:
        for candidate in valid:
            if reference is candidate or reference["backend"] == candidate["backend"]:
                continue
            if reference.get("adapter") != candidate.get("adapter"):
                continue
            comparisons.append(
                {
                    "reference": reference["backend"],
                    "candidate": candidate["backend"],
                    "frameP95Relative": relative(
                        reference.get("frameP95Ms"), candidate.get("frameP95Ms")
                    ),
                    "renderedAverageFpsRelative": relative(
                        reference.get("renderedAverageFps"),
                        candidate.get("renderedAverageFps"),
                    ),
                }
            )

    report = {
        "scene": args.scene,
        "seconds": args.seconds,
        "warmup": args.warmup,
        "width": args.width,
        "height": args.height,
        "rows": rows,
        "comparisons": comparisons,
        "passed": all(row["exitCode"] == 0 for row in rows),
    }
    output = args.output / "backend-benchmark.json"
    output.write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    for row in rows:
        if row.get("error"):
            print(f"backend_benchmark: FAIL {row['backend']} {row['error']}", flush=True)
            continue
        print(
            f"backend_benchmark: {row['backend']} adapter={row['adapter']} "
            f"frames={row['frames']} p50={row['frameP50Ms']:.3f} "
            f"p95={row['frameP95Ms']:.3f} avg={row['renderedAverageFps']:.1f} "
            f"perfValid={row['performanceValid']}",
            flush=True,
        )
    for comparison in comparisons:
        p95 = comparison["frameP95Relative"]
        avg = comparison["renderedAverageFpsRelative"]
        print(
            f"backend_benchmark: {comparison['candidate']} vs {comparison['reference']} "
            f"p95Delta={p95:+.1%} fpsDelta={avg:+.1%}",
            flush=True,
        )
    print(f"backend_benchmark: {'PASS' if report['passed'] else 'FAIL'} {output}", flush=True)
    return 0 if report["passed"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
