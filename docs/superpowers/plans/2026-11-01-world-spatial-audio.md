# World Spatial Audio Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add generated spatial combat sounds and a bounded set of moving ship-engine loops driven by authoritative render snapshots.

**Architecture:** `:render-lwjgl` selects at most eight moving ships and schedules combat cues without changing the domain or protocol. `:audio-engine` exposes non-blocking keyed loop commands, while `:audio-openal` owns all native calls on its existing audio thread.

**Tech Stack:** Kotlin 2, Gradle, JUnit 5/kotlin-test, LWJGL OpenAL, PCM WAV, audio_generation.

## Global Constraints

- Specification: `docs/superpowers/specs/2026-11-01-world-spatial-audio-design.md`.
- Do not change `RenderSnapshot`, domain modules, `SystemSession`, or network serialization.
- All OpenAL calls remain on `oncraft-openal`; render calls only enqueue immutable commands.
- World coordinates map as `(x / 10, 0, -y / 10)` using `SceneGeometry.WORLD_SCALE`.
- Maximum eight engine loops: the moving player plus at most seven nearest moving NPCs.
- Do not infer module breakage from `enabled = false`; `module_break.wav` has no automatic trigger in this plan.
- Do not replace, rename, or trigger `shield_down.wav`.
- Do not run the game, OpenGL windows, or OpenAL smoke tests.
- Do not stage unrelated modified files under `content/systems`, `slices-session`, `ui-desktop`, `.agents`, or `.skill-work`.
- Use sequential Gradle commands with `JAVA_HOME=/c/Users/User/.jdks/ms-17.0.20.1`, `--no-daemon`, `-Dorg.gradle.parallel=false`, and `-Dkotlin.compiler.execution.strategy=in-process`.

---

### Task 1: Generate and validate the five new audio assets

**Files:**
- Create: `content/assets/audio/combat/engine.wav`
- Replace after backup: `content/assets/audio/combat/laser.wav`
- Replace after backup: `content/assets/audio/combat/hit.wav`
- Replace after backup: `content/assets/audio/combat/explosion.wav`
- Create: `content/assets/audio/combat/module_break.wav`
- Create by rename: `content/assets/audio/combat/laser_previous_old.wav`
- Create by rename: `content/assets/audio/combat/hit_old.wav`
- Create by rename: `content/assets/audio/combat/explosion_old.wav`
- Modify: `audio-openal/src/test/kotlin/org/oncraft/audio/openal/decode/DecoderTest.kt`

**Interfaces:**
- Consumes: existing `WavDecoder(File)` and `PcmFormat(sampleRate, channels)`.
- Produces: sound IDs `audio/combat/{laser,hit,explosion,module_break,engine}.wav`, all mono PCM16 WAV.

- [ ] **Step 1: Add a failing generated-asset decoder test**

Append this test to `DecoderTest`; existing `projectFile` and `assertDecodes` helpers are reused:

```kotlin
@Test
fun `generated spatial combat sounds are mono pcm wav`() {
    listOf("laser", "hit", "explosion", "module_break", "engine").forEach { name ->
        val file = projectFile("content/assets/audio/combat/$name.wav")
        WavDecoder(file).use { decoder ->
            assertEquals(1, decoder.format.channels, "$name must be mono")
            assertEquals(16, decoder.format.bitsPerSample, "$name must be PCM16")
        }
        assertDecodes(DecoderFactory.open(file))
    }

    listOf("laser_previous_old", "hit_old", "explosion_old").forEach { name ->
        assertTrue(projectFile("content/assets/audio/combat/$name.wav").exists())
    }
}
```

- [ ] **Step 2: Verify RED before creating the assets**

Run:

```bash
export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"; export PATH="$JAVA_HOME/bin:$PATH"; ./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :audio-openal:test --tests '*DecoderTest*' --console=plain
```

Expected: FAIL because `engine.wav` and `module_break.wav` do not exist.

- [ ] **Step 3: Preserve the old main effects without overwriting existing archives**

Run:

```bash
test ! -e content/assets/audio/combat/laser_previous_old.wav && mv content/assets/audio/combat/laser.wav content/assets/audio/combat/laser_previous_old.wav
test ! -e content/assets/audio/combat/hit_old.wav && mv content/assets/audio/combat/hit.wav content/assets/audio/combat/hit_old.wav
test ! -e content/assets/audio/combat/explosion_old.wav && mv content/assets/audio/combat/explosion.wav content/assets/audio/combat/explosion_old.wav
```

Expected: all three commands succeed; existing `laser_old.wav` and `shield_down.wav` remain untouched.

- [ ] **Step 4: Generate original effects with audio_generation**

Invoke `audio_generation:audio_generation` and generate five independent sound effects from these exact prompts:

