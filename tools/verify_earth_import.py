#!/usr/bin/env python3
"""Render and validate native Earth acceptance captures without external packages."""

from __future__ import annotations

import argparse
import json
import math
import os
from pathlib import Path
import socket
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[1]
DEFAULT_OUTPUT = ROOT / "render-lwjgl" / "build" / "reports" / "earth-import"
MODES = ("day", "terminator", "night")
FAILURE_MARKERS = (
    "Model habitable unavailable",
    "Volumetric clouds disabled",
    "Unable to compile",
    "Unable to link",
    "Incomplete cloud",
    "Exception in thread",
)


def validate_capture(mode: str, png: Path, report: dict, log_text: str) -> dict:
    """Reject stale, fallback, incomplete, or GL-failing acceptance results."""
    if not png.is_file() or png.stat().st_size == 0:
        raise ValueError(f"{mode}: capture was not written: {png}")
    if png.stat().st_size < 50_000:
        raise ValueError(f"{mode}: capture appears empty ({png.stat().st_size} bytes)")
    for marker in FAILURE_MARKERS:
        if marker in log_text:
            raise ValueError(f"{mode}: renderer reported a fallback: {marker}")
    expected = {
        "width": 1920,
        "height": 1080,
        "renderedFrames": 180,
        "glError": 0,
    }
    for key, value in expected.items():
        if report.get(key) != value:
            raise ValueError(f"{mode}: {key} must be {value}, got {report.get(key)!r}")
    if not isinstance(report.get("frames"), int) or report["frames"] <= 0:
        raise ValueError(f"{mode}: measured frame window is empty")
    for key in ("averageFps", "p95FrameMs"):
        value = report.get(key)
        if not isinstance(value, (int, float)) or not math.isfinite(value) or value <= 0:
            raise ValueError(f"{mode}: {key} must be positive and finite")
    if not str(report.get("gpuRenderer", "")).strip():
        raise ValueError(f"{mode}: GPU renderer string is missing")
    return {"mode": mode, **report}


def validate_bridge_log(log_text: str) -> None:
    for marker in ("Address already in use", "BUILD FAILED", "Exception in thread"):
        if marker in log_text:
            raise ValueError(f"game: bridge failed: {marker}")


def _terminate_process_tree(process: subprocess.Popen) -> None:
    """Stop only a child process tree created by this script, if still running."""
    if process.poll() is not None:
        return
    if os.name == "nt":
        subprocess.run(
            ["taskkill", "/PID", str(process.pid), "/T", "/F"],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
            timeout=20,
            check=False,
        )
    else:
        process.terminate()
        try:
            process.wait(timeout=10)
        except subprocess.TimeoutExpired:
            process.kill()
    process.wait(timeout=20)


def _environment() -> dict:
    environment = os.environ.copy()
    java_home = environment.get("JAVA_HOME")
    if java_home:
        environment["PATH"] = str(Path(java_home) / "bin") + os.pathsep + environment.get("PATH", "")
    return environment


def _wrapper() -> Path:
    return ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")


def _spawn(command: list[str], log_path: Path, environment: dict) -> subprocess.Popen:
    creationflags = subprocess.CREATE_NEW_PROCESS_GROUP if os.name == "nt" else 0
    with log_path.open("w", encoding="utf-8") as log:
        return subprocess.Popen(
            command,
            cwd=ROOT,
            env=environment,
            stdout=log,
            stderr=subprocess.STDOUT,
            creationflags=creationflags,
        )


def _execute(label: str, command: list[str], log_path: Path, timeout: float, environment: dict) -> str:
    process = _spawn(command, log_path, environment)
    try:
        exit_code = process.wait(timeout=timeout)
    except subprocess.TimeoutExpired as failure:
        _terminate_process_tree(process)
        raise TimeoutError(f"{label}: process exceeded {timeout:g} seconds") from failure
    finally:
        if process.poll() is None:
            _terminate_process_tree(process)
    log_text = log_path.read_text(encoding="utf-8", errors="replace")
    if exit_code != 0:
        raise RuntimeError(f"{label}: process exited with code {exit_code}; see {log_path}")
    return log_text


def _read_result(mode: str, output: Path, exit_code: int, log_text: str) -> dict:
    png = output / f"{mode}.png"
    report_path = output / f"{mode}.json"
    if not report_path.is_file():
        raise ValueError(f"{mode}: capture report was not written: {report_path}")
    report = json.loads(report_path.read_text(encoding="utf-8"))
    result = validate_capture(mode, png, report, log_text)
    result["exitCode"] = exit_code
    result["png"] = str(png)
    result["log"] = str(output / f"{mode}.log")
    return result


