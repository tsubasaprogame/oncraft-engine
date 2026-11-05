# Minimal Quest Session Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ввести минимальный вертикальный срез `QuestSession`: команды квеста и согласованный snapshot работают через один boundary, а `corelib` и стенд механик проходят через него без изменения save-формата версии 1.

**Architecture:** `session-api` содержит только примитивные DTO и два suspend-входа: `dispatch` и `snapshot`. `QuestSessionImpl` в `slices-session` адаптирует существующие `ActivitySlices`, `ActivityEngine` и `PlayerEngine`; отдельный `Mutex` делает проверку ревизии, команду и итоговое чтение одной последовательной операцией. Ревизией служит уже сохраняемый `PlayerState.version`; dedup-кэш команд в этом PR только in-memory.

**Tech Stack:** Kotlin 2.1.20, JDK 17, Gradle 8.13, JUnit 5, корутины, существующие `ActivitySlices`, `ActivityEngine`, `PlayerEngine`, `FileActivitySource`, `GameSaveService`.

**Spec:** GitHub issue `tsubasaprogame/oncraft#1` с уточнением: поддерживается только `SaveFormat.CURRENT_VERSION = 1`; миграции сохранений не нужны.

## Global Constraints

- Не изменять `SaveFormat.CURRENT_VERSION`, `SaveFormat.kt`, `SaveMigrator.kt`, save/replay JSON-схему или `content/`; единственная поддерживаемая версия сохранения — `1`.
- Не добавлять миграции, persistent dedup, replay persistence для `commandId` или идемпотентность после рестарта. In-memory dedup действует только внутри одного `QuestSessionImpl`.
- Ревизия — `PlayerState.version`, не `ActivityState.version`. Каждая успешная квестовая запись увеличивает её в той же записи состояния; rewards/actions могут увеличить её дополнительно, поэтому не требовать ровно `+1` за команду.
- `expectedRevision` должен точно совпадать с текущей ревизией. Stale revision и конфликт duplicate ID не меняют состояние.
- Повтор команды с тем же ID и тем же полным payload возвращает прежний `QuestOutcome`; тот же ID с другим payload отклоняется как `DUPLICATE_CONFLICT`.
- `session-api` не получает новых Gradle-зависимостей: публичные DTO используют только `String`, примитивы, коллекции и собственные enum/sealed types.
- Не использовать `runBlocking` в production `QuestSessionImpl`, wall clock для `AdvanceHour`, `Random.Default` или социальные действия.
- Не включать Compose migration, UI-финалы/чат, render-bridge, map/battle/social projections. Старые `ActivitySlices` остаются доступны для существующих вызывающих.
- Сохранить engine-only `MechanicsShowcaseTest` и существующий `ActivitySlicesTest`; не ослаблять characterization assertions.
- Реальный контент в `slices-session` загружать через `FileActivitySource(projectRoot().resolve("content/activities")).load()`; прямой `KotlinModule` там не использовать.
- JDK: `export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"; export PATH="$JAVA_HOME/bin:$PATH"`.
- Каждый коммит содержит только перечисленные файлы; чужие изменения не staging.

## File Structure

- Create `session-api/src/main/kotlin/org/oncraft/session/api/quest/QuestSession.kt` — публичные команды, outcome, snapshot и два входа boundary.
- Create `slices-session/src/main/kotlin/org/oncraft/app/slices/session/quest/QuestSessionImpl.kt` — сериализация команд, revision guard, in-memory dedup и projection доменного состояния.
- Modify `slices-session/src/main/kotlin/org/oncraft/app/slices/session/activity/ActivitySlices.kt` — увеличение `PlayerState.version` в существующих квестовых записях.
- Modify `slices-session/src/main/kotlin/org/oncraft/app/slices/session/SessionSlices.kt` — создание и публикация `quests: QuestSession`.
- Create `slices-session/src/test/kotlin/org/oncraft/app/slices/session/quest/QuestSessionContractTest.kt` — RED→GREEN контракт команд, ревизий, dedup и snapshot.
- Modify `app/src/test/kotlin/org/oncraft/app/save/activity/CorelibSaveRoundTripTest.kt` — реальный `corelib` через `QuestSession`, production save/load цепочка версии 1.
- Modify `slices-session/src/test/kotlin/org/oncraft/app/slices/session/activity/MechanicsShowcaseSlicesTest.kt` — весь стенд через команды, включая `AdvanceHour`.
- Create `docs/superpowers/plans/2026-11-01-quest-session-minimal.md` — этот план.

---

### Task 1: Минимальный `QuestSession` и его контракт

**Files:**
- Create: `session-api/src/main/kotlin/org/oncraft/session/api/quest/QuestSession.kt`
- Create: `slices-session/src/main/kotlin/org/oncraft/app/slices/session/quest/QuestSessionImpl.kt`
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/slices/session/activity/ActivitySlices.kt:290,641-655`
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/slices/session/SessionSlices.kt:39-40,54-91,158-167,410-433`
- Create: `slices-session/src/test/kotlin/org/oncraft/app/slices/session/quest/QuestSessionContractTest.kt`
- Create: `docs/superpowers/plans/2026-11-01-quest-session-minimal.md`