```text
laser: A precise futuristic spaceship laser cannon discharge, fast bright electronic zap with a short clean tail, no explosion, no music, no voice.
hit: A compact energetic impact against a spaceship hull, sharp metallic transient with a brief electronic resonance, no explosion, no music, no voice.
explosion: A spaceship breaking apart in space, powerful compact explosion with metallic debris and a short cinematic low-frequency tail, no music, no voice.
module_break: A small spacecraft module failing, brittle electric arc, cracking relay and short metallic fracture, clearly different from a full ship explosion, no music, no voice.
engine: A continuous smooth futuristic spaceship engine hum, steady restrained low-mid electronic drone, constant intensity, no melody, no rhythm, no voice, designed for looping.
```

Save generated source files only inside the workspace, convert them to mono 16-bit PCM WAV, and put final files at the five target paths. For `engine.wav`, apply a short equal-power crossfade between the tail and head so the loop boundary is continuous; do not clip samples above 0 dBFS. Do not overwrite the archived files.

- [ ] **Step 5: Verify GREEN and file sizes**

Run the command from Step 2, then:

```bash
du -h content/assets/audio/combat/{laser,hit,explosion,module_break,engine}.wav
```

Expected: decoder test PASS; five files exist and are bounded short-effect assets, not multi-minute recordings.

- [ ] **Step 6: Commit only the audio assets and decoder test**

```bash
git add -- content/assets/audio/combat audio-openal/src/test/kotlin/org/oncraft/audio/openal/decode/DecoderTest.kt
git commit -m "feat: generate spatial combat audio assets" -- content/assets/audio/combat audio-openal/src/test/kotlin/org/oncraft/audio/openal/decode/DecoderTest.kt
```

---

### Task 2: Add the keyed positional-loop contract to `:audio-engine`

**Files:**
- Modify: `audio-engine/src/main/kotlin/org/oncraft/audio/AudioBackend.kt`
- Modify: `audio-engine/src/main/kotlin/org/oncraft/audio/AudioEngine.kt`
- Modify: `audio-engine/src/test/kotlin/org/oncraft/audio/AudioEngineTest.kt`

**Interfaces:**
- Consumes: existing `AudioBackend`, `NoopAudioBackend`, `AudioEngine`, and `AudioPosition`.
- Produces: `playLoopAt(key, soundId, position)`, `setLoopPosition(key, position)`, and `stopLoopAt(key)` on both backend and facade.

- [ ] **Step 1: Add the failing delegation test and fake-backend recording**

Add to `AudioEngineTest`:

```kotlin
@Test
fun `keyed positional loops delegate without exposing native handles`() {
    val fake = FakeAudioBackend()
    AudioEngine.install(fake)
    val first = AudioPosition(1f, 0f, -2f)
    val second = AudioPosition(3f, 0f, -4f)

    AudioEngine.playLoopAt("ship:sol:npc", "audio/combat/engine.wav", first)
    AudioEngine.setLoopPosition("ship:sol:npc", second)
    AudioEngine.stopLoopAt("ship:sol:npc")

    assertEquals(listOf(Triple("ship:sol:npc", "audio/combat/engine.wav", first)), fake.startedKeyedLoops)
    assertEquals(listOf("ship:sol:npc" to second), fake.movedKeyedLoops)
    assertEquals(listOf("ship:sol:npc"), fake.stoppedKeyedLoops)
}
```

Add these members and overrides to `FakeAudioBackend`:

```kotlin
val startedKeyedLoops = mutableListOf<Triple<String, String, AudioPosition>>()
val movedKeyedLoops = mutableListOf<Pair<String, AudioPosition>>()
val stoppedKeyedLoops = mutableListOf<String>()

override fun playLoopAt(key: String, soundId: String, position: AudioPosition) {
    startedKeyedLoops += Triple(key, soundId, position)
}
override fun setLoopPosition(key: String, position: AudioPosition) {
    movedKeyedLoops += key to position
}
override fun stopLoopAt(key: String) {
    stoppedKeyedLoops += key
}
```

- [ ] **Step 2: Verify RED**

Run:

```bash
export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"; export PATH="$JAVA_HOME/bin:$PATH"; ./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :audio-engine:test --console=plain
```

Expected: compilation FAIL because the three API methods do not exist.

- [ ] **Step 3: Implement the backend contract and no-op behavior**

Add to `AudioBackend`:

```kotlin
fun playLoopAt(key: String, soundId: String, position: AudioPosition)
fun setLoopPosition(key: String, position: AudioPosition)
fun stopLoopAt(key: String)
```

Add to `NoopAudioBackend`:

```kotlin
override fun playLoopAt(key: String, soundId: String, position: AudioPosition) = Unit
override fun setLoopPosition(key: String, position: AudioPosition) = Unit
override fun stopLoopAt(key: String) = Unit
```

Add to `AudioEngine`:

```kotlin
fun playLoopAt(key: String, soundId: String, position: AudioPosition) =
    backend.playLoopAt(key, soundId, position)

fun setLoopPosition(key: String, position: AudioPosition) =
    backend.setLoopPosition(key, position)

fun stopLoopAt(key: String) = backend.stopLoopAt(key)
```

- [ ] **Step 4: Verify GREEN**

Run the command from Step 2. Expected: `BUILD SUCCESSFUL`, all `:audio-engine` tests PASS.

- [ ] **Step 5: Commit the public contract**

