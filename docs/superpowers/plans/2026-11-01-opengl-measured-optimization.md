# OnCraft OpenGL Measured Optimization Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task in the current session; do not delegate tasks to subagents. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add asynchronous GPU timing and reduce per-vertex/per-draw CPU work in the existing OpenGL 3.3 renderer without changing game state, transport, or visual behavior.

**Architecture:** Keep all changes inside `:render-lwjgl`. First measure GPU time asynchronously, then move invariant matrix work to the CPU, and finally replace per-ship draw calls with one instanced cube batch; each optimization lands independently with its own tests and benchmark comparison.

**Tech Stack:** Kotlin 2.x, Java 17, JUnit 5, JOML, LWJGL/GLFW, OpenGL 3.3 core, existing Gradle/JaCoCo checks.

## Global Constraints

- Modify only `render-lwjgl/**` and the final acceptance section of `docs/render-acceptance.md`; do not modify `physics/**`, Activity modules, `render-api`, `render-bridge`, domain/session code, content, saves, or `.worktrees/**`.
- Work in the current `main` workspace; the parallel `feat/physics-foundation` worktree is read-only context and must not be entered or changed.
- Keep OpenGL 3.3 core and `#version 330 core`; no Vulkan, OpenGL 4.x requirement, new dependency, or transport/schema change.
- All GLFW/OpenGL calls remain on the GLFW render thread. `RenderClient` and audio code are unchanged.
- GPU queries are asynchronous: no `glFinish`, no same-frame blocking read, and no query result retrieval before `GL_QUERY_RESULT_AVAILABLE`.
- Preserve ship/body positions, colors, normals, HUD, overlays, interpolation, input, audio, and benchmark safety behavior.
- Do not run a live GPU benchmark while another agent/fork is compiling or running the project. Use explicit visible terminals, unique ports, save backups, and stop only processes created for the acceptance run.
- Stage only paths listed by the current task; never add `.agents/skills/token-efficient-gamedev/`, `.skill-work/`, build reports, or another agent's files.

---

### Task 1: Asynchronous GPU frame timing

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GpuFrameTimer.kt`
- Create: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/GpuFrameTimerTest.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/FrameBenchmark.kt`
- Modify: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/FrameBenchmarkTest.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GlRenderer.kt`

**Interfaces:**
- Consumes: existing `FrameBenchmark.record(nowNanos: Long, ships: Int, bodies: Int)` and GL 3.3 timer queries.
- Produces: `GpuFrameTimer.beginFrame()`, `GpuFrameTimer.endFrame()`, `GpuFrameTimer.poll(): List<Long>`, and `FrameBenchmark.record(nowNanos: Long, ships: Int, bodies: Int, gpuTimesNanos: List<Long> = emptyList())`; reports include `gpuSamples`, `averageGpuMs`, and `p95GpuMs`.

- [ ] **Step 1: Write failing timer lifecycle tests**

Create `GpuFrameTimerTest.kt` with a fake query adapter and these tests:

```kotlin
package org.oncraft.render.lwjgl

import kotlin.test.Test
import kotlin.test.assertEquals

class GpuFrameTimerTest {
    @Test
    fun `returns only completed query results in submission order`() {
        val queries = FakeQueries()
        val timer = GpuFrameTimer(queries, capacity = 2)
        timer.beginFrame()
        timer.endFrame()
        queries.results[1] = 2_000_000L
        timer.beginFrame()
        timer.endFrame()
        queries.results[2] = 3_000_000L

        assertEquals(emptyList(), timer.poll())
        queries.completed += 1
        assertEquals(listOf(2_000_000L), timer.poll())
        queries.completed += 2
        assertEquals(listOf(3_000_000L), timer.poll())
        timer.close()
    }

    @Test
    fun `close deletes active and pending queries exactly once`() {
        val queries = FakeQueries()
        val timer = GpuFrameTimer(queries)
        timer.beginFrame()
        timer.endFrame()
        timer.beginFrame()

        timer.close()
        timer.close()

        assertEquals(listOf(2, 1), queries.deleted)
    }

