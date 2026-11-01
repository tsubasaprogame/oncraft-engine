# Modules

## Обзор

OnCraft состоит из 70+ модулей, организованных в 4 слоя:

1. **Core** — ядро (ошибки, утилиты)
2. **Models** — модели данных
3. **Engines** — бизнес-логика
4. **UI & App** — интерфейс и интеграция

**v14.0 (2026-10-18):** +4 модуля (stat-model, stat-engine, social-model, social-engine). Удалены legacy (quest-model, parser-qm, parser-qmm, mission-model, mission-engine, ui-cli).

---

## Core Layer

### :core

**Пакет:** `org.oncraft.core`

**Назначение:** Базовые типы и утилиты.

**Ключевые классы:**
- `OnCraftError` — sealed class для всех ошибок (20+ подтипов)
- `Result<T>` — sealed interface для обработки ошибок (Success/Failure)
- JSON-утилиты

**Зависимости:** нет

**Зависят от:** `:entity-model`, `:template-model`, `:item-model`, `:inventory-model`, `:event-model`, `:save-model`, `:player-engine`, `:galaxy-engine`, `:engine`

---

## Models Layer

### :entity-model

**Пакет:** `org.oncraft.entity.model`

**Назначение:** Базовые сущности.

**Иерархия:**
```
Entity (id, name, type)
  |
  +-> LivingEntity (hp, maxHp)
  |     |
  |     +-> Character (level, xp)
  |     +-> NPC (factionId)
  |
  +-> Ship (hullHp, maxHullHp, shieldHp, maxShieldHp, fuel, maxFuel)
  +-> Item (description)
```

**Capabilities:**
- `Attacker` — attackPower, attackRange
- `Movable` — coordinates, speed
- `HasStats` — stats: Map<String, Int>
- `Typed` — type: EntityType

**Зависимости:** `:core`

### :template-model

**Пакет:** `org.oncraft.template.model`

**Назначение:** Шаблоны для создания сущностей.

**Классы:**
- `Template` (id, name, description)
- `CharacterTemplate` (hp, attackPower, attackRange, speed, stats)
- `ShipTemplate` (hullHp, shieldHp, maxFuel, cargoCapacity, speed, stats)
- `ItemTemplate` (description, stats)

**TemplateRegistry:**
- `register(template: Template)`
- `get(id: String): Template?`
- `byTypeOf(cls: Class<T>): Class<T>?`

**Зависимости:** `:core`, `:entity-model`

### :item-model

**Пакет:** `org.oncraft.item.model`

**Назначение:** Предметы.

**Классы:**
- `ItemInstance` — Entity, Typed, HasStats
  - Поля: id, templateId, customName, count, customStats, durability
  - Computed: `name` (customName ?: templateName), `isStackable`
  - `@get:JsonIgnore` на computed properties

- `ItemFactory` — `create(template, count, customName)`

**Зависимости:** `:core`, `:template-model`

### :inventory-model

**Пакет:** `org.oncraft.inventory.model`

**Назначение:** Инвентарь игрока.

**Классы:**
- `Inventory` — immutable
  - `EMPTY` — пустой инвентарь
  - `add(item: ItemInstance)` — stacking по templateId
  - `remove(instanceId: String, count: Int)`
  - `reduce(instanceId: String, count: Int)`
  - `clear()`
  - `all(): List<ItemInstance>`
  - `get(instanceId: String): ItemInstance?`

**Computed (JsonIgnore):**
- `size: Int`
- `isEmpty: Boolean`
- `isNotEmpty: Boolean`

**Зависимости:** `:core`, `:item-model`

### :quest-model [LEGACY — removed TD-110]

**Пакет:** `org.oncraft.quest.model`

**Статус:** УДАЛЕНО в v14.0 (TD-110). Заменено на `:activity-model`.

### :parser-qm [LEGACY — removed TD-110]

**Пакет:** `org.oncraft.parser.qm`

**Статус:** УДАЛЕНО в v14.0 (TD-110).

### :parser-qmm [LEGACY — removed TD-110]

**Пакет:** `org.oncraft.parser.qmm`

**Статус:** УДАЛЕНО в v14.0 (TD-110).

### :engine [LEGACY — removed TD-110]

**Пакет:** `org.oncraft.engine`

**Статус:** УДАЛЕНО в v14.0 (TD-110). QuestEngine заменён на ActivityEngine.

