# Render LWJGL Interaction Controller Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Вынести snapshot/input/command behavior и interaction view model из GL-файла, проверяя поведение отдельно от нативного контекста и не меняя отрисовку.

**Architecture:** `InteractionModalController.kt` становится headless-границей между `RenderSnapshot`, `InteractionLayout`, GLFW input и `RenderCommand`. `InteractionGlOverlay.kt` сохраняет только GL resources и rendering; существующие типы и signatures остаются в том же package, поэтому `LwjglMain` и `GlRenderer` не меняются.

**Tech Stack:** Kotlin, Gradle, JUnit 5, существующие GLFW constants и LWJGL.

## Global Constraints

- Работать только в `oncraft-render-interaction`, ветка `feat/render-interaction-architecture`.
- Не менять `:ui-desktop`, DTO, `RENDER_SCHEMA_VERSION = 1` и wire-протокол.
- Не менять draw/rendering behavior, `LwjglMain`, `GlRenderer` или публичные signatures контроллера.
- Поведенческие тесты не создают GLFW window и GL context; нативные проверки остаются в `InteractionGlOverlayTest`.
- Покрытие `:render-api` / `:render-bridge` / `:render-lwjgl`: LINE >= 80%, BRANCH >= 75%.
- Не выполнять commit, push или GitHub issue без отдельной просьбы пользователя.
- JDK 17: `C:\Users\User\.jdks\ms-17.0.20.1`.

---

### Task 1: Headless interaction boundary

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/InteractionModalController.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/InteractionGlOverlay.kt`

**Interfaces:**
- Consumes: существующие `RenderSnapshot`, `InteractionLayout`, `InteractionInputController`, `InteractionCommandGate`, `UiTheme`.
- Produces: неизменные `InteractionGlModel`, `InteractionModalController.update`, `updateLayout`, `acknowledge`, `onKey`, `scroll`, `mouseButton`, `palette`, `isActive`.

- [x] **Step 1: Добавить failing architecture test**

В `InteractionModalControllerTest` проверить, что GL source не объявляет `InteractionModalController` и `InteractionGlModel`, а отдельный `InteractionModalController.kt` существует.

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-lwjgl:test --tests "org.oncraft.render.lwjgl.InteractionModalControllerTest"
```

Expected: FAIL на `class InteractionModalController` внутри `InteractionGlOverlay.kt`; существующие behavior tests служат safety net для переноса.

- [x] **Step 2: Перенести model и controller без изменения кода**

Создать `InteractionModalController.kt` в том же package и перенести из `InteractionGlOverlay.kt` целиком `InteractionGlModel` и `InteractionModalController` вместе с их GLFW/API imports. В новом файле не должно быть `org.lwjgl.opengl` imports.

Сохранить точные публичные signatures:

```kotlin
data class InteractionGlModel(
    val title: String,
    val subtitle: String,
    val status: String,
    val body: String,
    val summaryTitle: String,
    val summaryLines: List<String>,
    val choices: List<RenderChoice>,
    val focusedChoiceIndex: Int = -1,
    val hoveredChoiceIndex: Int = -1,
    val bodyScroll: Float = 0f,
    val choicesScroll: Float = 0f,
    val activityNavigation: Boolean = false,
)

class InteractionModalController(
    commandIds: () -> String,
    initialTheme: UiTheme,
)
```

Из GL-файла удалить только перенесённые declarations и ставшие неиспользуемыми imports. `InteractionGlResourceBackend`, `InteractionGlOverlay`, shader code и весь `draw` path оставить в исходном порядке.