    private class FakeQueries : GpuTimerQueries {
        var nextId = 1
        val completed = mutableSetOf<Int>()
        val results = mutableMapOf<Int, Long>()
        val deleted = mutableListOf<Int>()
        override fun create(): Int = nextId++
        override fun begin(id: Int) = Unit
        override fun end() = Unit
        override fun available(id: Int): Boolean = id in completed
        override fun resultNanos(id: Int): Long = results.getValue(id)
        override fun delete(id: Int) { deleted += id }
    }
}
```

- [ ] **Step 2: Run the test and verify the missing implementation fails**

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" PATH="/c/Users/User/.jdks/ms-17.0.20.1/bin:$PATH" ./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:test --tests org.oncraft.render.lwjgl.GpuFrameTimerTest --console=plain
```

Expected: compilation fails because `GpuFrameTimer` and `GpuTimerQueries` do not exist.

- [ ] **Step 3: Implement the bounded asynchronous timer**

Create `GpuFrameTimer.kt` with both the lifecycle owner and the LWJGL adapter:

```kotlin
package org.oncraft.render.lwjgl

import org.lwjgl.opengl.GL11C.GL_TRUE
import org.lwjgl.opengl.GL15C.GL_QUERY_RESULT
import org.lwjgl.opengl.GL15C.GL_QUERY_RESULT_AVAILABLE
import org.lwjgl.opengl.GL15C.glBeginQuery
import org.lwjgl.opengl.GL15C.glDeleteQueries
import org.lwjgl.opengl.GL15C.glEndQuery
import org.lwjgl.opengl.GL15C.glGenQueries
import org.lwjgl.opengl.GL15C.glGetQueryObjecti
import org.lwjgl.opengl.GL33C.GL_TIME_ELAPSED
import org.lwjgl.opengl.GL33C.glGetQueryObjecti64
import java.io.Closeable
import java.util.ArrayDeque

interface GpuTimerQueries {
    fun create(): Int
    fun begin(id: Int)
    fun end()
    fun available(id: Int): Boolean
    fun resultNanos(id: Int): Long
    fun delete(id: Int)
}

class LwjglGpuTimerQueries : GpuTimerQueries {
    override fun create(): Int = glGenQueries()
    override fun begin(id: Int) = glBeginQuery(GL_TIME_ELAPSED, id)
    override fun end() = glEndQuery(GL_TIME_ELAPSED)
    override fun available(id: Int): Boolean =
        glGetQueryObjecti(id, GL_QUERY_RESULT_AVAILABLE) == GL_TRUE

    override fun resultNanos(id: Int): Long = glGetQueryObjecti64(id, GL_QUERY_RESULT)
    override fun delete(id: Int) = glDeleteQueries(id)
}

class GpuFrameTimer(
    private val queries: GpuTimerQueries,
    private val capacity: Int = 8,
) : Closeable {
    private val pending = ArrayDeque<Int>()
    private var active: Int? = null
    private var closed = false

    fun beginFrame() {
        check(!closed) { "Timer is closed" }
        check(active == null) { "Previous GPU query was not ended" }
        if (pending.size >= capacity) return
        val id = queries.create()
        active = id
        queries.begin(id)
    }

    fun endFrame() {
        val id = active ?: return
        queries.end()
        pending.addLast(id)
        active = null
    }

    fun poll(): List<Long> {
        if (closed) return emptyList()
        val samples = mutableListOf<Long>()
        while (pending.isNotEmpty() && queries.available(pending.first())) {
            val id = pending.removeFirst()
            samples += queries.resultNanos(id)
            queries.delete(id)
        }
        return samples
    }

    override fun close() {
        if (closed) return
        active?.let {
            queries.end()
            queries.delete(it)
            active = null
        }
        while (pending.isNotEmpty()) queries.delete(pending.removeFirst())
        closed = true
    }
}
```

