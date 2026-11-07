# Native GLB Earth Import Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Import static GLB models through a repeatable offline command and render the habitable planet as textured Earth with native volumetric clouds and warm night lights.

**Architecture:** A standard-library Python converter writes a deterministic model package. Pure Kotlin parses the package, while small GL-owned classes upload models, bake cloud resources, raymarch into a low-resolution FBO and composite over the existing scene. `RenderBody.modelId` selects the model without changing the network contract.

**Tech Stack:** Python 3 standard library, Kotlin 2.1.20, JUnit 5, LWJGL 3.3.6, OpenGL 3.3, JOML, STB, existing Gradle wrapper.

## Global Constraints

- Follow `AGENTS.md`; GL calls occur only on the GLFW thread.
- No Three.js, WebView, Assimp, Draco, Meshopt or KTX2 dependency.
- Do not modify `earth-cloud-lab`, `C:\Users\User\IdeaProjects\oncraft`, `:render-bridge`, or `RenderTcpServer.kt`.
- Preserve existing uncommitted files; only add the explicitly listed files and make targeted edits.
- Keep `:render-lwjgl` non-GL coverage at LINE ≥ 80 % and BRANCH ≥ 75 %.
- No artificial FPS cap; VSync remains controlled by `oncraft.render.vsync`.
- No git commits or push without a separate user request.
- Specification: `docs/superpowers/specs/2026-11-06-glb-earth-import-design.md`.

---

### Task 1: Deterministic GLB converter

**Files:**
- Create: `tools/import_glb.py`
- Test: `tools/test_import_glb.py`

**Interfaces:**
- Produces: `convert_glb(source: Path, destination: Path, model_id: str) -> dict`.
- Binary layout: ASCII `OCM1`, little-endian `uint32 primitiveCount`; per primitive `uint32 vertexCount`, `uint32 indexCount`, then `vertexCount` records of 8 float32 values (`px py pz nx ny nz u v`), then `indexCount` uint32 values.
- Manifest: `formatVersion=1`, `modelId`, `sourceSha256`, `geometry`, `bounds`, `primitives[].material.baseColorFactor`, optional `baseColorTexture`, `alphaMode`, `alphaCutoff`.

- [ ] **Step 1: Write failing converter tests**

Create unittest fixtures in memory with a valid GLB containing one interleaved triangle, a PNG base-color image and a second primitive. Include exact assertions:

```python
result = convert_glb(source, output, "habitable")
self.assertEqual(result["formatVersion"], 1)
self.assertEqual(result["modelId"], "habitable")
self.assertEqual(len(result["primitives"]), 2)
self.assertEqual(source.read_bytes(), original_bytes)
self.assertEqual(output.joinpath("geometry.bin").read_bytes()[:4], b"OCM1")
```

Add cases that require `ValueError` for a short BIN chunk, an out-of-range accessor, a primitive mode other than 4, absent `NORMAL`/`TEXCOORD_0`, external URI images and animated/skinned models. Run identical conversion twice and compare every output file by SHA-256.

- [ ] **Step 2: Run the tests and verify RED**

Run: `python -m unittest discover -s tools -p test_import_glb.py -v`
Expected: FAIL because `import_glb` does not exist.

- [ ] **Step 3: Implement bounded GLB reading and conversion**

Implement `read_glb`, `read_accessor`, `flatten_node_transforms`, `convert_glb` and CLI `main`. Use `struct.unpack_from`, explicit little-endian formats and checked ranges. Support component types 5120–5126 for accessor reads; reject normalized integer vertex attributes rather than silently changing their values. Apply default-scene node matrices with a small 4×4 matrix helper, transform positions by the matrix and normals by its inverse transpose. Normalize the combined result to radius 1 around the combined bounds centre. Copy embedded PNG/JPEG base-color images with deterministic names.

CLI contract:

```powershell
python tools/import_glb.py path/to/model.glb --model-id habitable --output render-lwjgl/src/main/resources/models/habitable
```

The `--output` default is `render-lwjgl/src/main/resources/models/<modelId>`. Reject a model ID unless it matches `[a-z0-9][a-z0-9_-]*`.

- [ ] **Step 4: Run converter tests and verify GREEN**

Run: `python -m unittest discover -s tools -p test_import_glb.py -v`
Expected: all tests PASS with no traceback.

---

### Task 2: Import Earth and preserve provenance

