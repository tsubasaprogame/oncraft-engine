# Core Render Separation Implementation Plan

> **Статус на 2026-11-02: ВЫПОЛНЕН.** Все 9 задач закрыты, 13 файлов из
> `File Structure` существуют в коде. Чекбоксы `- [ ]` ниже не проставлялись
> по ходу работы — ** не считать их признаком невыполнения**; фактическое
> состояние — таблица ниже и `docs/render-acceptance.md`.
>
> | Задача | Факт в коде |
> |---|---|
> | 1. `advanceTime` регрессия | `slices-session/.../AdvanceTimeRegressionTest.kt` |
> | 2–3. `:render-api` + `SnapshotMapper` | `RenderContract.kt`, `RenderJson.kt`, `SnapshotMapper.kt` |
> | 4–5. `CommandGate` + TCP | `CommandGate.kt`, `RenderTcpServer.kt` |
> | 6. headless main | `BridgeRuntime.kt`, `BridgeMain.kt` |
> | 7. клиент + интерполяция | `RenderClient.kt`, `SnapshotInterpolator.kt` |
> | 8. OpenGL-сцена | `GlRenderer.kt`, `Mesh.kt`, `OrbitCamera.kt`, `LwjglMain.kt` |
> | 9. производительность/E2E | `docs/render-acceptance.md`: TC-PERF-001 PASS, TC-INT-001 PASS, TC-PERF-002 закрыт (30/100/250/1000 кораблей), без VSync — до 40 000 кораблей |
>
> Открыто после плана: перенос остального Compose UI в headless-клиент,
> LLM-канал, размер полного JSON-сообщения (лимит 8 388 608 байт достигается
> раньше 40 000 кораблей при непустом `moduleState`).

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Запустить реальную систему OnCraft в отдельном Kotlin + LWJGL процессе, не связывая игровое ядро с Compose, OpenGL или сетевым транспортом.

**Architecture:** Существующие `RootSlices`, `GameLoop` и `FlightSession` остаются источником состояния. Новый `:render-api` задаёт иммутабельный версионированный контракт, `:render-bridge` преобразует состояние и обслуживает loopback JSON Lines/TCP, `:render-lwjgl` принимает снапшоты в фоновом потоке и рисует только в GLFW/OpenGL-потоке. Локальный TCP не является транспортом будущего мультиплеера.

**Tech Stack:** Kotlin 2.1.20, JDK 17, Gradle Kotlin DSL, Jackson 2.18.2, JUnit 5.11.4, LWJGL 3.3.6, GLFW, OpenGL 3.3 core, JOML.

## Global Constraints

- Ядро не импортирует Compose, LWJGL, сокеты или JSON.
- `:render-api` не зависит от Compose, `:ui-desktop`, LWJGL и доменных модулей.
- Снапшоты содержат `schemaVersion`, `sequence`, `tick`, `systemId`; несовместимая схема увеличивает `schemaVersion`.
- Логические тики — 30 Гц; команды применяются только на границе тика; повтор `commandId` не применяется повторно.
- TCP слушает только loopback; максимальная входящая строка — 65 536 символов.
- Сетевой поток не вызывает GLFW/OpenGL; GL-контекст принадлежит только render-потоку.
- Старые снапшоты отбрасываются, команды не отбрасываются по правилу «только последняя».
- Рендер не симулирует мир и не является источником игрового состояния.
- Тесты используют временные каталоги и не трогают пользовательские сохранения.
- Все новые тесты следуют AAA; покрытие новых модулей — не менее 80% операторов и 75% веток.
- Не включать в коммиты уже существующие чужие изменения; перед каждым `git add` проверять `git status --short`.
- Gradle запускать с JDK 17: `export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"; export PATH="$JAVA_HOME/bin:$PATH"`.

---

## File Structure

- `render-api/src/main/kotlin/org/oncraft/render/api/RenderContract.kt` — только DTO, enum и версия контракта.
- `render-api/src/main/kotlin/org/oncraft/render/api/RenderJson.kt` — единый Jackson codec для клиента и сервера.
- `render-bridge/src/main/kotlin/org/oncraft/render/bridge/SnapshotMapper.kt` — чистое преобразование `FlightSession` в снапшот.
- `render-bridge/src/main/kotlin/org/oncraft/render/bridge/CommandGate.kt` — очередь, валидация, идемпотентность и применение команд на границе тика.
- `render-bridge/src/main/kotlin/org/oncraft/render/bridge/RenderTcpServer.kt` — loopback TCP, ограничение строк, фоновые чтение/запись, реконнект.
- `render-bridge/src/main/kotlin/org/oncraft/render/bridge/BridgeRuntime.kt` — связь команд, тиков и публикации без знания о GLFW.
- `render-bridge/src/main/kotlin/org/oncraft/render/bridge/BridgeMain.kt` — headless `main` на `RootSlices` и `GameLoop`.
- `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/SnapshotInterpolator.kt` — чистая интерполяция и атомарная смена системы.
- `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/RenderClient.kt` — TCP-клиент и `AtomicReference` новейшего снапшота.
- `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/OrbitCamera.kt` — камера и преобразование клика в плоскость XZ.
- `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/Mesh.kt` — объёмные cube/sphere meshes и GPU-буферы.
- `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GlRenderer.kt` — шейдеры, свет, сцена, GLFW callbacks; единственный владелец GL.
- `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt` — составление клиента, интерполятора и рендера.

### Task 1: Регрессия `advanceTime` и исходный зелёный базис

**Files:**
- Create: `slices-session/src/test/kotlin/org/oncraft/app/system/AdvanceTimeRegressionTest.kt`

**Interfaces:**
- Consumes: `SystemSession.advanceTime(seconds: Double)`, `GameTime.SECONDS_PER_HOUR`, `SystemSession.startTurn()`.
- Produces: TC-CORE-001; производственный код не меняется.

- [ ] **Step 1: Write the failing test**

Создать тест с минимальной реальной сессией: игрок и NPC имеют разные позиции и цели; `startTurn()` задаёт ненулевой `worldTickRemaining`. Сохранить `state`, `worldPhase`, `worldTickRemaining`, `combatState`, вызвать `advanceTime(3600.0)` и проверить, что изменился только `gameTime.tick` на `ceil(3600 / secondsPerTick)`.