---

## v14.0: Новые модули (TD-116..125)

### :stat-model

**Пакет:** `org.oncraft.stat.model`

**Назначение:** Параметры, ресурсы, пороги для квестов.

**Классы:**
- `Stat` — параметр (id, name, value, thresholds)
- `StatConfig` — конфигурация статов (id, stats: List<Stat>)
- `StatMapConverter` — сериализация Map<String, Int>

**Зависимости:** `:core`

### :stat-engine

**Пакет:** `org.oncraft.stat.engine`

**Назначение:** d20 rolls, криты, фейлы, дельты статов.

**Классы:**
- `StatEngine` — stateless, чистые функции
  - `rollD20(modifier: Int) → Int` — бросок d20 + модификатор
  - `isCrit(result: Int) → Boolean` — 19-20 = крит
  - `isFail(result: Int) → Boolean` — 1-2 = фейл
  - `applyDelta(stats: Map<String, Int>, stat: String, delta: Int) → Map<String, Int>`
  - `coerceAtLeast(stats: Map<String, Int>, min: Int) → Map<String, Int>`

**Зависимости:** `:core`, `:stat-model`

### :social-model

**Пакет:** `org.oncraft.social.model`

**Назначение:** Социальные действия (help, lie, steal, silent, witness).

**Классы:**
- `SocialAction` — действие (id, type, effects, risks)
- `SocialResult` — результат (success, caught, deltas)
- `SocialConfig` — конфигурация социалки (id, actions: List<SocialAction>)

**Типы действий:**
- `HELP` — +15 цели, нет риска
- `LIE` — +5 себе, риск caught_lying
- `STEAL` — вилка -10..+15, риск caught_stealing
- `SILENT` — нет эффекта, нет риска
- `WITNESS` — свидетель действия

**Зависимости:** `:core`

### :social-engine

**Пакет:** `org.oncraft.social.engine`

**Назначение:** Применение социальных действий, оркестрация сессии.

**Классы:**
- `SocialApplier` — pure function (применяет SocialResult к Map)
- `SocialSessionOrchestrator` — связывает SocialAdapter, Applier и PlayerEngine
  - Атомарно обновляет флаги и ActiveActivity
- `WitnessResolver` — разрешение свидетелей

**Зависимости:** `:core`, `:social-model`, `:stat-model`

**Пакет:** `org.oncraft.galaxy.model`

**Назначение:** Модели галактики.

**Классы:**
- `Galaxy` (id, name, systems: List<StarSystem>)
- `StarSystem` (id, name, planets: List<Planet>, routes: List<Route>)
- `Planet` (id, name, facilities: List<Facility>)
- `Facility` (id, name, description)
- `Route` (from, to, fuelCost: Double)

**Зависимости:** `:core`

### :player-model

**Пакет:** `org.oncraft.player.model`

**Назначение:** Состояние игрока.

**Классы:**
- `PlayerState` — sealed interface
  - `Active` (playerId, name, credits, inventory, reputation, ship, version, locale)

**Extensions:**
- `withCredits(newCredits: Long)`
- `withInventory(newInventory: Inventory)`
- `withReputation(factionId, value)`
- `withShip(ship: ShipInstance?)`
- `withLocale(locale: String)`
- `nextVersion()`

**Зависимости:** `:core`, `:inventory-model`, `:ship-model`

### :multiplayer-model

**Пакет:** `org.oncraft.multiplayer.model`

**Назначение:** Состояние мультиплеера.

**Классы:**
- `MultiplayerState` — sealed interface
  - `Single`
  - `TurnBased`
  - `Bg3`
  - `Async`

**Зависимости:** `:core`

### :character-model

**Пакет:** `org.oncraft.character.model`

**Назначение:** Персонажи.

**Классы:**
- `CharacterInstance` — LivingEntity, Attacker, Movable, HasStats, Typed
  - Поля: id, templateId, name, hp, maxHp, level, xp, attackPower, attackRange, coordinates, speed, stats
  - Методы: `takeDamage()`, `heal()`, `move()`, `gainXp()`

- `CharacterFactory` — `create(template, customName, coordinates)`
- `CharacterResolver` — `displayName()`, `description()`, `template()`

**Зависимости:** `:core`, `:entity-model`, `:template-model`

### :ship-model

