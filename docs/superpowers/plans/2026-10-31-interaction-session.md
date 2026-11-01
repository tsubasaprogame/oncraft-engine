# InteractionSession Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Дать Compose и будущему внешнему клиенту единый quest-цикл через InteractionSession без дублирования Dialogue/Activity логики.

**Architecture:** `:slices-session` фасад связывает существующие DialogueEngine, ActivitySlices, PlayerDialogueActionApplier, PlayerEngine и GalaxyEngine. Shared transitionMutex сериализует location/interaction; ActivitySlices.awaitIdle даёт барьер событий. Compose DialogueHost становится тонким адаптером.

**Tech Stack:** Kotlin 2.1.20, JDK 17, Gradle 8.13, Jackson, JUnit 5, корутины/Mutex/Channel.

**Spec:** `docs/superpowers/specs/2026-10-31-interaction-session-design.md`

## Global Constraints

- Нет нового quest engine, наград, corelib изменений, станций или LWJGL quest UI.
- `transitionMutex` нереентерабелен: Start/Complete используют private locked-варианты без повторного захвата/awaitIdle.
- На первой ошибке действия останавливаемся; полного rollback нет; повтор выбора не дублирует действия; терминальная сессия закрывается.
- awaitIdle обрабатывает предыдущие события до чтения/мутации и не оставляет ожидание после close.
- `PlanetLandedEvent` и legacy `LandingCompletedEvent` не публикуются одновременно.
- TDD RED→GREEN и независимые ревью; явный staging без чужих изменений.
- JDK: `export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"; export PATH="$JAVA_HOME/bin:$PATH"`.

## Review Focus

- Вложенный Start/Complete не блокируется на mutex — Task 1.
- `land()` → dialogueChoices/turnIn видит обработанное событие — Tasks 1–2.
- Ошибка после selectChoice не приводит к повторной награде или скрытому продолжению — Task 1.
- Неверный hubNpcId не засчитывает TALK_TO другому NPC — Task 1.
- Смена локации не вклинивается между facility-проверкой и accept/turnIn — Task 1.

---

### Task 1: InteractionSession, mutex и Activity awaitIdle

**Files:**
- Create: `slices-session/src/main/kotlin/org/oncraft/app/slices/session/interaction/InteractionSession.kt`
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/slices/session/SessionSlices.kt`
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/slices/session/location/LocationTransitionService.kt`
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/slices/session/activity/ActivitySlices.kt`
- Tests: `InteractionSessionTest.kt`, `ActivitySlicesTest.kt`, location tests.

**Interfaces:**
- `InteractionSession` по Spec §3 и `root.session.interactions`.
- `ActivitySlices.awaitIdle()`.
- Shared transitionMutex и private accept/turnIn locked-варианты без повторного захвата.

- [ ] **Step 1: Write failing interaction and barrier tests**

Проверить hub dialogue/NPC, context после события, Start/Complete один раз, action failure stop/no repeat, correct/wrong facility accept/turnIn, awaitIdle ordering/close, вложенный Start/Complete без deadlock и location mutex.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :slices-session:test --tests '*InteractionSessionTest' --tests '*ActivitySlicesTest'`
Expected: FAIL — фасад/awaitIdle отсутствуют.

- [ ] **Step 3: Implement the facade and event barrier**

Использовать существующие Result/DialogueEngine/ActivitySlices/Applier. Публичные методы только locking-обёртки; chooseDialogue вызывает private locked-варианты. Barrier — sealed queue message + CompletableDeferred, обработанный actor под mutex.

- [ ] **Step 4: Run affected tests**

Run: `./gradlew :slices-session:test`
Expected: PASS, включая location/activity regressions.

- [ ] **Step 5: Commit**

```bash
git add slices-session
git commit -m "feat: unify dialogue and activity interactions"
```

### Task 2: Activity location и сквозной quest E2E

**Files:**
- Modify: `galaxy-engine/src/main/kotlin/org/oncraft/galaxy/engine/GalaxyEngineAPI.kt`
- Modify: `galaxy-engine/src/main/kotlin/org/oncraft/galaxy/engine/GalaxyEngine.kt`
- Modify: `activity-engine/src/main/kotlin/org/oncraft/activity/engine/ActivityEngine.kt`
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/slices/session/SessionSlices.kt`
- Tests: `ActivityEngineLocationTest.kt`, `LocationInteractionE2ETest.kt`, Galaxy tests.

**Interfaces:**
- `GalaxyEngineAPI.matchesLocation(locationId): Boolean = false`.
- `matchVisit` принимает PlanetLandedEvent и LandingCompletedEvent.

- [ ] **Step 1: Write failing location and E2E tests**

CHECK_LOCATION только facility/system/current; PlanetLandedEvent продвигает VISIT один раз. Полный цикл land → hub dialogue accept → choice ready → turnIn +100 один раз → takeoff +2h. Повторный turnIn отклонён.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :galaxy-engine:test :activity-engine:test :slices-session:test --tests '*LocationInteractionE2ETest'`
Expected: FAIL — provider/matchVisit отсутствует.

- [ ] **Step 3: Implement location provider and canonical visit matching**

Подключить синхронный matchesLocation в ActivityEngine через SessionSlices. Не публиковать второе landing event. Не менять rewards/corelib.

- [ ] **Step 4: Run affected tests and corelib walkthrough**

Run: `./gradlew :galaxy-engine:test :activity-engine:test :slices-session:test :ui-desktop:test`
Expected: PASS, включая corelib.

- [ ] **Step 5: Commit**

```bash
git add galaxy-engine activity-engine slices-session ui-desktop/src/test
git commit -m "feat: connect quest progress to actual locations"
```

### Task 3: Compose DialogueHost использует фасад

**Files:**
- Modify: `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/dialogue/DialogueHost.kt`
- Tests: соответствующие Dialogue/Compose tests.

**Interfaces:**
- Consumes: `root.session.interactions` и его context/result contracts.
- Produces: тонкий Compose adapter без собственного Start/Complete routing.

- [ ] **Step 1: Add failing production-path regression**

Проверить, что DialogueHost использует InteractionSession для start/choices/select/close, а Start/Complete не проходит отдельный UI-маршрут. Состояние после ошибки не отображается как успешное.

- [ ] **Step 2: Run regressions to verify they fail**

Run: `./gradlew :ui-desktop:test --tests '*Dialogue*'`
Expected: FAIL на старом ручном routing.

- [ ] **Step 3: Delegate Compose to InteractionSession**

Сохранить существующую навигацию/отображение и refresh. Удалить локальный context builder и Start/Complete branches.

- [ ] **Step 4: Run all affected tests**

Run: `./gradlew :ui-desktop:test :slices-session:test`
Expected: PASS, включая corelib.

- [ ] **Step 5: Commit**

```bash
git add ui-desktop
git commit -m "refactor: delegate dialogue flow to interaction session"
```

### Task 4: Полная приёмка и финальное ревью

**Files:**
- Только failing-first исправления.

- [ ] **Step 1: Run complete verification**

Run: `./gradlew test --rerun-tasks --console=plain`
Expected: BUILD SUCCESSFUL, 0 failures.

- [ ] **Step 2: Fresh whole-slice review**

Проверить Spec §§2–6: nested mutex, event barrier, NPC identity, action failure semantics, location race, canonical VISIT, +2h и отсутствие дублированной награды.

- [ ] **Step 3: Final consistency and cleanup**

Run: `git diff --check`, `git status --short`, `jps -l`.
Expected: исходники серии закоммичены, чужие изменения не затронуты, игровых процессов нет.