def _run_capture(mode: str, quality: str, output: Path, timeout: float) -> dict:
    png = output / f"{mode}.png"
    for stale in (png, output / f"{mode}.json"):
        stale.unlink(missing_ok=True)
    command = [
        str(_wrapper()),
        ":render-lwjgl:run",
        "--console=plain",
        "-Doncraft.render.earthPreview=true",
        f"-Doncraft.render.earthSun={mode}",
        f"-Doncraft.render.earthCapture={png}",
        f"-Doncraft.render.cloudQuality={quality}",
        "-Doncraft.render.vsync=false",
    ]
    _execute(mode, command, output / f"{mode}.log", timeout, _environment())
    log_text = (output / f"{mode}.log").read_text(encoding="utf-8", errors="replace")
    return _read_result(mode, output, 0, log_text)


def _wait_for_bridge(process: subprocess.Popen, port: int, timeout: float, log_path: Path) -> None:
    """Wait for the listening log line without stealing the single client connection."""
    deadline = time.monotonic() + timeout
    ready = f"loopback port={port}"
    while time.monotonic() < deadline:
        if process.poll() is not None:
            raise RuntimeError(f"game: bridge exited with code {process.returncode}; see {log_path}")
        if log_path.is_file() and ready in log_path.read_text(encoding="utf-8", errors="replace"):
            return
        time.sleep(0.2)
    raise TimeoutError(f"game: bridge port {port} was not announced within {timeout:g} seconds")


def _free_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as probe:
        probe.bind(("127.0.0.1", 0))
        return int(probe.getsockname()[1])


def _run_game_smoke(quality: str, output: Path, timeout: float, port: int | None = None) -> dict:
    """Capture the normal bridge-driven scene on an isolated, previously free port."""
    port = port or _free_port()
    png = output / "game.png"
    for stale in (png, output / "game.json"):
        stale.unlink(missing_ok=True)
    environment = _environment()
    wrapper = str(_wrapper())
    bridge_log = output / "game-bridge.log"
    bridge = _spawn(
        [wrapper, ":render-bridge:run", "--console=plain", f"-Doncraft.render.port={port}"],
        bridge_log,
        environment,
    )
    try:
        _wait_for_bridge(bridge, port, min(timeout, 45.0), bridge_log)
        command = [
            wrapper,
            ":render-lwjgl:run",
            "--console=plain",
            "-Doncraft.render.benchmark=true",
            f"-Doncraft.render.port={port}",
            f"-Doncraft.render.earthCapture={png}",
            f"-Doncraft.render.cloudQuality={quality}",
            "-Doncraft.render.vsync=false",
        ]
        _execute("game", command, output / "game.log", timeout, environment)
        if bridge.poll() is not None:
            raise RuntimeError(f"game: bridge exited during capture with code {bridge.returncode}")
        validate_bridge_log(bridge_log.read_text(encoding="utf-8", errors="replace"))
        log_text = (output / "game.log").read_text(encoding="utf-8", errors="replace")
        result = _read_result("game", output, 0, log_text)
        result["bridgeLog"] = str(bridge_log)
        result["port"] = port
        return result
    finally:
        _terminate_process_tree(bridge)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--quality", choices=("light", "balanced", "detail"), default="balanced")
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    parser.add_argument("--timeout", type=float, default=180.0)
    parser.add_argument("--modes", nargs="+", choices=MODES, default=list(MODES))
    parser.add_argument("--with-game", action="store_true", help="also capture the normal bridge-driven scene")
    args = parser.parse_args(argv)
    if not math.isfinite(args.timeout) or args.timeout <= 0:
        parser.error("--timeout must be positive and finite")
    output = args.output.resolve()
    output.mkdir(parents=True, exist_ok=True)
    captures = []
    game = None
    status = "passed"
    error = None
    try:
        for mode in args.modes:
            result = _run_capture(mode, args.quality, output, args.timeout)
            captures.append(result)
            print(
                f"{mode}: {result['averageFps']:.1f} FPS, "
                f"p95 {result['p95FrameMs']:.3f} ms, {result['gpuRenderer']}"
            )
        if args.with_game:
            game = _run_game_smoke(args.quality, output, args.timeout)
            print(
                f"game: {game['averageFps']:.1f} FPS, "
                f"p95 {game['p95FrameMs']:.3f} ms, {game['gpuRenderer']}"
            )
    except Exception as failure:  # Report the failed acceptance before returning non-zero.
        status = "failed"
        error = str(failure)
    verification = {
        "status": status,
        "quality": args.quality,
        "captures": captures,
        "game": game,
        "error": error,
    }
    verification_path = output / "verification.json"
    verification_path.write_text(
        json.dumps(verification, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    if error:
        print(error, file=sys.stderr)
        print(f"Verification report: {verification_path}", file=sys.stderr)
        return 1
    print(f"Verification report: {verification_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