**Пакет:** `org.oncraft.ship.model`

**Назначение:** Корабли.

**Классы:**
- `ShipInstance` — Ship, HasStats, Typed
  - Поля: id, templateId, name, hullHp, maxHullHp, shieldHp, maxShieldHp, fuel, maxFuel, cargoCapacity, speed, stats
  - Computed: `isAlive`, `hasShield`
  - Методы: `takeDamage()`, `repairHull()`, `rechargeShield()`, `spendFuel()`, `refuel()`

- `ShipFactory` — `create(template, customName)`
- `ShipResolver` — `displayName()`, `description()`, `template()`

**Зависимости:** `:core`, `:entity-model`, `:template-model`

---

## Engines Layer

### :event-model

**Пакет:** `org.oncraft.event.model`

**Назначение:** Модели событий.

**Классы:**
- `GameEvent` — sealed interface (18 подтипов)
- `EventType` — enum
- `EventListener` — functional interface
- `EventPublisher` — interface
- `EventFactory` — create events

**18 подтипов событий:**
- **Quest:** QuestStarted, QuestCompleted, QuestFailed, LocationVisited
- **Player:** PlayerDamaged, PlayerHealed, CreditsChanged, ItemAdded, ItemRemoved
- **Galaxy:** SystemEntered, PlanetLanded, FuelSpent
- **System:** GameStarted, GamePaused, GameResumed

**Зависимости:** `:core`

### :event-engine

**Пакет:** `org.oncraft.event.engine`

**Назначение:** Реализация EventBus.

**Классы:**
- `InMemoryEventBus` — subscribers execute synchronously, store auto-append
- `InMemoryEventStore` — ring buffer (maxSize=1000)
  - `append(event)`
  - `recent(limit)`
  - `all()`
  - `clear()`
- `CompositeListener` — multiple listeners
- `LoggingEventListener` — debug logging
- `EventBusHolder` — global access

**Зависимости:** `:event-model`

### :parser-qm

**Пакет:** `org.oncraft.parser.qm`

**Назначение:** Парсер .qm файлов.

**Зависимости:** `:core`, `:quest-model`

### :parser-qmm

**Пакет:** `org.oncraft.parser.qmm`

**Назначение:** Парсер .qmm файлов.

**Зависимости:** `:core`, `:quest-model`

### :engine

**Пакет:** `org.oncraft.engine`

**Назначение:** QuestEngine.

**Классы:**
- `QuestEngine` — load, execute, actions
- `QuestActionRegistry` — register, execute
- `SetParameterAction` — set parameter by formula

**Зависимости:** `:core`, `:quest-model`, `:formula`, `:event-engine`

### :galaxy-engine

**Пакет:** `org.oncraft.galaxy.engine`

**Назначение:** GalaxyEngine.

**Методы:**
- `goto(systemId)` — check fuel, spendFuel, publish SystemEntered
- `land(planetIndex)` — set currentPlanet
- `leave()` — set currentPlanet = -1
- `takeoff()` — return to space
- `visit(facilityIndex)` — interact with facility

**Зависимости:** `:core`, `:galaxy-model`, `:event-engine`

### :player-engine

**Пакет:** `org.oncraft.player.engine`

**Назначение:** PlayerEngine.

**Методы:**
- `current(): Result<PlayerState.Active>`
- `restore(state: PlayerState.Active): Result<PlayerState.Active>`
- `addCredits(amount: Long)`
- `spendCredits(amount: Long)`
- `addItem(item: ItemInstance)`
- `removeItem(instanceId: String, count: Int)`
- `hasItem(instanceId: String): Boolean`
- `addReputation(factionId: String, value: Int)`

**Зависимости:** `:core`, `:player-model`, `:event-engine`

### :multiplayer-engine

**Пакет:** `org.oncraft.multiplayer.engine`

**Назначение:** MultiplayerEngine (offline stub).

**Зависимости:** `:core`, `:multiplayer-model`

---

## Combat Layer

### :combat-model

**Пакет:** `org.oncraft.combat.model`

**Назначение:** Модели боевой системы.

**Классы:**
- `CombatState` — sealed interface, `CombatPhase` (IDLE/PLANNING/RESOLVING)
- `CombatPlan` — `playerId`, `waypoints`, `target`, `waypointObjectId`, `weaponTargets`, `ready`
- `Shot` — `shooterId`, `targetId`, `damage`, `initiative`, `hit`, `crit`, `fromX/Y`, `toX/Y` (transient, not saved)
- `ResolvedWeapon` — `slotIndex`, `spec`, `moduleId`

