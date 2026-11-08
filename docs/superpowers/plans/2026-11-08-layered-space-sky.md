# Spatial Layered Sky Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the single RGB+depth `LAYERED` prototype with four independently moving nebula layers, nebula-hosted spatial stars and an original natural galaxy in matching OpenGL and DX12 renderers.

**Architecture:** `tools/skyforge.py` reuses the approved spherical FBM fields and writes four straight-alpha RGBA panoramas plus a transparent RGBA galaxy sprite. A new strict `layeredSky` profile section supplies depths, motion, blend modes and a deterministic far-to-near object order; both shaders consume the same five textures and formulas without runtime FBM, raymarch or changes to the render protocol.

**Tech Stack:** Python 3, NumPy, Pillow, unittest, Kotlin, Jackson, LWJGL/OpenGL 3.3, C++17, nlohmann-json, DirectX 12/HLSL, JUnit 5, CTest, existing live capture harness.

## Global Constraints

- Work only on `dx12-render-client`; do not modify parallel UI, `main` or the versioned render contract.
- `PROCEDURAL` and `TEXTURE` retain existing behavior and their existing `nebulaLayers`, `starLayers` and `galaxy` settings.
- Remove the old `starLayer(...)` calls and old visual star distribution from `LAYERED`; do not merely disable them in JSON.
- Reuse the approved `macro`, `body`, `detail`, `dust_field`, `accent_field` and `filament` generator fields. Do not replace the approved nebula composition with a new noise recipe.
- Runtime uses exactly five texture resources in `LAYERED`: `t0/unit0=far-haze`, `t1/unit1=main-emission`, `t2/unit2=dust`, `t3/unit3=near-filaments`, `t4/unit4=galaxy`.
- All four panoramas are required. The galaxy texture is required when its object is enabled. Missing resources produce diagnostics and no incomplete frame or hidden fallback.
- Default depths are galaxy `24`, far stars `20`, haze `12`, middle stars `9`, emission `7`, dust `4`, near stars `3`, filaments `2`. Enabled objects with equal depths are rejected.
- Default blend modes are haze/dust `alpha`, emission/filaments `additive`. Straight-alpha PNGs are premultiplied in the shader before composition.
- Stars use world direction, camera translation divided by depth and their own drift/rotation. Camera orientation and `uViewForward` never offset layered stars.
- `animationSpeed=0` freezes all internal movement; `parallaxStrength=0` removes translation displacement.
- Python, NumPy and Pillow are generation-only dependencies. Runtime adds no Python, neural-network or third-party shader dependency.
- Run narrow tests first, then full Gradle `check`, CTest, DX12 smoke and live OpenGL/DX12 comparison. Every visual claim requires actual image inspection.
- Do not stop or replace the owner's already running full game. Use only the existing opt-in capture processes for verification.

---

### Task 1: Four-layer generator and natural galaxy

**Files:**
- Modify: `tools/skyforge.py`
- Modify: `tools/test_skyforge.py`
- Modify: `docs/superpowers/specs/2026-11-08-layered-space-sky-design.md`
- Generate in both `render-lwjgl/src/main/resources/render/layered/` and `render-dx12/assets/render/layered/`: `far-haze.png`, `main-emission.png`, `dust.png`, `near-filaments.png`, `galaxy.png`, `manifest.json`
- Preserve in both resource directories: `layered-color.png`, `layered-depth.png`

**Interfaces:**
- `SkyImages` retains `color`, `depth`, `width`, `height`, `seed` and adds float32 `far_haze`, `main_emission`, `dust`, `near_filaments`, `galaxy`; the first four have shape `(height,width,4)`, galaxy has shape `(1024,1024,4)` at production size.
- `generate_sky(width: int, height: int, seed: int = 1337) -> SkyImages` remains the single generation entry point.
- `write_sky(output: Path, images: SkyImages) -> None` writes the two legacy images, five new images and SHA-256 for all seven PNGs.

- [ ] **Step 1: Write failing layer, seam, galaxy and manifest tests**

Replace the old write test and extend determinism with these assertions:

