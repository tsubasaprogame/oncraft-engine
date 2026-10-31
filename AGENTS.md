# OnCraft — Agent Guide

## Architecture

### Slices (TD-6c ✅, v8.0+)

Проект использует **slices-архитектуру** — модульный bootstrap, заменяющий монолитный `:app`.

**Bootstrap entry point:** `RootSlices.bootstrap(args: Array<String>)` — вызывается один раз в `Main.kt`, возвращает `RootSlices` data class.

**Цепочка загрузки (последовательная):**
```
AppConfig.fromArgs → CoreSlices.load → ContentSlices.load →
RegistrySlices.load → DomainSlices.load → PlayerSlices.load →
SessionSlices.load → RootSlices
```

### 8 Slice-модулей

| Модуль | Назначение | Ключевые классы |
|---|---|---|
| **:slices-core** | EventBus, WorldClock, RNG, TickConfig | `CoreSlices`, `AppConfig`, `WorldClock` |
| **:slices-content** | 14 FileXxxSource (JSON loading) | `ContentSlices`, `QuestActions` |
| **:slices-registry** | Index/registry layer, content validation | `RegistrySlices`, `buildContentSnapshot`, `runValidators` |
| **:slices-domain** | Game engines (mission, dialogue, galaxy, etc.) | `DomainSlices`, `MultiplayerEngine` |
| **:slices-player** | Player factories, settings | `PlayerSlices`, `SettingsStore`, `PlayerDialogueActionApplier` |
| **:slices-session** | Runtime session, flight, combat, activities | `SessionSlices`, `SystemSession`, `ActivitySlices`, `ShipFactory`, `GameLoop` |
| **:slices-root** | Root facade | `RootSlices.bootstrap()` |
| **:session-api** | Interface for UI (FlightSession) | `FlightSession`, `SessionConstants` |
| **:render-api** | Версионированные DTO внешнего рендера | `RenderSnapshot`, `RenderCommand`, `RenderJson` |
| **:render-bridge** | Headless-ядро + TCP-мост | `BridgeMain`, `BridgeRuntime`, `RenderTcpServer`, `CommandGate`, `SnapshotMapper` |
| **:render-lwjgl** | Внешний GL-клиент (отдельный процесс) | `LwjglMain`, `GlRenderer`, `RenderClient`, `SnapshotInterpolator`, `OrbitCamera`, `Mesh` |
| **:audio-engine** | Публичный аудио-контракт без нативных зависимостей | `AudioEngine`, `AudioBackend`, `AudioStreamHandle`, `PlaylistMode`, `NoopAudioBackend` |
| **:audio-openal** | Подключаемый OpenAL backend для Compose и LWJGL | `OpenAlBootstrap`, `OpenAlBackend`, `SourcePool`, `PlaylistController`, PCM-декодеры |

### :slices-core

**CoreSlices** — event bus, event store, world clock, RNG, tick config.
- `InMemoryEventBus` + `InMemoryEventStore` (ring buffer, max 1000)
- `DefaultWorldClock` — monotonic tick counter с pause/resume
- `AppConfig` — baseDir, saveDir, gameSeed, systemsDir (из System.getProperty)

### :slices-content

14 FileXxxSource implementations:
- `FileTemplateSource`, `FileFactionSource`, `FileBlueprintSource`, `FileModuleSource`
- `FileAiProfileSource`, `FileAssetDefaultsSource`, `FileMissionSource`
- `FileDialogueSource`, `FilePlayerSource`, `FileQuestSource`, `FileQuestIndexSource`
- `FileGalaxySource` (eager load StarSystem from systemsDir)
- `FileSystemMapSource` (lazy StarSystem by systemId)
- `FileActivitySource` (robust: broken JSON skipped)

`QuestActions` — formula facade + QuestActionRegistry (13 SetParameterAction).

### :slices-registry

8 registries: `template`, `faction`, `blueprint`, `mission`, `dialogue`, `module`, `aiProfile`, `asset`, `activity`.
- `buildContentSnapshot()` — extract system/planet/facility IDs from galaxy
- `runValidators()` — BlueprintValidator, MissionValidator (fail-safe, ERROR-only + top-20 warnings to stderr)
- ContentDeduplication — filterDuplicates

### :slices-domain

7 engines: `missionEngine`, `dialogueEngine`, `galaxyEngine`, `reputationEngine`, `itemResolver`, `blueprintSpawner`, `multiplayerEngine`.
- `QuestEngine` **удалён** (TD-110), `QuestLoader` не существует — не искать.
- `MultiplayerEngine` initialized with `localPlayerId = "local_player"`

