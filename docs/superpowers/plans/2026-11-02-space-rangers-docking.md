# Space Rangers Docking Flow Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Игрок и NPC должны садиться на первом тике входа в зону цели, без обязательных 90/10 тиков, клиентских таймеров и NPC freeze/drift.

**Architecture:** `DockingGeometry` становится общим чистым правилом зоны. `SystemSession` владеет доменными `LandingIntent`/`PendingPlayerDocking` и NPC-переходом в ангар после движения; `LocationTransitionService` один раз завершает посадку игрока и начисляет час. `GameLoop` останавливает пакет на pending, а Compose и render-bridge только вызывают существующий suspend-переход на границе тика.

**Tech Stack:** Kotlin, Gradle, JUnit 5, kotlinx.coroutines, Compose Desktop, LWJGL render client, существующие `SystemSession`, `GameLoop`, `LocationTransitionService`, `CommandGate`.

## Global Constraints

- Спецификация: `docs/superpowers/specs/2026-11-02-space-rangers-docking-design.md`.
- Не менять `RenderSnapshot`, `RenderLanding`, `RenderCommandKind` и wire-протокол.
- Не использовать `runBlocking` и suspend-вызовы внутри физического тика.
- Использовать float-позиции корабля и цели на одном логическом тике.
- Не менять NPC takeoff, экономику ангара, боевой AI и `ClientSnapshotRuntime`.
- Старые `NpcGoal.DockAt` и `NpcGoal.Landing` должны остаться сериализуемыми и нормализоваться на первом доменном шаге.
- Один час начисляется только после успешной посадки игрока; повтор не создаёт событие и не списывает время.
- Не трогать чужие изменения форков; перед каждым коммитом добавлять только перечисленные файлы.
- Каждая задача завершается зелёным модульным тестом и отдельным коммитом.

---

### Task 1: Общая геометрия посадки

**Files:**
- Create: `slices-session/src/main/kotlin/org/oncraft/app/slices/session/location/DockingGeometry.kt`
- Create: `slices-session/src/test/kotlin/org/oncraft/app/slices/session/location/DockingGeometryTest.kt`
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/system/SystemSession.kt:1283-1387`
- Test: `slices-session/src/test/kotlin/org/oncraft/app/system/LandingZoneTest.kt`

**Interfaces:**
- Produces: `DockingGeometry.contains(map, tick, targetId, shipPosition): Boolean`.
- Produces: `DockingGeometry.nearestApproach(map, tick, targetId, shipPosition): Coordinates?`.
- Consumes: существующие `Planet.positionAtFloat`, `Planet.positionOfMoonFloat`, `StationLocation.positionAtFloat`.

- [ ] **Step 1: Написать failing-тесты единой зоны и точки подлёта**

```kotlin
package org.oncraft.app.slices.session.location

import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.Planet
import org.oncraft.space.model.StarSystem
import org.oncraft.space.model.StationLocation
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DockingGeometryTest {
    private val map = StarSystem(
        id = "sol",
        name = "Sol",
        planets = listOf(
            Planet(id = "earth", coordinates = Coordinates(500, 500), radius = 100),
        ),
        stations = listOf(
            StationLocation(stationId = "station", coordinates = Coordinates(900, 500)),
        ),
    )

    @Test
    fun `planet uses visual radius and station uses base hangar radius`() {
        assertTrue(DockingGeometry.contains(map, 0, "earth", 554f to 500f))
        assertFalse(DockingGeometry.contains(map, 0, "earth", 555f to 500f))
        assertTrue(DockingGeometry.contains(map, 0, "station", 950f to 500f))
        assertFalse(DockingGeometry.contains(map, 0, "station", 951f to 500f))
    }

    @Test
    fun `ship inside zone approaches in place`() {
        assertEquals(
            Coordinates(510, 500),
            DockingGeometry.nearestApproach(map, 0, "earth", 510f to 500f),
        )
    }

    @Test
    fun `distant ship approaches inside the zone`() {
        assertEquals(
            Coordinates(532, 500),
            DockingGeometry.nearestApproach(map, 0, "earth", 900f to 500f),
        )
    }
}
```

- [ ] **Step 2: Запустить тест и убедиться в expected failure**

Run: `.\gradlew.bat :slices-session:test --tests "org.oncraft.app.slices.session.location.DockingGeometryTest"`

Expected: FAIL, потому что `DockingGeometry` ещё не существует.

- [ ] **Step 3: Реализовать чистую геометрию**

```kotlin
package org.oncraft.app.slices.session.location

import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.StarSystem
import kotlin.math.sqrt

object DockingGeometry {
    const val DEFAULT_HANGAR_RADIUS = 50.0
    const val APPROACH_FRACTION = 0.6

    private data class Target(val x: Float, val y: Float, val radius: Double)

    fun contains(
        map: StarSystem,
        tick: Long,
        targetId: String,
        shipPosition: Pair<Float, Float>,
    ): Boolean {
        val target = target(map, tick, targetId) ?: return false
        val dx = (target.x - shipPosition.first).toDouble()
        val dy = (target.y - shipPosition.second).toDouble()
        return sqrt(dx * dx + dy * dy) <= target.radius
    }

    fun nearestApproach(
        map: StarSystem,
        tick: Long,
        targetId: String,
        shipPosition: Pair<Float, Float>,
    ): Coordinates? {
        val target = target(map, tick, targetId) ?: return null
        if (contains(map, tick, targetId, shipPosition)) {
            return Coordinates(shipPosition.first.toInt(), shipPosition.second.toInt())
        }
        val dx = shipPosition.first - target.x
        val dy = shipPosition.second - target.y
        val distance = sqrt((dx * dx + dy * dy).toDouble())
        val scale = (target.radius * APPROACH_FRACTION / distance).toFloat()
        return Coordinates(
            (target.x + dx * scale).toInt(),
            (target.y + dy * scale).toInt(),
        )
    }

