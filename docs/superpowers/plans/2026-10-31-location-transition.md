# Location Transition Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Дать Compose и будущему внешнему клиенту единый движковый переход «космос ↔ планета/луна ↔ заведение» с корректным боем и временной стоимостью.

**Architecture:** Stateless `LocationTransitionService` в `:slices-session` оркестрирует существующие `GalaxyEngineAPI` и `FlightSession`; `GalaxyState` остаётся единственным persistent location state. Compose только вызывает сервис и проецирует результат в NavigationState.

**Tech Stack:** Kotlin 2.1.20, JDK 17, Gradle 8.13, JUnit 5, корутины.

**Spec:** `docs/superpowers/specs/2026-10-31-location-transition-design.md`

## Global Constraints

- Не менять render-api/render-bridge/Jackson/BenchmarkScene и работу форка.
- Не добавлять LocationState в PlayerState, новый Gradle-модуль, станции, quest UI или planet surfaces.
- Посадка и взлёт стоят ровно по одному часу; `advanceTime` не выполняет world tick.
- `endCombat()` Failure отменяет посадку; любой Failure completeLanding отменяет UI pending/progress.
- Полного rollback нет; время начисляется только после всех успешных мутаций.
- TDD RED→GREEN и независимые ревью; чужие изменения не staging.
- JDK: `export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"; export PATH="$JAVA_HOME/bin:$PATH"`.

## Review Focus

- Отказ `endCombat` в RESOLVING не вызывает land и не оставляет pending — Tasks 1–2.
- Ошибка GalaxyEngine.land не списывает час и не телепортирует — Task 1.
- Взлёт/возврат в ту же систему не даёт второй час, реальный гиперпрыжок сохраняет час — Task 2.
- Повторный complete и facility failure не меняют состояние — Tasks 1–2.

---

### Task 1: `LocationTransitionService` и движковые тесты

**Files:**
- Create: `slices-session/src/main/kotlin/org/oncraft/app/slices/session/location/LocationTransitionService.kt`
- Create: `slices-session/src/main/kotlin/org/oncraft/app/slices/session/location/LandingPlan.kt`
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/slices/session/SessionSlices.kt`
- Create: `slices-session/src/test/kotlin/org/oncraft/app/slices/session/location/LocationTransitionServiceTest.kt`

**Interfaces:**
- `LocationTransitionService.plan/completeLanding/takeoff/enterFacility/leaveFacility` и `LandingPlan` согласно Spec §3.
- `SessionSlices.locationTransitions: LocationTransitionService`.

- [ ] **Step 1: Write failing transition tests**

Покрыть plan дальней цели/луны/unknown/no-session; complete premature/success/combat PLANNING/combat RESOLVING/land failure/repeat; takeoff +90 и полную петлю +180; facility success/failure. Проверять состояние, autopilot, velocity, время, отсутствие world tick и события.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :slices-session:test --tests '*LocationTransitionServiceTest'`
Expected: FAIL — сервис отсутствует.

- [ ] **Step 3: Implement the stateless orchestrator**

Следовать порядку Spec §4. Использовать существующие Result/GalaxyEngineAPI/FlightSession, не дублировать проверки GalaxyEngine. Создать сервис после sessionLoader и добавить поле в SessionSlices.

- [ ] **Step 4: Run transition and existing landing tests**

Run: `./gradlew :slices-session:test --tests '*LocationTransitionServiceTest' --tests '*LandingZoneTest' --tests '*AdvanceTimeRegressionTest'`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add slices-session
git commit -m "feat: centralize location transitions"
```

### Task 2: Compose использует единый переход и не дублирует время

**Files:**
- Modify: `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/Main.kt`
- Modify: `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/system/SystemScreenHost.kt`
- Tests: соответствующие UI/landing tests без нового окна.

**Interfaces:**
- Consumes: `root.session.locationTransitions` из Task 1.
- Produces: вся посадка/взлёт/facility navigation через сервис; LandingCoordinator остаётся только визуальной проекцией.

- [ ] **Step 1: Add failing integration regressions**

Закрепить: complete Failure вызывает `navState.cancelLanding`; takeoff больше не вызывает `advanceTime` в Main; вход в ту же систему не добавляет час, а реальная смена системы добавляет ровно один. Использовать существующие UI-test helpers, без GL/окна.

- [ ] **Step 2: Run regressions to verify they fail**

Run: `./gradlew :ui-desktop:test --tests '*Landing*' --tests '*Takeoff*' --tests '*SystemScreen*'`
Expected: FAIL на старой дублирующей логике.

- [ ] **Step 3: Replace Compose mutations with the service**

`onLandRequest` использует `plan`; completion использует `completeLanding` и cancel при Failure; takeoff/facility используют сервис. NavigationState обновляется только после Success. `SystemScreenHost` начисляет час только при `fromSystemId != systemId`.

- [ ] **Step 4: Run all affected tests**

Run: `./gradlew :ui-desktop:test :slices-session:test`
Expected: PASS, включая существующий LandingCoordinatorTest и полные переходы.

- [ ] **Step 5: Commit**

```bash
git add ui-desktop
git commit -m "fix: unify landing flow and time costs"
```

### Task 3: Полная приёмка и независимое ревью

**Files:**
- Только failing-first исправления по результатам ревью.

- [ ] **Step 1: Run complete verification**

Run: `./gradlew test --rerun-tasks --console=plain`
Expected: BUILD SUCCESSFUL, 0 failures.

- [ ] **Step 2: Fresh whole-slice review**

Проверить Spec §§2–5 и все вызовы transition/advanceTime в Compose. Критические сценарии: бой RESOLVING, ошибка land, pending cancel, повторный complete, реальный гиперпрыжок и полная петля +180.

- [ ] **Step 3: Final consistency and cleanup**

Run: `git diff --check`, `git status --short`, `jps -l`.
Expected: исходники серии закоммичены, форк/Jackson не затронут, фоновых игровых процессов нет.
