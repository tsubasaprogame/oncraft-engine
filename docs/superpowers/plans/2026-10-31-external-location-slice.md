# External Location Slice Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Перенести посадку за полный 90-тиковый ход, взлёт и facilities в LWJGL через существующий LocationTransitionService без дублирования бизнес-правил.

**Architecture:** Additive render DTO и host-side pending в CommandGate. SnapshotMapper вычисляет canLand каждый снапшот; provider обновляет GalaxyState/facilities после location-команд. Клиентская проекция прогресса не является источником истины.

**Tech Stack:** Kotlin 2.1.20, JDK 17, Gradle 8.13, Jackson, JUnit 5, LWJGL 3.3.6/OpenGL 3.3, JOML, корутины.

**Spec:** `docs/superpowers/specs/2026-10-31-external-location-slice-design.md`

## Global Constraints

- Полный ход 90 тиков для Compose и LWJGL заменяет отдельный час посадки; takeoff сохраняет час.
- REQUEST/COMPLETE только в `PLANNING`; COMPLETE требует совпадающий host pending и `tick-requestTick >= 90`.
- Rejected COMPLETE очищает pending и публикует инвалидирующий snapshot; rejected-only без state dirty не публикуется.
- Refresh failure отправляет protocol error, не cached location; следующий drain повторяет refresh.
- Нет станций, quest UI, LLM, surface scenes, `runBlocking` в GameLoop callbacks или нового формата сейва.
- TDD RED→GREEN, независимые ревью, явный staging без чужих изменений.
- JDK: `export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"; export PATH="$JAVA_HOME/bin:$PATH"`.

## Review Focus

- 89-й тик и RESOLVING не дают посадку; 90-й в PLANNING даёт ровно одну — Tasks 3–4 и E2E.
- Rejected COMPLETE не оставляет pending после reconnect — Task 3.
- Приближение к планете меняет landableTargetIds на обычных тиках без location commands — Task 2.
- Refresh failure не публикует устаревшую/ложную локацию — Task 3.
- Полная петля стоит ровно 2 часа, не 3 и не 1 — Task 1 и E2E.

---

### Task 1: Общее правило 90 тиков в домене и Compose

**Files:**
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/slices/session/location/LocationTransitionService.kt`
- Modify: `slices-session/src/test/kotlin/org/oncraft/app/slices/session/location/LocationTransitionServiceTest.kt`
- Modify: `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/world/LandingCoordinator.kt`
- Modify: `ui-desktop/src/test/kotlin/org/oncraft/ui/desktop/LandingCoordinatorTest.kt`

**Interfaces:**
- `completeLanding` не вызывает `advanceTime`.
- `LandingCoordinator` завершает только после 90 тиков от запроса и canLand, в PLANNING.

- [ ] **Step 1: Change tests to the owner rule first**

Обновить/добавить: completeLanding сам не меняет GameTime; полная петля подлёт+takeoff = +2h; 89 тиков нет completion, 90-й создаёт один; ускоренный batch не пропускает границу; вне зоны completion отсутствует.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :slices-session:test --tests '*LocationTransitionServiceTest' :ui-desktop:test --tests '*LandingCoordinatorTest'`
Expected: FAIL на старом часе/31 тиках.

- [ ] **Step 3: Implement the shared 90-tick rule**

Удалить landing advanceTime, оставив takeoff. Хранить elapsed ticks с начала pending в LandingCoordinator и завершать только на 90-м при canLand/PLANNING, не прогрессируя в паузе.

- [ ] **Step 4: Run affected tests**