    private fun target(map: StarSystem, tick: Long, targetId: String): Target? {
        map.findPlanet(targetId)?.let { planet ->
            val (x, y) = planet.positionAtFloat(tick)
            val radius = (planet.radius * 0.52f + 2f).coerceAtLeast(8f).toDouble()
            return Target(x, y, radius)
        }
        map.planets.forEach { planet ->
            planet.findMoon(targetId)?.let { moon ->
                val (x, y) = planet.positionOfMoonFloat(moon, tick)
                val radius = (moon.radius * 1.2f + 2f).coerceAtLeast(5f).toDouble()
                return Target(x, y, radius)
            }
        }
        map.findStation(targetId)?.let { station ->
            val (x, y) = station.positionAtFloat(tick)
            return Target(x, y, DEFAULT_HANGAR_RADIUS)
        }
        return null
    }
}
```

В `SystemSession.canLand` оставить только делегирование:

```kotlin
override fun canLand(targetId: String): Boolean {
    val ship = playerShip() ?: return false
    return DockingGeometry.contains(map, state.tick, targetId, ship.positionFloat)
}

override fun nearestLandingPoint(targetId: String): Coordinates? {
    val ship = playerShip() ?: return null
    return DockingGeometry.nearestApproach(map, state.tick, targetId, ship.positionFloat)
}
```

Удалить ставшие ненужными `landingRadiusOf` и старое тело `pointTowards`; `LANDING_APPROACH_FRACTION` больше не использовать в `SystemSession`.

- [ ] **Step 4: Прогнать новые и существующие геометрические тесты**

Run: `.\gradlew.bat :slices-session:test --tests "org.oncraft.app.slices.session.location.DockingGeometryTest" --tests "org.oncraft.app.system.LandingZoneTest"`

Expected: PASS, существующие сценарии планеты и луны сохранены.

- [ ] **Step 5: Commit**

```bash
git add slices-session/src/main/kotlin/org/oncraft/app/slices/session/location/DockingGeometry.kt slices-session/src/test/kotlin/org/oncraft/app/slices/session/location/DockingGeometryTest.kt slices-session/src/main/kotlin/org/oncraft/app/system/SystemSession.kt slices-session/src/test/kotlin/org/oncraft/app/system/LandingZoneTest.kt
git commit -m "feat: share docking geometry between ships"
```

---

### Task 2: Немедленная посадка NPC без freeze/drift

**Files:**
- Modify: `combat-model/src/main/kotlin/org/oncraft/combat/model/ai/TradeConsideration.kt:100-103`
- Modify: `combat-model/src/main/kotlin/org/oncraft/combat/model/ai/NpcAiMath.kt:18-31`
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/system/SystemSession.kt:479-666,975-1174`
- Test: `slices-session/src/test/kotlin/org/oncraft/app/system/NpcLandingFullPathTest.kt`
- Test: `slices-session/src/test/kotlin/org/oncraft/app/system/NpcLandingMovingTargetTest.kt`
- Test: `slices-session/src/test/kotlin/org/oncraft/app/system/HangarHullPreservationTest.kt`
- Test: `combat-model/src/test/kotlin/org/oncraft/combat/model/ai/TradeAndFleeConsiderationTest.kt`

**Interfaces:**
- Consumes: `DockingGeometry.contains` из Task 1.
- Produces: `SystemSession.completeNpcLanding(instanceId, targetId)` для единого завершения `DockAt`/legacy `Landing`.
- Preserves: `HangarLocation`, `WaitInHangar`, `HullPercent`, `NpcEconomy`, takeoff flow.

- [ ] **Step 1: Заменить тесты длительной посадки проверкой первого тика**

В `NpcLandingFullPathTest` добавить точную проверку:

```kotlin
@Test
fun `trader inside zone lands on the first domain tick`() {
    val registry = InstanceRegistry()
    val start = Coordinates(540, 500)
    registry.add(
        PersistentInstance(
            instanceId = "trader_001",
            blueprintId = "trader_template",
            factionId = "merchants",
            location = InstanceLocation.InSystem("test_system", start),
            state = InstanceState.ALIVE,
        ),
    )
    registry.updateState(
        "trader_001",
        NpcState(
            role = NpcRole.TRADER,
            goal = NpcGoal.TravelTo("station_alpha", initialDistance = 40.0),
        ),
    )
    val session = SystemSession(
        map = system(),
        playerShipId = "player",
        initialState = SystemState(
            systemId = "test_system",
            ships = mapOf("trader_001" to ship("trader_001", start)),
        ),
        instanceRegistry = registry,
    )
    session.startTurn().getOrThrow()

    session.tick(1).getOrThrow()

    val location = registry.byId("trader_001")!!.location
    assertTrue(location is InstanceLocation.InHangar, "expected immediate hangar, got $location")
    assertTrue(registry.getState("trader_001")!!.goal is NpcGoal.WaitInHangar)
}
```

В `NpcLandingMovingTargetTest.completion zone is not narrower than the dock trigger` заменить искусственный расчёт `trigger * 1.5` на:

```kotlin
@Test
fun `completion uses the same zone as the dock trigger`() {
    val map = systemWithOrbitingStation(periodTicks = 60L)
    val target = map.stations.first().positionAtFloat(0L)
    val position = target.first + 49f to target.second

    assertTrue(DockingGeometry.contains(map, 0L, "station_alpha", position))
    assertEquals(50.0, NpcAiMath.LANDING_ZONE_RADIUS)
}
```

Добавить legacy-проверки: `Landing(untilTick = 9999)` внутри зоны садится за один тик; `DockAt` вне зоны становится `TravelTo` и не исчезает.

- [ ] **Step 2: Запустить NPC-тесты и зафиксировать старое поведение как failure**

Run: `.\gradlew.bat :slices-session:test --tests "org.oncraft.app.system.NpcLandingFullPathTest" --tests "org.oncraft.app.system.NpcLandingMovingTargetTest"`

