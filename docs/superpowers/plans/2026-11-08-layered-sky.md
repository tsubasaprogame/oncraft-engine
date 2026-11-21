# Layered Sky RGB+Depth Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** Generate an original seamless nebula panorama with a matching depth map and show it with stable stars, galaxy and camera-depth parallax in both OpenGL and DX12.

**Architecture:** A deterministic offline NumPy/Pillow generator writes RGB+depth assets and a manifest. A new `LAYERED` mode reuses the existing texture uploads, profile packing, anti-aliased stars and galaxy; only the layered sampling branch and camera-position uniform are new.

**Tech Stack:** Python 3, NumPy, Pillow, unittest, Kotlin, LWJGL/OpenGL 3.3, C++17, DirectX 12/HLSL, JUnit 5, CTest, existing live capture harness.

## Global Constraints

- Work only on `dx12-render-client`; do not modify parallel UI or the versioned render contract.
- Use no AGPL, Asset Store, Unlicense or non-licensed source code. The generator and shader changes are original; any later copied MIT code requires its copyright and license notice.
- `PROCEDURAL` and `TEXTURE` retain their existing behavior. `LAYERED` is opt-in until visual acceptance.
- The runtime has no Python or neural-network dependency. Stars are not baked into the panorama.
- All animation is deterministic from game tick. `animationSpeed=0` stops internal drift.
- Camera rotation without camera translation creates no depth parallax. `parallaxStrength=0` disables depth displacement.
- Every visual claim requires a live capture and inspection. Do not claim a final multi-layer implementation: this plan delivers one RGB+depth layer.

---

### Task 1: Deterministic RGB+depth generator

**Files:**
- Create: `tools/skyforge.py`
- Create: `tools/test_skyforge.py`
- Create: `docs/render-layered-sky.md`
- Generate: `render-lwjgl/src/main/resources/render/layered/layered-color.png`
- Generate: `render-lwjgl/src/main/resources/render/layered/layered-depth.png`
- Generate: `render-lwjgl/src/main/resources/render/layered/manifest.json`
- Copy the same three files to: `render-dx12/assets/render/layered/`

**Interfaces:**
- Produces `generate_sky(width: int, height: int, seed: int = 1337) -> SkyImages`.
- `SkyImages` contains float32 `color` with shape `(height, width, 3)`, float32 `depth` with shape `(height, width)`, and `manifest() -> dict`.
- Produces `write_sky(output: Path, color: np.ndarray, depth: np.ndarray, metadata: dict) -> None`.
- Runtime consumes `layered/layered-color.png` and `layered/layered-depth.png` in both clients.

- [x] **Step 1: Write failing deterministic and seam tests**

```python
class SkyforgeTest(unittest.TestCase):
    def test_seed_is_deterministic_and_outputs_are_bounded(self):
        first = generate_sky(96, 48, seed=1337)
        second = generate_sky(96, 48, seed=1337)
        np.testing.assert_array_equal(first.color, second.color)
        np.testing.assert_array_equal(first.depth, second.depth)
        self.assertEqual(first.color.shape, (48, 96, 3))
        self.assertEqual(first.depth.shape, (48, 96))
        self.assertTrue(np.isfinite(first.color).all())
        self.assertTrue(np.isfinite(first.depth).all())
        self.assertGreaterEqual(float(first.color.min()), 0.0)
        self.assertLessEqual(float(first.color.max()), 1.0)
        self.assertGreaterEqual(float(first.depth.min()), 0.0)
        self.assertLessEqual(float(first.depth.max()), 1.0)

    def test_longitude_has_no_hard_seam(self):
        image = generate_sky(256, 128, seed=1337)
        error = np.abs(image.color[:, 0] - image.color[:, -1]).mean()
        self.assertLess(float(error), 0.035)
```

- [x] **Step 2: Run tests and confirm RED**

Run: `python -m unittest tools.test_skyforge -v` from the repository root.
Expected: FAIL because `tools/skyforge.py` does not exist.