### :slices-player

`PlayerSlices` — factories only, no state:
- `settingsStore: SettingsStore` — loads/saves settings.json
- `playerFactory: (playerId, initial) -> PlayerEngine`
- `dialogueActionApplierFactory: (PlayerEngine, MissionEngine) -> PlayerDialogueActionApplier`

`PlayerDialogueActionApplier` — 13 dialogue action types (GiveCredits, TakeCredits, GiveItem, TakeItem, AddReputation, StartMission, CompleteMission, SetFlag, FailMission, TriggerEvent, ModifyShipStat, AddSkill, UnlockSystem).

### :slices-session (самый сложный)

**SessionSlices** — 12 полей:
- `instanceRegistry` — persistent NPC instances
- `systemSpawner` — spawns NPC ships (populate, InTransit restore)
- `moduleWeaponResolver` — weapons from ship slots via ModuleRegistry
- `playerEngine` — per-player state (credits, inventory, reputation)
- `playerShipRef` — ShipInSpace for player
- `playerShipId: String`
- `dialogueActionApplier` — applies dialogue actions to player
- `sessionCache: SessionCacheStore` — Map<String, SystemSession> (mutable edge — TD-6c)
- `sessionLoader: Lazy<FileSystemMapSource>` — lazy system map loading
- `aggregateTicker` — MVP stub (NOOP)
- `runtimeFactory` — SystemRuntime expand/compress (ROUND_TRIP_NOOP)
- `activitySlices: ActivitySlices` — actor-based activity event processor

**ActivitySlices** — Channel + Mutex for serialization:
- `enqueue(event)` — non-blocking
- `accept(activityId)`, `abandon(activityId)`, `toggleTracked(activityId)`, `completeTurnIn(activityId)`
- Private: `processEvent()`, `applyRewards()`, `applyActions()`

**SystemSession** — core flight session (507 lines):
- `applyCommand()`, `tick()`, `setAutopilotTarget()`, `setAutopilotTargetById()`
- `canLand()`, `startCombat()`, `endCombat()`, `replaceState()`, `clearAutopilot()`
- NPC transit via jump points, lead pursuit targeting, combat mode tick routing

**ShipFactory** — `createStarterShip(templateRegistry)` — "Scout Mk I" + laser_mk1.

### :slices-root

**RootSlices** — single data class containing all 6 child slices:
```kotlin
data class RootSlices(
    val config: AppConfig,
    val core: CoreSlices,
    val content: ContentSlices,
    val registry: RegistrySlices,
    val domain: DomainSlices,
    val player: PlayerSlices,
    val session: SessionSlices
)
```

**RootSlicesFacade** — УДАЛЁН (удалён при TD-110 cleanup). API через `RootSlices` напрямую.

### :session-api

**FlightSession** interface — contracts for UI:
- `map: StarSystem`, `state: SystemState`, `gameTime: GameTime`
- `playerShip(): ShipInSpace?`
- `applyCommand(ShipCommand)`, `setAutopilotTarget(Coordinates)`
- `setAutopilotTargetById(String)`, `canLand(String)`, `tick(Int)`
- `setTimeScale(TimeScale)`, `replaceState(SystemState)`

### :audio-engine + :audio-openal (2026-10-31)

- `AudioEngine` — единственный публичный фасад; домен не импортирует OpenAL. `NoopAudioBackend` безопасно принимает вызовы до инициализации или при недоступном устройстве.
- `OpenAlBootstrap.install()` вызывается только в точках входа `:ui-desktop` и `:render-lwjgl`. Повторная установка backend закрывает прежний; `AudioEngine.close()` освобождает ресурсы.
- Один daemon-поток `oncraft-openal` владеет device/context и выполняет все AL-вызовы. UI/render thread отправляют команды в очередь и не трогают OpenAL напрямую.
- Общий пул — 32 source. Музыка, циклы и независимые потоки не вытесняются короткими эффектами.
- `AudioStreamHandle` управляет отдельным потоком: pause/resume/stop/volume. Основной музыкальный канал поддерживает плейлисты `SEQUENTIAL`/seeded `SHUFFLE`, repeat, next/previous.
- WAV, MP3, OGG и FLAC декодируются в PCM во время воспроизведения. JavaSound и `mp3spi` не использовать; исходные аудиофайлы не перекодировать.
- Проверка: `:audio-engine:test` (3), `:audio-openal:test` (30), компиляция `:ui-desktop` и `:render-lwjgl`; нативная opt-in проверка — `:audio-openal:openAlSmoke` (`OPENAL_SMOKE_OK`). Полный parallel build для аудио не запускать.

