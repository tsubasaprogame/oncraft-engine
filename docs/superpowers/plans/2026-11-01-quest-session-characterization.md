# Quest Session Characterization Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** До изменения квестового runtime закрепить интеграционный baseline: реальный `corelib` переживает save/load формата версии 1, а стенд механик проходит через `ActivitySlices`.

**Architecture:** Первый PR меняет только тесты и не меняет production-код. Существующие engine/UI-level walkthrough остаются; два новых characterization-теста проверяют persistent player state и session-level оркестрацию, которые затем станут внутренними деталями `QuestSession`.

**Tech Stack:** Kotlin 2.1.20, JDK 17, Gradle 8.13, JUnit 5, Jackson, корутины, существующие `ActivitySlices`, `PlayerEngine`, `GameSaveService`.

**Spec:** GitHub issue `tsubasaprogame/oncraft#1` с уточнением: миграции сохранений не нужны, поддерживается только `SaveFormat.CURRENT_VERSION = 1`.

## Global Constraints

- Не изменять production-код, JSON-контент, формат сохранения, `SaveFormat.CURRENT_VERSION` или `SaveMigrator` в этом PR.
- Не добавлять миграции и не проверять чтение старых версий; единственная поддерживаемая версия сохранения — `1`.
- Save/load-проверка использует production-цепочку `ActivitySlices → PlayerSaveSection → GameSaveService → PlayerState restore`.
- `corelib` и `mechanics_showcase` загружаются из реального `content/`; статической проверки графа недостаточно.
- Новые characterization-тесты должны проходить на неизменённом коде. Падение означает существующий дефект: остановить PR и сообщить его, не ослабляя assertions.
- Не открывать окна, не использовать OpenGL и не добавлять зависимости.
- После изменений обязательны существующие `CorelibWalkthroughUiTest`, `MechanicsShowcaseTest`, `ActivitySlicesTest` и полный `:save-model:test`.
- JDK: `export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"; export PATH="$JAVA_HOME/bin:$PATH"`.
- Каждый коммит содержит только перечисленные файлы; чужие изменения не staging.

## File Structure

- Create `app/src/test/kotlin/org/oncraft/app/save/activity/CorelibSaveRoundTripTest.kt` — реальный `corelib`, промежуточное состояние квеста и round-trip через файл версии 1.
- Create `slices-session/src/test/kotlin/org/oncraft/app/slices/session/activity/MechanicsShowcaseSlicesTest.kt` — полный стенд механик через session API, включая input, событие sync и мини-игру.
- Не изменять существующие тесты: они остаются независимым baseline до появления нового runtime.

---

### Task 1: Save/load реального `corelib` версии 1

**Files:**
- Create: `app/src/test/kotlin/org/oncraft/app/save/activity/CorelibSaveRoundTripTest.kt`
- Create: `docs/superpowers/plans/2026-11-01-quest-session-characterization.md`

**Interfaces:**
- Consumes: `ActivitySlices.accept(String)`, `ActivitySlices.chooseStep(String, String)`, `PlayerSaveSection`, `GameSaveService.save/load`, `PlayerEngine.restore(PlayerState)`.
- Produces: тест `corelib v1 save round-trip preserves active quest state`, обязательный для последующих PR QuestSession. Production-интерфейсы не меняются.

- [ ] **Step 1: Write the characterization test**

