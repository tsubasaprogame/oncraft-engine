# OnCraft — AI Context (2026-10-03, v8.11)

> Скидывать первым сообщением в новой сессии.
> Обновлён: EVENT matcher fix (shooterId + eventFactionId). Аудит-issues 2 fix.
> Сессия закрыта. Следующее: TD-22 (магазин) с нуля.
## TL;DR

- **Проект:** OnCraft — космическая RPG в духе Space Rangers 2 + LLM + кооп.
- **Путь:** `C:\Users\User\IdeaProjects\oncraft`
- **Стек:** Kotlin 2.1.20, JVM 17, Gradle 8.13, Jackson 2.18, JLine 3.29, Compose Desktop 1.7.3
- **Терминал:** PowerShell 5.1, UTF-8 через `chcp 65001`
- **Состояние:** 59 модулей, 93+ события, играбельная демка с меню, звуком, настройками, тактическим боем, посадкой/взлётом, Activities MVP + hub-диалоги, read-only экран корабля.
- **Фазы:** 0 ✅, 1 ✅, 2 ✅, 3 ✅ (бой работает), 4 ✅ (Activities E2E через диалог).
- **Закрыто:** TD-6a, TD-15, TD-18 (100%), TD-4 (95%), TD-27, TD-8 (95%), TD-19, TD-20.0a/b/c.1/d/e/g/h, **TD-6c (AppContext → 7 slices)**, **TD-21 MVP (Activities + 6 condition-types)**, **TD-21.1 (HUD tracking)**, **TD-21.6-d (turn-in flow)**, **TD-21.6-e (hub-диалоги + auto-open)**, **TD-52 полностью (Ф1-Ф3 + Ф2d + Ф2d-hover + Ф2d-ext + double-click)**, **TD-21.6-f (inline hub-диалог)**, **TD-21.2 (Sources PLANET + EVENT)**, **reward-fix + ship-dupes + compile-break-fix**.
- **Отменено:** TD-5 (@JsonCreator — правило было неверным).
- **Следующее:** TD-22 (магазин) → TD-23 (экономика) → Cleanup → EVENT playtest.
- **Три слоя:** алгоритм (код) / профиль (data) / контент (data). См. §2.0.
- **Ядро проекта:** модульность всего. Любой элемент — blueprint. Собери что хочешь быстро.
- **Позиционирование:** «Space Rangers 2 + кооп». Не MMO. Платформа, не игра.
- **Особенность:** flash-модель ошибается → проверять Get-Content. UI тестирует ТОЛЬКО пользователь. **GigaCode ломает структуру при Write tool — использовать Edit для multi-file правок.**
- mp3spi ломает WAV — обход через фильтр SPI (AudioEngine.loadStream).

---

## 1. ЧТО РАБОТАЕТ

**Ядро:** квесты (.qm/.qmm), формулы, i18n EN+RU, галактика (6 систем), NPC, blueprint'ы (11), миссии (4), диалоги, player state, save/load (format v1), EventBus (18+ типов).

**Орбиты и луны:** детерминированы от tick, `positionAt(tick)`, `positionAtFloat(tick)`, landing end-to-end, breadcrumb с луной.

**Flight:** векторный автопилот, lead pursuit (Float), render interpolation, `canLand` + проверка дистанции, `safeSpeed`.

**Tick/FPS (TD-15 ✅):**
- `TickConfig` (30 Hz logic / 60 FPS render).
- `TickAccumulator` — чистая функция step(gameSpeed).
- `PausePolicy` enum в :tick-model.
- HUD: кнопки скорости + Pause/Resume.

**Content validation (TD-18 100% ✅):**
- Модуль `:content-validator`.
- `ContentSnapshot`, `ValidationIssue`, `ValidationReport`, `Severity`, `FixHint`, `FixAction`.
- Валидаторы: `MissionValidator`, `BlueprintValidator`, `FactionValidator`, `DuplicateIdValidator`, `DialogueValidator`.
- Интеграция в `:slices-registry` (buildContentSnapshot + runValidators): fail-safe, skip битого, ERROR-only + top-20 warnings в stderr.
- `PlayerState.brokenRefs` — save не вайпается, только помечается.
- `ContentDeduplication.kt` — public filterDuplicates в :content-validator.

**Единая модель (TD-4 95% ✅):**
- Модуль `:space-model` — единая модель системы.
- `StarSystem`, `Planet`, `Moon`, `CelestialBody`, `Orbit`, `GridNavigator`, `JumpPoint`, `StationLocation`, `AsteroidField`, `Facility`, `PlanetType`, `GalaxyCoordinates`.
- `:grid-model` удалён.

**6 систем пересобраны** (единый JSON): Sol, Alpha Centauri, Sirius, Tau Ceti, Ironhold, Blackwater.

**Корабли и модули (TD-8, TD-19):**
- `Slot` + `SlotType` в :entity-model (универсальные — корабль, станция, планета).
- `ShipBlueprint`: maxSlots, slots, baseMass, holdCapacity, image (AssetRef).
- `ShipInstance`: slots, installedModules, slotAt(index).
- `ModuleBlueprint`: id, name, type (SlotType), tier, hp, energyCost, stats, image, weaponSpec.
- `WeaponSpec`: damage, range, fireRate, projectileSpeed, initiative, critSystemBias, autoRetarget, overdriveEffect.
- `ModuleRegistry` + `FileModuleSource` (content/modules/).
- `PlayerState.Active`: ships (List<ShipInstance>), activeShipId, legacy ship, computed activeShip.
- 3 JSON-модуля: laser_mk1, shield_mk1, missile_light.

**Asset-fallback (TD-8.1):**
- `AssetRef` — **в :core** (`org.oncraft.core.asset.AssetRef`).
- `AssetRegistry` (:blueprint-engine): `resolve` (crash) + `resolvePath` (null-safe для рендера).
- `content/blueprints/defaults/*.json` — 16 файлов (см. §2.aa).

**Asset Blueprint для celestial (TD-20.0h):**
- `image: AssetRef?` на `Planet`, `Moon`, `StarSystem`, `AsteroidField`.
- Все спрайты celestial — через JSON, не хардкод.
- **Fallback chain:** `custom → standard → default[type] → null (drawCircle)`.
- Ключи в defaults: `planet:HABITABLE`, ..., `planet`, `moon`, `star`, `asteroid`.
- Phobos/Deimos — свои `image.custom` в `sol.json` (Kenney meteors).

**Плавность и Float-путь (TD-20.0d.6/d.7/g):**
- Float-путь везде: `Planet.positionAtFloat`, `Moon.positionOfMoonFloat`, `Orbit.positionAtFloat`, `StationLocation.positionAtFloat`.
- `ShipInSpace`: `positionFloat`, `targetFloatX/Y`.
- `CameraState`: `resolveCenter(Pair<Float,Float>?)`, `worldToScreenFloat`.
- `RenderState`: `interpolateShipFloat`, `interpolateCelestial`, `currentAlpha()`.
- `FlightEngine.autopilotTick`: Float-цель, deadzone 2.0, overshoot, maxTurnRate PI/16.
- `SystemSession`: `resolveTargetFloat`, `leadPositionFloat` (гибрид < 5).

**Combat (TD-20.0a + TD-20.0b-debug):**
- `:combat-model`: CombatState, CombatPhase (IDLE/PLANNING/RESOLVING), CombatPlan.
- `:combat-engine`: CombatSession, CombatEngine.
- CLI debug-команды: combat.start/waypoint/ready/resolve/status/end.
- docs/TD-20-design.md.

**Slices architecture (TD-6c, v8.0):**
- 7 slices: :slices-core, :slices-content, :slices-registry,
  :slices-domain, :slices-player, :slices-session, :slices-root.
- :session-api — тонкий модуль контрактов (FlightSession). Вынесен из :ui-cli.
- RootSlices.bootstrap(args) — единственная точка входа.
- RootSlicesFacade.kt — 25+ extension-свойств (root.playerEngine,
  root.activityRegistry, root.sessionLoader и т.д.) — временный API-слой
  для UI. Удалять партиями по 5 свойств.
- AppContext.kt (874 строки) — УДАЛЁН.
- Main.kt (ui-desktop + app) → RootSlices.bootstrap.
- Цикл :slices-session → :app разорван.
- LayerRulesTest (в :core/test) — 5 тестов:
  - slices-domain/session/registry/content не импортируют UI.
  - combat-engine/model/flight-engine не используют Math.sin/cos/atan2,
    HashMap, System.nanoTime, parallelStream.
- Регрессия TD-6c закрыта: ContentValidator + filterDuplicates возвращены.
  Все 8-9 sources обёрнуты в try/catch, битый файл → warning, не краш.
  ContentDeduplication.kt — public fun в :content-validator.
  buildContentSnapshot собирает реальные systemIds/planetIds/facilityIds
  из Galaxy. runValidators: ERROR-only + top-20 warnings в stderr.

**Activities (TD-21, v8.1):**
- :activity-model — Activity, Step, Condition, Action, Choice, Reward,
  ActivityState, ActiveActivity (+tracked, +readyToTurnIn), ActivityMeta.
- :activity-engine — ActivityEngine (stateless), ActivityEventFactory,
  ItemChecker, ProgressResult.