---

## Key APIs (do NOT guess)

### Slices access
- `RootSlices.bootstrap(args)` — single entry point
- `root.core.eventBus` — publish/subscribe events
- `root.session.playerEngine` — player state (credits, inventory, reputation)
- `root.session.playerShipRef` — ShipInSpace?
- `root.session.activitySlices` — ActivitySlices actor
- `root.registry.activity` — ActivityRegistry

### Ship (from :system-state)
- `SystemState.findShip(id): ShipInSpace?`
- `ShipInSpace.shipId: String` (NOT `id`)
- `ShipInSpace.ship: ShipInstance`
- `ShipInSpace.positionFloat: Pair<Float, Float>`
- `ShipInSpace.isAlive: Boolean`

### ShipInstance (from :ship-model)
- `ShipInstance.hullHp: Int`, `maxHullHp: Int`
- `ShipInstance.shieldHp: Int`, `maxShieldHp: Int`
- `ShipInstance.fuel: Int`, `maxFuel: Int`
- `ShipInstance.cargoCapacity: Int`
- `ShipInstance.speed: Int`
- `ShipInstance.slots: List<Slot>`
- `ShipInstance.name: String`, `templateId: String`

### Slot (from :entity-model)
- `Slot.type: SlotType`
- `Slot.moduleId: String?`
- `Slot.locked: Boolean`
- `Slot.isEmpty: Boolean`

### Бой: SR2-модель наведения (2026-10-21)

Управление оружием как в Space Rangers: **нет кнопки «вступить в бой»**.

**Режимы мыши (`MapTool`)** — решает конфликт ЛКМ: активный инструмент
ровно один, и он перехватывает клик целиком, waypoint не ставится.

| Режим | ЛКМ по кораблю | ЛКМ по пустоте |
|---|---|---|
| `NONE` | обычный клик | waypoint |
| `WEAPON` | цель оружию | ничего |
| `SCAN` | сканирует корабль | сброс режима |

Когда скан невозможен — красная **мигающая надпись сверху по центру**
(`ActionBlockBanner`, `SystemViewState.showActionBlock`), гаснет сама через 2.5 с.
Причина берётся из домена: `SystemSession.scanBlockReason`
(дальность / мощность сканера), чтобы ПКМ-меню и режим сканера
не расходились в формулировках. Закреплено `ScanBlockReasonTest`.

Кнопки снизу по центру: **Сканер** и **Показать оружие** — взаимоисключающие.
Включение одной выключает другую (`activeTool`, `SystemViewState`).

1. Кнопка «Показать оружие» → режим `WEAPON`, полоса гексов
   (`WeaponBar` в `combat/WeaponPanel.kt`). Гексы строятся из
   `ModuleWeaponResolver.weaponsFor(ship)` — **любое число оружий**.
2. Клик по гексу → поднят и зелёный (взведён). Повторный клик — снят.
   Можно взвести **сразу несколько** — `SystemViewState.selectedWeaponSlots: Set<Int>`.
3. Клик по врагу → **всем выбранным** назначена цель, у врага бейджи
   оружия (`LAS1`, `MSL2`) с учётом дальности: в зоне — голубой,
   вне зоны — серый. Красные гексы (выключен/нет энергии/сломан) не выбираются.
   Клик по врагу **поглощается** наведением — waypoint не ставится.

**Домен:** `CombatPlan.weaponTargets[slotIndex] = shipId`. `resolveFire`
берёт цель **на каждое оружие**, откат — на общий `plan.target`
(старое поведение AI не ломается). Закреплено `WeaponTargetsTest` (9 тестов).

**Вход в бой без кнопки:** первый выстрел начинает бой
(`CombatHandlers.assignWeaponTarget` → `startCombat`).

### Hull & Reactor (решение 2026-10-21)
- Корпус — **единственный** источник HP: `HullBlueprint.baseHullHp`.
  HULL-слот содержит сам корпус (`moduleId = hull.id`).
  **Легаси удалено 2026-10-21:** `content/modules/hull_mk*.json` («Hull Plating»)
  давали `stats.maxHullHp` (+50/+100/+180) и складывались с корпусом —
  200 + 50 = 250 HP. Файлы удалены, ссылки с рынка убраны
  (`HullHpSingleSourceTest`).