```kotlin
package org.oncraft.app.system

import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.tick.model.GameTime
import kotlin.test.assertEquals
import kotlin.test.assertSame

class AdvanceTimeRegressionTest {
    @Test
    fun `advanceTime changes clock without simulating world`() {
        // Arrange
        fun ship(id: String, x: Int, targetX: Int) = ShipInSpace(
            shipId = id,
            ship = ShipInstance(id = id, templateId = "scout", name = id),
            coordinates = Coordinates(x, 100),
            velocity = Velocity(1.0, 0.0),
            controller = ControllerType.AI_TRADER,
            targetCoordinates = Coordinates(targetX, 100),
        )
        val initial = SystemState(
            systemId = "sol",
            ships = mapOf("player" to ship("player", 10, 400), "npc" to ship("npc", 50, 500)),
        )
        val session = SystemSession(
            map = StarSystem(id = "sol", name = "Sol"),
            playerShipId = "player",
            initialState = initial,
            time = GameTime(tick = 7),
        )
        session.startTurn()
        val phase = session.worldPhase
        val remaining = session.worldTickRemaining
        val combat = session.combatState

        // Act
        session.advanceTime(GameTime.SECONDS_PER_HOUR.toDouble())

        // Assert
        assertEquals(97L, session.gameTime.tick)
        assertSame(initial, session.state)
        assertEquals(phase, session.worldPhase)
        assertEquals(remaining, session.worldTickRemaining)
        assertSame(combat, session.combatState)
    }
}
```

- [ ] **Step 2: Run test to verify current behavior**

Run: `./gradlew :slices-session:test --tests org.oncraft.app.system.AdvanceTimeRegressionTest`
Expected: PASS. Это регрессионный замок, а не исправление: если он падает, сначала оформить P0 и исправить только `advanceTime`.

- [ ] **Step 3: Run the existing baseline**

Run: `./gradlew test`
Expected: `BUILD SUCCESSFUL`, 0 failed. Любое падение записать с модулем и тестом; не маскировать его изменением старых проверок.

- [ ] **Step 4: Commit**

```bash
git add slices-session/src/test/kotlin/org/oncraft/app/system/AdvanceTimeRegressionTest.kt
git commit -m "test: lock advanceTime world isolation"
```

### Task 2: Версионированный `:render-api` и JSON round-trip

**Files:**
- Modify: `settings.gradle.kts`
- Modify: `gradle/libs.versions.toml`
- Create: `render-api/build.gradle.kts`
- Create: `render-api/src/main/kotlin/org/oncraft/render/api/RenderContract.kt`
- Create: `render-api/src/main/kotlin/org/oncraft/render/api/RenderJson.kt`
- Create: `render-api/src/test/kotlin/org/oncraft/render/api/RenderJsonTest.kt`
- Modify: `core/src/test/kotlin/org/oncraft/arch/LayerRulesTest.kt`

**Interfaces:**
- Produces: `RENDER_SCHEMA_VERSION`, `RenderSnapshot`, `RenderShip`, `RenderBody`, `RenderCommand`, `CommandAck`, `RenderProtocolError`, `RenderJson`.
- `RenderJson.encode(value: Any): String`, `decodeCommand(line: String): RenderCommand`, `decodeServerMessage(line: String): RenderServerMessage`.

- [ ] **Step 1: Register the module and write the failing round-trip test**

Добавить `include(":render-api")`. В catalog добавить `lwjgl = "3.3.6"`, библиотеки `lwjgl-core`, `lwjgl-opengl`, `lwjgl-glfw`, `lwjgl-joml` и natives Windows для трёх нативных артефактов с classifier `natives-windows`. Модуль API использует только `jackson-databind`, `jackson-module-kotlin` и тестовые зависимости.

Тест создаёт снапшот с двумя кораблями, планетой, станцией и модулем, сериализует и читает через `decodeServerMessage`, затем проверяет равенство DTO и порядок списков. Отдельный тест проверяет `RenderCommand` и `CommandAck`.

```kotlin
@Test
fun `snapshot survives json round trip`() {
    // Arrange
    val snapshot = RenderSnapshot(
        sequence = 4, tick = 120, systemId = "sol", worldPhase = RenderWorldPhase.RESOLVING,
        ships = listOf(
            RenderShip("player", true, RenderPoint(1f, 2f), 45.0, 2.0, 90, 100, 20, 30, "scout",
                listOf(RenderModuleState(0, "laser_mk1", true, 100))),
            RenderShip("npc", false, RenderPoint(8f, 9f), 90.0, 1.0, 50, 50, 0, 0, "trader", emptyList()),
        ),
        bodies = listOf(
            RenderBody("earth", RenderBodyKind.PLANET, RenderPoint(30f, 40f), 5f, "rocky"),
            RenderBody("station", RenderBodyKind.STATION, RenderPoint(10f, 10f), 2f, "station"),
        ),
    )

    // Act
    val restored = RenderJson.decodeServerMessage(RenderJson.encode(snapshot))

    // Assert
    assertEquals(snapshot, restored)
    assertEquals(listOf("player", "npc"), (restored as RenderSnapshot).ships.map { it.id })
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :render-api:test`
Expected: FAIL, потому что `RenderSnapshot` и `RenderJson` ещё не определены.

- [ ] **Step 3: Implement the complete transport contract**

```kotlin
package org.oncraft.render.api

const val RENDER_SCHEMA_VERSION: Int = 1

enum class RenderMessageType { SNAPSHOT, COMMAND, COMMAND_ACK, PROTOCOL_ERROR }
enum class RenderWorldPhase { PLANNING, RESOLVING }
enum class RenderBodyKind { PLANET, MOON, STATION }
enum class RenderCommandKind { START_TURN, SET_AUTOPILOT }

data class RenderPoint(val x: Float, val y: Float)
data class RenderModuleState(
    val slotIndex: Int,
    val moduleId: String,
    val enabled: Boolean,
    val energyAllocation: Int,
)

data class RenderShip(
    val id: String,
    val player: Boolean,
    val position: RenderPoint,
    val heading: Double,
    val speed: Double,
    val hullHp: Int,
    val maxHullHp: Int,
    val shieldHp: Int,
    val maxShieldHp: Int,
    val modelId: String,
    val modules: List<RenderModuleState>,
)

data class RenderBody(
    val id: String,
    val kind: RenderBodyKind,
    val position: RenderPoint,
    val radius: Float,
    val modelId: String,
)

sealed interface RenderServerMessage

data class RenderSnapshot(
    val schemaVersion: Int = RENDER_SCHEMA_VERSION,
    val sequence: Long,
    val tick: Long,
    val systemId: String,
    val worldPhase: RenderWorldPhase,
    val ships: List<RenderShip>,
    val bodies: List<RenderBody>,
    val type: RenderMessageType = RenderMessageType.SNAPSHOT,
) : RenderServerMessage

data class RenderCommand(
    val schemaVersion: Int = RENDER_SCHEMA_VERSION,
    val commandId: String,
    val kind: RenderCommandKind,
    val x: Int? = null,
    val y: Int? = null,
    val type: RenderMessageType = RenderMessageType.COMMAND,
)

data class CommandAck(
    val schemaVersion: Int = RENDER_SCHEMA_VERSION,
    val commandId: String,
    val accepted: Boolean,
    val code: String? = null,
    val message: String? = null,
    val type: RenderMessageType = RenderMessageType.COMMAND_ACK,
) : RenderServerMessage

data class RenderProtocolError(
    val schemaVersion: Int = RENDER_SCHEMA_VERSION,
    val code: String,
    val message: String,
    val type: RenderMessageType = RenderMessageType.PROTOCOL_ERROR,
) : RenderServerMessage
```