Do not query `GL_GPU_DISJOINT`: it is not part of the desktop GL 3.3 core API exposed by LWJGL `GL33C`.

- [ ] **Step 4: Extend benchmark tests for GPU samples**

Add to `FrameBenchmarkTest.kt`:

```kotlin
@Test
fun `writes gpu percentiles only from completed asynchronous samples`() {
    val report = temporaryDirectory.resolve("frame-gpu.txt")
    val benchmark = FrameBenchmark(report, durationNanos = 500_000_000L)
    repeat(61) { frame ->
        benchmark.record(
            frame * 10_000_000L,
            ships = 30,
            bodies = 4,
            gpuTimesNanos = if (frame == 60) listOf(2_000_000L, 4_000_000L) else emptyList(),
        )
    }
    val text = Files.readString(report)
    assertTrue(text.contains("gpuSamples=2"), text)
    assertTrue(text.contains("averageGpuMs=3.000"), text)
    assertTrue(text.contains("p95GpuMs=4.000"), text)
}
```

Keep every existing `record(nowNanos, ships, bodies)` call unchanged to prove source compatibility.

- [ ] **Step 5: Record GPU samples without wrapping swap buffers**

Add `private val gpuTimes = mutableListOf<Long>()` beside `frameTimes`, then replace `record` with this complete function, preserving the existing timing and safety behavior:

```kotlin
fun record(
    nowNanos: Long,
    ships: Int,
    bodies: Int,
    gpuTimesNanos: List<Long> = emptyList(),
) {
    if (written) return
    gpuTimes += gpuTimesNanos
    val first = firstFrameAt
    if (first == null) {
        firstFrameAt = nowNanos
        previousFrameAt = nowNanos
        return
    }
    val interval = nowNanos - previousFrameAt
    frameTimes += interval
    previousFrameAt = nowNanos
    val elapsed = nowNanos - first
    if (elapsed >= durationNanos) {
        writeReport(elapsed, ships, bodies, "DURATION")
        return
    }
    if (p95LimitNanos == Long.MAX_VALUE || elapsed < safetyGraceNanos) return
    checkSafetyWindow(nowNanos, interval, elapsed, ships, bodies)
}
```

In `writeReport`, add these lines after `p95FrameMs`:

```kotlin
appendLine("gpuSamples=${gpuTimes.size}")
appendLine("averageGpuMs=${if (gpuTimes.isEmpty()) "n/a" else format(gpuTimes.average() / 1_000_000.0)}")
appendLine("p95GpuMs=${if (gpuTimes.isEmpty()) "n/a" else format(p95(gpuTimes) / 1_000_000.0)}")
```

In `GlRenderer`, instantiate the timer only when `frameBenchmark != null`. Call `beginFrame()` before scene rendering, `endFrame()` after overlays, `poll()` immediately afterwards, and pass returned samples to `FrameBenchmark.record`. Call `glfwSwapBuffers` outside the query and close the timer before deleting GL programs.

- [ ] **Step 6: Run focused and full renderer checks**

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" PATH="/c/Users/User/.jdks/ms-17.0.20.1/bin:$PATH" ./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:check --console=plain
```

Expected: `BUILD SUCCESSFUL`; old CPU frame fields remain unchanged and the new GPU test passes.

- [ ] **Step 7: Commit only GPU timing**

```bash
git add -- render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GpuFrameTimer.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/FrameBenchmark.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GlRenderer.kt render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/GpuFrameTimerTest.kt render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/FrameBenchmarkTest.kt
git commit -m "feat: measure asynchronous GPU frame time"
```

---

### Task 2: Compute normal matrices once per object

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/MeshTransform.kt`
- Create: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/MeshTransformTest.kt`
- Modify: `render-lwjgl/src/main/resources/render/basic.vert`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GlRenderer.kt`