- Щит — **сумма**: `baseShieldHp` корпуса + `maxShieldHp` модуля `shield_mk*`.
  Это осознанное разделение: корпус даёт базу, модуль усиливает.
  `HullBlueprint.baseHullHp/baseShieldHp/baseMass/maxMass/providesSlots`.
- `ShipInstance.hullId: String?` — `null` = маяк без корпуса: все статы 0, летать нельзя.
- Корпус — **слот в центре** (`SlotType.HULL`) у **всех пяти** корпусов,
  всегда занят самим корпусом. Снять можно только на станции/планете/луне
  (`LoadoutRules.canChangeHull`); реактор в центре не стоит — он рядом.
  Закреплено тестом `HullCentreSlotTest` (читает `content/hulls/`).
- **Реактор** — обычный модуль (`reactor_mk1..3`, `SlotType.REACTOR`):
  `stats["energyCapacity"]` даёт энергию, `energyCost` модулей тратит её за такт.
  Без реактора энергия 0 — `LoadoutRules.energyBlockReason`.
  **Баланс (упрощённый, 2026-10-21):** любой модуль мк1 = 1 энергии,
  мк2 = 2, мк3 = 3. Реактор: mk1 — 15, mk2 — 25, mk3 — 40.
  `hull` и `fuel_tank` энергию не тратят (cost 0).
- **Управление энергией модуля** (`Slot.enabled`, `Slot.energyAllocation` 0..200%):
  - `0%` или выключен — модуль не работает и не тратит энергию;
  - `< 100%` — недокорм: статы падают пропорционально, износа нет;
  - `100%` — норма;
  - `> 100%` — форсаж: мощнее, но изнашивается быстрее.
- **UI энергии** (`ModuleEnergyPanel.kt`, `ModuleEnergyPanelBody.kt`, `ModuleEnergyParts.kt`):
  - **одиночный клик** по гексу — панель энергии (не снимает модуль!);
  - **двойной клик** — снять модуль (единственный путь к снятию);
  - в гексе показывается значение энергии: `100` — норма (не рисуется),
    `50` — недокорм, `200` — форсаж, `--` — выключен, `X` — сломан;
  - вверху правой колонки — `Энергия: потребление / ёмкость`, красное при перегрузе;
  - цвет обводки гекса = состояние (`slotAccent`): серый норма, синий недокорм,
    оранжевый форсаж, тёмный выключен, красный сломан;
  - кнопки `+/−` шагают по `Slot.ALLOCATION_STEP` (10%), `+` блокируется,
    когда бюджет реактора исчерпан.
  - **энергия дробная:** модуль cost 1 при 90% берёт 0.9, а не 1.
    Спрос считается в десятых долях (`LoadoutRules.demandOfTenths`,
    масштаб `Slot.ENERGY_SCALE`), в UI — `formatEnergy` (`8.9 / 15`).
    Раньше целочисленное деление теряло дробь и шаг 10% ничего не менял.
  - **настройки энергии переживают пересборку сетки:** `generateSlotsFromHull`
    переносит `enabled` и `energyAllocation` со старого слота. Без этого любая
    правка лоадаута сбрасывала их в дефолт и кнопки казались нерабочими
    (закреплено `EnergySurvivesRecomputeTest`).
  - **мерцание:** `hexRadiusDp` квантуется по 4dp, иначе `widthDp/heightDp`
    меняются на доли пикселя между кадрами и `textMeasurer` пересобирает layout.
  - **настройки энергии переживают пересборку сетки:** `generateSlotsFromHull`
    переносит `enabled` и `energyAllocation` со старого слота. Без этого любая
    правка лоадаута сбрасывала их в дефолт и кнопки казались нерабочими
    (закреплено `EnergySurvivesRecomputeTest`).
  Сумма запросов не может превысить `energyCapacity` — `LoadoutRules.canRaiseAllocation`.
  Реактор всегда работает независимо от своего allocation (источник, не потребитель).