`RenderJson` создаёт один `jacksonObjectMapper()` с `FAIL_ON_UNKNOWN_PROPERTIES = false`; доменные типы и Afterburner не добавлять:

```kotlin
package org.oncraft.render.api

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper

object RenderJson {
    private val mapper = jacksonObjectMapper()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    fun encode(value: Any): String = mapper.writeValueAsString(value)

    fun decodeCommand(line: String): RenderCommand {
        val command = mapper.readValue(line, RenderCommand::class.java)
        require(command.type == RenderMessageType.COMMAND) { "Expected COMMAND" }
        return command
    }

    fun decodeServerMessage(line: String): RenderServerMessage {
        val tree = mapper.readTree(line)
        val type = tree.get("type")?.asText()
            ?: throw IllegalArgumentException("Missing message type")
        return when (RenderMessageType.valueOf(type)) {
            RenderMessageType.SNAPSHOT -> mapper.treeToValue(tree, RenderSnapshot::class.java)
            RenderMessageType.COMMAND_ACK -> mapper.treeToValue(tree, CommandAck::class.java)
            RenderMessageType.PROTOCOL_ERROR -> mapper.treeToValue(tree, RenderProtocolError::class.java)
            RenderMessageType.COMMAND -> throw IllegalArgumentException("COMMAND is not a server message")
        }
    }
}
```

- [ ] **Step 4: Add architectural tests and verify**

В `LayerRulesTest` добавить проверку исходников `render-api` на отсутствие `org.oncraft.ui.`, `androidx.compose.`, `org.lwjgl.`, `org.oncraft.app.`, `org.oncraft.system.`, `org.oncraft.space.`, `org.oncraft.ship.`.

Run: `./gradlew :render-api:test :core:test --tests org.oncraft.arch.LayerRulesTest`
Expected: PASS, TC-PROTO-001 зелёный.

- [ ] **Step 5: Commit**

```bash
git add settings.gradle.kts gradle/libs.versions.toml render-api core/src/test/kotlin/org/oncraft/arch/LayerRulesTest.kt
git commit -m "feat: add versioned render transport contract"
```

### Task 3: Чистый `SnapshotMapper`

**Files:**
- Create: `render-bridge/build.gradle.kts`
- Create: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/SnapshotMapper.kt`
- Create: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/SnapshotMapperTest.kt`
- Modify: `settings.gradle.kts`

**Interfaces:**
- Consumes: `FlightSession`, `RenderSnapshot` из Task 2.
- Produces: `SnapshotMapper.map(session: FlightSession): RenderSnapshot`; последовательность начинается с 1 и растёт на каждый вызов.

- [ ] **Step 1: Write the failing mapper test**

Собрать реальный `SystemSession` с игроком, NPC, планетой с луной и станцией. Проверить: `sequence == 1`, `tick/systemId` совпадают, игрок помечен, `positionFloat` сохраняет дробь, модули содержат `moduleId ?: moduleInstanceId`, корабли отсортированы по `id`, bodies содержат планету, луну и станцию. Второй `map` даёт `sequence == 2`.

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :render-bridge:test --tests org.oncraft.render.bridge.SnapshotMapperTest`
Expected: FAIL, `SnapshotMapper` не существует.

- [ ] **Step 3: Implement minimal mapping**

`:render-bridge` зависит от `:render-api`, `:slices-root`, Jackson и корутин. `SnapshotMapper` не имеет сетевых вызовов:

```kotlin
package org.oncraft.render.bridge

import org.oncraft.render.api.*
import org.oncraft.session.api.FlightSession
import org.oncraft.session.api.WorldPhase

class SnapshotMapper {
    private var nextSequence = 1L