**Files:**
- Create: `render-lwjgl/src/main/resources/models/habitable/manifest.json`
- Create: `render-lwjgl/src/main/resources/models/habitable/geometry.bin`
- Create: `render-lwjgl/src/main/resources/models/habitable/basecolor-0.png`
- Create: `render-lwjgl/src/main/resources/models/habitable/night.png`
- Create: `render-lwjgl/src/main/resources/models/habitable/SOURCE.md`
- Create: `render-lwjgl/src/main/resources/models/habitable/LICENSE-generated-MIT.txt`
- Create: `render-lwjgl/src/main/resources/models/habitable/LICENSE-terrains-MIT.txt`

**Interfaces:**
- Consumes: Task 1 `convert_glb`.
- Produces: resource root `models/habitable` used by `ModelAssetLoader.load("habitable")`.

- [ ] **Step 1: Record the source hash and run the converter**

Run:

```powershell
python tools/import_glb.py ../earth-cloud-lab/public/models/earth.glb --model-id habitable
python -c "from pathlib import Path; import hashlib; p=Path('../earth-cloud-lab/public/models/earth.glb'); print(hashlib.sha256(p.read_bytes()).hexdigest())"
```

Expected: manifest source hash equals the printed source hash; the source file remains byte-identical.

- [ ] **Step 2: Copy independent night data and licenses**

Copy `../earth-cloud-lab/public/textures/night/cities-1024.png` to `night.png`. Copy the generated-MIT and terrains-MIT texts. `SOURCE.md` must identify the relative source paths, conversion command, SHA-256 and the fact that metallic-roughness is intentionally not uploaded in this version.

- [ ] **Step 3: Validate generated resources**

Run: `python -m unittest discover -s tools -p test_import_glb.py -v`
Expected: PASS; `manifest.json` names `geometry.bin`, `basecolor-0.png` and the Earth bounds have radius 1 after normalization.

---

### Task 3: Pure Kotlin model package loader

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/ModelAssetLoader.kt`
- Test: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/ModelAssetLoaderTest.kt`
- Modify: `render-lwjgl/build.gradle.kts` only if Jackson is not already visible transitively; prefer explicit `implementation(libs.jackson.databind)` and `implementation(libs.jackson.module.kotlin)`.

**Interfaces:**
- Produces:

```kotlin
data class ModelData(val modelId: String, val bounds: ModelBounds, val primitives: List<PrimitiveData>)
data class ModelBounds(val center: List<Float>, val radius: Float)
data class PrimitiveData(
    val vertices: FloatArray,
    val indices: IntArray,
    val material: MaterialData,
)
data class MaterialData(
    val baseColorFactor: List<Float> = listOf(1f, 1f, 1f, 1f),
    val baseColorTexture: String? = null,
    val alphaMode: String = "OPAQUE",
    val alphaCutoff: Float = 0.5f,
)
object ModelAssetLoader {
    fun load(modelId: String, resourceRoot: String = "models"): ModelData
}
```

- [ ] **Step 1: Write failing loader tests**

Use a temporary binary with the Task 1 layout and a temporary manifest. Test exact vertex/index values, two primitives, missing `OCM1`, unsupported version, truncated vertex data and an index equal to `vertexCount`. Add a resource test that loads `models/habitable/manifest.json` and asserts non-empty geometry and finite bounds.

- [ ] **Step 2: Run loader tests and verify RED**

Run: `./gradlew :render-lwjgl:test --tests org.oncraft.render.lwjgl.ModelAssetLoaderTest`
Expected: compilation FAIL because `ModelAssetLoader` does not exist.

- [ ] **Step 3: Implement strict loading**

Read JSON through Jackson with unknown properties ignored. Read binary through `ByteBuffer.order(LITTLE_ENDIAN)`. Validate counts before allocation, cap counts by remaining byte length, require the file to end exactly after all primitives, and reject NaN/infinite bounds. Return immutable containers; arrays remain primitive geometry buffers and are not mutated by the loader.

- [ ] **Step 4: Run loader tests and verify GREEN**

Run: `./gradlew :render-lwjgl:test --tests org.oncraft.render.lwjgl.ModelAssetLoaderTest`
Expected: PASS.

---

