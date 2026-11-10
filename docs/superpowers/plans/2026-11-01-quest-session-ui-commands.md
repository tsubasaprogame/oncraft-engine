# Quest Session UI Commands Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Перевести все команды существующих панелей квестов в `:ui-desktop` на `QuestSession`, закрыв lifecycle, выбор, мини-игры и текстовый ввод без изменения save v1.

**Architecture:** `QuestSession` остаётся единственной командной границей: сначала расширяются команды lifecycle, затем небольшой UI-helper читает текущую ревизию и создаёт детерминированный `commandId` через `EventFactory.nextId()`. Compose по-прежнему получает статический контент из registry и реактивный `PlayerState`; этот PR меняет только командный путь. Read-only проекции сцен/чата/статов, social/finale и live map/battle — отдельные PR с собственными контрактами.

**Tech Stack:** Kotlin 2.1.20, JDK 17, Gradle 8.13, JUnit 5, корутины, Compose Desktop, существующие `QuestSession`, `ActivitySlices`, `ActivityEngine`, `PlayerEngine`, `EventFactory`.

## Global Constraints

- Не изменять `SaveFormat.CURRENT_VERSION`, `SaveFormat.kt`, `SaveMigrator.kt`, save/replay JSON-схему или `content/`; единственная поддерживаемая версия сохранения — `1`.
- Не добавлять миграции, persistent dedup или replay persistence для `commandId`; dedup остаётся только внутри одного `QuestSessionImpl`.
- Ревизия — `PlayerState.version`. Каждая успешная запись lifecycle увеличивает её в той же записи состояния; rewards/actions могут увеличить её дополнительно.
- Не использовать `runBlocking` в production, wall clock, `Random.Default` или UUID для команд. ID создаёт только `EventFactory.nextId()`.
- `session-api` не получает новых Gradle-зависимостей: публичные DTO используют только `String`, примитивы, коллекции и собственные enum/sealed types.
- Старые `ActivitySlices` остаются доступны для движка, диалогов, save/load и тестов. В этом PR из `:ui-desktop/src/main` уходят только прямые квестовые вызовы `activitySlices`.
- Не переносить в этот PR read-only projection сцен/чата/статов, social/finale, render-bridge, live map/battle или перенос предметов. Они требуют отдельных планов и не должны незаметно расширять diff.
- Не ослаблять существующие characterization assertions. `CorelibWalkthroughUiTest` сохраняет все три сценария и проверки наград, флагов и шагов.
- JDK: `export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"; export PATH="$JAVA_HOME/bin:$PATH"`.
- Каждый коммит содержит только перечисленные файлы; чужие изменения не staging.

## File Structure

- Modify `session-api/src/main/kotlin/org/oncraft/session/api/quest/QuestSession.kt` — команды `Abandon`, `Restart`, `ToggleTracked`, `CompleteTurnIn`; snapshot-флаги `tracked` и `readyToTurnIn`.
- Modify `slices-session/src/main/kotlin/org/oncraft/app/slices/session/quest/QuestSessionImpl.kt` — адаптация новых команд и projection новых флагов.
- Modify `slices-session/src/main/kotlin/org/oncraft/app/slices/session/activity/ActivitySlices.kt` — инкремент `PlayerState.version` для всех успешных lifecycle-записей; атомарные group-aware lifecycle-записи после review.
- Modify `player-engine/src/main/kotlin/org/oncraft/player/engine/PlayerEngine.kt` — общий commit для `restore`/`updateActive`, read–transform–commit под `restoreMutex`.
- Modify `slices-session/src/test/kotlin/org/oncraft/app/slices/session/quest/QuestSessionContractTest.kt` — контракт lifecycle и ревизий, детерминированное interleaving-покрытие и co-op lifecycle.
- Create `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/quest/QuestUiCommands.kt` — чтение текущей ревизии и создание команд с `EventFactory.nextId()`.
- Create `ui-desktop/src/test/kotlin/org/oncraft/ui/desktop/quest/QuestUiCommandsTest.kt` — тест helper без Compose.
- Modify `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/activity/ActivityDetailHost.kt` — все квестовые callbacks через `QuestSession`.
- Modify `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/tasks/TasksListHost.kt` — track/restart через `QuestSession`.
- Modify `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/QuestActivityScreen.kt` — callback и компонент ввода `InputSpec`.
- Create `ui-desktop/src/test/kotlin/org/oncraft/ui/desktop/uitest/QuestInputBarUiTest.kt` — headless-проверки текстового и числового ввода.
- Modify `ui-desktop/src/test/kotlin/org/oncraft/ui/desktop/uitest/CorelibWalkthroughUiTest.kt` — существующее прохождение через `QuestSession`.
- Create `docs/superpowers/plans/2026-11-01-quest-session-ui-commands.md` — этот план.