    fun map(session: FlightSession): RenderSnapshot {
        val tick = session.gameTime.tick
        val bodies = buildList {
            session.map.planets.forEach { planet ->
                val p = planet.positionAtFloat(tick)
                add(RenderBody(planet.id, RenderBodyKind.PLANET, RenderPoint(p.first, p.second),
                    planet.radius.toFloat(), planet.type.name.lowercase()))
                planet.moons.forEach { moon ->
                    val m = planet.positionOfMoonFloat(moon, tick)
                    add(RenderBody(moon.id, RenderBodyKind.MOON, RenderPoint(m.first, m.second),
                        moon.radius.toFloat(), "moon"))
                }
            }
            session.map.stations.forEach { station ->
                val s = station.positionAtFloat(tick)
                add(RenderBody(station.stationId, RenderBodyKind.STATION, RenderPoint(s.first, s.second),
                    station.radius.toFloat(), "station"))
            }
        }
        val ships = session.state.ships.values.sortedBy { it.shipId }.map { ship ->
            val p = ship.positionFloat
            RenderShip(
                id = ship.shipId,
                player = ship.shipId == session.playerShipId,
                position = RenderPoint(p.first, p.second),
                heading = ship.heading,
                speed = ship.speed,
                hullHp = ship.ship.hullHp,
                maxHullHp = ship.ship.maxHullHp,
                shieldHp = ship.ship.shieldHp,
                maxShieldHp = ship.ship.maxShieldHp,
                modelId = ship.ship.templateId,
                modules = ship.ship.slots.mapNotNull { slot ->
                    val id = slot.moduleId ?: slot.moduleInstanceId ?: return@mapNotNull null
                    RenderModuleState(slot.index, id, slot.enabled, slot.energyAllocation)
                },
            )
        }
        return RenderSnapshot(
            sequence = nextSequence++, tick = tick, systemId = session.map.id,
            worldPhase = if (session.worldPhase == WorldPhase.PLANNING) RenderWorldPhase.PLANNING
            else RenderWorldPhase.RESOLVING,
            ships = ships, bodies = bodies,
        )
    }
}
```

- [ ] **Step 4: Run tests**

Run: `./gradlew :render-bridge:test --tests org.oncraft.render.bridge.SnapshotMapperTest`
Expected: PASS; доменные типы в JSON отсутствуют, координаты не округляются.

- [ ] **Step 5: Commit**

```bash
git add settings.gradle.kts render-bridge
git commit -m "feat: map live sessions to render snapshots"
```

### Task 4: Граница команд и идемпотентность

**Files:**
- Create: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/CommandGate.kt`
- Create: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/CommandGateTest.kt`

**Interfaces:**
- Produces: `CommandGate.submit(command: RenderCommand): CommandAck?` и `CommandGate.drain(session: FlightSession): List<CommandAck>`.
- `submit` возвращает немедленный отказ или ack уже завершённого дубликата; для новой валидной команды возвращает `null`. `drain` вызывается только игровым потоком.

- [ ] **Step 1: Write failing AAA tests**

Три теста на реальной `SystemSession`:
1. `START_TURN` применяется один раз; повторный `submit` возвращает тот же ack, а второй `drain` пуст.
2. `SET_AUTOPILOT` передаёт `Coordinates(x, y)` игроку.
3. Несовместимая версия, пустой `commandId`, отсутствующие координаты и доменный отказ получают `accepted=false`, состояние не меняется.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :render-bridge:test --tests org.oncraft.render.bridge.CommandGateTest`
Expected: FAIL, `CommandGate` не существует.

- [ ] **Step 3: Implement synchronized submission and game-thread draining**

```kotlin
package org.oncraft.render.bridge

import org.oncraft.core.errors.Result
import org.oncraft.entity.model.Coordinates
import org.oncraft.render.api.*
import org.oncraft.session.api.FlightSession

class CommandGate {
    private val lock = Any()
    private val pending = LinkedHashMap<String, RenderCommand>()
    private val inFlight = mutableSetOf<String>()
    private val completed = LinkedHashMap<String, CommandAck>()

    fun submit(command: RenderCommand): CommandAck? {
        synchronized(lock) {
            completed[command.commandId]?.let { return it }
            if (pending.containsKey(command.commandId) || inFlight.contains(command.commandId)) {
                return CommandAck(commandId = command.commandId, accepted = true, code = "ALREADY_PENDING")
            }
            val validation = validate(command)
            if (validation != null) {
                completed[command.commandId] = validation
                return validation
            }
            pending[command.commandId] = command
            return null
        }
    }

    fun drain(session: FlightSession): List<CommandAck> {
        val batch = synchronized(lock) {
            val values = pending.values.toList()
            inFlight += values.map { it.commandId }
            pending.clear()
            values
        }
        return batch.map { command ->
            val result = when (command.kind) {
                RenderCommandKind.START_TURN -> session.startTurn()
                RenderCommandKind.SET_AUTOPILOT ->
                    session.setAutopilotTarget(Coordinates(command.x!!, command.y!!))
            }
            val ack = when (result) {
                is Result.Success -> CommandAck(commandId = command.commandId, accepted = true)
                is Result.Failure -> CommandAck(commandId = command.commandId, accepted = false,
                    code = "DOMAIN_REJECTED", message = result.error.message ?: "Command rejected")
            }
            synchronized(lock) {
                completed[command.commandId] = ack
                inFlight -= command.commandId
            }
            ack
        }
    }

    private fun validate(command: RenderCommand): CommandAck? {
        val code = when {
            command.commandId.isBlank() -> "INVALID_COMMAND_ID"
            command.schemaVersion != RENDER_SCHEMA_VERSION -> "INCOMPATIBLE_SCHEMA"
            command.kind == RenderCommandKind.SET_AUTOPILOT && (command.x == null || command.y == null) ->
                "INVALID_COORDINATES"
            else -> null
        } ?: return null
        return CommandAck(commandId = command.commandId, accepted = false, code = code, message = code)
    }
}
```

- [ ] **Step 4: Run tests and a race check**

Run: `./gradlew :render-bridge:test --tests org.oncraft.render.bridge.CommandGateTest`
Expected: PASS, включая одновременный `submit` одного `commandId` из 8 потоков и повторный `submit`, пока команда находится в `inFlight`: применяется одна команда, каждый дубликат получает ack без повторной доменной мутации.

- [ ] **Step 5: Commit**

```bash
git add render-bridge/src/main/kotlin/org/oncraft/render/bridge/CommandGate.kt render-bridge/src/test/kotlin/org/oncraft/render/bridge/CommandGateTest.kt
git commit -m "feat: apply render commands once at tick boundaries"
```

### Task 5: Безопасный loopback JSON Lines/TCP

**Files:**
- Create: `render-api/src/main/kotlin/org/oncraft/render/api/LimitedLineReader.kt`
- Create: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/RenderTcpServer.kt`
- Create: `render-api/src/test/kotlin/org/oncraft/render/api/LimitedLineReaderTest.kt`
- Create: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/RenderTcpServerTest.kt`

**Interfaces:**
- Produces: `RenderTcpServer(port: Int, onCommand: (RenderCommand) -> CommandAck?)`, `start()`, `publish(snapshot)`, `sendAck(ack)`, `close()`, `localPort`.
- Поток чтения вызывает только `onCommand`; игровой поток публикует неизменяемые DTO; writer-сериализация и socket I/O не блокируют игровой цикл.

- [ ] **Step 1: Write failing protocol and reconnect tests**

TC-PROTO-002: повреждённый JSON и неизвестный `type` получают `PROTOCOL_ERROR`; несовместимая версия валидной команды получает `COMMAND_ACK/INCOMPATIBLE_SCHEMA`; строка длиной 65 537 закрывает только соединение. Во всех случаях сервер продолжает работать. TC-INT-002: публикация снапшота до реконнекта, новый клиент первым сообщением получает полный актуальный снапшот без дубликатов объектов.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :render-api:test --tests org.oncraft.render.api.LimitedLineReaderTest :render-bridge:test --tests org.oncraft.render.bridge.RenderTcpServerTest`
Expected: FAIL, классы отсутствуют.

- [ ] **Step 3: Implement bounded line reading**

```kotlin
package org.oncraft.render.api