### Task 4: Textured Earth and independent night lights

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GlShaderProgram.kt`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/StbTexture.kt`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/TexturedModelRenderer.kt`
- Create: `render-lwjgl/src/main/resources/render/model.vert`
- Create: `render-lwjgl/src/main/resources/render/model.frag`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GlRenderer.kt`
- Test: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/EarthLightingTest.kt`

**Interfaces:**
- Consumes: Task 3 `ModelData` and `PrimitiveData`.
- Produces: `TexturedModelRenderer.draw(modelId, transform, viewProjection, lightDirection)` and `close()`.
- Produces pure function `nightAmount(dotNormalSun: Float): Float = smoothstep(-0.12f, 0.18f, -dotNormalSun)`.

- [ ] **Step 1: Write failing lighting tests**

Assert `nightAmount(1f) == 0f`, `nightAmount(-1f) == 1f`, monotonic terminator values, and that model fragment source reads the night texture `.r` and multiplies it by warm RGB rather than using it as RGB.

- [ ] **Step 2: Run lighting tests and verify RED**

Run: `./gradlew :render-lwjgl:test --tests org.oncraft.render.lwjgl.EarthLightingTest`
Expected: FAIL because `EarthLighting` and model shader resources are absent.

- [ ] **Step 3: Implement reusable GL wrappers and model rendering**

`GlShaderProgram` compiles vertex/fragment paths, exposes uniform lookup and deletes shaders after linking. `StbTexture` loads classpath bytes through STB, flips vertically once for glTF UV, sets linear filtering and repeat wrap, and owns `glDeleteTextures`.

`TexturedModelRenderer` lazily caches one model by `modelId`. Each primitive owns VAO/VBO/EBO with stride 32 bytes: location 0 position, 1 normal, 2 UV. The fragment shader samples base color at unit 0 and optional night at unit 1, applies diffuse lighting, discards alpha below the manifest cutoff and adds `warm * night.r * nightAmount`. Missing model or texture logs one concise error and returns no draw, allowing `GlRenderer` to draw the old sphere.

- [ ] **Step 4: Integrate only habitable bodies**

In `GlRenderer`, replace the habitable body draw with `TexturedModelRenderer.draw`; retain the existing sphere for all other IDs and as fallback. Pass the same transform and light direction. Close model resources before GLFW termination. Do not change ship rendering or network DTOs.

- [ ] **Step 5: Run focused and existing tests**

Run: `./gradlew :render-lwjgl:test`
Expected: PASS, including coverage verification.

---

### Task 5: Deterministic cloud clock and quality settings

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/CloudSettings.kt`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/WeatherKeyframes.kt`
- Test: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/WeatherKeyframesTest.kt`

**Interfaces:**

```kotlin
enum class CloudQuality(val steps: Int, val framebufferScale: Float) {
    LIGHT(24, 0.45f), BALANCED(48, 0.60f), DETAIL(72, 0.80f)
}
class WeatherKeyframes {
    val blend: Float
    val currentIndex: Int
    val nextIndex: Int
    val bakeIndex: Int
    fun reset(time: Float)
    fun nextFace(time: Float, faceCount: Int = 6): Int?
    fun advance(time: Float)
}
```

- [ ] **Step 1: Write failing clock tests**

Use the source `WEATHER_STEP=0.004f`. Assert reset selects A=0/B=0/C=1, six `nextFace` calls finish one pending bake, blend stays within 0..1, advancing without elapsed time is stable, and seeking backwards resets rather than producing a negative blend. Test all three quality values exactly.

- [ ] **Step 2: Run clock tests and verify RED**

Run: `./gradlew :render-lwjgl:test --tests org.oncraft.render.lwjgl.WeatherKeyframesTest`
Expected: compilation FAIL because clock classes do not exist.

- [ ] **Step 3: Implement the source keyframe algorithm**

Port the three-target logic from `RealisticCloudResources.js`: pending C is baked one face at a time; shown time waits at B until pending completes; catch-up is capped at 1.5× elapsed delta. No wall clock or random state.

- [ ] **Step 4: Run clock tests and verify GREEN**

Run: `./gradlew :render-lwjgl:test --tests org.oncraft.render.lwjgl.WeatherKeyframesTest`
Expected: PASS.

---

### Task 6: Native volumetric cloud resources and raymarch

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/CloudNoiseVolumes.kt`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/CubeWeatherField.kt`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/VolumetricCloudRenderer.kt`
- Create: `render-lwjgl/src/main/resources/render/fullscreen.vert`
- Create: `render-lwjgl/src/main/resources/render/cloud-noise.frag`
- Create: `render-lwjgl/src/main/resources/render/cloud-weather.frag`
- Create: `render-lwjgl/src/main/resources/render/cloud.vert`
- Create: `render-lwjgl/src/main/resources/render/cloud.frag`
- Create: `render-lwjgl/src/main/resources/render/cloud-composite.frag`
- Create: `render-lwjgl/src/main/resources/models/habitable/LICENSE-terrains-MIT.txt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GlRenderer.kt`

**Interfaces:**
- Consumes: Task 4 shader helper and Task 5 clock.
- Produces:

```kotlin
class VolumetricCloudRenderer : Closeable {
    fun resize(width: Int, height: Int)
    fun draw(
        cameraPosition: Vector3f,
        view: Matrix4f,
        projection: Matrix4f,
        planetTransform: MeshTransform,
        lightDirection: Vector3f,
        tick: Long,
        quality: CloudQuality = CloudQuality.BALANCED,
    )
    override fun close()
}
```

- [ ] **Step 1: Add failing source-equivalence tests**

Create `CloudShaderSourceTest.kt`. Read resources as text and assert `#version 330 core`, sampler3D declarations, `textureLod` inside noise/raymarch code, maximum 128 steps, cloud bottom `1.008`, cloud top `1.033`, and quality values from Task 5. Assert the shader has no `sampler2D` weather declaration and no WebM/video dependency.

