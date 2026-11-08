# Procedural Sky Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make a configurable procedural sky with layered nebulae, stars and a spiral galaxy the default in OpenGL and DX12 while retaining the existing textured sky as minimum graphics.

**Architecture:** Both clients read the same versioned JSON schema into fixed-size, GPU-ready settings. Direction-based GLSL/HLSL shaders provide a procedural path without textures; the current textured path remains intact. Optional file watching applies the last valid profile once per second.

**Tech Stack:** Kotlin, Jackson, LWJGL/OpenGL 3.3, C++17, nlohmann/json, DirectX 12/HLSL, JUnit 5, CTest, Python live capture and performance harnesses.

## Global Constraints

- Work only on `dx12-render-client`; do not modify parallel UI or the versioned game render contract.
- `PROCEDURAL` is the default; `TEXTURE` is minimum graphics and keeps the seam-safe `textureGrad`/`SampleGrad` path.
- Maximum four nebula layers and three star layers; no new dependencies, raymarching, temporal accumulation or render targets.
- All animation is deterministic from game tick. `animationSpeed=0` stops global and per-layer animation.
- Missing PNG/JSON never prevents procedural rendering. Invalid watched JSON preserves the last valid profile.
- Profile version is exactly `1`; ranges and defaults follow `docs/superpowers/specs/2026-11-08-procedural-sky-design.md`.
- Every visual claim requires a live capture. Performance is measured at 1920×1080 on the RX 9070 XT.

---

### Task 1: Versioned Kotlin sky profile

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/SkyProfile.kt`
- Create: `render-lwjgl/src/main/resources/render/sky-profile.json`
- Test: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/SkyProfileTest.kt`

**Interfaces:**
- Produces: `SkyProfile`, `NebulaLayer`, `StarLayer`, `GalaxySettings`, `SkyPalette`, `SkyProfileLoader.load(bytes: ByteArray): SkyProfile`, `SkyProfileLoader.default(): SkyProfile`.
- Produces fixed limits `MAX_NEBULA_LAYERS=4` and `MAX_STAR_LAYERS=3` consumed by GL uniform packing.

- [ ] **Step 1: Write failing parser tests**

```kotlin
@Test
fun `default profile is complete and deterministic`() {
    val profile = SkyProfileLoader.default()
    assertEquals(1, profile.version)
    assertEquals(1337, profile.seed)
    assertEquals(3, profile.nebulaLayers.size)
    assertEquals(3, profile.starLayers.size)
    assertTrue(profile.galaxy.enabled)
}

@Test
fun `custom colors layer motion and ranges are applied`() {
    val profile = SkyProfileLoader.load("""{"version":1,"seed":9,"palette":{"colors":{"core":"#ff0080"}},"nebulaLayers":[{"depth":9,"parallax":8,"rotationDegreesPerSecond":2.5}]}""".encodeToByteArray())
    assertEquals(9, profile.seed)
    assertEquals(8f, profile.nebulaLayers[0].depth)
    assertEquals(4f, profile.nebulaLayers[0].parallax)
    assertEquals(2.5f, profile.nebulaLayers[0].rotationDegreesPerSecond)
    assertEquals(0xFF0080, profile.palette.core)
}

@Test
fun `unsupported version and malformed colors fail clearly`() {
    assertFailsWith<IllegalArgumentException> { SkyProfileLoader.load("""{"version":2}""".encodeToByteArray()) }
    assertFailsWith<IllegalArgumentException> { SkyProfileLoader.load("""{"version":1,"palette":{"colors":{"core":"red"}}}""".encodeToByteArray()) }
}
```

- [ ] **Step 2: Run tests and confirm RED**

Run: `./gradlew.bat :render-lwjgl:test --tests "org.oncraft.render.lwjgl.SkyProfileTest" --console=plain`
Expected: FAIL because `SkyProfileLoader` does not exist.

- [ ] **Step 3: Implement the typed defaults and parser**

```kotlin
data class NebulaLayer(
    val enabled: Boolean = true,
    val depth: Float = 1f,
    val parallax: Float = 1f,
    val scale: Float = 2f,
    val density: Float = 1f,
    val opacity: Float = 1f,
    val warp: Float = 0.6f,
    val detail: Int = 4,
    val rotationDegreesPerSecond: Float = 0f,
    val driftPerSecond: FloatArray = floatArrayOf(0f, 0f, 0f),
    val evolutionSpeed: Float = 0f,
    val colorWeights: FloatArray = floatArrayOf(1f, 1f, 1f),
)

object SkyProfileLoader {
    fun default(): SkyProfile = load(requireNotNull(SkyProfileLoader::class.java.getResourceAsStream("/render/sky-profile.json")).use { it.readBytes() })
    fun load(bytes: ByteArray): SkyProfile = parse(mapper.readTree(bytes))
}
```

