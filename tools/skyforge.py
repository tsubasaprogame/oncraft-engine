"""Generate original seamless RGB and depth maps for the OnCraft layered sky."""
from __future__ import annotations

import argparse
from dataclasses import dataclass
import hashlib
import json
from pathlib import Path

import numpy as np
from PIL import Image


@dataclass
class SkyImages:
    color: np.ndarray
    depth: np.ndarray
    width: int
    height: int
    seed: int

    def manifest(self) -> dict:
        return {
            "version": 1,
            "width": self.width,
            "height": self.height,
            "seed": self.seed,
            "color": "layered-color.png",
            "depth": "layered-depth.png",
        }


def hash3(cell: np.ndarray, seed: int) -> np.ndarray:
    value = np.sin(
        cell[..., 0] * 127.1 + cell[..., 1] * 311.7
        + cell[..., 2] * 74.7 + seed * 17.17
    ) * 43758.5453
    return (value - np.floor(value)).astype(np.float32)


def value_noise3(points: np.ndarray, seed: int) -> np.ndarray:
    cell = np.floor(points).astype(np.int32)
    local = points - cell
    local = local * local * (3.0 - 2.0 * local)
    result = np.zeros(points.shape[:-1], dtype=np.float32)
    for offset in np.ndindex(2, 2, 2):
        corner = np.asarray(offset, dtype=np.int32)
        weight = np.prod(np.where(corner == 1, local, 1.0 - local), axis=-1)
        result += weight * hash3(cell + corner, seed)
    return result


def fbm3(points: np.ndarray, seed: int, octaves: int) -> np.ndarray:
    result = np.zeros(points.shape[:-1], dtype=np.float32)
    normalization = 0.0
    amplitude = 0.52
    for octave in range(octaves):
        result += amplitude * value_noise3(points, seed + octave * 19)
        normalization += amplitude
        points = points * 2.03 + np.array([17.1, 9.2, 13.7], dtype=np.float32)
        amplitude *= 0.58
    return result / normalization


def smoothstep(edge0: float, edge1: float, value: np.ndarray) -> np.ndarray:
    t = np.clip((value - edge0) / (edge1 - edge0), 0.0, 1.0)
    return t * t * (3.0 - 2.0 * t)


def generate_sky(width: int, height: int, seed: int = 1337) -> SkyImages:
    if width < 16 or height < 8 or width % 2:
        raise ValueError("width must be even and at least 16; height must be at least 8")

    longitude = (np.arange(width, dtype=np.float32) + 0.5) * (2 * np.pi / width)
    latitude = 0.5 * np.pi - (np.arange(height, dtype=np.float32) + 0.5) * (np.pi / height)
    lon, lat = np.meshgrid(longitude, latitude)
    direction = np.stack(
        (np.cos(lat) * np.cos(lon), np.sin(lat), np.cos(lat) * np.sin(lon)), axis=-1,
    ).astype(np.float32)

    warp = np.stack(
        (
            fbm3(direction * 1.7 + 11.3, seed + 101, 4),
            fbm3(direction * 1.7 + 37.1, seed + 102, 4),
            fbm3(direction * 1.7 + 71.7, seed + 103, 4),
        ),
        axis=-1,
    ) - 0.5
    macro = fbm3(direction * 0.82 + 5.7, seed + 51, 3)
    body = fbm3(direction * 2.4 + warp * 1.8, seed + 201, 6)
    detail = fbm3(direction * 15.0 + warp * 3.0, seed + 202, 4)
    dust_field = fbm3(direction * 1.15 + warp * 0.6 + 19.0, seed + 301, 4)
    accent_field = fbm3(direction * 1.3 + warp * 0.4 + 51.0, seed + 401, 3)

    cloud = smoothstep(0.36, 0.70, body + (macro - 0.5) * 0.48)
    cloud *= smoothstep(0.27, 0.64, macro)
    filament = np.exp(-np.abs(body - 0.55) * 38.0) * cloud
    absorption = smoothstep(0.40, 0.69, dust_field) * 0.92
    illumination = cloud * (1.0 - absorption) * (0.48 + detail * 0.85)
    accent = smoothstep(0.46, 0.69, accent_field)

    void = np.array([0.002, 0.004, 0.014], dtype=np.float32)
    mid = np.array([0.045, 0.24, 0.36], dtype=np.float32)
    violet = np.array([0.38, 0.035, 0.24], dtype=np.float32)
    core = np.array([0.42, 0.86, 0.98], dtype=np.float32)
    body_color = mid[None, None, :] * (1.0 - accent[..., None]) + violet[None, None, :] * accent[..., None]
    color = void + body_color * illumination[..., None]
    color += core * (filament * (1.0 - absorption) * 0.92)[..., None]
    color = 1.0 - np.exp(-color * 1.35)
    depth = np.clip(0.12 + cloud * 0.66 + filament * 0.18, 0.0, 1.0)

    return SkyImages(
        color=np.clip(color, 0.0, 1.0).astype(np.float32),
        depth=depth.astype(np.float32),
        width=width,
        height=height,
        seed=seed,
    )


def write_sky(output: Path, color: np.ndarray, depth: np.ndarray, metadata: dict) -> None:
    output.mkdir(parents=True, exist_ok=True)
    color_path = output / "layered-color.png"
    depth_path = output / "layered-depth.png"
    Image.fromarray(np.rint(np.clip(color, 0.0, 1.0) * 255).astype(np.uint8), "RGB").save(
        color_path, optimize=True,
    )
    Image.fromarray(np.rint(np.clip(depth, 0.0, 1.0) * 255).astype(np.uint8), "L").save(
        depth_path, optimize=True,
    )
    manifest = dict(metadata)
    manifest["sha256"] = {
        path.name: hashlib.sha256(path.read_bytes()).hexdigest() for path in (color_path, depth_path)
    }
    (output / "manifest.json").write_text(
        json.dumps(manifest, indent=2) + "\n", encoding="utf-8",
    )


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--width", type=int, default=2048)
    parser.add_argument("--height", type=int, default=1024)
    parser.add_argument("--seed", type=int, default=1337)
    args = parser.parse_args()
    images = generate_sky(args.width, args.height, args.seed)
    write_sky(args.output, images.color, images.depth, images.manifest())
    print(json.dumps(images.manifest()))


if __name__ == "__main__":
    main()
