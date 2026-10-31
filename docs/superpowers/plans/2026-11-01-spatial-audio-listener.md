# Spatial Audio Listener Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Update the OpenAL listener from the authoritative player ship in each newly received space snapshot, before visual interpolation.

**Architecture:** A focused `SpatialAudioListener` adapter in `:render-lwjgl` converts `RenderSnapshot` coordinates to `AudioPosition` values and delegates to an injected listener callback. `LwjglMain` invokes it on the render thread before `SnapshotInterpolator.offer`; neither the domain nor the network protocol changes.

**Tech Stack:** Kotlin, JVM 17, JUnit 5/kotlin.test, existing `render-api`, `audio-engine`, Gradle.

## Global Constraints

- Update only `SPACE` snapshots containing a ship with `player = true`.
- Position is `(x / 10, 0, -y / 10)`; heading is radians; forward is `(cos(heading), 0, -sin(heading))`; up is `(0, 1, 0)`.
- Do not use camera state or interpolated snapshots.
- Do not call `AudioEngine` from the network reader thread.
- Do not change domain modules, `RenderSnapshot`, visual heading handling, or playback of individual effects.
- Tests must not require OpenGL or an audio device.

---

### Task 1: Authoritative spatial listener

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/SpatialAudioListener.kt`
- Create: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/SpatialAudioListenerTest.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt:52-56,169-172`
- Modify: `docs/TD-audio-design.md:94-98`
- Modify: `docs/superpowers/specs/2026-10-31-openal-audio-backend-design.md:80-84`

**Interfaces:**
- Consumes: `RenderSnapshot`, `RenderShip.position`, `RenderShip.heading`, `RenderShip.player`, `RenderLocation.kind`, `AudioEngine.setListener(position, forward, up)`.
- Produces: `internal class SpatialAudioListener` with `fun update(snapshot: RenderSnapshot): Unit` and an injectable `(AudioPosition, AudioPosition, AudioPosition) -> Unit` callback.

- [ ] **Step 1: Write the failing tests**

Create `SpatialAudioListenerTest.kt`:

```kotlin
package org.oncraft.render.lwjgl

import org.oncraft.audio.AudioPosition
import org.oncraft.render.api.RenderLocation
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpatialAudioListenerTest {
    private data class Call(
        val position: AudioPosition,
        val forward: AudioPosition,
        val up: AudioPosition,
    )

    @Test
    fun `uses authoritative player position and zero heading`() {
        val calls = mutableListOf<Call>()
        val listener = SpatialAudioListener { position, forward, up ->
            calls += Call(position, forward, up)
        }

        listener.update(snapshot(player = player(x = 100f, y = 50f, heading = 0.0)))

        assertEquals(
            Call(
                position = AudioPosition(10f, 0f, -5f),
                forward = AudioPosition(1f, 0f, 0f),
                up = AudioPosition(0f, 1f, 0f),
            ),
            calls.single(),
        )
    }

    @Test
    fun `maps half pi heading into the scene plane`() {
        val calls = mutableListOf<Call>()
        val listener = SpatialAudioListener { position, forward, up ->
            calls += Call(position, forward, up)
        }

        listener.update(snapshot(player = player(heading = PI / 2)))

        val forward = calls.single().forward
        assertEquals(0f, forward.x, 0.0001f)
        assertEquals(0f, forward.y, 0.0001f)
        assertEquals(-1f, forward.z, 0.0001f)
    }

    @Test
    fun `ignores snapshots without the player ship`() {
        val calls = mutableListOf<Call>()
        val listener = SpatialAudioListener { position, forward, up ->
            calls += Call(position, forward, up)
        }

        listener.update(snapshot(player = player().copy(player = false)))

        assertTrue(calls.isEmpty())
    }

    @Test
    fun `ignores planet and facility locations`() {
        val calls = mutableListOf<Call>()
        val listener = SpatialAudioListener { position, forward, up ->
            calls += Call(position, forward, up)
        }

        listener.update(snapshot(kind = RenderLocationKind.PLANET))
        listener.update(snapshot(kind = RenderLocationKind.FACILITY))

        assertTrue(calls.isEmpty())
    }

    private fun snapshot(
        kind: RenderLocationKind = RenderLocationKind.SPACE,
        player: RenderShip = player(),
    ) = RenderSnapshot(
        sequence = 1,
        tick = 1,
        systemId = "sol",
        worldPhase = RenderWorldPhase.PLANNING,
        ships = listOf(player),
        bodies = emptyList(),
        location = RenderLocation(kind = kind, systemId = "sol"),
    )

    private fun player(
        x: Float = 0f,
        y: Float = 0f,
        heading: Double = 0.0,
    ) = RenderShip(
        id = "player",
        player = true,
        position = RenderPoint(x, y),
        heading = heading,
        speed = 0.0,
        hullHp = 100,
        maxHullHp = 100,
        shieldHp = 0,
        maxShieldHp = 0,
        modelId = "scout",
    )
}
```

