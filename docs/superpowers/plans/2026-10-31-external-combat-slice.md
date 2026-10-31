# External Combat Slice Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Дать игроку полноценный SR2-подобный per-weapon бой в отдельном LWJGL-клиенте без переноса домена или Compose.

**Architecture:** `:render-api` передаёт плоские боевые DTO; `:render-bridge` мапит существующие `FlightSession`/`CombatState` и применяет идемпотентные команды; `:render-lwjgl` содержит чистую input/picking/presentation/timeline-логику и тонкий GL-only слой. Доменная боевую модель и resolve-then-render не меняются.

**Tech Stack:** Kotlin 2.1.20, JDK 17, Gradle 8.13, Jackson 2.18.2, JUnit 5, LWJGL 3.3.6, OpenGL 3.3 core, JOML.

**Spec:** `docs/superpowers/specs/2026-10-31-external-combat-slice-design.md`

## Global Constraints

- `:render-api` и `:render-lwjgl` не импортируют доменные типы или Compose; GL вызывается только render-потоком.
- Каждая команда имеет уникальный `commandId`; повтор не применяет доменную мутацию повторно.
- Новые JSON-поля имеют defaults; `RENDER_SCHEMA_VERSION` остаётся `1`.
- Оружие поставляет только `ModuleWeaponResolver`; клиент не дублирует enabled/broken/energy и не вычисляет урон, попадание или смерть.
- HP не анимируется вычитанием `RenderShot.damage`; защита использует `shieldReduction`, не legacy `shieldHp`.
- Новые модули сохраняют LINE ≥ 80% и BRANCH ≥ 75%; GL-only код исключается явно и минимально.
- JDK для Gradle: `export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"; export PATH="$JAVA_HOME/bin:$PATH"`.
- В дереве есть чужие незакоммиченные docs-правки. Перед каждым `git add` проверять `git status --short` и staging ограничивать файлами задачи.

## Review Focus

- Позднее подключение в середине хода: выстрелы не должны проигрываться раньше `delayTicks` — Task 4 timeline tests.
- Разреженные индексы слотов: клавиша `2` не должна превращаться в `slotIndex == 2` — Task 4 input tests и Task 2 mapper tests.
- Повтор snapshot/команды: один выстрел и одна доменная мутация, независимо от `sequence` — Tasks 3–4.
- Изменение camera/zoom/resize и перекрывающиеся корабли: picking не должен выбирать другой объект — Task 4 picking tests.
- Нулевой/отрицательный HP, граница `distance == range` и отсутствие combat: presentation не должна падать или выдумывать состояние — Task 4 presentation tests.

---

### Task 1: Боевой additive-контракт `:render-api`

**Files:**
- Modify: `render-api/src/main/kotlin/org/oncraft/render/api/RenderContract.kt`
- Test: `render-api/src/test/kotlin/org/oncraft/render/api/RenderJsonTest.kt`

**Interfaces:**
- Produces: `RenderWeapon`, `RenderWeaponTarget`, `RenderShot`, `RenderCombat`; `RenderShip.weapons/shieldReductionPercent`; `RenderSnapshot.combat`; `RenderCommand.slotIndex/targetId`; команды `START_COMBAT`, `SET_WEAPON_TARGET`, `CLEAR_WEAPON_TARGET`.
- Точные поля соответствуют Spec §4; списки по умолчанию пустые, combat по умолчанию `null`.

- [ ] **Step 1: Write failing round-trip and compatibility tests**

Добавить тесты: (1) snapshot с двумя оружиями, двумя назначениями и двумя shots переживает JSON round-trip с сохранением порядка; (2) три новые команды сохраняют `slotIndex/targetId`; (3) JSON без `weapons`, `combat` и `shieldReductionPercent` возвращает defaults; (4) `CLEAR_WEAPON_TARGET` не требует `targetId`.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :render-api:test --tests org.oncraft.render.api.RenderJsonTest`
Expected: FAIL — новые DTO/поля/enum отсутствуют.

- [ ] **Step 3: Implement the additive contract**

Добавить только primitives/String/List/nested render-DTO. Не менять существующие обязательные параметры и не импортировать доменные типы.

- [ ] **Step 4: Run API tests and architectural checks**

Run: `./gradlew :render-api:test :core:test --tests org.oncraft.arch.LayerRulesTest`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add render-api/src/main/kotlin/org/oncraft/render/api/RenderContract.kt render-api/src/test/kotlin/org/oncraft/render/api/RenderJsonTest.kt
git commit -m "feat: extend render protocol for weapon combat"
```

