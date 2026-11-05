# Render Interaction Architecture Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Сделать interaction/quest-контур нового LWJGL-рендера актуальным, тестируемым на одной границе и готовым к сложным событийным квестам.

**Architecture:** Сначала восстановить проверяемую базу и закрыть потерю событийных обновлений без смены wire-протокола. Затем отдельными этапами объединить команды и projection, ввести bounded command/ACK lifecycle, собрать location state machine и отделить клиентский interaction-контроллер от OpenGL.

**Tech Stack:** Kotlin, coroutines, Gradle, JUnit 5, Jackson JSON Lines/TCP, LWJGL.

## Global Constraints

- Работать только в новом `:render-api`, `:render-bridge`, `:render-lwjgl` и необходимых доменных API; `:ui-desktop` не менять.
- `:render-api` не импортирует доменные типы; схема остаётся `RENDER_SCHEMA_VERSION = 1`.
- Команды применяются только на границе игрового цикла через `CommandGate`.
- Игровые события могут изменять активности без render-команды; публикуемый interaction-snapshot обязан отражать эти изменения.
- Snapshot остаётся immutable; последний snapshot вытесняет предыдущий; ACK предшествует связанному snapshot.
- Покрытие трёх render-модулей: LINE >= 80%, BRANCH >= 75%.
- Не выполнять commit, push или создание GitHub issue без отдельной просьбы пользователя.
- JDK 17: `C:\Users\User\.jdks\ms-17.0.20.1`.

## Roadmap

1. **Milestone 1 — корректность и проверяемая база ✅:** восстановлен `render-bridge:test`, добавлен регрессионный тест событийного обновления, устранён stale interaction projection.
2. **Milestone 2 — deep interaction boundary ✅:** dispatch, dialogue identity, eligibility и projection объединены в `InteractionBoundary`; activity lifecycle переведён на `QuestSession`, facility gating и revision/dedup semantics сохранены. Boundary-тесты проверяют полный lifecycle, duplicate conflict, reconnect и событийные обновления.
3. **Milestone 3 — command/ACK lifecycle ✅:** terminal outcomes и ACK на bridge/client ограничены явными retention-окнами с вытеснением старейших записей; ожидающие LWJGL-команды используют bounded queue. Обычные исключения завершаются `COMMAND_FAILED`, cancellation и обычный путь очищают `inFlight`; duplicate ACK, reconnect и ACK-before-snapshot закреплены тестами.
4. **Milestone 4 — location state machine ✅:** `LocationStateMachine` объединяет pending landing и completion reservations; revision последнего опубликованного snapshot заменяет разрозненную invalidation. Длительность, readiness и progress посадки используют общий `RenderLandingTiming`; submit-time invalidation, duplicates, reconnect и ACK-before-snapshot закреплены тестами.
5. **Milestone 5 — LWJGL interaction controller ✅:** `InteractionModalController` и `InteractionGlModel` вынесены из GL-файла без изменения публичных signatures и draw path. Двенадцать headless-тестов проверяют snapshot/input/command behavior и архитектурную границу; шесть GL-тестов оставлены для ресурсов и рендеринга.

---

### Task 1: Восстановить компиляцию боевого стенда

**Files:**
- Create: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/CombatStand.kt`
- Test: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/CombatStandTest.kt`

**Interfaces:**
- Consumes: `SystemSession.playerShip()`, `SystemSession.replaceState(SystemState)`, `SystemState.withShip(ShipInSpace)`.
- Produces: `internal fun prepareCombatStand(session: SystemSession, enabled: Boolean)` — при `enabled = true` останавливает ближайшего живого NPC на дистанции 100 по X от игрока; при `false` не меняет состояние.

- [x] **Step 1: Зафиксировать исходный failing test**

Существующие три теста уже описывают disabled/enabled/missing-NPC behavior. Их компиляция падает потому, что `prepareCombatStand` отсутствует во всём проекте.

- [x] **Step 2: Воспроизвести ошибку**

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-bridge:compileTestKotlin
```

Expected: FAIL с тремя `Unresolved reference 'prepareCombatStand'`.

- [x] **Step 3: Добавить минимальную реализацию**

```kotlin
package org.oncraft.render.bridge

import org.oncraft.app.system.SystemSession
import org.oncraft.entity.model.Coordinates
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.Velocity

private const val COMBAT_STAND_DISTANCE = 100

internal fun prepareCombatStand(session: SystemSession, enabled: Boolean) {
    if (!enabled) return
    val player = requireNotNull(session.playerShip()) { "Combat stand requires a player" }
    val target = session.state.ships.values
        .filter { it.shipId != player.shipId && it.isAlive }
        .minWithOrNull(
            compareBy<ShipInSpace> { distanceSquared(player.coordinates, it.coordinates) }
                .thenBy { it.shipId },
        )
        ?: error("Combat stand requires a living npc")
    val position = Coordinates(
        x = player.coordinates.x + COMBAT_STAND_DISTANCE,
        y = player.coordinates.y,
    )
    session.replaceState(
        session.state.withShip(
            target.copy(
                coordinates = position,
                velocity = Velocity.ZERO,
                fractionalAccum = Velocity.ZERO,
                targetCoordinates = null,
                targetShipId = null,
                targetObjectId = null,
                targetFloatX = null,
                targetFloatY = null,
            ),
        ),
    )
}

private fun distanceSquared(first: Coordinates, second: Coordinates): Long {
    val dx = first.x.toLong() - second.x.toLong()
    val dy = first.y.toLong() - second.y.toLong()
    return dx * dx + dy * dy
}
```

- [x] **Step 4: Проверить стенд и весь модуль**

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-bridge:test --tests "org.oncraft.render.bridge.CombatStandTest"
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-bridge:test
```