```bash
git add -- audio-engine/src/main/kotlin/org/oncraft/audio/AudioBackend.kt audio-engine/src/main/kotlin/org/oncraft/audio/AudioEngine.kt audio-engine/src/test/kotlin/org/oncraft/audio/AudioEngineTest.kt
git commit -m "feat: add keyed positional loop API" -- audio-engine/src/main/kotlin/org/oncraft/audio/AudioBackend.kt audio-engine/src/main/kotlin/org/oncraft/audio/AudioEngine.kt audio-engine/src/test/kotlin/org/oncraft/audio/AudioEngineTest.kt
```

---

### Task 3: Implement keyed loops on the OpenAL thread

**Files:**
- Create: `audio-openal/src/main/kotlin/org/oncraft/audio/openal/LoopRegistry.kt`
- Create: `audio-openal/src/test/kotlin/org/oncraft/audio/openal/LoopRegistryTest.kt`
- Modify: `audio-openal/src/main/kotlin/org/oncraft/audio/openal/OpenAlBackend.kt`

**Interfaces:**
- Consumes: Task 2 API, existing `SourceLease`, `ActiveSource`, `startBufferedSource`, and `removeSource`.
- Produces: keyed loop lookup/replacement/stop and `AL_POSITION` updates executed only by `execute` on `oncraft-openal`.

- [ ] **Step 1: Write failing registry tests**

Create `LoopRegistryTest.kt`:

```kotlin
package org.oncraft.audio.openal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LoopRegistryTest {
    @Test
    fun `keyed and global loops are isolated and keyed sound can be replaced`() {
        val registry = LoopRegistry()
        registry.putGlobal("audio/planets/mars_ambient.mp3", 10)
        registry.putKeyed("ship:sol:npc", "audio/combat/engine.wav", 20)

        assertEquals(10, registry.global("audio/planets/mars_ambient.mp3")?.leaseKey)
        assertEquals(20, registry.keyed("ship:sol:npc")?.leaseKey)
        assertEquals("audio/combat/engine.wav", registry.keyed("ship:sol:npc")?.soundId)

        registry.putKeyed("ship:sol:npc", "audio/combat/other.wav", 21)
        assertEquals(21, registry.keyed("ship:sol:npc")?.leaseKey)
        assertEquals(10, registry.removeGlobal("audio/planets/mars_ambient.mp3", 10)?.leaseKey)
        assertNull(registry.keyed("missing"))
    }

    @Test
    fun `lease removal and unknown keyed stop are safe`() {
        val registry = LoopRegistry()
        registry.putKeyed("ship:sol:npc", "audio/combat/engine.wav", 20)

        assertEquals(20, registry.removeLease(20)?.leaseKey)
        assertNull(registry.keyed("ship:sol:npc"))
        assertNull(registry.removeKeyed("ship:sol:npc"))
    }
}
```

- [ ] **Step 2: Verify RED**

Run:

```bash
export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"; export PATH="$JAVA_HOME/bin:$PATH"; ./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :audio-openal:test --tests '*LoopRegistryTest*' --console=plain
```

Expected: compilation FAIL because `LoopRegistry` is absent.

- [ ] **Step 3: Implement the small pure registry**

Create `LoopRegistry.kt`:

```kotlin
package org.oncraft.audio.openal

class LoopRegistry {
    data class Entry(val soundId: String, val leaseKey: Long)

    private val globals = LinkedHashMap<String, Entry>()
    private val keyed = LinkedHashMap<String, Entry>()

    fun global(soundId: String): Entry? = globals[soundId]
    fun keyed(key: String): Entry? = keyed[key]

    fun putGlobal(soundId: String, leaseKey: Long) {
        globals[soundId] = Entry(soundId, leaseKey)
    }

    fun putKeyed(key: String, soundId: String, leaseKey: Long) {
        keyed[key] = Entry(soundId, leaseKey)
    }

    fun removeGlobal(soundId: String, leaseKey: Long): Entry? {
        val entry = globals[soundId] ?: return null
        if (entry.leaseKey != leaseKey) return null
        globals.remove(soundId)
        return entry
    }

    fun removeKeyed(key: String): Entry? = keyed.remove(key)

    fun removeLease(leaseKey: Long): Entry? {
        val globalEntry = globals.entries.firstOrNull { it.value.leaseKey == leaseKey }
        if (globalEntry != null) {
            globals.remove(globalEntry.key)
            return globalEntry.value
        }
        val keyedEntry = keyed.entries.firstOrNull { it.value.leaseKey == leaseKey }
        if (keyedEntry != null) {
            keyed.remove(keyedEntry.key)
            return keyedEntry.value
        }
        return null
    }
}
```

- [ ] **Step 4: Wire commands and native execution**

Add these `Command` variants to `OpenAlBackend`:

```kotlin
data class PlayLoopAt(val key: String, val soundId: String, val position: AudioPosition) : Command
data class SetLoopPosition(val key: String, val position: AudioPosition) : Command
data class StopLoopAt(val key: String) : Command
```

Replace the `loops` field with `private val loops = LoopRegistry()`. Add public overrides that only call `submit`:

```kotlin
override fun playLoopAt(key: String, soundId: String, position: AudioPosition) =
    submit(Command.PlayLoopAt(key, soundId, position))
override fun setLoopPosition(key: String, position: AudioPosition) =
    submit(Command.SetLoopPosition(key, position))
override fun stopLoopAt(key: String) = submit(Command.StopLoopAt(key))
```

Handle the commands in `execute`:

```kotlin
is Command.PlayLoopAt -> startKeyedLoop(command.key, command.soundId, command.position)
is Command.SetLoopPosition -> setKeyedLoopPosition(command.key, command.position)
Command.StopAllLoops -> activeSources.values
    .filter { it.lease.kind == SourceKind.LOOP }
    .map { it.lease }
    .forEach(::removeSource)
is Command.StopLoopAt -> loops.removeKeyed(command.key)?.let { entry ->
    activeSources[entry.leaseKey]?.let { removeSource(it.lease) }
}
```

Change `startBufferedSource` to return `SourceLease?`: return the acquired lease after `alSourcePlay`, return `null` on rejection, and remove its current internal loop registration. Use these loop methods:

```kotlin
private fun startLoop(id: String) {
    if (loops.global(id) != null) return
    val lease = startBufferedSource(id, SourceKind.LOOP, position = null, looping = true) ?: return
    loops.putGlobal(id, lease.key)
}

private fun startKeyedLoop(key: String, soundId: String, position: AudioPosition) {
    val previous = loops.keyed(key)
    if (previous?.soundId == soundId) return
    previous?.let { entry -> activeSources[entry.leaseKey]?.let { removeSource(it.lease) } }
    val lease = startBufferedSource(soundId, SourceKind.LOOP, position, looping = true) ?: return
    loops.putKeyed(key, soundId, lease.key)
}

private fun stopLoopOnAudioThread(id: String) {
    val global = loops.global(id) ?: return
    activeSources[global.leaseKey]?.let { removeSource(it.lease) }
}

private fun setKeyedLoopPosition(key: String, position: AudioPosition) {
    val entry = loops.keyed(key) ?: return
    val source = activeSources[entry.leaseKey] ?: return
    AL10.alSource3f(source.lease.sourceId, AL10.AL_POSITION, position.x, position.y, position.z)
}
```

In `removeSource`, replace the old map removal with `loops.removeLease(lease.key)`. Keep the existing source stop/delete, buffer release, and pool release order.

- [ ] **Step 5: Verify registry and existing backend tests**

Run:

```bash
export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"; export PATH="$JAVA_HOME/bin:$PATH"; ./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :audio-engine:test :audio-openal:test --console=plain
```

Expected: `BUILD SUCCESSFUL`; no OpenAL device is opened.

- [ ] **Step 6: Commit the backend implementation**

```bash
git add -- audio-openal/src/main/kotlin/org/oncraft/audio/openal/LoopRegistry.kt audio-openal/src/main/kotlin/org/oncraft/audio/openal/OpenAlBackend.kt audio-openal/src/test/kotlin/org/oncraft/audio/openal/LoopRegistryTest.kt
git commit -m "feat: manage keyed loops on OpenAL thread" -- audio-openal/src/main/kotlin/org/oncraft/audio/openal/LoopRegistry.kt audio-openal/src/main/kotlin/org/oncraft/audio/openal/OpenAlBackend.kt audio-openal/src/test/kotlin/org/oncraft/audio/openal/LoopRegistryTest.kt
```

---

### Task 4: Add bounded authoritative engine audio

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/SpatialAudioCoordinates.kt`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/EngineAudioScene.kt`
- Create: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/EngineAudioSceneTest.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/SpatialAudioListener.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt`

**Interfaces:**
- Consumes: Task 2 keyed loop API and `RenderSnapshot.ships`.
- Produces: `SpatialAudioCoordinates.position(RenderPoint)` and `EngineAudioScene.update(RenderSnapshot)`.

- [ ] **Step 1: Write failing scene tests**

Create `EngineAudioSceneTest.kt` with a recording fake and these tests:

```kotlin
package org.oncraft.render.lwjgl