- **Износ** — `ModuleBlueprint.wearRate`, только при `allocation > 100`
  (`LoadoutRules.wearPerTick`: 150% — половина, 200% — полный).
  Прочность живёт в `ItemInstance.durability` и переезжает с модулем;
  `0` — модуль сломан (`LoadoutRules.isBroken`), не стреляет, гекс красный.
  **Начисление:** `SystemSession.applyModuleWear()` раз за боевой ход
  (как регенерация, TD-161) публикует `GameEvent.ModulesWorn` — сессия знает
  слот, но не инстанс в инвентаре, поэтому износ применяет слой игрока.
  **Применение:** `SessionSlices` слушает `modules.worn` и уменьшает
  `ItemInstance.durability` через `Inventory.wear`. Изнашивается **только модуль,
  стоящий в слоте** — в трюме или на складе локации он не под напряжением.
  **UI:** `LoadoutRules.isSlotBroken(slot, instanceDurability)` — резолвер
  `instanceId -> durability`; без резолвера слот считается целым.
- **Бой учитывает энергию:** `ModuleWeaponResolver` пропускает выключенные,
  обесточенные и сломанные оружия, а урон масштабирует по `efficiency`.
- Модули меняются где угодно (включая космос); лоадаут-операции — `ShipLoadoutService`.
- **NPC-корабли** (`content/blueprints/*.json`) собираются по тому же образцу:
  модули подбираются **по типу слота** (`BlueprintSpawner`), реактор обязателен.
  Роли: пираты — aggressive (3–4 оружия), патруль — defensive (щиты + реактор mk3),
  традеры — trader (лёгкое вооружение). `NpcLoadoutBalanceTest` проверяет энергию и слоты.

### Coordinates & Grid
- `Coordinates(x: Int, y: Int)`
- `GalaxyCoordinates(x: Double, y: Double)`
- `GridNavigator` — in-system navigation

### Combat (from :combat-model)
- `CombatState` — sealed interface
- `CombatPhase` — IDLE / PLANNING / RESOLVING
- `CombatPlan(playerId, waypoints, ready, target, weaponTargets, waypointObjectId)`
- `AiProfile` — aggression, targetStrategy, lowHpBehavior, evasionWeight, etc.
- `AIPilot.fillPlan(combatState, ship)` — fills CombatPlan for NPC

### WeaponResolver
- `WeaponResolver.weaponsFor(ship: ShipInstance): List<ResolvedWeapon>`
- `ModuleWeaponResolver` — resolves from slot modules via ModuleRegistry

### Activities (from :activity-model)
- `Activity` — id, name, kind, source, steps, rewards, authorLines (Map<String,String>), giverFacilityId, giverNpcId, returnToGiver
- `Step` — condition, action, reward, choices, nextStepId, day (Int, for author-line), sceneText (String?, replaces describeCondition)
- `Condition` — type (TALK_TO, KILL, VISIT, WAIT, DELIVER, CHOICE)
- `Action` — type (GIVE_CREDITS, GIVE_ITEM, ADD_REPUTATION, UNLOCK_ACTIVITY, UNLOCK_FACILITY, SET_FLAG, PUBLISH_EVENT, ADD_QUEST_STAT, SET_QUEST_MODE)
- `ActivityState` — active (Map<activityId, ActiveActivity>), completed (Set<activityId>), version
- `ActiveActivity` — activityId, currentStepId, progress, startedAtTick, tracked, readyToTurnIn, questStats (Map<String,Int>), questMode (String?)
- `Choice` — id, text, nextStepId, onComplete (List<Action>)

### Quest-corelib (TD-22-quest-corelib ✅, v11.4)
- CHOICE в Activity + Choice.onComplete (SET_FLAG для author-line)
- Step.day + Step.sceneText + authorLines в Activity
- ActiveActivity.questMode + questStats (Map<String,Int>)
- PlayerState.flags + withFlag/withoutFlag/hasFlag
- AuthorLineResolver: fallback d.day.mode.flag → d.day.mode → d.day.flag → d.day.default → d.day
- extractFlag сканирует предыдущие дни (author комментирует прошлый выбор)
- corelib.json: 5-дневная narrative activity (12 steps, 3 endings, 20 authorLines keys)

### Dialogue (from :dialogue-model)
- `Dialogue` — id, npcId, hubDialogueId?, hubNpcId?, actions
- `DialogueAction` — StartActivity, CompleteActivity, GiveCredits, etc.
- `DialogueContext` — activeActivityIds, readyToTurnInActivityIds

### EventBus (from :event-model)
- `GameEvent` — sealed interface (~91 подтипов)
- `EventType` — enum: ACTIVITY, UI, MOVEMENT, COMBAT, MARKET, SHIP, INVENTORY, DIALOGUE, NPC, WORLD
- `InMemoryEventBus` — sync subscribers, auto-append to store