Run: `./gradlew :slices-session:test :ui-desktop:test`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add slices-session ui-desktop
git commit -m "feat: require a full turn before landing"
```

### Task 2: Location DTO, provider и mapper

**Files:**
- Modify: `render-api/src/main/kotlin/org/oncraft/render/api/RenderContract.kt`
- Modify: `render-api/src/test/kotlin/org/oncraft/render/api/RenderJsonTest.kt`
- Create: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/LocationSnapshotProvider.kt`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/SnapshotMapper.kt`
- Tests: `LocationSnapshotProviderTest.kt`, `SnapshotMapperTest.kt`

**Interfaces:**
- DTO согласно Spec §3; `LocationSnapshotProvider.refresh/current`; `SnapshotMapper.map(session, location, pendingLanding)`.

- [ ] **Step 1: Write failing JSON/provider/mapper tests**

Round-trip/defaults новых DTO и pending. Provider отдаёт SPACE/PLANET/FACILITY и facilities. Mapper обновляет canLand targets на каждом снапшоте и пустой список вне SPACE. Refresh failure возвращает RenderProtocolError.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :render-api:test :render-bridge:test --tests '*LocationSnapshotProviderTest' --tests '*SnapshotMapperTest'`
Expected: FAIL — DTO/provider отсутствуют.

- [ ] **Step 3: Implement additive protocol and projection**

Сохранить существующий ship/combat mapping. Не добавлять доменные типы в render-api. `landableTargetIds` вычисляется в mapper на каждом вызове.

- [ ] **Step 4: Run affected tests**

Run: `./gradlew :render-api:test :render-bridge:test --tests '*LocationSnapshotProviderTest' --tests '*SnapshotMapperTest'`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add render-api render-bridge
git commit -m "feat: map location state into render snapshots"
```

### Task 3: Suspend location commands, host pending и runtime invalidation

**Files:**
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/CommandGate.kt`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/BridgeRuntime.kt`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/RenderTcpServer.kt`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/BridgeMain.kt`
- Tests: `CommandGateTest.kt`, `BridgeRuntimeTest.kt`

**Interfaces:**
- `CommandGate(locationTransitions: LocationTransitionService? = null)`; `suspend fun drain`.
- Host `PendingLanding(targetId, requestTick)` и `pendingLanding()` для mapper.
- `BridgeRuntime.drainCommands` suspend; `RenderTcpServer.sendError`.

- [ ] **Step 1: Write failing command/runtime tests**

Каждая команда и blank/unavailable/domain failure/duplicate; REQUEST в RESOLVING и повторный при pending; COMPLETE без pending/89/RESOLVING/несовпадающий target; успех на 90; rejected COMPLETE очищает pending и публикует инвалидирующий snapshot; refresh failure protocol error + retry; rejected-only без dirty не публикуется.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :render-bridge:test --tests '*CommandGateTest' --tests '*BridgeRuntimeTest'`
Expected: FAIL — location drain/pending отсутствует.

- [ ] **Step 3: Implement pending, dispatch and publication rules**

Использовать существующий completed/inFlight путь для всех ACK. После accepted REQUEST сохранить target/tick. После любого COMPLETE очистить pending. Runtime сравнивает pending до/после drain для state dirty. Refresh error никогда не публикует cached location и повторяется при следующем drain.

- [ ] **Step 4: Run all bridge tests**

Run: `./gradlew :render-bridge:test`
Expected: PASS, включая combat/determinism/reconnect.

- [ ] **Step 5: Commit**

```bash
git add render-bridge
git commit -m "feat: apply full-turn landing commands at tick boundaries"
```

### Task 4: Чистая клиентская location-логика

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LandingTargetSelector.kt`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LocationInputController.kt`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LocationPresentation.kt`
- Tests: соответствующие `*Test.kt`.

**Interfaces:**
- `LandingTargetSelector.nearestPlanetOrMoon(snapshot): String?`.
- `LocationInputController` создаёт REQUEST/COMPLETE/TAKEOFF/ENTER/LEAVE по snapshot/mode, не хранит скрытую доменную истину.
- `LocationPresentation` строит progress `min(90, tick-requestTick)`, facility-pips и title.

- [ ] **Step 1: Write failing pure-JVM tests**

Nearest planet/moon; 89 нет COMPLETE, 90 один в PLANNING; canLand обязателен; rejected/failure/reconnect pending recovery; second request запрещён; facility sparse indexes и mode-specific keys; progress только по snapshot.tick.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :render-lwjgl:test --tests '*Location*' --tests '*LandingTargetSelectorTest'`
Expected: FAIL — классы отсутствуют.

