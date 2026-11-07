# Render Command Lifecycle Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ограничить command/ACK retention нового рендера, гарантировать очистку `inFlight` и сохранить дедупликацию внутри явного окна terminal outcomes.

**Architecture:** `CommandGate` хранит ограниченную insertion-ordered историю terminal ACK и удаляет связанные classification/landing records при вытеснении. Transport и LWJGL сохраняют самые свежие записи в bounded FIFO/LRU окнах; ожидающие клиентские команды используют отдельную тестируемую bounded queue.

**Tech Stack:** Kotlin, coroutines, Java collections/socket I/O, JUnit 5, Gradle.

## Global Constraints

- Работать только в `oncraft-render-interaction`; `:ui-desktop` не менять.
- `RENDER_SCHEMA_VERSION = 1`, DTO и wire-протокол не менять.
- Дубликат внутри retention window получает исходный terminal ACK; pending/in-flight дубликат получает `ALREADY_PENDING`.
- После вытеснения terminal outcome старый `commandId` может быть принят как новый.
- Обычное исключение завершает команду с `accepted=false`, `code=COMMAND_FAILED`; `CancellationException` пробрасывается, но `inFlight` очищается.
- При переполнении disconnected/client ACK retention вытесняется самая старая запись, не самая новая.
- Не выполнять commit, push или GitHub issue без отдельной просьбы пользователя.
- JDK 17: `C:\Users\User\.jdks\ms-17.0.20.1`.

---

### Task 1: Terminal outcomes и bounded history CommandGate

**Files:**
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/CommandGate.kt`
- Test: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/CommandGateTest.kt`

**Interfaces:**
- Consumes: существующий `CommandGate.submit(RenderCommand)`, `CommandGate.drain(FlightSession)`.
- Produces: `CommandGate(..., completedRetention: Int = 1024)`; terminal `COMMAND_FAILED`; очистка `inFlight` и `completionLandings` в `finally`.

- [x] **Step 1: Добавить failing tests**

Добавить три сценария:

```kotlin
@Test
fun `exception completes command and does not leave it in flight`() {
    val real = session()
    val failing = object : FlightSession by real {
        override fun startTurn(): Result<SystemState> = error("boom")
    }
    val gate = CommandGate()
    val command = RenderCommand(commandId = "failure", kind = RenderCommandKind.START_TURN)
    gate.submit(command)

    val ack = drain(gate, failing).single()

    assertFalse(ack.accepted)
    assertEquals("COMMAND_FAILED", ack.code)
    assertEquals("boom", ack.message)
    assertEquals(ack, gate.submit(command))
}

@Test
fun `cancellation releases in flight command`() {
    val real = session()
    val cancelling = object : FlightSession by real {
        override fun startTurn(): Result<SystemState> = throw CancellationException("stop")
    }
    val gate = CommandGate()
    val command = RenderCommand(commandId = "cancel", kind = RenderCommandKind.START_TURN)
    gate.submit(command)

    assertFailsWith<CancellationException> { drain(gate, cancelling) }

    assertNull(gate.submit(command))
}

@Test
fun `completed retention evicts oldest terminal outcome and preserves newest duplicate`() {
    val gate = CommandGate(completedRetention = 2)
    val commands = listOf("first", "second", "third").map { id ->
        RenderCommand(commandId = id, kind = RenderCommandKind.SET_AUTOPILOT, x = 1, y = 2)
    }
    val acknowledgements = commands.map { command ->
        assertNull(gate.submit(command))
        drain(gate, session()).single()
    }

    assertEquals(acknowledgements.last(), gate.submit(commands.last()))
    assertNull(gate.submit(commands.first()))
}
```

- [x] **Step 2: Подтвердить RED**

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-bridge:test --tests "org.oncraft.render.bridge.CommandGateTest"
```

Expected: исключение вырывается из `drain`, cancellation оставляет `ALREADY_PENDING`, а `completedRetention` отсутствует.

- [x] **Step 3: Реализовать terminal completion и eviction**

Выполнять каждую команду через `try/catch/finally`: обычные исключения преобразовать в `CommandAck(commandId, accepted=false, code="COMMAND_FAILED", message=...)`, cancellation пробросить. В `finally` удалять id из `inFlight` и `completionLandings`.

Все записи terminal ACK делать через `completeLocked(commandId, ack)`:

```kotlin
private fun completeLocked(commandId: String, ack: CommandAck) {
    completed[commandId] = ack
    while (completed.size > completedRetention) {
        val eldest = completed.keys.first()
        completed.remove(eldest)
        locationCommandIds.remove(eldest)
        interactionCommandIds.remove(eldest)
        completionLandings.remove(eldest)
    }
}
```

Проверить `completedRetention > 0` в `init`.

- [x] **Step 4: Проверить gate regression suite**

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-bridge:test --tests "org.oncraft.render.bridge.CommandGateTest" --tests "org.oncraft.render.bridge.BridgeRuntimeTest"
```

Expected: PASS; прежние duplicate ACK и ACK-before-snapshot сохранены.

### Task 2: Bounded disconnected ACK retention

**Files:**
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/RenderTcpServer.kt`
- Test: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/RenderTcpServerTest.kt`

**Interfaces:**
- Consumes: `RenderTcpServer.sendAck(CommandAck)` без активного клиента.
- Produces: `RenderTcpServer(..., disconnectedAckRetention: Int = 256)`; FIFO eviction старейшего ACK.

