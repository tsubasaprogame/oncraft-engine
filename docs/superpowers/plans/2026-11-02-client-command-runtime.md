# Client Command Runtime Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** Объединить client command submission, terminal ACK fan-out и window-title feedback в одной headless-границе с двумя входами `submit` и `advance`.

**Architecture:** `ClientCommandRuntime` владеет существующими `PendingCommandQueue` и `CommandFeedbackReducer`, получает socket-зависимости через `ClientCommandTransport` и передаёт terminal ACK напрямую interaction consumer. `RenderClient` остаётся socket/schema/ACK adapter; `LwjglMain` только устанавливает возвращённые заголовки и больше не маршрутизирует ACK вручную.

**Tech Stack:** Kotlin, JUnit 5, Gradle, LWJGL/GLFW только в вызывающем коде, существующие render DTO.

## Global Constraints

- Работать только в `:render-lwjgl`; DTO, `RENDER_SCHEMA_VERSION` и JSON Lines/TCP-протокол не менять.
- Публичная граница: `submit(commands: List<RenderCommand>): String?` и `advance(snapshot: RenderSnapshot?): String?`.
- Пустой batch ничего не отправляет и не меняет feedback.
- Каждый drained terminal ACK передаётся interaction consumer; повторный drain не дублирует ACK.
- Pending retention остаётся bounded и равен 1024 по умолчанию.
- Protocol error имеет приоритет над command/location title; rejection остаётся до следующего непустого batch.
- Не менять взлёт, посадку, автопилот, физику, combat/location semantics и draw path.
- Не добавлять generic event bus, списки потребителей или новые зависимости.
- Не выполнять commit, push или дополнительные GitHub-изменения без отдельной просьбы пользователя.
- Покрытие `:render-lwjgl`: LINE >= 80%, BRANCH >= 75%.
- JDK 17: `C:\Users\User\.jdks\ms-17.0.20.1`.

---

### Task 1: Headless command/ACK boundary

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/ClientCommandRuntime.kt`
- Create: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/ClientCommandRuntimeTest.kt`
- Delete after behavior transfer: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/PendingCommandQueueTest.kt`
- Delete after behavior transfer: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/CommandFeedbackReducerTest.kt`

**Interfaces:**
- Consumes: `PendingCommandQueue.add/drainAcknowledged`, `CommandFeedbackReducer.beginCommandBatch/reduce`, `LocationPresentation.title`.
- Produces: `ClientCommandTransport.send/ackFor/protocolError`, `RenderClientCommandTransport`, `ClientCommandRuntime.submit/advance`.

- [x] **Step 1: Написать failing boundary-тесты**

Создать `ClientCommandRuntimeTest` с recording transport:

```kotlin
private class FakeTransport : ClientCommandTransport {
    val sent = mutableListOf<RenderCommand>()
    val acknowledgements = mutableMapOf<String, CommandAck>()
    var error: RenderProtocolError? = null

    override fun send(command: RenderCommand) {
        sent += command
    }

    override fun ackFor(commandId: String): CommandAck? = acknowledgements[commandId]

    override fun protocolError(): RenderProtocolError? = error
}
```

Добавить сценарии с фактическими проверками:

```kotlin
@Test
fun `batch sends in order and terminal ack reaches interaction once`() {
    val transport = FakeTransport()
    val interactionAcks = mutableListOf<CommandAck>()
    val runtime = ClientCommandRuntime(transport, interactionAcks::add)
    val commands = listOf(command("first"), command("second"))

    assertEquals("OnCraft — external renderer", runtime.submit(commands))
    assertEquals(commands, transport.sent)
    assertNull(runtime.submit(emptyList()))

    transport.acknowledgements["second"] = CommandAck(
        commandId = "second",
        accepted = false,
        code = "DOMAIN_REJECTED",
    )
    assertEquals(
        "OnCraft — REJECTED START_TURN — DOMAIN_REJECTED",
        runtime.advance(null),
    )
    assertEquals(listOf("second"), interactionAcks.map { it.commandId })
    assertEquals("OnCraft — REJECTED START_TURN — DOMAIN_REJECTED", runtime.advance(null))
    assertEquals(listOf("second"), interactionAcks.map { it.commandId })
}

@Test
fun `bounded pending retention evicts only eldest command`() {
    val transport = FakeTransport()
    val interactionAcks = mutableListOf<CommandAck>()
    val runtime = ClientCommandRuntime(transport, interactionAcks::add, pendingRetention = 2)
    runtime.submit(listOf(command("first"), command("second"), command("third")))
    transport.acknowledgements += mapOf(
        "first" to CommandAck(commandId = "first", accepted = true),
        "second" to CommandAck(commandId = "second", accepted = true),
        "third" to CommandAck(commandId = "third", accepted = true),
    )

    assertEquals("OnCraft — ACK START_TURN", runtime.advance(null))
    assertEquals(listOf("second", "third"), interactionAcks.map { it.commandId })
}

@Test
fun `protocol error wins until recovery and new batch does not clear it`() {
    val transport = FakeTransport()
    val runtime = ClientCommandRuntime(transport, acknowledgeInteraction = {})
    transport.error = RenderProtocolError(code = "LOCATION_REFRESH_FAILED", message = "Unavailable")
    val errorTitle = "OnCraft — ERROR LOCATION_REFRESH_FAILED: Unavailable"

    assertEquals(errorTitle, runtime.advance(snapshot()))
    runtime.submit(listOf(command("next")))
    assertEquals(errorTitle, runtime.advance(snapshot()))

    transport.error = null
    transport.acknowledgements["next"] = CommandAck(commandId = "next", accepted = true)
    assertEquals("OnCraft — ACK START_TURN", runtime.advance(null))
    assertEquals(LocationPresentation(snapshot()).title, runtime.advance(snapshot()))
}
```