```python
first = generate_sky(96, 48, seed=1337)
second = generate_sky(96, 48, seed=1337)
for name in ("far_haze", "main_emission", "dust", "near_filaments", "galaxy"):
    first_layer = getattr(first, name)
    np.testing.assert_array_equal(first_layer, getattr(second, name))
    self.assertEqual(first_layer.shape[-1], 4)
    self.assertTrue(np.isfinite(first_layer).all())
    self.assertGreaterEqual(float(first_layer.min()), 0.0)
    self.assertLessEqual(float(first_layer.max()), 1.0)
self.assertEqual(first.far_haze.shape, (48, 96, 4))
self.assertEqual(first.galaxy.shape, (96, 96, 4))
self.assertEqual(float(first.galaxy[0, :, 3].max()), 0.0)
self.assertEqual(float(first.galaxy[-1, :, 3].max()), 0.0)
self.assertEqual(float(first.galaxy[:, 0, 3].max()), 0.0)
self.assertEqual(float(first.galaxy[:, -1, 3].max()), 0.0)
center = first.galaxy[40:56, 40:56, :3].mean()
ring = first.galaxy[28:36, 28:36, :3].mean()
self.assertGreater(float(center), float(ring))
for layer in (first.far_haze, first.main_emission, first.dust, first.near_filaments):
    self.assertLess(float(np.abs(layer[:, 0] - layer[:, -1]).mean()), 0.035)
```

The manifest test writes `generate_sky(32,16,7)`, calls `write_sky(output, images)` and verifies every name in this tuple:

```python
names = (
    "layered-color.png", "layered-depth.png", "far-haze.png",
    "main-emission.png", "dust.png", "near-filaments.png", "galaxy.png",
)
for name in names:
    self.assertEqual(manifest["sha256"][name], hashlib.sha256((output / name).read_bytes()).hexdigest())
```

- [ ] **Step 2: Run generator tests and confirm RED**

Run: `python -m unittest tools.test_skyforge -v`
Expected: FAIL because the five new `SkyImages` fields and `write_sky(output, images)` do not exist.

- [ ] **Step 3: Split the approved fields without replacing their recipe**

Keep the existing direction, warp, six approved fields, `cloud`, `absorption`, `illumination`, `accent`, palette and legacy `color/depth` calculations unchanged. Add straight-alpha layers before the legacy return:

```python
shadow = np.array([0.008, 0.018, 0.035], dtype=np.float32)
haze_alpha = smoothstep(0.28, 0.72, macro) * 0.20
far_haze = np.concatenate((
    np.broadcast_to(mid * 0.55, (*cloud.shape, 3)) * (0.55 + macro[..., None] * 0.45),
    haze_alpha[..., None],
), axis=-1)
emission_alpha = cloud * (1.0 - absorption) * 0.88
emission_rgb = body_color * (0.48 + detail[..., None] * 0.85)
main_emission = np.concatenate((emission_rgb, emission_alpha[..., None]), axis=-1)
dust_alpha = absorption * cloud * 0.76
dust_rgb = np.broadcast_to(shadow, (*cloud.shape, 3)) * (0.65 + detail[..., None] * 0.35)
dust = np.concatenate((dust_rgb, dust_alpha[..., None]), axis=-1)
filament_alpha = filament * (1.0 - absorption) * 0.86
filament_rgb = np.broadcast_to(core, (*cloud.shape, 3))
near_filaments = np.concatenate((filament_rgb, filament_alpha[..., None]), axis=-1)
```

Add `generate_galaxy(size: int, seed: int) -> np.ndarray` with an original deterministic sprite. The implementation must use these concrete operations, not a perfect analytic spiral:

```python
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
    primary = (0.5 + 0.5 * np.cos(3.0 * disturbed_angle - 4.4 * np.log(radius + 0.11))) ** 5
    secondary = (0.5 + 0.5 * np.cos(5.0 * disturbed_angle - 6.1 * np.log(radius + 0.16) + 1.7)) ** 9
    envelope = 1.0 - smoothstep(0.70, 1.0, radius)
    arms = (primary + secondary * 0.34) * np.exp(-radius * 1.75) * smoothstep(0.08, 0.22, radius)
    arms *= envelope * (0.35 + clumps * 1.45)
    disk = np.exp(-radius * 3.1) * envelope * (0.45 + clumps * 0.75)
    bulge = np.exp(-radius * radius * 11.0)
    core = np.exp(-radius * radius * 48.0)
    dust_lane = (0.5 + 0.5 * np.cos(3.0 * disturbed_angle - 4.4 * np.log(radius + 0.11) + 0.72)) ** 12
    dust_mask = dust_lane * smoothstep(0.18, 0.32, radius) * envelope * 0.52
    clusters = smoothstep(0.66, 0.88, fine) * arms
    warm = np.array([1.0, 0.67, 0.34], dtype=np.float32)
    blue = np.array([0.28, 0.56, 1.0], dtype=np.float32)
    violet = np.array([0.52, 0.25, 0.62], dtype=np.float32)
    rgb = warm * (core * 1.35 + bulge * 0.32)[..., None]
    rgb += blue * (arms * 0.82 + clusters * 0.55)[..., None]
    rgb += violet * (disk * 0.24)[..., None]
    rgb *= (1.0 - dust_mask[..., None])
    alpha = np.clip(core + bulge * 0.38 + disk * 0.28 + arms * 0.82, 0.0, 1.0)
    alpha *= 1.0 - smoothstep(0.84, 1.0, radius)
    alpha[(radius >= 1.0)] = 0.0
    result = np.concatenate((np.clip(rgb, 0.0, 1.0), alpha[..., None]), axis=-1)
    result[0, :, 3] = result[-1, :, 3] = 0.0
    result[:, 0, 3] = result[:, -1, 3] = 0.0
    return result.astype(np.float32)
```

Set `galaxy=generate_galaxy(galaxy_size, seed)`. `generate_sky(..., galaxy_size=None)` defaults to `width` for small tests, while the CLI exposes `--galaxy-size` with default `1024`; tests use `96 × 96` and production uses `1024 × 1024`. Clip every layer to `[0,1]` and cast to float32.

- [x] **Step 4: Write all resources and verify hashes**

Replace `write_sky` with a function that saves legacy RGB/L images plus four RGBA panoramas and the RGBA galaxy using `Image.fromarray(np.rint(np.clip(layer,0,1)*255).astype(np.uint8), "RGBA")`. Build `manifest["sha256"]` by hashing every saved path sorted by filename; include `galaxyWidth` and `galaxyHeight` in metadata.

Run: `python -m unittest tools.test_skyforge -v`
Expected: all tests PASS.

Run: `python tools/skyforge.py --output render-lwjgl/src/main/resources/render/layered --width 2048 --height 1024 --seed 1337 --galaxy-size 1024`
Then copy all seven PNGs and `manifest.json` unchanged to `render-dx12/assets/render/layered/` and compare `Get-FileHash` SHA-256 pairs.

- [x] **Step 5: Inspect the generated galaxy and commit**

Open a 1024 × 1024 preview over a dark background. Confirm bright warm core, irregular arms, blue clusters, offset dust and fully transparent edges; tune only galaxy parameters if a central dark funnel appears.

```bash
git add tools docs/superpowers/specs/2026-11-08-layered-space-sky-design.md render-lwjgl/src/main/resources/render/layered render-dx12/assets/render/layered
git commit -m "feat(render): generate spatial nebula layers and galaxy"
```

### Task 2: Strict independent layered profile and deterministic order