Expected: FAIL на немедленном `InHangar` и на отсутствии ожидания `untilTick`.

- [ ] **Step 3: Убрать генерацию новой задержки и перенести завершение после движения**

В `TradeConsideration` оставить `DockAt` как намерение, не создавая новый `Landing`:

```kotlin
is NpcGoal.DockAt -> goal
is NpcGoal.Landing -> goal // только совместимость старых сохранений
is NpcGoal.WaitInHangar -> goal
is NpcGoal.Takeoff -> goal
```

Из `NpcAiMath` удалить `LANDING_COMPLETE_RADIUS`; `LANDING_ZONE_RADIUS` оставить для AI-триггера и takeoff helpers.

В `SystemSession` удалить вызов `processHangarTransitions()` до автопилота и вызвать его сразу после `flightEngine.tick`:

```kotlin
state = flightEngine.tick(state, map)
if (instanceRegistry != null && worldPhase == WorldPhase.RESOLVING) {
    processHangarTransitions()
}
time = time.advance()
```

В `processHangarTransitions` использовать детерминированный порядок и единую ветку:

```kotlin
for (inst in registry.all().sortedBy { it.instanceId }) {
    if (inst.state != InstanceState.ALIVE) continue
    val npcState = registry.getState(inst.instanceId) ?: continue
    when (val goal = npcState.goal) {
        is NpcGoal.DockAt -> completeNpcLanding(inst.instanceId, goal.stationId)
        is NpcGoal.Landing -> completeNpcLanding(inst.instanceId, goal.targetObjectId)
        is NpcGoal.WaitInHangar -> processWaitInHangar(inst.instanceId, goal)
        is NpcGoal.Takeoff -> processTakeoff(inst.instanceId, goal)
        else -> Unit
    }
}
```

Реализовать завершение без таймера и дрейфа:

```kotlin
private fun completeNpcLanding(instanceId: String, targetId: String) {
    val registry = instanceRegistry ?: return
    val inst = registry.byId(instanceId) ?: return
    val npcState = registry.getState(instanceId) ?: return
    val ship = state.findShip(instanceId)
    if (ship == null) {
        registry.update(inst.copy(state = InstanceState.DEAD))
        return
    }
    if (!DockingGeometry.contains(map, state.tick, targetId, ship.positionFloat)) {
        registry.updateState(
            instanceId,
            npcState.copy(goal = NpcGoal.TravelTo(targetId), lastWaypointGoal = null),
        )
        return
    }

    state = state.withoutShip(instanceId)
    val hangar = HangarLocation(objectId = targetId, systemId = map.id)
    registry.update(
        inst.copy(
            location = InstanceLocation.InHangar(
                hangar = hangar,
                takeoffCoordinates = ship.coordinates,
            ),
        ),
    )
    val waitTime = rngFor(instanceId).nextInt(180, 301).toLong()
    val percent = HullPercent.fromHp(ship.ship.hullHp, ship.ship.maxHullHp)
    registry.updateState(
        instanceId,
        npcState.copy(
            goal = NpcGoal.WaitInHangar(state.tick + waitTime),
            isFleeing = false,
            hullPercent = percent,
        ),
    )
}
```

`processWaitInHangar` и `processTakeoff` — вынести существующие ветки без изменения их правил. Удалить freeze, `untilTick`-проверку посадки, догоняющий drift и принудительное завершение `Landing` из `finalizeNpcAnimations`.

- [ ] **Step 4: Прогнать NPC-набор**

Run: `.\gradlew.bat :combat-model:test --tests "org.oncraft.combat.model.ai.TradeAndFleeConsiderationTest" ; .\gradlew.bat :slices-session:test --tests "org.oncraft.app.system.NpcLandingFullPathTest" --tests "org.oncraft.app.system.NpcLandingMovingTargetTest" --tests "org.oncraft.app.system.NpcLandingZoneRaceTest" --tests "org.oncraft.app.system.HangarHullPreservationTest" --tests "org.oncraft.app.system.SystemSessionNpcEdgeCasesTest"`

Expected: PASS; тесты HP, flee reset, WaitInHangar и takeoff подтверждают отсутствие регрессий.

- [ ] **Step 5: Commit**

```bash
git add combat-model/src/main/kotlin/org/oncraft/combat/model/ai/TradeConsideration.kt combat-model/src/main/kotlin/org/oncraft/combat/model/ai/NpcAiMath.kt combat-model/src/test/kotlin/org/oncraft/combat/model/ai/TradeAndFleeConsiderationTest.kt slices-session/src/main/kotlin/org/oncraft/app/system/SystemSession.kt slices-session/src/test/kotlin/org/oncraft/app/system/NpcLandingFullPathTest.kt slices-session/src/test/kotlin/org/oncraft/app/system/NpcLandingMovingTargetTest.kt slices-session/src/test/kotlin/org/oncraft/app/system/NpcLandingZoneRaceTest.kt slices-session/src/test/kotlin/org/oncraft/app/system/HangarHullPreservationTest.kt slices-session/src/test/kotlin/org/oncraft/app/system/SystemSessionNpcEdgeCasesTest.kt
git commit -m "feat: land NPCs immediately inside docking zone"
```

---

### Task 3: Доменное намерение игрока и барьер GameLoop

**Files:**
- Create: `session-api/src/main/kotlin/org/oncraft/session/api/LandingState.kt`
- Modify: `session-api/src/main/kotlin/org/oncraft/session/api/FlightSession.kt:16-50,102-112`
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/system/SystemSession.kt`
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/slices/session/GameLoop.kt:91-104`
- Create: `slices-session/src/test/kotlin/org/oncraft/app/system/PlayerLandingIntentTest.kt`
- Test: `slices-session/src/test/kotlin/org/oncraft/app/slices/session/GameLoopTest.kt`