**Interfaces:**
- Consumes: current model transforms and `uModel` shader uniform.
- Produces: `MeshTransform.of(translation, yawRadians, scale)`, `MeshTransform.model`, `MeshTransform.normal`, and shader uniform `uNormalMatrix: mat3`.

- [ ] **Step 1: Write the failing non-uniform-scale test**

Create `MeshTransformTest.kt`:

```kotlin
package org.oncraft.render.lwjgl

import org.joml.Vector3f
import kotlin.test.Test
import kotlin.test.assertEquals

class MeshTransformTest {
    @Test
    fun `normal matrix ignores translation and handles non uniform scale`() {
        val transform = MeshTransform.of(
            translation = Vector3f(10f, 20f, 30f),
            yawRadians = 0f,
            scale = Vector3f(2f, 1f, 1f),
        )
        val actual = transform.normal.transform(Vector3f(1f, 1f, 0f)).normalize()
        assertEquals(0.4472136f, actual.x, 0.00001f)
        assertEquals(0.8944272f, actual.y, 0.00001f)
        assertEquals(0f, actual.z, 0.00001f)
    }
}
```

- [ ] **Step 2: Run the test and verify failure**

Run the Task 1 Gradle command with `--tests org.oncraft.render.lwjgl.MeshTransformTest`.

Expected: compilation fails because `MeshTransform` does not exist.

- [ ] **Step 3: Implement the reusable transform**

Create `MeshTransform.kt`:

```kotlin
package org.oncraft.render.lwjgl

import org.joml.Matrix3f
import org.joml.Matrix4f
import org.joml.Vector3f

class MeshTransform(val model: Matrix4f, val normal: Matrix3f) {
    companion object {
        fun of(translation: Vector3f, yawRadians: Float, scale: Vector3f): MeshTransform {
            val model = Matrix4f()
                .translate(translation)
                .rotateY(yawRadians)
                .scale(scale)
            return MeshTransform(model, model.normal(Matrix3f()))
        }
    }
}
```

- [ ] **Step 4: Replace per-vertex inversion with a uniform**

Change `basic.vert` to declare:

```glsl
uniform mat3 uNormalMatrix;
```

Replace the normal line with:

```glsl
vNormal = uNormalMatrix * aNormal;
```

In `GlRenderer`, cache `uNormalMatrix`, create `MeshTransform` for each body/ship, and change `drawMesh` to accept the transform and upload it:

```kotlin
private fun setNormal(location: Int, matrix: Matrix3f) {
    MemoryStack.stackPush().use { stack ->
        glUniformMatrix3fv(location, false, matrix.get(stack.mallocFloat(9)))
    }
}

private fun drawMesh(mesh: GpuMesh, transform: MeshTransform, color: Vector3f) {
    setMatrix(modelLocation, transform.model)
    setNormal(normalMatrixLocation, transform.normal)
    glUniform3f(colorLocation, color.x, color.y, color.z)
    mesh.draw()
}
```

Use scale `(radius, radius, radius)` for bodies and `(1.2f, 0.5f, 2f)` for ships, preserving all existing translations and headings.

- [ ] **Step 5: Verify and commit**

Run `:render-lwjgl:check` with the Task 1 environment and confirm `BUILD SUCCESSFUL`. Then:

```bash
git add -- render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/MeshTransform.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GlRenderer.kt render-lwjgl/src/main/resources/render/basic.vert render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/MeshTransformTest.kt
git commit -m "perf: compute normal matrices on CPU"
```

---

### Task 3: Move projection × view multiplication out of the vertex shader