Добавить отдельный тест: accepted ACK сначала возвращает `OnCraft — ACK START_TURN`, rejected ACK остаётся видимым после более позднего accepted ACK и очищается только следующим непустым `submit`. Фикстура `command(id)` создаёт `RenderCommand(commandId = id, kind = START_TURN)`; `snapshot()` создаёт минимальный `RenderSnapshot` с `RenderLocation(kind = SPACE)` и необходимыми обязательными полями по образцу существующих render-тестов.

- [x] **Step 2: Убедиться, что тест не компилируется**

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-lwjgl:compileTestKotlin
```

Expected: FAIL с `Unresolved reference 'ClientCommandRuntime'` и `Unresolved reference 'ClientCommandTransport'`.

- [x] **Step 3: Добавить минимальную реализацию**

```kotlin
package org.oncraft.render.lwjgl

import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderSnapshot

internal interface ClientCommandTransport {
    fun send(command: RenderCommand)
    fun ackFor(commandId: String): CommandAck?
    fun protocolError(): RenderProtocolError?
}

internal class RenderClientCommandTransport(
    private val client: RenderClient,
) : ClientCommandTransport {
    override fun send(command: RenderCommand) = client.send(command)
    override fun ackFor(commandId: String): CommandAck? = client.ackFor(commandId)
    override fun protocolError(): RenderProtocolError? = client.protocolError()
}

internal class ClientCommandRuntime(
    private val transport: ClientCommandTransport,
    private val acknowledgeInteraction: (CommandAck) -> Unit,
    pendingRetention: Int = 1024,
) {
    private val pendingCommands = PendingCommandQueue(pendingRetention)
    private val feedback = CommandFeedbackReducer()

    fun submit(commands: List<RenderCommand>): String? {
        if (commands.isEmpty()) return null
        val title = feedback.beginCommandBatch()
        commands.forEach { command ->
            pendingCommands.add(command)
            transport.send(command)
        }
        return title
    }

    fun advance(snapshot: RenderSnapshot?): String? {
        val terminalAcks = pendingCommands.drainAcknowledged(transport::ackFor)
        terminalAcks.forEach { (_, ack) -> acknowledgeInteraction(ack) }
        return feedback.reduce(terminalAcks, transport.protocolError())
            ?: snapshot?.let { LocationPresentation(it).title }
    }
}
```

- [x] **Step 4: Перенести поведение и удалить старые shallow-тесты**

После зелёного boundary-набора удалить `PendingCommandQueueTest.kt` и `CommandFeedbackReducerTest.kt`: retention, ordering, rejection precedence/reset и protocol precedence теперь проверяются через `ClientCommandRuntime`. Сами production-классы оставить как внутренние детали runtime.

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-lwjgl:test --tests "org.oncraft.render.lwjgl.ClientCommandRuntimeTest"
```

Expected: BUILD SUCCESSFUL; все boundary-сценарии PASS без старых shallow-тестов.

### Task 2: Подключить главный цикл и проверить модуль

**Files:**
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt:49-86`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt:210-232`
- Test: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/ClientCommandRuntimeTest.kt`

**Interfaces:**
- Consumes: `RenderClientCommandTransport(client)`, `ClientCommandRuntime.submit/advance`, `InteractionModalController.acknowledge`.
- Produces: единственный production-путь command/ACK/title orchestration; GLFW остаётся только в `LwjglMain`.

- [x] **Step 1: Заменить ручную сборку command-зависимостей**

После создания `interactionInput` создать:

```kotlin
val commandRuntime = ClientCommandRuntime(
    transport = RenderClientCommandTransport(client),
    acknowledgeInteraction = interactionInput::acknowledge,
)
```

Удалить `PendingCommandQueue`, `CommandFeedbackReducer`, старое тело `updateWindowTitle` и ручной `terminalAcks.forEach`. Оставить единый helper:

```kotlin
fun sendAll(commands: List<RenderCommand>) {
    commandRuntime.submit(commands)?.let { title ->
        glfwSetWindowTitle(renderer.window, title)
    }
}
```

- [x] **Step 2: Заменить кадровый ACK/title drain**

В конце каждого кадра вызвать:

```kotlin
commandRuntime.advance(frameSnapshot)?.let { title ->
    glfwSetWindowTitle(renderer.window, title)
}
```

Не менять соседние вызовы `snapshotRuntime.advance`, location input, combat input, `renderer.draw` или вычисления координат.

- [x] **Step 3: Проверить модуль и отсутствие обходного production-пути**

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-lwjgl:test :render-lwjgl:jacocoTestCoverageVerification
```

Expected: BUILD SUCCESSFUL; coverage thresholds соблюдены. В `LwjglMain.kt` не остаётся `PendingCommandQueue`, `CommandFeedbackReducer`, `drainAcknowledged` или `interactionInput.acknowledge`; эти концепции доступны только через `ClientCommandRuntime`.

- [x] **Step 4: Запустить полный набор связанных проверок**

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :slices-session:test :render-api:test :render-bridge:test :render-lwjgl:test :render-api:jacocoTestCoverageVerification :render-bridge:jacocoTestCoverageVerification :render-lwjgl:jacocoTestCoverageVerification
git diff --check
git status --short --branch
```

Expected: BUILD SUCCESSFUL; нулевые test failures/errors; coverage thresholds соблюдены; diff ограничен планом, `ClientCommandRuntime.kt`, `LwjglMain.kt`, новым boundary-тестом и удалением двух перенесённых shallow-тестов.