---

### Task 1: Lifecycle-команды и корректные ревизии

**Files:**
- Modify: `session-api/src/main/kotlin/org/oncraft/session/api/quest/QuestSession.kt`
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/slices/session/quest/QuestSessionImpl.kt`
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/slices/session/activity/ActivitySlices.kt:341-459`
- Modify: `slices-session/src/test/kotlin/org/oncraft/app/slices/session/quest/QuestSessionContractTest.kt`

**Interfaces:**
- Consumes: существующие `ActivitySlices.abandon(String)`, `restart(String, Activity)`, `toggleTracked(String)`, `completeTurnIn(String)` и `ActivityRegistry.get(String)`.
- Produces: `QuestCommand.Abandon`, `Restart`, `ToggleTracked`, `CompleteTurnIn`; `QuestSnapshot.tracked: Boolean`, `QuestSnapshot.readyToTurnIn: Boolean`.

- [ ] **Step 1: Write the failing lifecycle contract test**

Добавить в `QuestSessionContractTest.kt` отдельный тест, используя существующие `fixture`, `loadActivity`, `ACTIVITY_ID` и `dispatch`:

```kotlin
@Test
fun `lifecycle commands preserve revision and snapshot guarantees`() = runBlocking {
    val fixture = fixture(loadActivity())
    try {
        val initial = fixture.quests.snapshot(ACTIVITY_ID)
        dispatch(
            fixture.quests,
            QuestCommand.Accept("lifecycle-accept", ACTIVITY_ID, initial.revision),
        )
        val accepted = fixture.quests.snapshot(ACTIVITY_ID)
        assertTrue(accepted.tracked)
        assertFalse(accepted.readyToTurnIn)

        val tracked = dispatch(
            fixture.quests,
            QuestCommand.ToggleTracked("lifecycle-track", ACTIVITY_ID, accepted.revision),
        )
        assertTrue(tracked.revision > accepted.revision)
        assertFalse(fixture.quests.snapshot(ACTIVITY_ID).tracked)

        val abandoned = dispatch(
            fixture.quests,
            QuestCommand.Abandon("lifecycle-abandon", ACTIVITY_ID, tracked.revision),
        )
        assertTrue(abandoned.revision > tracked.revision)
        assertEquals(QuestStatus.NOT_STARTED, fixture.quests.snapshot(ACTIVITY_ID).status)

        val restarted = dispatch(
            fixture.quests,
            QuestCommand.Restart("lifecycle-restart", ACTIVITY_ID, abandoned.revision),
        )
        val afterRestart = fixture.quests.snapshot(ACTIVITY_ID)
        assertTrue(restarted.revision > abandoned.revision)
        assertEquals(QuestStatus.ACTIVE, afterRestart.status)
        assertFalse(afterRestart.tracked)

        val rejected = fixture.quests.dispatch(
            QuestCommand.CompleteTurnIn(
                commandId = "lifecycle-turn-in-too-early",
                activityId = ACTIVITY_ID,
                expectedRevision = afterRestart.revision,
            )
        )
        assertFalse(rejected.accepted)
        assertEquals(QuestRejection.COMMAND_REJECTED, rejected.rejection)
        assertEquals(afterRestart, fixture.quests.snapshot(ACTIVITY_ID))
    } finally {
        fixture.slices.close()
    }
}
```

- [ ] **Step 2: Run the test to verify RED**

Run:

```bash
./gradlew :slices-session:test --tests '*QuestSessionContractTest.lifecycle commands*' --rerun-tasks --console=plain
```