**Interfaces:**
- Consumes: `ActivitySlices.accept(String)`, `chooseStep(String, String)`, `submitInput(String, String)`, `completeMinigame(String, String)`, `enqueue(GameEvent)`, `awaitIdle()`, `ActivityEngine.isChoiceAvailable(...)`, `ItemChecker.hasItem(String, Int)`, `PlayerEngine.current()`.
- Produces: `QuestSession.dispatch(QuestCommand): QuestOutcome`, `QuestSession.snapshot(String): QuestSnapshot`, `SessionSlices.quests: QuestSession`. Команды: `Accept`, `Choose`, `SubmitInput`, `CompleteMinigame`, `AdvanceHour`.

- [ ] **Step 1: Write the failing contract test**

Создать `slices-session/src/test/kotlin/org/oncraft/app/slices/session/quest/QuestSessionContractTest.kt`:

```kotlin
package org.oncraft.app.slices.session.quest

import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.activity.engine.ItemChecker
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.app.source.FileActivitySource
import org.oncraft.app.slices.session.activity.ActivitySlices
import org.oncraft.core.errors.Result
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.inventory.model.Inventory
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.session.api.quest.QuestCommand
import org.oncraft.session.api.quest.QuestOutcome
import org.oncraft.session.api.quest.QuestRejection
import org.oncraft.session.api.quest.QuestSession
import org.oncraft.session.api.quest.QuestStatus
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuestSessionContractTest {

    @Test
    fun `commands revisions duplicates and snapshots share one boundary`() = runBlocking {
        val fixture = fixture(loadActivity())

        try {
            val initial = fixture.quests.snapshot(ACTIVITY_ID)
            assertEquals(0L, initial.revision)
            assertEquals(QuestStatus.NOT_STARTED, initial.status)
            assertNull(initial.currentStepId)
            assertTrue(initial.choices.isEmpty())

            val accept = QuestCommand.Accept(
                commandId = "accept-1",
                activityId = ACTIVITY_ID,
                expectedRevision = initial.revision,
            )
            val accepted = dispatch(fixture.quests, accept)
            assertNull(accepted.rejection)
            assertTrue(accepted.revision > initial.revision)

            val afterAccept = fixture.quests.snapshot(ACTIVITY_ID)
            assertEquals(accepted.revision, afterAccept.revision)
            assertEquals(QuestStatus.ACTIVE, afterAccept.status)
            assertEquals("briefing", afterAccept.currentStepId)
            assertEquals(5, afterAccept.questStats["paperwork"])
            val askMore = afterAccept.choices.first { it.id == "ask_more" }
            assertEquals("AUTO", askMore.kind)
            assertTrue(askMore.available)
            assertFalse(askMore.hideIfLocked)

            assertEquals(accepted, fixture.quests.dispatch(accept))
            assertEquals(afterAccept, fixture.quests.snapshot(ACTIVITY_ID))

            val stale = fixture.quests.dispatch(
                QuestCommand.Choose(
                    commandId = "stale-choice",
                    activityId = ACTIVITY_ID,
                    expectedRevision = initial.revision,
                    choiceId = "take_job",
                )
            )
            assertFalse(stale.accepted)
            assertEquals(QuestRejection.STALE_REVISION, stale.rejection)
            assertEquals(afterAccept.revision, stale.revision)
            assertEquals(afterAccept, fixture.quests.snapshot(ACTIVITY_ID))

            val conflict = fixture.quests.dispatch(
                QuestCommand.Choose(
                    commandId = accept.commandId,
                    activityId = ACTIVITY_ID,
                    expectedRevision = accepted.revision,
                    choiceId = "take_job",
                )
            )
            assertFalse(conflict.accepted)
            assertEquals(QuestRejection.DUPLICATE_CONFLICT, conflict.rejection)
            assertEquals(afterAccept, fixture.quests.snapshot(ACTIVITY_ID))

            val chosen = dispatch(
                fixture.quests,
                QuestCommand.Choose(
                    commandId = "choose-ask-more",
                    activityId = ACTIVITY_ID,
                    expectedRevision = accepted.revision,
                    choiceId = "ask_more",
                ),
            )
            assertTrue(chosen.revision > accepted.revision)
            val afterChoice = fixture.quests.snapshot(ACTIVITY_ID)
            assertEquals(chosen.revision, afterChoice.revision)
            assertEquals("briefing", afterChoice.currentStepId)

            val rejected = fixture.quests.dispatch(
                QuestCommand.Choose(
                    commandId = "missing-choice",
                    activityId = ACTIVITY_ID,
                    expectedRevision = chosen.revision,
                    choiceId = "does_not_exist",
                )
            )
            assertFalse(rejected.accepted)
            assertEquals(QuestRejection.COMMAND_REJECTED, rejected.rejection)
            assertEquals(afterChoice, fixture.quests.snapshot(ACTIVITY_ID))
        } finally {
            fixture.slices.close()
        }
    }

    private suspend fun dispatch(quests: QuestSession, command: QuestCommand): QuestOutcome {
        val outcome = quests.dispatch(command)
        assertTrue(outcome.accepted, "команда отклонена: $outcome")
        return outcome
    }

    private fun fixture(activity: Activity): Fixture {
        val registry = ActivityRegistry().also { it.register(activity) }
        val eventBus = InMemoryEventBus()
        val playerEngine = PlayerEngine(
            PLAYER_ID,
            PlayerState.Active(
                playerId = PLAYER_ID,
                credits = 0L,
                inventory = Inventory.EMPTY,
            ),
            eventBus,
        )
        val itemChecker = ItemChecker { _, _ -> true }
        val engine = ActivityEngine(registry, emptyMap())
        val slices = ActivitySlices(
            engine = engine,
            registry = registry,
            playerEngine = playerEngine,
            eventBus = eventBus,
            playerId = PLAYER_ID,
            itemChecker = itemChecker,
            statConfigs = emptyMap(),
        )
        val quests = QuestSessionImpl(
            activities = slices,
            activityEngine = engine,
            registry = registry,
            playerEngine = playerEngine,
            playerId = PLAYER_ID,
            itemChecker = itemChecker,
        )
        return Fixture(slices, quests)
    }

    private fun projectRoot(): Path {
        var dir = Path.of("").toAbsolutePath()
        while (!Files.exists(dir.resolve("settings.gradle.kts"))) {
            dir = dir.parent ?: error("project root not found")
        }
        return dir
    }

    private fun loadActivity(): Activity {
        val result = FileActivitySource(
            projectRoot().resolve("content/activities"),
        ).load()
        check(result is Result.Success) { "activities load failed: $result" }
        return result.value.firstOrNull { it.id == ACTIVITY_ID }
            ?: error("$ACTIVITY_ID not found in real content")
    }

    private data class Fixture(
        val slices: ActivitySlices,
        val quests: QuestSession,
    )

    private companion object {
        const val PLAYER_ID = "player"
        const val ACTIVITY_ID = "mechanics_showcase"
    }
}
```

