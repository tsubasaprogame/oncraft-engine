# Render Interaction Boundary Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** Объединить dispatch, dialogue identity, eligibility и projection нового рендера в одной границе и перевести activity lifecycle на `QuestSession` без смены wire-протокола.

**Architecture:** `InteractionBoundary` становится единственным renderer-facing адаптером между `CommandGate`/`BridgeRuntime` и доменными `InteractionSession` + `QuestSession`. `CommandGate` только ставит команды в очередь и применяет их на границе тика; `BridgeRuntime` только публикует актуальную immutable projection.

**Tech Stack:** Kotlin, coroutines, JUnit 5, Gradle, существующие `session-api`, `slices-session`, `render-api`, `render-bridge`.

## Global Constraints

- Работать в `oncraft-render-interaction`; `:ui-desktop` не менять.
- `RENDER_SCHEMA_VERSION = 1` и DTO `:render-api` не менять.
- Сохранить facility gating, ACK semantics, reconnect и событийное обновление из milestone 1.
- Все accepted activity lifecycle commands нового рендера проходят через `QuestSession.dispatch` с revision из `QuestSession.snapshot`.
- Не выполнять commit, push или GitHub issue без отдельной просьбы пользователя.
- JDK 17: `C:\Users\User\.jdks\ms-17.0.20.1`.

---

### Task 1: Зафиксировать boundary contract и revision projection

**Files:**
- Create: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/InteractionBoundaryTest.kt`
- Modify: `session-api/src/main/kotlin/org/oncraft/session/api/quest/QuestSession.kt`
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/slices/session/quest/QuestSessionImpl.kt`
- Test: `slices-session/src/test/kotlin/org/oncraft/app/slices/session/quest/QuestSessionContractTest.kt`

**Interfaces:**
- Consumes: `QuestSession.dispatch(QuestCommand)`, `QuestSession.snapshot(activityId)`, `interactionFixture()`.
- Produces: `QuestSnapshot.progress: Int`; boundary-сценарии accept/choose/turn-in, duplicate conflict, facility gating и dialogue identity.

- [x] **Step 1: Добавить failing boundary tests**

Создать тесты на `InteractionBoundary.dispatch(RenderCommand)`, `refresh()`, `current()`:

```kotlin
@Test
fun `activity lifecycle uses quest session and preserves duplicate conflict`() = runBlocking {
    val fixture = interactionFixture()
    val boundary = fixture.boundary
    try {
        val accept = RenderCommand(
            commandId = "boundary-accept",
            kind = RenderCommandKind.ACCEPT_ACTIVITY,
            targetId = INTERACTION_QUEST,
        )
        assertIs<Result.Success<*>>(boundary.dispatch(accept))
        assertNull(boundary.refresh())
        assertEquals("choose", boundary.current().activities.single { it.activityId == INTERACTION_QUEST }.currentStepId)

        val conflict = accept.copy(kind = RenderCommandKind.CHOOSE_ACTIVITY, choiceId = "go")
        assertIs<Result.Failure>(boundary.dispatch(conflict))
        assertNull(boundary.refresh())
        assertEquals("choose", boundary.current().activities.single { it.activityId == INTERACTION_QUEST }.currentStepId)
    } finally {
        fixture.close()
    }
}
```

Добавить отдельный тест полного accept/choose/turn-in и тест, что `refresh()` проецирует `progress` из `QuestSession`.

- [x] **Step 2: Запустить тест и подтвердить RED**

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-bridge:compileTestKotlin
```

Expected: FAIL с `Unresolved reference 'InteractionBoundary'` до реализации.

- [x] **Step 3: Расширить QuestSnapshot только необходимым progress**

```kotlin
data class QuestSnapshot(
    val activityId: String,
    val revision: Long,
    val status: QuestStatus,
    val currentStepId: String?,
    val questStats: Map<String, Int>,
    val stringStats: Map<String, String>,
    val flags: Set<String>,
    val credits: Long,
    val choices: List<QuestChoice>,
    val tracked: Boolean = false,
    val readyToTurnIn: Boolean = false,
    val progress: Int = 0,
)
```

В `QuestSessionImpl.snapshot` передать `progress = active?.progress ?: 0`. Добавить в `QuestSessionContractTest` проверку ненулевого progress через fixture с активной activity.

- [x] **Step 4: Проверить доменный контракт**

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :slices-session:test --tests "org.oncraft.app.slices.session.quest.QuestSessionContractTest"
```

Expected: PASS.

### Task 2: Реализовать единый InteractionBoundary

**Files:**
- Create: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/InteractionBoundary.kt`
- Delete: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/InteractionSnapshotProvider.kt`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/CommandGate.kt`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/BridgeRuntime.kt`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/BridgeMain.kt`
- Test: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/InteractionBoundaryTest.kt`