import java.io.InputStream

class LineTooLongException : Exception("Input line exceeds 65536 characters")

class LimitedLineReader(private val input: InputStream, private val limit: Int = 65_536) {
    fun readLine(): String? {
        val out = StringBuilder()
        while (true) {
            val next = input.read()
            if (next == -1) return if (out.isEmpty()) null else out.toString()
            if (next == '\n'.code) return out.toString()
            if (next == '\r'.code) continue
            if (out.length == limit) throw LineTooLongException()
            out.append(next.toChar())
        }
    }
}
```

Тесты покрывают пустую строку, CRLF, EOF без newline, ровно лимит и лимит+1.

- [ ] **Step 4: Implement server ownership and reconnect**

`ServerSocket` создаётся через `ServerSocket()` и `bind(InetSocketAddress(InetAddress.getLoopbackAddress(), port))`. Accept-поток допускает одного активного клиента; новый после разрыва получает сохранённый полный снапшот. Внутренние типы и граница публикации:

```kotlin
private class ClientConnection(val socket: Socket) {
    val pendingSnapshot = AtomicReference<RenderSnapshot?>()
    val acknowledgements = ArrayBlockingQueue<CommandAck>(256)
    @Volatile var running = true
}

private val latestSnapshot = AtomicReference<RenderSnapshot?>()
private val activeClient = AtomicReference<ClientConnection?>()

fun publish(snapshot: RenderSnapshot) {
    latestSnapshot.set(snapshot)
    activeClient.get()?.pendingSnapshot?.set(snapshot)
}

fun sendAck(ack: CommandAck) {
    val client = activeClient.get() ?: return
    if (!client.acknowledgements.offer(ack)) closeClient(client)
}
```

При создании `ClientConnection` в его `pendingSnapshot` копируется `latestSnapshot.get()`; это отдельный от reconnect-копии AtomicReference, поэтому `getAndSet(null)` writer-а не стирает состояние для следующего клиента. Reader использует `LimitedLineReader`, `RenderJson.decodeCommand`, затем `onCommand`; немедленный ack добавляется в `acknowledgements`. Writer отдаёт ack приоритетно, иначе сериализует `pendingSnapshot.getAndSet(null)`. Ошибки чтения/записи закрывают только socket; `close()` закрывает server/client sockets и завершает daemon-потоки. Не использовать неограниченный `BufferedReader.readLine()` и не делать блокирующий socket write из `publish`.

- [ ] **Step 5: Run protocol tests repeatedly**

Run: `./gradlew :render-bridge:test --tests 'org.oncraft.render.bridge.*' --rerun-tasks`
Expected: PASS; после 20 повторов reconnect-теста нет зависших потоков и портов.

- [ ] **Step 6: Commit**

```bash
git add render-api/src/main/kotlin/org/oncraft/render/api/LimitedLineReader.kt render-api/src/test/kotlin/org/oncraft/render/api/LimitedLineReaderTest.kt render-bridge/src/main/kotlin/org/oncraft/render/bridge/RenderTcpServer.kt render-bridge/src/test/kotlin/org/oncraft/render/bridge/RenderTcpServerTest.kt
git commit -m "feat: add resilient loopback render bridge"
```

### Task 6: Headless запуск реального ядра

**Files:**
- Create: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/BridgeRuntime.kt`
- Create: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/BridgeMain.kt`
- Create: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/BridgeRuntimeTest.kt`
- Modify: `render-bridge/build.gradle.kts`

**Interfaces:**
- Produces: `BridgeRuntime.publishSnapshot()`, `BridgeRuntime.drainCommands()`, headless `./gradlew :render-bridge:run`.
- Consumes: существующие `RootSlices.bootstrap`, `GameLoop`, `SessionSlices.sessionLoader`, `SnapshotMapper`, `CommandGate`, `RenderTcpServer`.

- [ ] **Step 1: Write failing runtime and determinism tests**

TC-CORE-002: два одинаковых `SystemSession`, seed/журнал одинаковые; один прогон только `startTurn/tick`, второй через `BridgeRuntime` с mapper и gate. Сравнить `state`, `gameTime` и `commandLog.snapshot()`. TC-CORE-003: runtime загружает тестовую систему, делает tick и отдаёт snapshot; тестовый classpath не содержит Compose. Дополнительно проверить, что ack отправляются после `drainCommands`, а snapshot после tick имеет следующий `sequence`.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :render-bridge:test --tests org.oncraft.render.bridge.BridgeRuntimeTest`
Expected: FAIL, `BridgeRuntime` не существует.

- [ ] **Step 3: Implement runtime and headless main**

```kotlin
package org.oncraft.render.bridge

import org.oncraft.session.api.FlightSession

class BridgeRuntime(
    private val session: FlightSession,
    private val mapper: SnapshotMapper,
    private val gate: CommandGate,
    private val server: RenderTcpServer,
) {
    fun publishSnapshot() {
        server.publish(mapper.map(session))
    }

    fun drainCommands() {
        gate.drain(session).forEach(server::sendAck)
    }
}
```

`BridgeMain`:
- `runBlocking { RootSlices.bootstrap(emptyArray()) }`;
- берёт `systemId` из `-Doncraft.systemId`, иначе `galaxy.startSystemId` из текущего `GalaxyEngine`;
- `sessionLoader(systemId) ?: error("System not found: $systemId")`;
- создаёт gate/mapper/server на `-Doncraft.render.port` (по умолчанию 4747), стартует server, публикует начальный полный снапшот;
- создаёт существующий `GameLoop`: `onTick { runtime.publishSnapshot() }`, `onTickBatchDone { runtime.drainCommands() }`, `onWorldTick` вызывает `aggregateTicker.tick(tick)` и `tickReputationDecay`;
- перед `loop()` один раз вызывает `drainCommands()`;
- shutdown hook останавливает loop, закрывает server и `root.session`.

Добавить `application` plugin и `application.mainClass.set("org.oncraft.render.bridge.BridgeMainKt")`. Не добавлять `:ui-desktop` в зависимости.

- [ ] **Step 4: Verify headless execution**

Run: `./gradlew :render-bridge:test :render-bridge:compileKotlin`
Expected: PASS; dependency report не содержит Compose.

Run: `./gradlew :render-bridge:dependencies --configuration runtimeClasspath`
Expected: нет `org.jetbrains.compose` и `:ui-desktop`.

- [ ] **Step 5: Commit**

```bash
git add render-bridge
git commit -m "feat: run real game loop without Compose"
```

### Task 7: Клиент, буфер снапшотов и интерполяция

**Files:**
- Create: `render-lwjgl/build.gradle.kts`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/RenderClient.kt`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/SnapshotInterpolator.kt`
- Create: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/SnapshotInterpolatorTest.kt`
- Modify: `settings.gradle.kts`