### Task 2: Боевой `SnapshotMapper`

**Files:**
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/SnapshotMapper.kt`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/BenchmarkScene.kt`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/BridgeMain.kt`
- Test: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/SnapshotMapperTest.kt`
- Test: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/BenchmarkSceneTest.kt`

**Interfaces:**
- Consumes: DTO из Task 1; `WeaponResolver.weaponsFor(ShipInstance)`; `SessionSlices.moduleWeaponResolver`.
- Produces: `SnapshotMapper(weaponResolver: WeaponResolver = NoOpWeaponResolver)`; combat snapshot с raw `weaponTargets`, `sharedTargetId` и полным `lastShots` timing.

- [ ] **Step 1: Write failing mapper tests**

На реальной `SystemSession` с player/NPC и оружием проверить: player получает resolved `damage/range/initiative/damageType`, NPC — пустой список; разреженный `slotIndex` сохраняется; `shieldReductionPercent` берётся из stats; combat содержит raw targets + shared fallback; `turnNumber/tickRemaining/resolutionTicksTotal` и `volleyIndex/delayTicks/from/to` совпадают с доменом; два `map()` меняют sequence, но не turn/shots. Synthetic benchmark ships получают `weapons=emptyList()`.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :render-bridge:test --tests org.oncraft.render.bridge.SnapshotMapperTest --tests org.oncraft.render.bridge.BenchmarkSceneTest`
Expected: FAIL — боевой mapping отсутствует.

- [ ] **Step 3: Implement mapping without simulation**

Резолвить оружие только player. Мапить `elapsedTicks` не нужно: клиент вычислит `resolutionTicksTotal - tickRemaining`. Не фильтровать unknown/dead targets и не сортировать `lastShots`. Передать `root.session.moduleWeaponResolver` в `BridgeMain`.

- [ ] **Step 4: Run mapper tests**

Run: `./gradlew :render-bridge:test --tests org.oncraft.render.bridge.SnapshotMapperTest --tests org.oncraft.render.bridge.BenchmarkSceneTest`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add render-bridge/src/main/kotlin/org/oncraft/render/bridge/SnapshotMapper.kt render-bridge/src/main/kotlin/org/oncraft/render/bridge/BenchmarkScene.kt render-bridge/src/main/kotlin/org/oncraft/render/bridge/BridgeMain.kt render-bridge/src/test/kotlin/org/oncraft/render/bridge/SnapshotMapperTest.kt render-bridge/src/test/kotlin/org/oncraft/render/bridge/BenchmarkSceneTest.kt
git commit -m "feat: map combat state into render snapshots"
```

### Task 3: Команды боя и публикация в `PLANNING`

**Files:**
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/CommandGate.kt`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/BridgeRuntime.kt`
- Test: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/CommandGateTest.kt`
- Test: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/BridgeRuntimeTest.kt`

**Interfaces:**
- Consumes: команды Task 1; `FlightSession.startCombat`, `combatSetWeaponTarget`, `combatSetWaypoint`.
- Produces: валидированные боевые команды и один новый snapshot после batch с хотя бы одним accepted ACK.

- [ ] **Step 1: Write failing command and runtime tests**

Покрыть: START_COMBAT один раз; два SET на разные slot/target; CLEAR одного не трогает другой; blank target, missing/negative/non-WEAPON slot, unknown target, no-combat и RESOLVING; duplicate pending/completed не повторяет commandLog; SET_AUTOPILOT в бою вызывает `combatSetWaypoint`; accepted batch в PLANNING публикует один snapshot без тика, rejected-only — нет.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :render-bridge:test --tests org.oncraft.render.bridge.CommandGateTest --tests org.oncraft.render.bridge.BridgeRuntimeTest`
Expected: FAIL — новые ветки отсутствуют.