Expected: compilation FAIL на отсутствующих `QuestCommand.ToggleTracked`, `Abandon`, `Restart`, `CompleteTurnIn` и snapshot-полях.

- [ ] **Step 3: Add public commands and snapshot fields**

В `QuestSession.kt` добавить в `QuestCommand`:

```kotlin
data class Abandon(
    override val commandId: String,
    override val activityId: String,
    override val expectedRevision: Long,
) : QuestCommand

data class Restart(
    override val commandId: String,
    override val activityId: String,
    override val expectedRevision: Long,
) : QuestCommand

data class ToggleTracked(
    override val commandId: String,
    override val activityId: String,
    override val expectedRevision: Long,
) : QuestCommand

data class CompleteTurnIn(
    override val commandId: String,
    override val activityId: String,
    override val expectedRevision: Long,
) : QuestCommand
```

В `QuestSnapshot` добавить поля со значениями по умолчанию, чтобы существующие тестовые конструкторы не сломались:

```kotlin
val tracked: Boolean = false,
val readyToTurnIn: Boolean = false,
```

- [ ] **Step 4: Implement command dispatch and snapshot projection**

В `QuestSessionImpl.dispatch` добавить ветки `when` после `CompleteMinigame`:

```kotlin
is QuestCommand.Abandon -> activities.abandon(command.activityId)
is QuestCommand.Restart -> registry.get(command.activityId)
    ?.let { activity -> activities.restart(command.activityId, activity) }
    ?: false
is QuestCommand.ToggleTracked -> activities.toggleTracked(command.activityId)
is QuestCommand.CompleteTurnIn -> activities.completeTurnIn(command.activityId)
```

В `QuestSnapshot(...)` передать:

```kotlin
tracked = active?.tracked ?: false,
readyToTurnIn = active?.readyToTurnIn ?: false,
```

- [ ] **Step 5: Increment revisions for every successful lifecycle write**

В `ActivitySlices.abandon` заменить запись на:

```kotlin
playerEngine.updateActive { latest ->
    latest.copy(
        activities = newActivitiesState,
        version = latest.version + 1,
    )
}
```

В `ActivitySlices.restart` внутрь `state.copy(...)` добавить:

```kotlin
version = state.version + 1,
```

В `ActivitySlices.toggleTracked` использовать:

```kotlin
playerEngine.updateActive { latest ->
    latest.copy(
        activities = newActivitiesState,
        version = latest.version + 1,
    )
}
```

В `ActivitySlices.completeTurnIn` заменить финальную запись на:

```kotlin
playerEngine.updateActive { latest ->
    latest.copy(
        activities = result.newState,
        version = latest.version + 1,
    )
}
```

Не требовать ровно `+1` у `completeTurnIn`: предшествующие rewards/actions тоже могут менять версию.

- [ ] **Step 6: Run lifecycle and existing session regressions**

Run:

```bash
./gradlew :slices-session:test --tests '*QuestSessionContractTest' --tests '*ActivitySlicesTest' --tests '*MechanicsShowcaseSlicesTest' --rerun-tasks --console=plain
```

Expected: `BUILD SUCCESSFUL`; 8 contract-тестов, 2 `ActivitySlicesTest` и 1 showcase — `PASSED`.

- [ ] **Step 7: Commit**

```bash
git add session-api/src/main/kotlin/org/oncraft/session/api/quest/QuestSession.kt slices-session/src/main/kotlin/org/oncraft/app/slices/session/quest/QuestSessionImpl.kt slices-session/src/main/kotlin/org/oncraft/app/slices/session/activity/ActivitySlices.kt slices-session/src/test/kotlin/org/oncraft/app/slices/session/quest/QuestSessionContractTest.kt docs/superpowers/plans/2026-11-01-quest-session-ui-commands.md
git commit -m "feat: cover quest lifecycle commands"
```

---

### Task 2: Единый UI-helper для текущей ревизии и commandId

**Files:**
- Create: `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/quest/QuestUiCommands.kt`
- Create: `ui-desktop/src/test/kotlin/org/oncraft/ui/desktop/quest/QuestUiCommandsTest.kt`