**Files:**
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/SkyProfile.kt`
- Modify: both `render/sky-profile.json` files
- Test: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/SkyProfileTest.kt`
- Test: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/SkyProfileStoreTest.kt`
- Modify: `render-dx12/src/sky/SkyProfile.h`
- Modify: `render-dx12/src/sky/SkyProfile.cpp`
- Test: `render-dx12/tests/sky_profile_tests.cpp`

**Interfaces:**
- Kotlin adds `enum class LayeredBlend { ALPHA, ADDITIVE }`, `LayeredPanorama`, `LayeredGalaxySettings`, `LayeredSkySettings` and `SkyProfile.layeredSky`.
- C++ adds matching `LayeredBlend`, `LayeredPanorama`, `LayeredGalaxySettings`, `LayeredSkySettings` and `SkyProfile::layeredSky`.
- Both expose `layeredCompositionOrder(settings)`: galaxy ID `0`, star IDs `1…3`, panorama IDs `4…7`; return eight IDs sorted by descending depth, disabled slots `-1`.
- Both reject non-finite/non-numeric layered values, depth `<= 0`, unknown blend, non-unit galaxy center and duplicate enabled depths with an exception containing `layeredSky`.

- [ ] **Step 1: Add failing Kotlin and C++ profile tests**

Kotlin:

```kotlin
@Test
fun `layered profile is independent and sorted far to near`() {
    val profile = SkyProfileLoader.default()
    assertEquals(listOf(0, 1, 4, 2, 5, 6, 3, 7), layeredCompositionOrder(profile.layeredSky))
    assertEquals(12f, profile.layeredSky.layers[0].depth)
    assertEquals(LayeredBlend.ADDITIVE, profile.layeredSky.layers[1].blend)
    assertEquals(24f, profile.layeredSky.galaxy.depth)
}

@Test
fun `layered rejects invalid blend depth and duplicate depths`() {
    for (json in listOf(
        """{"version":1,"layeredSky":{"layers":[{"blend":"multiply"}]}}""",
        """{"version":1,"layeredSky":{"layers":[{"depth":0}]}}""",
        """{"version":1,"layeredSky":{"galaxy":{"depth":20}}}""",
        """{"version":1,"layeredSky":{"layers":[{"opacity":"bright"}]}}""",
    )) {
        val error = assertFailsWith<IllegalArgumentException> { SkyProfileLoader.load(json.encodeToByteArray()) }
        assertTrue(error.message!!.contains("layeredSky"))
    }
}
```

C++ adds equivalent `expect(...)` checks for the default order and `expectThrows(...)` for the same four JSON strings. Existing tests must still assert three old procedural star layers and the old galaxy.

- [ ] **Step 2: Run narrow tests and confirm RED**

Run: `./gradlew.bat :render-lwjgl:test --tests "org.oncraft.render.lwjgl.SkyProfileTest" --tests "org.oncraft.render.lwjgl.SkyProfileStoreTest" --console=plain`
Run: `render-dx12/build/Debug/oncraft-dx12-sky-profile-tests.exe` after compiling that target.
Expected: compilation/test FAIL because `layeredSky` and order APIs are absent.

- [ ] **Step 3: Implement matching models and strict parsing**

Use these Kotlin defaults and semantics:

```kotlin
enum class LayeredBlend { ALPHA, ADDITIVE }

data class LayeredPanorama(
    val enabled: Boolean = true,
    val depth: Float,
    val opacity: Float,
    val rotationDegreesPerSecond: Float,
    val driftPerSecond: List<Float>,
    val blend: LayeredBlend,
)

data class LayeredGalaxySettings(
    val enabled: Boolean = true,
    val center: List<Float> = listOf(-0.34f, -0.20f, -0.86f),
    val depth: Float = 24f,
    val angularSizeDegrees: Float = 34f,
    val tiltDegrees: Float = 58f,
    val rollDegrees: Float = -18f,
    val opacity: Float = 0.9f,
    val rotationDegreesPerSecond: Float = 0.001f,
    val driftPerSecond: List<Float> = listOf(0f, 0f, 0f),
)