- [ ] **Step 2: Run the test to verify RED**

```bash
export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew :slices-session:test --tests '*QuestSessionContractTest' --console=plain
```

Expected: `BUILD FAILED` на компиляции с `unresolved reference` для `org.oncraft.session.api.quest` и `QuestSessionImpl`. Это ожидаемый RED, а не повод изменить тест.

- [ ] **Step 3: Create the public API**

Создать `session-api/src/main/kotlin/org/oncraft/session/api/quest/QuestSession.kt`:

```kotlin
package org.oncraft.session.api.quest

interface QuestSession {
    suspend fun dispatch(command: QuestCommand): QuestOutcome
    suspend fun snapshot(activityId: String): QuestSnapshot
}

sealed interface QuestCommand {
    val commandId: String
    val activityId: String
    val expectedRevision: Long

    data class Accept(
        override val commandId: String,
        override val activityId: String,
        override val expectedRevision: Long,
    ) : QuestCommand

    data class Choose(
        override val commandId: String,
        override val activityId: String,
        override val expectedRevision: Long,
        val choiceId: String,
    ) : QuestCommand

    data class SubmitInput(
        override val commandId: String,
        override val activityId: String,
        override val expectedRevision: Long,
        val value: String,
    ) : QuestCommand

    data class CompleteMinigame(
        override val commandId: String,
        override val activityId: String,
        override val expectedRevision: Long,
        val outcome: String,
    ) : QuestCommand

    data class AdvanceHour(
        override val commandId: String,
        override val activityId: String,
        override val expectedRevision: Long,
        val totalHoursElapsed: Long,
    ) : QuestCommand
}

data class QuestOutcome(
    val commandId: String,
    val accepted: Boolean,
    val revision: Long,
    val rejection: QuestRejection? = null,
)

enum class QuestRejection {
    STALE_REVISION,
    DUPLICATE_CONFLICT,
    COMMAND_REJECTED,
}

enum class QuestStatus {
    NOT_STARTED,
    ACTIVE,
    COMPLETED,
}

data class QuestChoice(
    val id: String,
    val text: String,
    val kind: String,
    val available: Boolean,
    val hideIfLocked: Boolean,
)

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
)
```

- [ ] **Step 4: Create the adapter implementation**

Создать `slices-session/src/main/kotlin/org/oncraft/app/slices/session/quest/QuestSessionImpl.kt`:

```kotlin
package org.oncraft.app.slices.session.quest

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.activity.engine.ItemChecker
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ActivityState
import org.oncraft.app.slices.session.activity.ActivitySlices
import org.oncraft.core.errors.Result
import org.oncraft.event.model.TimeHourPassedEvent
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.session.api.quest.QuestChoice
import org.oncraft.session.api.quest.QuestCommand
import org.oncraft.session.api.quest.QuestOutcome
import org.oncraft.session.api.quest.QuestRejection
import org.oncraft.session.api.quest.QuestSession
import org.oncraft.session.api.quest.QuestSnapshot
import org.oncraft.session.api.quest.QuestStatus

class QuestSessionImpl(
    private val activities: ActivitySlices,
    private val activityEngine: ActivityEngine,
    private val registry: ActivityRegistry,
    private val playerEngine: PlayerEngine,
    private val playerId: String,
    private val itemChecker: ItemChecker,
) : QuestSession {

    private val mutex = Mutex()
    private val processed = mutableMapOf<String, ProcessedCommand>()

    override suspend fun dispatch(command: QuestCommand): QuestOutcome = mutex.withLock {
        processed[command.commandId]?.let { previous ->
            if (previous.command == command) return@withLock previous.outcome
            return@withLock QuestOutcome(
                commandId = command.commandId,
                accepted = false,
                revision = currentRevision(),
                rejection = QuestRejection.DUPLICATE_CONFLICT,
            )
        }

        val revision = currentRevision()
        if (command.expectedRevision != revision) {
            return@withLock QuestOutcome(
                commandId = command.commandId,
                accepted = false,
                revision = revision,
                rejection = QuestRejection.STALE_REVISION,
            )
        }

        val accepted = when (command) {
            is QuestCommand.Accept -> activities.accept(command.activityId)
            is QuestCommand.Choose -> activities.chooseStep(command.activityId, command.choiceId)
            is QuestCommand.SubmitInput -> activities.submitInput(command.activityId, command.value)
            is QuestCommand.CompleteMinigame ->
                activities.completeMinigame(command.activityId, command.outcome)
            is QuestCommand.AdvanceHour -> {
                activities.enqueue(
                    TimeHourPassedEvent(
                        eventId = command.commandId,
                        timestampMs = 0L,
                        currentTick = activities.currentTick,
                        totalHoursElapsed = command.totalHoursElapsed,
                    )
                )
                activities.awaitIdle()
                true
            }
        }
        val outcome = QuestOutcome(
            commandId = command.commandId,
            accepted = accepted,
            revision = currentRevision(),
            rejection = if (accepted) null else QuestRejection.COMMAND_REJECTED,
        )
        processed[command.commandId] = ProcessedCommand(command, outcome)
        outcome
    }

    override suspend fun snapshot(activityId: String): QuestSnapshot = mutex.withLock {
        val player = playerState()
        val state = activityState(player)
        val active = state.findActive(activityId)
        val activity = registry.get(activityId)
        val step = active?.let { current ->
            activity?.steps?.firstOrNull { it.id == current.currentStepId }
        }
        val choices = if (active == null || activity == null || step == null) {
            emptyList()
        } else {
            step.choices.map { choice ->
                QuestChoice(
                    id = choice.id,
                    text = choice.text,
                    kind = choice.kind.name,
                    available = activityEngine.isChoiceAvailable(
                        activity = activity,
                        active = active,
                        choice = choice,
                        playerFlags = player.flags,
                        itemHeldProvider = { itemId, source ->
                            source == "player" && itemChecker.hasItem(itemId, 1)
                        },
                        visitedStepsProvider = { stepId -> active.visitCount(stepId) > 0 },
                    ),
                    hideIfLocked = choice.hideIfLocked,
                )
            }
        }
        QuestSnapshot(
            activityId = activityId,
            revision = player.version,
            status = when {
                active != null -> QuestStatus.ACTIVE
                state.isCompleted(activityId) -> QuestStatus.COMPLETED
                else -> QuestStatus.NOT_STARTED
            },
            currentStepId = active?.currentStepId,
            questStats = active?.questStats ?: emptyMap(),
            stringStats = active?.stringStats ?: emptyMap(),
            flags = player.flags,
            credits = player.credits,
            choices = choices,
        )
    }

    private suspend fun currentRevision(): Long = playerState().version

    private suspend fun playerState(): PlayerState.Active =
        when (val result = playerEngine.current()) {
            is Result.Success -> result.value as? PlayerState.Active
                ?: error("QuestSession requires active PlayerState")
            is Result.Failure -> error("PlayerState unavailable: ${result.error.message}")
        }

    private fun activityState(player: PlayerState.Active): ActivityState =
        player.group?.stateOf(playerId) ?: player.activities

    private data class ProcessedCommand(
        val command: QuestCommand,
        val outcome: QuestOutcome,
    )
}
```

- [ ] **Step 5: Increment the existing saved revision on quest writes**

В `ActivitySlices.acceptLocked` заменить:

```kotlin
val updated = currentState.copy(activities = trackedState)
```

на:

```kotlin
val updated = currentState.copy(
    activities = trackedState,
    version = currentState.version + 1,
)
```

В `ActivitySlices.writeActivities` заменить весь метод:

```kotlin
private suspend fun writeActivities(newState: ActivityState) {
    playerEngine.updateActive { current ->
        val attempts = recordNewlyCompleted(current.attempts, current.activities, newState)
        val group = current.group
        if (group == null) {
            current.copy(
                activities = newState,
                attempts = attempts,
                version = current.version + 1,
            )
        } else {
            current.copy(
                activities = newState,
                group = group.withStateOf(playerId, newState),
                attempts = attempts,
                version = current.version + 1,
            )
        }
    }
}
```

Не использовать `ActivityState.version` и не добавлять новое save-поле.

- [ ] **Step 6: Wire the session boundary**

В `SessionSlices.kt` добавить imports:

```kotlin
import org.oncraft.app.slices.session.quest.QuestSessionImpl
import org.oncraft.session.api.quest.QuestSession
```