### World/Space
- `StarSystem` — id, name, planets, routes, coordinates
- `Planet` — id, name, type, radius, image (AssetRef?), positionAtFloat(tick)
- `Moon` — id, name, orbit, image, positionOfMoonFloat(tick)
- `Facility` — id, name, type, hubDialogueId?, hubNpcId?
- `ShipBlueprint` — maxSlots, slots, baseMass, holdCapacity, image
- `ModuleBlueprint` — id, name, type, tier, hp, energyCost, stats, image

---

## Rules

### Serialization
- Jackson: use `enum class`, NOT `sealed interface` for JSON fields.
- Every data class field: `@JsonProperty("...")` + default value.
- `FAIL_ON_UNKNOWN_PROPERTIES = false` in all ObjectMappers.
- `@get:JsonIgnore` on computed getters.
- **@JsonCreator + @JsonProperty — recommended.**
- `private constructor` — @JsonCreator mandatory.

### Architecture
- Float-path for interpolation (`positionFloat`, not `coordinates`).
- No hardcoded paths — read from `System.getProperty()`.
- Blueprint stateless. Save stateful.
- `AssetRef` lives in `:core` (`org.oncraft.core.asset.AssetRef`).
- **Slices are immutable data classes.** No mutable state in slices.
- `SessionCacheStore` is the ONLY mutable edge — mark as such.

### UI
- `SoundButton` instead of `Button` everywhere for clicks.
- `navigateTo(...)` instead of `screen = ...` — unified crossfade path.
- Screen types: `MainMenu`, `Galaxy`, `System`, `Planet`, `Facility`, `Dialogue`, `TasksList`, `ActivityDetail`, `Ship`, `Settings`.
- `Screen.Ship(returnTo = Galaxy)` — ship loadout screen (689 строк).

### Content
- **1 bug = 1 commit.**
- **Design note before complex TD.**
- **Recon before visual fix.**
- **GigaCode breaks `{}` on Write tool — use Edit for multi-file changes (для GigaCode; для Claude/GPT — не актуально).**
- **DO NOT use PowerShell for `.properties` / JSON / `.kt` / `.md`.**

### Build
- `gradlew :ui-desktop:run` — run from root.
- `gradlew :app:installDist` — build distribution.
- `gradlew :app:processResources :app:installDist` — after JSON changes.
- `clean` + `--rerun-tasks` — only after pull / build changes.
- `:app:run` does NOT work for CLI.

### UI handlers (2026-10-21)
- `ui-desktop/.../loadout/ShipLoadoutHandlers.kt` — все операции лоадаута:
  `install` / `uninstall` / `swap` / `moveModule` / `removeHull` / `unlockSlot`
  + `SyncSlotsOnEnter`. Общий каркас `applyLoadoutEdit`: прочитать state →
  сервис → пересчёт → `restore`. Новый обработчик пишется одной строкой.
- `ui-desktop/.../combat/CombatHandlers.kt` — боевые действия:
  `resolveSession`, `onTurnClick`, `findEnemy`, `autoContinueTurn`,
  `abortCombatIfRequested`. Резолв сессии системы — в одном месте.
- `ui-desktop/.../activity/ActivityDetailHost.kt` — экран активности:
  `QuestActivityScreen` (с финалом и социалкой) и `ActivityDetailScreen`.
- `ui-desktop/.../market/MarketHost.kt` — экран рынка (buy/sell по вкладкам).
- `ui-desktop/.../storage/StorageHost.kt` — склад локации (обмен с трюмом).
- `Main.kt` — 1624 строки, вынесены `loadout/`, `combat/`, `activity/`, `market/`, `storage/`.
  Остались навигация, HUD, `TasksList`, `System/Planet/Facility/Dialogue`.

### Layer Rules (LayerRulesTest)
- `:slices-domain/session/registry/content` do NOT import UI.
- `:combat-engine/model/flight-engine` do NOT use `Math.sin/cos/atan2`, `HashMap`, `System.nanoTime`, `parallelStream`.

### Внешний рендер (2026-10-31, ADR-002)