data class LayeredSkySettings(
    val layers: List<LayeredPanorama> = listOf(
        LayeredPanorama(depth=12f, opacity=0.75f, rotationDegreesPerSecond=0.0004f,
            driftPerSecond=listOf(0.0002f,0f,0.0001f), blend=LayeredBlend.ALPHA),
        LayeredPanorama(depth=7f, opacity=0.95f, rotationDegreesPerSecond=-0.0007f,
            driftPerSecond=listOf(-0.0003f,0.0001f,0f), blend=LayeredBlend.ADDITIVE),
        LayeredPanorama(depth=4f, opacity=0.90f, rotationDegreesPerSecond=0.0011f,
            driftPerSecond=listOf(0.0005f,-0.0001f,0.0002f), blend=LayeredBlend.ALPHA),
        LayeredPanorama(depth=2f, opacity=0.85f, rotationDegreesPerSecond=-0.0018f,
            driftPerSecond=listOf(-0.0007f,0.0002f,0f), blend=LayeredBlend.ADDITIVE),
    ),
    val stars: List<StarLayer> = listOf(
        StarLayer(density=1.2f,size=1.1f,brightness=1.0f,depth=20f,parallax=0f,rotationDegreesPerSecond=0.0003f,seedOffset=101),
        StarLayer(density=0.75f,size=1.8f,brightness=1.3f,depth=9f,parallax=0f,rotationDegreesPerSecond=-0.0006f,seedOffset=211),
        StarLayer(density=0.25f,size=2.8f,brightness=1.8f,depth=3f,parallax=0f,rotationDegreesPerSecond=0.001f,seedOffset=307),
    ),
    val galaxy: LayeredGalaxySettings = LayeredGalaxySettings(),
)
```

`layeredCompositionOrder` builds `(id, depth)` only for enabled objects, sorts by `depth` descending and appends `-1` until eight entries. Parsing fills omitted layers/stars by index from defaults, caps at `4/3`, and validates all enabled depths before returning.

Add strict helpers rather than reusing clamping helpers for this section:

```kotlin
private fun JsonNode.strictFloat(name: String, default: Float, min: Float, max: Float): Float {
    val node = get(name) ?: return default
    require(node.isNumber && node.asDouble().isFinite()) { "layeredSky.$name must be finite numeric" }
    val value = node.asDouble().toFloat()
    require(value in min..max) { "layeredSky.$name must be in $min..$max" }
    return value
}
```

Use depth range `0.01…1000`, opacity `0…1`, rotation `-30…30`, drift `-1…1`, angular size `1…120`, tilt `-85…85`, roll `-180…180`; center must have three finite numbers and length within `0.001` of `1`. `blend` accepts case-insensitive `alpha/additive` only. C++ uses the same ranges, defaults, order and messages. Existing procedural parsers remain unchanged.

- [ ] **Step 4: Write identical JSON sections and pass tests**

Add the complete `layeredSky` object to both JSON files using the exact defaults above. Copy one finished file over the other so procedural and layered settings cannot drift.

Run the two narrow commands from Step 2.
Expected: all new and existing profile/store tests PASS.

- [ ] **Step 5: Commit**

```bash
git add render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/SkyProfile.kt render-lwjgl/src/main/resources/render/sky-profile.json render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/SkyProfileTest.kt render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/SkyProfileStoreTest.kt render-dx12/src/sky render-dx12/tests/sky_profile_tests.cpp render-dx12/assets/render/sky-profile.json
git commit -m "feat(render): add strict layered sky profile"
```

### Task 3: OpenGL five-texture composition and replacement stars

**Files:**
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/SkyDomeRenderer.kt`
- Modify: `render-lwjgl/src/main/resources/render/sky.frag`
- Test: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/SkyDomeRendererTest.kt`

**Interfaces:**
- Adds `nebulaTexture2`, `nebulaTexture3`, `galaxyTexture`; layered units `0…4` match Global Constraints.
- Adds `uNebula2`, `uNebula3`, `uGalaxyTexture`, `uLayeredA[4]`, `uLayeredB[4]`, `uLayeredOrder[8]`.
- Reuses `uStarA/B/C` and `uGalaxyA…E` for layered values only in `uMode==2`; procedural packing is unchanged.
- Adds GLSL `spatialDirection`, `layeredUv`, `sampleLayeredGalaxy`, `spatialStarLayer` and `layeredColor`.

- [ ] **Step 1: Write failing five-resource, star-space and translation tests**

Update the layered resource test to require all five nonzero texture IDs. Add a source-contract regression test that prevents the removed camera-attached field from returning while preserving it for `PROCEDURAL`:

```kotlin
@Test
fun `layered stars never use camera angles or the old star entry point`() {
    val source = requireNotNull(javaClass.getResource("/render/sky.frag")).readText()
    val spatialStars = source.substringAfter("vec3 spatialStarLayer").substringBefore("vec4 textureNebulaLayer")
    assertFalse(spatialStars.contains("cameraAngles"))
    assertFalse(spatialStars.contains("uViewForward"))
    val layeredMain = source.substringAfter("vec3 layeredColor").substringBefore("void main")
    assertFalse(layeredMain.contains("spiralGalaxy("))
    assertFalse(layeredMain.contains(" starLayer("))
}
```

Retain translation/zero-parallax and zero-animation tests, but construct test renderers with five RGBA buffers. The translation test must show different frames at nonzero strength and byte-identical frames at zero strength; this verifies depth parallax without incorrectly expecting two different camera orientations to produce the same image. Add a missing-layer test proving a renderer without `main-emission` draws no pixels in layered mode.

- [ ] **Step 2: Run narrow renderer tests and confirm RED**

Run: `./gradlew.bat :render-lwjgl:test --tests "org.oncraft.render.lwjgl.SkyDomeRendererTest" --console=plain`
Expected: FAIL because only two layered resources exist and the old depth shader is active.

- [ ] **Step 3: Implement loading, uniforms and resource lifecycle**

Load the five resource names from Global Constraints in `fromResources`. Free all decoded STB buffers in `finally`; delete all five GL textures in `close`; bind/unbind units `0…4` symmetrically. Readiness requires four panorama IDs and a galaxy ID only when `profile.layeredSky.galaxy.enabled`.

Pack each panorama as:

```kotlin
glUniform4f(uniform("uLayeredA[$index]"), layer.depth, layer.opacity,
    layer.rotationDegreesPerSecond, if (layer.enabled) 1f else 0f)
