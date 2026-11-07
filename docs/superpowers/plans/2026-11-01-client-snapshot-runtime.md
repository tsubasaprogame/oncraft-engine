# Client Snapshot Runtime Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Объединить freshness, coalescing и fan-out клиентских snapshot в одной headless-границе, не меняя wire-протокол, интерполяцию и тайминги эффектов.

**Architecture:** `ClientSnapshotRuntime` принимает проверенные по схеме snapshot из reader-потока через `accept`, хранит только newest/latest и отдаёт один `ClientSnapshotFrame` на render-потоке через `advance`. Существующие интерполятор, timelines и аудиосцены остаются concrete-зависимостями; их повторные sequence-проверки удаляются после переноса соответствующих тестов на новую границу.

**Tech Stack:** Kotlin, Java `AtomicReference`, JUnit 5, Gradle, LWJGL, существующий `AudioEngine` с recording-лямбдами в тестах.

## Global Constraints

- Работать только в `:render-lwjgl`; DTO, `RENDER_SCHEMA_VERSION` и JSON Lines/TCP-протокол не менять.
- `accept(RenderSnapshot): Boolean` вызывается только из reader-потока `RenderClient`; `advance(Long): ClientSnapshotFrame` — только из render-потока.
- Сохранить текущий порядок: listener → engine → module break → interpolator → visual volley → combat audio offer; затем combat audio sample и frame/volley sample.
- `receivedAt` по-прежнему равен `nowNanos` render-кадра, который первым обработал snapshot, а не моменту чтения сокета.
- Не вводить generic event bus, списки потребителей или новые зависимости.
- Покрытие `:render-lwjgl`: LINE >= 80%, BRANCH >= 75%.
- JDK 17: `C:\Users\User\.jdks\ms-17.0.20.1`.
- Не выполнять commit, push или GitHub issue без отдельной просьбы пользователя.

---

### Task 1: Headless client snapshot boundary

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/ClientSnapshotRuntime.kt`
- Create: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/ClientSnapshotRuntimeTest.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/SnapshotInterpolator.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/VolleyTimeline.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/CombatAudioTimeline.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/ModuleBreakAudioScene.kt`
- Test: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/SnapshotInterpolatorTest.kt`
- Test: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/CombatAudioTimelineTest.kt`
- Test: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/ModuleBreakAudioSceneTest.kt`

**Interfaces:**
- Consumes: существующие `SnapshotInterpolator.offer/sample`, `VolleyTimeline.offer/sample`, `CombatAudioTimeline.offer/sample`, `SpatialAudioListener.update`, `EngineAudioScene.update`, `ModuleBreakAudioScene.update`.
- Produces: `ClientSnapshotRuntime.accept(snapshot: RenderSnapshot): Boolean`, `ClientSnapshotRuntime.advance(nowNanos: Long): ClientSnapshotFrame`, `ClientSnapshotFrame(snapshot: RenderSnapshot?, activeShots: List<ActiveVolleyShot>)`.

- [x] **Step 1: Написать failing boundary-тесты**

Создать `ClientSnapshotRuntimeTest.kt` с шестью сценариями: единый fan-out, stale/repeat rejection, coalescing, новая sequence epoch при смене системы, продолжение visual/combat timing без нового snapshot и пустой первый кадр. Использовать настоящие concrete-классы; все аудиовызовы записывать в `MutableList<String>` через существующие constructor-лямбды.

Ключевые проверки:

```kotlin
@Test
fun `stale and repeated snapshots never reach consumers`() {
    val calls = mutableListOf<String>()
    val runtime = runtime(calls)
    assertTrue(runtime.accept(snapshot(sequence = 2)))
    assertFalse(runtime.accept(snapshot(sequence = 1, broken = true)))
    assertFalse(runtime.accept(snapshot(sequence = 2, broken = true)))

    val frame = runtime.advance(0)

    assertEquals(2, frame.snapshot?.sequence)
    assertEquals(listOf("listener"), calls)
}