- [x] **Step 3: Implement spherical multiscale generation**

```python
@dataclass
class SkyImages:
    color: np.ndarray
    depth: np.ndarray
    width: int
    height: int
    seed: int

    def manifest(self) -> dict:
        return {"version": 1, "width": self.width, "height": self.height, "seed": self.seed,
                "color": "layered-color.png", "depth": "layered-depth.png"}


def generate_sky(width: int, height: int, seed: int = 1337) -> SkyImages:
    if width < 16 or height < 8 or width % 2:
        raise ValueError("width must be even and at least 16; height must be at least 8")
    longitude = (np.arange(width, dtype=np.float32) + 0.5) * (2 * np.pi / width)
    latitude = 0.5 * np.pi - (np.arange(height, dtype=np.float32) + 0.5) * (np.pi / height)
    lon, lat = np.meshgrid(longitude, latitude)
    direction = np.stack((np.cos(lat) * np.cos(lon), np.sin(lat),
                          np.cos(lat) * np.sin(lon)), axis=-1)
    warp = np.stack((fbm3(direction * 1.7 + 11.3, seed + 101, 4),
                     fbm3(direction * 1.7 + 37.1, seed + 102, 4),
                     fbm3(direction * 1.7 + 71.7, seed + 103, 4)), axis=-1) - 0.5
    body = fbm3(direction * 2.4 + warp * 1.8, seed + 201, 6)
    detail = fbm3(direction * 15.0 + warp * 3.0, seed + 202, 4)
    dust = fbm3(direction * 1.15 + warp * 0.6 + 19.0, seed + 301, 4)
    cloud = np.clip((body - 0.40) * 4.2, 0.0, 1.0)
    filament = np.exp(-np.abs(body - 0.55) * 34.0) * cloud
    absorption = np.clip((dust - 0.43) * 3.4, 0.0, 0.90)
    illumination = cloud * (1.0 - absorption) * (0.55 + detail * 0.75)
    color = np.array([0.003, 0.006, 0.020]) + illumination[..., None] * np.array([0.08, 0.32, 0.48])
    color += filament[..., None] * np.array([0.34, 0.72, 0.86])
    color = 1.0 - np.exp(-color * 1.35)
    depth = np.clip(0.12 + cloud * 0.66 + filament * 0.18, 0.0, 1.0)
    return SkyImages(color=color.astype(np.float32), depth=depth.astype(np.float32),
                     width=width, height=height, seed=seed)
```

Define the helpers with these exact algorithms:

```python
def hash3(cell: np.ndarray, seed: int) -> np.ndarray:
    value = np.sin(cell[..., 0] * 127.1 + cell[..., 1] * 311.7
                   + cell[..., 2] * 74.7 + seed * 17.17) * 43758.5453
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
```

`write_sky` saves 8-bit RGB color, 8-bit grayscale depth and SHA-256 entries in `manifest.json`. Use independent seeds for body, warp, dust and granulation and do not add stars.

- [x] **Step 4: Run tests and generate the prototype**

Run: `python -m unittest tools.test_skyforge -v`
Expected: both tests PASS.

Run: `python tools/skyforge.py --output render-lwjgl/src/main/resources/render/layered --width 2048 --height 1024 --seed 1337`
Expected: two PNG files and a manifest with width `2048`, height `1024`, seed `1337`.

Copy the three outputs unchanged to `render-dx12/assets/render/layered/` and compare SHA-256.

- [x] **Step 5: Commit the generator and original assets**

```bash
git add tools/skyforge.py tools/test_skyforge.py docs/render-layered-sky.md render-lwjgl/src/main/resources/render/layered render-dx12/assets/render/layered
git commit -m "feat(render): generate layered sky color and depth assets"
```

### Task 2: OpenGL layered mode and camera parallax

**Files:**
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/RenderOptions.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/SkyDomeRenderer.kt`
- Modify: `render-lwjgl/src/main/resources/render/sky.frag`
- Test: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/RenderOptionsTest.kt`
- Test: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/SkyDomeRendererTest.kt`
- Modify: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/SkyVisualCaptureTest.kt`