glUniform4f(uniform("uLayeredB[$index]"), layer.driftPerSecond[0],
    layer.driftPerSecond[1], layer.driftPerSecond[2],
    if (layer.blend == LayeredBlend.ADDITIVE) 1f else 0f)
glUniform1iv(uniform("uLayeredOrder"), layeredCompositionOrder(profile.layeredSky).toIntArray())
```

In layered mode pack stars from `profile.layeredSky.stars` and galaxy from `profile.layeredSky.galaxy`; otherwise retain current packing. `uLayeredOrder` is one uniform containing an eight-element `int[]`, not eight separately named locations.

- [ ] **Step 4: Implement shared spatial sampling and delete old layered stars**

Keep `spiralGalaxy`, `starLayer` and the `uMode==1/0` branches unchanged. Remove `spiralGalaxy(direction)` and the `starLayer` loop from `uMode==2`; call `layeredColor(direction)` instead.

Use these exact coordinate and composition formulas:

```glsl
vec3 spatialDirection(vec3 direction, float depth, float rotation, vec3 drift) {
    vec3 point = direction + uCameraPosition * uParallaxStrength * 0.0008 / max(depth, 0.01);
    point = rotateY(point, radians(rotation) * uTimeSeconds);
    return normalize(point + drift * uTimeSeconds);
}

vec2 layeredUv(vec3 direction, int index) {
    vec4 a = uLayeredA[index];
    vec3 point = spatialDirection(direction, a.x, a.z, uLayeredB[index].xyz);
    return vec2(atan(point.z, point.x) / TAU + 0.5,
        0.5 - asin(clamp(point.y, -1.0, 1.0)) / PI);
}