**Interfaces:**
- Consumes: `InteractionSession`, `QuestSession`, `PlayerEngine`, `DialogueEngineAPI`, `GalaxyEngineAPI`, `ActivityRegistry`, `ActivitySlices.awaitIdle()`.
- Produces:

```kotlin
class InteractionBoundary(
    private val interactions: InteractionSession,
    private val quests: QuestSession,
    private val activities: ActivitySlices,
    private val players: PlayerEngine,
    private val dialogues: DialogueEngineAPI,
    private val galaxy: GalaxyEngineAPI,
    private val activityRegistry: ActivityRegistry,
) {
    suspend fun dispatch(command: RenderCommand): Result<*>
    suspend fun refresh(): RenderProtocolError?
    fun current(): RenderInteraction
    suspend fun invalidateDialogue()
}
```

- [x] **Step 1: Перенести projection в boundary**

Перенести dialogue/activity mapping из `InteractionSnapshotProvider`. Для activity использовать `QuestSnapshot`: status, currentStepId, progress, readyToTurnIn и choices. `canAccept`/`canTurnIn` получать из `interactions.activityEligibility`. Membership вычислять из `QuestStatus`, repeatable и текущего facility. Сохранить `activities.awaitIdle()` и существующий `INTERACTION_REFRESH_FAILED` retry contract.

```kotlin
val quest = quests.snapshot(activity.id)
val enabled = quest.choices.filterNot { it.hideIfLocked && !it.available }.map {
    RenderChoice(id = it.id, text = it.text, enabled = it.available)
}
```

- [x] **Step 2: Перенести dialogue identity и dispatch**

`activeDialogueSessionId` хранится только в `InteractionBoundary`. `dispatch` обрабатывает start/choose/close dialogue, повторный start возвращает success без новой сессии, terminal choose и close очищают identity. `invalidateDialogue` закрывает активную доменную сессию и очищает identity. Hub lookup переносится из `CommandGate` без изменения WrongLocation failures.

- [x] **Step 3: Перевести activity commands на QuestSession**

Для accept/turn-in сначала проверять `activityEligibility`; отклонённые facility/domain cases направлять в существующий `InteractionSession` для сохранения ошибки без мутации. Accepted path переводить в `QuestCommand.Accept`, `Choose`, `CompleteTurnIn` с `expectedRevision = quests.snapshot(activityId).revision`; `QuestOutcome.accepted = false` преобразовывать в `Result.Failure(OnCraftError.DialogueActionFailed)` без повторной мутации.

- [x] **Step 4: Упростить CommandGate и BridgeRuntime**

`CommandGate` получает `interactionBoundary: InteractionBoundary?`; `drainInteraction` делает только `resultAck(command.commandId, boundary.dispatch(command))`. Удалить dialogue identity и hub lookup из gate. Location invalidation вызывает `boundary.invalidateDialogue()`. `BridgeRuntime` вызывает `interactionProvider.refresh()` без sessionId и больше не синхронизирует dialogue identity через gate.

- [x] **Step 5: Подключить один экземпляр в production и fixtures**

В `BridgeMain` создать boundary до `CommandGate` и передать тот же экземпляр в gate и runtime. В test fixtures создать реальный `QuestSessionImpl` и один shared boundary. Заменить проверки `gate.activeDialogueSessionId()` на refresh/current boundary.

- [x] **Step 6: Проверить boundary и interaction regression suite**

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-bridge:test --tests "org.oncraft.render.bridge.InteractionBoundaryTest" --tests "org.oncraft.render.bridge.CommandGateTest" --tests "org.oncraft.render.bridge.BridgeRuntimeTest" --tests "org.oncraft.render.bridge.ExternalInteractionE2ETest"
```

Expected: PASS, включая wrong facility, duplicate ACK, dialogue reconnect, leave/takeoff invalidation и событийное обновление.

### Task 3: Проверить весь новый рендер и закрыть milestone 2

**Files:**
- Modify: `docs/superpowers/plans/2026-11-01-render-interaction-architecture.md`
- Modify: `docs/superpowers/plans/2026-11-01-render-interaction-boundary.md`

- [x] **Step 1: Запустить доменные и render tests**

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :slices-session:test --tests "org.oncraft.app.slices.session.quest.QuestSessionContractTest" :render-api:test :render-bridge:test :render-lwjgl:test
```

Expected: BUILD SUCCESSFUL, нулевые failures/errors.

- [x] **Step 2: Проверить coverage**

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-api:jacocoTestCoverageVerification :render-bridge:jacocoTestCoverageVerification :render-lwjgl:jacocoTestCoverageVerification
```

Expected: LINE >= 80%, BRANCH >= 75% в каждом render-модуле.

- [x] **Step 3: Проверить diff и обновить дорожную карту**

```bash
git diff --check
git status --short
```

Expected: только milestone 1 + milestone 2 файлы; нет изменений `:ui-desktop`, нет whitespace errors. Отметить milestone 2 выполненным и сохранить ветку без коммита.