**Interfaces:**
- Consumes: `QuestSession.dispatch(QuestCommand)`, `QuestSession.snapshot(String)`, `EventFactory.nextId()`.
- Produces: `QuestSession.dispatchAtCurrentRevision(activityId: String, command: (String, String, Long) -> QuestCommand): QuestOutcome`.

- [ ] **Step 1: Write failing helper tests**

Создать `QuestUiCommandsTest.kt`:

```kotlin
package org.oncraft.ui.desktop.quest

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.session.api.quest.QuestCommand
import org.oncraft.session.api.quest.QuestOutcome
import org.oncraft.session.api.quest.QuestRejection
import org.oncraft.session.api.quest.QuestSession
import org.oncraft.session.api.quest.QuestSnapshot
import org.oncraft.session.api.quest.QuestStatus
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QuestUiCommandsTest {

    @Test
    fun `helper reads current revision and creates accept command`() = runBlocking {
        val session = FakeQuestSession(revision = 41L)
        val outcome = session.dispatchAtCurrentRevision("corelib") { id, activity, revision ->
            QuestCommand.Accept(id, activity, revision)
        }
        assertTrue(outcome.accepted)
        val command = session.commands.single() as QuestCommand.Accept
        assertEquals("corelib", command.activityId)
        assertEquals(41L, command.expectedRevision)
        assertTrue(command.commandId.startsWith("evt-"))
    }

    @Test
    fun `helper returns stale rejection without retrying command`() = runBlocking {
        val session = FakeQuestSession(
            revision = 7L,
            outcome = QuestOutcome("stale", false, 8L, QuestRejection.STALE_REVISION),
        )
        val outcome = session.dispatchAtCurrentRevision("corelib") { id, activity, revision ->
            QuestCommand.Abandon(id, activity, revision)
        }
        assertFalse(outcome.accepted)
        assertEquals(QuestRejection.STALE_REVISION, outcome.rejection)
        assertEquals(1, session.commands.size)
    }

    private class FakeQuestSession(
        revision: Long,
        private val outcome: QuestOutcome = QuestOutcome("ok", true, revision + 1),
    ) : QuestSession {
        private val current = QuestSnapshot(
            activityId = "corelib",
            revision = revision,
            status = QuestStatus.ACTIVE,
            currentStepId = "d0_prologue",
            questStats = emptyMap(),
            stringStats = emptyMap(),
            flags = emptySet(),
            credits = 0L,
            choices = emptyList(),
        )
        val commands = mutableListOf<QuestCommand>()

        override suspend fun dispatch(command: QuestCommand): QuestOutcome {
            commands += command
            return outcome.copy(commandId = command.commandId)
        }

        override suspend fun snapshot(activityId: String): QuestSnapshot =
            current.copy(activityId = activityId)
    }
}
```

- [ ] **Step 2: Run helper tests to verify RED**

Run:

```bash
./gradlew :ui-desktop:test --tests '*QuestUiCommandsTest' --rerun-tasks --console=plain
```

Expected: compilation FAIL — `unresolved reference 'dispatchAtCurrentRevision'`.

- [ ] **Step 3: Implement the minimal helper**

Создать `QuestUiCommands.kt`:

```kotlin
package org.oncraft.ui.desktop.quest

import org.oncraft.event.model.EventFactory
import org.oncraft.session.api.quest.QuestCommand
import org.oncraft.session.api.quest.QuestOutcome
import org.oncraft.session.api.quest.QuestSession

internal suspend fun QuestSession.dispatchAtCurrentRevision(
    activityId: String,
    command: (commandId: String, activityId: String, expectedRevision: Long) -> QuestCommand,
): QuestOutcome {
    val expectedRevision = snapshot(activityId).revision
    return dispatch(command(EventFactory.nextId(), activityId, expectedRevision))
}
```

Helper не повторяет команду при `STALE_REVISION`: повтор пользовательского действия без нового нажатия мог бы применить его дважды. Следующий клик сам прочитает свежую ревизию.

- [ ] **Step 4: Run helper tests**

Run:

```bash
./gradlew :ui-desktop:test --tests '*QuestUiCommandsTest' --rerun-tasks --console=plain
```

Expected: `BUILD SUCCESSFUL`; 2 теста `PASSED`.

- [ ] **Step 5: Commit**

