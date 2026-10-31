# Module Destruction Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Реализовать боевую прочность и детерминированное разрушение модулей игрока с событиями и корректным replay.

**Architecture:** Один `Inventory` хранит груз и установленные предметы с reservation set; `ShipLoadoutService` сохраняет identity и прочность. `CombatEngine` публикует `ModulesWorn` для детерминированно выбранного слота, `ModuleWearApplier` меняет `ItemInstance.durability` и создаёт событие/marker. Replay пересчитывает разрушение естественно, marker не применяет его повторно.

**Tech Stack:** Kotlin 2.1.20, JDK 17, Gradle 8.13, Jackson 2.18.2, JUnit 5.

**Spec:** `docs/superpowers/specs/2026-10-31-module-destruction-design.md`

## Global Constraints

- durability существует только в `ItemInstance`; никакого второго источника в `Slot` или `ShipInstance`.
- `find()` разрешает installed items; cargo/market/storage видят только available items.
- Все новые JSON-поля имеют defaults; старые сейвы читаются без новой миграции формата.
- NPC durability и пересчёт не-weapon stats при нуле не входят в срез.
- Бой остаётся seeded и resolve-then-render; уже построенный залп не перестраивается.
- `MODULE_DESTROYED` — marker ожидаемого факта, executor не меняет состояние и не публикует дубль.
- TDD: сначала наблюдаемый правильный RED, затем минимальная реализация и GREEN.
- JDK: `export JAVA_HOME="/c/Users/User/.jdks/ms-17.0.20.1"; export PATH="$JAVA_HOME/bin:$PATH"`.
- Чужие незакоммиченные docs-правки не staging; перед каждым `git add` проверять `git status --short`.

## Review Focus

- Установленный предмет не должен продаваться/передаваться или сливаться в стак — Tasks 1–2.
- Legacy save и starter должны получить рабочую прочность без дубля предмета — Task 2 normalization tests.
- Auto-retarget и несколько выстрелов в одном тике должны выбирать слот фактической цели стабильно — Task 3.
- Повторный wear по нулю и failed restore не создают событие — Task 4.
- Marker перед естественным тиком не обнуляет durability раньше времени и не дублирует debris — Task 5.

---

### Task 1: Reservation в `Inventory`

**Files:**
- Modify: `inventory-model/src/main/kotlin/org/oncraft/inventory/model/Inventory.kt`
- Modify: `inventory-model/src/test/kotlin/org/oncraft/inventory/model/InventoryTest.kt`
- Modify: `inventory-model/src/test/kotlin/org/oncraft/inventory/model/InventorySerializationTest.kt`
- Modify: `inventory-model/src/test/kotlin/org/oncraft/inventory/model/InventoryWearTest.kt`

**Interfaces:**
- `installedInstanceIds: Set<String> = emptySet()`, `isInstalled`, `available`, `detachOne(instanceId,newInstanceId): Pair<Inventory,ItemInstance>?`, `release`, `initializeDurability`, `putInstalled`.
- `find()` видит все; `all()/findByTemplate()/totalCount()` — только available.

- [ ] **Step 1: Write failing reservation tests**

Проверить reserve count1 и split stack, release, доступные counts, запрет remove/reduce installed, no stacking into installed, wear installed, initialize только null, putInstalled без merge и round-trip installed IDs.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :inventory-model:test`
Expected: FAIL — API/поле отсутствуют.

- [ ] **Step 3: Implement reservation invariants**

Сохранить immutable copy-семантику и существующие defaults. `add()` выбирает compatible только среди available. `release()` не создаёт предмет. `putInstalled()` заменяет exact ID и добавляет reservation.

- [ ] **Step 4: Run inventory tests**

Run: `./gradlew :inventory-model:test`
Expected: PASS, прежние available-семантика и wear сохранены.

- [ ] **Step 5: Commit**

```bash
git add inventory-model
git commit -m "feat: reserve installed items in inventory"
```

### Task 2: Рабочий instance-linked лоадаут и нормализация

**Files:**
- Modify: `entity-model/src/main/kotlin/org/oncraft/entity/model/Slot.kt`
- Create: `slices-session/src/main/kotlin/org/oncraft/app/ship/PlayerModuleNormalizer.kt`
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/ship/ShipLoadoutService.kt`
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/ship/ShipStatsRecomputer.kt`
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/ship/LoadoutRules.kt`
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/slices/session/SessionSlices.kt`
- Modify: `market-engine/src/main/kotlin/org/oncraft/market/engine/MarketEngine.kt`
- Modify: `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/loadout/ShipLoadoutHandlers.kt`
- Tests: соответствующие loadout/normalizer/market/storage/save tests.

**Interfaces:**
- `Slot.withModuleInstance(instanceId, templateId = null)` сохраняет instance + cache.
- `normalizePlayerModules(player, modules): PlayerState.Active`.
- `ShipLoadoutService.install(..., nowMs: Long = 0)`; structured overflow `(templateId, instanceId)`.

- [ ] **Step 1: Write failing migration and loadout tests**

Проверить legacy ship + starter normalization с deterministic IDs и maxDurability; install/stack split; swap/uninstall/move сохраняют identity/прочность; hull overflow не дублирует; продажа и storage installed отклоняются; old save round-trip не создаёт второй предмет.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :slices-session:test --tests '*PlayerModule*' --tests '*ShipLoadoutServiceTest' :market-engine:test`
Expected: FAIL — нормализация/linked operations отсутствуют.