Implement `parse` with `version=1`, explicit HEX `#RRGGBB`, defaults for omitted fields, clamped numeric ranges and at most four/three layers. Default JSON contains three layers in order: distant haze, main dust clouds, near filaments; three star classes; enabled subtle galaxy; five built-in palettes are represented in Kotlin defaults with JSON color overrides.

- [ ] **Step 4: Run tests and confirm GREEN**

Run: `./gradlew.bat :render-lwjgl:test --tests "org.oncraft.render.lwjgl.SkyProfileTest" --console=plain`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/SkyProfile.kt render-lwjgl/src/main/resources/render/sky-profile.json render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/SkyProfileTest.kt
git commit -m "feat(render-lwjgl): add versioned procedural sky profile"
```

### Task 2: Matching C++ profile and watcher

**Files:**
- Create: `render-dx12/src/sky/SkyProfile.h`
- Create: `render-dx12/src/sky/SkyProfile.cpp`
- Create: `render-dx12/src/sky/SkyProfileStore.cpp`
- Create: `render-dx12/assets/render/sky-profile.json`
- Modify: `render-dx12/CMakeLists.txt`
- Test: `render-dx12/tests/sky_profile_tests.cpp`

**Interfaces:**
- Produces C++ equivalents of Task 1 and `parseSkyProfile(std::string_view): SkyProfile`, `loadDefaultSkyProfile(path): SkyProfile`.
- Produces `SkyProfileStore::current(): const SkyProfile&`, which checks an optional watched path at most once per second and preserves `lastValid_` on errors.

- [ ] **Step 1: Write failing C++ tests**

```cpp
const auto parsed = parseSkyProfile(R"({"version":1,"seed":9,"nebulaLayers":[{"depth":9,"parallax":8,"rotationDegreesPerSecond":2.5}]})");
expect(parsed.seed == 9, "seed");
expect(parsed.nebulaLayers[0].depth == 8.0f, "depth clamp");
expect(parsed.nebulaLayers[0].parallax == 4.0f, "parallax clamp");
expect(parsed.nebulaLayers[0].rotationDegreesPerSecond == 2.5f, "rotation");
expectThrows([] { parseSkyProfile(R"({"version":2})"); }, "version");
```

Add a temporary-file watcher test: valid initial JSON → invalid rewrite → same `lastValid_` → valid rewrite with new seed → new profile after the injected clock advances at least one second.

- [ ] **Step 2: Build and confirm RED**

Run: `powershell -NoProfile -ExecutionPolicy Bypass -File render-dx12/build.ps1`
Expected: FAIL because sky profile sources/tests are absent.

- [ ] **Step 3: Implement parser and last-known-good store**

```cpp
struct SkyProfileStore {
    SkyProfile lastValid_;
    std::filesystem::path watchedPath_;
    std::filesystem::file_time_type lastWrite_{};
    std::chrono::steady_clock::time_point lastCheck_{};
    const SkyProfile& current();
};
```

Use nlohmann/json, explicit version validation, identical defaults/ranges and no filesystem access in `current()` until one second has elapsed. Log parse/read failures through the existing renderer warning stream without throwing away `lastValid_`.

- [ ] **Step 4: Run native tests and confirm GREEN**

Run: `ctest --test-dir render-dx12/build -C Debug --output-on-failure`
Expected: all tests, including `oncraft-dx12-sky-profile-tests`, PASS.

- [ ] **Step 5: Commit**

```bash
git add render-dx12/src/sky render-dx12/assets/render/sky-profile.json render-dx12/tests/sky_profile_tests.cpp render-dx12/CMakeLists.txt
git commit -m "feat(render-dx12): add procedural sky profile store"
```

### Task 3: Procedural OpenGL sky and controls

**Files:**
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/RenderOptions.kt`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/SkyProfileStore.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/SkyDomeRenderer.kt`
- Modify: `render-lwjgl/src/main/resources/render/sky.frag`
- Modify: `render-lwjgl/build.gradle.kts`
- Test: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/RenderOptionsTest.kt`
- Test: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/SkyDomeRendererTest.kt`

**Interfaces:**
- `SkyOptions` adds `mode`, `quality`, `profilePath`, `watchProfile` while retaining old defaults for enabled/brightness/saturation except mode becomes procedural.
- `SkyDomeRenderer.draw` packs the current profile into fixed arrays; no texture is required for procedural draw.

- [ ] **Step 1: Add failing option and procedural GL tests**

```kotlin
@Test
fun `procedural sky works without textures and follows tick`() = withGl {
    SkyDomeRenderer.forTesting(null).use { sky ->
        val projection = Matrix4f().perspective(1.0472f, 1f, 0.1f, 2_000f)
        sky.draw(Matrix4f(), projection, SkyOptions(), tick = 0)
        val initial = readPixels()
        assertTrue(initial.any { it.toInt() != 0 })
        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
        sky.draw(Matrix4f(), projection, SkyOptions(), tick = 3600)
        assertFalse(initial.contentEquals(readPixels()))
        assertEquals(GL_NO_ERROR, glGetError())
    }
}