- :slices-content — FileActivitySource.
- :slices-registry — ActivityRegistry.
- :slices-session — ActivitySlices (актор: Channel + Mutex + coroutine).
- 4 activity JSON: smoke_test_1, bounty_pirate, delivery_run, patrol_sol.
- TasksScreen: секции Сюжет / История / Работа / AVAILABLE.
- ActivityDetailScreen: steps ○/◉/✓, reward, кнопки.
- **Все 6 condition-types работают:**
  TALK_TO (DialogueCompletedEvent), KILL (ShipKilledEvent),
  VISIT (SystemJumpedEvent, FacilityEnteredEvent, LandingCompletedEvent),
  WAIT (TimeHourPassedEvent), DELIVER (FacilityEnteredEvent + ItemChecker),
  CHOICE (chooseStep через UI).
- Sources: STATION ✅, DIALOGUE ✅ (barkeeper_greeting.json + BAR routing).
- **TD-21.1 (HUD tracking):** ✅
  - ActiveActivity.tracked: Boolean = false.
  - ActivityState.toggleTracked + trackedIds (sorted by startedAtTick).
  - ActivitySlices.toggleTracked(activityId).
  - PlayerHud: секция trackedActivities с ◉.
  - ActivityDetail: кнопка ◉ Снять / ○ Отслеживать.
  - TasksScreen: ◉/○ prefix.
- **TD-21.6 (turn-in flow):** 🟡 модель+engine+slices, UI/dialog pending.
  - Activity.returnToGiver / turnInDialogueId / turnInFacilityId.
  - ActiveActivity.readyToTurnIn: Boolean = false.
  - ActivityState.markReadyToTurnIn + readyToTurnInIds.
  - ActivityReadyToTurnInEvent.
  - ActivityEngine.turnIn() — применяет reward, завершает.
  - ActivitySlices.completeTurnIn(activityId).
  - ⏳ UI: плашка «Готово к сдаче» + кнопка «Сдать».
  - ⏳ Dialog: `completeActivity` action.
- E2E: accept → progress → complete → reward → save.
- **TD-21.6-e (hub-диалоги + auto-open, v8.2):** ✅
  - `Facility.hubDialogueId: String?` / `hubNpcId: String?` — hub-диалог здания.
  - `DialogueAction.StartActivity(activityId)` / `CompleteActivity(activityId)`.
  - `DialogueContext.activeActivityIds / readyToTurnInActivityIds: Set<String>`.
  - `isConditionMet` — поддержка `activity.active.X`, `activity.ready.X`, negation `!`.
  - Auto-open hub при входе в Facility (`LaunchedEffect(s.facilityId)` + guard).
  - Handler в Main.kt: `StartActivity → activitySlices.accept`, `CompleteActivity → completeTurnIn`.
  - `earth_spaceport_hub.json` — hub с динамическими choices (взять/сдать).
  - Слои: `:dialogue-model`, `:dialogue-engine`, `:activity-model`, `:slices-session`, UI.

**TD-21.6-f (inline hub-диалог, v8.7):** ✅
- `DialogueHost` — top-level composable в Main.kt (вынесен из `is Screen.Dialogue`).
- `activeDialogueOverlay: Pair<dialogueId, npcId>?` — state в OnCraftApp.
- Auto-open в `is Screen.Facility`: `activeDialogueOverlay = hub to npc` вместо `navigateTo(Screen.Dialogue)`.
- `onTalk` hub-ветка: через overlay (BAR/tutorial — fallback `navigateTo`).
- **`delay(700)` убран** — race-условие crossfade больше не существует.
- Оверлей непрозрачный (`DialogueScreen` имеет `fillMaxSize + background`), Facility под ним не виден.
- Техдолг: TD-21.6-f-cleanup (formatting Box, полупрозрачный фон).

**Reward-fix (v8.7):** ✅
- `ActivitySlices.completeTurnIn`: `readPlayerState()` **после** `applyRewards` (иначе credits/reputation затирались старым снимком при `restore`).
- Известный паттерн: если мутируешь state через `playerEngine.addX` и потом `restore(snapshot)`, читай state ЗАНОВО.

**ship-dupes-fix (v8.7):** ✅
- `SessionSlices`: `initialPlayer.activeShip ?: createStarterShip(...)` вместо legacy `initialPlayer.ship`.
- Причина: `withShip` всегда обнуляет legacy `ship`, на каждом запуске создавался новый → `ships[]` рос.

**compile-break-fix (v8.7):** ✅
- `PlayerDialogueActionApplier`: добавлены ветки `StartActivity`/`CompleteActivity` → `Result.Success(Unit)` (no-op, склейка в Main.kt).
- Латентный break из TD-21.6-e, маскировался Gradle-кэшем.

**TD-21.2 (Sources PLANET + EVENT, v8.9):** ✅ / 🟡
- `Activity.planetId: String?` + `Activity.eventKind: String?` (модель).
- `ActivityEngine.matchesTrigger(activity, event)` — чистая функция матчинга.
- `ActivityEngine.eventKindOf(event)` — маппинг class → строка:
  - ShipKilledEvent → "ship_killed"
  - PlanetLandedEvent → "planet_landed"
  - SystemJumpedEvent → "system_jumped"
  - WorldEventOccurredEvent → event.eventKind
- `ActivitySlices.acceptLocked()` — тело accept без mutex (deadlock-fix).
- `ActivitySlices.offerFromEvent(event)` — auto-accept при триггере.
- `processEvent`: offer → progress (порядок: новый kill сразу засчитывается).
- `ActivityEventFactory.offered(...)` — публикация ActivityOfferedEvent.
- Контент: `planet_mars_survey.json` (PLANET, Mars), `avenger_contract.json` (EVENT, 5 kills).
- ✅ PLANET: playtest подтверждён (Mars → HUD `◉ Mars Surface Survey 0/2`).
- 🟡 EVENT: код готов, playtest pending (игрока убили пираты до теста).
- ✅ EVENT matcher fix (v8.11): `shooterId == playerId` + `eventFactionId` — не срабатывает на убийство игрока или NPC-vs-NPC.
- 🟡 EVENT playtest по-прежнему pending.
- ⏳ Техдолги:
  - ActivityRegistry.all() перебирается на каждое событие — оптимизация (индекс source → activities).
  - Двойной раунд через enqueue(started) — безопасно сейчас, но potential recursion при новых матчах.

**TD-52 ShipScreen (v8.8):** ✅ полностью (Ф1-Ф3 + Ф2d + Ф2d-hover + Ф2d-ext + double-click)
- `Screen.Ship` + кнопка 🛸 в PlayerHud.
- `ShipScreen.kt` — read-only + hex-canvas + inventory panel + click-select + unlock.
- `HexGeometry.kt` в :core — flat-top axial (`axialToPixel`, `pixelToAxial`, `hexVertices`).
- `Slot`: `size: Float`, `locked: Boolean`, `unlockCost: Long?`, `moduleInstanceId` (legacy).
- Адаптивный canvas через `BoxWithConstraints` (maxRing из slots).
- Inventory panel: фильтр по `ModuleRegistry.get(templateId) != null`.
- Click-select: клик inventory item → клик слот = install/swap; клик занятый = uninstall.
- **Ф3 (unlock):** стартовый корабль — 6 unlocked (ring 1) + 6 locked (ring 2, cost 3000).
  Клик locked → `spendCredits` → `locked=false, unlockCost=null`. Feedback через `unlockError`.
- Callbacks в Main.kt: onInstall/onUninstall/onSwap/onUnlock — live state через `playerEngine.current()`.
- **Ф2d (DnD):** drag item из inventory → ghost overlay → drop на слот.
  Hit-test: `canvasBounds` + `screenBounds` + `HexGeometry` (круг внутри гекса).
  Пустой слот → install, занятый → swap, locked/мимо → ничего.
  `pointerInput(item.id) { detectDragGestures }` на inventory items.
  Ghost = `Box.offset { IntOffset(dragPosition) }` в root Box ShipScreen.
  ⏳ Техдолг: hover-highlight (nice-to-have).

**Ф2d-ext + double-click (v8.8):**
- `DragSource` sealed interface (FromInventory | FromSlot).
- `panelBounds` (bounds inventory panel).
- `slotRootPositions` + `onSlotBounds` callback.
- `performDrop()` — общий drop-обработчик (3 ветки: inventory→slot, slot→slot, slot→panel).
- `onMoveModule(fromIndex, toIndex)` — атомарный move/swap (1 restore).
- Ghost рендерится из `dragSource` (оба источника).
- Double-click на inventory item → auto-install в первый совместимый пустой слот.
- `detectTapGestures(onTap, onDoubleTap)` вместо `.clickable`.
- ⏳ Техдолги: TD-52-ext-linked, TD-52-ext-feedback.

**Events (v8.0: +73 события, всего ~91):**
- Activity (6): offered, started, step_completed, completed, failed, abandoned.
- UI (5): button_clicked, screen_opened, screen_closed, selection_changed, hovered.
- Movement (9): area_entered/exited, ship_approached/stopped,
  planet_approached, landing started/completed, takeoff started/completed.
- Combat (10): combat started/ended, weapon_fired, projectile_hit,
  shield_broken, hull_low, ship_killed, module_destroyed, energy_low,
  overdrive_activated.
- Market (5): opened, price_viewed, item_bought/sold, price_changed.
- Ship (5): fuel_low, fuel_purchased, repaired, upgraded, module_installed.
- Inventory (1): full.
- Dialogue (4): started, choice_made, completed, relation_changed.
- NPC (3): spawned, despawned, greeted_player.
- World (5): time_hour_passed, time_day_passed, faction_control_changed,
  system_discovered, event_occurred.
- EventType enum: + ACTIVITY, UI, MOVEMENT, DIALOGUE, WORLD.
- Публикуются в production: SystemJumpedEvent, PlanetLanded/TookOffEvent,
  FacilityEntered/LeftEvent (GalaxyEngine); ShipKilledEvent (CombatEngine);
  DialogueCompletedEvent (DialogueEngine); Activity*Event (ActivitySlices);
  SystemJumpedEvent (Main.kt — UI-прыжок).