- [ ] **Step 3: Implement normalization and linked operations**

Нормализатор вызывается для initial player до PlayerEngine и для нового starter перед restore. Legacy ID = `<shipId>:module:<slotIndex>`. Install использует `initializeDurability` + `detachOne`; swap/release не создают дубли; move переносит обе ссылки; overflow сохраняет instance reference. `MarketEngine.sell` и transfer guards не принимают installed. UI install передаёт `System.currentTimeMillis()`.

- [ ] **Step 4: Run all affected tests**

Run: `./gradlew :entity-model:test :slices-session:test :market-engine:test :ui-desktop:test`
Expected: PASS, прежние loadout/market/storage сценарии сохранены.

- [ ] **Step 5: Commit**

```bash
git add entity-model slices-session market-engine ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/loadout/ShipLoadoutHandlers.kt ui-desktop/src/test
git commit -m "feat: link ship modules to durable item instances"
```

### Task 3: Маршрутизация `ModulesWorn` и боевой выбор модуля

**Files:**
- Modify: `event-engine/src/main/kotlin/org/oncraft/event/engine/InMemoryEventBus.kt`
- Modify: `event-model/src/main/kotlin/org/oncraft/event/model/GameEvent.kt`
- Modify: `event-model/src/main/kotlin/org/oncraft/event/model/ModulesWorn.kt`
- Modify: `combat-engine/src/main/kotlin/org/oncraft/combat/engine/CombatEngine.kt`
- Create: `combat-engine/src/main/kotlin/org/oncraft/combat/engine/ModuleTargetSelector.kt`
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/system/SystemSession.kt`
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/slices/session/SessionSlices.kt`
- Tests: event engine/model + `CombatEngineResolveFireTest`/новый selector test.

**Interfaces:**
- `CombatEngine.resolveFire(..., moduleDurability: (String) -> Int? = { null })`.
- `SystemSession(moduleDurability: (String) -> Int? = { null })` передаёт resolver в resolveFire.

- [ ] **Step 1: Write failing event-routing and combat tests**

