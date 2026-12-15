"""Cook the original race car GLB assets into OCPK packages.

Usage (from any directory):
    python tools/blender/cook_race_assets.py
    python tools/blender/cook_race_assets.py --car-dir race-assets/cars/vandal_coupe
    python tools/blender/cook_race_assets.py --importer path/to/oncraft-gltf-import

Reads every *.glb directly inside --car-dir (default race-assets/cars/derby_banger/)
and writes cooked/<name>.ocpk next to the sources. The cooked/ directory is
ignored by git.
"""

from __future__ import annotations

import argparse
import shutil
import subprocess
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
DEFAULT_CAR_DIR = REPO_ROOT / "race-assets" / "cars" / "derby_banger"
IMPORTER_NAMES = ("oncraft-gltf-import.exe", "oncraft-gltf-import")


def find_importer(explicit: str | None) -> Path:
    if explicit:
        path = Path(explicit).expanduser().resolve()
        if not path.is_file():
            raise SystemExit(f"importer not found: {path}")
        return path
    for profile in ("release", "debug"):
        for name in IMPORTER_NAMES:
            candidate = REPO_ROOT / "render-client-rs" / "target" / profile / name
            if candidate.is_file():
                return candidate
    found = shutil.which("oncraft-gltf-import")
    if found:
        return Path(found)
    raise SystemExit(
        "oncraft-gltf-import was not found; build it with "
        "`cargo build -p oncraft-render-import --bin oncraft-gltf-import` "
        "or pass --importer <path>."
    )


def cook_one(importer: Path, source: Path, out_dir: Path) -> None:
    target = out_dir / f"{source.stem}.ocpk"
    result = subprocess.run(
        [str(importer), "--in", str(source), "--ocpk", str(target)],
        capture_output=True,
        text=True,
    )
    if result.returncode != 0:
        sys.stderr.write(result.stderr or result.stdout)
        raise SystemExit(f"failed to cook {source.name} (exit {result.returncode})")
    print(f"cooked {source.name} -> cooked/{target.name} ({target.stat().st_size} bytes)")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--car-dir", default=str(DEFAULT_CAR_DIR))
    parser.add_argument("--importer", default=None)
    args = parser.parse_args()
    car_dir = Path(args.car_dir).expanduser().resolve()
    if not car_dir.is_dir():
        raise SystemExit(f"car directory not found: {car_dir}")
    importer = find_importer(args.importer)
    out_dir = car_dir / "cooked"
    out_dir.mkdir(parents=True, exist_ok=True)
    sources = sorted(car_dir.glob("*.glb"))
    if not sources:
        raise SystemExit(f"no GLB assets in {car_dir}")
    for source in sources:
        cook_one(importer, source, out_dir)
    print(f"cooked {len(sources)} assets into {out_dir}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