- [x] **Step 1: Добавить failing reconnect test**

```kotlin
@Test
fun `disconnected acknowledgements retain newest bounded window`() {
    val server = RenderTcpServer(0, { null }, disconnectedAckRetention = 2)
    server.start()
    try {
        listOf("first", "second", "third").forEach {
            server.sendAck(CommandAck(commandId = it, accepted = true))
        }

        connect(server.localPort).use { client ->
            assertEquals("second", assertIs<CommandAck>(RenderJson.decodeServerMessage(client.reader.readLine())).commandId)
            assertEquals("third", assertIs<CommandAck>(RenderJson.decodeServerMessage(client.reader.readLine())).commandId)
            client.socket.soTimeout = 200
            assertEquals(null, runCatching { client.reader.readLine() }.getOrNull())
        }
    } finally {
        server.close()
    }
}
```

- [x] **Step 2: Подтвердить RED**

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-bridge:test --tests "org.oncraft.render.bridge.RenderTcpServerTest"
```

Expected: параметр retention отсутствует; текущая политика `offer` отбрасывает новейший ACK.

- [x] **Step 3: Сохранять новейшие ACK**

Создать `pendingAcks` с `disconnectedAckRetention` и под `clientLock` при полной очереди выполнить `poll()` перед повторным `offer(ack)`. Проверить положительную ёмкость.

- [x] **Step 4: Проверить transport suite**

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-bridge:test --tests "org.oncraft.render.bridge.RenderTcpServerTest" --tests "org.oncraft.render.bridge.ExternalInteractionE2ETest"
```

Expected: PASS; reconnect получает новейшие ACK и полный snapshot.

### Task 3: Bounded client ACK и pending commands

**Files:**
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/RenderClient.kt`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/PendingCommandQueue.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt`
- Test: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/RenderClientTest.kt`
- Create: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/PendingCommandQueueTest.kt`

**Interfaces:**
- Consumes: `RenderClient.ackFor(commandId)`, `CommandFeedbackReducer` input из пар command/ACK.
- Produces: `RenderClient(..., acknowledgementRetention: Int = 1024)`; `PendingCommandQueue.add`, `drainAcknowledged`.

- [x] **Step 1: Добавить failing tests**

В `RenderClientTest` отправить `first`, `second`, `third` через `FakeServer` в клиент с `acknowledgementRetention=2`; после получения `third` проверить `first == null`, `second != null`.

В `PendingCommandQueueTest` проверить:

```kotlin
@Test
fun `queue evicts oldest pending command and drains acknowledged remainder`() {
    val queue = PendingCommandQueue(retention = 2)
    val commands = listOf("first", "second", "third").map {
        RenderCommand(commandId = it, kind = RenderCommandKind.START_TURN)
    }
    commands.forEach(queue::add)

    val drained = queue.drainAcknowledged { id ->
        if (id == "third") CommandAck(commandId = id, accepted = true) else null
    }

    assertEquals(listOf("third"), drained.map { it.first.commandId })
    val second = queue.drainAcknowledged { id ->
        if (id == "second") CommandAck(commandId = id, accepted = true) else null
    }
    assertEquals(listOf("second"), second.map { it.first.commandId })
    assertTrue(queue.drainAcknowledged { null }.isEmpty())
}
```

Первый `first` вытеснен при добавлении `third`; `second` остаётся в очереди до собственного ACK.

- [x] **Step 2: Подтвердить RED**

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-lwjgl:test --tests "org.oncraft.render.lwjgl.RenderClientTest" --tests "org.oncraft.render.lwjgl.PendingCommandQueueTest"
```

Expected: отсутствуют retention parameter и `PendingCommandQueue`.

- [x] **Step 3: Реализовать bounded client state**

`RenderClient` хранит `LinkedHashMap<String, CommandAck>` под отдельным lock; после каждого добавления удалять eldest при превышении retention. `ackFor` читает под тем же lock.

`PendingCommandQueue` использует `ArrayDeque<RenderCommand>`, при `add` вытесняет первый элемент при достижении ёмкости. `drainAcknowledged` повторяет текущий iterator/remove алгоритм `LwjglMain` и возвращает пары для feedback. `LwjglMain` делегирует очереди add/drain без изменения окна и modal acknowledgement.

- [x] **Step 4: Проверить LWJGL suite**

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-lwjgl:test
```

Expected: PASS; socket behavior и command feedback сохранены.

### Task 4: Полная проверка и roadmap

**Files:**
- Modify: `docs/superpowers/plans/2026-11-01-render-interaction-architecture.md`
- Modify: `docs/superpowers/plans/2026-11-01-render-command-lifecycle.md`

- [x] **Step 1: Запустить все связанные тесты и coverage**

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :slices-session:test :render-api:test :render-bridge:test :render-lwjgl:test
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-api:jacocoTestCoverageVerification :render-bridge:jacocoTestCoverageVerification :render-lwjgl:jacocoTestCoverageVerification
```

Expected: BUILD SUCCESSFUL; нулевые failures/errors; LINE >= 80%, BRANCH >= 75%.

- [x] **Step 2: Проверить diff и отметить milestone 3**

```bash
git diff --check
git status --short
git diff -- render-api ui-desktop
```

Expected: только milestone 1–3 файлы; нет изменений protocol DTO и `:ui-desktop`; нет whitespace errors. Ветку и worktree сохранить без коммита.