**Интерфейсы:**
- `WeaponResolver` — `weaponsFor(ship): List<ResolvedWeapon>`
- `NoOpWeaponResolver` — заглушка для тестов

**Зависимости:** `:core`, `:entity-model`, `:ship-model`

### :combat-engine

**Пакет:** `org.oncraft.combat.engine`

**Назначение:** Логика боевой системы.

**Классы:**
- `CombatSession` — `setTarget(targetId)`, `setWaypointObject(objectId)`, `tick(n)`, `startCombat()`, `endCombat()`
- `CombatEngine` — `resolveFire`, `resolveManeuver`, `calculateInitiative`

**Методы CombatEngine:**
- `resolveFire` — на первом тике RESOLVING: собрать выстрелы, отсортировать по `initiative desc, shooterId`, применить damage
- `tick` — ретаргетинг цели каждый тик, leadPositionFloat для упреждения

**Зависимости:** `:core`, `:combat-model`, `:space-model`, `:entity-model`

### :app/combat/ModuleWeaponResolver.kt

**Назначение:** Реализация WeaponResolver через ModuleRegistry.

**Метод:** `weaponsFor(ship): List<ResolvedWeapon>` — фильтрует слоты типа WEAPON, резолвит модули.

**Зависимости:** `:core`, `:combat-model`, `:blueprint-engine`

### :world-model

**Пакет:** `org.oncraft.world.model`

**Назначение:** Модели симуляции мира (LOD tiers, persistent instances).

**Классы:**
- `WorldTier` — enum: NEAR (60Hz), MID (10Hz), FAR (100 ticks), DORMANT
- `FarSystemStats` — статистика для FAR-систем
- `SystemSnapshot` — снимок системы для LOD
- `WorldState` — глобальное состояние мира
- `InstanceState` — состояние instance
- `InstanceLocation` — sealed: InSystem, OnPlanet, InTransit, Destroyed, Unknown
- `PersistentInstance` — persistent entity (id, blueprintId, overrides, location)
- `NpcFlag` — 16 флагов (3 группы: Player-driven, World-driven, Temporal)
- `NpcRelation` — персональная репутация per-NPC, per-player
- `FactionStanding` — standing faction (tier: ALLIED/FRIENDLY/NEUTRAL/UNFRIENDLY/HOSTILE)
- `StandingTier` — 5 уровней репутации

**Зависимости:** `:core`

### :world-engine

**Пакет:** `org.oncraft.world.engine`

**Назначение:** Логика LOD-симуляции и управления instances.

**Классы:**
- `WorldTierAssigner` — 2-hop BFS distance → tier assignment
- `InstanceRegistry` — реестр persistent instances (stable ID)
- `InstanceFactory` — создание instances из blueprints
- `NpcPriorityScorer` — score/tier/decay для NPC

**Зависимости:** `:core`, `:world-model`, `:entity-model`

### :reputation-model

**Пакет:** `org.oncraft.reputation.model`

**Назначение:** Модели репутации.

**Классы:**
- `ReputationContext` — контекст для правил (currentReputation, currentTick, playerId, playerFactionId)
- `ReputationDelta` — изменения репутации (Map<factionId, delta>)
- `ReputationRule` — sealed interface для правил репутации
- `FactionStanding` — standing faction (tier: ALLIED/FRIENDLY/NEUTRAL/UNFRIENDLY/HOSTILE)
- `StandingTier` — 5 уровней репутации

**Зависимости:** `:core`

### :reputation-engine

**Пакет:** `org.oncraft.reputation.engine`

**Назначение:** Чистая логика репутации (event + context → deltas).

**Классы:**
- `ReputationEngine` — process(event, context) → List<ReputationDelta>
- `ReputationRuleRegistry` — регистрация правил
- `QuestCompletedRule` — +factionBonus за completion (factionIdProvider pattern)

**Зависимости:** `:core`, `:reputation-model`, `:event-model`

---

## Save & UI Layer

### :save-model

**Пакет:** `org.oncraft.save.model`

**Назначение:** Система сохранений.