**Files:**
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/MeshTransform.kt`
- Modify: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/MeshTransformTest.kt`
- Modify: `render-lwjgl/src/main/resources/render/basic.vert`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GlRenderer.kt`

**Interfaces:**
- Consumes: `MeshTransform` from Task 2 and per-frame camera matrices.
- Produces: `MeshTransform.mvp(viewProjection: Matrix4f): Matrix4f`; `uView` and `uProjection` are replaced by `uMvp` for the non-instanced mesh path.

- [ ] **Step 1: Write the failing MVP test**

Add to `MeshTransformTest.kt`:

```kotlin
@Test
fun `mvp applies model before shared view projection`() {
    val transform = MeshTransform.of(
        translation = Vector3f(3f, 4f, 5f),
        yawRadians = 0f,
        scale = Vector3f(1f, 1f, 1f),
    )
    val viewProjection = Matrix4f().translation(10f, 0f, 0f)
    val clip = transform.mvp(viewProjection).transform(Vector4f(0f, 0f, 0f, 1f))
    assertEquals(13f, clip.x, 0.00001f)
    assertEquals(4f, clip.y, 0.00001f)
    assertEquals(5f, clip.z, 0.00001f)
    assertEquals(1f, clip.w, 0.00001f)
}
```

Add imports for `Matrix4f` and `Vector4f`.

- [ ] **Step 2: Run the test and verify failure**

Run `--tests org.oncraft.render.lwjgl.MeshTransformTest`.

Expected: compilation fails because `mvp` is not defined.

- [ ] **Step 3: Implement MVP assembly**

Add to `MeshTransform`:

```kotlin
fun mvp(viewProjection: Matrix4f): Matrix4f = Matrix4f(viewProjection).mul(model)
```

In `basic.vert`, replace `uView` and `uProjection` with:

```glsl
uniform mat4 uMvp;
```

Replace the position line with:

```glsl
gl_Position = uMvp * vec4(aPosition, 1.0);
```

In `GlRenderer.draw`, compute once per frame:

```kotlin
val viewProjection = Matrix4f(camera.projection(width[0].toFloat() / height[0]))
    .mul(camera.view(target))
```

Cache `uMvp` instead of `uView`/`uProjection`; upload `transform.mvp(viewProjection)` in `drawMesh`. Keep `uModel`, `uNormalMatrix`, world position, colors, and lighting unchanged.

- [ ] **Step 4: Verify and commit**

Run `:render-lwjgl:check`, then compare a live frame against Task 2 at the same camera and snapshot: object positions and lighting must be unchanged.

```bash
git add -- render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/MeshTransform.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GlRenderer.kt render-lwjgl/src/main/resources/render/basic.vert render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/MeshTransformTest.kt
git commit -m "perf: assemble mesh MVP matrices on CPU"
```

---

### Task 4: Render all ships in one instanced batch

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/InstancedMesh.kt`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/ShipInstanceBatch.kt`
- Create: `render-lwjgl/src/main/resources/render/instanced.vert`
- Create: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/ShipInstanceBatchTest.kt`
- Modify: `render-lwjgl/src/main/resources/render/basic.vert`
- Modify: `render-lwjgl/src/main/resources/render/basic.frag`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GlRenderer.kt`
- Modify: `docs/render-acceptance.md`

**Interfaces:**
- Consumes: `MeshTransform`, interpolated `RenderShip` positions, shared `viewProjection`, and the existing fragment lighting.
- Produces: `ShipInstanceBatch.build(ships): List<MeshInstance>`, `InstancePacker.pack(instances): FloatArray`, and one `glDrawElementsInstanced` call for all ships.

- [ ] **Step 1: Write failing batch and layout tests**

Create `ShipInstanceBatchTest.kt`:

```kotlin
package org.oncraft.render.lwjgl

import org.joml.Matrix3f
import org.joml.Matrix4f
import org.joml.Vector3f
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import kotlin.test.Test
import kotlin.test.assertEquals

class ShipInstanceBatchTest {
    @Test
    fun `packs model normal and color with stable ship ordering`() {
        val player = ship("player", player = true, x = 100f, y = 200f)
        val npc = ship("npc", player = false, x = 300f, y = 400f)
        val instances = ShipInstanceBatch.build(listOf(player, npc))
        val packed = InstancePacker.pack(instances)

        assertEquals(2, instances.size)
        assertEquals(56, packed.size)
        assertEquals(100f / SceneGeometry.WORLD_SCALE, packed[12], 0.0001f)
        assertEquals(-200f / SceneGeometry.WORLD_SCALE, packed[14], 0.0001f)
        assertEquals(0.15f, packed[25], 0.0001f)
        assertEquals(1.0f, packed[53], 0.0001f)
    }