- [ ] **Step 2: Run the tests to verify RED**

Run:

```bash
export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:test --tests "org.oncraft.render.lwjgl.SpatialAudioListenerTest" --console=plain
```

Expected: FAIL during test compilation with `Unresolved reference 'SpatialAudioListener'`.

- [ ] **Step 3: Add the minimal adapter**

Create `SpatialAudioListener.kt`:

```kotlin
package org.oncraft.render.lwjgl

import org.oncraft.audio.AudioEngine
import org.oncraft.audio.AudioPosition
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderSnapshot
import kotlin.math.cos
import kotlin.math.sin

/** Render-thread-only mapping of authoritative snapshots to the OpenAL listener. */
internal class SpatialAudioListener(
    private val setListener: (AudioPosition, AudioPosition, AudioPosition) -> Unit = AudioEngine::setListener,
) {
    fun update(snapshot: RenderSnapshot) {
        if (snapshot.location.kind != RenderLocationKind.SPACE) return
        val player = snapshot.ships.firstOrNull { it.player } ?: return
        val heading = player.heading
        setListener(
            AudioPosition(
                player.position.x / SceneGeometry.WORLD_SCALE,
                0f,
                -player.position.y / SceneGeometry.WORLD_SCALE,
            ),
            AudioPosition(cos(heading).toFloat(), 0f, -sin(heading).toFloat()),
            AudioPosition(0f, 1f, 0f),
        )
    }
}
```

- [ ] **Step 4: Run the tests to verify GREEN**

Run the command from Step 2.

Expected: `BUILD SUCCESSFUL`; all four `SpatialAudioListenerTest` tests pass.

- [ ] **Step 5: Wire authoritative updates before interpolation**

In `LwjglMain.kt`, add immediately after `val volleyTimeline = VolleyTimeline()`:

```kotlin
    val spatialAudioListener = SpatialAudioListener()
```

Replace the snapshot receive block with:

```kotlin
            client.consumeLatestSnapshot()?.let {
                spatialAudioListener.update(it)
                interpolator.offer(it, now)
                volleyTimeline.offer(it, now)
            }
```

- [ ] **Step 6: Update the audio documentation**

In `docs/TD-audio-design.md`, replace the replay paragraph with:

```markdown
Звук не влияет на симуляцию и не пишется в `CommandLog`, поэтому не является частью детерминированного реплея. В LWJGL `SpatialAudioListener` обновляет позицию и ориентацию listener из авторитетного `RenderSnapshot` до визуальной интерполяции. Камера и интерполированный кадр на listener не влияют; на планете и в facility прежнее состояние сохраняется.
```

In `docs/superpowers/specs/2026-10-31-openal-audio-backend-design.md`, replace the replay paragraph with the same contract and explicitly state that `SnapshotMapper` builds the snapshot from `SystemState`.

- [ ] **Step 7: Run focused verification**

Run:

```bash
export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:test :audio-engine:test :audio-openal:test --console=plain
```

Expected: `BUILD SUCCESSFUL`; no failed tests and no OpenGL/audio device requirement.

Run:

```bash
git diff --check
```

Expected: no whitespace errors. Do not stage `.agents/`, `.skill-work/`, or unrelated working-tree changes.

- [ ] **Step 8: Commit the implementation**

```bash
git add -- render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/SpatialAudioListener.kt render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/SpatialAudioListenerTest.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt docs/TD-audio-design.md docs/superpowers/specs/2026-10-31-openal-audio-backend-design.md
git commit -m "feat: update OpenAL listener from authoritative snapshots"
```