| Правило | Почему |
|---|---|
| `:render-lwjgl` **не** импортируется в `:ui-desktop` | Compose↔OpenGL interop запрещён |
| `:ui-desktop` не кастует сессию к `SystemSession` | Контракт — `:session-api`; проверка: `grep SystemSession` в `ui-desktop/src/main` даёт только комментарии |
| Тики идут из `GameLoop` (`:slices-session`), а не из `LaunchedEffect` | Без Compose мир должен запускаться (это делает `:render-bridge`) |
| Команды из сети применяются на границе тика через `CommandGate` | Повтор `commandId` не применяет команду дважды |
| GL-вызовы — только в потоке, владеющем контекстом | Сетевой reader проверяет и передаёт сообщения, но GL не трогает |
| `RenderSnapshot` живёт в `:render-api`, не в `:session-api` | Внешний клиент не получает доменных типов |

Покрытие `:render-api` / `:render-bridge` / `:render-lwjgl` — LINE ≥ 80 %, BRANCH ≥ 75 %
(`jacocoTestCoverageVerification` в каждом `build.gradle.kts`).

### Domain → UI reactivity (2026-10-23, after two identical bugs)

**Правило: любой `var` в домене, влияющий на UI, обязан публиковать `PlayerStateChangedEvent`.**

Compose видит только `mutableStateOf`. Обычный `@Volatile var` в доменном классе
(например `SocialSessionOrchestrator.pendingChat`) UI не обновляет:
`LaunchedEffect(x)` создаётся со стартовым значением и больше не перезапускается.

Два реальных случая за одну сессию:

| Дефект | Симптом |
|---|---|
| `systemId` брался только из `Screen.System` | Автосейв при посадке не срабатывал **никогда** (TD-230) |
| `pendingChat` менялся без события | Фолбэк чата был мёртв: пузырь не попадал в лог (TD-214) |

**Как применять:** новый `var` в `:slices-*`, который читает Compose — либо
`mutableStateOf` в UI-слое, либо `playerEngine.updateActive { it }` для публикации
события. Внутри лямбды `updateActive` этого делать нельзя — рекурсивный захват
того же mutex = дедлок.

**Лечение системно — TD-211 (UI-тесты) + StateFlow.** JVM-тесты этот класс
дефектов не ловят: они проверяют модель, а не связку слой → перерисовка.

### UI-тесты (TD-211) — сделаны 2026-10-23

Модуль `:ui-desktop` теперь имеет тестовый каталог и реальные UI-тесты:

| Файл | Что проверяет |
|---|---|
| `uitest/ComposeTestSupport.kt` | обёртка над `runSkikoComposeUiTest` + `clickAt`/`dragMouse` |
| `uitest/MarketScreenTestHost.kt` | сборка офферов рынка без `RootSlices` |
| `uitest/ShipScreenTestHost.kt` | сетка корабля по шаблону `hull_mk1` |
| `uitest/MarketScreenUiTest.kt` | HULL-офферы отрисованы и не теряются |
| `uitest/ShipScreenHullUiTest.kt` | клик по корпусу вызывает снятие; в космосе — нет |

**Что важно знать при писании новых UI-тестов:**

1. Гексы корабля рисуются в `Canvas` — для семантики они невидимы.
   На каждый гекс-`Box` повешена `contentDescription = "slot:<idx>:<moduleId>"`
   (и суффикс `:hull` для корпуса) — искать слот надо по ней.
2. `performClick()` на семантическом узле **не доходит** до `pointerInput`:
   жесты живут там, а не в `clickable`. Нужно брать `boundsInRoot` узла
   и кликать в центр через `clickAt`.
3. Без `waitForIdle()` после инъекции мыши жест не успевает обработаться
   и тест видит устаревшее состояние.
4. Тесты **headless**: окно не открывается, идут на CI.

---

### Голограммы модулей (3D wireframe, 2026-10-24)

Иконка модуля — не картинка, а **процедурный 3D-каркас**.
Модули лежат в `ui-desktop/.../theme/`:

| Файл | Роль |
|---|---|
| `Wire3D.kt` | `Vertex3D`/`Edge`/`WireModel`, `rotateY`, `project`, `buildFrame`, `wireModel(type, tier)` |
| `HologramIcon.kt` | `Canvas`-обёртка: поворот, свечение, мерцание, сканирующий луч |

**История подходов** (важно, чтобы не вернуть тупик):

| Попытка | Почему не сработала |
|---|---|
| `Modifier.rotationY` | На Desktop менял силуэт < 5% — читался как «стоит на месте» |
| `scaleX`-сжатие | Плоская картинка, иллюзии объёма нет |
| Жёсткая изометрия | Объём есть только в одной проекции, «не крутится» |
| **3D-граф + матрица + перспектива** | Работает: ближние рёбра растягиваются |