@Test
fun `advance coalesces accepted snapshots before fanout`() {
    val calls = mutableListOf<String>()
    val runtime = runtime(calls)
    runtime.accept(snapshot(sequence = 1, x = 1f))
    runtime.accept(snapshot(sequence = 2, x = 2f))

    val frame = runtime.advance(0)

    assertEquals(2f, frame.snapshot?.ships?.single()?.position?.x)
    assertEquals(1, calls.count { it == "listener" })
}

@Test
fun `visual and combat timing continue without another snapshot`() {
    val calls = mutableListOf<String>()
    val runtime = runtime(calls)
    runtime.accept(snapshot(sequence = 1, combat = combatWithShot()))

    val first = runtime.advance(0)
    val later = runtime.advance(800)

    assertEquals(0f, first.activeShots.single().ageTicks)
    assertEquals(1f, later.activeShots.single().ageTicks)
    assertEquals(
        listOf("listener", "audio/combat/laser.wav", "audio/combat/hit.wav"),
        calls,
    )
}
```

Фикстура создаёт player ship и принимает `sequence`, `systemId`, `x`, `speed`, `broken`, `combat`; `runtime(calls)` передаёт `tickNanos = 100` в interpolator/volley/combat и recording-лямбды во все аудиозависимости. `combatWithShot()` содержит один shot с `delayTicks = 5`, `elapsed = 5`, `damage = 10`.

- [x] **Step 2: Убедиться, что новый тест не компилируется**

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-lwjgl:test --tests "org.oncraft.render.lwjgl.ClientSnapshotRuntimeTest"
```

Expected: FAIL с `Unresolved reference 'ClientSnapshotRuntime'`.

- [x] **Step 3: Добавить минимальную реализацию границы**

```kotlin
package org.oncraft.render.lwjgl

import org.oncraft.render.api.RenderSnapshot
import java.util.concurrent.atomic.AtomicReference

internal data class ClientSnapshotFrame(
    val snapshot: RenderSnapshot?,
    val activeShots: List<ActiveVolleyShot>,
)

/** Reader-thread ingress; render-thread-only consumers and sampling. */
internal class ClientSnapshotRuntime(
    private val interpolator: SnapshotInterpolator = SnapshotInterpolator(),
    private val volleyTimeline: VolleyTimeline = VolleyTimeline(),
    private val spatialAudioListener: SpatialAudioListener = SpatialAudioListener(),
    private val engineAudioScene: EngineAudioScene = EngineAudioScene(),
    private val moduleBreakAudioScene: ModuleBreakAudioScene = ModuleBreakAudioScene(),
    private val combatAudioTimeline: CombatAudioTimeline = CombatAudioTimeline(),
) {
    private val latest = AtomicReference<RenderSnapshot?>()
    private var newest: RenderSnapshot? = null

    @Synchronized
    fun accept(snapshot: RenderSnapshot): Boolean {
        val old = newest
        if (old != null && old.systemId == snapshot.systemId && snapshot.sequence <= old.sequence) return false
        newest = snapshot
        latest.set(snapshot)
        return true
    }

    fun advance(nowNanos: Long): ClientSnapshotFrame {
        latest.getAndSet(null)?.let { snapshot ->
            spatialAudioListener.update(snapshot)
            engineAudioScene.update(snapshot)
            moduleBreakAudioScene.update(snapshot)
            interpolator.offer(snapshot, nowNanos)
            volleyTimeline.offer(snapshot, nowNanos)
            combatAudioTimeline.offer(snapshot, nowNanos)
        }
        combatAudioTimeline.sample(nowNanos)
        return ClientSnapshotFrame(
            snapshot = interpolator.sample(nowNanos),
            activeShots = volleyTimeline.sample(nowNanos),
        )
    }
}
```