**Interfaces:**
- Produces: `LandingIntent(systemId, targetId, startedAtTick)` и `PendingPlayerDocking(systemId, targetId)`.
- Produces: `FlightSession.requestLanding(targetId, approach)`, `cancelLanding()`, `consumePendingPlayerDocking()`.
- Produces: `GameLoop`, который после `onTick` прерывает текущий пакет при `pendingPlayerDocking != null`.
- `startedAtTick` нужен только для существующего `RenderLanding.requestTick`; готовность от него не зависит.

- [ ] **Step 1: Написать failing-тесты намерения и первого входа в зону**

```kotlin
@Test
fun `request inside zone creates pending without flight`() {
    val session = sessionAt(510)

    session.requestLanding("p1", Coordinates(510, 500)).getOrThrow()

    assertEquals(LandingIntent("test_sys", "p1", 0L), session.landingIntent)
    assertEquals(PendingPlayerDocking("test_sys", "p1"), session.pendingPlayerDocking)
    assertNull(session.playerShip()?.targetCoordinates)
}

@Test
fun `entering zone after movement creates pending on the same tick`() {
    val session = sessionAt(900)
    session.requestLanding("p1", Coordinates(532, 500)).getOrThrow()
    session.startTurn().getOrThrow()

    while (session.pendingPlayerDocking == null && session.state.tick < 90) {
        session.tick(1).getOrThrow()
    }

    assertEquals(PendingPlayerDocking("test_sys", "p1"), session.pendingPlayerDocking)
    assertTrue(session.canLand("p1"))
}

private fun sessionAt(x: Int): SystemSession {
    val map = StarSystem(
        id = "test_sys",
        name = "Test",
        planets = listOf(
            Planet(id = "p1", coordinates = Coordinates(500, 500), radius = 100),
        ),
    )
    val player = ShipInSpace(
        shipId = "player",
        ship = ShipInstance(id = "player", templateId = "tpl", name = "Player"),
        coordinates = Coordinates(x, 500),
        velocity = Velocity.ZERO,
        controller = ControllerType.PLAYER_MANUAL,
    )
    return SystemSession(
        map = map,
        playerShipId = "player",
        initialState = SystemState(
            systemId = "test_sys",
            ships = mapOf("player" to player),
        ),
    )
}
```

В `GameLoopTest.FakeSession` добавить управляемые поля и реализации нового контракта. Добавить тест:

```kotlin
@Test
fun `pending docking stops accelerated batch after completed tick`() {
    val session = FakeSession()
    val loop = loopWith(session, scale = 5.0)
    session.pendingOnTick = 2L

    val ran = loop.runOnce()

    assertEquals(2, ran)
    assertEquals(2, session.tickCalls)
    assertEquals(PendingPlayerDocking("test", "earth"), session.pendingPlayerDocking)
}
```

- [ ] **Step 2: Запустить тесты и убедиться в failure**

Run: `.\gradlew.bat :slices-session:test --tests "org.oncraft.app.system.PlayerLandingIntentTest" --tests "org.oncraft.app.slices.session.GameLoopTest"`

Expected: FAIL, поскольку доменного контракта и барьера ещё нет.

- [ ] **Step 3: Добавить состояние в session-api и SystemSession**

```kotlin
package org.oncraft.session.api

data class LandingIntent(
    val systemId: String,
    val targetId: String,
    val startedAtTick: Long,
)

data class PendingPlayerDocking(
    val systemId: String,
    val targetId: String,
)
```

В `FlightSession` добавить:

```kotlin
val landingIntent: LandingIntent?
val pendingPlayerDocking: PendingPlayerDocking?
fun requestLanding(targetId: String, approach: Coordinates): Result<SystemState>
fun cancelLanding()
fun consumePendingPlayerDocking(): PendingPlayerDocking?
```

В `SystemSession` добавить приватные mutable-поля и реализацию:

```kotlin
override var landingIntent: LandingIntent? = null
    private set
override var pendingPlayerDocking: PendingPlayerDocking? = null
    private set

override fun requestLanding(targetId: String, approach: Coordinates): OnCraftResult<SystemState> {
    cancelLanding()
    if (canLand(targetId)) {
        val cleared = clearAutopilot()
        if (cleared is OnCraftResult.Failure) return cleared
        landingIntent = LandingIntent(map.id, targetId, gameTime.tick)
        pendingPlayerDocking = PendingPlayerDocking(map.id, targetId)
        return OnCraftResult.Success(state)
    }

    landingIntent = LandingIntent(map.id, targetId, gameTime.tick)
    val result = setAutopilotTarget(approach)
    if (result is OnCraftResult.Failure) cancelLanding()
    return result
}

override fun cancelLanding() {
    landingIntent = null
    pendingPlayerDocking = null
}

override fun consumePendingPlayerDocking(): PendingPlayerDocking? {
    val result = pendingPlayerDocking
    pendingPlayerDocking = null
    return result
}
```

`clearAutopilot()` первой операцией вызывает `cancelLanding()`. После `flightEngine.tick` и NPC-переходов добавить:

```kotlin
val intent = landingIntent
if (intent != null && pendingPlayerDocking == null && canLand(intent.targetId)) {
    pendingPlayerDocking = PendingPlayerDocking(map.id, intent.targetId)
}
```

В `GameLoop` после `onTick(current)` добавить:

```kotlin
if (current.pendingPlayerDocking != null) break
```

Обновить `GameLoopTest.FakeSession`: `pendingOnTick` устанавливает `pendingPlayerDocking` после заданного числа тиков; `requestLanding` возвращает `Result.Success(state)`, отмена очищает оба состояния.

- [ ] **Step 4: Прогнать доменные и loop-тесты**

Run: `.\gradlew.bat :slices-session:test --tests "org.oncraft.app.system.PlayerLandingIntentTest" --tests "org.oncraft.app.slices.session.GameLoopTest" --tests "org.oncraft.app.slices.session.GameLoopPhaseBoundaryTest"`