- [ ] **Step 3: Implement validation, dispatch and publication**

Коды: `INVALID_TARGET_ID`, `INVALID_SLOT_INDEX`, существующий `DOMAIN_REJECTED`. Семантическая проверка SET требует реальный WEAPON-слот; CLEAR её не требует. Все ACK проходят общий completed/inFlight путь. `BridgeRuntime.drainCommands()` сначала отправляет ACK, затем один раз публикует итоговый snapshot при accepted.

- [ ] **Step 4: Run bridge tests**

Run: `./gradlew :render-bridge:test --tests 'org.oncraft.render.bridge.*'`
Expected: PASS, включая прежние reconnect/determinism tests.

- [ ] **Step 5: Commit**

```bash
git add render-bridge/src/main/kotlin/org/oncraft/render/bridge/CommandGate.kt render-bridge/src/main/kotlin/org/oncraft/render/bridge/BridgeRuntime.kt render-bridge/src/test/kotlin/org/oncraft/render/bridge/CommandGateTest.kt render-bridge/src/test/kotlin/org/oncraft/render/bridge/BridgeRuntimeTest.kt
git commit -m "feat: apply weapon commands at tick boundaries"
```

### Task 4: Чистая боевую логику LWJGL

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/CombatInputController.kt`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/ShipPicker.kt`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/CombatPresentation.kt`
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/VolleyTimeline.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/OrbitCamera.kt`
- Tests: соответствующие `*Test.kt` в `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/`

**Interfaces:**
- `CombatInputController(commandIds: () -> String)`: `armedSlots`, `toggleWeapon`, `armAll`, `clearLocal`, `assign(targetId, snapshot): List<RenderCommand>`, `clearTargets(snapshot): List<RenderCommand>`.
- `ShipPicker.pick(snapshot, camera, windowX, windowY, width, height, target, radiusPx = 22f): String?`.
- `OrbitCamera.worldToScreen(...): Vector2f?` в тех же window coordinates, что picking.
- `CombatPresentation`: HP fraction 0..1, effective target `weaponTargets[slot] ?: sharedTargetId`, `distance <= range`, slot/target presentation model без GL.
- `VolleyTimeline.offer(snapshot, nowNanos)` / `sample(nowNanos): List<ActiveVolleyShot>`; `ActiveVolleyShot` содержит `shot` и дробный `ageTicks`.

- [ ] **Step 1: Write failing pure-JVM tests**

Input: sparse slots, multi-select, A, X, Esc, один START_COMBAT, отдельные SET с fresh IDs, armed click в пустоту не является waypoint. Picking: 22 px, nearest overlap, skip player/dead, yaw/zoom/resize/behind-camera. Presentation: HP clamp, no-combat, shared fallback, inclusive range. Timeline: due delay, repeated snapshot не перезапускает, новый turn, late snapshot с elapsedTicks, system switch.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :render-lwjgl:test --tests 'org.oncraft.render.lwjgl.*Combat*' --tests 'org.oncraft.render.lwjgl.ShipPickerTest' --tests 'org.oncraft.render.lwjgl.VolleyTimelineTest'`
Expected: FAIL — классы отсутствуют.

- [ ] **Step 3: Implement pure logic only**

Никаких GLFW/OpenGL вызовов в новых классах, кроме JOML math и render-api. Timeline использует `tickNanos = 33_333_333L`, authoritative elapsedTicks из snapshot и дробь только между снапшотами. SnapshotInterpolator продолжает отдавать боевые метаданные нового snapshot без интерполяции.

- [ ] **Step 4: Run all client tests and coverage**

Run: `./gradlew :render-lwjgl:test :render-lwjgl:jacocoTestCoverageVerification`
Expected: PASS, gates сохранены.

- [ ] **Step 5: Commit**

```bash
git add render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/CombatInputController.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/ShipPicker.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/CombatPresentation.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/VolleyTimeline.kt render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/OrbitCamera.kt render-lwjgl/src/test
git commit -m "feat: add testable external combat controls"
```

### Task 5: Геометрический боевой HUD и залпы

**Files:**
- Create: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/CombatGlOverlay.kt`
- Create: `render-lwjgl/src/main/resources/render/overlay.vert`
- Create: `render-lwjgl/src/main/resources/render/overlay.frag`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/GlRenderer.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt`
- Modify: `render-lwjgl/build.gradle.kts`
- Test: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/CombatPresentationTest.kt`