**Классы:**
- `GameSave` (formatVersion, savedAt, playerName, sections: Map<String, JsonNode>)
- `SaveRegistry` — register sections, buildSectionsJson, restoreSections
- `GameSaveService` — save, load, exists, listSaves
  - Atomic writes (.tmp -> ATOMIC_MOVE)
  - FAT32/exFAT fallback

**Migrations:**
- `V1ToV2Migration` — inventory Map -> slots
- `V2ToV3Migration` — shipId String -> ship ShipInstance

**Зависимости:** `:core`

### :ui-cli

**Пакет:** `org.oncraft.ui.cli`

**Назначение:** CLI-интерфейс (JLine).

**Классы:**
- `QuestCli` — commands, rendering, styling
- `StyledText` — color output
- `Style` — color constants

**Команды:**
- `help`, `status`, `exit`
- `start`, `choose`, `back`, `inventory`
- `map`, `goto`, `system`, `land`, `leave`, `takeoff`, `visit`
- `save`, `load`, `list`

**Зависимости:** `:core`, `:engine`, `:quest-model`, `:galaxy-engine`, `:player-engine`, `:event-engine`, `:item-model`

### :app

**Пакет:** `org.oncraft.app`

**Назначение:** Точка входа, интеграция.

**Ключевые файлы:**
- `Main.kt` — dependency graph, bootstrap RootSlices
- `FileActivitySource` — load activity JSON files
- `FileGalaxySource` — load galaxy JSON
- `FilePlayerSource` — load PlayerState
- `FileTemplateSource` — load templates
- `StubQuestGenerator` — AI stub [LEGACY, removed TD-110]

**SaveSections:**
- `PlayerSaveSection`
- [LEGACY] `QuestSaveSection` — удалено TD-110
- `GalaxySaveSection`
- `RngSaveSection`
- `MultiplayerSaveSection`

**Зависимости:** все модули

---

## Audio Layer (OpenAL, 2026-10-31)

### :audio-engine

**Пакет:** `org.oncraft.audio`

**Назначение:** Публичный аудио-контракт без нативных зависимостей. Единая точка доступа для Compose, LWJGL и игровых систем.

**Ключевые типы:**
- `AudioEngine` — фасад, настройки громкости, установка и закрытие backend;
- `AudioBackend` — контракт реализации; `NoopAudioBackend` — безопасная заглушка;
- `AudioPosition` — позиция источника или слушателя;
- `AudioStreamHandle` — непрозрачный handle независимого потока;
- `PlaylistMode` — `SEQUENTIAL` или seeded `SHUFFLE`.

**API:** `play`, `playAt`, `setListener`, `playMusic`, `playLoop`, `startStream`, pause/resume/stop потоков, `playPlaylist`, next/previous, live-громкость, `clearCache`, `close`.

**Зависимости:** `:core`.

**Тесты:** 3 JVM-теста фасада и сохранения настроек при смене backend.

### :audio-openal

**Пакет:** `org.oncraft.audio.openal`

**Назначение:** Production-backend на LWJGL OpenAL. Подключается только в `:ui-desktop` и `:render-lwjgl` через `OpenAlBootstrap.install()`; домен от него не зависит.

**Ключевые компоненты:**
- `OpenAlBackend` — команды, daemon-поток `oncraft-openal`, device/context и жизненный цикл;
- `SourcePool` — общий лимит 32 source и защита музыки, циклов и потоков от вытеснения;
- `BufferCache`, `OpenAlStream`, `StreamScheduler` — кэш эффектов и порционное воспроизведение;
- `PlaylistController` — последовательный/seeded shuffle-порядок, repeat, next/previous;
- декодеры WAV, MP3, OGG и FLAC в PCM без JavaSound и `mp3spi`.

**Потоки:** Все AL-вызовы выполняет только audio thread. Compose и render thread отправляют команды в очередь и не обращаются к OpenAL напрямую.

**Деградация:** Ошибка устройства оставляет no-op backend; ошибка одного файла или потока не останавливает остальные источники. Закрытие идемпотентно.

**Зависимости:** `:audio-engine`, LWJGL core/OpenAL/stb, JLayer, jFLAC.

**Проверка:**
```powershell
.\gradlew.bat --no-daemon :audio-engine:test :audio-openal:test
.\gradlew.bat --no-daemon :audio-openal:openAlSmoke
```