**Combat AI (TD-20.5 + TD-20.8):**
- `AiProfile` в :combat-model — id, aggression, targetStrategy, lowHpBehavior,
  evasionWeight, focusFireWeight, distanceWeight, retreatHpThreshold.
- `AiProfileRegistry` + `FileAiProfileSource` — 6 профилей
  (default, player, peaceful, pirate, military, corsair).
- Faction.aiProfile → профиль. Фракции: traders → trader_cautious,
  pirates → pirate_aggressive, federation → federation_elite,
  corsairs → corsair_calculated, patrol → patrol_disciplined.
- `FactionRegistry.isHostile(a, b)` — двусторонняя проверка hostileTo.
- `AIPilot.fillPlan` — aggression < 0.3 = evade, иначе engage.
  Lead pursuit (predictPosition), retaliation (lastAttackers).
- `CombatState.lastAttackers: Map<String, String>` — targetId → attackerId.
- `CombatSession.fillAiPlans()` — вызывается в startResolution().
- Per-ship speed: `FlightEngine.effectiveMaxSpeed(ship)` — масштаб от
  ShipInstance.speed (база 5 = 1x).
- `BlueprintSpawner.installEquippedModules` — equipped=true из inventory
  ставится в подходящие слоты при спавне.
- **Транзит NPC:** out-of-bounds или достиг jump point → InTransit
  в InstanceRegistry, состояние FLED. При заходе игрока в целевую
  систему — снова в InSystem у jump point.

**GUI UX (TD-20.0c.1 / 20.0c.1b / 20.0c.1c):**
- SystemMapView: камера следует за игроком.
- Zoom колесом: 0.3x .. 30x, pointScale 0.5x .. 30x.
- ПКМ + drag — панорама. ЛКМ click — waypoint. Double-ЛКМ — снять паузу + авто-посадка.
- Клик по планете в радиусе 8 → автоподлёт. Луна в радиусе 5.
- Нет границ карты.
- pointerInput через rememberUpdatedState (stale-state fix).

**Визуал (TD-20.0e.2 + 20.0h):**
- Спрайты планет/лун/звёзд — через `assetRegistry.resolvePath`.
- Облака (clouds.png) только у HABITABLE, вращаются.
- Спрайт корабля игрока: ships/player.png, поворот по velocity.
- Фон: backgrounds/galaxy.jpg с параллаксом 0.6, запас 1.8x.
- `AssetLoader`: кэш ImageBitmap, root из `oncraft.assets.dir`.

**Луны Марса/Юпитера (TD-20.0g):**
- Phobos: orbit.radius 55, period 600, image meteors/med1.
- Deimos: orbit.radius 85, period 1800, image meteors/med2.
- Io: 45/900. Europa: 60/1800. Ganymede: 75/3200. Callisto: 90/5400.
- Reference: Luna 50/3240.

**Combat GUI (c.2.1–c.2.13):**
- `SystemSession.combatSession: CombatSession?` — сессия в системе.
- HUD overlay: badge фазы (IDLE/PLANNING/RESOLVING), Start Combat, READY, STOP, Auto-continue.
- `CombatPhase?` как Compose snapshot — рекомпозиция по смене фазы.
- **Space-abort:** AWT KeyListener → `spaceAbortSignal`. В RESOLVING — отложенный abort.
- **Target:** клик по врагу (hit-test radius 25) → `setTarget`, красная обводка.
- **Waypoint:** клик по пустому → `setWaypoint`; двойной клик по планете/луне → `setWaypointObject` + `pendingLandId`.
- **Path preview (c.2.12):** симуляция автопилота 1200 тиков, маркеры ходов, двухцветный (этот ход зелёный, дальше красный). Показывается только в PLANNING.
- **HP bar цели:** маленький Box над врагом (44×4dp ×2), не fillMaxSize.
- **Auto-continue:** глобальный чекбокс в PlayerHud. Продолжает только если цель жива или есть активный путь (КР2-стиль).
- Панель Target: имя, Hull A/B, Shield C/D, Dist, Last hit.

**Стрельба TD-20.1 (MVP):**
- `WeaponResolver` в :combat-model, `ModuleWeaponResolver` в :slices-session через ModuleRegistry.
- `CombatEngine.resolveFire` — на первом тике RESOLVING.
- Сортировка по `initiative desc, shooterId`. Всегда hit.
- `CombatPlan.target` + `weaponTargets` (заглушка). `cleared()` сохраняет target между ходами.
- `Shot` в :combat-model (transient).
- `createStarterShip` ставит `laser_mk1` в WEAPON-слот.
- 1 боевой ход = 1 час игрового времени.

**Упреждение движущихся целей (c.2.7):**
- `StarSystemResolver.kt` в :space-model: `resolveObjectFloat`, `leadPositionFloat`.
- `CombatEngine.tick()` ретаргетит каждый тик.
- `CombatPlan.waypointObjectId`.
- `canLand` использует визуальный радиус (radius*0.52+2 / radius*1.2+2).

**Анимации:**
- `landingProgress/landingActive`, `takeoffProgress/takeoffActive`.
- Только прозрачность, без shrink (по фидбеку). `shipSize = 11f * pointScale`.
- Спрайт с aspect ratio (98×75).
- Take-off: отдельный `LaunchedEffect(Unit)` с 33 мс тиком.

**Игровое время (c.3.2–c.3.3):**
- `GameTime.SECONDS_PER_HOUR = 3600L`.
- Посадка, взлёт, прыжок = 1 час. Бой-ход = 1 час.
- HUD: `⏱ 1h 2m 30s` + кнопка `+1h` на всех экранах.

**Фоны (c.3.1):**
- `content/assets/planets/surfaces/<planetId>.png`
- `content/assets/facilities/<facilityId>.png`
- `ContentScale.Crop` + затемнение 0x99. Fallback — чёрный 0xFF0B1020.

**CLI = отладка. GUI = игра.**

**Аудио (TD-audio, v6.0):**
- Модуль `:audio-engine`, `AudioEngine` (object).
- **Эффекты** — WAV через Clip, пул 6 клипов на звук.
- **Музыка** — MP3 через mp3spi + SourceDataLine (streaming).
- **WAV-обход** — `loadStream` пропускает mp3spi-провайдеры для .wav.
- **Категории громкости (5):** masterVolume, musicSpaceVolume,
  musicPlanetVolume, uiVolume, combatVolume.