В primary constructor сразу после `val activitySlices: ActivitySlices,` добавить:

```kotlin
val quests: QuestSession,
```

Сразу после создания `activitySlices` добавить:

```kotlin
val quests = QuestSessionImpl(
    activities = activitySlices,
    activityEngine = activityEngine,
    registry = registry.activity,
    playerEngine = playerEngine,
    playerId = localPlayerId,
    itemChecker = itemChecker,
)
```

В возвращаемый `SessionSlices(...)` сразу после `activitySlices = activitySlices,` добавить:

```kotlin
quests = quests,
```

Других вызовов конструктора `SessionSlices` нет; старое поле `activitySlices` не удалять.

- [ ] **Step 7: Run the contract test to verify GREEN**

```bash
./gradlew :slices-session:test --tests '*QuestSessionContractTest' --console=plain
```

Expected: `BUILD SUCCESSFUL`; `commands revisions duplicates and snapshots share one boundary` — `PASSED`.

- [ ] **Step 8: Run existing session regressions**

```bash
./gradlew :slices-session:test --tests '*ActivitySlicesTest' --tests '*QuestSessionContractTest' --rerun-tasks --console=plain
```

Expected: оба существующих `ActivitySlicesTest` и новый contract test — `PASSED`, `0 failed`.

- [ ] **Step 9: Commit**

```bash
git add session-api/src/main/kotlin/org/oncraft/session/api/quest/QuestSession.kt slices-session/src/main/kotlin/org/oncraft/app/slices/session/quest/QuestSessionImpl.kt slices-session/src/main/kotlin/org/oncraft/app/slices/session/activity/ActivitySlices.kt slices-session/src/main/kotlin/org/oncraft/app/slices/session/SessionSlices.kt slices-session/src/test/kotlin/org/oncraft/app/slices/session/quest/QuestSessionContractTest.kt docs/superpowers/plans/2026-11-01-quest-session-minimal.md
git commit -m "feat: add minimal quest session boundary"
```

### Task 2: `corelib` save/load через новый boundary

**Files:**
- Modify: `app/src/test/kotlin/org/oncraft/app/save/activity/CorelibSaveRoundTripTest.kt`

**Interfaces:**
- Consumes: `QuestCommand.Accept`, `QuestCommand.Choose`, `QuestSession.dispatch/snapshot` из Task 1.
- Produces: save/load characterization, где команды идут через boundary, а `PlayerSaveSection → GameSaveService → PlayerEngine.restore` остаётся production-цепочкой.

- [ ] **Step 1: Replace the test with the QuestSession walkthrough**

Полное содержимое `CorelibSaveRoundTripTest.kt`:

```kotlin
package org.oncraft.app.save.activity

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.activity.engine.ItemChecker
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.app.save.sections.PlayerSaveSection
import org.oncraft.app.slices.session.activity.ActivitySlices
import org.oncraft.app.slices.session.quest.QuestSessionImpl
import org.oncraft.core.errors.Result
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.inventory.model.Inventory
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.save.model.GameSaveService
import org.oncraft.save.model.SaveFormat
import org.oncraft.save.model.SaveMigrator
import org.oncraft.save.model.SaveRegistry
import org.oncraft.session.api.quest.QuestCommand
import org.oncraft.session.api.quest.QuestOutcome
import org.oncraft.session.api.quest.QuestSession
import org.oncraft.stat.model.StatConfig
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CorelibSaveRoundTripTest {

    @TempDir
    lateinit var tempDir: Path

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    @Test
    fun `corelib v1 save round-trip preserves active quest state`() = runBlocking {
        val activity = loadActivity()
        val statConfig = loadStatConfig()
        val fixture = fixture(activity, statConfig)

        try {
            val initial = fixture.quests.snapshot(activity.id)
            val accepted = dispatch(
                fixture.quests,
                QuestCommand.Accept(
                    commandId = "corelib-accept",
                    activityId = activity.id,
                    expectedRevision = initial.revision,
                ),
            )
            val chosen = dispatch(
                fixture.quests,
                QuestCommand.Choose(
                    commandId = "corelib-d0-silent",
                    activityId = activity.id,
                    expectedRevision = accepted.revision,
                    choiceId = "d0_silent",
                ),
            )
            val beforeSnapshot = fixture.quests.snapshot(activity.id)
            assertEquals(chosen.revision, beforeSnapshot.revision)
            assertEquals("d1_morning", beforeSnapshot.currentStepId)
            assertTrue(beforeSnapshot.questStats.isNotEmpty(), "questStats пусты")
            val before = activePlayer(fixture.playerEngine)

            val saveRegistry = SaveRegistry().apply {
                register(PlayerSaveSection(fixture.playerEngine))
            }
            val saves = GameSaveService(
                saveDir = tempDir,
                registry = saveRegistry,
                playerNameProvider = { "Ranger" },
                migrator = SaveMigrator(
                    migrations = emptyList(),
                    currentVersion = SaveFormat.CURRENT_VERSION,
                ),
            )

            val saved = saves.save(SLOT)
            assertTrue(saved is Result.Success, "сохранение не создано: $saved")
            val loadedResult = saves.load(SLOT)
            assertTrue(loadedResult is Result.Success, "сохранение не загружено: $loadedResult")

            val loaded = (loadedResult as Result.Success).value
            assertEquals(1, SaveFormat.CURRENT_VERSION)
            assertEquals(1, loaded.formatVersion)
            val playerNode = assertNotNull(loaded.sections["player"], "нет секции player")
            val restoredState = mapper.treeToValue(playerNode, PlayerState::class.java)
            val restoredEngine = PlayerEngine(
                PLAYER_ID,
                emptyPlayer(),
                InMemoryEventBus(),
            )
            val restored = restoredEngine.restore(restoredState)
            assertTrue(restored is Result.Success, "player restore failed: $restored")

            val after = activePlayer(restoredEngine)
            assertEquals(before.credits, after.credits)
            assertEquals(before.flags, after.flags)
            assertEquals(before.activities, after.activities)
            assertEquals(before.version, after.version)
            assertEquals(beforeSnapshot.revision, after.version)
            assertEquals(beforeSnapshot.flags, after.flags)
            assertEquals(beforeSnapshot.credits, after.credits)

            val restoredActivity = assertNotNull(after.activities.findActive(activity.id))
            assertEquals("d1_morning", restoredActivity.currentStepId)
            assertEquals(beforeSnapshot.questStats, restoredActivity.questStats)
            assertEquals(beforeSnapshot.stringStats, restoredActivity.stringStats)
        } finally {
            fixture.slices.close()
        }
    }

    private suspend fun dispatch(quests: QuestSession, command: QuestCommand): QuestOutcome {
        val outcome = quests.dispatch(command)
        assertTrue(outcome.accepted, "команда отклонена: $outcome")
        return outcome
    }

    private fun fixture(activity: Activity, statConfig: StatConfig): Fixture {
        val registry = ActivityRegistry().also { it.register(activity) }
        val statConfigs = mapOf(activity.statConfigId!! to statConfig)
        val eventBus = InMemoryEventBus()
        val playerEngine = PlayerEngine(PLAYER_ID, emptyPlayer(), eventBus)
        val itemChecker = ItemChecker { _, _ -> true }
        val engine = ActivityEngine(registry, statConfigs)
        val slices = ActivitySlices(
            engine = engine,
            registry = registry,
            playerEngine = playerEngine,
            eventBus = eventBus,
            playerId = PLAYER_ID,
            itemChecker = itemChecker,
            statConfigs = statConfigs,
        )
        val quests = QuestSessionImpl(
            activities = slices,
            activityEngine = engine,
            registry = registry,
            playerEngine = playerEngine,
            playerId = PLAYER_ID,
            itemChecker = itemChecker,
        )
        return Fixture(slices, quests, playerEngine)
    }

    private fun emptyPlayer(): PlayerState.Active =
        PlayerState.Active(playerId = PLAYER_ID, credits = 0L, inventory = Inventory.EMPTY)

    private suspend fun activePlayer(engine: PlayerEngine): PlayerState.Active =
        (engine.current() as Result.Success).value as PlayerState.Active

    private fun projectRoot(): Path {
        var dir = Path.of("").toAbsolutePath()
        while (!Files.exists(dir.resolve("settings.gradle.kts"))) {
            dir = dir.parent ?: error("project root not found")
        }
        return dir
    }

    private fun loadActivity(): Activity = mapper.readValue(
        Files.readString(
            projectRoot().resolve("content/activities/corelib.json"),
            Charsets.UTF_8,
        ),
        Activity::class.java,
    )

    private fun loadStatConfig(): StatConfig = mapper.readValue(
        Files.readString(
            projectRoot().resolve("content/stats/corelib.json"),
            Charsets.UTF_8,
        ),
        StatConfig::class.java,
    )

    private data class Fixture(
        val slices: ActivitySlices,
        val quests: QuestSession,
        val playerEngine: PlayerEngine,
    )

    private companion object {
        const val PLAYER_ID = "player"
        const val SLOT = "corelib_v1"
    }
}
```

- [ ] **Step 2: Run the converted save/load test**

```bash
./gradlew :app:test --tests '*CorelibSaveRoundTripTest' --rerun-tasks --console=plain
```

Expected: `BUILD SUCCESSFUL`; save/load тест — `PASSED`; `formatVersion == 1`, полный `ActivityState`, текущий шаг, questStats, stringStats, flags, credits и revision сохранены.

- [ ] **Step 3: Run save-model and existing corelib regressions**

```bash
./gradlew :save-model:test --rerun-tasks --console=plain
./gradlew :ui-desktop:test --tests '*CorelibWalkthroughUiTest' --rerun-tasks --console=plain
```

Expected: обе команды `BUILD SUCCESSFUL`; все save-model тесты и 3 `CorelibWalkthroughUiTest` — `PASSED`.

- [ ] **Step 4: Commit**

```bash
git add app/src/test/kotlin/org/oncraft/app/save/activity/CorelibSaveRoundTripTest.kt
git commit -m "test: drive corelib save through quest session"
```

### Task 3: Стенд механик целиком через команды

**Files:**
- Modify: `slices-session/src/test/kotlin/org/oncraft/app/slices/session/activity/MechanicsShowcaseSlicesTest.kt`