**Знак перспективы:** `d / (d − z)`, не `d / (d + z)`.
При плюсе ближние вершины делятся на большее число и объект
выворачивается наизнанку. Закреплено `Wire3DTest`.

**Тир — это геометрия, а не цвет.** `wireModel(type, tier)`:
Mk1 — один ствол, Mk2 — два, Mk3 — три + радиаторные рёбра.
Зажим `coerceIn(1, 3)` — мусорный тир из контента не роняет отрисовку.

**Масштаб считается после поворота** (`buildFrame`): иначе при вращении
фигура вылезает за слот или сжимается в крошку.

**Пиксельные тесты анимированного контента флаки** — мерцание меняет
`alpha` каждый кадр, абсолютные яркости несравнимы. Математику
проверяем чистыми числами (`Wire3DTest`, `WireTierTest`), до канваса —
только «не падает и что-то рисует».

---

### Псевдо-3D корабля в космосе (2026-10-24)

Корабль рисуется **спрайтом корпуса** (`content/assets/ships/hull_*.png`),
повёрнутым по курсу. Заглушка-круг — только фолбэк при отсутствии ассета.

Два эффекта дают ощущение объёма:

| Эффект | Где | Как |
|---|---|---|
| **Крен при вираже** | `RenderState.bankDegrees` | по разнице курса между кадрами, `±16°` |
| **Покачивание** | `SystemMapView` | `sin(tick·0.18)` ±2px |

**Крен считается по разнице курса, а не по кнопке:** единого источника
«сейчас поворачиваю» нет (автопилот, мышь, руль), а разница есть всегда.

**Нормализация обязательна:** курс в градусах накапливается без ограничений
(`720°`, `−900°`). Прямая разница даст скачок крена на переходе через круг —
закреплено `BankDegreesTest`.

**Фаза покачивания берётся от `state.tick`**, а не от wall clock — иначе
картинка в тестах и реплее непредсказуема.

---

## UI Screens

| Screen | Description | Key Data |
|---|---|---|
| `MainMenu` | Galaxy background + Ken Burns | — |
| `Galaxy` | Galaxy map, click systems | `Galaxy` |
| `System` | Star system map, planets, NPCs | `StarSystem`, `SystemSession` |
| `Planet` | Planet surface, landing | `Planet`, `SystemSession` |
| `Facility` | Facility interior, dialogue | `Facility`, `SystemSession` |
| `Dialogue` | NPC dialogue with choices | `Dialogue`, `DialogueContext` |
| `TasksList` | Quests + Activities (Story/History/Work) | `ActivityRegistry` |
| `ActivityDetail` | Single activity steps + reward | `Activity`, `ActivityState` |
| `Ship` | Полный лоадаут: install/uninstall/swap/move/unlock (689 строк) | `ShipInstance`, `ModuleBlueprint[]` |
| `Settings` | Audio volumes + language | `AppSettings` |

## Navigation

- `sealed interface Screen` — all screens
- `data class <ScreenName>(val returnTo: Screen = Galaxy)` — each screen has return target
- `navigateTo(target)` — crossfade transition (200ms fade → change → 400ms reveal)
- `Animatable` + `drawWithContent` on root Column

---

## Reconciliation (2026-10-21)

**Закрыто с прошлой ревизии:**
- INVENTORY шаг 0 ✅ — `ModuleWeaponResolverTest` (8 тестов)
- INVENTORY шаг 2 ✅ — `ShipLoadoutService` (install/uninstall/swap/move/unlock/removeHull), корпус=слот HULL, реактор=модуль
- CombatEngineResolveFireTest ✅ — 9 тестов, WeaponFiredEvent дубль исправлен
- TD-22-reputation-adapter-leak ✅ — адаптер AutoCloseable, SessionSlices AutoCloseable
- TD-219 ✅ — Обучение в JSON (SET_FLAG tutorial_done)
- TD-220a ✅ — Удалена кнопка "Прочитать лог"
- TD-220b ✅ — Empty State в ChatLog
- TD-232 ✅ — Переключатель СЦЕНА/АРХИВ → кнопка в ДЕЙСТВИЯ
- TD-233 ✅ — Фикс экрана финала после завершения квеста
- TD-234 ✅ — VerticalScrollbar в терминале
- QuestEngine — УДАЛЁН (TD-110), QuestLoader не существует
- RootSlicesFacade — УДАЛЁН (TD-110 cleanup)
- ShipScreen — НЕ read-only, 689 строк полного лоадаута