import org.oncraft.audio.AudioPosition
import org.oncraft.render.api.RenderLocation
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EngineAudioSceneTest {
    private data class Start(val key: String, val soundId: String, val position: AudioPosition)

    private val starts = mutableListOf<Start>()
    private val moves = mutableListOf<Pair<String, AudioPosition>>()
    private val stops = mutableListOf<String>()
    private val scene = EngineAudioScene(
        playLoopAt = { key, soundId, position -> starts += Start(key, soundId, position) },
        setLoopPosition = { key, position -> moves += key to position },
        stopLoopAt = { stops += it },
    )

    @Test
    fun `player has priority and only seven nearest moving npcs start`() {
        val npcs = (1..10).map { index ->
            ship("npc$index", x = index * 10f, speed = 1.0)
        } + ship("stopped", x = 1f, speed = 0.0)

        scene.update(snapshot(npcs + ship("player", player = true, speed = 1.0)))

        assertEquals(8, starts.size)
        assertEquals("ship:sol:player", starts.first().key)
        assertEquals((1..7).map { "ship:sol:npc$it" }, starts.drop(1).map { it.key })
        assertTrue(starts.all { it.soundId == "audio/combat/engine.wav" })
    }

    @Test
    fun `selected ship moves without restart and stale loops stop outside space`() {
        val player = ship("player", player = true, x = 100f, y = 50f, speed = 1.0)
        scene.update(snapshot(listOf(player)))
        scene.update(snapshot(listOf(player.copy(position = RenderPoint(200f, 100f)))))

        assertEquals(1, starts.size)
        assertEquals(AudioPosition(10f, 0f, -5f), starts.single().position)
        assertEquals("ship:sol:player" to AudioPosition(20f, 0f, -10f), moves.single())

        scene.update(snapshot(listOf(player), kind = RenderLocationKind.PLANET))
        assertEquals(listOf("ship:sol:player"), stops)
    }

    private fun snapshot(
        ships: List<RenderShip>,
        kind: RenderLocationKind = RenderLocationKind.SPACE,
    ) = RenderSnapshot(
        sequence = 1,
        tick = 1,
        systemId = "sol",
        worldPhase = RenderWorldPhase.PLANNING,
        ships = ships,
        bodies = emptyList(),
        location = RenderLocation(kind = kind, systemId = "sol"),
    )

    private fun ship(
        id: String,
        player: Boolean = false,
        x: Float = 0f,
        y: Float = 0f,
        speed: Double,
    ) = RenderShip(
        id = id,
        player = player,
        position = RenderPoint(x, y),
        heading = 0.0,
        speed = speed,
        hullHp = 100,
        maxHullHp = 100,
        shieldHp = 0,
        maxShieldHp = 0,
        modelId = "scout",
    )
}
```

Insert this test inside `EngineAudioSceneTest` before the fixture helpers:

```kotlin
@Test
fun `equidistant npcs use stable id ordering`() {
    scene.update(
        snapshot(
            listOf(
                ship("npc-b", x = 10f, speed = 1.0),
                ship("npc-a", x = -10f, speed = 1.0),
                ship("player", player = true, speed = 1.0),
            ),
        ),
    )

    assertEquals(
        listOf("ship:sol:player", "ship:sol:npc-a", "ship:sol:npc-b"),
        starts.map { it.key },
    )
}
```

- [ ] **Step 2: Verify RED**

Run:

```bash
export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"; export PATH="$JAVA_HOME/bin:$PATH"; ./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:test --tests '*EngineAudioSceneTest*' --console=plain
```

Expected: compilation FAIL because scene and coordinate mapper are absent.

- [ ] **Step 3: Implement coordinate mapping and selection**

Create `SpatialAudioCoordinates.kt`:

```kotlin
package org.oncraft.render.lwjgl

import org.oncraft.audio.AudioPosition
import org.oncraft.render.api.RenderPoint

internal object SpatialAudioCoordinates {
    fun position(point: RenderPoint) = AudioPosition(
        point.x / SceneGeometry.WORLD_SCALE,
        0f,
        negate(point.y) / SceneGeometry.WORLD_SCALE,
    )

    fun negate(value: Float): Float = if (value == 0f) 0f else -value
}
```

Create `EngineAudioScene.kt`:

```kotlin
package org.oncraft.render.lwjgl

import org.oncraft.audio.AudioEngine
import org.oncraft.audio.AudioPosition
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot

internal class EngineAudioScene(
    private val playLoopAt: (String, String, AudioPosition) -> Unit = AudioEngine::playLoopAt,
    private val setLoopPosition: (String, AudioPosition) -> Unit = AudioEngine::setLoopPosition,
    private val stopLoopAt: (String) -> Unit = AudioEngine::stopLoopAt,
) {
    private var active = emptyMap<String, String>()

    fun update(snapshot: RenderSnapshot) {
        val player = snapshot.ships.firstOrNull { it.player }
        val selected = if (snapshot.location.kind == RenderLocationKind.SPACE && player != null) {
            val npcs = snapshot.ships.asSequence()
                .filter { !it.player && it.speed > 0.0 }
                .sortedWith(compareBy<RenderShip> { distanceSquared(player, it) }.thenBy { it.id })
                .take(MAX_NPC_LOOPS)
            (listOf(player).filter { it.speed > 0.0 } + npcs).associate { ship ->
                val key = "ship:${snapshot.systemId}:${ship.id}"
                key to ship
            }
        } else {
            emptyMap()
        }

        (active.keys - selected.keys).forEach(stopLoopAt)
        selected.forEach { (key, ship) ->
            val position = SpatialAudioCoordinates.position(ship.position)
            if (active.containsKey(key)) setLoopPosition(key, position)
            else playLoopAt(key, ENGINE_SOUND_ID, position)
        }
        active = selected.mapValues { it.value.id }
    }

    private fun distanceSquared(player: RenderShip, other: RenderShip): Double {
        val dx = (other.position.x - player.position.x).toDouble()
        val dy = (other.position.y - player.position.y).toDouble()
        return dx * dx + dy * dy
    }

    private companion object {
        const val MAX_NPC_LOOPS = 7
        const val ENGINE_SOUND_ID = "audio/combat/engine.wav"
    }
}
```

Use `SpatialAudioCoordinates.position(player.position)` and `SpatialAudioCoordinates.negate` in `SpatialAudioListener` to keep one mapping. Instantiate `EngineAudioScene` in `LwjglMain` and call `engineAudioScene.update(it)` immediately after `spatialAudioListener.update(it)` and before interpolation.

- [ ] **Step 4: Verify GREEN and existing listener tests**

Run:

```bash
export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"; export PATH="$JAVA_HOME/bin:$PATH"; ./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:test --console=plain
```

Expected: `BUILD SUCCESSFUL`, including all existing `SpatialAudioListenerTest` tests.

- [ ] **Step 5: Commit engine spatialization**

```bash
git add -- render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/SpatialAudioCoordinates.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/SpatialAudioListener.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/EngineAudioScene.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/EngineAudioSceneTest.kt
git commit -m "feat: spatialize nearby ship engines" -- render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/SpatialAudioCoordinates.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/SpatialAudioListener.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/EngineAudioScene.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/EngineAudioSceneTest.kt
```

---

### Task 5: Schedule spatial combat cues without duplicates

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/CombatAudioTimeline.kt`
- Create: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/CombatAudioTimelineTest.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt`

**Interfaces:**
- Consumes: existing `RenderCombat.lastShots`, `RenderShot`, `SpatialAudioCoordinates`, and `AudioEngine.playAt`.
- Produces: `CombatAudioTimeline.offer(snapshot, nowNanos)` and `sample(nowNanos)`; sound IDs laser, hit, and explosion.

- [ ] **Step 1: Write failing timing, coordinate, deduplication, and destruction tests**

Create `CombatAudioTimelineTest.kt` with a fake `playAt` recorder. Use `tickNanos = 100`, a planning snapshot with target `hullHp = 10`, then a resolving snapshot whose target has `hullHp = 0` and one shot with `delayTicks = 5`. Verify this exact sequence:

```kotlin
@Test
fun `laser hit and one explosion follow visual timing and authoritative positions`() {
    val calls = mutableListOf<Pair<String, AudioPosition>>()
    val timeline = CombatAudioTimeline(tickNanos = 100, playAt = { id, position -> calls += id to position })
    timeline.offer(snapshot(sequence = 1, hullHp = 10), nowNanos = 0)
    timeline.sample(499)
    assertTrue(calls.isEmpty())
    timeline.offer(snapshot(sequence = 2, hullHp = 0, elapsed = 5, shots = listOf(shot())), nowNanos = 500)

    timeline.sample(500)
    assertEquals(listOf("audio/combat/laser.wav" to AudioPosition(1f, 0f, -2f)), calls)

    timeline.sample(1299)
    assertEquals(1, calls.size)
    timeline.sample(1300)
    assertEquals(
        listOf(
            "audio/combat/laser.wav" to AudioPosition(1f, 0f, -2f),
            "audio/combat/hit.wav" to AudioPosition(3f, 0f, -4f),
            "audio/combat/explosion.wav" to AudioPosition(3f, 0f, -4f),
        ),
        calls,
    )

    timeline.offer(snapshot(sequence = 3, hullHp = 0, elapsed = 5, shots = listOf(shot())), nowNanos = 1400)
    timeline.sample(1400)
    assertEquals(3, calls.size)
}
```

Insert these tests in the same class; each creates its own timeline and call recorder as in the first test:

```kotlin
@Test
fun `zero damage has no hit`() {
    val calls = mutableListOf<Pair<String, AudioPosition>>()
    val timeline = CombatAudioTimeline(100) { id, position -> calls += id to position }
    timeline.offer(snapshot(1, hullHp = 10), 0)
    timeline.offer(snapshot(2, hullHp = 10, elapsed = 5, shots = listOf(shot().copy(damage = 0))), 500)

    timeline.sample(1300)

    assertEquals(listOf("audio/combat/laser.wav"), calls.map { it.first })
}

@Test
fun `simultaneous lethal shots produce one explosion`() {
    val calls = mutableListOf<Pair<String, AudioPosition>>()
    val timeline = CombatAudioTimeline(100) { id, position -> calls += id to position }
    timeline.offer(snapshot(1, hullHp = 10), 0)
    timeline.offer(snapshot(2, hullHp = 0, elapsed = 5, shots = listOf(shot(0), shot(1))), 500)

    timeline.sample(1300)

    assertEquals(2, calls.count { it.first == "audio/combat/laser.wav" })
    assertEquals(2, calls.count { it.first == "audio/combat/hit.wav" })
    assertEquals(1, calls.count { it.first == "audio/combat/explosion.wav" })
}