Expected: PASS; пакет из пяти тиков останавливается ровно после второго завершённого тика.

- [ ] **Step 5: Commit**

```bash
git add session-api/src/main/kotlin/org/oncraft/session/api/LandingState.kt session-api/src/main/kotlin/org/oncraft/session/api/FlightSession.kt slices-session/src/main/kotlin/org/oncraft/app/system/SystemSession.kt slices-session/src/main/kotlin/org/oncraft/app/slices/session/GameLoop.kt slices-session/src/test/kotlin/org/oncraft/app/system/PlayerLandingIntentTest.kt slices-session/src/test/kotlin/org/oncraft/app/slices/session/GameLoopTest.kt slices-session/src/test/kotlin/org/oncraft/app/slices/session/GameLoopPhaseBoundaryTest.kt
git commit -m "feat: add domain landing intent and tick barrier"
```

---

### Task 4: Единое завершение и стоимость посадки

**Files:**
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/slices/session/location/LocationTransitionService.kt:34-101`
- Test: `slices-session/src/test/kotlin/org/oncraft/app/slices/session/location/LocationTransitionServiceTest.kt`
- Test: `slices-session/src/test/kotlin/org/oncraft/app/slices/session/LocationInteractionE2ETest.kt`

**Interfaces:**
- Consumes: `requestLanding`, `cancelLanding`, `consumePendingPlayerDocking` из Task 3.
- Preserves: `plan(targetId): Result<LandingPlan>`, `completeLanding(targetId): Result<GalaxyState>`, общий `transitionMutex`.

- [ ] **Step 1: Обновить тесты стоимости и отмены pending**

Заменить старый тест `completeLanding lands and cleans ship state without changing game time` на:

```kotlin
@Test
fun `completeLanding lands once and charges exactly one hour`() = runBlocking {
    val f = fixture(playerX = 510)
    f.session.requestLanding("earth", Coordinates(510, 500)).getOrThrow()

    val result = f.service.completeLanding("earth")

    assertIs<Result.Success<GalaxyState>>(result)
    assertEquals("earth", f.current().currentPlanetId)
    assertEquals(97L, f.session.gameTime.tick)
    assertEquals(17L, f.session.state.tick)
    assertNull(f.session.landingIntent)
    assertNull(f.session.pendingPlayerDocking)
    assertEquals(1, f.events.all().filterIsInstance<PlanetLandedEvent>().size)
}
```

Добавить:

```kotlin
@Test
fun `failed completion clears domain pending without charging time`() = runBlocking {
    val f = fixture(playerX = 900)
    f.session.requestLanding("earth", Coordinates(532, 500)).getOrThrow()

    assertIs<Result.Failure>(f.service.completeLanding("earth"))

    assertNull(f.session.landingIntent)
    assertNull(f.session.pendingPlayerDocking)
    assertEquals(7L, f.session.gameTime.tick)
    assertTrue(f.events.all().filterIsInstance<PlanetLandedEvent>().isEmpty())
}
```

Повторный `completeLanding` после успеха должен по-прежнему возвращать Failure, оставлять время `97` и одно событие. Полный цикл «посадка + взлёт» без физического подлёта должен заканчиваться на tick `187`, а не требовать 90 тиков ожидания.

- [ ] **Step 2: Запустить transition-тесты**

Run: `.\gradlew.bat :slices-session:test --tests "org.oncraft.app.slices.session.location.LocationTransitionServiceTest"`

Expected: FAIL: текущая посадка бесплатна и не очищает доменное намерение.

- [ ] **Step 3: Подключить намерение к plan и начислить час после успеха**

В `planLocked` заменить `session.setAutopilotTarget(approach)` на:

```kotlin
when (val requested = session.requestLanding(targetId, approach)) {
    is Result.Failure -> return requested
    is Result.Success -> Unit
}
if (session.pendingPlayerDocking == null && session.worldPhase == WorldPhase.PLANNING) {
    when (val turn = session.startTurn()) {
        is Result.Failure -> return turn
        is Result.Success -> Unit
    }
}
```

В `completeLandingLocked` перед проверками зафиксировать pending, при любом отказе вызвать `session.cancelLanding()`, а после успешного teleport начислить час:

```kotlin
val pending = session.pendingPlayerDocking
if (pending != null && pending.targetId != targetId) {
    session.cancelLanding()
    return failure("Pending landing target mismatch: ${pending.targetId}")
}
if (!session.canLand(targetId)) {
    session.cancelLanding()
    return failure("Cannot land on $targetId from the current position")
}
if (session.inCombat) {
    when (val combat = session.endCombat()) {
        is Result.Failure -> {
            session.cancelLanding()
            return combat
        }
        is Result.Success -> Unit
    }
}
when (val cleared = session.clearAutopilot()) {
    is Result.Failure -> {
        session.cancelLanding()
        return cleared
    }
    is Result.Success -> Unit
}
val landed = when (val result = galaxy.land(targetId)) {
    is Result.Failure -> {
        session.cancelLanding()
        return result
    }
    is Result.Success -> result.value
}
when (val teleported = session.teleportPlayerTo(targetId)) {
    is Result.Failure -> return teleported
    is Result.Success -> Unit
}
session.consumePendingPlayerDocking()
session.advanceTime(GameTime.SECONDS_PER_HOUR.toDouble())
return Result.Success(landed)
```

- [ ] **Step 4: Прогнать переходы и location-aware квестовый цикл**

Run: `.\gradlew.bat :slices-session:test --tests "org.oncraft.app.slices.session.location.LocationTransitionServiceTest" --tests "org.oncraft.app.slices.session.LocationInteractionE2ETest"`

Expected: PASS; ровно один час за посадку, два часа за посадку и взлёт, события не дублируются.

- [ ] **Step 5: Commit**

```bash
git add slices-session/src/main/kotlin/org/oncraft/app/slices/session/location/LocationTransitionService.kt slices-session/src/test/kotlin/org/oncraft/app/slices/session/location/LocationTransitionServiceTest.kt slices-session/src/test/kotlin/org/oncraft/app/slices/session/LocationInteractionE2ETest.kt
git commit -m "feat: complete player docking once with time cost"
```

---

### Task 5: Render bridge без независимого pending и клиентского таймера

**Files:**
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/CommandGate.kt`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/BridgeRuntime.kt`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/BridgeMain.kt:75-100`
- Test: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/CommandGateTest.kt`
- Test: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/BridgeRuntimeTest.kt`
- Test: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/ExternalLocationE2ETest.kt`

**Interfaces:**
- Consumes: доменные `landingIntent`/`pendingPlayerDocking` и `LocationTransitionService.completeLanding`.
- Produces: `BridgeRuntime.completePendingLanding()` для вызова после `GameLoop.runOnce`.
- Preserves: существующий `RenderLanding(targetId, requestTick)` и TCP ACK format.

- [ ] **Step 1: Переписать E2E на автоматическое завершение без COMPLETE_LANDING**

```kotlin
@Test
fun `real TCP autopilot lands on arrival without completion command`() = runBlocking {
    val fixture = Fixture(playerX = 510)
    try {
        TestClient(fixture.server.localPort).use { client ->
            client.readSnapshot()

            val requested = fixture.command(
                client,
                "request",
                RenderCommandKind.REQUEST_LANDING,
                "earth",
            )

            assertTrue(requested.ack.accepted)
            assertEquals(RenderLocationKind.SPACE, requested.snapshot.location.kind)
            assertEquals(RenderLanding("earth", 7), requested.snapshot.location.pendingLanding)

            fixture.runtime.completePendingLanding()
            val landed = client.readSnapshot()

            assertEquals(RenderLocationKind.PLANET, landed.location.kind)
            assertEquals("earth", landed.location.planetId)
            assertNull(landed.location.pendingLanding)
            assertEquals(97L, fixture.session.gameTime.tick)
            assertEquals(
                1,
                fixture.events.all().filterIsInstance<PlanetLandedEvent>().size,
            )
        }
    } finally {
        fixture.server.close()
    }
}
```

Для дальней цели проверить reconnect: пока корабль вне зоны, новый клиент получает тот же `RenderLanding(targetId, startedAtTick)` из домена; после прибытия bridge сам вызывает переход. Ручной `COMPLETE_LANDING` в `PLANNING` и внутри `landableTargetIds` должен работать без предварительного REQUEST.

- [ ] **Step 2: Запустить bridge-тесты и убедиться в failure**

Run: `.\gradlew.bat :render-bridge:test --tests "org.oncraft.render.bridge.ExternalLocationE2ETest" --tests "org.oncraft.render.bridge.CommandGateTest" --tests "org.oncraft.render.bridge.BridgeRuntimeTest"`

Expected: FAIL: gate всё ещё требует собственный pending и 90 тиков.

- [ ] **Step 3: Упростить CommandGate и проецировать доменное состояние**

Удалить из `CommandGate` `PendingLanding`, `landing`, `completionLandings`, `landingInvalidated`, `consumeLandingInvalidation`, `pendingLanding()` и `LANDING_TICKS`.

`REQUEST_LANDING` проверяет домен:

```kotlin
RenderCommandKind.REQUEST_LANDING -> when {
    session.landingIntent != null || session.pendingPlayerDocking != null ->
        rejection(command.commandId, "LANDING_IN_PROGRESS")
    session.worldPhase != WorldPhase.PLANNING ->
        rejection(command.commandId, "INVALID_WORLD_PHASE")
    else -> resultAck(command.commandId, transitions.plan(command.targetId!!))
}
```

`COMPLETE_LANDING` становится явной ручной командой:

```kotlin
RenderCommandKind.COMPLETE_LANDING -> when {
    session.worldPhase != WorldPhase.PLANNING ->
        rejection(command.commandId, "INVALID_WORLD_PHASE")
    else -> resultAck(
        command.commandId,
        transitions.completeLanding(command.targetId!!),
    )
}
```

В `BridgeRuntime.publishSnapshot` использовать только домен:

```kotlin
val pending = session.landingIntent?.let {
    RenderLanding(it.targetId, it.startedAtTick)
}
```

Добавить в `BridgeRuntime` необязательный `locationTransitions: LocationTransitionService? = null` и метод:

```kotlin
suspend fun completePendingLanding() {
    val transitions = locationTransitions ?: return
    val pending = session.pendingPlayerDocking ?: return
    transitions.completeLanding(pending.targetId)
    if (locationProvider != null) {
        val error = locationProvider.refresh(session)
        if (error != null) {
            locationRefreshRetry = true
            server.sendError(error)
            return
        }
        locationRefreshRetry = false
    }
    publishSnapshot()
}
```

Передать `root.session.locationTransitions` в `BridgeMain`. Вызывать `runtime.completePendingLanding()` после каждого `loop.runOnce()`. Поскольку основной цикл вызывает `drainCommands()` непосредственно перед `runOnce()`, цель, уже находящаяся в зоне, завершается на ближайшей границе цикла без физического перелёта и без промежуточного дублирования snapshot внутри `drainCommands`.

- [ ] **Step 4: Прогнать bridge-набор**

Run: `.\gradlew.bat :render-bridge:test --tests "org.oncraft.render.bridge.CommandGateTest" --tests "org.oncraft.render.bridge.BridgeRuntimeTest" --tests "org.oncraft.render.bridge.ExternalLocationE2ETest" --tests "org.oncraft.render.bridge.ExternalInteractionE2ETest"`

Expected: PASS; reconnect получает доменный pending, автопилот не требует COMPLETE, повторная посадка не списывает час.

- [ ] **Step 5: Commit**

```bash
git add render-bridge/src/main/kotlin/org/oncraft/render/bridge/CommandGate.kt render-bridge/src/main/kotlin/org/oncraft/render/bridge/BridgeRuntime.kt render-bridge/src/main/kotlin/org/oncraft/render/bridge/BridgeMain.kt render-bridge/src/test/kotlin/org/oncraft/render/bridge/CommandGateTest.kt render-bridge/src/test/kotlin/org/oncraft/render/bridge/BridgeRuntimeTest.kt render-bridge/src/test/kotlin/org/oncraft/render/bridge/ExternalLocationE2ETest.kt render-bridge/src/test/kotlin/org/oncraft/render/bridge/ExternalInteractionE2ETest.kt
git commit -m "feat: drive bridge docking from domain state"
```

---

### Task 6: Compose и LWJGL без обратного отсчёта

**Files:**
- Modify: `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/world/LandingCoordinator.kt`
- Modify: `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/Main.kt:726-878`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt:238-245`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LocationInputController.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LocationPresentation.kt`
- Test: `ui-desktop/src/test/kotlin/org/oncraft/ui/desktop/LandingCoordinatorTest.kt`
- Test: `ui-desktop/src/test/kotlin/org/oncraft/ui/desktop/LandingFlowTest.kt`
- Test: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/LocationInputControllerTest.kt`
- Test: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/LocationPresentationTest.kt`

**Interfaces:**
- Consumes: `pendingPlayerDocking` и `landingIntent`, никаких собственных `requestTick`-проверок.
- Preserves: явный `COMPLETE_LANDING` по пользовательской клавише внутри зоны.

- [ ] **Step 1: Заменить тесты 90 тиков доменными проверками**

В существующий тестовый `LandableSession` добавить управляемый override доменного pending:

```kotlin
var pendingOverride: PendingPlayerDocking? = null

