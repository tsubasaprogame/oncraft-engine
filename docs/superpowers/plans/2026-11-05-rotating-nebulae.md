# Rotating Nebulae Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Remove the separately rendered catalog stars and add two deterministic, slowly rotating nebula layers plus a 40-minute whole-sky drift.

**Architecture:** Keep the existing fullscreen world-ray background at optical infinity. Extend `SkyDomeRenderer` and `sky.frag` with two transparent textures sampled in tangent space, then pass `RenderSnapshot.tick` from `GlRenderer`; no foreground geometry or camera translation is introduced.

**Tech Stack:** Kotlin, OpenGL 3.3 core through LWJGL, JOML, STB Image, JUnit 5, Java 17.

## Global Constraints

- Follow `docs/superpowers/specs/2026-11-05-rotating-nebulae-design.md`.
- Do not stop `org.oncraft.render.bridge.BridgeMainKt` or modify server simulation.
- GL calls remain on the render thread; Java 17 and OpenGL 3.3 core remain mandatory.
- Do not commit or push; preserve unrelated working-tree changes.
- Background time is `tick / 30f`; local periods are 720 and 1080 seconds in opposite directions, global period is 2400 seconds.

---

### Task 1: Deterministic animated sky shader

**Files:**
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/SkyDomeRenderer.kt`
- Modify: `render-lwjgl/src/main/resources/render/sky.frag`
- Test: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/SkyDomeRendererTest.kt`

**Interfaces:**
- Consumes: existing `StarfieldOptions`, JOML view/projection matrices and 2×2 RGBA test textures.
- Produces: `fun draw(view: Matrix4f, projection: Matrix4f, options: StarfieldOptions, tick: Long = 0L)` and `internal fun forTesting(pixels: ByteBuffer?, nebula0: ByteBuffer? = null, nebula1: ByteBuffer? = null): SkyDomeRenderer`.

- [ ] **Step 1: Add failing animation and resource tests**

Add a test that draws the same camera at tick `0`, reads the framebuffer, draws tick `3600`, asserts a changed image, then repeats tick `3600` and asserts byte equality. Pass different-colored 2×2 RGBA buffers as `nebula0` and `nebula1`. Extend the existing close assertions to `nebulaTexture0` and `nebulaTexture1`; keep the camera-translation comparison at one fixed tick.

```kotlin
sky.draw(Matrix4f(), projection, StarfieldOptions(), tick = 0L)
val initial = readPixels()
glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
sky.draw(Matrix4f(), projection, StarfieldOptions(), tick = 3600L)
val animated = readPixels()
assertFalse(initial.contentEquals(animated))
glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
sky.draw(Matrix4f(), projection, StarfieldOptions(), tick = 3600L)
assertContentEquals(animated, readPixels())
```

- [ ] **Step 2: Run the focused test and verify RED**

Run:

```bash
export JAVA_HOME='C:\Users\User\.jdks\ms-17.0.20.1'; export PATH="/c/Users/User/.jdks/ms-17.0.20.1/bin:$PATH"; ./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:test --tests org.oncraft.render.lwjgl.SkyDomeRendererTest --console=plain
```

Expected: compilation failure because the new `tick` argument and nebula test factory arguments do not exist yet.

- [ ] **Step 3: Extend renderer state and resource loading**

Add `nebulaTexture0`, `nebulaTexture1`, `timeLocation`, both sampler locations and both enabled locations. Upload non-null nebula buffers as RGBA8 with linear filtering and clamp-to-edge wrapping. Bind samplers `uNebula0 = 1` and `uNebula1 = 2`, set `uNebulaEnabled` from texture availability, and delete both textures exactly once in `close()`.

Change the draw signature and upload deterministic time:

```kotlin
fun draw(view: Matrix4f, projection: Matrix4f, options: StarfieldOptions, tick: Long = 0L) {
    if (closed || texture == 0 || !options.skyEnabled) return
    rotationView.set(view).setTranslation(0f, 0f, 0f)
    inverse.set(projection).mul(rotationView).invert()
    glUseProgram(program)
    glUniformMatrix4fv(inverseLocation, false, inverse.get(matrix.clear()))
    glUniform1f(timeLocation, tick / 30f)
    glUniform1f(brightnessLocation, options.brightness)
    glUniform1f(saturationLocation, options.saturation)
    glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, texture)
    glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, nebulaTexture0)
    glActiveTexture(GL_TEXTURE2); glBindTexture(GL_TEXTURE_2D, nebulaTexture1)
    glDisable(GL_DEPTH_TEST); glDepthMask(false)
    glBindVertexArray(vao); glDrawArrays(GL_TRIANGLES, 0, 3); glBindVertexArray(0)
    glDepthMask(true); glEnable(GL_DEPTH_TEST)
    glActiveTexture(GL_TEXTURE2); glBindTexture(GL_TEXTURE_2D, 0)
    glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, 0)
    glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, 0)
    glUseProgram(0)
}
```