Typed subscriber получает ModulesWorn; polymorphic round-trip работает. Попадание выбирает один durable slot с `hullDamage`, другой слот/корпус не меняется сверх правил; auto-retarget использует actual target; miss/zero/no candidate no-op; повторяемость и volleyIndex проверены.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :event-engine:test :event-model:test :combat-engine:test --tests '*Module*' --tests '*ResolveFire*'`
Expected: FAIL — route/selector/resolver отсутствуют.

- [ ] **Step 3: Implement routing and deterministic damage**

Добавить `"modules.worn"` в bus/Jackson. Selector использует sorted slot.index и ручной стабильный hash `(tick,shooterId,weaponSlot,actualTargetId,volleyIndex)`. Публиковать ModulesWorn только при положительном pipeline.hullDamage через существующий EventBus/EventFactory. `SystemSession` и `SessionSlices` передают существующий instanceDurability.

- [ ] **Step 4: Run affected tests**

Run: `./gradlew :event-engine:test :event-model:test :combat-engine:test :slices-session:test`
Expected: PASS, прежние combat/weapon/event тесты зелёные.

- [ ] **Step 5: Commit**

```bash
git add event-engine event-model combat-engine slices-session
git commit -m "feat: damage durable modules during combat"
```

### Task 4: Единый `ModuleWearApplier` и destruction marker

**Files:**
- Create: `slices-session/src/main/kotlin/org/oncraft/app/slices/session/ModuleWearApplier.kt`
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/slices/session/SessionSlices.kt`
- Modify: `replay-model/src/main/kotlin/org/oncraft/replay/model/LoggedCommand.kt`
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/system/SessionCommandExecutor.kt`
- Create: `slices-session/src/test/kotlin/org/oncraft/app/slices/session/ModuleWearApplierTest.kt`
- Modify: `slices-session/src/test/kotlin/org/oncraft/app/system/SessionCommandExecutorTest.kt`
- Modify: `event-model/src/test/kotlin/org/oncraft/event/model/EventSerializationTest.kt`

**Interfaces:**
- `ModuleWearApplier(playerEngine,eventBus,commandLog).apply(event: ModulesWorn)` suspend.
- `CommandKind.MODULE_DESTROYED` с payload `ModuleDestroyedEvent`; executor валидирует и возвращает true без мутации.

- [ ] **Step 1: Write failing transition and marker tests**

Бой и форсаж `1 → 0`, overkill, два слота по порядку, повторный zero, null/missing/чужой ship/cargo no-op, failed restore без события. Каждое разрушение создаёт одно событие и один marker с одинаковыми полями; executor не вызывает wear/publish.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :slices-session:test --tests '*ModuleWearApplierTest' --tests '*SessionCommandExecutorTest' :event-model:test`
Expected: FAIL — applier/marker отсутствуют.

- [ ] **Step 3: Implement the shared applier**

Применить весь wear в slotIndex order, один restore, затем события и markers только для `before>0 && after==0`. Подписчик SessionSlices делегирует applier. Не добавлять второй путь публикации.

- [ ] **Step 4: Run affected tests**

Run: `./gradlew :slices-session:test :replay-model:test :event-model:test`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add slices-session replay-model event-model
git commit -m "feat: publish module destruction once per transition"
```

### Task 5: Сквозной replay с инвентарём и событием

**Files:**
- Create: `slices-session/src/test/kotlin/org/oncraft/app/system/ModuleDestructionReplayTest.kt`
- Production changes только по failing-first результатам Task 4.

**Interfaces:**
- Consumes: Tasks 1–4.
- Produces: live/replay parity `SystemState`, inventory, destruction event и command log.

- [ ] **Step 1: Build a real live-vs-replay regression**

Игрок имеет один instance-backed модуль durability 1; NPC с реальным laser атакует игрока. Два независимых PlayerEngine/event bus/applier имеют одинаковое начальное состояние. После startCombat/startTurn/tick сравнить итоговые SystemState, inventory durability 0, ровно одно одинаковое событие и marker. Повторные тики не добавляют событие. Повторный replay не мутирует исходный log и даёт тот же результат.

- [ ] **Step 2: Run replay integration**

Run: `./gradlew :slices-session:test --tests org.oncraft.app.system.ModuleDestructionReplayTest --rerun-tasks`
Expected: PASS на текущей реализации; любое расхождение исправляется отдельным RED→GREEN в owning task, а не ослаблением assert.

- [ ] **Step 3: Commit the regression**

```bash
git add slices-session/src/test/kotlin/org/oncraft/app/system/ModuleDestructionReplayTest.kt
git commit -m "test: verify module destruction replay parity"
```

### Task 6: Полная проверка и финальное ревью

**Files:**
- Только исправления по результатам ревью.

- [ ] **Step 1: Run complete forced verification**

Run: `./gradlew test --rerun-tasks --console=plain`
Expected: BUILD SUCCESSFUL, 0 failures.

- [ ] **Step 2: Run focused acceptance repeatedly**

Run: `./gradlew :inventory-model:test :slices-session:test :combat-engine:test :replay-model:test --rerun-tasks`
Expected: PASS, включая live/replay parity.

- [ ] **Step 3: Fresh whole-slice review and one fix wave**

Проверить Spec §§2–8, reservation/duplicate sale, legacy normalization, actual target, zero-transition и marker timing. Critical/Important исправить через RED→GREEN; Minor зафиксировать отдельно.

- [ ] **Step 4: Final consistency checks**

Run: `git diff --check`, `git status --short`, проверить commit list и отсутствие фоновых процессов.
Expected: исходники серии закоммичены, чужие docs-правки не затронуты.
