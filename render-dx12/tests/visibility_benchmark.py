import argparse
import json
import statistics
import subprocess
from pathlib import Path


def parse_args():
    parser = argparse.ArgumentParser(description="Repeatable DX12 visibility benchmark")
    parser.add_argument("--mode", choices=("legacy", "gpu", "gpu-hiz"), required=True)
    parser.add_argument("--repetitions", type=int, default=3)
    parser.add_argument("--warmup-seconds", type=float, default=10.0)
    parser.add_argument("--benchmark-seconds", type=float, default=60.0)
    parser.add_argument("--width", type=int, default=1920)
    parser.add_argument("--height", type=int, default=1080)
    parser.add_argument("--stress-count", type=int, default=2000)
    parser.add_argument("--output-dir", default="render-dx12/build/benchmarks")
    return parser.parse_args()


def main():
    args = parse_args()
    if args.repetitions <= 0 or args.warmup_seconds < 0 or args.benchmark_seconds <= 0:
        raise SystemExit("repetitions and benchmark duration must be positive; warmup must be non-negative")
    root = Path(__file__).resolve().parents[2]
    executable = root / "render-dx12" / "build" / "Debug" / "oncraft-render-dx12.exe"
    output_dir = root / args.output_dir
    output_dir.mkdir(parents=True, exist_ok=True)
    pipeline = "legacy" if args.mode == "legacy" else "gpu"
    occlusion = "on" if args.mode == "gpu-hiz" else "off"
    reports = []
    for repetition in range(1, args.repetitions + 1):
        output = output_dir / f"{args.mode}-run-{repetition}.json"
        command = [
            str(executable),
            "--demo-scene", "stress",
            "--stress-count", str(args.stress_count),
            "--width", str(args.width),
            "--height", str(args.height),
            "--pipeline", pipeline,
            "--gpu-occlusion", occlusion,
            "--warmup-seconds", str(args.warmup_seconds),
            "--benchmark-seconds", str(args.benchmark_seconds),
            "--benchmark-output", str(output),
            "--no-audio",
        ]
        print(f"RUN {args.mode} {repetition}/{args.repetitions}: {' '.join(command)}", flush=True)
        subprocess.run(
            command,
            cwd=root,
            timeout=args.warmup_seconds + args.benchmark_seconds + 90,
            check=True,
        )
        data = json.loads(output.read_text(encoding="utf-8"))
        if data["frames"] <= 0 or data["average_fps"] <= 0 or data["overflow"] != 0:
            raise RuntimeError(f"Invalid benchmark report: {output}: {data}")
        if pipeline == "gpu" and data["gpu_total_ms"] <= 0:
            raise RuntimeError(f"Missing GPU timestamps: {output}: {data}")
        reports.append(data)
        print(
            f"RESULT {args.mode} {repetition}: fps={data['average_fps']:.3f} "
            f"frame={data['average_frame_ms']:.4f} ms p95={data['p95_ms']:.4f} ms "
            f"p99={data['p99_ms']:.4f} ms gpu={data['gpu_total_ms']:.4f} ms",
            flush=True,
        )

    metric_names = (
        "frames", "total_frames", "measured_seconds", "average_fps", "average_frame_ms",
        "p95_ms", "p99_ms", "cpu_prepare_ms", "cpu_submit_ms", "gpu_total_ms",
        "gpu_total_p95_ms", "gpu_total_p99_ms", "gpu_sky_ms", "gpu_early_cull_ms",
        "gpu_early_draw_ms", "gpu_hiz_ms", "gpu_late_cull_ms", "gpu_late_draw_ms",
        "drawn_instances", "drawn_triangles", "draw_submissions", "frustum_culled",
        "distance_culled", "occlusion_culled", "overflow", "indirect_commands",
        "readback_age", "uploaded_instances", "instance_capacity",
    )
    median = {
        "mode": args.mode,
        "pipeline": reports[0]["pipeline"],
        "configuration": {
            "build": "Debug",
            "width": args.width,
            "height": args.height,
            "stress_count": args.stress_count,
            "warmup_seconds": args.warmup_seconds,
            "benchmark_seconds": args.benchmark_seconds,
            "repetitions": args.repetitions,
            "vsync": False,
            "gpu_occlusion": occlusion == "on",
        },
        "median": {
            name: statistics.median(report[name] for report in reports)
            for name in metric_names
        },
        "runs": reports,
    }
    summary_path = output_dir / f"{args.mode}-median.json"
    summary_path.write_text(json.dumps(median, indent=2) + "\n", encoding="utf-8")
    print(f"MEDIAN {summary_path}: {json.dumps(median['median'], indent=2)}", flush=True)


if __name__ == "__main__":
    main()