```bash
git add ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/quest/QuestUiCommands.kt ui-desktop/src/test/kotlin/org/oncraft/ui/desktop/quest/QuestUiCommandsTest.kt
git commit -m "feat: add quest UI command helper"
```

---

### Task 3: Перевести callbacks панелей на QuestSession

**Files:**
- Modify: `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/activity/ActivityDetailHost.kt`
- Modify: `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/tasks/TasksListHost.kt`

**Interfaces:**
- Consumes: `dispatchAtCurrentRevision` из Task 2 и все команды из Task 1.
- Produces: отсутствие прямых `root.session.activitySlices` в production `:ui-desktop`; существующие callbacks и навигация сохраняют сигнатуры.

- [ ] **Step 1: Characterize the remaining direct UI calls before editing**

Run:

```bash
rg -n 'root\.session\.activitySlices' ui-desktop/src/main
```

Expected: вызовы только в `activity/ActivityDetailHost.kt` и `tasks/TasksListHost.kt`. Если появился другой файл, сначала добавить его в этот Task и characterization-тест, не менять молча.

- [ ] **Step 2: Replace ActivityDetailHost command callbacks**

Добавить imports:

```kotlin
import org.oncraft.session.api.quest.QuestCommand
import org.oncraft.ui.desktop.quest.dispatchAtCurrentRevision
```

`onAccept` в обоих режимах должен вызывать команду ниже; в ветке `QuestActivityScreen` существующая очистка `finale_` выполняется до чтения ревизии:

```kotlin
root.session.quests.dispatchAtCurrentRevision(activityId) { id, activity, revision ->
    QuestCommand.Accept(id, activity, revision)
}
```

`onAbandon` в обоих режимах:

```kotlin
root.session.quests.dispatchAtCurrentRevision(activityId) { id, activity, revision ->
    QuestCommand.Abandon(id, activity, revision)
}
```

`onToggleTracked` в обоих режимах:

```kotlin
root.session.quests.dispatchAtCurrentRevision(activityId) { id, activity, revision ->
    QuestCommand.ToggleTracked(id, activity, revision)
}
```

`onCompleteTurnIn`:

```kotlin
root.session.quests.dispatchAtCurrentRevision(activityId) { id, activity, revision ->
    QuestCommand.CompleteTurnIn(id, activity, revision)
}
```

`onChooseStep` и `onChooseChoice`:

```kotlin
root.session.quests.dispatchAtCurrentRevision(activityId) { id, activity, revision ->
    QuestCommand.Choose(id, activity, revision, choiceId)
}
```

`onCompleteMinigame`:

```kotlin
root.session.quests.dispatchAtCurrentRevision(activityId) { id, activity, revision ->
    QuestCommand.CompleteMinigame(id, activity, revision, outcome)
}
```

Сохранить существующие `navigateTo`, очистку финальных флагов, social callbacks и вычисление `FinaleResult`; они не входят в командный PR. Не добавлять автоматический retry и не показывать новый error UI: `STALE_REVISION`/`COMMAND_REJECTED` не меняют состояние по контракту Task 1, а следующий клик прочитает свежую ревизию.

- [ ] **Step 3: Replace task-list track and restart**

В `TasksListHost.kt` добавить те же imports. В `replayActivity` заменить прямой restart:

```kotlin
root.session.quests.dispatchAtCurrentRevision(activityId) { id, activity, revision ->
    QuestCommand.Restart(id, activity, revision)
}
```

Параметр `activity: Activity` из `replayActivity` удалить вместе с `getActivityById`; вызовы `replayActivity(meta.id)` не должны читать registry ради команды. Все три `onTrack` заменить на:

```kotlin
scope.launch {
    root.session.quests.dispatchAtCurrentRevision(meta.id) { id, activity, revision ->
        QuestCommand.ToggleTracked(id, activity, revision)
    }
}
```

- [ ] **Step 4: Run existing UI and session regressions**

Run:

```bash
./gradlew :ui-desktop:test --tests '*CorelibWalkthroughUiTest' --tests '*ViewSwitcherUiTest' --tests '*QuestUiCommandsTest' :slices-session:test --tests '*QuestSessionContractTest' --rerun-tasks --console=plain
```