Создать файл со следующим содержимым:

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
import org.oncraft.core.errors.Result
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.inventory.model.Inventory
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.save.model.GameSaveService
import org.oncraft.save.model.SaveFormat
import org.oncraft.save.model.SaveMigrator
import org.oncraft.save.model.SaveRegistry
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
            assertTrue(fixture.slices.accept(activity.id), "corelib не принялся")
            assertTrue(
                fixture.slices.chooseStep(activity.id, "d0_silent"),
                "d0_silent не применился",
            )
            val before = activePlayer(fixture.playerEngine)
            assertEquals(
                "d1_morning",
                before.activities.findActive(activity.id)?.currentStepId,
            )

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
            assertEquals(SaveFormat.CURRENT_VERSION, loaded.formatVersion)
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

            val restoredActivity = assertNotNull(after.activities.findActive(activity.id))
            assertEquals("d1_morning", restoredActivity.currentStepId)
            assertTrue(restoredActivity.questStats.isNotEmpty(), "questStats потеряны")
        } finally {
            fixture.slices.close()
        }
    }

    private fun fixture(activity: Activity, statConfig: StatConfig): Fixture {
        val registry = ActivityRegistry().also { it.register(activity) }
        val statConfigs = mapOf(activity.statConfigId!! to statConfig)
        val eventBus = InMemoryEventBus()
        val playerEngine = PlayerEngine(PLAYER_ID, emptyPlayer(), eventBus)
        val slices = ActivitySlices(
            engine = ActivityEngine(registry, statConfigs),
            registry = registry,
            playerEngine = playerEngine,
            eventBus = eventBus,
            playerId = PLAYER_ID,
            itemChecker = ItemChecker { _, _ -> true },
            statConfigs = statConfigs,
        )
        return Fixture(slices, playerEngine)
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
        val playerEngine: PlayerEngine,
    )

    private companion object {
        const val PLAYER_ID = "player"
        const val SLOT = "corelib_v1"
    }
}
```

- [ ] **Step 2: Run the new test against unchanged production code**

```bash
export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew :app:test --tests '*CorelibSaveRoundTripTest' --console=plain
```

Expected: `BUILD SUCCESSFUL`, тест `corelib v1 save round-trip preserves active quest state` — `PASSED`. При `FAILED` остановиться и зафиксировать существующий save/load-дефект; production-фикс не включать в этот PR.

- [ ] **Step 3: Run existing save and corelib regressions**

```bash
./gradlew :save-model:test --rerun-tasks --console=plain
./gradlew :ui-desktop:test --tests '*CorelibWalkthroughUiTest' --console=plain
```

Expected: обе команды `BUILD SUCCESSFUL`; `:save-model:test` выполнен, а не получен только из cache; все 3 теста `CorelibWalkthroughUiTest` — `PASSED`.

- [ ] **Step 4: Commit**

```bash
git add docs/superpowers/plans/2026-11-01-quest-session-characterization.md app/src/test/kotlin/org/oncraft/app/save/activity/CorelibSaveRoundTripTest.kt
git commit -m "test: cover corelib v1 save round-trip"
```

### Task 2: Стенд механик через session boundary

**Files:**
- Create: `slices-session/src/test/kotlin/org/oncraft/app/slices/session/activity/MechanicsShowcaseSlicesTest.kt`

**Interfaces:**
- Consumes: `ActivitySlices.accept`, `chooseStep`, `submitInput`, `enqueue`, `awaitIdle`, `completeMinigame` из Task 1 без изменения сигнатур.
- Produces: тест `mechanics showcase completes through ActivitySlices`, который позже можно перевести на `QuestSession.dispatch` без изменения сценария и assertions.

- [ ] **Step 1: Write the characterization test**

Создать файл со следующим содержимым:

```kotlin
package org.oncraft.app.slices.session.activity

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.activity.engine.ItemChecker
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.core.errors.Result
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.event.model.TimeHourPassedEvent
import org.oncraft.inventory.model.Inventory
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MechanicsShowcaseSlicesTest {

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    @Test
    fun `mechanics showcase completes through ActivitySlices`() = runBlocking {
        val activity = loadActivity()
        val fixture = fixture(activity)

        try {
            assertTrue(fixture.slices.accept(ACTIVITY_ID))
            assertEquals("briefing", active(fixture).currentStepId)
            assertEquals(5, active(fixture).questStats["paperwork"])

            assertTrue(fixture.slices.chooseStep(ACTIVITY_ID, "ask_more"))
            assertEquals("briefing", active(fixture).currentStepId)
            assertTrue(fixture.slices.chooseStep(ACTIVITY_ID, "take_job"))
            assertEquals("safe_code", active(fixture).currentStepId)

            assertTrue(fixture.slices.submitInput(ACTIVITY_ID, "111"))
            assertEquals(111, active(fixture).questStats["safe_code"])
            assertTrue(fixture.slices.submitInput(ACTIVITY_ID, "742"))
            assertEquals(742, active(fixture).questStats["safe_code"])
            assertTrue(fixture.slices.chooseStep(ACTIVITY_ID, "open_safe"))

            assertTrue(fixture.slices.submitInput(ACTIVITY_ID, "2 3 1 2"))
            assertEquals("2-3-1-2", active(fixture).stringStat("tumblers"))
            assertTrue(fixture.slices.chooseStep(ACTIVITY_ID, "open_lock"))
            assertEquals("patrol_sync", active(fixture).currentStepId)

            fixture.slices.enqueue(TimeHourPassedEvent("sync", 0L, 1L, 1L))
            withTimeout(1_000) { fixture.slices.awaitIdle() }
            if (active(fixture).currentStepId == "warehouse_cold") {
                assertTrue(fixture.slices.chooseStep(ACTIVITY_ID, "to_warehouse"))
            }
            assertEquals("warehouse", active(fixture).currentStepId)
            assertNotNull(active(fixture).questStats["patrol_mood"])

            assertTrue(fixture.slices.completeMinigame(ACTIVITY_ID, "win"))
            assertEquals("report", active(fixture).currentStepId)
            assertEquals(2, active(fixture).questStats["evidence_score"])

            assertTrue(fixture.slices.chooseStep(ACTIVITY_ID, "hand_in"))
            assertEquals("verdict", active(fixture).currentStepId)
            assertTrue(fixture.slices.chooseStep(ACTIVITY_ID, "finish"))

            val state = player(fixture)
            assertTrue(state.activities.isCompleted(ACTIVITY_ID))
            assertFalse(state.activities.isActive(ACTIVITY_ID))
        } finally {
            fixture.slices.close()
        }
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
        val slices = ActivitySlices(
            engine = ActivityEngine(registry, emptyMap()),
            registry = registry,
            playerEngine = playerEngine,
            eventBus = eventBus,
            playerId = PLAYER_ID,
            itemChecker = ItemChecker { _, _ -> true },
            statConfigs = emptyMap(),
        )
        return Fixture(slices, playerEngine)
    }

    private suspend fun player(fixture: Fixture): PlayerState.Active =
        (fixture.playerEngine.current() as Result.Success).value as PlayerState.Active

    private suspend fun active(fixture: Fixture) =
        player(fixture).activities.active.getValue(ACTIVITY_ID)

    private fun projectRoot(): Path {
        var dir = Path.of("").toAbsolutePath()
        while (!Files.exists(dir.resolve("settings.gradle.kts"))) {
            dir = dir.parent ?: error("project root not found")
        }
        return dir
    }

    private fun loadActivity(): Activity = mapper.readValue(
        Files.readString(
            projectRoot().resolve("content/activities/mechanics_showcase.json"),
            Charsets.UTF_8,
        ),
        Activity::class.java,
    )

    private data class Fixture(
        val slices: ActivitySlices,
        val playerEngine: PlayerEngine,
    )

    private companion object {
        const val PLAYER_ID = "player"
        const val ACTIVITY_ID = "mechanics_showcase"
    }
}
```

- [ ] **Step 2: Run the new test against unchanged production code**

```bash
export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew :slices-session:test --tests '*MechanicsShowcaseSlicesTest' --console=plain
```

Expected: `BUILD SUCCESSFUL`, `mechanics showcase completes through ActivitySlices` — `PASSED`. При `FAILED` остановиться и зафиксировать расхождение engine-only и session-level поведения; не удалять соответствующий шаг и не ослаблять проверку.

- [ ] **Step 3: Run existing stand and session regressions**

```bash
./gradlew :activity-engine:test --tests '*MechanicsShowcaseTest' --console=plain
./gradlew :slices-session:test --tests '*ActivitySlicesTest' --tests '*MechanicsShowcaseSlicesTest' --console=plain
```

Expected: все 5 существующих тестов стенда, 2 теста `ActivitySlicesTest` и новый session-level тест — `PASSED`.

- [ ] **Step 4: Commit**

```bash
git add slices-session/src/test/kotlin/org/oncraft/app/slices/session/activity/MechanicsShowcaseSlicesTest.kt
git commit -m "test: run mechanics showcase through activity session"
```

### Task 3: Полная приёмка characterization baseline

**Files:**
- Только исправления ошибок в двух новых тестах, если ревью нашло несоответствие этому плану. Production-файлы и контент остаются неизменными.

**Interfaces:**
- Consumes: оба новых теста и существующие regression suites.
- Produces: проверенный baseline, после которого разрешено отдельным PR вводить `QuestSession`.

- [ ] **Step 1: Verify that the PR contains only tests and this plan**

```bash
git status --short
git diff --check
git diff --stat master...HEAD
```

Expected: в списке только два новых `.kt` теста и этот `.md`; `git diff --check` без вывода. Если ветка ведётся не от `master`, заменить `master` на фактическую base branch, не меняя остальную проверку.

- [ ] **Step 2: Run all required acceptance checks without cache-only success**

```bash
export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew :app:test --tests '*CorelibSaveRoundTripTest' :slices-session:test --tests '*ActivitySlicesTest' --tests '*MechanicsShowcaseSlicesTest' :ui-desktop:test --tests '*CorelibWalkthroughUiTest' :activity-engine:test --tests '*MechanicsShowcaseTest' :save-model:test --rerun-tasks --console=plain
```

Expected: `BUILD SUCCESSFUL`; новые save/load и session-level стенд — `PASSED`; 3 corelib walkthrough, 5 engine-level стенда, 2 ActivitySlices и все save-model тесты — `PASSED`; `0 failed`.

- [ ] **Step 3: Review the migration guardrails**

Проверить diff вручную:

- `SaveFormat.kt`, `SaveMigrator.kt`, production `ActivitySlices.kt`, `ActivityEngine.kt` и `content/` не изменены.
- Новый save-тест явно утверждает `formatVersion == 1` и использует `SaveMigrator(emptyList(), 1)`.
- Нет новых миграций, backward-compatibility веток или изменений JSON.
- Оба новых теста закрывают `ActivitySlices` в `finally` и не оставляют процессов/окон.

Expected: все пункты выполняются. После этого baseline готов; реализацию `QuestSession` начинать отдельным PR и отдельным планом.
