# Render Location State Machine Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Собрать pending landing, completion reservation и invalidation в одной location state machine, а длительность посадки — в одном контракте без изменения wire-протокола.

**Architecture:** `RenderLandingTiming` в `:render-api` задаёт общие 90 тиков и вычисления readiness/progress для bridge и LWJGL. `LocationStateMachine` в `:render-bridge` владеет pending landing и completion reservations; монотонная `revision` заменяет отдельный invalidation-флаг и сравнение nullable-состояний в `BridgeRuntime`. `CommandGate` остаётся границей потоков и сериализации всех обращений к state machine.

**Tech Stack:** Kotlin, coroutines, Gradle, JUnit 5, существующие Jackson JSON Lines/TCP и LWJGL.

## Global Constraints

- Работать только в `oncraft-render-interaction`; `:ui-desktop` не менять.
- `RENDER_SCHEMA_VERSION = 1`, существующие DTO и wire-протокол не менять.
- Сохранить отмену pending при submit `COMPLETE_LANDING`, включая ранний, resolving, mismatched и domain-rejected complete.
- Дубликат completed/pending команды не должен отменять новую посадку.
- ACK предшествует связанному snapshot; reconnect получает актуальный pending.
- Покрытие `:render-api` / `:render-bridge` / `:render-lwjgl`: LINE >= 80%, BRANCH >= 75%.
- Не выполнять commit, push или GitHub issue без отдельной просьбы пользователя.
- JDK 17: `C:\Users\User\.jdks\ms-17.0.20.1`.

---

### Task 1: Единый landing timing

**Files:**
- Create: `render-api/src/main/kotlin/org/oncraft/render/api/RenderLandingTiming.kt`
- Create: `render-api/src/test/kotlin/org/oncraft/render/api/RenderLandingTimingTest.kt`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/CommandGate.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LocationInputController.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LocationPresentation.kt`

**Interfaces:**
- Consumes: существующие `RenderLanding.requestTick` и `RenderSnapshot.tick`.
- Produces: `RenderLandingTiming.DURATION_TICKS`, `isReady(tick, requestTick)`, `progressTicks(tick, requestTick)`.

- [x] **Step 1: Добавить failing contract test**

```kotlin
package org.oncraft.render.api

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RenderLandingTimingTest {
    @Test
    fun `readiness and progress share the ninety tick boundary`() {
        assertEquals(90L, RenderLandingTiming.DURATION_TICKS)
        assertFalse(RenderLandingTiming.isReady(tick = 99, requestTick = 10))
        assertTrue(RenderLandingTiming.isReady(tick = 100, requestTick = 10))
        assertEquals(45, RenderLandingTiming.progressTicks(tick = 145, requestTick = 100))
        assertEquals(90, RenderLandingTiming.progressTicks(tick = 500, requestTick = 100))
    }
}
```

- [x] **Step 2: Подтвердить RED**

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-api:test --tests "org.oncraft.render.api.RenderLandingTimingTest"
```

Expected: FAIL компиляции, `RenderLandingTiming` отсутствует.

- [x] **Step 3: Реализовать общий timing и заменить три локальных LANDING_TICKS**

```kotlin
package org.oncraft.render.api

object RenderLandingTiming {
    const val DURATION_TICKS: Long = 90L

    fun isReady(tick: Long, requestTick: Long): Boolean =
        tick - requestTick >= DURATION_TICKS

    fun progressTicks(tick: Long, requestTick: Long): Int =
        minOf(DURATION_TICKS, tick - requestTick).toInt()
}
```

В `CommandGate` readiness проверять через `!RenderLandingTiming.isReady(session.gameTime.tick, completionLanding.requestTick)`. В `LocationInputController` использовать тот же `isReady`; в `LocationPresentation` — `progressTicks` и `DURATION_TICKS`. Локальные companion constants удалить, арифметику и отображаемое `90` не менять семантически.