vec4 layeredSample(sampler2D image, vec2 uv, float opacity, bool additive) {
    vec2 dx = dFdx(uv), dy = dFdy(uv);
    dx.x = mod(dx.x + 0.5, 1.0) - 0.5;
    dy.x = mod(dy.x + 0.5, 1.0) - 0.5;
    vec4 texel = textureGrad(image, uv, dx, dy);
    float alpha = clamp(texel.a * opacity, 0.0, 1.0);
    return vec4(texel.rgb * alpha, additive ? 0.0 : alpha);
}
```

`spatialStarLayer` may reuse only the current hash, compact support, `fwidth`, energy and color math. Its sample point comes from `spatialDirection(direction,a.w,b.y,uStarC[index].xyz)`, never `cameraAngles`/`uViewForward`. Its presence test becomes:

```glsl
float nebulaPresence = smoothstep(0.025, 0.32, emissionAlpha);
if (presence > a.x * 0.17 * mix(0.025, 1.0, nebulaPresence)) return vec3(0.0);
```

Compute `emissionAlpha` once per pixel from `main-emission` using `layeredUv(direction,1)`. Galaxy projection uses world center, translation/depth, own drift and roll; `uv = projected / (2.0*tan(radians(angularSize)*0.5)) + 0.5`, rejects outside `[0,1]`, and returns additive premultiplied RGBA. `layeredColor` starts at `uPalette[0]`, iterates eight order IDs, samples only the selected object, applies `over`, then performs the existing `1-exp(-color*1.18)` tone map once.

- [ ] **Step 5: Pass tests and capture OpenGL**

Run the narrow renderer tests, then `python render-dx12/tests/sky_visual_compare.py --mode layered --label layered-spatial` is expected to reach DX12 only after Task 4; for this task run the narrow tests and an OpenGL-only `SkyVisualCaptureTest` capture.

Expected: tests PASS, no GL error, all five resources load, translation/zero-strength behavior passes and the spatial star source contains no camera-angle offset.

- [ ] **Step 6: Commit**

```bash
git add render-lwjgl/src/main render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/SkyDomeRendererTest.kt
git commit -m "feat(render-lwjgl): compose spatial layered sky"
```

### Task 4: Matching DX12 descriptors, constants and HLSL

**Files:**
- Modify: `render-dx12/src/dx/SkyRenderer.cpp`
- Modify: `render-dx12/shaders/sky.hlsl`
- Test: `render-dx12/tests/render_smoke.py`
- Modify: `render-dx12/tests/star_motion_stability.py`

**Interfaces:**
- SRV heap and root range contain five descriptors in all textured modes; layered slots match Global Constraints.
- `SkyConstants` adds `XMFLOAT4 layeredA[4]`, `layeredB[4]` and `DirectX::XMINT4 layeredOrder[2]`; final size is `896` bytes with `static_assert(sizeof(SkyConstants)==896)`.
- HLSL declares matching `float4 layeredA[4]`, `layeredB[4]` and `int4 layeredOrder[2]`; texture aliases are `farHaze:t0`, `mainEmission:t1`, `dust:t2`, `nearFilaments:t3`, `galaxySprite:t4`, while old texture-mode sampler names remain valid aliases for slots `t0…t2`.
- Default smoke reports `BACKGROUND OK mode=LAYERED textures=5`.

- [ ] **Step 1: Write failing smoke and layered star-motion expectations**

Change the expected layered line to `textures=5`. Change `star_motion_stability.py` to capture `layered`, disable `profile["layeredSky"]["galaxy"]["enabled"]`, set `profile["layeredSky"]["layers"]` to four disabled entries while retaining the required texture loads, and leave old procedural `starLayers` untouched to prove the new path is under test.

- [ ] **Step 2: Build and confirm RED**

Run: `powershell -NoProfile -ExecutionPolicy Bypass -File render-dx12/build.ps1`
Run: `python render-dx12/tests/render_smoke.py`
Expected: smoke FAIL with old `textures=2` and old RGB+depth appearance.

- [ ] **Step 3: Implement five uploads and 896-byte constants**

Add `GpuTexture nebula2` and `galaxyTexture` to `Impl` (the existing background/nebula0/nebula1 become slots 0/1/2 and new nebula2/galaxy become 3/4). In layered mode load the five exact files through `loadImage`; in texture mode upload transparent fallback images for slots 3/4 without incrementing `textureCount`. Reset both upload buffers after the fence. Create five SRVs with `heap.NumDescriptors=5` and `range.NumDescriptors=5`.

Readiness requires background/nebula0/nebula1/nebula2 loaded and galaxy loaded only if enabled. Append constants in the declared order and pack exactly the same values as Task 3:

```cpp
XMFLOAT4 layeredA[4] = {};
XMFLOAT4 layeredB[4] = {};
DirectX::XMINT4 layeredOrder[2] = {};
static_assert(sizeof(SkyConstants) == 896, "Sky constant buffer must match HLSL packing");
```

Flatten the eight order IDs as `layeredOrder[0].x…w`, `layeredOrder[1].x…w`. Existing procedural star/galaxy packing and 1024-byte upload allocation remain valid.

- [ ] **Step 4: Port GLSL formulas exactly and build**

Port `spatialDirection`, wrapped `SampleGrad`, premultiplied alpha/additive composition, galaxy sprite projection and nebula-gated `spatialStarLayer` from Task 3. HLSL matrix/vector conventions remain as in existing `viewDirection`; do not copy GLSL matrix constructors literally. Remove both old layered calls to `spiralGalaxy` and `starLayer`. `PSProcedural` and textured `mode==0` remain unchanged.

Run: `powershell -NoProfile -ExecutionPolicy Bypass -File render-dx12/build.ps1`
Run: `ctest --test-dir render-dx12/build -C Debug --output-on-failure`
Run: `python render-dx12/tests/render_smoke.py`
Expected: build, six CTest tests and smoke PASS, including `textures=5`.

- [ ] **Step 5: Commit**

```bash
git add render-dx12/src/dx/SkyRenderer.cpp render-dx12/shaders/sky.hlsl render-dx12/tests/render_smoke.py render-dx12/tests/star_motion_stability.py
git commit -m "feat(render-dx12): compose spatial layered sky"
```

### Task 5: Motion, visual parity, documentation and release gate

**Files:**
- Modify: `docs/render-layered-sky.md`
- Modify only demonstrated defects in generator/render files
- Reports: `render-dx12/build/layered-spatial-{opengl,dx12,comparison}.png`, `layered-spatial-metrics.json`, `star-motion-{sheet,metrics}` and frozen/parallax capture reports

**Interfaces:**
- User receives a real comparison, a large galaxy view, exact RGB difference and explicit list of verified/unverified behavior.
- No publication until visual inspection and all checks pass.

- [ ] **Step 1: Verify motion and depth behavior**

Run `python render-dx12/tests/star_motion_stability.py`; expected nine layered frames, relative bright-pixel range `<= 0.06`.

Using temporary JSON profiles based on the default, capture tick `30` and `3600` with `animationSpeed=0`; compare bytes. Capture the same orientation at two camera positions with `parallaxStrength=0`; compare bytes. Capture default strength and confirm near filaments shift more than far haze. Do not use the owner's running game for these captures.

- [ ] **Step 2: Capture and inspect matching frames**

Run: `python render-dx12/tests/sky_visual_compare.py --mode layered --label layered-spatial`
Expected: mean absolute RGB difference per channel `<= 0.25`, non-flat frames and files at 1280 × 720.

Inspect the comparison and a large galaxy crop. Reject central funnels, hard panorama seams, uniform old-style stars, flicker, disappearing dust or a materially different approved nebula palette. Fix demonstrated defects with narrow tests where practical and rerun affected checks.

- [ ] **Step 3: Update documentation**

Replace the first-prototype description in `docs/render-layered-sky.md` with the five resources, exact generation command, independent `layeredSky` section, object IDs/order, blend semantics, star replacement and verification commands. Keep legacy images documented as comparison-only artifacts.

- [ ] **Step 4: Run full verification**

```bash
python -m unittest tools.test_skyforge -v
./gradlew.bat check --console=plain
ctest --test-dir render-dx12/build -C Debug --output-on-failure
python render-dx12/tests/render_smoke.py
python render-dx12/tests/star_motion_stability.py
git diff --check
git status --short --branch
```

Expected: all PASS; no unrelated UI/protocol changes; only intended workspace processes remain.

- [ ] **Step 5: Commit, show and publish**

```bash
git add docs tools render-lwjgl render-dx12
git commit -m "test(render): verify spatial layered sky"
git push origin dx12-render-client
```

Show the comparison and galaxy preview. State actual metrics and that old layered stars were removed. Do not call the visual result accepted until the owner reviews it.