- [x] **Step 4: Удалить повторные freshness-проверки потребителей**

В `SnapshotInterpolator.offer` удалить только:

```kotlin
if (old != null && old.systemId == snapshot.systemId && snapshot.sequence <= old.sequence) return
```

В `VolleyTimeline.offer` удалить неиспользуемый `old` и ту же проверку. В `CombatAudioTimeline.offer` и `ModuleBreakAudioScene.update` удалить проверку, сохранив `old`: он нужен для system reset, previous hull и previous module state. Не менять никакие вычисления после проверки.

Удалить `SnapshotInterpolatorTest.ignores stale sequence`: его контракт перенесён в boundary test. В `CombatAudioTimelineTest` и `ModuleBreakAudioSceneTest` убрать только stale-вызовы из смешанных сценариев, оставив проверки initially-dead и replacement; переименовать их соответственно в `initially dead target does not invent events` и `initially broken and replacement do not invent a break`.

- [x] **Step 5: Проверить boundary и затронутые unit-тесты**

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-lwjgl:test --tests "org.oncraft.render.lwjgl.ClientSnapshotRuntimeTest" --tests "org.oncraft.render.lwjgl.SnapshotInterpolatorTest" --tests "org.oncraft.render.lwjgl.VolleyTimelineTest" --tests "org.oncraft.render.lwjgl.CombatAudioTimelineTest" --tests "org.oncraft.render.lwjgl.ModuleBreakAudioSceneTest"
```

Expected: BUILD SUCCESSFUL; все шесть boundary-сценариев и сохранённые unit-тесты PASS.

### Task 2: Передать socket handoff в runtime

**Files:**
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/RenderClient.kt`
- Test: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/RenderClientTest.kt`

**Interfaces:**
- Consumes: `ClientSnapshotRuntime.accept(RenderSnapshot): Boolean` как function type, чтобы `RenderClient` не зависел от concrete runtime.
- Produces: `RenderClient(port: Int = 4747, acknowledgementRetention: Int = 1024, snapshotSink: (RenderSnapshot) -> Boolean)`; `consumeLatestSnapshot()` удалён.

- [x] **Step 1: Переписать socket-тесты на sink и получить красную компиляцию**

Во всех тестах передать третий аргумент `snapshotSink`. Удалить проверки freshness/system epoch из `RenderClientTest`: они уже закреплены в `ClientSnapshotRuntimeTest`. Добавить:

```kotlin
@Test
fun `accepted snapshot reaches sink and clears recoverable error`() {
    FakeServer().use { server ->
        val accepted = java.util.concurrent.ConcurrentLinkedQueue<RenderSnapshot>()
        RenderClient(server.port, snapshotSink = { snapshot -> accepted += snapshot; true }).use { client ->
            server.send(RenderProtocolError(code = "LOCATION_REFRESH_FAILED", message = "Unavailable"))
            awaitValue { client.protocolError() }

            server.send(snapshot(sequence = 1))

            val forwarded = awaitValue {
                accepted.peek()?.takeIf { client.protocolError() == null }
            }
            assertEquals(1, forwarded.sequence)
            assertNull(client.protocolError())
        }
    }
}

@Test
fun `rejected snapshot does not clear recoverable error`() {
    FakeServer().use { server ->
        RenderClient(server.port, snapshotSink = { false }).use { client ->
            server.send(RenderProtocolError(code = "INTERACTION_REFRESH_FAILED", message = "Unavailable"))
            awaitValue { client.protocolError() }

            server.send(snapshot(sequence = 1))

            Thread.sleep(100)
            assertEquals("INTERACTION_REFRESH_FAILED", client.protocolError()?.code)
        }
    }
}
```

В ACK-only тестах передавать `snapshotSink = { true }`; shared mutable sink в тестах читать только через `awaitValue` после happens-before на socket/latch, не вводить новый runtime в socket unit tests.

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-lwjgl:compileTestKotlin
```