**Interfaces:**
- Produces: `RenderClient.consumeLatestSnapshot(): RenderSnapshot?`, `send(command: RenderCommand)`, `ackFor(commandId: String): CommandAck?`, `protocolError(): RenderProtocolError?`, `close()`; `SnapshotInterpolator.offer(snapshot: RenderSnapshot, nowNanos: Long)`, `sample(nowNanos: Long): RenderSnapshot?`.
- Новейший снапшот передаётся через `AtomicReference`; клиент хранит два последних только в render-потоке.

- [ ] **Step 1: Write failing interpolation tests**

Тесты:
1. midpoint позиции `(0,0) → (10,20)` равна `(5,10)`;
2. курс `350° → 10°` идёт через `0°`, а не через `180°`;
3. устаревший `sequence` игнорируется;
4. смена `systemId` атомарно возвращает новую сцену без объектов старой;
5. тела интерполируются по `id`, новые объекты появляются без обращения к отсутствующему старому значению.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :render-lwjgl:test --tests org.oncraft.render.lwjgl.SnapshotInterpolatorTest`
Expected: FAIL, интерполятор отсутствует.

- [ ] **Step 3: Implement pure interpolation**

```kotlin
package org.oncraft.render.lwjgl

import org.oncraft.render.api.*
import kotlin.math.IEEEremainder

class SnapshotInterpolator(private val tickNanos: Long = 33_333_333L) {
    private var previous: RenderSnapshot? = null
    private var current: RenderSnapshot? = null
    private var receivedAt: Long = 0L

    fun offer(snapshot: RenderSnapshot, nowNanos: Long) {
        val old = current
        if (old != null && old.systemId == snapshot.systemId && snapshot.sequence <= old.sequence) return
        previous = if (old?.systemId == snapshot.systemId) old else null
        current = snapshot
        receivedAt = nowNanos
    }

    fun sample(nowNanos: Long): RenderSnapshot? {
        val to = current ?: return null
        val from = previous ?: return to
        val alpha = ((nowNanos - receivedAt).toDouble() / tickNanos).coerceIn(0.0, 1.0).toFloat()
        return interpolate(from, to, alpha)
    }

    private fun interpolate(from: RenderSnapshot, to: RenderSnapshot, alpha: Float): RenderSnapshot {
        val oldShips = from.ships.associateBy { it.id }
        val oldBodies = from.bodies.associateBy { it.id }
        return to.copy(
            ships = to.ships.map { ship ->
                val old = oldShips[ship.id] ?: return@map ship
                ship.copy(position = lerp(old.position, ship.position, alpha),
                    heading = old.heading + IEEEremainder(ship.heading - old.heading, 360.0) * alpha)
            },
            bodies = to.bodies.map { body ->
                val old = oldBodies[body.id] ?: return@map body
                body.copy(position = lerp(old.position, body.position, alpha))
            },
        )
    }

    private fun lerp(a: RenderPoint, b: RenderPoint, t: Float) =
        RenderPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
}
```

- [ ] **Step 4: Implement network client without GL calls**

`LimitedLineReader` находится в `:render-api`, поэтому клиент не зависит от моста и домена:

```kotlin
package org.oncraft.render.lwjgl

import org.oncraft.render.api.*
import java.io.Closeable
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class RenderClient(port: Int = 4747) : Closeable {
    private val socket = Socket(InetAddress.getLoopbackAddress(), port)
    private val writer = socket.getOutputStream().bufferedWriter()
    private val latest = AtomicReference<RenderSnapshot?>()
    private val acknowledgements = ConcurrentHashMap<String, CommandAck>()
    private val lastError = AtomicReference<RenderProtocolError?>()
    @Volatile private var running = true

    private val reader = thread(isDaemon = true, name = "render-client-reader") {
        val lines = LimitedLineReader(socket.getInputStream())
        try {
            while (running) {
                val line = lines.readLine() ?: break
                when (val message = RenderJson.decodeServerMessage(line)) {
                    is RenderSnapshot -> accept(message)
                    is CommandAck -> acknowledgements[message.commandId] = message
                    is RenderProtocolError -> lastError.set(message)
                }
            }
        } catch (_: Exception) {
            if (running) close()
        }
    }

    private fun accept(snapshot: RenderSnapshot) {
        if (snapshot.schemaVersion != RENDER_SCHEMA_VERSION) return
        latest.updateAndGet { old ->
            if (old != null && old.systemId == snapshot.systemId && snapshot.sequence <= old.sequence) old
            else snapshot
        }
    }

    fun consumeLatestSnapshot(): RenderSnapshot? = latest.getAndSet(null)
    fun ackFor(commandId: String): CommandAck? = acknowledgements[commandId]
    fun protocolError(): RenderProtocolError? = lastError.get()

    @Synchronized
    fun send(command: RenderCommand) {
        writer.write(RenderJson.encode(command))
        writer.newLine()
        writer.flush()
    }

    override fun close() {
        running = false
        runCatching { socket.close() }
    }
}
```

Reader не импортирует и не вызывает GLFW/OpenGL. Ack и protocol error доступны через `acknowledgements`/`lastError` для E2E; `send` вызывается render-потоком.

- [ ] **Step 5: Run tests and compile client**

Run: `./gradlew :render-lwjgl:test :render-lwjgl:compileKotlin`
Expected: PASS; ни один тест не открывает окно.

- [ ] **Step 6: Commit**

```bash
git add settings.gradle.kts render-lwjgl
git commit -m "feat: receive and interpolate render snapshots"
```

### Task 8: Живая OpenGL-сцена, камера, свет и игровой ввод

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/OrbitCamera.kt`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/Mesh.kt`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GlRenderer.kt`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt`
- Create: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/OrbitCameraTest.kt`
- Create: `render-lwjgl/src/main/resources/render/basic.vert`
- Create: `render-lwjgl/src/main/resources/render/basic.frag`