**Interfaces:**
- Consumes: все пять `QuestCommand` из Task 1; `AdvanceHour` сам делает `enqueue(TimeHourPassedEvent)` и `awaitIdle()`.
- Produces: session-level стенд без прямых вызовов `ActivitySlices` для команд или чтения прогресса.

- [ ] **Step 1: Replace direct ActivitySlices calls with QuestSession commands**

Полное содержимое `MechanicsShowcaseSlicesTest.kt`:

```kotlin
package org.oncraft.app.slices.session.activity

import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.activity.engine.ItemChecker
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.app.source.FileActivitySource
import org.oncraft.app.slices.session.quest.QuestSessionImpl
import org.oncraft.core.errors.Result
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.inventory.model.Inventory
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.session.api.quest.QuestCommand
import org.oncraft.session.api.quest.QuestOutcome
import org.oncraft.session.api.quest.QuestSession
import org.oncraft.session.api.quest.QuestSnapshot
import org.oncraft.session.api.quest.QuestStatus
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MechanicsShowcaseSlicesTest {

    @Test
    fun `mechanics showcase completes through QuestSession`() = runBlocking {
        val activity = loadActivity()
        val fixture = fixture(activity)

        try {
            var revision = snapshot(fixture).revision
            revision = dispatch(
                fixture,
                QuestCommand.Accept("accept", ACTIVITY_ID, revision),
            ).revision
            assertEquals("briefing", snapshot(fixture).currentStepId)
            assertEquals(5, snapshot(fixture).questStats["paperwork"])

            revision = dispatch(
                fixture,
                QuestCommand.Choose("ask-more", ACTIVITY_ID, revision, "ask_more"),
            ).revision
            assertEquals("briefing", snapshot(fixture).currentStepId)
            revision = dispatch(
                fixture,
                QuestCommand.Choose("take-job", ACTIVITY_ID, revision, "take_job"),
            ).revision
            assertEquals("safe_code", snapshot(fixture).currentStepId)

            revision = dispatch(
                fixture,
                QuestCommand.SubmitInput("safe-code-wrong", ACTIVITY_ID, revision, "111"),
            ).revision
            assertEquals(111, snapshot(fixture).questStats["safe_code"])
            revision = dispatch(
                fixture,
                QuestCommand.SubmitInput("safe-code-right", ACTIVITY_ID, revision, "742"),
            ).revision
            assertEquals(742, snapshot(fixture).questStats["safe_code"])
            revision = dispatch(
                fixture,
                QuestCommand.Choose("open-safe", ACTIVITY_ID, revision, "open_safe"),
            ).revision

            revision = dispatch(
                fixture,
                QuestCommand.SubmitInput("tumblers", ACTIVITY_ID, revision, "2 3 1 2"),
            ).revision
            assertEquals("2-3-1-2", snapshot(fixture).stringStats["tumblers"])
            revision = dispatch(
                fixture,
                QuestCommand.Choose("open-lock", ACTIVITY_ID, revision, "open_lock"),
            ).revision
            assertEquals("patrol_sync", snapshot(fixture).currentStepId)

            revision = withTimeout(1_000) {
                dispatch(
                    fixture,
                    QuestCommand.AdvanceHour("advance-hour", ACTIVITY_ID, revision, 1L),
                ).revision
            }
            if (snapshot(fixture).currentStepId == "warehouse_cold") {
                revision = dispatch(
                    fixture,
                    QuestCommand.Choose("to-warehouse", ACTIVITY_ID, revision, "to_warehouse"),
                ).revision
            }
            assertEquals("warehouse", snapshot(fixture).currentStepId)
            assertNotNull(snapshot(fixture).questStats["patrol_mood"])

            revision = dispatch(
                fixture,
                QuestCommand.CompleteMinigame("minigame-win", ACTIVITY_ID, revision, "win"),
            ).revision
            assertEquals("report", snapshot(fixture).currentStepId)
            assertEquals(2, snapshot(fixture).questStats["evidence_score"])

            revision = dispatch(
                fixture,
                QuestCommand.Choose("hand-in", ACTIVITY_ID, revision, "hand_in"),
            ).revision
            assertEquals("verdict", snapshot(fixture).currentStepId)
            dispatch(
                fixture,
                QuestCommand.Choose("finish", ACTIVITY_ID, revision, "finish"),
            )

            assertEquals(QuestStatus.COMPLETED, snapshot(fixture).status)
        } finally {
            fixture.slices.close()
        }
    }

    private suspend fun dispatch(fixture: Fixture, command: QuestCommand): QuestOutcome {
        val outcome = fixture.quests.dispatch(command)
        assertTrue(outcome.accepted, "команда отклонена: $outcome")
        return outcome
    }

    private suspend fun snapshot(fixture: Fixture): QuestSnapshot =
        fixture.quests.snapshot(ACTIVITY_ID)

    private fun fixture(activity: Activity): Fixture {
        val registry = ActivityRegistry().also { it.register(activity) }
        val eventBus = InMemoryEventBus()
        val playerEngine = PlayerEngine(
            PLAYER_ID,
            PlayerState.Active(
                playerId = PLAYER_ID,
                credits = 0L,
                inventory = Inventory.EMPTY,
            ),
            eventBus,
        )
        val itemChecker = ItemChecker { _, _ -> true }
        val engine = ActivityEngine(registry, emptyMap())
        val slices = ActivitySlices(
            engine = engine,
            registry = registry,
            playerEngine = playerEngine,
            eventBus = eventBus,
            playerId = PLAYER_ID,
            itemChecker = itemChecker,
            statConfigs = emptyMap(),
        )
        val quests = QuestSessionImpl(
            activities = slices,
            activityEngine = engine,
            registry = registry,
            playerEngine = playerEngine,
            playerId = PLAYER_ID,
            itemChecker = itemChecker,
        )
        return Fixture(slices, quests)
    }

    private fun projectRoot(): Path {
        var dir = Path.of("").toAbsolutePath()
        while (!Files.exists(dir.resolve("settings.gradle.kts"))) {
            dir = dir.parent ?: error("project root not found")
        }
        return dir
    }

    private fun loadActivity(): Activity {
        val result = FileActivitySource(
            projectRoot().resolve("content/activities"),
        ).load()
        check(result is Result.Success) { "activities load failed: $result" }
        return result.value.firstOrNull { it.id == ACTIVITY_ID }
            ?: error("$ACTIVITY_ID not found in real content")
    }

    private data class Fixture(
        val slices: ActivitySlices,
        val quests: QuestSession,
    )

    private companion object {
        const val PLAYER_ID = "player"
        const val ACTIVITY_ID = "mechanics_showcase"
    }
}
```