    private fun ship(id: String, player: Boolean, x: Float, y: Float) = RenderShip(
        id = id,
        player = player,
        position = RenderPoint(x, y),
        heading = 0.0,
        speed = 0.0,
        hullHp = 100,
        maxHullHp = 100,
        shieldHp = 0,
        maxShieldHp = 0,
        modelId = "cube",
    )
}
```

Add a second test using an explicit `MeshInstance(Matrix4f(), Matrix3f(), Vector3f(0.2f, 0.4f, 0.6f))` and assert float offsets `25`, `26`, `27` contain its color. This makes the 28-float stride a contract rather than an accident.

- [ ] **Step 2: Run the tests and verify failure**

Run `--tests org.oncraft.render.lwjgl.ShipInstanceBatchTest`.

Expected: compilation fails because batch types do not exist.

- [ ] **Step 3: Implement deterministic batch building and packing**

Create `ShipInstanceBatch.kt`:

```kotlin
package org.oncraft.render.lwjgl

import org.joml.Matrix3f
import org.joml.Matrix4f
import org.joml.Vector3f
import org.oncraft.render.api.RenderShip

class MeshInstance(val model: Matrix4f, val normal: Matrix3f, val color: Vector3f)

object ShipInstanceBatch {
    fun build(ships: List<RenderShip>): List<MeshInstance> = ships.map { ship ->
        val transform = MeshTransform.of(
            translation = SceneGeometry.shipWorldPosition(ship.position),
            yawRadians = org.joml.Math.toRadians(ship.heading).toFloat(),
            scale = Vector3f(1.2f, 0.5f, 2f),
        )
        val color = if (ship.player) Vector3f(0.15f, 0.85f, 1f) else Vector3f(1f, 0.48f, 0.12f)
        MeshInstance(transform.model, transform.normal, color)
    }
}

object InstancePacker {
    const val FLOATS_PER_INSTANCE = 28