**Interfaces:**
- Adds `SkyMode.LAYERED` and accepts `oncraft.render.skyMode=layered`.
- In `LAYERED`, texture unit 0 is color and unit 1 is depth; unit 2 is unused.
- Adds `uCameraPosition: vec3`; all existing profile uniforms retain their meanings.

- [x] **Step 1: Write failing option and live-layer tests**

```kotlin
@Test
fun `layered mode parses case insensitively`() {
    val options = RenderOptions.sky { key ->
        if (key == "oncraft.render.skyMode") "layered" else null
    }
    assertEquals(SkyMode.LAYERED, options.mode)
}

@Test
fun `layered sky renders generated resources without texture nebulae`() = withGl {
    val options = SkyOptions(mode = SkyMode.LAYERED)
    SkyDomeRenderer.fromResources(options).use { sky ->
        assertNotEquals(0, sky.texture)
        assertNotEquals(0, sky.nebulaTexture0)
        assertEquals(0, sky.nebulaTexture1)
        sky.draw(Matrix4f(), perspective(), options, tick = 30)
        assertEquals(GL_NO_ERROR, glGetError())
        assertTrue(readPixels().any { it.toInt() != 0 })
    }
}
```

- [x] **Step 2: Run narrow tests and confirm RED**

Run: `./gradlew.bat :render-lwjgl:test --tests "org.oncraft.render.lwjgl.RenderOptionsTest" --tests "org.oncraft.render.lwjgl.SkyDomeRendererTest" --console=plain`
Expected: FAIL because `LAYERED` and its resource path do not exist.

- [x] **Step 3: Implement layered loading and shared sampling**

```kotlin
enum class SkyMode { PROCEDURAL, LAYERED, TEXTURE }

// fromResources:
if (options.mode == SkyMode.LAYERED) {
    val color = decode("/render/layered/layered-color.png")
    val depth = decode("/render/layered/layered-depth.png")
    return try { SkyDomeRenderer(color, depth, null, store) }
    finally { listOf(color, depth).forEach { it?.let { image -> stbi_image_free(image.pixels) } } }
}
```

Extract camera translation from `Matrix4f(view).invert()` before removing translation from the view matrix. Upload the profile for `PROCEDURAL` and `LAYERED`. Set `uMode=2` for layered mode.

```glsl
vec2 layeredUv(vec3 direction, float depth) {
    vec3 displaced = normalize(direction + uCameraPosition * (depth - 0.5)
        * uParallaxStrength * 0.0008);
    displaced = rotateY(displaced, uTimeSeconds * 0.00035);
    return vec2(atan(displaced.z, displaced.x) / TAU + 0.5,
                0.5 - asin(clamp(displaced.y, -1.0, 1.0)) / PI);
}
```

Sample depth first, then color with wrapped longitude derivatives. Add the existing `spiralGalaxy` and `starLayer` contributions and apply the same tone mapping as procedural mode. Keep the `uMode==0` branch unchanged.

- [x] **Step 4: Run tests and capture OpenGL**

Run the narrow Gradle tests, then `python render-dx12/tests/sky_visual_compare.py --mode layered --label layered-first` after Task 3 supplies DX12.
Expected: tests PASS and OpenGL writes a nonempty `layered-first-opengl.png`.

- [x] **Step 5: Commit**

```bash
git add render-lwjgl
git commit -m "feat(render-lwjgl): add layered RGB depth sky"
```

### Task 3: Matching DX12 layered mode

**Files:**
- Modify: `render-dx12/src/dx/SkyRenderer.h`
- Modify: `render-dx12/src/dx/SkyRenderer.cpp`
- Modify: `render-dx12/src/dx/Renderer.cpp`
- Modify: `render-dx12/shaders/sky.hlsl`
- Modify: `render-dx12/src/main.cpp`
- Test: `render-dx12/tests/render_smoke.py`
- Test: `render-dx12/tests/sky_visual_compare.py`