- [ ] **Step 2: Run the converted stand**

```bash
./gradlew :slices-session:test --tests '*MechanicsShowcaseSlicesTest' --rerun-tasks --console=plain
```

Expected: `BUILD SUCCESSFUL`; `mechanics showcase completes through QuestSession` — `PASSED`; прямых `enqueue`, `awaitIdle`, `accept`, `chooseStep`, `submitInput`, `completeMinigame` в сценарии нет.

- [ ] **Step 3: Run session and engine-only stand regressions**

```bash
./gradlew :slices-session:test --tests '*ActivitySlicesTest' --tests '*QuestSessionContractTest' --tests '*MechanicsShowcaseSlicesTest' --rerun-tasks --console=plain
./gradlew :activity-engine:test --tests '*MechanicsShowcaseTest' --rerun-tasks --console=plain
```

Expected: все session-level тесты и 5 engine-only тестов стенда — `PASSED`, `0 failed`.

- [ ] **Step 4: Commit**

```bash
git add slices-session/src/test/kotlin/org/oncraft/app/slices/session/activity/MechanicsShowcaseSlicesTest.kt
git commit -m "test: drive mechanics showcase through quest commands"
```

### Task 4: Полная приёмка минимального вертикального среза

**Files:**
- Только исправления файлов из Tasks 1–3, если проверки выявили несоответствие этому плану.

**Interfaces:**
- Consumes: production boundary и все characterization/regression suites из Tasks 1–3.
- Produces: проверенный минимальный PR; полный RFC и миграция остальных панелей остаются последующими PR.

- [ ] **Step 1: Verify the diff and save-format guardrails**

```bash
git status --short
git diff --check
git diff --stat
```

Вручную проверить diff:

- Изменены только файлы из раздела `File Structure`.
- `SaveFormat.kt`, `SaveMigrator.kt`, save/replay schema и `content/` не изменены; миграций нет.
- `PlayerState.version` увеличивается в `acceptLocked` и `writeActivities`; новых revision-полей нет.
- `QuestSessionImpl` не использует wall clock, `runBlocking`, `Random.Default` или persistent dedup.
- `SessionSlices.activitySlices` сохранён, а `quests` добавлен; существующие UI и `ActivitySlicesTest` не переписаны на новый API.

Expected: `git diff --check` без вывода; все guardrails выполняются.

- [ ] **Step 2: Run the complete acceptance suite without cache-only success**

```bash
export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew :app:test --tests '*CorelibSaveRoundTripTest' :slices-session:test --tests '*ActivitySlicesTest' --tests '*QuestSessionContractTest' --tests '*MechanicsShowcaseSlicesTest' :ui-desktop:test --tests '*CorelibWalkthroughUiTest' :activity-engine:test --tests '*MechanicsShowcaseTest' :save-model:test --rerun-tasks --console=plain
```

Expected: `BUILD SUCCESSFUL`; все обязательные тесты выполнены и `PASSED`; `0 failures`, `0 errors`, `0 skipped`. По сравнению с characterization baseline `46/46` добавлен один contract test, поэтому итог — `47/47`.

- [ ] **Step 3: Review the minimal-PR boundary**

Проверить, что в diff отсутствуют Compose migration, UI-финалы/чат, render-bridge, map/battle/social projections, persistent dedup и replay/save schema changes. Если любой из этих пунктов появился, вынести его из этого PR, а не расширять приёмку.

Expected: PR доказывает только работающий Command → Snapshot вертикальный срез, `corelib` save v1 и стенд механик. Полный RFC не объявляется завершённым этим PR.