override val pendingPlayerDocking: PendingPlayerDocking?
    get() = pendingOverride ?: delegate.pendingPlayerDocking
```

`LandingCoordinatorTest` должен проверять:

```kotlin
@Test
fun `domain pending completes immediately and only once`() {
    val session = LandableSession(
        SystemSession(
            map = StarSystem(id = "sol", name = "Sol"),
            playerShipId = "player",
            initialState = SystemState(systemId = "sol"),
        ),
    ).apply {
        pendingOverride = PendingPlayerDocking("sol", "earth")
    }
    val coordinator = LandingCoordinator(NavigationState())
    coordinator.beginBatch()

    coordinator.onTick(session)

    assertTrue(coordinator.stopBatch)
    assertEquals("earth", coordinator.consumeCompletion()?.second)
    assertNull(coordinator.consumeCompletion())
}
```

`LocationInputControllerTest` должен проверять, что отдельного автоматического завершения больше нет, а повторное нажатие клавиши посадки при pending внутри зоны создаёт ручную команду:

```kotlin
@Test
fun `landing key manually completes pending inside zone`() {
    val controller = LocationInputController { "cmd-1" }
    val snapshot = snapshot(
        tick = 100,
        pending = RenderLanding("moon", 10),
        landable = listOf("moon"),
    )

    val command = controller.requestLanding(snapshot)

    assertEquals(RenderCommandKind.COMPLETE_LANDING, command?.kind)
    assertEquals("moon", command?.targetId)
}
```

`LocationPresentationTest` ожидает `SPACE — Approaching moon`, без `90` и прогресса.

- [ ] **Step 2: Запустить клиентские тесты**

Run: `.\gradlew.bat :ui-desktop:test --tests "org.oncraft.ui.desktop.LandingCoordinatorTest" --tests "org.oncraft.ui.desktop.LandingFlowTest" ; .\gradlew.bat :render-lwjgl:test --tests "org.oncraft.render.lwjgl.LocationInputControllerTest" --tests "org.oncraft.render.lwjgl.LocationPresentationTest"`

Expected: FAIL на старых 90-тиковых условиях.

- [ ] **Step 3: Убрать таймеры и автоматический COMPLETE из клиентов**

Сократить `LandingCoordinator` до доменного барьера:

```kotlin
internal class LandingCoordinator(
    private val navigation: NavigationState,
) {
    var stopBatch: Boolean = false
        private set
    private var completion: Pair<FlightSession, String>? = null

    fun beginBatch() {
        stopBatch = false
    }

    fun onTick(session: FlightSession) {
        val pending = session.pendingPlayerDocking ?: return
        completion = session to pending.targetId
        stopBatch = true
    }

    fun consumeCompletion(): Pair<FlightSession, String>? {
        val result = completion
        completion = null
        return result
    }
}
```

Перед каждым `gameLoop.runOnce()` в `Main.kt` вызвать `landingCoordinator.onTick` для текущей сессии: это покрывает pending, созданный уже внутри зоны до начала физического тика. Удалить `elapsedTicks`, `FULL_TURN_TICKS` и изменение `landingProgress` из coordinator.

В `LwjglMain` удалить строку автоматического `locationInput.completeLanding(current)?.let(::send)`. В `LocationInputController` удалить `completeLanding`, `observedPending`, `completedPending` и `LANDING_TICKS`; `requestLanding` должен возвращать ручной COMPLETE при pending внутри зоны:

```kotlin
fun requestLanding(snapshot: RenderSnapshot): RenderCommand? {
    val location = snapshot.location
    if (location.kind != RenderLocationKind.SPACE ||
        snapshot.worldPhase != RenderWorldPhase.PLANNING
    ) return null

    val pending = location.pendingLanding
    if (pending != null) {
        return if (pending.targetId in location.landableTargetIds) {
            command(RenderCommandKind.COMPLETE_LANDING, pending.targetId)
        } else {
            null
        }
    }
    val targetId = LandingTargetSelector.nearestPlanetOrMoon(snapshot) ?: return null
    return command(RenderCommandKind.REQUEST_LANDING, targetId)
}
```

В `LocationPresentation` удалить `landingProgress` и `LANDING_TICKS`, а `title` заменить целиком:

```kotlin
val title: String = when (location.kind) {
    RenderLocationKind.SPACE -> location.pendingLanding?.let {
        "SPACE — Approaching ${it.targetId}"
    } ?: "SPACE"
    RenderLocationKind.PLANET -> {
        val facilities = location.facilities.mapIndexed { index, facility ->
            "${index + 1}: ${facility.name}"
        }.joinToString(" | ")
        listOfNotNull(
            "PLANET ${location.planetId.orEmpty()}",
            facilities.ifEmpty { null },
        ).joinToString(" — ")
    }
    RenderLocationKind.FACILITY -> {
        val facility = location.facilities.firstOrNull { it.id == location.facilityId }
        "FACILITY ${facility?.name ?: location.facilityId.orEmpty()} — Esc: leave | T: takeoff"
    }
}
```

- [ ] **Step 4: Прогнать клиентские тесты**

Run: `.\gradlew.bat :ui-desktop:test --tests "org.oncraft.ui.desktop.LandingCoordinatorTest" --tests "org.oncraft.ui.desktop.LandingFlowTest" --tests "org.oncraft.ui.desktop.UiGameLoopTest" ; .\gradlew.bat :render-lwjgl:test --tests "org.oncraft.render.lwjgl.LocationInputControllerTest" --tests "org.oncraft.render.lwjgl.LocationPresentationTest"`

Expected: PASS; клиенты не решают готовность по таймеру, ручная посадка остаётся доступной.

- [ ] **Step 5: Commit**

```bash
git add ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/world/LandingCoordinator.kt ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/Main.kt ui-desktop/src/test/kotlin/org/oncraft/ui/desktop/LandingCoordinatorTest.kt ui-desktop/src/test/kotlin/org/oncraft/ui/desktop/LandingFlowTest.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LocationInputController.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LocationPresentation.kt render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/LocationInputControllerTest.kt render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/LocationPresentationTest.kt
git commit -m "feat: remove client docking countdowns"
```

---

### Task 7: Полная регрессия и документация приёмки

**Files:**
- Modify: `docs/render-acceptance.md`
- Modify: `docs/superpowers/specs/2026-11-02-space-rangers-docking-design.md` только при расхождении результата со спецификацией
- Test: все затронутые модули

**Interfaces:**
- Consumes: поведение Tasks 1-6.
- Produces: задокументированная команда проверки и фактический результат без визуальных утверждений, если приложение не запускалось.

- [ ] **Step 1: Добавить детерминированный replay-критерий**

В `PlayerLandingIntentTest` создать две одинаковые сессии, выполнить одинаковые `requestLanding`, `startTurn` и последовательность `tick(1)`, затем сравнить:

```kotlin
assertEquals(first.pendingPlayerDocking, second.pendingPlayerDocking)
assertEquals(first.state.tick, second.state.tick)
assertEquals(first.gameTime.tick, second.gameTime.tick)
assertEquals(first.state.ships.keys, second.state.ships.keys)
```

После одинакового `completeLanding` через два одинаковых `LocationTransitionService` сравнить текущую планету, игровое время и число `PlanetLandedEvent`.

- [ ] **Step 2: Запустить полный набор затронутых модулей**

Run: `.\gradlew.bat :session-api:test :combat-model:test :slices-session:test :render-api:test :render-bridge:test :render-lwjgl:test :ui-desktop:test`

Expected: PASS. Любой старый тест, требующий именно 90/10 обязательных тиков, заменить эквивалентной проверкой нового критерия; не удалять покрытие failure, reconnect, HP, событий или времени.

- [ ] **Step 3: Записать фактическую приёмку**

Добавить в `docs/render-acceptance.md`:

```markdown
## Space Rangers docking flow — 2026-11-02