**Interfaces:**
- Consumes: чистые классы Tasks 1–4 и текущий interpolated snapshot + один camera target.
- Produces: `GlRenderer.draw(snapshot, camera, combatModel)`; `CombatGlOverlay` — единственный владелец overlay GL-ресурсов.

- [ ] **Step 1: Add failing presentation model cases for the final UX**

Закрепить selected/armed/in-range/out-of-range цвета, slot-pips по порядку оружия, target digits для sparse slots, range-ring только выбранных оружий и активные beams из `VolleyTimeline`. Проверить, что модель не содержит legacy shield-HP meter.

- [ ] **Step 2: Run presentation tests to verify they fail**

Run: `./gradlew :render-lwjgl:test --tests org.oncraft.render.lwjgl.CombatPresentationTest`
Expected: FAIL на новых элементах модели.

- [ ] **Step 3: Implement model and thin GL overlay**

Модель строится до GL. Overlay использует unlit RGBA quads/rings/beams, blending и seven-segment digits; новых зависимостей нет. `CombatGlOverlay` добавить в явный `glOnlyClasses`. Мир рисуется до overlay, swap остаётся последним. Все ресурсы создаются/закрываются render-потоком.

- [ ] **Step 4: Wire GLFW input and window-title feedback**

`1…9`, `A`, `X`, `Esc`, Space только в PLANNING, существующие ПКМ-drag/zoom. ЛКМ с armed вызывает picker и отправляет команды; без armed сохраняет SET_AUTOPILOT. Все команды отправляются без ожидания ACK; ACK/protocol errors отражаются в `glfwSetWindowTitle`.

- [ ] **Step 5: Run client checks**

Run: `./gradlew :render-lwjgl:test :render-lwjgl:check`
Expected: PASS, ни один автоматический тест не открывает окно.

- [ ] **Step 6: Commit**

```bash
git add render-lwjgl
git commit -m "feat: render SR2 weapon combat in LWJGL"
```

### Task 6: Сквозная приёмка и полный quality gate

**Files:**
- Modify только по результатам failing-first исправлений; новых независимых подсистем нет.

**Interfaces:**
- Consumes: Tasks 1–5.
- Produces: проверенный внешний боевой срез без Critical/Important findings.

- [ ] **Step 1: Run complete forced verification**

Run: `./gradlew test :render-api:check :render-bridge:check :render-lwjgl:check --rerun-tasks --console=plain`
Expected: BUILD SUCCESSFUL, 0 failures, coverage gates PASS.

- [ ] **Step 2: Run real combat E2E**

На реальном доменном состоянии, не `BenchmarkScene`, назначить два оружия разным целям, проверить markers до Space, порядок лучей, HP, out-of-range, очистку, picking после camera/zoom и duplicate commandId. Зафиксировать фактические сценарии и результат; автоматический TCP E2E обязателен, визуальная GL-приёмка выполняется отдельно.

- [ ] **Step 3: Repeat ordinary render smoke and cleanup**

Запустить bridge + LWJGL benchmark 30 ships/11 bodies, дождаться завершения, остановить bridge по конкретному `BridgeMainKt` PID при необходимости и проверить закрытие порта. Удалить только временные логи этой серии.

- [ ] **Step 4: Fresh review and one fix pass if needed**

Проверить Spec §§4–8 и все новые diff. Critical/Important исправить через RED→GREEN и повторить Step 1. Minor не смешивать с исправлениями.

- [ ] **Step 5: Final consistency checks**

Run: `git diff --check`, поиск domain imports в `render-api`/`render-lwjgl`, `git status --short`.
Expected: чистый diff, нет запрещённых зависимостей, чужие docs-правки не staged, все исходники этой серии закоммичены.