**Interfaces:**
- Produces: `./gradlew :render-lwjgl:run`; `OrbitCamera.view(target: Vector3f): Matrix4f`, `OrbitCamera.screenToGround(windowX: Double, windowY: Double, width: Int, height: Int, target: Vector3f): Vector3f?`.
- Все объекты из `RenderSnapshot`: XZ = игровые x/y, масштаб 10 игровых единиц = 1 world unit; Y — высота.

- [ ] **Step 1: Write failing camera and mesh tests**

Проверить камеру: игрок в `(10,0,-20)` остаётся центром `lookAt`, zoom ограничен `10..250`, клик в центр окна пересекает Y=0 в точке цели с допуском `0.001`. Проверить cube: 24 вершины, 36 индексов; sphere: нормали единичной длины, индексы не выходят за массив вершин.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :render-lwjgl:test --tests org.oncraft.render.lwjgl.OrbitCameraTest`
Expected: FAIL, камера и meshes отсутствуют.

- [ ] **Step 3: Implement camera and volume meshes**

```kotlin
package org.oncraft.render.lwjgl

import org.joml.Math
import org.joml.Matrix4f
import org.joml.Vector3f
import kotlin.math.abs

class OrbitCamera {
    var yaw = 0.6f
        private set
    var distance = 70f
        private set

    fun rotate(delta: Float) { yaw += delta }
    fun zoom(delta: Float) { distance = (distance + delta).coerceIn(10f, 250f) }

    fun position(target: Vector3f) = Vector3f(
        target.x + Math.sin(yaw) * distance,
        target.y + distance * 0.7f,
        target.z + Math.cos(yaw) * distance,
    )

    fun view(target: Vector3f): Matrix4f = Matrix4f().lookAt(
        position(target), target, Vector3f(0f, 1f, 0f),
    )

    fun projection(aspect: Float): Matrix4f = Matrix4f().perspective(Math.toRadians(60f), aspect, 0.1f, 2000f)

    fun screenToGround(
        windowX: Double, windowY: Double, width: Int, height: Int, target: Vector3f,
    ): Vector3f? {
        val nx = (2.0 * windowX / width - 1.0).toFloat()
        val ny = (1.0 - 2.0 * windowY / height).toFloat()
        val inverse = projection(width.toFloat() / height).mul(view(target)).invert()
        val near = inverse.transformPosition(Vector3f(nx, ny, -1f))
        val far = inverse.transformPosition(Vector3f(nx, ny, 1f))
        val direction = far.sub(near).normalize()
        if (abs(direction.y) < 0.00001f) return null
        val t = -near.y / direction.y
        if (t < 0f) return null
        return near.add(direction.mul(t))
    }
}
```

`Mesh` хранит `vertices: FloatArray` и `indices: IntArray`; каждая вершина содержит `x,y,z,nx,ny,nz`. `cube()` создаёт шесть граней с отдельными нормалями (24 вершины, 36 индексов). `sphere` строится полностью численно и тестируется без GL:

```kotlin
fun sphere(segments: Int = 24, rings: Int = 12): Mesh {
    val vertices = mutableListOf<Float>()
    val indices = mutableListOf<Int>()
    for (ring in 0..rings) {
        val v = ring.toFloat() / rings
        val phi = Math.PI.toFloat() * v
        for (segment in 0..segments) {
            val u = segment.toFloat() / segments
            val theta = 2f * Math.PI.toFloat() * u
            val x = Math.sin(phi) * Math.cos(theta)
            val y = Math.cos(phi)
            val z = Math.sin(phi) * Math.sin(theta)
            vertices += listOf(x, y, z, x, y, z)
        }
    }
    for (ring in 0 until rings) {
        for (segment in 0 until segments) {
            val a = ring * (segments + 1) + segment
            val b = a + segments + 1
            indices += listOf(a, b, a + 1, a + 1, b, b + 1)
        }
    }
    return Mesh(vertices.toFloatArray(), indices.toIntArray())
}
```

- [ ] **Step 4: Implement shaders and directional + ambient lighting**

Vertex shader принимает `vec3 aPosition/aNormal`, uniforms `mat4 uModel/uView/uProjection`, передаёт world normal и position. Fragment shader:

```glsl
#version 330 core
in vec3 vNormal;
in vec3 vWorldPosition;
uniform vec3 uColor;
uniform vec3 uLightDirection;
out vec4 fragColor;
void main() {
    float diffuse = max(dot(normalize(vNormal), normalize(-uLightDirection)), 0.0);
    float light = 0.25 + 0.75 * diffuse;
    fragColor = vec4(uColor * light, 1.0);
}
```

`GlRenderer` создаёт GLFW window 1280×720, OpenGL 3.3 core, depth test, VAO/VBO/EBO, компилирует shaders с проверкой `GL_COMPILE_STATUS/GL_LINK_STATUS`. Публичная граница: `val window: Long`, `fun shouldClose(): Boolean`, `fun pollEvents()`, `fun draw(snapshot: RenderSnapshot?, camera: OrbitCamera)`, `fun close()`. `draw` переводит `(x,y)` в `(x/10,height,-y/10)`, использует rotationY по курсу, scale по радиусу/10 или размеру корабля, цвет игрока голубой, NPC оранжевый, станции серый. Все GL-вызовы остаются внутри методов, вызываемых main-потоком.

- [ ] **Step 5: Wire the live client and input on the render thread**

```kotlin
fun main() {
    val client = RenderClient()
    val renderer = GlRenderer(1280, 720)
    val camera = OrbitCamera()
    val interpolator = SnapshotInterpolator()
    var target = Vector3f()

    var lastMouseX = 0.0
    glfwSetScrollCallback(renderer.window) { _, _, yOffset ->
        camera.zoom((-yOffset * 5).toFloat())
    }
    glfwSetCursorPosCallback(renderer.window) { window, x, _ ->
        if (glfwGetMouseButton(window, GLFW_MOUSE_BUTTON_RIGHT) == GLFW_PRESS) {
            camera.rotate(((x - lastMouseX) * 0.01).toFloat())
        }
        lastMouseX = x
    }
    glfwSetKeyCallback(renderer.window) { _, key, _, action, _ ->
        if (key == GLFW_KEY_SPACE && action == GLFW_PRESS) {
            client.send(RenderCommand(commandId = UUID.randomUUID().toString(), kind = RenderCommandKind.START_TURN))
        }
    }
    glfwSetMouseButtonCallback(renderer.window) { _, button, action, _ ->
        if (button == GLFW_MOUSE_BUTTON_LEFT && action == GLFW_PRESS) {
            val x = DoubleArray(1)
            val y = DoubleArray(1)
            glfwGetCursorPos(renderer.window, x, y)
            val ground = camera.screenToGround(x[0], y[0], 1280, 720, target) ?: return@glfwSetMouseButtonCallback
            client.send(RenderCommand(
                commandId = UUID.randomUUID().toString(), kind = RenderCommandKind.SET_AUTOPILOT,
                x = (ground.x * 10).roundToInt(), y = (-ground.z * 10).roundToInt(),
            ))
        }
    }

    try {
        while (!renderer.shouldClose()) {
            renderer.pollEvents()
            val now = System.nanoTime()
            client.consumeLatestSnapshot()?.let { interpolator.offer(it, now) }
            val snapshot = interpolator.sample(now)
            snapshot?.ships?.firstOrNull { it.player }?.let {
                target = Vector3f(it.position.x / 10f, 0f, -it.position.y / 10f)
            }
            renderer.draw(snapshot, camera)
        }
    } finally {
        renderer.close()
        client.close()
    }
}
```

GLFW callbacks исполняются через `pollEvents()` в main/render-потоке. Network reader только обновляет `AtomicReference`. При потере соединения последняя сцена остаётся на экране; reconnect выполняется отдельным запуском клиента без busy-retry.

- [ ] **Step 6: Run automated tests, then live TC-INT-001**

Run: `./gradlew :render-lwjgl:test :render-lwjgl:compileKotlin`
Expected: PASS без открытия окна.

Run в двух терминалах: `./gradlew :render-bridge:run`, затем `./gradlew :render-lwjgl:run`.
Expected: игрок, NPC, планеты, станции видны объёмными; камера вращается/приближается; SPACE запускает движение; ЛКМ задаёт автопилот; повтор одного `commandId` в протокольном тесте не даёт второго применения. Оба процесса остановить перед коммитом.

- [ ] **Step 7: Commit**

```bash
git add render-lwjgl
git commit -m "feat: render live game systems with LWJGL"
```

### Task 9: Производительность, покрытие, E2E и документация

**Files:**
- Create: `render-api/src/test/kotlin/org/oncraft/render/api/SerializationBenchmarkTest.kt`
- Modify: `render-api/build.gradle.kts`
- Modify: `render-bridge/build.gradle.kts`
- Modify: `render-lwjgl/build.gradle.kts`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GlRenderer.kt`
- Modify: `docs/adr/002-render-bridge-and-llm.md`
- Modify: `docs/3D-ROADMAP.md`
- Modify: `docs/TD-REGISTRY.md`
- Create: `docs/render-acceptance.md`

