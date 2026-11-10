"""Generate original seamless nebula layers and a galaxy for the OnCraft sky."""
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
    far_haze: np.ndarray
    main_emission: np.ndarray
    dust: np.ndarray
    near_filaments: np.ndarray
    galaxy: np.ndarray
    width: int
    height: int
    seed: int

    def manifest(self) -> dict:
        return {
            "version": 2,
            "width": self.width,
            "height": self.height,
            "galaxyWidth": self.galaxy.shape[1],
            "galaxyHeight": self.galaxy.shape[0],
            "seed": self.seed,
            "color": "layered-color.png",
            "depth": "layered-depth.png",
            "layers": {
                "farHaze": "far-haze.png",
                "mainEmission": "main-emission.png",
                "dust": "dust.png",
                "nearFilaments": "near-filaments.png",
                "galaxy": "galaxy.png",
            },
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


def generate_galaxy(size: int, seed: int) -> np.ndarray:
    axis = (np.arange(size, dtype=np.float32) + 0.5) / size * 2.0 - 1.0
    x, y = np.meshgrid(axis, -axis)
    radius = np.hypot(x, y)
    angle = np.arctan2(y, x)
    points = np.stack((x, y, np.zeros_like(x)), axis=-1)
    warp = fbm3(points * 3.1 + 7.3, seed + 811, 3) - 0.5
    clumps = fbm3(points * 13.0 + 19.1, seed + 812, 4)
    fine = fbm3(points * 42.0 + 37.7, seed + 813, 2)
    disturbed_angle = angle + warp * 0.58 + np.sin(radius * 8.0) * 0.08
    primary = (0.5 + 0.5 * np.cos(
        3.0 * disturbed_angle - 4.4 * np.log(radius + 0.11),
    )) ** 5
    secondary = (0.5 + 0.5 * np.cos(
        5.0 * disturbed_angle - 6.1 * np.log(radius + 0.16) + 1.7,
    )) ** 9
    envelope = 1.0 - smoothstep(0.70, 1.0, radius)
    arms = (primary + secondary * 0.34) * np.exp(-radius * 1.75)
    arms *= smoothstep(0.08, 0.22, radius) * envelope * (0.35 + clumps * 1.45)
    disk = np.exp(-radius * 3.1) * envelope * (0.45 + clumps * 0.75)
    bulge = np.exp(-radius * radius * 11.0)
    core = np.exp(-radius * radius * 48.0)
    dust_lane = (0.5 + 0.5 * np.cos(
        3.0 * disturbed_angle - 4.4 * np.log(radius + 0.11) + 0.72,
    )) ** 12
    dust_mask = dust_lane * smoothstep(0.18, 0.32, radius) * envelope * 0.52
    clusters = smoothstep(0.66, 0.88, fine) * arms
    warm = np.array([1.0, 0.67, 0.34], dtype=np.float32)
    blue = np.array([0.28, 0.56, 1.0], dtype=np.float32)
    violet = np.array([0.52, 0.25, 0.62], dtype=np.float32)
    rgb = warm * (core * 1.35 + bulge * 0.32)[..., None]
    rgb += blue * (arms * 0.82 + clusters * 0.55)[..., None]
    rgb += violet * (disk * 0.24)[..., None]
    rgb *= 1.0 - dust_mask[..., None]
    alpha = np.clip(core + bulge * 0.38 + disk * 0.28 + arms * 0.82, 0.0, 1.0)
    alpha *= 1.0 - smoothstep(0.84, 1.0, radius)
    alpha[radius >= 1.0] = 0.0
    result = np.concatenate((np.clip(rgb, 0.0, 1.0), alpha[..., None]), axis=-1)
    result[0, :, 3] = result[-1, :, 3] = 0.0
    result[:, 0, 3] = result[:, -1, 3] = 0.0
    return result.astype(np.float32)


def generate_sky(
    width: int,
    height: int,
    seed: int = 1337,
    galaxy_size: int | None = None,
) -> SkyImages:
    if width < 16 or height < 8 or width % 2:
        raise ValueError("width must be even and at least 16; height must be at least 8")
    galaxy_size = width if galaxy_size is None else galaxy_size
    if galaxy_size < 16:
        raise ValueError("galaxy_size must be at least 16")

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

    shadow = np.array([0.008, 0.018, 0.035], dtype=np.float32)
    haze_alpha = smoothstep(0.28, 0.72, macro) * 0.20
    far_haze = np.concatenate(
        (
            np.broadcast_to(mid * 0.55, (*cloud.shape, 3)) * (0.55 + macro[..., None] * 0.45),
            haze_alpha[..., None],
        ),
        axis=-1,
    )
    emission_alpha = cloud * (1.0 - absorption) * 0.88
    emission_rgb = body_color * (0.48 + detail[..., None] * 0.85)
    main_emission = np.concatenate((emission_rgb, emission_alpha[..., None]), axis=-1)
    dust_alpha = absorption * cloud * 0.76
    dust_rgb = np.broadcast_to(shadow, (*cloud.shape, 3)) * (0.65 + detail[..., None] * 0.35)
    dust = np.concatenate((dust_rgb, dust_alpha[..., None]), axis=-1)
    filament_alpha = filament * (1.0 - absorption) * 0.86
    filament_rgb = np.broadcast_to(core, (*cloud.shape, 3))
    near_filaments = np.concatenate((filament_rgb, filament_alpha[..., None]), axis=-1)

    return SkyImages(
        color=np.clip(color, 0.0, 1.0).astype(np.float32),
        depth=depth.astype(np.float32),
        far_haze=np.clip(far_haze, 0.0, 1.0).astype(np.float32),
        main_emission=np.clip(main_emission, 0.0, 1.0).astype(np.float32),
        dust=np.clip(dust, 0.0, 1.0).astype(np.float32),
        near_filaments=np.clip(near_filaments, 0.0, 1.0).astype(np.float32),
        galaxy=generate_galaxy(galaxy_size, seed),
        width=width,
        height=height,
        seed=seed,
    )


def write_sky(output: Path, images: SkyImages) -> None:
    output.mkdir(parents=True, exist_ok=True)
    paths = [output / "layered-color.png", output / "layered-depth.png"]
    Image.fromarray(np.rint(np.clip(images.color, 0.0, 1.0) * 255).astype(np.uint8), "RGB").save(
        paths[0], optimize=True,
    )
    Image.fromarray(np.rint(np.clip(images.depth, 0.0, 1.0) * 255).astype(np.uint8), "L").save(
        paths[1], optimize=True,
    )
    layers = {
        "far-haze.png": images.far_haze,
        "main-emission.png": images.main_emission,
        "dust.png": images.dust,
        "near-filaments.png": images.near_filaments,
        "galaxy.png": images.galaxy,
    }
    for name, layer in layers.items():
        path = output / name
        Image.fromarray(np.rint(np.clip(layer, 0.0, 1.0) * 255).astype(np.uint8), "RGBA").save(
            path, optimize=True,
        )
        paths.append(path)
    manifest = images.manifest()
    manifest["sha256"] = {
        path.name: hashlib.sha256(path.read_bytes()).hexdigest()
        for path in sorted(paths, key=lambda item: item.name)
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
    parser.add_argument("--galaxy-size", type=int, default=1024)
    args = parser.parse_args()
    images = generate_sky(args.width, args.height, args.seed, galaxy_size=args.galaxy_size)
    write_sky(args.output, images)
    print(json.dumps(images.manifest()))


if __name__ == "__main__":
    main()