@Test
fun `zero animation speed freezes every procedural layer`() = withGl {
    val frozen = SkyProfileLoader.default().copy(animationSpeed = 0f)
    SkyDomeRenderer.forTesting(null, profile = frozen).use { sky ->
        sky.draw(Matrix4f(), Matrix4f(), SkyOptions(), tick = 0)
        val initial = readPixels()
        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
        sky.draw(Matrix4f(), Matrix4f(), SkyOptions(), tick = 3600)
        assertContentEquals(initial, readPixels())
    }
}
```

- [ ] **Step 2: Run tests and confirm RED**

Run: `./gradlew.bat :render-lwjgl:test --tests "org.oncraft.render.lwjgl.SkyDomeRendererTest" --tests "org.oncraft.render.lwjgl.RenderOptionsTest" --console=plain`
Expected: FAIL because procedural mode and animation controls are absent.

- [ ] **Step 3: Implement the procedural shader core**

```glsl
vec3 layerPoint(vec3 direction, NebulaLayer layer, float time) {
    float depthScale = 1.0 / max(layer.depth, 0.25);
    vec3 drift = layer.drift * time;
    float angle = radians(layer.rotationSpeed) * time;
    return rotateY(direction * layer.scale * depthScale + drift, angle);
}

float nebulaDensity(vec3 point, float warpAmount, float evolution, int octaves) {
    vec3 warp = vec3(fbm(point + 11.7, 3), fbm(point + 37.1, 3), fbm(point + 71.3, 3));
    return fbm(point + (warp - 0.5) * warpAmount + vec3(evolution), octaves);
}
```

Implement the same fixed hash/noise/fbm in GLSL, up to four composited nebula layers, three anti-aliased spatial-hash star layers and a tilted spiral galaxy with core, arms and dust. Use profile uniforms for every designed control, palette colors, quality caps and global speed. Keep the existing textured branch and seam fix unchanged.

- [ ] **Step 4: Run tests and confirm GREEN**

Run: `./gradlew.bat :render-lwjgl:test --tests "org.oncraft.render.lwjgl.SkyDomeRendererTest" --tests "org.oncraft.render.lwjgl.RenderOptionsTest" --console=plain`
Expected: PASS, nonzero procedural image and GL_NO_ERROR.

- [ ] **Step 5: Commit**

```bash
git add render-lwjgl
git commit -m "feat(render-lwjgl): render configurable procedural sky"
```

### Task 4: Matching DX12 renderer

**Files:**
- Modify: `render-dx12/src/dx/SkyRenderer.h`
- Modify: `render-dx12/src/dx/SkyRenderer.cpp`
- Modify: `render-dx12/shaders/sky.hlsl`
- Modify: `render-dx12/src/main.cpp`
- Modify: `render-dx12/src/dx/Renderer.cpp`

**Interfaces:**
- Consumes Task 2 `SkyProfileStore` and Task 3 identical profile semantics.
- Adds `--sky-mode procedural|texture`, `--sky-quality high|lite`, `--sky-profile <path>`, `--sky-watch`.

- [ ] **Step 1: Preserve a failing procedural smoke expectation**

Add a smoke assertion that default startup reports `BACKGROUND OK mode=PROCEDURAL textures=0` and that `--sky-mode texture` reports `BACKGROUND OK mode=TEXTURE textures=3`.

- [ ] **Step 2: Build and confirm RED**

Run: `python render-dx12/tests/render_smoke.py`
Expected: FAIL because default mode/texture count still uses the textured renderer.

- [ ] **Step 3: Implement HLSL and fixed constant packing**

```hlsl
float3 layerPoint(float3 direction, float depth, float scale, float3 drift, float rotationSpeed, float time) {
    float depthScale = 1.0 / max(depth, 0.25);
    float angle = radians(rotationSpeed) * time;
    return rotateY(direction * scale * depthScale + drift * time, angle);
}
```

Port the exact Task 3 hash/noise/fbm, layer composition, stars and galaxy. Use fixed arrays of four nebula and three star layers, explicit 16-byte alignment, quality caps and palette constants. Procedural pipeline creation/draw must not depend on `backgroundLoaded` or texture descriptors.

- [ ] **Step 4: Build and run native/smoke tests**

Run: `powershell -NoProfile -ExecutionPolicy Bypass -File render-dx12/build.ps1 && ctest --test-dir render-dx12/build -C Debug --output-on-failure && python render-dx12/tests/render_smoke.py`
Expected: build succeeds, all CTest PASS, `RENDER OK` and both background mode assertions PASS.

- [ ] **Step 5: Commit**

```bash
git add render-dx12
git commit -m "feat(render-dx12): render configurable procedural sky"
```

### Task 5: Live visual tuning and documentation

**Files:**
- Create: `docs/render-procedural-sky.md`
- Create: `render-dx12/assets/render/sky-profile.example.json`
- Modify: `render-lwjgl/src/main/resources/render/sky-profile.json`
- Modify: `render-dx12/assets/render/sky-profile.json`
- Test: `render-dx12/tests/sky_visual_compare.py`

**Interfaces:**
- Captures identical camera/tick/profile in both clients and writes side-by-side PNG plus numeric image metrics.
- Documents every profile field, quality behavior, command-line examples and safe ranges.

- [ ] **Step 1: Capture the first live prototype**

Run both clients at 1280×720 with the same tick and default profile. Save `render-dx12/build/procedural-first-opengl.png` and `procedural-first-dx12.png`.

Expected: nonempty procedural frames; inspect actual images rather than accepting shader compilation as visual success.

- [ ] **Step 2: Tune against references and repeat capture**

Adjust default JSON only: large dark voids, bright thin ridges, distant haze, near filaments, sparse bright stars and a subtle tilted galaxy. Do not copy reference pixels. Verify at least `DEEP` and `EMBER`, `HIGH` and `LITE`, texture minimum, poles and the former panorama seam angle.

- [ ] **Step 3: Add profile example and exact tuning instructions**

```json
{
  "version": 1,
  "seed": 1337,
  "animationSpeed": 1.0,
  "parallaxStrength": 1.0,
  "palette": { "name": "DEEP", "colors": { "core": "#7EF2E0" } },
  "nebulaLayers": [
    { "enabled": true, "depth": 4.0, "parallax": 0.35, "scale": 1.2, "rotationDegreesPerSecond": 0.002, "driftPerSecond": [0.001, 0.0, 0.0], "evolutionSpeed": 0.003 }
  ]
}
```

Document that omitted fields use the built-in defaults and show watch commands for both clients.

- [ ] **Step 4: Verify watched edits and independent motion**

Change one layer depth, palette core and drift speed while both clients run. Confirm application within one polling interval, invalid JSON preserving the previous image, and a final valid edit appearing. Capture two ticks proving different layer motion and `animationSpeed=0` freezing the result.

- [ ] **Step 5: Commit**

```bash
git add docs/render-procedural-sky.md render-dx12/assets/render/sky-profile.example.json render-dx12/tests/sky_visual_compare.py render-dx12/assets/render/sky-profile.json render-lwjgl/src/main/resources/render/sky-profile.json
git commit -m "feat(render): tune and document procedural sky profiles"
```

### Task 6: Full verification, performance and publication

**Files:**
- Modify only files with demonstrated defects from verification.
- Reports: `render-dx12/build/procedural-comparison.png`, `render-dx12/build/performance-opengl.txt`, `render-dx12/build/performance-dx12.json`.

- [ ] **Step 1: Run all project checks**

Run: `./gradlew.bat check --console=plain`
Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 2: Run native and integration checks**

Run: `ctest --test-dir render-dx12/build -C Debug --output-on-failure`, `python render-dx12/tests/render_smoke.py`, `python render-dx12/tests/visual_compare.py`, `python render-dx12/tests/sky_visual_compare.py`.
Expected: all PASS; inspect final comparison image.

- [ ] **Step 3: Measure and optimize**

Run: `python render-dx12/tests/performance_compare.py`
Expected target: procedural sky GPU cost ≤2 ms HIGH and ≤0.75 ms LITE at 1920×1080. If higher, reduce octaves/star-cell work one variable at a time and repeat live visual plus performance checks.

- [ ] **Step 4: Inspect final diff and environment**

Run: `git diff --check`, `git status --short --branch`, confirm no temporary diagnostics and no remaining Java/Gradle/bridge/DX12 processes or ports 4764/4765.

- [ ] **Step 5: Commit verified fixes and publish only this branch**

```bash
git add render-lwjgl render-dx12 docs/render-procedural-sky.md
git commit -m "perf(render): optimize procedural sky"
git push origin dx12-render-client
```

If no optimization is needed, publish the preceding verified commits with `git push origin dx12-render-client`. Report exact commits, live visual result, full checks and measured FPS/GPU timings.