Expected: `BUILD SUCCESSFUL`; 3 corelib, 4 ViewSwitcher, 2 helper и 8 contract-тестов `PASSED`.

- [ ] **Step 5: Verify the production boundary**

Run:

```bash
rg -n 'root\.session\.activitySlices' ui-desktop/src/main
```

Expected: exit code 1 и ноль совпадений. Не удалять `SessionSlices.activitySlices`: он нужен не-UI вызывающим.

- [ ] **Step 6: Commit**

```bash
git add ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/activity/ActivityDetailHost.kt ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/tasks/TasksListHost.kt
git commit -m "refactor: route quest panels through session commands"
```

---

### Task 4: Подключить InputSpec к панели действий

**Files:**
- Modify: `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/QuestActivityScreen.kt`
- Modify: `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/activity/ActivityDetailHost.kt`
- Create: `ui-desktop/src/test/kotlin/org/oncraft/ui/desktop/uitest/QuestInputBarUiTest.kt`

**Interfaces:**
- Consumes: `Step.input: InputSpec?`, `InputSpec.normalize(String)`, `QuestCommand.SubmitInput`.
- Produces: `QuestActivityScreen.onSubmitInput: (String) -> Unit`, `internal QuestInputBar(InputSpec, (String) -> Unit)`.

- [ ] **Step 1: Write failing input UI tests**

Создать `QuestInputBarUiTest.kt`:

```kotlin
package org.oncraft.ui.desktop.uitest

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.InputSpec
import org.oncraft.ui.desktop.QuestInputBar
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class QuestInputBarUiTest {

    @Test
    fun `text input submits normalized value`() = uiTest {
        var submitted: String? = null
        setContent {
            QuestInputBar(
                spec = InputSpec(stat = "password", prompt = "Пароль", maxLength = 12),
                onSubmit = { submitted = it },
            )
        }
        onNodeWithTag("questInput").performTextInput("  Сим-сим  ")
        onNodeWithTag("questInputSubmit").performClick()
        assertEquals("Сим-сим", submitted)
    }

    @Test
    fun `invalid numeric input cannot be submitted`() = uiTest {
        setContent {
            QuestInputBar(
                spec = InputSpec(stat = "code", prompt = "Код", numeric = true),
                onSubmit = {},
            )
        }
        onNodeWithTag("questInput").performTextInput("не число")
        onNodeWithTag("questInputSubmit").assertIsNotEnabled()
        onNodeWithText("Введите число").assertExists()
    }
}
```

- [ ] **Step 2: Run input tests to verify RED**

Run:

```bash
./gradlew :ui-desktop:test --tests '*QuestInputBarUiTest' --rerun-tasks --console=plain
```

Expected: compilation FAIL — `unresolved reference 'QuestInputBar'`.

- [ ] **Step 3: Implement QuestInputBar**

В `QuestActivityScreen.kt` добавить imports `InputSpec`, `OutlinedTextField`, `KeyboardOptions`, `KeyboardType` и `testTag`, затем добавить internal-компонент:

```kotlin
@Composable
internal fun QuestInputBar(
    spec: InputSpec,
    onSubmit: (String) -> Unit,
) {
    var raw by remember(spec) { mutableStateOf("") }
    val normalized = spec.normalize(raw)
    Column(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = raw,
            onValueChange = { raw = it },
            label = { Text(spec.prompt) },
            keyboardOptions = KeyboardOptions(
                keyboardType = if (spec.numeric) KeyboardType.Number else KeyboardType.Text,
            ),
            modifier = Modifier.fillMaxWidth().testTag("questInput"),
        )
        if (spec.numeric && normalized == null) {
            Text("Введите число")
        }
        SoundButton(
            onClick = { normalized?.let(onSubmit) },
            enabled = normalized != null,
            modifier = Modifier.testTag("questInputSubmit"),
        ) {
            Text("Ввод")
        }
    }
}
```

- [ ] **Step 4: Render input on the current step and wire the command**

В параметры `QuestActivityScreen` добавить:

```kotlin
onSubmitInput: (String) -> Unit = {},
```

В зоне действий рядом с `currentStep?.minigame` добавить:

```kotlin
currentStep?.input?.let { inputSpec ->
    QuestInputBar(spec = inputSpec, onSubmit = onSubmitInput)
}
```