- [ ] **Step 2: Run shader tests and verify RED**

Run: `./gradlew :render-lwjgl:test --tests org.oncraft.render.lwjgl.CloudShaderSourceTest`
Expected: FAIL because cloud resources do not exist.

- [ ] **Step 3: Port noise and weather bakes**

Translate `NOISE_VOLUME_FRAGMENT` and `WEATHER_CUBE_FRAGMENT` from `earth-cloud-lab/src/vendor/terrains/realisticCloudGLSL.js` to GLSL 330. Bake 64 layers into RG8 and R8 3D textures using layer FBO attachment. Allocate three 256×256 RG8 cubemaps and update one face per frame through Task 5. Restore prior FBO, viewport and draw state with `try/finally`.

- [ ] **Step 4: Port spherical raymarch and low-resolution composite**

Translate only `CLOUD_PLANET` branches of `REALISTIC_CLOUD_FIELD_GLSL` and `REALISTIC_CLOUD_FRAGMENT`. Keep the original density, scattering, powder, silver lining, wind and rotation formulas. Draw the back side of a 1.033-radius shell to an FBO scaled by `CloudQuality`. Composite premultiplied clouds with `glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA)` and the source tent filter. No depth-aware path is enabled in the source configuration; opaque scene depth testing remains unchanged.

- [ ] **Step 5: Integrate after opaque Earth and before overlays**

For a successfully loaded habitable model, call cloud draw after the textured body and before location/interaction overlays. Use tick-derived seconds, existing camera matrices and the same light vector. A cloud initialization failure disables clouds once and leaves Earth/night rendering active. Close 3D textures, cubemaps, FBOs, VAOs and programs exactly once.

- [ ] **Step 6: Run all JVM tests**

Run: `./gradlew :render-lwjgl:test`
Expected: PASS including coverage verification.

---

### Task 7: Native RX 9070 XT acceptance and usage documentation

**Files:**
- Create: `tools/verify_earth_import.py`
- Create: `docs/render-earth-import.md`
- Create: `render-lwjgl/build/reports/earth-import/verification.json`
- Create: `render-lwjgl/build/reports/earth-import/day.png`
- Create: `render-lwjgl/build/reports/earth-import/terminator.png`
- Create: `render-lwjgl/build/reports/earth-import/night.png`
- Modify: `README.md` with a short link to `docs/render-earth-import.md`.

**Interfaces:**
- Produces a repeatable local verification command and actual benchmark report; no claim without observed output.

- [ ] **Step 1: Add opt-in capture and benchmark properties**

Support `oncraft.render.earthSun=day|terminator|night`, `oncraft.render.earthCapture=<absolute-png-path>`, and `oncraft.render.cloudQuality=light|balanced|detail`. Defaults preserve the current scene. Capture occurs after a real rendered frame through `glReadPixels`, with rows flipped for PNG. Add these property names to the Gradle `run` forwarding list.

- [ ] **Step 2: Build and run focused tests**

Run:

```powershell
python -m unittest discover -s tools -p test_import_glb.py -v
./gradlew :render-lwjgl:test
```

Expected: all PASS.

- [ ] **Step 3: Launch bridge and capture three real frames**

Run bridge and LWJGL as managed child processes of `tools/verify_earth_import.py`; always terminate them in `finally`. Use `-Doncraft.render.vsync=false`, 1920×1080, balanced and the existing benchmark facility. Capture day, terminator and night after cloud resources settle. Record GPU renderer string, frame statistics, GL errors and process exit codes in `verification.json`.

- [ ] **Step 4: Inspect images and resource behavior**

Open all three PNG files and verify orientation, continents, cloud density, warm night lights and dark night clouds. Repeat model entry/close cycles and confirm stable resource counters. If a visual or driver failure occurs, write a failing regression test before the fix and rerun the complete acceptance.

- [ ] **Step 5: Document reuse and actual results**

`docs/render-earth-import.md` contains the exact import command, supported GLB subset, fallback behavior, quality properties, licenses and the measured RX 9070 XT results. Include the source-preservation statement and explicitly distinguish native rendering from the retired video workflow.