Refactor resource decoding into a helper returning `(pixels, width, height)` and free every decoded STB buffer after all three textures have been uploaded. Load `/render/nebula-cyan.png` and `/render/nebula-violet.png`; log a missing optional layer and continue with the remaining layers.

- [ ] **Step 4: Implement global drift and local nebula rotation**

In `sky.frag`, add:

```glsl
uniform sampler2D uNebula0;
uniform sampler2D uNebula1;
uniform vec2 uNebulaEnabled;
uniform float uTimeSeconds;
const float TAU = 6.283185307179586;
```

Rotate the reconstructed world ray around Y by `-uTimeSeconds * TAU / 2400.0` before panorama sampling. For each nebula, project that drifted ray onto a fixed tangent basis, rotate the tangent coordinates by `uTimeSeconds * TAU / 720.0` and `-uTimeSeconds * TAU / 1080.0`, normalize by angular sizes `0.85` and `1.05`, sample only inside `[0,1]²`, and apply a radial edge fade. Composite with maximum opacities `0.22` and `0.18` without writing depth. Keep the existing brightness and saturation controls on the final RGB color.

- [ ] **Step 5: Run the focused test and verify GREEN**

Run the command from Step 2. Expected: all `SkyDomeRendererTest` tests pass, including translation invariance, deterministic animation, disabled/missing resources and exact cleanup.

### Task 2: Generate and integrate the two nebula layers

**Files:**
- Create: `render-lwjgl/src/main/resources/render/nebula-cyan.png`
- Create: `render-lwjgl/src/main/resources/render/nebula-violet.png`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GlRenderer.kt`

**Interfaces:**
- Consumes: `SkyDomeRenderer.draw(view, projection, options, tick)` from Task 1.
- Produces: a client scene with no `StarfieldRenderer` draw call and two bundled 1024×1024 transparent nebula textures.

- [ ] **Step 1: Generate transparent assets**

Use the `image_generation:image_generation` skill to create two separate 1024×1024 RGBA images with transparent backgrounds, no stars, no text, no hard rectangular edges and detail concentrated near the center. The first is a faint cyan/teal wispy nebula; the second is a faint violet/blue wispy nebula. Save them under the exact resource paths above and verify dimensions, alpha channel and file sizes before copying into resources.

- [ ] **Step 2: Remove only the active catalog-star layer**

In `GlRenderer.kt`, remove the `starfield` property, its initialization, its draw call and its close calls. Leave `StarfieldRenderer`, `StarCatalog`, CSV and their tests untouched. Pass snapshot time to the sky:

```kotlin
skyDome?.draw(view, projection, starfieldOptions, snapshot.tick)
```

- [ ] **Step 3: Compile and run the focused tests**

Run:

```bash
export JAVA_HOME='C:\Users\User\.jdks\ms-17.0.20.1'; export PATH="/c/Users/User/.jdks/ms-17.0.20.1/bin:$PATH"; ./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:test --tests org.oncraft.render.lwjgl.SkyDomeRendererTest --console=plain
```

Expected: `BUILD SUCCESSFUL`; production resources are packaged and no code path constructs `StarfieldRenderer` in `GlRenderer`.

### Task 3: Full regression and live visual verification

**Files:**
- Verify only; no planned source changes.

**Interfaces:**
- Consumes: completed Tasks 1–2 and the existing `owl/oncraft_evidence/start_oncraft_client.py` launcher.

- [ ] **Step 1: Run the complete render regression suite**

Run:

```bash
export JAVA_HOME='C:\Users\User\.jdks\ms-17.0.20.1'; export PATH="/c/Users/User/.jdks/ms-17.0.20.1/bin:$PATH"; ./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:test --rerun --console=plain
```

Expected: `BUILD SUCCESSFUL` with every test `PASSED`.

- [ ] **Step 2: Restart only the game client**

Use Java 17 `jps.exe -l`. Stop only the current `org.oncraft.render.lwjgl.LwjglMainKt` PID if present, preserve `org.oncraft.render.bridge.BridgeMainKt`, then run:

```bash
python "C:/Users/User/Documents/kimi/Workspaces/телеграмм/owl/oncraft_evidence/start_oncraft_client.py"
```

- [ ] **Step 3: Inspect the running scene and connection**

Observe the `SPACE` window with KimiCU. Confirm soft distant nebulae, no separate catalog-star layer, visible ships and HUD, no square texture borders and no close-dome impression. Check `game-current-error.log` is empty and `netstat.exe -ano | findstr.exe ":4747"` shows server `LISTENING` plus client/server `ESTABLISHED` entries. If colors or opacity are too strong, adjust only the two documented shader opacities and repeat the focused and full tests.