30 JVM-тестов `:audio-openal`; native smoke завершился с `OPENAL_SMOKE_OK`. Подробности: `superpowers/specs/2026-10-31-openal-audio-backend-design.md`.

---

## Slices Layer (TD-6c, v8.0+)

Модульный bootstrap, заменяющий монолитный `:app`. 7 slice-модулей + :session-api.

### :slices-root

**Назначение:** Корневой фасад. Точка входа приложения.

**Классы:**
- `RootSlices` — data class, содержит все 6 child slices + config
- `RootSlices.bootstrap(args)` — suspend fun, sequential bootstrap chain

**Bootstrap chain:**
```
AppConfig.fromArgs → CoreSlices.load → ContentSlices.load →
RegistrySlices.load → DomainSlices.load → PlayerSlices.load →
SessionSlices.load → RootSlices
```

**Зависимости:** :core, :slices-core, :slices-content, :slices-registry,
:slices-domain, :slices-player, :slices-session, :session-api

### :slices-core

**Назначение:** Фундаментальный слой. EventBus, WorldClock, RNG, TickConfig.

**Классы:**
- `CoreSlices` — eventBus, eventBusHolder, worldClock, rng, tickConfig
- `AppConfig` — baseDir, saveDir, gameSeed, systemsDir
- `DefaultWorldClock` — monotonic tick counter с pause/resume

**Зависимости:** :core, :tick-model, :event-model, :event-engine

### :slices-content

**Назначение:** Загрузка контента из JSON. 14 FileXxxSource.

**Классы:**
- `ContentSlices` — 12 FileXxxSource + actionRegistry + formulaFacade
- `QuestActions` — formula facade + QuestActionRegistry (13 SetParameterAction)
- `FileTemplateSource`, `FileFactionSource`, `FileBlueprintSource`, `FileModuleSource`
- `FileAiProfileSource`, `FileAssetDefaultsSource`, `FileMissionSource`
- `FileDialogueSource`, `FilePlayerSource`, `FileQuestSource`, `FileQuestIndexSource`
- `FileGalaxySource` (eager load), `FileSystemMapSource` (lazy load)
- `FileActivitySource` (robust: broken JSON skipped)

**Зависимости:** :core, :slices-core, :template-model, :faction-model,
:blueprint-model, :blueprint-engine, :world-engine, :parser-qm, :parser-qmm,
:mission-model, :dialogue-model, :combat-model, :galaxy-model,
:player-model, :quest-model, :activity-model, :space-model, :engine, :formula

### :slices-registry

**Назначение:** Index/registry layer. Конвертирует контент в typed registries.

**Классы:**
- `RegistrySlices` — 8 registries: template, faction, blueprint, mission,
  dialogue, module, aiProfile, asset, activity
- `buildContentSnapshot()` — extract system/planet/facility IDs from galaxy
- `runValidators()` — BlueprintValidator, MissionValidator (fail-safe)
- ContentDeduplication — filterDuplicates

**Зависимости:** :core, :slices-core, :slices-content, :template-model,
:faction-model, :blueprint-model, :blueprint-engine, :combat-model,
:mission-engine, :dialogue-engine, :content-validator, :galaxy-model

### :slices-domain

**Назначение:** Engine layer. Game engines без UI-зависимостей.

**Классы:**
- `DomainSlices` — 8 полей: missionEngine, dialogueEngine, galaxyEngine,
  reputationEngine, itemResolver, blueprintSpawner, multiplayerEngine, questEngine
- `QuestEngine` — stub QuestLoader (TODO TD-21)
- `MultiplayerEngine` — localPlayerId = "local_player"

**Зависимости:** :core, :slices-core, :slices-content, :slices-registry,
:combat-engine, :mission-engine, :dialogue-engine, :galaxy-engine,
:multiplayer-engine, :reputation-engine, :item-model, :blueprint-engine,
:faction-model, :engine, :quest-model

### :slices-player

**Назначение:** Player factories. Не владеет состоянием — только фабрики.

**Классы:**
- `PlayerSlices` — settingsStore, playerFactory, dialogueActionApplierFactory
- `SettingsStore` — loads/saves settings.json
- `PlayerDialogueActionApplier` — 13 dialogue action types

**Зависимости:** :core, :slices-core, :slices-registry, :slices-domain,
:player-engine, :player-model, :mission-engine, :dialogue-engine, :combat-model

### :slices-session (самый сложный)