- Автопилот игрока создаёт доменный pending на первом тике входа в зону.
- GameLoop останавливает ускоренный пакет на этом тике.
- NPC переходит в InHangar без Landing-задержки, freeze и drift.
- Успешная посадка стоит 1 час; посадка и взлёт вместе — 2 часа плюс физическое время подлёта.
- Ручной COMPLETE_LANDING работает только по явной команде и не использует requestTick.
- Проверка: `.\gradlew.bat :session-api:test :combat-model:test :slices-session:test :render-api:test :render-bridge:test :render-lwjgl:test :ui-desktop:test`.
- Результат: записать фактический PASS/FAIL после запуска; визуальную проверку отметить отдельно и только после реального запуска.
```

- [ ] **Step 4: Повторить проверку после документации**

Run: `git diff --check ; git status --short`

Expected: отсутствуют whitespace-ошибки; в списке только файлы этой задачи и ранее intentionally modified файлы. Чужие изменения не добавлять.

- [ ] **Step 5: Commit**

```bash
git add docs/render-acceptance.md slices-session/src/test/kotlin/org/oncraft/app/system/PlayerLandingIntentTest.kt
git commit -m "test: verify deterministic docking acceptance"
```

---

## Self-Review

- **Spec coverage:** Tasks 1-2 закрывают общую геометрию и NPC; Tasks 3-4 — intent, pending, барьер, стоимость и ошибки; Task 5 — reconnect и bridge; Task 6 — удаление клиентских таймеров; Task 7 — replay и полный regression.
- **Protocol:** `RenderLanding` сохранён, `requestTick` стал только проекцией `startedAtTick` и нигде не определяет готовность.
- **Type consistency:** везде используются `LandingIntent(systemId, targetId, startedAtTick)`, `PendingPlayerDocking(systemId, targetId)`, `requestLanding(targetId, approach)`, `cancelLanding()`, `consumePendingPlayerDocking()`.
- **Execution boundary:** физический тик синхронный; suspend-переход вызывается только Compose/bridge после завершённого тика.