    fun pack(instances: List<MeshInstance>): FloatArray {
        val result = FloatArray(instances.size * FLOATS_PER_INSTANCE)
        instances.forEachIndexed { index, instance ->
            val offset = index * FLOATS_PER_INSTANCE
            instance.model.get(result, offset)
            instance.normal.get(result, offset + 16)
            result[offset + 25] = instance.color.x
            result[offset + 26] = instance.color.y
            result[offset + 27] = instance.color.z
        }
        return result
    }
}
```

- [ ] **Step 4: Add instanced shaders without changing body rendering**

Change `basic.vert` and `instanced.vert` to share this fragment input:

```glsl
out vec3 vColor;
```

The non-instanced vertex shader assigns `vColor = uColor`; `instanced.vert` declares:

```glsl
#version 330 core
layout(location = 0) in vec3 aPosition;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in mat4 aModel;
layout(location = 6) in mat3 aNormalMatrix;
layout(location = 9) in vec3 aColor;
uniform mat4 uViewProjection;
out vec3 vNormal;
out vec3 vWorldPosition;
out vec3 vColor;
void main() {
    vec4 worldPosition = aModel * vec4(aPosition, 1.0);
    vWorldPosition = worldPosition.xyz;
    vNormal = aNormalMatrix * aNormal;
    vColor = aColor;
    gl_Position = uViewProjection * worldPosition;
}
```

Change `basic.frag` to consume `in vec3 vColor` and use it instead of `uColor`; remove only the now-unused `uColor` uniform from the instanced program, retaining it for the non-instanced body program.

- [ ] **Step 5: Implement the GL 3.3 instanced mesh owner**

Create `InstancedMesh.kt` with `InstancedMesh(mesh: Mesh) : Closeable`. Own one VAO, static vertex/index buffers, and one dynamic instance VBO. Use a 112-byte stride and divisors:

```kotlin
for (column in 0 until 4) {
    val location = 2 + column
    glVertexAttribPointer(location, 4, GL_FLOAT, false, 112, (column * 16).toLong())
    glEnableVertexAttribArray(location)
    glVertexAttribDivisor(location, 1)
}
for (column in 0 until 3) {
    val location = 6 + column
    glVertexAttribPointer(location, 3, GL_FLOAT, false, 112, (64 + column * 12).toLong())
    glEnableVertexAttribArray(location)
    glVertexAttribDivisor(location, 1)
}
glVertexAttribPointer(9, 3, GL_FLOAT, false, 112, 100L)
glEnableVertexAttribArray(9)
glVertexAttribDivisor(9, 1)
```

Implement `draw(instances: List<MeshInstance>)` to return immediately for an empty list, grow the dynamic VBO geometrically with `GL_DYNAMIC_DRAW`, upload `InstancePacker.pack`, and call:

```kotlin
glDrawElementsInstanced(GL_TRIANGLES, indexCount, GL_UNSIGNED_INT, 0L, instances.size)
```

Delete all three buffers and the VAO in `close()` on the render thread.

- [ ] **Step 6: Replace per-ship draw calls**

In `GlRenderer`, create a second program from `instanced.vert` + `basic.frag`, create `InstancedMesh(Mesh.cube())`, cache `uViewProjection` and `uLightDirection`, and replace the `snapshot.ships.forEach` loop with:

```kotlin
val shipInstances = ShipInstanceBatch.build(snapshot.ships)
glUseProgram(shipProgram)
setMatrix(shipViewProjectionLocation, viewProjection)
glUniform3f(shipLightDirectionLocation, -0.45f, -1f, -0.3f)
instancedCube.draw(shipInstances)
```

Keep bodies on the existing non-instanced program and close all new GL resources before context destruction.

- [ ] **Step 7: Run automated and visual checks**

Run `:render-lwjgl:check` and `git diff --check`.

Expected: `BUILD SUCCESSFUL`, no whitespace errors, all existing presentation/input/timeline tests pass.

When no fork build is active, compare identical 1920×1080, VSync-off, 60-second scenes for 30 and 1000 ships before and after this task. Record average FPS, CPU p95, GPU average/p95, sample counts, scene size, camera limitation, and stop reason. Do not call the existing grid benchmark a maximum-visible-density test.

- [ ] **Step 8: Document and commit the instancing result**

Append actual before/after results to `docs/render-acceptance.md`; explicitly state whether each metric improved, regressed, or remained inconclusive. If no live run was possible, record that instancing passed automated tests but its performance effect remains unverified.

```bash
git add -- render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/InstancedMesh.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/ShipInstanceBatch.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GlRenderer.kt render-lwjgl/src/main/resources/render/basic.vert render-lwjgl/src/main/resources/render/basic.frag render-lwjgl/src/main/resources/render/instanced.vert render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/ShipInstanceBatchTest.kt docs/render-acceptance.md
git commit -m "perf: batch ship rendering with instancing"
```

---

## Final Verification and Cleanup

- [ ] Run the full isolated renderer gate:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" PATH="/c/Users/User/.jdks/ms-17.0.20.1/bin:$PATH" ./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:check --console=plain
git diff --check
git status --short
```

Expected: `BUILD SUCCESSFUL`, no diff errors, and only intended files changed.

- [ ] Confirm no acceptance bridge/client remains listening on the unique acceptance port; stop only the wrapper trees created for this work and restore all save backups.

- [ ] Confirm the final history contains the four scoped commits and no Activity/physics/domain paths:

```bash
git log -4 --oneline
git diff --name-only HEAD~4..HEAD
```

Expected paths are limited to `render-lwjgl/**` and `docs/render-acceptance.md`.