@Test
fun `initially dead target and stale sequence do not invent events`() {
    val calls = mutableListOf<Pair<String, AudioPosition>>()
    val timeline = CombatAudioTimeline(100) { id, position -> calls += id to position }
    timeline.offer(snapshot(2, hullHp = 0), 0)
    timeline.offer(snapshot(1, hullHp = 0, elapsed = 5, shots = listOf(shot())), 500)
    timeline.sample(1300)
    assertTrue(calls.isEmpty())

    timeline.offer(snapshot(3, hullHp = 0, elapsed = 5, shots = listOf(shot())), 1400)
    timeline.sample(2200)
    assertEquals(listOf("audio/combat/laser.wav", "audio/combat/hit.wav"), calls.map { it.first })
}

@Test
fun `leaving space clears pending cues`() {
    val calls = mutableListOf<Pair<String, AudioPosition>>()
    val timeline = CombatAudioTimeline(100) { id, position -> calls += id to position }
    timeline.offer(snapshot(1, hullHp = 10), 0)
    timeline.offer(snapshot(2, hullHp = 0, elapsed = 5, shots = listOf(shot())), 500)
    timeline.offer(snapshot(3, hullHp = 0, kind = RenderLocationKind.PLANET), 600)

    timeline.sample(1300)

    assertTrue(calls.isEmpty())
}
```

Use these fixtures:

```kotlin
private fun shot(volleyIndex: Int = 0) = RenderShot(
    shooterId = "player",
    targetId = "npc",
    from = RenderPoint(10f, 20f),
    to = RenderPoint(30f, 40f),
    damage = 10,
    moduleId = "laser_mk1",
    slotIndex = 0,
    damageType = "LASER",
    volleyIndex = volleyIndex,
    delayTicks = 5,
)

private fun snapshot(
    sequence: Long,
    hullHp: Int,
    elapsed: Int = 0,
    shots: List<RenderShot> = emptyList(),
    kind: RenderLocationKind = RenderLocationKind.SPACE,
) = RenderSnapshot(
    sequence = sequence,
    tick = sequence,
    systemId = "sol",
    worldPhase = if (shots.isEmpty()) RenderWorldPhase.PLANNING else RenderWorldPhase.RESOLVING,
    ships = listOf(
        RenderShip("npc", false, RenderPoint(30f, 40f), 0.0, 0.0, hullHp, 100, 0, 0, "scout"),
    ),
    bodies = emptyList(),
    combat = RenderCombat(1, 100, 100 - elapsed, null, lastShots = shots),
    location = RenderLocation(kind = kind, systemId = "sol"),
)
```

- [ ] **Step 2: Verify RED**

Run:

```bash
export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"; export PATH="$JAVA_HOME/bin:$PATH"; ./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:test --tests '*CombatAudioTimelineTest*' --console=plain
```

Expected: compilation FAIL because `CombatAudioTimeline` is absent.

- [ ] **Step 3: Implement the timeline**

Create `CombatAudioTimeline.kt` with this complete state model and behavior:

```kotlin
package org.oncraft.render.lwjgl

import org.oncraft.audio.AudioEngine
import org.oncraft.audio.AudioPosition
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderShot
import org.oncraft.render.api.RenderSnapshot