**Interfaces:**
- Produces: TC-PERF-001/002 отчёты, JaCoCo gates, задокументированный запуск и статус TD-BRIDGE.

- [ ] **Step 1: Add serialization benchmark without flaky CI assertion**

Тест с `@Tag("performance")` прогревает 1 000 снапшотов по 30 кораблей, измеряет ещё 1 000 сериализаций `System.nanoTime`, сортирует копию длительностей, выводит median/p95, размер сообщения, JDK/OS/CPU в `build/reports/render/serialization.txt`. Assertion `median <= 2ms` включается только при `-Doncraft.perf.assert=true`; обычный CI всегда проверяет корректность снапшотов, но не время.

Run: `./gradlew :render-api:test --tests org.oncraft.render.api.SerializationBenchmarkTest -Doncraft.perf.assert=true`
Expected: median ≤ 2 мс на машине владельца, p95 и окружение записаны. Если не достигнуто: профилировать плоские DTO; Afterburner отдельным измеряемым коммитом; дельты только по отдельному изменению протокола.

- [ ] **Step 2: Add frame benchmark and live acceptance record**

`GlRenderer` накапливает 60 секунд frame times и пишет average FPS/p95 frame time/размер сцены. В `docs/render-acceptance.md` записать дату, commit hash, ОС/GPU/JDK, 1920×1080, 30 кораблей, результат TC-PERF-002 и результат ручного TC-INT-001/002. Не объявлять FPS по ощущениям.

- [ ] **Step 3: Enforce coverage on new modules**

Подключить `jacoco` к трём новым модулям. `jacocoTestCoverageVerification` с `violationRules.rule { limit { counter="LINE"; value="COVEREDRATIO"; minimum="0.80".toBigDecimal() } }` и отдельным `BRANCH ≥ 0.75`; `check.dependsOn` verification. GL-only `GlRenderer` и `LwjglMain` не исключать молча из отчёта: если платформа мешает автоматическому покрытию, зафиксировать исключение и компенсировать тестами client/camera/mesh/interpolator, а общий gate оставить обязательным.

Run: `./gradlew :render-api:check :render-bridge:check :render-lwjgl:check`
Expected: PASS; отчёты доступны в `build/reports/jacoco/test/html/index.html` каждого модуля.

- [ ] **Step 4: Synchronize ADR and roadmap**

ADR-002 переписать как действующее решение: LWJGL разрешён в отдельном процессе репозитория, JSON Lines/TCP зафиксирован для loopback, `RenderSnapshot` живёт в `:render-api`, Compose↔OpenGL interop запрещён, LLM остаётся вне среза, мультиплеер реального времени требует отдельного UDP-based протокола. В roadmap отметить выполненные файлы и проверки, в TD-REGISTRY снять устаревшее «нет RenderSnapshot» и указать оставшийся перенос UI.

- [ ] **Step 5: Run complete acceptance**

Run: `./gradlew test`
Expected: `BUILD SUCCESSFUL`, весь старый и новый набор зелёный.

Run: `./gradlew :render-api:check :render-bridge:check :render-lwjgl:check`
Expected: PASS, нет открытых P0/P1, покрытие прошло gates.

Повторить два процесса для E2E и reconnect; остановить оба. Проверить `git diff --check` и `git status --short`.

- [ ] **Step 6: Commit**

```bash
git add render-api render-bridge render-lwjgl docs/adr/002-render-bridge-and-llm.md docs/3D-ROADMAP.md docs/TD-REGISTRY.md docs/render-acceptance.md
git commit -m "test: verify external render acceptance gates"
```