В `ActivityDetailHost` передать:

```kotlin
onSubmitInput = { value ->
    scope.launch {
        root.session.quests.dispatchAtCurrentRevision(activityId) { id, activity, revision ->
            QuestCommand.SubmitInput(id, activity, revision, value)
        }
    }
},
```

Не использовать `InputSpec.normalize` второй раз в `ActivityDetailHost`: нормализация уже выполнена в компоненте и остаётся в движке как защита границы.

- [ ] **Step 5: Run input and existing UI tests**

Run:

```bash
./gradlew :ui-desktop:test --tests '*QuestInputBarUiTest' --tests '*CorelibWalkthroughUiTest' --tests '*QuestUiCommandsTest' --rerun-tasks --console=plain
```

Expected: `BUILD SUCCESSFUL`; 2 input, 3 corelib и 2 helper-теста `PASSED`.

- [ ] **Step 6: Commit**

```bash
git add ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/QuestActivityScreen.kt ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/activity/ActivityDetailHost.kt ui-desktop/src/test/kotlin/org/oncraft/ui/desktop/uitest/QuestInputBarUiTest.kt
git commit -m "feat: submit quest input through session"
```

---

### Task 5: Перевести corelib walkthrough и выполнить полную приёмку

**Files:**
- Modify: `ui-desktop/src/test/kotlin/org/oncraft/ui/desktop/uitest/CorelibWalkthroughUiTest.kt`
- Modify: только файлы Tasks 1–4, если приёмка выявила несоответствие плану.

**Interfaces:**
- Consumes: production `QuestSessionImpl` и команды `Accept`/`Choose`.
- Produces: characterization-доказательство, что UI-путь и production boundary имеют одинаковые transitions, rewards и flags.

- [ ] **Step 1: Replace ActivitySlices in the corelib fixture**

В `CorelibWalkthroughUiTest` fixture должен создавать реальные `ActivitySlices` и `QuestSessionImpl`, как `QuestSessionContractTest`, и возвращать:

```kotlin
private data class QuestFixture(
    val slices: ActivitySlices,
    val quests: QuestSessionImpl,
    val playerEngine: PlayerEngine,
)
```

Создание boundary:

```kotlin
val quests = QuestSessionImpl(
    activities = slices,
    activityEngine = engine,
    registry = registry,
    playerEngine = playerEngine,
    playerId = "player",
    itemChecker = ItemChecker { _, _ -> false },
)
```

После каждого теста закрывать `slices`. Не заменять production boundary моком.

- [ ] **Step 2: Drive accept and choices through QuestSession**

Добавить test-only helpers:

```kotlin
private suspend fun accept(fixture: QuestFixture, activityId: String) {
    val before = fixture.quests.snapshot(activityId)
    val outcome = fixture.quests.dispatch(
        QuestCommand.Accept("test-accept", activityId, before.revision)
    )
    assertTrue(outcome.accepted, "accept отклонён: $outcome")
}

private suspend fun choose(fixture: QuestFixture, activityId: String, choiceId: String) {
    val before = fixture.quests.snapshot(activityId)
    val outcome = fixture.quests.dispatch(
        QuestCommand.Choose("test-choice-$choiceId", activityId, before.revision, choiceId)
    )
    assertTrue(outcome.accepted, "choice $choiceId отклонён: $outcome")
}
```

Изменить сигнатуру `walkToFinale` на `walkToFinale(fixture: QuestFixture, activity: Activity)` и использовать уникальный commandId на каждый шаг:

```kotlin
val before = fixture.quests.snapshot(activity.id)
val outcome = fixture.quests.dispatch(
    QuestCommand.Choose(
        commandId = "test-choice-${activity.id}-$stepId-${choice.id}",
        activityId = activity.id,
        expectedRevision = before.revision,
        choiceId = choice.id,
    )
)
assertTrue(outcome.accepted, "choice ${choice.id} на шаге $stepId не применился")
```

Все прежние assertions на `currentStepId`, `questStats`, `stringStats`, flags, credits и исчезновение активного квеста оставить без изменений.

- [ ] **Step 3: Run converted walkthrough**

Run:

```bash
./gradlew :ui-desktop:test --tests '*CorelibWalkthroughUiTest' --rerun-tasks --console=plain
```

Expected: `BUILD SUCCESSFUL`; 3 теста `PASSED`.

- [ ] **Step 4: Verify diff guardrails**

Run:

```bash
git status --short
git diff --check
rg -n 'root\.session\.activitySlices' ui-desktop/src/main
```

Expected: diff содержит только файлы File Structure; `git diff --check` без вывода; последний `rg` возвращает exit code 1 без совпадений. `content/`, `SaveFormat.kt`, `SaveMigrator.kt`, save/replay schema отсутствуют в diff.

- [ ] **Step 5: Run the complete acceptance suite**

Run:

```bash
export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew :app:test --tests '*CorelibSaveRoundTripTest' :slices-session:test --tests '*ActivitySlicesTest' --tests '*QuestSessionContractTest' --tests '*MechanicsShowcaseSlicesTest' :ui-desktop:test --tests '*CorelibWalkthroughUiTest' --tests '*ViewSwitcherUiTest' --tests '*QuestUiCommandsTest' --tests '*QuestInputBarUiTest' :activity-engine:test --tests '*MechanicsShowcaseTest' :save-model:test --rerun-tasks --console=plain
```

Expected: `BUILD SUCCESSFUL`; 62/62 `PASSED`, 0 failures, 0 errors, 0 skipped. Verified XML-итог: `app` — 1, `slices-session` — 11 (включая 8 contract), `ui-desktop` — 11, `activity-engine` — 5, `save-model` — 34. После первоначального плана добавлены 1 детерминированный interleaving contract, 4 co-op lifecycle contract и 1 restart/turn-in race contract; итог обновлён по `build/test-results/test/TEST-*.xml`, а не только по console summary.

- [ ] **Step 6: Commit and finish the branch**

```bash
git add ui-desktop/src/test/kotlin/org/oncraft/ui/desktop/uitest/CorelibWalkthroughUiTest.kt
git commit -m "test: drive corelib UI walkthrough through quest session"
```

После коммита загрузить `superpowers:verification-before-completion`, затем `superpowers:finishing-a-development-branch`. Не merge/push без выбора пользователя.

## Authorized post-review hardening

- `PlayerEngine.updateActive` выполняет read–transform–commit под `restoreMutex`; `restore` и `updateActive` используют общий commit без повторного захвата non-reentrant mutex.
- `abandon`, `toggleTracked` и `completeTurnIn` вычисляют переход от последней group-aware доски внутри `updateActive`; `restart` сериализован через `ActivitySlices.mutex` и обновляет личное зеркало и `group.withStateOf`. Turn-in сначала фиксирует переход, затем применяет rewards/actions и публикует события только подтверждённого финального результата, по одному разу.
- Nested-map regression заменён детерминированным activity/chat interleaving через существующий `PlayerSource.save` и coroutine latches, без production test hook. Добавлены отдельные co-op contract для Abandon, Restart, ToggleTracked и успешного CompleteTurnIn с assertions по `QuestSnapshot` и личному зеркалу. Отдельный restart/turn-in race contract проверяет, что неудачная финальная валидация не оставляет credits, items, reputation, action flags или completion events.
- До исправления новые 5 contract-проверок дали RED по stale revision и неизменённой group-доске; restart/turn-in regression дал RED: expected credits 0, actual 300. После всех исправлений 8/8 contract и 22/22 `player-engine` тестов GREEN. Полная приёмка: 62/62, 0 failures/errors/skipped.

## Следующие независимые планы, не входящие в этот PR

1. **Quest read-only projections:** `QuestCatalogSnapshot`, scene/log/image/stats/inventory DTO и перевод чтения `PlayerState` из Compose на snapshots.
2. **Social/finale boundary:** команды социальных действий, финальные резолверы и очистка `finale_*` без `Random.Default` и прямых UI-записей.
3. **Map/battle adapters:** отдельные ports & adapters для живой карты и боевой сетки; никаких доменных типов в `session-api`.
4. **Render-bridge:** revision-aware адаптер существующих `RenderCommand` без изменения wire schema и отдельные reconnect/dedup тесты.