internal class CombatAudioTimeline(
    private val tickNanos: Long = 33_333_333L,
    private val playAt: (String, AudioPosition) -> Unit = AudioEngine::playAt,
) {
    private data class ShotKey(val systemId: String, val turn: Int, val volley: Int)
    private data class State(
        val shot: RenderShot,
        val elapsedAtReceipt: Int,
        val receivedAt: Long,
        val explosion: Boolean,
        var fired: Boolean = false,
        var impacted: Boolean = false,
    )

    private var current: RenderSnapshot? = null
    private var states = emptyMap<ShotKey, State>()
    private val explodedTargets = mutableSetOf<String>()

    fun offer(snapshot: RenderSnapshot, nowNanos: Long) {
        val old = current
        if (old != null && old.systemId == snapshot.systemId && snapshot.sequence <= old.sequence) return
        if (snapshot.location.kind != RenderLocationKind.SPACE) {
            current = null
            states = emptyMap()
            explodedTargets.clear()
            return
        }
        if (old?.systemId != snapshot.systemId) {
            states = emptyMap()
            explodedTargets.clear()
        }

        val previousHull = old
            ?.takeIf { it.systemId == snapshot.systemId }
            ?.ships
            ?.associate { it.id to it.hullHp }
            .orEmpty()
        val destroyed = snapshot.ships.filter { ship ->
            previousHull[ship.id]?.let { it > 0 } == true && ship.hullHp <= 0
        }.mapTo(mutableSetOf()) { it.id }
        val combat = snapshot.combat
        val elapsed = combat?.let { (it.resolutionTicksTotal - it.tickRemaining).coerceAtLeast(0) } ?: 0
        states = combat?.lastShots.orEmpty()
            .sortedWith(compareBy<RenderShot> { it.delayTicks }.thenBy { it.volleyIndex })
            .associate { shot ->
                val key = ShotKey(snapshot.systemId, combat!!.turnNumber, shot.volleyIndex)
                val previous = states[key]
                val isNew = previous == null
                val explosion = previous?.explosion == true ||
                    (isNew && shot.targetId in destroyed && explodedTargets.add(shot.targetId))
                val state = if (previous != null && previous.elapsedAtReceipt == elapsed) {
                    previous.copy(shot = shot, explosion = explosion)
                } else {
                    State(shot, elapsed, nowNanos, explosion, previous?.fired == true, previous?.impacted == true)
                }
                key to state
            }
        current = snapshot
    }

    fun sample(nowNanos: Long) {
        states.values.sortedWith(compareBy<State> { it.shot.delayTicks }.thenBy { it.shot.volleyIndex })
            .forEach { state ->
                val fraction = ((nowNanos - state.receivedAt).toDouble() / tickNanos).coerceAtLeast(0.0)
                val age = state.elapsedAtReceipt - state.shot.delayTicks + fraction
                if (!state.fired && age >= 0.0) {
                    playAt(LASER, SpatialAudioCoordinates.position(state.shot.from))
                    state.fired = true
                }
                if (!state.impacted && age >= IMPACT_TICKS) {
                    if (state.shot.damage > 0) {
                        playAt(HIT, SpatialAudioCoordinates.position(state.shot.to))
                    }
                    if (state.explosion) {
                        playAt(EXPLOSION, SpatialAudioCoordinates.position(state.shot.to))
                    }
                    state.impacted = true
                }
            }
    }

    private companion object {
        const val IMPACT_TICKS = 8.0
        const val LASER = "audio/combat/laser.wav"
        const val HIT = "audio/combat/hit.wav"
        const val EXPLOSION = "audio/combat/explosion.wav"
    }
}
```

Instantiate the timeline in `LwjglMain`. Call `combatAudioTimeline.offer(it, now)` beside `volleyTimeline.offer(it, now)` for each consumed snapshot and `combatAudioTimeline.sample(System.nanoTime())` once per render iteration. Use the same loop's current `now` for both offer and sample to keep cue timing deterministic relative to the frame.

- [ ] **Step 4: Verify GREEN and the whole render module**

Run:

```bash
export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"; export PATH="$JAVA_HOME/bin:$PATH"; ./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :render-lwjgl:test --console=plain
```

Expected: `BUILD SUCCESSFUL`, all new and existing render tests PASS.

- [ ] **Step 5: Commit combat spatialization**

```bash
git add -- render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/CombatAudioTimeline.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/CombatAudioTimelineTest.kt
git commit -m "feat: spatialize combat shots and destruction" -- render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/CombatAudioTimeline.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/CombatAudioTimelineTest.kt
```

---

### Task 6: Update the audio documentation and run final verification

**Files:**
- Modify: `docs/TD-audio-design.md`
- Modify: `docs/superpowers/specs/2026-10-31-openal-audio-backend-design.md`

**Interfaces:**
- Consumes: working implementation from Tasks 1–5.
- Produces: documentation matching keyed loops, generated assets, eight-engine bound, and module-break limitation.

- [ ] **Step 1: Update public API and behavior documentation**

Add these exact methods to the API listing in `TD-audio-design.md`:

```kotlin
AudioEngine.playLoopAt(key, soundId, position)
AudioEngine.setLoopPosition(key, position)
AudioEngine.stopLoopAt(key)
```

Document that keyed loops are non-blocking and native-handle-free, engine audio includes the moving player plus seven nearest moving NPCs, combat cues use authoritative `from`/`to`, five generated mono WAV assets replaced the main effects, and `module_break.wav` is intentionally not triggered by `enabled`. Update the older OpenAL design document with a short implementation-status section pointing to the new spec rather than rewriting its historical decisions.

- [ ] **Step 2: Run targeted verification**

```bash
export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"; export PATH="$JAVA_HOME/bin:$PATH"; ./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process :audio-engine:test :audio-openal:test :render-lwjgl:test --console=plain
```

Expected: `BUILD SUCCESSFUL` without opening audio or graphics devices.

- [ ] **Step 3: Run the full sequential suite**

```bash
export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"; export PATH="$JAVA_HOME/bin:$PATH"; ./gradlew.bat --no-daemon -Dorg.gradle.parallel=false -Dkotlin.compiler.execution.strategy=in-process test --continue --console=plain
```

Expected: `BUILD SUCCESSFUL`. If an unrelated working-tree change fails, report it separately and do not revert or stage it. On a Windows file lock, wait for the other process to release it and retry; do not kill processes or delete locked files.

- [ ] **Step 4: Commit documentation and inspect the exact delivery set**

```bash
git add -- docs/TD-audio-design.md docs/superpowers/specs/2026-10-31-openal-audio-backend-design.md
git commit -m "docs: record world spatial audio" -- docs/TD-audio-design.md docs/superpowers/specs/2026-10-31-openal-audio-backend-design.md
git status --short --branch
git log --oneline origin/main..HEAD
```

Expected: only the intended commits are ahead; unrelated working-tree edits remain uncommitted and unchanged.

- [ ] **Step 5: Push and verify synchronization**

```bash
git push origin main
git rev-parse HEAD origin/main
git status --short --branch
```

Expected: push succeeds, both hashes match, and no intended file remains uncommitted.