- **Category routing** — `categoryVolume(id)` по префиксу пути:
  audio/ui/* → uiVolume, audio/combat/* → combatVolume,
  audio/music/* → musicSpaceVolume, audio/planets/* → musicPlanetVolume.
- **Stop-флаг — per-thread.** `musicStopFlag: AtomicBoolean`, новый поток
  получает свой флаг; старый не сбрасывается. Освобождение `musicLine`
  через identity-check в finally.
- Категории путей: `audio/ui/click.wav`, `audio/combat/{laser,hit,
  shield_down,explosion}.wav`, `audio/planets/<id>_ambient.mp3`,
  `audio/music/{galaxy,combat}.mp3`.
- `applyVolumesLive()` — живое применение ко всем живым клипам и loop'ам.

**Settings (v6.0):**
- `AppSettings` в `:core` (masterVolume, musicSpaceVolume, musicPlanetVolume,
  uiVolume, combatVolume, language).
- `SettingsStore` в `:slices-player` — `saves/settings.json` (отдельно от player.json).
- `SettingsDialog` — 5 слайдеров + язык.
- **Язык читается из appSettings.language при старте** (не хардкод "en").

**MainMenu (v5.9):**
- `MainMenu.kt` — фон галактики с ken-burns (зум+панорама, 30 сек цикл).
- Кнопки: New Game / Continue (заглушка) / Settings / Exit.
- HUD скрыт пока `screen == MainMenu`.

**Crossfade переходов (v5.9):**
- `navigateTo(target)` в Main.kt — двухфазный fade (200 мс затемнение → смена → 400 мс проявление).
- Все `screen = X` заменены на `navigateTo(X)`.
- Реализация: `Animatable` + `drawWithContent` на корневом Column.

**SoundButton (v5.9):**
- Обёртка над material3.Button.
- Звук клика + hover-эффект (scale 1.04 за 120 мс через graphicsLayer).

**Визуал (v5.9):**
- **Glow планет/звёзд** — мягкий радиальный ореол 1.3-1.4× от диска, цвет по типу.
- **Trail корабля** — оранжевый шлейф за игроком при движении, плавное затухание (trailFade 0.06/tick).
- **Damage popups** — WC3-style: красный/синий текст, прыгает + летит вверх, size от pointScale.
- **Explosion при смерти цели** — три кольца (оранж/жёлт/красн), 600 мс.
- **Landing/Takeoff анимации** — fade + shrink (при посадке), grow (при взлёте).
- **Фоны планет/facility** — `planets/surfaces/<id>.png`, `facilities/<id>.png`.
- **HP bar цели** — маленькая полоска (Box-based, не fillMaxSize).

**Игровое время (v5.9):**
- `GameTime.SECONDS_PER_HOUR = 3600L` в companion.
- Посадка/взлёт/прыжок = 1 час. Бой-ход = 1 час.
- HUD: `⏱ 1h 2m 30s` + кнопка `+1h` (для отладки).
- **Известный баг:** в свободном режиме время идёт (не должно — TD-37).

**TasksScreen (v5.9 → v8.0):**
- Единый экран задач. Разделы: **Сюжет / История / Работа / AVAILABLE**.
- **Сюжет** — `.qmm`/`.qm` (текстовые квесты с ветвлениями).
- **История** — Mission `lore = true` (раскрывает лор).
- **Работа** — Mission `repeatable = true` (bounty, delivery, patrol).
- **AVAILABLE** — доступные Activities (STATION/DIALOGUE sources).
- Mission accept/active/turn-in работает как раньше, квесты — пока только чтение.
- `Mission.lore: Boolean = false` добавлено (backward-compatible).
- ActivityDetailScreen: steps ○/◉/✓, reward, кнопки Принять/Отменить/Назад.

**Контент (v5.9):**
- `quests/shadow_over_jupiter.qmm` — большой сюжетный квест, 14 локаций, 3 концовки.
- Тестовые квесты перенесены в `quests/test/` (не показываются в игре).
- Удалён `find_brother.json` (заглушка с битой ссылкой).

**Hit-test celestial (v6.0):**
- Радиус попадания — от `radius`, не фиксированный.
- Планета: `(radius * 0.52f + 2f).coerceAtLeast(8f)`.
- Луна: `(radius * 1.2f + 2f).coerceAtLeast(5f)`.
- **Приоритет луна → планета** (луны внутри диска газовых гигантов
  были недостижимы).
- **Ambient fallback:** луна → ambient родительской планеты → galaxy.

---

## 2. КЛЮЧЕВЫЕ АРХИТЕКТУРНЫЕ РЕШЕНИЯ

### 2.0 Определение проекта и три слоя

**Модульность всего. Редактируемый UI поверх. Собери что хочешь быстро.**

| Слой | Что | Кто меняет |
|---|---|---|
| **Алгоритм** | Как работает | Только я (код) |
| **Профиль** | Параметры | Моддер / я (JSON) |
| **Контент** | Кто есть кто | Моддер / я (JSON) |

**Правило:** поведение — код. Параметры поведения — профиль. Объекты — контент.

**Слоты — универсальный механизм.**
- `{ type, index, position, locked, unlockCost? }`, `maxSlots`.
- Любое число слотов любого типа.

**Каждый элемент — blueprint.**

**Fallback chain:** `custom → standard → default[type] → crash/nul`.

**Граница:** ядро (код) — обёртка (blueprint).

**Правило трёх:** паттерн появился 3 раза → data-driven.

### 2.1 Мини-полигон: Sol + 3-4 системы

**Sol — vertical slice. Эталон для мододелов.**

**Мини-полигон (4 системы):** Sol, Alpha Centauri, Sirius, Ironhold.

### 2.x Blueprint taxonomy — три уровня

1. **Content blueprint** — Ship/Module/Weapon/SystemBlueprint, AiProfile. Immutable.
2. **Asset blueprint** — AssetRef { custom, fallback }.
3. **UI blueprint** — ScreenBlueprint.

**Blueprint stateless. Save stateful.**

**Template ≠ instance.**

### 2.y :content-validator

- `ContentSnapshot`, `ValidationIssue`, `ValidationReport`, `Severity`, `FixHint`, `FixAction`.
- L1 startup: skip битого, warning в stderr.
- L4 save: `PlayerState.brokenRefs`.
- **Никогда не вайпать save.**

### 2.z :space-model — единая модель системы

**Единый JSON на систему.**

**Координаты:**
- `Coordinates` (Int) — внутрисистемные.
- `GalaxyCoordinates` (Double) — межсистемные.

**Eager-load:** `FileGalaxySource` → `content/systems/<id>.json`.

**Float-путь:** для интерполяции — `positionAtFloat`, `positionOfMoonFloat`.

### 2.aa Asset Blueprint (TD-20.0h)

**AssetRef живёт в :core** (`org.oncraft.core.asset.AssetRef`).
**Typealias в :blueprint-model** для обратной совместимости импортов.

**AssetRegistry (:blueprint-engine):**
- `resolve(type, ref): String` — бросает при отсутствии.
- `resolvePath(ref, vararg types): String?` — null-safe для рендера.
- Загружается через `FileAssetDefaultsSource` из `content/blueprints/defaults/*.json`.
- **Подключён в `AppContext.assetRegistry`.**

**Defaults ключи:**
| Ключ | Файл | Asset |
|---|---|---|
| `planet:HABITABLE` | planet_habitable.json | planets/habitable.png |
| `planet:DESERT` | planet_desert.json | planets/desert.png |
| `planet:LAVA` | planet_lava.json | planets/lava.png |
| `planet:ICE` | planet_ice.json | kenney/planet03.png |
| `planet:OCEAN` | planet_ocean.json | kenney/planet05.png |
| `planet:ROCKY` | planet_rocky.json | kenney/planet06.png |
| `planet:GAS_GIANT` | planet_gas_giant.json | kenney/planet02.png |
| `planet:MOON` | planet_moon.json | moons/luna.png |
| `planet` | planet.json | kenney/planet06.png |
| `moon` | moon.json | moons/luna.png |
| `star` | star.json | stars/sol.png |
| `asteroid` | asteroid.json | meteors/meteorGrey_big1.png |
| `ship`, `module`, `npc`, `station` | (legacy) | (legacy) |

**Использование в рендере:**
```kotlin
val path = assetRegistry.resolvePath(p.image, "planet:${p.type.name}", "planet")
val sprite = path?.let { AssetLoader.load(it) }
if (sprite != null) drawSpriteAt(...) else drawCircle(...)
```

**jvmArgs (ui-desktop/build.gradle.kts):**
- `-Doncraft.assets.dir=../content/assets`
- `-Doncraft.assetDefaults.dir=../content/blueprints/defaults`

**Добавить новую планету/луну — только JSON:**
```json
{
  "id": "new_planet",
  "type": "ICE",
  "radius": 30,
  "image": { "custom": "planets/my_ice.png" }
}
```

---

## 3. ПРАВИЛА ПРОЕКТА

**Сериализация:**
- **@JsonCreator + @JsonProperty — рекомендованы.**
- **Для `private constructor` — обязательны.**
- **Сетевая совместимость:**
  - Новое поле → **default value обязательно**.
  - Удаление поля → migration.
  - Новое enum → только в конец.
  - Nullable — явный `?`.
  - `FAIL_ON_UNKNOWN_PROPERTIES = false`.
- **@get:JsonIgnore** на computed getters.

**Общие:**
- Только ASCII в CLI и properties.
- Плейсхолдеры {0}.
- Иммутабельные состояния.
- Имена тестов — буквы/цифры/подчёркивания.
- **1 баг = 1 коммит.**
- **Design note перед сложным TD.**
- **Recon перед сложным шагом.**

**Аудио:**
- Эффекты — WAV 16-bit PCM 44100 stereo. Конвертация: `ffmpeg -acodec pcm_s16le -ar 44100 -ac 2`.
- Музыка — MP3 320kbps. WAV не для музыки (размер ×5).
- mp3spi регистрируется и перехватывает WAV → **фильтр SPI** в `loadStream`.

**UI:**
- `SoundButton` вместо `Button` везде, где нужен клик.
- `navigateTo(...)` вместо `screen = ...` — единый путь для crossfade.
- i18n ключи: `ui.settings`, `ui.tasks_*`, `ui.tag_story/lore/work`.

**Структурные правки — руками в IDE.** GigaCode ломает `{}` при удалении блоков. Для удалений — только ручная правка по номерам строк.

**Recon перед visual fix.** Не гадать по alpha/interpolation — смотреть RenderState и capturePrev/markTick. Уже наступал на грабли (freezeAlpha сломал паузу).

**Инструменты:**
- НЕ использовать PowerShell для `.properties` / JSON / `.kt` / `.md`.
- **Быстрый цикл:**
  - `gradlew :app:installDist` (код).
  - `gradlew :app:processResources :app:installDist` (JSON).
  - `clean` + `--rerun-tasks` — только после pull / build changes.
  - `:app:run` **НЕ работает** для CLI.
  - `:ui-desktop:run` из корня.
- **GigaCode / flash галлюцинируют** — всегда `Get-Content`.
- НЕ трогать `core/src/main/resources/messages_*.properties`.
- Не перезаписывать файлы целиком без запроса.
- **В KDoc НЕ использовать `/*`** внутри.
- **Логи в hot path — редкие счётчики (раз в 100ms).**

**Архитектурные инварианты:**
- Не хардкодить tick rate.
- **Не путать логику и визуал.**
- **Не выдумывать механики.**
- **Не blueprint'ить логику** Canvas.
- **Ядро — код. Обёртка — blueprint.**
- **Float-путь для интерполяции — обязательно.**
- **AssetRef — универсальный, живёт в :core.**
- Blueprint stateless. Миссии stateful.

**Кооп-инварианты:**
- Не считать бой на клиентах.
- Не делать автоматических таймаутов.
- Мир физический — единый, хоста.
- **Миссии per-player.**
- **Planning: все жмут «Готов».**

**Продуктовые:**
- Не $5. Не DRM.
- Не ломать tone.
- Не начинать кооп до боя.
- Solo-first.

---

## 4. ТЕХНИЧЕСКИЕ ДОЛГИ

### ✅ ЗАКРЫТО
TD-1b, TD-1c, TD-2, TD-3, TD-6a, TD-15 (100%), TD-16, TD-18 (100%), TD-27, TD-29, TD-30, TD-31, save reset v1, TD-4.1–4.5, 4.7, 4.8, TD-8.1–8.4c, TD-8.6, TD-8.8, TD-19, TD-20.0a, TD-20.0b-debug, TD-20.0c.1, TD-20.0c.1b, TD-20.0c.1c, TD-20.0c.2 (+A/B), c.2.1–c.2.13, TD-20.1 (MVP), TD-8.4a-gui, c.3.1–c.3.3, **TD-20.0h**, TD-4.7c-lite,
TD-audio, c.6.1–c.6.3 (glow), c.7.1–c.7.2 (trails), c.8.1–c.8.7 (settings, audio),
c.9.1–c.9.7 (MainMenu, crossfade, SoundButton hover), c.10.1 (actions для quests),
c.11.1 (TasksScreen), shadow_over_jupiter.qmm,
**v6.0:** music race fix (per-thread stop flag), language jump fix
(appSettings.language при старте), audio volumes split (5 категорий:
master/music-space/music-planet/ui/combat), hit-test by radius + moon
priority, ambient fallback луна→родитель, TD-50 design note.
**v6.1:** TD-20.5 (AiProfile + AIPilot + retaliation + lead pursuit +
jump transit), TD-20.8 (per-ship speed, equipped modules, оружие NPC),
player faction + NPE fix, живой бой NPC vs NPC,
**TD-6c (AppContext → 7 slices) — ЗАКРЫТ 2026-09-29.**
Создано: :slices-core, :slices-content, :slices-registry, :slices-domain,
:slices-player, :slices-session, :slices-root, :session-api.
RootSlices.bootstrap + facade (25+ полей).
AppContext.kt (874 строки) удалён.
Main.kt → RootSlices.bootstrap.
:slices-registry — buildContentSnapshot + runValidators (fail-safe).
:content-validator — ContentSnapshot, ValidationIssue, filterDuplicates.
**v7.0 (2026-09-29):**
- TD-6c: AppContext → 7 slices + :session-api. 874 строки удалены.
- TD-21 MVP: Activity + Engine + Slices + TasksScreen + DetailScreen.
- +73 события в :event-model.
- Миграция 3 missions → Activities.
- Fix navigation (returnTo: Screen).
- Fix save persistence (PlayerSource.save в restore).
- Fix fallback при отсутствии player.json.
- LayerRulesTest (замена detekt).

**v8.0 (2026-09-30):**
- Регрессия ContentValidator + filterDuplicates возвращена.
- ShipKilledEvent + DialogueCompletedEvent publish (E2E KILL + TALK_TO).
- barkeeper_greeting.json + routing BAR → barkeeper.
- Три проверки зелёные: бой, save/load, битый контент.
- Все 6 condition-types Activities работают.

**v8.2 (2026-10-01):**
- TD-21.6-e: hub-диалоги + auto-open в Facility.
- DialogueAction.StartActivity/CompleteActivity.
- DialogueContext.activity conditions + negation (!).
- hubDialogueId/hubNpcId в Facility model.
- Слой 6: убрана секция AVAILABLE из TasksScreen.

**v8.3 (2026-10-02):**
- TD-52 Фаза 1: ShipScreen — read-only экран корабля.
- Screen.Ship + кнопка 🛸 в PlayerHud.
- Характеристики: hull/shield/fuel/cargo/speed.
- Слоты: статус (🔒 locked, ○ empty, ● occupied).

**v8.4 (2026-10-02):**
- TD-52 Ф1: ShipScreen read-only.
- TD-52 Ф1b: адаптивный hex-canvas (BoxWithConstraints).
- TD-52 Ф2a-c: inventory panel + click-select install/uninstall/swap.
- Slot.size + HexGeometry в :core.
- Race fix: live state через playerEngine.current() в callback'ах.
- Stack fix: templateId вместо instanceId.

**v8.5 (2026-10-03):**
- TD-52 Ф3: unlock slots (ring 2, cost 3000).
- UI feedback "Мало кредитов".
- Balance: unlockCost 500 → 3000.

**v8.6 (2026-10-03):**
- TD-52 Ф2d: drag-and-drop (5 коммитов: инфра + drag source + ghost + drop + cleanup).

**v8.7 (2026-10-03):**
- TD-21.6-f: inline hub-диалог (DialogueHost + overlay + без delay).
- Reward-fix: completeTurnIn читает state после applyRewards.
- Ship-dupes-fix: activeShip вместо legacy ship.
- Compile-break-fix: exhaustive when в PlayerDialogueActionApplier.
- TD-52 Ф2d-hover: подсветка совместимых слотов + защита swap.

**v8.8 (2026-10-03):**
- TD-52 Ф2d-ext: drag slot→slot, drag slot→inventory.
- Double-click auto-install.
- DragSource + panelBounds + slotRootPositions.

**v8.9 (2026-10-03):**
- TD-21.2: Sources PLANET + EVENT (auto-accept).
- Activity.matchesTrigger + eventKindOf.
- acceptLocked (deadlock-fix).

**v8.10 (2026-10-03):**
- TD-52-ext-fix: drag slot→inventory — panel bounds (onGloballyPositioned до padding) + компенсация координат + подсветка панели (синий 0x6642A5F5).

**v8.11 (2026-10-03):**
- Issue 2 fix: EVENT matcher — `shooterId == playerId` + `eventFactionId` (avenger_contract = "pirates").
- Audit-pass (8 issues, review-модель): 1 FP (saves/player.json — не в tracking), 1 TP high (закрыт), 6 low.

### ❌ ОТМЕНЕНО
**TD-5** — правило про @JsonCreator было неверным.

### 🟠 В РАБОТЕ / ОСТАТКИ

**TD-4.6:** `Galaxy.systems: Map` → `systemIds: List`. Отложено до TD-35.

**TD-6c-follow-up:**
- QuestEngine: QuestLoader реальный (сейчас заглушка). TD-21.
- Save-логика (SaveRegistry, SaveGameService) не тестирована после
  рефакторинга.
- brokenRefs / validatePlayerRefs — не перенесены.

**TD-20.0h.x:** удалить stray `content/assets/ио.png` и `луна.png` (русские имена).

### 🟠 Известные баги (не блокеры)
1. **Время идёт в свободном режиме.** Time должен идти только в бою (TD-37).
2. **HUD скрывается в MainMenu через `if` — костыль.** Правильно — разделить layout.
3. **500 кредитов из tutorial_intro** — награда за диалог, срабатывает при первом Talk.
4. **Mission accept может не срабатывать из TaskMission screen** — проверить после аппа.
5. **Шрифт мерцает первые 3 секунды** — Compose Desktop font fallback, фикс через явный FontFamily.
6. **`contractMissions` фильтр не работает** — показывает все missions в любом facility.
7. **Tutorial_intro запускается из любого facility** — должен только с earth_spaceport.

### 🔴 СЛЕДУЮЩЕЕ

**Следующая сессия:**

1. **TD-22 (магазин):** MARKET facility → список модулей/items → покупка.
   2-3 ч.
2. **TD-23 (экономика):** цены, спрос/предложение, репутация → скидки. 2-3 ч.
3. **TD-21.2 EVENT playtest:** убить пирата → проверить avenger_contract. 15 мин.
4. **Cleanup** — MissionScreen, :parser-qm, content/missions. 1 ч.
5. **Техдолги:**
   - ActivityRegistry: индекс source → activities.
   - Audit-issues (v8.11): 
     - #3 .gitignore `*.ps1` слишком широкое — сузить до конкретных имён.
     - #4 PlayerDialogueActionApplier no-op для Start/CompleteActivity — сделать `Result.Failure` для misuse-видимости.
     - #6 ActivityRegistry.all() перебор — ленивый индекс `bySource`.
     - #8 Полные квалификаторы в ActivityEngine / ActivityEventFactory — импорты.
   - TD-52-ext-linked, TD-52-ext-feedback, TD-52-polish.
   - TD-52-ext-fix-inventory: panelHighlighted не обновляется при drag из inventory (для slot→inventory работает).
   - TD-21.6-f-cleanup, TD-21.6-f-unify.
   - Gradle daemon: DirectoryNotEmptyException.

### 🟠 АПП-СПИСОК (порядок по приоритету)
**P0 (сутки-полтора):**
- TD-6b — QuestCli refactor.
- TD-42 — Debug log cleanup.
- TD-38 — RenderConfig / GameConfig.

**P1 (2-3 дня):**
- TD-41 — Unified GameClock.
- TD-43 — DTO/Extension dedup (resolveObjectFloat vs leadPositionFloat).
- TD-39 — Content directory consolidation.
- TD-46 — Save system hardening.
- TD-40 — Gradle dependency graph tooling.

**P2 (3-5 дней):**
- TD-44 — Input handling unification.
- TD-45 — AssetLoader bounding box.
- TD-47 — Test coverage sweep.
- TD-48 — i18n audit.
- TD-49 — EventBus reliability.

### 🟠 АРХИТЕКТУРНЫЙ ДОЛГ

- **TD-6b:** QuestCli refactor. После боя.
- **TD-6d:** ~~ContentValidator / filterDuplicates / applyBlueprintFixes~~ — **закрыто v8.0**.
- **TD-7:** safeSpeed. 4 часа.
- **TD-35:** Co-op. 4.5–5.5 недель, 🟡.
- **TD-36:** UI Blueprint. 1-2 недели.
- **TD-8.4a-gui:** GUI не задаёт `oncraft.modules.dir` — `Loaded 0 modules`. 30 мин.
- **TD-50:** Blueprint Composition (Celestial + System). Design note:
  docs/TD-50-blueprint-composition.md. Оценка: L1 — 1-1.5 дня,
  L2 — 2-3 дня, L3 — 3-5 дней. После fun-check.
- **TD-51:** Facilities Blueprint (отдельный, не написан).
  Связано с TD-21 (quests) и TD-50 (ассеты).
- **TD-52:** Module install/uninstall UI (Фаза 2). Drag-and-drop или клик.
  Проверка energy/compatibility. 2-3 ч. После Фаза 1 ✅.
- **TD-20.7 — Living World.** World tick вне боя, автономные стычки NPC,
  маршруты. 2-3 дня. После TD-20.2 + инерции.
- **TD-20.8f — Priority targets в AiProfile.** Список фракций-целей.
  2-3 ч. После TD-20.7.
- **TD-20.9 — NPC sprites + rotation + trail.** Спрайты по фракциям,
  поворот по heading, шлейф. 4-6 ч.
- **TD-20.10 — Репутация при атаке мирных.** Post-MVP.

    - **TD-6c-facade:** RootSlicesFacade (30 ext на 2026-09-30).
      AppContext v2 по API. Удалять партиями по ~5 свойств, каждая —
      отдельный коммит. P0 зафиксировано число, P1..P4 — удаление.
      P1: P4+P3 (16 ext, 0-1 вызов). P2: 8 ext (2-4). P3: 6 ext (5+).
      Удалять ПАРТИЯМИ по 5 свойств, не «постепенно». Перед каждой
      партией — grep call sites. Каждая партия — отдельный коммит.

    - **TD-6c-player-slice:** PlayerSlices.load(content) → playerSource
      одним полем. Player не должен знать про FileXxxSource.

    - **TD-6c-content-ui-cli:** LoadableQuestSource в :ui-cli. Content
      (низ) зависит от UI (верх). Расщепить — интерфейс в :quest-model
      или :slices-content.

    - **TD-6c-session-cache:** MutableMap в data class SessionSlices.
      Антипаттерн. Вынести в SessionCacheStore (class) или явно
      пометить «mutable edge».

    - **TD-6c-layer-test:** LayerRulesTest не проверяет .gradle.kts —
      транзитивные зависимости не ловятся. Расширить.

    - **TD-6c-suspend-unify:** FileFactionSource.load() и
      FileGalaxySource.load() — suspend. Остальные 11 — sync. TODO в коде.
      Унифицировать либо документировать исключение.

    - **TD-21-dialogue-playerId:** DialogueSession не хранит playerId.
      closeSession публикует DialogueCompletedEvent с playerId = npcId.
      Не блокирует TALK_TO, но ломает кооп. Добавить playerId в
      DialogueSession + DialogueEngine.start + все вызовы.

### 🟡 ФИЗИКА / ГЕЙМПЛЕЙ

TD-9 (game_time save), TD-10 (WorldTick), TD-17 (canLand), TD-21 (player stats).

**Save:** Save-1 (автосейв), Save-2 (ротация), Save-3 (content version), Save-4 (UI). Принцип: player save священен.

### 🟢 ФИЧИ (после боя)

TD-22 (магазин), TD-23 (экономика), TD-24 (AI NPC), TD-25 (типы систем), TD-26 (zoom), TD-28 (moon facilities).

### 🎨 ВИЗУАЛ

**Сделано:** планеты (3 типа + Kenney fallback), игрок, звезда, облака на HABITABLE, луны (per-moon), фон галактики.

**Остаётся:** спрайты NPC, астероиды (рендер), станции, прыжковые точки, остальные типы планет, анимация, VFX боя.

### 🟡 ИДЕИ (не блокирует)

**TD-37:** Вся игра в пошаговом режиме (как КР2). После стабилизации боя — design note.

**Кэш симуляции path:** если лагает при 1200 тиках.

**`secondsPerTick`:** уменьшить если игровое время слишком быстрое (сейчас 2 мин реала = 1 час).

### Открытые (не блокирует)

- TD-8.x: идеал-класс.
- TD-20.x: пресеты энергии, overdrive-эффекты, лут в коопе.
- TD-21: навыки пилота.
- TD-35: двое в разных системах.
- TD-36: глубина blueprint Canvas.

---

## 5. ПОРЯДОК РАБОТ

**Закрыто:** TD-20.1 MVP, TD-audio, визуал (glow, trails, popups, explosions, crossfade),
MainMenu, Settings, TasksScreen, shadow_over_jupiter.qmm, **TD-6c (AppContext → slices)**,
**TD-21 MVP (Activities E2E, 6 condition-types, ContentValidator regression)**.

**До демо с друзьями:** ✅ (можно показывать).

**Следующее:**
1. **TD-21.1** — HUD tracking (Skyrim-style). 2-3 ч.
2. **TD-21.2** — Sources PLANET + EVENT. По 1 ч.
3. **TD-21.3** — Actions (UNLOCK_ACTIVITY, SET_FLAG, PUBLISH_EVENT). 2-3 ч.
4. **Cleanup** — MissionScreen, Screen.Missions, :parser-qm.
5. **Экономика (TD-22/23)** — core loop.
6. **Возврат к TD-20.2+** (бой) или **контент** — по результатам.

**Критические зависимости:**
1. TD-4 → 20+ систем. ✅
2. TD-8 → TD-22.
3. TD-19 → TD-20.
4. TD-23 → TD-24.
5. TD-35 после боя.
6. TD-36 до массового UI.
7. LLM после ядра.
8. TD-20 → TD-20.1.

---

## 6. CO-OP DESIGN (TD-35, Фаза 10)

### 6.0 Что это за мир
> **Space Rangers 2 + друзья.**

Не ММО. Кооп-кампания. Solo-first.

**Analogies:** Divinity OS 2, Borderlands, Deep Rock Galactic, Valheim.

### 6.1 Мир — единый, хоста. Миссии — личные.

**SHARED:** NPC, станции, орбиты, события, фракции, экономика.
**PER-PLAYER:** кредиты, инвентарь, корабль, квесты, NpcRelation, stats, флаги.

### 6.2 Миссии — личные. Divinity-style.

**`once_global` УБРАН.** `repeatable`, `once_per_player`.

### 6.3 Save — у каждого свой

### 6.4 History log
Append-only + merge по timestamp+eventId.

### 6.5 Quest scope
`QuestState.completedCount: Int`.

### 6.6 LLM-роли
Нарратор / Директор / Бортовой. Только на хосте.

### 6.7 Anti-cheat — НЕТ

### 6.8 Пауза, время, AFK

Время ОБЩЕЕ. Скорость — только хост.

**AFK:**
| Состояние | Поведение |
|---|---|
| AFK + «ход» нажат | Резолвим |
| AFK + автоподтверждение ON | AI-play |
| AFK + автоподтверждение OFF | Ждём |
| Хост AFK'нул | AI-play |

### 6.9 Подзадачи TD-35
TD-35a scope, TD-35b save, TD-35e history, TD-35f WorldEvent, TD-35g AppContext, TD-35h sync, TD-35i UI. 4.5–5.5 недель.

### 6.10 Ключевые правила (11)

1. Мир — единый, хоста.
2. Персонажи — личные.
3. Миссии — личные.
4. Save — у каждого свой.
5. Совместное — только со старта.
6. LLM — только на хосте.
7. Никакого античита.
8. Время, скорость, пауза — общие.
9. Мир = хост. Экраны — у каждого.
10. Solo-first.
11. Planning: все «Готов». Force-continue — хост.

### 6.11 Что заложено (~50%)
playerId, PlayerState отдельно, NpcRelation, EventBus, SaveMigrator, suspend API, MultiplayerEngine каркас.

---

## 7. COMBAT DESIGN

Полный design doc: `docs/TD-20-design.md` (240+ строк).

### 7.0 Философия
**Пошаговый, тактический, инженерный.** Энергия, повреждения, кооп.

**Проверка fun: после TD-20.0.**

### 7.1 Референс: Space Rangers 2
**Берём:** пошаговый, автонаведение, инициатива, HP=грузоподъёмность.
**Не берём:** QWER, ручное наведение, real-time, 100+ кораблей.

### 7.2 Энергия: Реактор + модули
- Реактор с ёмкостью N.
- Модуль потребляет M.
- Сломанный — не потребляет.
- Ползунок per-weapon.
- PowerProfile в JSON.
- Overdrive: `overdriveTolerance`, `overdriveDecayCurve`.

Щит: модуль с HP. Пока HP > 0 — блокирует X%.

### 7.3 Модульные повреждения + ремонт
- Попадания в конкретную систему.
- 0 HP = не работает.
- Ремонт в бою — только через модули.
- Ремонт в доке за кредиты.
- Auto-retarget per-weapon.

**critSystemBias:** 0.0 = корпус, 0.5+ = тактика.

### 7.4 Корпус и слоты

`maxSlots`, `slots: [{type, index, x, y, locked, unlockCost?}]`.

### 7.5 Модули
**Базовые:** двигатель, бензобак, щит, радар, сканер.
**Боевые:** оружие ×N, реактор, регенератор, робот.
**Специальные:** захват, артефакты.

### 7.6 Структура боя — Plan/Resolution + Auto-pause

**Формат:** такт 3 сек, auto-pause после.

**Цикл:**
1. Planning (пауза). Все параллельно.
2. Все «Готов» → хост резолвит.
3. Resolution (3 сек).
4. Auto-pause → PLANNING.

**Planning:**
- Манёвр: клик → превью.
- Оружие: клик-клик. Флаг автобоя per-weapon.
- AI заполняет пустое.

**Resolution:**
- Орудия по инициативе.
- Same init → одновременно.
- Overkill не стреляет.
- RNG seeded `(turnNumber, actorId, weaponId, targetId)`.

**Kill credit:** добившее. Same-init → пропорция.

### Триггеры боя и паузы

**Начало боя:** урон по игроку → auto-pause → PLANNING.
TD-20.0: debug `combat.start`.

**Пауза для лута:** если не отжата — после такта.

**Наведение:** игрок сам, если `autoRetarget = false`.

### 7.7 Weapon targeting UI — клик-клик

### 7.8 Модули-визуал
`image { custom, fallback }`.

### 7.9 Кооп-пошаговый бой
2-4 игрока. Роли emerge.

### 7.10 Формула
**A + B = C.**

### 7.11 Решённые вопросы

| Вопрос | Решение |
|---|---|
| Такт | 3 сек |
| Auto-pause | После такта |
| Manual pause | Любой игрок |
| Planning | Параллельный |
| Start | «Готов». Force-continue — хост |
| Auto-continue | Лобби, дефолт OFF |
| Инициатива | Только оружие |
| Same init | Одновременно |
| Kill credit | Добившее / пропорция |
| Overkill | Не стреляет |
| Auto-target tie | Distance → ID → RNG |
| Энергия | Per-weapon |
| PowerProfile | Early 1, late per-weapon |
| Overdrive | Параметры профиля |
| Перегрев | ❌ |
| Автонаведение | Per-weapon, off |
| Ремонт в бою | Модули (TD-20.1) |
| Сетевой контракт | §7.13 |
| AI | Один AIPilot |
| RNG seed | `(turnNumber, actorId, weaponId, targetId)` |
| Инерция | TD-20.1 |

### 7.12 MVP-scope vs Post-combat

| Слой | MVP | TD-20.1+ |
|---|---|---|
| Движение | Прямая | Инерция |
| Такт | 3 сек + pause | + auto-continue |
| Планирование | Параллельный | — |
| Энергия | Реактор + ползунки | PowerProfile |
| Щит | Модуль с HP | — |
| Модули | 0 HP = off | — |
| Ремонт | Док | Регенератор, робот |
| Корпуса | Базовые | Большие |
| Артефакты | — | Поверх |
| Auto-retarget | Заглушка | Реализовано |
| Overdrive | Штраф | Эффекты |
| Коллизии | Нет | Есть |
| AiProfile | базовый | Расширенный |

### 7.13 Сетевой контракт

1. Хост-авторитет. 2. Seed RNG. 3. Resolve-then-render. 4. Скорость — хост. 5. Planning без таймаута. 6. Auto-continue OFF. 7. Manual pause. 8. Force-continue — хост. 9. Отмена — Planning. 10. Kill credit.

### 7.14 AI Profile

Один AIPilot для NPC, автобоя, бортового, reacquire.
AiProfile (JSON): aggression, accuracy, reaction_ticks, retreat_hp_percent, target_priority, weapon_preference.
Fallback: `default:npc`.

### 7.15 Порядок реализации TD-20

1. TD-20.0 ✅ (модель + CLI + GUI UX).
2. TD-20.0c.2: GUI overlay (следующее).
3. TD-20.1: Стрельба.
4. TD-20.2: Инициатива.
5. TD-20.3: Энергия.
6. TD-20.4: Повреждения.
7. TD-20.5: AI.
8. TD-20.6: Edge cases.

**MVP: ~4-5 недель.**

---

## 8. UI BLUEPRINT (TD-36)

### Решение
`ScreenBlueprint` — JSON. Один `BlueprintRenderer`.

### Что blueprint'ить
Меню, списки, формы, диалоги. Обёртки Canvas — темы, шкурки.

### Что НЕ blueprint'ить
Логика движка. Логика Canvas. Сам рендерер.

### Scope v1
4 типа секций: header, stat, list, button. 80% / 20% хардкод.

### Оценка
1-2 недели. Фаза 7.

---

## 9. MODDING PLATFORM (Фаза 5+)

**Философия:** платформа, не игра.

**Готово (~70%):** модульная архитектура, Data-driven, Blueprint/Quest/Dialogue, EventBus, save-миграции, blueprint-fallback, AI Profile, универсальные слоты, **Asset Blueprint для celestial**.

**Нужно:** Мод-API, редакторы, документация, server tools, Steam Workshop.

**Фишка blueprint'ов (4 слоя):**
1. Ты делаешь контент быстро.
2. Игра не ломается без контента.
3. Мододелы делают вместо тебя.
4. Процедурка + LLM.

---

## 10. ПИРАТСТВО + ЦЕНООБРАЗОВАНИЕ

**Пиратство = free marketing.** Не DRM. Честная цена.

| Сценарий | Цена |
|---|---|
| EA | $10-12 |
| 1.0 | $18-22 |
| Definitive | $25-30 |

**Правило:** цена = сигнал качества.

---

## 11. ТОН / СЕТТИНГ

**Серый космос** (Firefly, Expanse, KR2).

**Что работает:** у каждого своя правда, у фракции интересы, у выбора цена.
**Что плохо:** Starfield, Warhammer, морализаторство.

**Усиление:** названия баров, описания планет с лором, репутация с последствиями.

**Управление (по UX КР2):**
- ПКМ + drag — панорама.
- ЛКМ по пустому — waypoint.
- ЛКМ по планете — летит, не садится.
- Двойной ЛКМ по пустому — пауза вниз + waypoint.
- Двойной ЛКМ по планете — автопилот + авто-посадка.
- Двойной ЛКМ по кораблю — центрирование.
- Колесо — zoom.
- Space — пауза (план).
- Enter — «Готов» (план).

Цель: мышечная память игрока КР2.

---

## 12. КЛЮЧЕВЫЕ ФАЙЛЫ

    oncraft/
    ├── AI_CONTEXT.md
    ├── AGENTS.md
    ├── docs/
    │   ├── TD-4-design.md, TD-15-design.md, TD-18-design.md
    │   ├── TD-20-design.md
    │   ├── TD-21-quests-as-activities.md (legacy, до v8.0)
    │   ├── TD-21-activities-map.md (создать)
    │   ├── TD-21-activities-design.md (создать)
    │   └── TD-50-blueprint-composition.md
    │
    ├── :slices-core ← CoreSlices, WorldClock, AppConfig
    ├── :slices-content ← 13 FileXxxSource, FileActivitySource,
    │                      QuestActions, ContentProvider
    ├── :slices-registry ← 9 registry + filterDuplicates + buildContentSnapshot
    ├── :slices-domain ← engines (mission, dialogue, galaxy, quest,
    │                     reputation, combat, multiplayer)
    ├── :slices-player ← PlayerStateFactory, SettingsStore,
    │                     PlayerDialogueActionApplier
    ├── :slices-session ← SystemSession, SystemSpawner,
    │                      ModuleWeaponResolver, ActivitySlices,
    │                      PlayerItemChecker, ShipFactory
    ├── :slices-root ← RootSlices, RootSlicesFacade
    ├── :session-api ← FlightSession
    │
    ├── :activity-model ← Activity, Step, Condition, Action, Choice, Reward
    ├── :activity-engine ← ActivityEngine, ActivityEventFactory, ItemChecker
    │
    ├── :content-validator ← ContentSnapshot, ValidationIssue, ValidationReport,
    │                        Severity, FixHint, FixAction, validators,
    │                        ContentDeduplication
    │
    ├── :core ← AssetRef (org.oncraft.core.asset), AppSettings, Result, errors
    ├── :entity-model, :template-model, :item-model, :inventory-model
    ├── :quest-model, :formula, :parser-qm (legacy), :parser-qmm, :engine
    ├── :galaxy-model, :galaxy-engine, :space-model ← StarSystemResolver
    ├── :player-model, :player-engine, :mission-model, :mission-engine
    ├── :dialogue-model, :dialogue-engine
    ├── :blueprint-model, :blueprint-engine
    ├── :combat-model ← Shot, WeaponResolver, AiProfile, AIPilot
    ├── :combat-engine ← CombatEngine, CombatSession
    ├── :flight-engine, :system-state ← ShipInSpace (positionFloat)
    ├── :tick-model, :event-model (91 событие), :event-engine
    ├── :multiplayer-model, :multiplayer-engine
    ├── :save-model, :i18n, :ui-cli, :ui-desktop, :app
    │
    ├── content/
    │   ├── systems/*.json (6)
    │   ├── blueprints/*.json (11)
    │   ├── blueprints/defaults/*.json (16)
    │   ├── modules/*.json (3)
    │   ├── missions/*.json (3, legacy)
    │   ├── dialogues/*.json (2: tutorial_intro, barkeeper_greeting)
    │   ├── factions/*.json (8)
    │   ├── activities/*.json (4: smoke_test_1, bounty_pirate,
    │   │                     delivery_run, patrol_sol)
    │   ├── quests/ (legacy .qm/.qmm)
    │   ├── ai_profiles/ (6)
    │   └── assets/
    │       ├── planets/surfaces/*.png
    │       ├── facilities/*.png
    │       ├── backgrounds/galaxy.jpg
    │       ├── audio/{ui,combat,planets,music}/
    │       ├── planets/{habitable,desert,lava,clouds}.png
    │       ├── moons/luna.png
    │       ├── ships/player.png
    │       └── stars/sol.png
    │
    ├── i18n/.../messages_{en,ru}.properties
    │
    ├── ui-desktop/
    │   ├── SoundButton.kt
    │   ├── SettingsDialog.kt
    │   ├── MainMenu.kt
    │   ├── TasksScreen.kt ← единый экран заданий
    │   ├── ActivityDetailScreen.kt
    │   └── Main.kt (navigateTo, crossfade, screens)
    │
    └── saves/settings.json, saves/player.json (в .gitignore)

---

## 13. КОМАНДЫ

**GUI:**
```powershell
cd C:\Users\User\IdeaProjects\oncraft
.\gradlew.bat :ui-desktop:run
```

**CLI:**
```powershell
.\gradlew.bat :app:installDist
chcp 65001
.\app\build\install\app\bin\app.bat
```

**Быстрый цикл:**
- Код: `:app:installDist`.
- JSON: `:app:processResources :app:installDist`.
- `clean` — только после pull / build changes.

**Ожидаемо:**
```
Loaded 5 templates
Loaded 7 factions
Loaded 11 blueprints
Loaded 3 modules
Loaded 16 asset defaults
Loaded 4 missions
Loaded 1 dialogues
```

**CLI debug (бой):**
```
> enter sol
> combat.start <realShipId>     (shipId берётся из Contacts: id=courier--9345b41)
> combat.ready
> combat.resolve 5
> combat.status
```

---

## 14. ФИЛОСОФИЯ + CORE LOOP + ПОЗИЦИОНИРОВАНИЕ

### Core loop

**Час 1:** станция, контракт, простой бой, апгрейд.
**Часов 5:** 3-4 системы, репутация, серьёзный бой.
**Часов 20:** кооп, роли emerge.
**Часов 100:** большой корпус, пресеты.

**Кор:** летаешь → решаешь → дерёшься → растёшь.

### Потенциал

- 50k–500k копий при удаче.
- Ниша: KR2 + кооп-RPG + мододелы.

**Что убьёт:** не дойдёшь до релиза, бой скучный, кооп не заработает, контента не будет, tone не сработает.

**Что сделает сильной:** первый час цепляет, бой — то ради чего квесты, кооп в 2× лучше, моды через 2 недели, позиционирование конкретное.

### Философия

- **Модульность всего.**
- **Ядро прежде косметики.**
- **Маленькие шаги.** 1 TD = 1 коммит.
- **Проверка на диске.**
- **КР2-дух.**
- **Платформа, не игра.**
- **12-18 месяцев до 1.0.**
- **Играть каждые 2 недели.**
- **Серый космос.**
- **Пиратство — маркетинг.**
- **Кооп — MMO-style.** Player-owned saves.
- **Blueprint + fallback.**
- **Конструктор, не framework.**
- **Ядро — код. Обёртка — blueprint.**
- **Слоты универсальные.**
- **Миссии per-player.**
- **Solo-first.**
- **MVP прежде всего.**
- **Sol — эталон.**
- **Правило трёх.**
- **Правило можно отменить** (TD-5).
- **UI тестирует ТОЛЬКО пользователь.**
- **Float-путь для интерполяции.**
- **Stale state в pointerInput.** `rememberUpdatedState`.
- **AssetRef — универсальный, живёт в :core.** Если тип нужен нескольким модулям — в :core / :entity-model.
- **Debug-визуализация** — рисовать, убирать после теста.
- **Логи в hot path — редкие.**
- **Знаешь, что хочешь.** Vision-driven.
- **Строишь не игру — способ делать игру.**
- **Recon перед visual fix.**
- **Структурные правки — руками в IDE, не промтом.**
- **Один ход = 1 час игрового времени.**
- **Прозрачность, не shrink.**
- **Фоны по id в assets.**
- **Звук — часть ядра, не косметика.**
- **Настройки — в одном месте, используются везде.**
- **Звук: WAV для эффектов, MP3 для музыки.**
- **Crossfade через navigateTo, не screen =.**
- **Tasks в одном экране — три тега (Сюжет/История/Работа).**
- **Тестовые квесты — в quests/test/.**
- **saves/settings.json отдельно от player.json.**
- **Crossfade через navigateTo, не screen =.**
- **Tasks в одном экране — три тега (Сюжет/История/Работа).**
- **Тестовые квесты — в quests/test/.**
- **saves/settings.json отдельно от player.json.**
- **Stop-флаг и владение ресурсом — на поток, не на класс.** `@Volatile` поле + `finally { field = null }` — ловушка при перезапуске. Флаг стопа — локальная переменная; освобождение общего поля — identity-check.
- **Retaliation > targetStrategy.** Атакованный AI переключается на агрессора. Профиль выбирает цель, но не отменяет ответ на удар.

    - **Актор для async-event → suspend-mutation.** EventBus sync +
      PlayerEngine suspend — актор (Channel UNLIMITED + Mutex + coroutine).
      Не runBlocking в listener.
    - **Detekt не нужен — свой LayerRulesTest.** 80 строк vs 3 часа setup.
    - **returnTo: Screen в data class.** Не использовать currentFacilityId
      для back-навигации — из HUD он пустой.
    - **ActivityEngine — stateless.** Pending actions/rewards возвращает
      наружу. Slices применяет через PlayerEngine.
    - **Facade — партиями по 5, с датами.** Не «постепенно». Перед каждой
      партией — grep call sites.
    - **Content — только на bootstrap.** Runtime работает через registry.
      Исключение: lazy-load систем в sessionLoader.
    - **Не копировать файлы — git mv.** GigaCode при «расширить» копирует.
      Писать явно: НЕ копировать, только редактировать.
    - **Jackson: enum class, не sealed interface.** Правило проекта.
      Data class + enum работает без custom deserializer.
    - **Java 17 strictfp — default.** Арифметика + - * / exact. Опасность
      только в Math.sin/cos/atan2 (не strictfp). Решение — таблицы.
    - **Stop-флаг и владение ресурсом — на поток.** @Volatile + finally
      { field = null } — ловушка. Флаг стопа локальный, освобождение
      через identity-check.

### Что хочет пользователь

- Космический симулятор в стиле КР2.
- Полёт в системе.
- Живой мир.
- Мини-игры.
- Кооп.
- LLM — Director.
- Тон: серый космос.
- 20-30 систем.
- Платформа для мододелов.
- Цена: $15-20.

### Позиционирование

> **«Космическая RPG, где ты и до 3 друзей живёте свои истории в общем мире. У каждого свой корабль, свой прогресс, своя память. Летите вместе, разлетаетесь — никто не теряет ничего.»**

**Слоган:** *Your story. Their world. Both real.*

**Не говорить:** «открытый мир», «MMO», «реалистичная физика».
**Говорить:** «Space Rangers 2 spiritual successor», «co-op for 1-4», «grey cosmos», «player-owned saves», «modding from day 1».

---

## 15. КОМАНДА

**Ты** — техлид. Оркестрируешь AI.
**Claude** — архитектор.
**GigaCode / flash** — исполнитель. Часто ошибаются. Ты **проверяешь**.

**Стиль (обновлено):**
- **Git после каждой фичи.** `git add . && git commit -m "c.X.Y: ..."`.
- **Backup в GitHub** (Private repo).
- **Не рефакторить в момент фичи** — писать TD, делать после.
- **`saves/` — в .gitignore.** Тестовые save не в репо.

**Цель:** работающее ядро + платформа для модов.

---

*Обновлять при значительных изменениях.*
*Скидывать первым сообщением в новой сессии.*
*Версия: 2026-09-30 v8.1 (facade deleted, PlayerSlices/SessionCache/LoadableQuestSource fixed, TD-21.1 HUD tracking, TD-21.6 turn-in model/engine/slices).*

---

## 16. ЧТО НЕ ЗАБЫТЬ ЗАВТРА

**Следующая сессия: TD-21.2 (Sources PLANET + EVENT) → TD-21.3 (Actions) → Cleanup → Экономика.**

**Привычки:**
- Push после каждого TD.
- git status перед коммитом.
- Не коммитить AI_CONTEXT чаще чем раз в блок.
- **GigaCode ломает структуру при Write tool** — для multi-file правок
  ТОЛЬКО Edit, одна правка = один diff + СТОП.
- **1 UX-флоу = 1 заход.** Не дробить на баг-фиксы.
- **Race condition:** для любых мутаций PlayerState читать
  `playerEngine.current()` (live), а не snapshot `player`. Урок TD-52 Ф2c.
- LayerRulesTest — защита от регрессий слоёв.
- **После правок sealed interface / enum — обязательно
  `clean :ui-desktop:compileKotlin`** перед push. Gradle-кэш
  маскирует латентные compile-break'и (урок TD-21.6-e → f).
- **Проверка `git status --short` перед каждой большой правкой** —
  убедиться, что нет чужих unstaged файлов (`.gigaide/`, `screenshot*.png`).
  Урок: в `.gitignore` попали только в v8.8.

**Осторожно:**
- KDoc с кириллицей в PowerShell — кракозябры. Норм.
- runBlocking в slices — временное.
- LayerRulesTest не проверяет .gradle.kts.
- Kotlin daemon иногда падает с DirectoryNotEmptyException (Windows temp) —
  fallback компилирует. Не критично.
- **`readPlayerState()` после мутаций PlayerState:** если мутируешь
  через `playerEngine.addX` и потом `restore(snapshot)` — читай state
  заново, иначе snapshot затрёт изменения (урок reward-fix).

**TD-52 оставшиеся фазы:**
- ~~Ф2d (drag-and-drop)~~ — закрыто v8.6.
- ~~Ф2d-hover~~ — закрыто v8.7.
- ~~Ф3 (unlock)~~ — закрыто v8.5.

### 17.14 Activity UX — Skyrim-style

- **Source:** NPC / планета / триггер / доска выдаёт Activity.
  STATION ✅, DIALOGUE ✅, PLANET ❌, EVENT ❌.
- **HUD:** tracked activities с прогрессом.
- **Отмена:** abandon ✅.
- **Tracking:** ActiveActivity.tracked (несколько одновременно).
- **Приоритет:** сортировка tracked первыми, потом по startedAtTick.
- **Вдохновение:** Skyrim (журнал + HUD-компас).
- **Отличие:** можно отменить, track несколько.

### 17.15 Состояние на 2026-09-30 (v8.1)

**Модулей:** 