Expected: FAIL из-за отсутствующего `snapshotSink` и оставшегося старого handoff.

- [x] **Step 2: Упростить RenderClient до socket/schema/ACK responsibility**

Добавить обязательный параметр:

```kotlin
private val snapshotSink: (RenderSnapshot) -> Boolean,
```

Удалить `AtomicReference<RenderSnapshot?> latest`, `@Volatile newest` и `consumeLatestSnapshot()`. Заменить `accept` на:

```kotlin
private fun accept(snapshot: RenderSnapshot) {
    if (snapshot.schemaVersion != RENDER_SCHEMA_VERSION) return
    if (!snapshotSink(snapshot)) return
    when (lastError.get()?.code) {
        "LOCATION_REFRESH_FAILED", "INTERACTION_REFRESH_FAILED" -> lastError.set(null)
    }
}
```

Оставить `AtomicReference` импорт для `lastError`; не менять ACK retention, `send`, `close`, reader thread и schema validation.

- [x] **Step 3: Проверить socket и runtime тесты**

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-lwjgl:test --tests "org.oncraft.render.lwjgl.RenderClientTest" --tests "org.oncraft.render.lwjgl.ClientSnapshotRuntimeTest"
```

Expected: BUILD SUCCESSFUL; accepted/rejected recovery, ACK и runtime PASS.

### Task 3: Подключить единый путь в главном цикле и проверить модуль

**Files:**
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt:46-68`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt:215-235`
- Test: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/ClientSnapshotRuntimeTest.kt`

**Interfaces:**
- Consumes: `ClientSnapshotRuntime.accept/advance`, `ClientSnapshotFrame.snapshot/activeShots`, новый `RenderClient.snapshotSink`.
- Produces: единственный production-путь authoritative snapshot к frame/effects; `LwjglMain` больше не владеет отдельными snapshot consumers.

- [x] **Step 1: Заменить ручную сборку зависимостей**

До создания `RenderClient` создать:

```kotlin
val snapshotRuntime = ClientSnapshotRuntime()
val client = RenderClient(port, snapshotSink = snapshotRuntime::accept)
```

Удалить из `LwjglMain` отдельные `interpolator`, `volleyTimeline`, `spatialAudioListener`, `engineAudioScene`, `moduleBreakAudioScene`, `combatAudioTimeline`. Остальные input controllers и renderer не менять.

- [x] **Step 2: Заменить ручной fan-out одним advance**

В начале цикла оставить `val now = System.nanoTime()`, затем:

```kotlin
val frame = snapshotRuntime.advance(now)
combatInput.dispatchInput(frame.snapshot, renderer::pollEvents)
```

В `combatPresentationForLocation` передать `frame.activeShots` вместо `volleyTimeline.sample(now)`. Удалить старый `consumeLatestSnapshot` блок, отдельный `combatAudioTimeline.sample` и `interpolator.sample`.

- [x] **Step 3: Проверить отсутствие обходных production-путей**

Run:

```bash
git diff --check
```

Expected: без вывода. В `LwjglMain.kt` не должно остаться `consumeLatestSnapshot`, `SnapshotInterpolator`, `VolleyTimeline`, `CombatAudioTimeline`, `ModuleBreakAudioScene`, `EngineAudioScene` или `SpatialAudioListener`; все шесть концепций доступны только через `ClientSnapshotRuntime`.

- [x] **Step 4: Запустить полный набор связанных проверок**

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :slices-session:test :render-api:test :render-bridge:test :render-lwjgl:test :render-api:jacocoTestCoverageVerification :render-bridge:jacocoTestCoverageVerification :render-lwjgl:jacocoTestCoverageVerification
```

Expected: BUILD SUCCESSFUL; нулевые test failures/errors; coverage thresholds соблюдены. Повторно выполнить `git diff --check`, проверить `git status --short --branch` и не сообщать о завершении при любом FAIL.