**Назначение:** Runtime session management.

**Классы:**
- `SessionSlices` — 12 полей: instanceRegistry, systemSpawner, moduleWeaponResolver,
  playerEngine, playerShipRef, playerShipId, dialogueActionApplier,
  sessionCache, sessionLoader, aggregateTicker, runtimeFactory, activitySlices
- `ActivitySlices` — actor-based (Channel + Mutex + coroutine)
  - enqueue(event), accept(activityId), abandon(activityId),
    toggleTracked(activityId), completeTurnIn(activityId)
- `SystemSession` — core flight session (507 lines)
  - applyCommand(), tick(), setAutopilotTarget(), canLand(),
    startCombat(), endCombat(), replaceState()
- `SystemSpawner` — spawns NPC ships (populate, InTransit restore)
- `ModuleWeaponResolver` — weapons from ship slots via ModuleRegistry
- `ShipFactory` — createStarterShip("Scout Mk I" + laser_mk1)
- `SessionCacheStore` — mutable Map<String, SystemSession> (TD-6c mutable edge)
- `AggregateTicker` — MVP stub (NOOP)
- `SystemRuntimeFactory` — expand/compress (ROUND_TRIP_NOOP)

**Зависимости:** :core, :slices-core, :slices-content, :slices-registry,
:slices-domain, :slices-player, :world-engine, :world-model, :session-api,
:player-engine, :dialogue-engine, :combat-engine, :combat-model,
:flight-engine, :ship-model, :space-model, :system-state, :tick-model,
:blueprint-engine, :blueprint-model, :activity-model, :activity-engine,
:event-model, :event-engine

### :session-api

**Назначение:** Interface layer между UI и session.

**Классы:**
- `FlightSession` — interface: map, state, gameTime, playerShip(),
  applyCommand(), setAutopilotTarget(), canLand(), tick(), setTimeScale(),
  replaceState()

**Зависимости:** :core, :entity-model, :system-state, :space-model, :tick-model,
:flight-engine

### Зависимости между slice-модулями

```
:slices-root
  ├── :slices-core (leaf)
  │     └── :core, :tick-model, :event-model, :event-engine
  │
  ├── :slices-content
  │     └── :slices-core + 17 model modules
  │
  ├── :slices-registry
  │     └── :slices-content + :content-validator
  │
  ├── :slices-domain
  │     └── :slices-registry + 8 engine modules
  │
  ├── :slices-player
  │     └── :slices-domain + :player-engine, :player-model
  │
  ├── :slices-session
  │     └── :slices-player + runtime modules + :session-api
  │
  └── :session-api
        └── :core, :entity-model, :system-state, :space-model, :tick-model, :flight-engine
```

---

## Зависимости между модулями

```
core
  |
  +-> entity-model -> template-model -> item-model -> inventory-model -> player-model -> player-engine
  |     |                                                                                    |
  |     +-> character-model                                                                  |
  |     +-> ship-model                                                                       |
  |                                                                                          |
  +-> quest-model -> parser-qm/parser-qmm -> engine -> ui-cli -> app                         |
  |         |                                                                            |
  |         +-> formula --------------------------------------------------------+          |
  |                                                                                |          |
  +-> galaxy-model -> galaxy-engine ---------------------------------------------+          |
  |                                                                                        |
  +-> event-model -> event-engine -> player-engine, galaxy-engine, engine, ui-cli --------+|
  |                                                                                        ||
  +-> multiplayer-model -> multiplayer-engine --------------------------------------------+|||
  |                                                                                        ||||
  +-> save-model -> app -----------------------------------------------------------------+||||
  |                                                                                        |||||
  +-> world-model -> world-engine --------------------------------------------------------+|||||
  |                                                                                        ||||||
  +-> reputation-model -> reputation-engine ----------------------------------------------+|||||
  |                                                                                        |||||||
  +-> combat-model -> combat-engine -> app -----------------------------------------------+||||||
```

**Запрещённые зависимости:**
- Верхние модули не зависят от нижних
- :app не зависит напрямую от :engine, :formula, :parser-*, :quest-model, :galaxy-*, :player-*, :multiplayer-*, :entity-model, :template-model, :item-model, :inventory-model, :character-model, :ship-model, :event-*, :world-*, :reputation-*
- :save-model не знает про конкретные модели (миграции через JsonNode)