- [ ] **Step 3: Implement pure logic**

Использовать только render-api/Kotlin. Pending восстанавливается из snapshot; никакого самостоятельного завершения без host pending и 90 тиков.

- [ ] **Step 4: Run tests and coverage**

Run: `./gradlew :render-lwjgl:test :render-lwjgl:jacocoTestCoverageVerification`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add render-lwjgl
git commit -m "feat: add testable location controls"
```

### Task 5: Location-режимы и геометрический визуал LWJGL

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LocationGlOverlay.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GlRenderer.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt`
- Modify: `render-lwjgl/build.gradle.kts`
- Tests: `LocationPresentationTest.kt`, при необходимости GL smoke.

**Interfaces:**
- Consumes: Tasks 1–4 и существующий frame input adapter.
- Produces: SPACE/PLANET/FACILITY rendering и mode-specific GLFW input/title.

- [ ] **Step 1: Add failing final presentation cases**

Прогресс 0/45/90, facility-pips с настоящими индексами, PLANET title со списком facilities, FACILITY title с текущим заведением, отсутствие боевых slot-pips вне SPACE.

- [ ] **Step 2: Run presentation tests to verify they fail**

Run: `./gradlew :render-lwjgl:test --tests '*LocationPresentationTest'`
Expected: FAIL на новых элементах модели.

- [ ] **Step 3: Implement overlay and GLFW wiring**

PLANET использует увеличенную сферу; FACILITY — тёмный экран. Использовать существующие overlay shaders и reusable exact-limit buffer. GL только render-поток; `LocationGlOverlay` явно в glOnlyClasses. `1…9`, `L`, `T`, `Esc` только в подходящем режиме.

- [ ] **Step 4: Run client checks**

Run: `./gradlew :render-lwjgl:test :render-lwjgl:check`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add render-lwjgl
git commit -m "feat: render landing and facility modes in LWJGL"
```

### Task 6: Сквозная приёмка и финальное ревью

**Files:**
- Create: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/ExternalLocationE2ETest.kt`
- Изменения production только по failing-first результатам ревью.

**Interfaces:**
- Consumes: Tasks 1–5.
- Produces: реальная TCP петля и полный quality gate.

- [ ] **Step 1: Add real TCP location E2E**

На реальной GalaxyEngine/SystemSession/LocationTransitionService: REQUEST в PLANNING; COMPLETE на 89 и RESOLVING отклоняется; 90 тиков → PLANNING → COMPLETE → enter → leave → takeoff. Проверить +2h, один event на переход, pending null, rejected COMPLETE invalidation и reconnect pending projection.

- [ ] **Step 2: Run E2E and full verification**

Run: `./gradlew :render-bridge:test --tests '*ExternalLocationE2ETest'`
Expected: PASS.
Run: `./gradlew test :render-api:check :render-bridge:check :render-lwjgl:check --rerun-tasks --console=plain`
Expected: BUILD SUCCESSFUL, 0 failures, coverage gates PASS.

- [ ] **Step 3: Live visual smoke and cleanup**

Проверить L/progress 90/PLANET/facility/takeoff в живом окне без раннего перехода. Остановить bridge/client по конкретным PID и проверить порт/jps. Временные логи удалить.

- [ ] **Step 4: Fresh whole-slice review and one fix wave**

Проверить Spec §§2–7, особенно 90 тиков, +2h, rejected COMPLETE invalidation, refresh retry, input/render mode consistency. Critical/Important исправить RED→GREEN.

- [ ] **Step 5: Commit E2E and final fixes**

```bash
git add render-bridge/src/test/kotlin/org/oncraft/render/bridge/ExternalLocationE2ETest.kt
git commit -m "test: verify full-turn location loop end to end"
```