- [x] **Step 4: Проверить timing и существующие границы**

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-api:test :render-bridge:test --tests "org.oncraft.render.bridge.CommandGateTest" :render-lwjgl:test --tests "org.oncraft.render.lwjgl.LocationInputControllerTest" --tests "org.oncraft.render.lwjgl.LocationPresentationTest"
```

Expected: BUILD SUCCESSFUL; тики 89/90 и title `Landing 45/90` сохранены.

### Task 2: LocationStateMachine и revision-based invalidation

**Files:**
- Create: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/LocationStateMachine.kt`
- Create: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/LocationStateMachineTest.kt`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/CommandGate.kt`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/BridgeRuntime.kt`

**Interfaces:**
- Consumes: `PendingLanding(targetId, requestTick)` и существующий `CommandGate.lock`.
- Produces: `LocationStateMachine.pendingLanding`, `revision`, `startLanding`, `reserveCompletion`, `takeCompletion`, `releaseCompletion`; `CommandGate.locationRevision()`.

- [x] **Step 1: Добавить failing state machine tests**

```kotlin
package org.oncraft.render.bridge

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LocationStateMachineTest {
    @Test
    fun `completion reservation invalidates pending once and retains landing data`() {
        val location = LocationStateMachine()
        location.startLanding("earth", 7)

        location.reserveCompletion("complete")

        assertEquals(2, location.revision)
        assertNull(location.pendingLanding)
        assertEquals(PendingLanding("earth", 7), location.takeCompletion("complete"))
        assertNull(location.takeCompletion("complete"))
    }

    @Test
    fun `stale completion release cannot invalidate replacement request`() {
        val location = LocationStateMachine()
        location.startLanding("earth", 7)
        location.reserveCompletion("old")
        location.startLanding("moon", 9)

        location.releaseCompletion("old")

        assertEquals(3, location.revision)
        assertEquals(PendingLanding("moon", 9), location.pendingLanding)
    }
}
```

- [x] **Step 2: Подтвердить RED**

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-bridge:test --tests "org.oncraft.render.bridge.LocationStateMachineTest"
```

Expected: FAIL компиляции, `LocationStateMachine` отсутствует.

- [x] **Step 3: Реализовать единого владельца landing state**

```kotlin
package org.oncraft.render.bridge

internal class LocationStateMachine {
    private val completions = mutableMapOf<String, PendingLanding?>()

    var pendingLanding: PendingLanding? = null
        private set

    var revision: Long = 0
        private set

    fun startLanding(targetId: String, requestTick: Long) {
        pendingLanding = PendingLanding(targetId, requestTick)
        revision++
    }

    fun reserveCompletion(commandId: String) {
        val requested = pendingLanding
        completions[commandId] = requested
        if (requested != null) {
            pendingLanding = null
            revision++
        }
    }

    fun takeCompletion(commandId: String): PendingLanding? = completions.remove(commandId)

    fun releaseCompletion(commandId: String) {
        completions -= commandId
    }
}
```

В `CommandGate` удалить `completionLandings`, `landing` и `landingInvalidated`; добавить `private val locationState = LocationStateMachine()`. Все вызовы оставить под существующим `lock`:

```kotlin
fun pendingLanding(): PendingLanding? = synchronized(lock) { locationState.pendingLanding }
internal fun locationRevision(): Long = synchronized(lock) { locationState.revision }
```

При submit complete вызывать `reserveCompletion`; при structural rejection сразу `releaseCompletion`. При accepted request вызывать `startLanding`; при drain complete — `takeCompletion`. В `finally` и terminal eviction вызывать `releaseCompletion`. Проверку `LANDING_IN_PROGRESS` выполнять через `locationState.pendingLanding != null`.

В `BridgeRuntime` хранить ревизию последнего опубликованного snapshot. Локальное сравнение «до/после drain» недопустимо: complete отменяет pending уже на network-submit, до начала drain.

```kotlin
private var publishedLocationRevision = gate.locationRevision()

// В publishSnapshot(), после server.publish(...):
publishedLocationRevision = gate.locationRevision()

// В drainCommands(), после отправки ACK:
val pendingChanged = publishedLocationRevision != gate.locationRevision()
```

Метод `consumeLandingInvalidation` и сравнение pending-before/after удалить. Порядок ACK, refresh и publish не менять. Существующий `structurally rejected complete invalidates once` обязан подтвердить, что submit-time invalidation публикуется ровно один раз.

- [x] **Step 4: Проверить весь bridge и внешние location-контракты**

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-bridge:test
```

Expected: BUILD SUCCESSFUL; structural rejection invalidates once, duplicate не отменяет новый request, reconnect и ACK-before-snapshot проходят.

### Task 3: Полная проверка и roadmap

**Files:**
- Modify: `docs/superpowers/plans/2026-11-01-render-interaction-architecture.md`
- Modify: `docs/superpowers/plans/2026-11-01-render-location-state-machine.md`

- [x] **Step 1: Запустить все связанные тесты и coverage**

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :slices-session:test :render-api:test :render-bridge:test :render-lwjgl:test
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-api:jacocoTestCoverageVerification :render-bridge:jacocoTestCoverageVerification :render-lwjgl:jacocoTestCoverageVerification
```

Expected: BUILD SUCCESSFUL; нулевые failures/errors; LINE >= 80%, BRANCH >= 75%.

- [x] **Step 2: Проверить diff и отметить milestone 4**

```bash
git diff --check
git status --short
git diff -- render-api/src/main/kotlin/org/oncraft/render/api/RenderContract.kt ui-desktop
```

Expected: нет изменений DTO, schema version и `:ui-desktop`; нет whitespace errors. Отметить milestone 4 выполненным, ветку и worktree сохранить без коммита.