- [x] **Step 3: Проверить компиляцию и behavior после переноса**

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-lwjgl:test --tests "org.oncraft.render.lwjgl.InteractionGlOverlayTest"
```

Expected: BUILD SUCCESSFUL; внешние вызовы компилируются без изменений, все 17 тестов сохраняют результат исходного прогона.

### Task 2: Отделить behavior tests от native GL tests

**Files:**
- Create: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/InteractionModalControllerTest.kt`
- Modify: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/InteractionGlOverlayTest.kt`

**Interfaces:**
- Consumes: неизменный `InteractionModalController` и test fixtures из исходного test file.
- Produces: отдельный headless test suite для snapshot/input/command behavior; GL suite только для resources/rendering.

- [x] **Step 1: Перенести 11 behavior tests и их fixtures**

Перенести в `InteractionModalControllerTest` сценарии J/Esc, J from activities, Tab eligibility, mouse/scroll capture, shared in-flight gate в обоих направлениях, keyboard paging/focus/numeric activation, activity selection/rewards, mouse activity navigation, inactive modal и terminal dialogue projection.

Перенести только необходимые fixtures с неизменными значениями:

```kotlin
private fun snapshot(
    dialogue: RenderDialogue? = null,
    activity: RenderActivitySummary? = null,
) = RenderSnapshot(
    sequence = 1,
    tick = 1,
    systemId = "sol",
    worldPhase = RenderWorldPhase.PLANNING,
    ships = emptyList(),
    bodies = emptyList(),
    location = RenderLocation(kind = RenderLocationKind.FACILITY, facilityId = "facility"),
    interaction = RenderInteraction(
        credits = 250,
        dialogue = dialogue,
        activities = listOfNotNull(activity),
    ),
)

private fun dialogue() = RenderDialogue(
    sessionId = "session",
    dialogueId = "hub",
    npcId = "npc",
    title = "Hub",
    speaker = "Собеседник",
    body = "Реплика",
    choices = listOf(RenderChoice("next", "Далее")),
)

private fun activity() = RenderActivitySummary(
    activityId = "delivery",
    title = "Доставка",
    body = "Текст задания",
    objective = "Получить данные",
    status = RenderActivityStatus.AVAILABLE,
    canAccept = true,
    reward = RenderReward(credits = 100),
)
```

Оставить `WIDTH = 1280`, `HEIGHT = 720`; не переносить `glfwInit`, `GL.createCapabilities`, native resource helpers и pixel assertions.

- [x] **Step 2: Оставить GL suite сфокусированным**

Удалить из `InteractionGlOverlayTest` перенесённые tests/fixtures и неиспользуемые imports. Сохранить Cyrillic rendering, scroll/resize buffers, close, scale-two rendering и constructor failure cleanup без изменений.

- [x] **Step 3: Проверить suites раздельно**

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-lwjgl:test --tests "org.oncraft.render.lwjgl.InteractionModalControllerTest"
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-lwjgl:test --tests "org.oncraft.render.lwjgl.InteractionGlOverlayTest"
```

Expected: BUILD SUCCESSFUL для обеих команд; controller suite содержит 12 tests (11 behavior + 1 architecture) и не инициализирует native window, GL suite содержит 6 tests.

### Task 3: Полная проверка и roadmap

**Files:**
- Modify: `docs/superpowers/plans/2026-11-01-render-interaction-architecture.md`
- Modify: `docs/superpowers/plans/2026-11-01-render-lwjgl-interaction-controller.md`

- [x] **Step 1: Запустить связанные тесты и coverage**

Run:

```bash
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :slices-session:test :render-api:test :render-bridge:test :render-lwjgl:test
JAVA_HOME="C:\Users\User\.jdks\ms-17.0.20.1" ./gradlew.bat :render-api:jacocoTestCoverageVerification :render-bridge:jacocoTestCoverageVerification :render-lwjgl:jacocoTestCoverageVerification
```

Expected: BUILD SUCCESSFUL; нулевые failures/errors; LINE >= 80%, BRANCH >= 75%.

- [x] **Step 2: Проверить diff и отметить milestone 5**

Run:

```bash
git diff --check
git status --short
git diff -- render-api/src/main/kotlin/org/oncraft/render/api/RenderContract.kt ui-desktop render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GlRenderer.kt
git branch --show-current
```

Expected: DTO, `:ui-desktop`, `LwjglMain`, `GlRenderer` не изменены; draw path не менялся, whitespace errors нет. Отметить milestone 5 выполненным, ветку и worktree сохранить без коммита.