Expected: BUILD SUCCESSFUL; три stand-теста и все существующие bridge-тесты PASS.

### Task 2: Доказать потерю событийного interaction-обновления

**Files:**
- Modify: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/BridgeRuntimeTest.kt`
- Test: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/BridgeRuntimeTest.kt`

**Interfaces:**
- Consumes: `interactionFixture()`, `InteractionFixture.activities.enqueue(GameEvent)`, `BridgeRuntime.initialize()`, `BridgeRuntime.drainCommands()`.
- Produces: регрессионный сценарий, в котором snapshot меняется без единой render-команды.

- [x] **Step 1: Добавить failing test**

Добавить импорты `org.oncraft.event.model.DialogueCompletedEvent` и `org.oncraft.render.api.RenderActivityStatus`, затем тест:

```kotlin
@Test
fun `activity event without render command publishes refreshed interaction`() {
    val fixture = interactionFixture()
    runBlocking { fixture.interactions.acceptActivity(INTERACTION_TALK).getOrThrow() }
    val gate = interactionGate(fixture)
    val server = RenderTcpServer(0, gate::submit)
    val runtime = BridgeRuntime(
        fixture.flight,
        SnapshotMapper(),
        gate,
        server,
        locationProvider = LocationSnapshotProvider(fixture.galaxy),
        interactionProvider = fixture.provider(),
    )
    server.start()
    try {
        runBlocking { runtime.initialize() }
        Socket(InetAddress.getLoopbackAddress(), server.localPort).use { socket ->
            socket.soTimeout = 5_000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            val initial = assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))
            assertEquals(
                RenderActivityStatus.ACTIVE,
                initial.interaction?.activities?.single { it.activityId == INTERACTION_TALK }?.status,
            )
            fixture.activities.enqueue(
                DialogueCompletedEvent(
                    eventId = "external-dialogue-complete",
                    timestampMs = 1,
                    playerId = INTERACTION_PLAYER,
                    npcId = INTERACTION_NPC,
                    dialogueId = INTERACTION_DIALOGUE,
                ),
            )

            drain(runtime)

            val updated = assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reader.readLine()))
            assertEquals(
                RenderActivityStatus.READY_TO_TURN_IN,
                updated.interaction?.activities?.single { it.activityId == INTERACTION_TALK }?.status,
            )
        }
    } finally {
        server.close()
        fixture.close()
    }
}
```

- [x] **Step 2: Убедиться, что тест падает по причине stale cache**

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-bridge:test --tests "org.oncraft.render.bridge.BridgeRuntimeTest.activity event without render command publishes refreshed interaction"
```

Expected: FAIL с `SocketTimeoutException`, потому что `drainCommands()` не видит ACK и не вызывает `InteractionSnapshotProvider.refresh()`.

### Task 3: Публиковать актуальную interaction-проекцию после доменных событий

**Files:**
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/BridgeRuntime.kt:83-94`
- Test: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/BridgeRuntimeTest.kt`

**Interfaces:**
- Consumes: существующий `InteractionSnapshotProvider.refresh(sessionId)` и `current()`.
- Produces: каждый проход `BridgeRuntime.drainCommands()` синхронизирует interaction projection; snapshot публикуется только при изменении projection, accepted command, location/pending change или retry.

- [x] **Step 1: Убрать условие, скрывающее событийные изменения**

Заменить interaction-refresh блок на:

```kotlin
if (interactionProvider != null) {
    val error = interactionProvider.refresh(gate.activeDialogueSessionId())
    if (error != null) {
        interactionRefreshRetry = true
        server.sendError(error)
        return
    }
    interactionRefreshRetry = false
    gate.synchronizeDialogue(interactionProvider.current().dialogue?.sessionId)
}
```

`interactionChanged` уже сравнивает immutable `RenderInteraction` до и после refresh, поэтому неизменённое состояние не создаёт поток лишних snapshots. Rejected-only batch остаётся тихим, а ошибки refresh сохраняют существующий retry path.

- [x] **Step 2: Проверить регрессионный тест и весь interaction-контур**

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-bridge:test --tests "org.oncraft.render.bridge.BridgeRuntimeTest" --tests "org.oncraft.render.bridge.InteractionSnapshotProviderTest" --tests "org.oncraft.render.bridge.ExternalInteractionE2ETest"
```

Expected: BUILD SUCCESSFUL; новый тест получает `READY_TO_TURN_IN` без render-команды; reconnect, rejected-only и TCP E2E сохраняются.

- [x] **Step 3: Проверить весь новый рендер и coverage**

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-api:test :render-bridge:test :render-lwjgl:test
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-api:jacocoTestCoverageVerification :render-bridge:jacocoTestCoverageVerification :render-lwjgl:jacocoTestCoverageVerification
```

Expected: BUILD SUCCESSFUL для обеих команд; нулевые failures/errors; coverage thresholds соблюдены.

- [x] **Step 4: Проверить diff и закрыть milestone**

Run:

```bash
git diff --check
git status --short
git diff -- render-bridge/src/main/kotlin/org/oncraft/render/bridge/CombatStand.kt render-bridge/src/main/kotlin/org/oncraft/render/bridge/BridgeRuntime.kt render-bridge/src/test/kotlin/org/oncraft/render/bridge/BridgeRuntimeTest.kt
```

Expected: только roadmap, `CombatStand.kt`, `BridgeRuntime.kt` и `BridgeRuntimeTest.kt`; нет изменений в `:ui-desktop`, нет whitespace errors.