**Interfaces:**
- Adds `SkyMode::Layered` and `--sky-mode layered`.
- `SkyConstants` appends `XMFLOAT3 cameraPosition` plus 4 bytes padding; HLSL declares the same layout and static size changes from 720 to 736.
- Layered SRV slots are `t0=color`, `t1=depth`, `t2=unused transparent fallback`.

- [x] **Step 1: Add failing smoke expectations**

```python
layered = run_client("--demo-scene", "sky", "--sky-mode", "layered", "--no-audio")
assert "BACKGROUND OK mode=LAYERED textures=2" in layered
```

- [x] **Step 2: Run smoke and confirm RED**

Run: `python render-dx12/tests/render_smoke.py`
Expected: FAIL because layered mode is not recognized.

- [x] **Step 3: Implement matching resources, constants and HLSL**

```cpp
enum class SkyMode { Procedural, Layered, Texture };

// End of SkyConstants and HLSL cbuffer:
XMFLOAT3 cameraPosition = {0, 0, 0};
float layeredPadding = 0;
```

For layered initialization use the textured root/pipeline, load `root / "layered" / "layered-color.png"` into `background` and `layered-depth.png` into `nebula0`, and create a transparent `nebula1` fallback without incrementing `textureCount`. Read camera translation from `inverseView.r[3]`.

Port `layeredUv` exactly from Task 2. In `PSMain`, `mode==2` samples depth/color, adds galaxy and stars, then tone-maps; `mode==0` retains the old textured path. Update readiness diagnostics so `Layered` requires two textures and reports `LAYERED textures=2`.

- [x] **Step 4: Build, test and capture the pair**

Run: `powershell -NoProfile -ExecutionPolicy Bypass -File render-dx12/build.ps1`
Run: `ctest --test-dir render-dx12/build -C Debug --output-on-failure`
Run: `python render-dx12/tests/render_smoke.py`
Run: `python render-dx12/tests/sky_visual_compare.py --mode layered --label layered-first`
Expected: build and tests PASS; both images are nonempty and mean absolute RGB difference per channel is at most `0.25`.

- [x] **Step 5: Inspect and commit**

Inspect `render-dx12/build/layered-first-comparison.png` at full size. Do not describe it as visually successful until it has actually been viewed.

```bash
git add render-dx12
git commit -m "feat(render-dx12): add layered RGB depth sky"
```

### Task 4: Visual gate and verification

**Files:**
- Modify only files with demonstrated defects.
- Report: `render-dx12/build/layered-first-comparison.png`
- Report: `render-dx12/build/layered-first-metrics.json`

**Interfaces:**
- User receives the comparison image, exact metrics and explicit statement that this is the first single-layer prototype.

- [x] **Step 1: Check depth behavior**

Capture the same view with default `parallaxStrength=1` and a test profile with `parallaxStrength=0`. Confirm depth displacement disappears at zero. Capture two ticks and confirm `animationSpeed=0` freezes internal drift. Use existing profile override arguments; do not add new runtime controls for this test.

- [x] **Step 2: Run full checks**

Run: `./gradlew.bat check --console=plain`
Run: `ctest --test-dir render-dx12/build -C Debug --output-on-failure`
Run: `python render-dx12/tests/render_smoke.py`
Expected: all PASS. Inspect `git diff --check` and `git status --short --branch`.

- [x] **Step 3: Stop test processes and show the result**

Stop Java/Gradle/bridge/DX12 processes belonging to this workspace and verify ports `4764/4765` are closed. Show the comparison without calling it “wow” or final until the owner approves the composition.

- [x] **Step 4: Commit verified fixes**

```bash
git add docs render-lwjgl render-dx12 tools
git commit -m "test(render): verify layered sky prototype"
```

Do not push until the existing seven verified commits and the current working series have been reviewed together. Publish only `dx12-render-client`, never `main`.
