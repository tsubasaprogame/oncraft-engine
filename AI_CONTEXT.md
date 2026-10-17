OnCraft — AI Context (2026-10-17, v12.0)
Скидывать первым сообщением в новой сессии.
Обновлён: TD-78 (NPC AI v1) ЗАКРЫТО. TD-79 (live traffic: moons + hangars) ЗАКРЫТО. TD-80 (reputation 3a→3e-4 witness system) ЗАКРЫТО. TD-81 (NPC Utility AI + landing zone) ЗАКРЫТО. Flee→JumpTo через rescue-td81-transit (9e5011f). TD-83 (persistence InstanceRegistry + UI save/load) ЗАКРЫТО. TD-85 (takeoff spawn radius, landing zone fix) частично. TD-86 (pirate convergence) ЗАКРЫТО (reservation). TD-86b: пираты в Sol никого не ловят — нужна диагностика. TD-22b (Locator: interactionRadius) ЗАКРЫТО. TD-22a (Scanner: scannerPercent) ЗАКРЫТО. TD-82 (flight physics) ЗАКРЫТО. TD-22-engine-feel ЗАКРЫТО. TD-22-engine-visual ЗАКРЫТО. TD-22-hull-visual ✅ ЗАКРЫТО. TD-22-hull-slots ✅ ЗАКРЫТО. TD-22-module-mass ✅ ЗАКРЫТО. TD-22c (Cargo Grabber: spawn + pull + pickup UI) ✅ ЗАКРЫТО (4 фазы).
Git rescue 2026-10-12: восстановлены 5 TD из worktree/branches/unreachable. Все worktrees удалены. Push после каждого TD — обязательно.
Cleanup 2026-10-13: удалены stray CLI logs, tutorial_intro удалён, panelHighlighted fix (a168ae7), HP HUD fix (62da9af), 5 устаревших багов вычищены, #4 Mission accept → TD-110.
Следующее: TD-22-engine-visual → TD-22-hull-visual ✅ ЗАКРЫТО (ace71a5). TD-22-hull-slots → ✅ ЗАКРЫТО. TD-22-module-mass → ✅ ЗАКРЫТО (884537f).

TL;DR
Проект: OnCraft — космическая RPG в духе Space Rangers 2 + LLM + кооп.

Путь: C:\Users\User\IdeaProjects\oncraft

Стек: Kotlin 2.1.20, JVM 17, Gradle 8.13, Jackson 2.18, JLine 3.29, Compose Desktop 1.7.3

Терминал: PowerShell 5.1, UTF-8 через chcp 65001

Состояние: 72 модуля (+ world-model, world-engine, reputation-model, reputation-engine, ship-model, stat-model, stat-engine, social-model, social-engine, activity-model, activity-engine), 94+ события. Демка играбельна. TD-78..TD-83 закрыты. Reputation system работает end-to-end. TD-22 Ф2.1-Ф2.3 закрыты; Ф2.4 pending. TD-86 закрыт, TD-86b: пираты в Sol никого не ловят. TD-22b (Locator interactionRadius) закрыт, TD-22a (Scanner scannerPercent) закрыт. TD-22-module-mass ✅. TD-22c ✅ (4 фазы). TD-116..TD-128 ✅. Фаза 2 завершена.

Фазы: 0 ✅, 1 ✅, 2 ✅, 3 ✅ (бой работает), 4 ✅ (Activities E2E), TD-22 Ф2.1-Ф2.3 ✅, Ф2.4 pending, TD-22-quest-corelib ✅, TD-78..TD-83 ✅, cleanup dead code ✅, TD-22-module-mass ✅, TD-22c ✅ (4 фазы: data model + spawn on kill + pull loop + UI render/pickup menu), TD-116 ✅, TD-117 ✅, TD-118 ✅, TD-119 ✅, TD-120 ✅, TD-121 ✅, TD-122 ✅, TD-123 ✅, TD-124 ✅, TD-125 ✅.

Закрыто: TD-1b, TD-1c, TD-2, TD-3, TD-6a, TD-6c, TD-8 (95%), TD-15, TD-16, TD-18, TD-19, TD-20.0a/b/c.1/d/e/g/h, TD-20.1 MVP, TD-21 MVP, TD-21.1, TD-21.2, TD-21.6-d/e/f, TD-22 Ф1, TD-22 Ф2.1-Ф2.3, TD-27, TD-29, TD-30, TD-31, TD-52 полностью, TD-63 шаг 5, TD-64, TD-65 шаги 1-4, TD-66, TD-67, TD-70, TD-72, TD-73 шаги 1-4, TD-74 швы 1-3, TD-75, TD-78, TD-79, TD-80, TD-81, TD-83, TD-82, TD-22-engine-feel, TD-22-engine-visual, TD-22-hull-visual, TD-22-hull-slots, TD-22-module-mass, календарь, старт с паузы, live HUD time, TD-22-quest-corelib, TD-22c (Cargo Grabber: LootDrop, spawn on kill, pull loop, pickup UI), TD-116 (social-model: 10 файлов, 24 теста), TD-117 (stat-model + stat-engine), TD-118 (Activity.statConfigId/socialConfigId/sleepOptions/bidSpec/maxSleepDebt, 2 новых типа), TD-119 (SocialSessionOrchestrator), TD-120 (LogEntry + QuestLogBuilder), TD-121 (QuestLogPanel), TD-122 (QuestLogPanel integrated), TD-123 (STAT_ACTION engine: d20 roll * multiplier → questStats), TD-124 (FinaleResult + FinaleResolver: 7 типов финалов), TD-125 (finale UI в QuestActivityScreen).

Отменено: TD-5 (@JsonCreator — правило было неверным).

Три слоя: алгоритм (код) / профиль (data) / контент (data). См. §2.0.

Ядро проекта: модульность всего. Любой элемент — blueprint. Собери что хочешь быстро.

Позиционирование: «Space Rangers 2 + кооп». Не MMO. Платформа, не игра.

Особенность: flash-модель ошибается → проверять Get-Content. UI тестирует ТОЛЬКО пользователь. GigaCode Edit tool ломает большие .kt с кириллицей — файлы >500 строк править руками в IDE.

mp3spi ломает WAV — обход через фильтр SPI (AudioEngine.loadStream).

КРИТИЧНО (после git rescue 2026-10-12):
- Один worktree = main. GigaCode worktree — ЗАПРЕЩЕНО.
- Push после каждого TD. main ahead > 5 коммитов — красный флаг.
- Cherry-pick по одному. Recon перед cherry-pick из отставшей ветки.
- Конфликты — только IntelliJ. Никогда PowerShell.

1. ЧТО РАБОТАЕТ
Ядро: квесты (.qm/.qmm), формулы, i18n EN+RU, галактика (6 систем), NPC, blueprint'ы (11), миссии (4), диалоги, player state, save/load (format v1), EventBus (93+ типов).

Орбиты и луны: детерминированы от tick, positionAt(tick), positionAtFloat(tick), landing end-to-end, breadcrumb с луной.

Flight: векторный автопилот, lead pursuit (Float), render interpolation, canLand + проверка дистанции, safeSpeed. TD-82 открыт — ревизия autopilot.

Tick/FPS (TD-15 ✅):
- TickConfig (30 Hz logic / 60 FPS render).
- TickAccumulator — чистая функция step(gameSpeed).
- PausePolicy enum в :tick-model.
- HUD: кнопки скорости + Pause/Resume.

Content validation (TD-18 100% ✅):
- Модуль :content-validator.
- ContentSnapshot, ValidationIssue, ValidationReport, Severity, FixHint, FixAction.
- Валидаторы: MissionValidator, BlueprintValidator, FactionValidator, DuplicateIdValidator, DialogueValidator.
- Интеграция в :slices-registry (buildContentSnapshot + runValidators): fail-safe, skip битого, ERROR-only + top-20 warnings в stderr.
- PlayerState.brokenRefs — save не вайпается, только помечается.
- ContentDeduplication.kt — public filterDuplicates в :content-validator.

Единая модель (TD-4 95% ✅):
- Модуль :space-model — единая модель системы.
- StarSystem, Planet, Moon, CelestialBody, Orbit, GridNavigator, JumpPoint, StationLocation, AsteroidField, Facility, PlanetType, GalaxyCoordinates.
- :grid-model удалён.
- 6 систем пересобраны (единый JSON): Sol, Alpha Centauri, Sirius, Tau Ceti, Ironhold, Blackwater.

Корабли и модули (TD-8, TD-19, TD-22 Ф1):
- Slot + SlotType в :entity-model.
- SlotType расширен до 12 типов: WEAPON, SHIELD, ENGINE, REACTOR, CARGO, SPECIAL, HULL, SHIELD_SPECIAL, FUEL, SCANNER, LOCATOR, UTILITY.
- ShipBlueprint: maxSlots, slots, baseMass, holdCapacity, image.
- ShipInstance: slots, installedModules, slotAt(index), takeDamage (with reduction).
- ModuleBlueprint: id, name, type, tier, hp, energyCost, stats, image, basePrice, weaponSpec.
- WeaponSpec: damage, range, fireRate, projectileSpeed, initiative, critSystemBias, autoRetarget, overdriveEffect.
- ModuleRegistry + FileModuleSource (content/modules/).
- PlayerState.Active: ships, activeShipId, legacy ship, computed activeShip.
- 33 модуля в content/modules/. Все 33 модуля работают, включая Cargo Grabber (mk1/mk2/mk3: grabRadius + pullSpeed, pull loop, RMB pickup).

TD-22 Ф1 — эффекты модулей:
- Shield reduction: afterReduction = (amount * (100 - reductionPct) / 100).coerceAtLeast(1). reductionPct = stats["damageReduction"].
- ЗАТУХАНИЕ щитов: Σ v_i × 0.5^(i-1), v_i отсортированы по убыванию. Пример: mk3+mk2+mk1 = 15+10·0.5+5·0.25 = 21.25%.
- Engine: +speed (mk1/2/3 = +1/+2/+4).
- Fuel tank: +maxFuel (+10/+20/+40).
- Hull: +maxHullHp (+50/+100/+180) + +cargo (правило «100 hull = 100 тонн»).
- Repair droid: repairRate (2/3/5 hull/ход) в CombatEngine.tick.
- Scanner (6/11/16%) ✅ core (field + recompute + canScan), 🟡 UI отложен до TD-22-npc-modules.

ShipStatsRecomputer (:slices-session):
- Чистая функция: ship + newSlots + modules + baseTemplate → newShip.
- Base values из ShipTemplate (starter_ship), не из ship.
- cargoCapacity = newMaxHull.
- hullHp / shieldHp НЕ лечим — только coerceAtMost.

Items loader:
- FileItemSource — читает content/items/*.json (directory scan).
- Items грузятся в TemplateRegistry. Loaded 17 templates (5 starter + 12 items).

Hex labels в ShipScreen:
- Аббревиатуры: shield_special→ABL, shield→SHD, laser→LAS, missile→MSL, engine→ENG, fuel→FUEL, hull→HUL, scanner→SCN, locator→LOC, repair→DRN, cargo→GRB.
- Tier из _mkN суффикса. Белый bold text через rememberTextMeasurer + drawText в Canvas.

Market infra (TD-22 Ф2.1-Ф2.3):
- :market-model: Market, MarketTab, MarketOffer, MarketKind (MODULE/ITEM), MarketSource.
- :market-engine: MarketEngine stateless — buy/sell, BuyResult/SellResult sealed.
- sellMultiplier = 0.5f.
- FileMarketSource в :slices-content — content/markets/*.json.
- RegistrySlices.market: Map<facilityId, Market>.
- Loaded 1 market (earth_market.json).
- UI магазина — Ф2.4 pending.

Asset-fallback (TD-8.1):
- AssetRef в :core.
- AssetRegistry (:blueprint-engine): resolve + resolvePath.
- content/blueprints/defaults/*.json — 16 файлов.
- Fallback chain: custom → standard → default[type] → null (drawCircle).

Плавность и Float-путь:
- positionAtFloat, positionOfMoonFloat, ShipInSpace.positionFloat.
- CameraState.resolveCenter(Pair<Float,Float>?), worldToScreenFloat.
- RenderState.interpolateShipFloat, interpolateCelestial, currentAlpha().
- FlightEngine.autopilotTick: Float-цель, deadzone 2.0, overshoot, maxTurnRate PI/16.

Combat:
- :combat-model: CombatState, CombatPhase, CombatPlan.
- :combat-engine: CombatEngine.
- CLI debug-команды: combat.start/waypoint/ready/resolve/status/end.

Slices architecture (TD-6c):
- 7 slices: :slices-core, :slices-content, :slices-registry, :slices-domain, :slices-player, :slices-session, :slices-root.
- :session-api — тонкий модуль контрактов.
- RootSlices.bootstrap(args) — единственная точка входа.
- RootSlicesFacade — временный API-слой, удалять партиями по 5 свойств.
- LayerRulesTest — 5 тестов.

Activities (TD-21):
- :activity-model, :activity-engine, FileActivitySource, ActivityRegistry, ActivitySlices.
- 6 activity JSON: smoke_test_1, bounty_pirate, delivery_run, patrol_sol, planet_mars_survey (PLANET), avenger_contract (EVENT).
- TasksScreen + ActivityDetailScreen.
- 6 condition-types: TALK_TO, KILL, VISIT, WAIT, DELIVER, CHOICE.
- Sources: STATION ✅, DIALOGUE ✅, PLANET ✅, EVENT ✅.
- HUD tracking: ◉ prefix, toggle, sorted by startedAtTick.
- Turn-in flow: Activity.returnToGiver/turnInDialogueId/turnInFacilityId; readyToTurnIn.
- Hub-диалоги: Facility.hubDialogueId/hubNpcId; DialogueAction.StartActivity/CompleteActivity; auto-open.
- EVENT matcher: shooterId == playerId + eventFactionId.

Quest-corelib (TD-22-quest-corelib):
- CHOICE в Activity + Choice.onComplete (SET_FLAG для author-line)
- Step.day + Step.sceneText + Activity.authorLines + customerLines + compilerLines
- ActiveActivity.questMode + questStats (Map<String,Int>)
- PlayerState.flags + withFlag/withoutFlag/hasFlag
- AuthorLineResolver: fallback d.day.mode.flag → d.day.mode → d.day.flag → d.day.default → d.day
- extractFlag сканирует предыдущие дни (author комментирует прошлый выбор)
- CustomerLineResolver: extractContext (не-моральные флаги, day-1 downTo 1) + 3-key resolve
- CompilerLineResolver: 1 реплика из пула, день 3-4, детерминированно по playerId.hashCode()
- Три голоса: [author] серый #78909C, [customer] бирюзовый #80CBC4, [compiler] фиолетовый #7E57C2
- ROLL_QUEST_MODE: Random(1..21), save-guard questMode != null → continue
- Per-finale rewards через Choice.onComplete: submit(+500cr,+15devs), refuse(+100cr,-5devs), desert(-10devs)
- corelib.json — 5 дней, 12 steps, 3 финала, end-to-end
- ActivityDetailScreen: скрыты будущие шаги (isDone || isCurrent), debug-список внизу

ShipScreen (TD-52):
- Screen.Ship + кнопка 🛸 в HUD.
- Hex-canvas + inventory panel + click-select + unlock + DnD.
- HexGeometry.kt в :core — flat-top axial.
- Slot.size, locked, unlockCost, moduleInstanceId.
- Double-click auto-install.
- Hex labels.

Events (~93):
- Activity (6), UI (5), Movement (9), Combat (10+), Market (5+), Ship (5), Inventory (1), Dialogue (4), NPC (3), World (5+).
- Добавлены TD-80: WeaponFiredEvent (systemId), ProjectileHitEvent (systemId), ShipKilledEvent (systemId), TradeCompletedEvent, BetrayalEvent.
- Публикуются: SystemJumpedEvent, PlanetLanded/TookOffEvent, FacilityEntered/LeftEvent, ShipKilledEvent, DialogueCompletedEvent, Activity*Event.

Combat AI (TD-20.5 + TD-20.8):
- AiProfile в :combat-model — id, aggression, targetStrategy, lowHpBehavior, evasionWeight, focusFireWeight, distanceWeight, retreatHpThreshold.
- AiProfileRegistry + FileAiProfileSource — 6 профилей.
- Faction.aiProfile → профиль.
- FactionRegistry.isHostile(a, b) — односторонняя вражда (a.hostileTo.contains(b) || b.hostileTo.contains(a)).
- AIPilot.fillPlan — aggression, lead pursuit, retaliation.
- CombatState.lastAttackers.
- Per-ship speed: FlightEngine.effectiveMaxSpeed(ship).
- Транзит NPC: InTransit в InstanceRegistry.

NPC AI (TD-78, TD-81):
- NpcBrain + Utility AI (Consideration pattern).
- NpcContext, Consideration, RoleWeights.
- Consideration'ы: Pursue, Patrol, Trade, Flee.
- NpcRole: PIRATE, TRADER, PATROL, CIVILIAN, ALLY.
- NpcGoal sealed: WaitAt, TravelTo, JumpTo, WaitInHangar, Idle.
- Детерминированный tie-break: lowest ordinal.
- Retaliation > targetStrategy.
- Flee → JumpTo при dist < JUMP_PREFER_RADIUS (rescue-td81-transit, 9e5011f).
- TD-86: ✅ ЗАКРЫТО (b638b25..1e74dc5). Reservation: reservedBy + reservationExpiresTick в NpcState, acquire/release в NpcBehavior.update при смене goal, read-фильтр в PursueConsideration. Тесты: ReservationTest.kt (4). Playtest: convergence не воспроизвелась естественно — покрыта юнит-тестами.
- UI обновления: TD-79a (traders target moons), TD-79b (hangars + Land/Takeoff cycle + NPC animation).

Live traffic (TD-79):
- NPC в InTransit, JumpTo, Land, Takeoff phases.
- Hangar pool: HangarObject ids.
- Takeoff spawn: TAKEOFF_SPAWN_RADIUS = 15 (TD-85).
- Landing zone: LANDING_ZONE_RADIUS = 80 (TD-81).
- Save/load NPC state через world-model (PersistentInstance).

Reputation system (TD-80, все фазы):
- :reputation-model: ReputationContext (currentReputation, currentTick, playerId, playerFactionId, witnesses, shooterFaction, targetFaction), WitnessRef, ReputationDelta, ReputationRule.
- :reputation-engine: ReputationEngine, ReputationRuleRegistry.
- Правила: WeaponFiredRule (no-op), ProjectileHitRule (-2), ShipKilledRule (-25), TradeWitnessRule (+1), BetrayalRule (-30).
- :world-engine: InstanceRegistry — PersistentInstance (overrides, location, factionOpinions), save/load через InstanceSaveSection.
- ReputationEngineAdapter (:slices-session): EventBus → ReputationEngine → InstanceRegistry. Подписки в init (не извне).
- Witness resolution: только NPC в той же системе.
- PlayerState.reputation (игрок → фракция) ≠ factionOpinions (NPC → игрок). Разные матрицы.
- Betrayal: WeaponFiredEvent с attacker.faction == target.faction → публикует BetrayalEvent → BetrayalRule -30.
- 3e-4+ — HelpInCombatEvent отложен до NPC↔NPC ally combat.

Persistence (TD-83):
- InstanceSaveSection: serialize() → List<PersistentInstance> (Jackson @JsonTypeInfo для sealed).
- SaveRegistry sectionId = "instances".
- InstanceRegistry.load(savedInstances) — восстановление.
- QuestCli.handleLoad() → instanceRestoreHook.
- ui-desktop MainMenu: Save/Load кнопки (single slot "slot1", MVP).
- SessionSlices.load(): параметр savedInstances.
- Session cache clearing on load (fix divergence SystemState.ships vs InstanceRegistry).

NPC AI файлы:
- NpcBrain.kt, NpcContext.kt, Consideration.kt, RoleWeights.kt.
- Consideration'ы в combat-model/ai/: PursueConsideration, PatrolConsideration, TradeConsideration, FleeConsideration.
- NpcNavigator.kt, NpcAiMath.kt.

GUI UX:
- SystemMapView: камера следует за игроком.
- Zoom 0.3x..30x, pointScale 0.5x..30x.
- ПКМ+drag панорама. ЛКМ click waypoint. Double-ЛКМ автопосадка.
- pointerInput через rememberUpdatedState.

Визуал:
- Спрайты планет/лун/звёзд через assetRegistry.resolvePath.
- Облака на HABITABLE.
- Спрайт корабля игрока: ships/player.png, поворот по velocity.
- Фон: backgrounds/galaxy.jpg, параллакс 0.6.
- NPC sprites (TD-20.9 — открыт).

Combat GUI:
- HUD overlay: badge фазы, Start Combat, READY, STOP, Auto-continue.
- Space-abort: AWT KeyListener.
- Target: клик по врагу (hit-test radius 25).
- Waypoint: клик по пустому; двойной по планете/луне.
- Path preview: симуляция автопилота 1200 тиков.
- HP bar цели: маленький Box.
- Auto-continue: глобальный чекбокс.

Стрельба TD-20.1 (MVP):
- WeaponResolver + ModuleWeaponResolver.
- CombatEngine.resolveFire — на первом тике RESOLVING.
- Сортировка по initiative desc, shooterId.
- 1 боевой ход = 1 час игрового времени.

Игровое время: GameTime.SECONDS_PER_HOUR = 3600L. HUD: ⏱ + кнопка +1h.

Turn-based (TD-63 шаг 5 ЗАКРЫТО):
- Единый цикл PLANNING→RESOLVING→PLANNING.
- WorldPhase, startTurn, tryAutoContinueTurn.
- CombatSession слит в SystemSession.
- UI (TD-64): одна кнопка Ход/Прервать.

Управление в космосе (TD-65 шаги 1-4):
- Центрирование камеры, клавиши C/H/X/Z/F, кнопки «Центр» в HUD.
- Hover-тултипы, 200мс, переворот у краёв.
- RMB-меню, удержание 250мс / порог панорамы 8px.
- Часть 2 (панель пушек §3) — pending.

RMB-сектора (TD-66, TD-67, TD-72):
- «Отмена waypoint» — clearAutopilot через :session-api.
- «Атаковать» — только target, без автозапуска боя.
- Station добавлен в CelestialHit.

Аудио (TD-audio):
- :audio-engine, AudioEngine (object).
- Эффекты WAV через Clip, пул 6 клипов.
- Музыка MP3 через mp3spi + SourceDataLine.
- 5 категорий громкости: master/musicSpace/musicPlanet/ui/combat.
- Stop-флаг per-thread. applyVolumesLive().

Settings:
- AppSettings в :core, SettingsStore в :slices-player, saves/settings.json отдельно от player.json.
- Язык из appSettings.language при старте.

MainMenu:
- Фон галактики с ken-burns.
- Кнопки: New Game / Continue / Settings / Exit.
- Save/Load (TD-83, MVP, single slot).

Crossfade переходов: navigateTo(target) в Main.kt, двухфазный fade.
SoundButton: звук клика + hover scale 1.04.

TasksScreen: Сюжет / История / Работа / AVAILABLE. Mission.lore: Boolean.

Hit-test celestial: radius from radius. Приоритет луна → планета. Ambient fallback.

UI-архитектура (TD-73, TD-74):
- Main.kt 2253→1835 (TD-73 шаги 1-4).
- SystemMapView 1723→1160 (TD-74 швы 2, частично).
- AssetResolver — единая точка спрайтов (TD-74 шов 1).
- 32 поля состояния в 4 класса: SystemViewState, NavigationState, QuestDialogueState, AppShellState (TD-74 шов 3).
- ОСТАЛОСЬ: Canvas — планеты/луны/корабли/эффекты (~600 строк) — TD-76.

2. КЛЮЧЕВЫЕ АРХИТЕКТУРНЫЕ РЕШЕНИЯ
2.0 Определение проекта и три слоя
Модульность всего. Редактируемый UI поверх. Собери что хочешь быстро.

Слой	Что	Кто меняет
Алгоритм	Как работает	Только я (код)
Профиль	Параметры	Моддер / я (JSON)
Контент	Кто есть кто	Моддер / я (JSON)

Правило: поведение — код. Параметры поведения — профиль. Объекты — контент.

Слоты — универсальный механизм. { type, index, position, locked, unlockCost? }, maxSlots.

Каждый элемент — blueprint. Fallback chain: custom → standard → default[type] → crash/null.

Граница: ядро (код) — обёртка (blueprint). Правило трёх: паттерн появился 3 раза → data-driven.

2.1 Мини-полигон: Sol + 3-4 системы
Sol — vertical slice. Эталон для мододелов. Мини-полигон (4 системы): Sol, Alpha Centauri, Sirius, Ironhold.

2.x Blueprint taxonomy
Content blueprint (Ship/Module/Weapon/SystemBlueprint, AiProfile). Immutable.
Asset blueprint (AssetRef { custom, fallback }).
UI blueprint (ScreenBlueprint).
Blueprint stateless. Save stateful. Template ≠ instance.

2.y :content-validator
L1 startup: skip битого, warning. L4 save: brokenRefs. Никогда не вайпать save.

2.z :space-model
Единый JSON на систему. Coordinates (Int) внутрисистемные. GalaxyCoordinates (Double) межсистемные.

2.aa Asset Blueprint (TD-20.0h)
AssetRef живёт в :core. Typealias в :blueprint-model для обратной совместимости.
AssetRegistry: resolve (crash) + resolvePath (null-safe). Загружается через FileAssetDefaultsSource.
jvmArgs: -Doncraft.assets.dir, -Doncraft.assetDefaults.dir.

2.bb :world-model + :world-engine (TD-78, TD-83)
PersistentInstance: instanceId, kind, factionId, overrides (JsonNode), location (InstanceLocation: InSystem/InHangar/InTransit), isAlive, factionOpinions.
InstanceRegistry: add, get, all, load(savedInstances), remove, updateState.
Save через InstanceSaveSection (sectionId = "instances").
SystemId resolver через sessionCache.currentSystemId().

2.cc :reputation-model + :reputation-engine (TD-80)
ReputationContext: currentReputation, currentTick, playerId, playerFactionId, witnesses, shooterFaction, targetFaction.
ReputationRule: id, appliesTo(event), computeDelta(event, context) → ReputationDelta.
WitnessRef: instanceId, factionId.
ReputationEngineAdapter: EventBus → ReputationEngine → InstanceRegistry.
Witness resolution: NPC той же системы, кроме attacker/victim.

3. ПРАВИЛА ПРОЕКТА
Сериализация:
- @JsonCreator + @JsonProperty рекомендованы. Для private constructor — обязательны.
- Сетевая совместимость: новое поле → default value; удаление → migration; новое enum → только в конец; Nullable — явный ?; FAIL_ON_UNKNOWN_PROPERTIES = false.
- @get:JsonIgnore на computed getters.

Общие:
- Только ASCII в CLI и properties.
- Плейсхолдеры {0}.
- Иммутабельные состояния.
- Имена тестов — буквы/цифры/подчёркивания. `:` и `.` в backticks ЗАПРЕЩЕНЫ JVM bytecode.
- 1 баг = 1 коммит. Design note перед сложным TD. Recon перед сложным шагом.

Аудио: WAV для эффектов (16-bit PCM 44100 stereo), MP3 для музыки (320kbps). mp3spi-фильтр SPI.

UI: SoundButton вместо Button. navigateTo вместо screen=. i18n ключи.

Структурные правки — руками в IDE. GigaCode ломает {} при удалении блоков.

Recon перед visual fix. Смотреть RenderState и capturePrev/markTick.

Инструменты:
- Git / Properties:
  - messages_en.properties и messages_ru.properties — CRLF в git-блobe. НЕ доверять метрикам lf/cr из рабочего дерева — сравнивать с git-блobом (git cat-file -p).
  - Правки в этих файлах — ТОЛЬКО руками в IntelliJ.
  - messages_ru.properties: escaped-unicode (\uXXXX), не живая кириллица.
  - GigaCode может сохранять файлы в LF, репозиторий в CRLF. Фантомный diff всего файла → git add --renormalize или .gitattributes.
  - AI_CONTEXT.md — CRLF, при ручной правке не менять.
- Integrity baseline (v9.0): Main.kt NUL=0 / non-ASCII ~2905 cp. SystemMapView.kt NUL=0 / ~1882 cp. GameTime.kt NUL=0 / ~205 cp / ~415 b. PlayerHud.kt NUL=0 / ~74 cp / ~153 b.
- НЕ использовать PowerShell для .properties / JSON / .kt / .md.
- Быстрый цикл: :app:installDist (код), :app:processResources :app:installDist (JSON). clean + --rerun-tasks только после pull. :app:run НЕ работает для CLI. :ui-desktop:run из корня.
- GigaCode / flash галлюцинируют — всегда проверять.
- НЕ трогать messages_*.properties.
- В KDoc НЕ использовать /*.
- Логи в hot path — редкие счётчики (раз в 100ms).

Архитектурные инварианты:
- Не хардкодить tick rate.
- Не путать логику и визуал.
- Не выдумывать механики.
- Не blueprint'ить логику Canvas.
- Ядро — код. Обёртка — blueprint.
- Float-путь для интерполяции — обязательно.
- AssetRef — универсальный, живёт в :core.
- Blueprint stateless. Миссии stateful.

Кооп-инварианты:
- Не считать бой на клиентах. Не делать автоматических таймаутов.
- Мир физический — единый, хоста. Миссии per-player.
- Planning: все жмут «Готов».
- Action (TD-113) — сетевой контракт для коопа. Клиент → хост → dispatch.

Продуктовые: Не $5. Не DRM. Не ломать tone. Не начинать кооп до боя. Solo-first.

3.x GIT RESCUE 2026-10-12 (урок сессии)
Симптом: правки "улетали в трубу". Много багов подряд.

Причины:
- GigaCode создавал worktrees (.gigacode_vsc/worktrees/*) и коммитил туда.
- В main этих коммитов не было видно.
- Push не делался 64 коммита → origin отставал на неделю.
- 7 локальных веток (td-63-worldphase, td-79a-moons, td-79b-hangars, better-fennel, chestnut-apricot, rune-whale, experiment/td-81-transit).
- 18 unreachable коммитов — часть реально потерянной работы.

Восстановлено:
- TD-80/3e-1..3e-4 witness reputation (projectile, ship kill, trade, betrayal) — rescue-td80-3e.
- TD-83 persistence InstanceRegistry (5 коммитов) — better-fennel.
- ccbfde4: FactionRegistryTest + corsairs.json fix — unreachable.

Исправлено по ходу:
- TradeRule: main-версия восстановлена, witness-версия → новый TradeWitnessRule.
- SessionSlices.systemIdResolver = { null } → sessionCache.currentSystemId().
- WeaponFiredRuleTest: 6 имён с `:` → безопасные.
- MarketSlicesTradeEventTest: TradeEvent → TradeCompletedEvent.
- BetrayalRule: dead code `faction == null` убран (warning безвредный).
- ReputationEngineAdapterTest: TradeRule → TradeWitnessRule.

ПРАВИЛА (навсегда):
1. Один worktree = main. GigaCode worktree — ЗАПРЕЩЕНО.
2. Push после каждого TD. main ahead > 5 коммитов — красный флаг.
3. Cherry-pick — по одному. Никогда батчем.
4. Cherry-pick из отставшей ветки: recon (git show --stat, git merge-base) ОБЯЗАТЕЛЬНО.
5. Конфликты — только IntelliJ. Никогда PowerShell (кириллица бьётся).
6. git add -A — проверять git status --short (untracked логи захватывает).
7. Никогда git gc при unreachable / свежем reflog.
8. Никогда не удалять ветку, пока содержимое не в main.
9. git worktree list — раз в неделю.
10. .gigacode_vsc/ в .gitignore (добавлено).

4. ТЕХНИЧЕСКИЕ ДОЛГИ
✅ ЗАКРЫТО
TD-1b, TD-1c, TD-2, TD-3, TD-6a, TD-6c, TD-8 (95%), TD-15, TD-16, TD-18, TD-19, TD-20.0a/b/c.1/d/e/g/h, TD-20.1 MVP, TD-21 MVP, TD-21.1, TD-21.2, TD-21.6-d/e/f, TD-22 Ф1, TD-22 Ф2.1-Ф2.3, TD-27, TD-29, TD-30, TD-31, TD-52 полностью, TD-63 шаг 5, TD-64, TD-65 шаги 1-4, TD-66, TD-67, TD-70, TD-72, TD-73 шаги 1-4, TD-74 швы 1-3, TD-75, TD-78, TD-79, TD-80, TD-81, TD-83, календарь 8000-01-01, старт с паузы, live HUD time.

История версий:
- v6.0: music race fix, language jump fix, audio volumes split, hit-test by radius + moon priority, ambient fallback.
- v6.1: TD-20.5, TD-20.8, player faction + NPE fix.
- v7.0 (2026-09-29): TD-6c, TD-21 MVP, +73 события, миграция 3 missions → Activities, Fix navigation, Fix save persistence, LayerRulesTest.
- v8.0 (2026-09-30): ContentValidator regression return, ShipKilledEvent + DialogueCompletedEvent, barkeeper_greeting.json, 6 condition-types.
- v8.2 (2026-10-01): TD-21.6-e (hub-диалоги + auto-open).
- v8.3-v8.8 (2026-10-02/03): TD-52 Ф1-Ф2d-ext + double-click.
- v8.9 (2026-10-03): TD-21.2 Sources PLANET + EVENT.
- v8.10 (2026-10-03): TD-52-ext-fix.
- v8.11 (2026-10-03): EVENT matcher fix (shooterId + eventFactionId). Audit-pass.
- v8.12 (2026-10-04): TD-22 Ф1 полностью, Ф1.14 race-fix, Ф2.1-Ф2.3 market infra.
- v8.15 (2026-10-06): TD-63 шаг 5 (слияние боя), TD-64 (UI cleanup), TD-65 шаги 1-4 (управление в космосе), TD-74 швы 1-3 (UI-архитектура).
- v8.18 (2026-10-07): UI рефакторинг Main.kt 2253→1835, SystemMapView 1723→1160.
- v9.0 (2026-10-12): TD-78 (NPC AI v1), TD-79 (live traffic), TD-80 (reputation 3a→3e-4 witness system), TD-81 (NPC Utility AI + landing zone), TD-83 (persistence InstanceRegistry + UI save/load CLI+desktop), TD-85 (takeoff spawn radius, landing zone fix), git rescue.
- v9.1 (2026-10-13): Flee→JumpTo при dist < JUMP_PREFER_RADIUS (rescue-td81-transit, 9e5011f), AI_CONTEXT cleanup, TD-113 action registry, TD-115 session/render cleanup.
- v9.2 (2026-10-13): TD-86 closed (reservation), TD-86b noted (pirates in Sol not catching anyone).
- v9.3 (2026-10-14): TD-22b closed (Locator: interactionRadius = 0 + Σ vᵢ×0.5ⁱ, canInteract in SystemSession).
- v9.4 (2026-10-14): TD-22a closed (Scanner: scannerPercent = 0 + Σ vᵢ×0.5ⁱ, canScan in SystemSession).
- v9.5 (2026-10-14): TD-22a core ✅ / 🟡 UI deferred to npc-modules, TD-22-npc-modules added, scanner_mk3 16 fix.
- v9.6 (2026-10-14): TD-22-npc-modules closed, TD-22-add-reactor-cargo added, JSON edit rule, locator description fix.
- v9.7 (2026-10-14): TD-22a/b closed, TD-22a-ui-fix added, TD-22-starter-ship-cleanup added.
- v9.8 (2026-10-14): TD-22a closed (x/y hex coords in NPC blueprints, TD-22a-ui-fix closed).
- v10.0 (2026-10-14): TD-82 closed v1 — steering (vectors, no heading).
- v10.1 (2026-10-14): TD-82 closed — steering→turn+sideGrip(0.9)+dynamic turnBoost(16/6/3/1). Нет орбит, повороты видимы.
- v10.2 (2026-10-14): TD-82 + TD-22-engine-feel закрыты.
- v11.0 (2026-10-15): TD-22-engine-visual ✅ (flame sprites, fade-in 0.06/кадр).
- v11.2 (2026-10-15): Hull system полная. HullBlueprint (id, baseHullHp, providesSlots, image), HullRegistry, content/hulls/. ShipInstance.hullId. 5 hull: mk1 (7 слотов, HP 100), mk2 (7 слотов, HP 100), mk3 (9 слотов, HP 180), courier_mk1 (6 слотов, HP 50), freighter_mk2 (9 слотов, HP 120). NPC blueprint'ов → hullId + modules. NPC heal on spawn. ShipFactory 12→7 слотов.
- v11.3 (2026-10-15): TD-22-module-mass ✅. Модули: mass (5/10/15 по тиру). Hull: maxMass + allowOverload. ShipStatsRecomputer: totalMass/massFactor/overloaded. FlightEngine: massFactor × accel/turn. AppSettings: overloadMode (strict/hull/free). 33 модуля + 5 hull JSON обновлены. ModuleMassTest: 5/5.
- v11.4 (2026-10-16): TD-22-quest-corelib ✅. corelib quest end-to-end: CHOICE + Choice.onComplete, Step.day + Step.sceneText + authorLines, ActiveActivity.questMode + questStats, PlayerState.flags, AuthorLineResolver (fallback d.day.mode.flag → d.day), extractFlag (scans previous days for moral flags honest/lied/silent). 15 commits, 10 pushed.
- v11.5 (2026-10-16): CustomerLineResolver ✅ (extractContext: не-моральные флаги, day-1 downTo 1, 3-key resolve), customerLines в Activity + corelib.json, ROLL_QUEST_MODE fix (Random d20 + save-guard questMode != null → continue), 22 unit tests (AuthorLineResolver + CustomerLineResolver).
- v11.6 (2026-10-16): TD-22-quest-corelib complete: Author + Customer + Compiler (3 голоса), per-finale rewards через Choice.onComplete, ROLL_QUEST_MODE Random, hide-future steps + debug list внизу.
- v11.7 (2026-10-16): TD-22c ✅ ЗАКРЫТО (4 фазы). Module system complete: Cargo Grabber (mk1/mk2/mk3: grabRadius + pullSpeed). LootDrop model, spawn on kill (combat detection via lastAliveShipIds), pull loop (grabRadius + pullSpeed, EventBus LootPickedUpEvent → SessionSlices → playerEngine.addItem()), Canvas render (пульсирующий золотой кружок + debris.png), RMB pickup menu ("Подобрать" + "Инфо"). 4 commits, 260+ строк.
- v12.0 (2026-10-17): Фаза 2 завершена. corelib quest E2E, 7 финалов, социалка, сон/выгорание, Typewriter UI, амбиент-ивенты, финал в flags, дистрибутив OnCraft.exe.
 Фаза 2 инфраструктура.

  **ЗАКРЫТО:**
  - TD-116 ✅ :social-model — 10 файлов, 24 теста
  - TD-117 ✅ :stat-model + :stat-engine — 15 файлов, 38 тестов
  - TD-118 ✅ Activity +5 полей (statConfigId, socialConfigId, sleepOptions, bidSpec, maxSleepDebt); ActiveActivity +botStats
  - TD-119 ✅ 7/7 — SocialSessionOrchestrator в :slices-session
  - TD-120 ✅ LogEntry + Voice + QuestLogBuilder (pure Kotlin)
  - TD-121 ✅ QuestLogPanel (Compose, LazyColumn, КР2-стиль)
  - TD-122 ✅ QuestLogPanel интегрирован в ActivityDetailScreen

  **Новые модули:**
  - :stat-model (13 файлов) — Jackson, content-agnostic
  - :stat-engine (2 файла: StatEngine, StatMapConverter)
  - :social-model (10 файлов) — зависит от :stat-model
  - :social-engine (5 файлов) — зависит от :social-model, :event-model

  **JSON-конфиги:**
  - content/stats/corelib.json — 3 параметра, 3 ресурса, d20
  - content/social/corelib.json — 5 действий (help/lie/steal/silent/witness)

  **ДОЛГ:**
  - candidateProvider в :slices-session = `listOf("bot_1","bot_2","bot_3")` в solo. Заменить на session.players в TD-35.
  - InstanceRegistry — только для reputation (TD-80), НЕ для social-witness.
  - race condition questStats↔flags между playerEngine и activityEngine. MVP — две транзакции.
  - ReputationEngineAdapter leak — отдельный TD-22-reputation-adapter-leak.

  **Следующее:**
  1. SocialSessionOrchestrator → закрывает TD-119.
  2. TD-122 QuestLogPanel + КР2-layout (~4 часа).
  3. TD-124 playtest corelib (30 мин).

❌ ОТМЕНЕНО
TD-5 — правило про @JsonCreator было неверным.

🟠 В РАБОТЕ / ОСТАТКИ
### v11.9 — Фаза 2 инфраструктура (2026-10-17)

**ЗАКРЫТО:**
- TD-116 ✅ :social-model — 10 файлов, 24 теста
- TD-117 ✅ :stat-model + :stat-engine — 15 файлов, 38 тестов
- TD-118 ✅ Activity +5 полей (statConfigId, socialConfigId, sleepOptions, bidSpec, maxSleepDebt); ActiveActivity +botStats
- TD-119 ✅ 7/7 — SocialSessionOrchestrator в :slices-session
- TD-120 ✅ LogEntry + Voice + QuestLogBuilder (pure Kotlin)
- TD-121 ✅ QuestLogPanel (Compose, Column, КР2-стиль)
- TD-122 ✅ QuestLogPanel интегрирован в ActivityDetailScreen
- TD-123 ✅ STAT_ACTION в ActivityEngine (d20 roll * multiplier → questStats)
- TD-124 ✅ FinaleResult + FinaleResolver (7 типов финалов)
- TD-125 ✅ UI финального экрана (FinaleResult в QuestActivityScreen)

**Новые модули:**
- :stat-model (13 файлов) — Jackson, content-agnostic
- :stat-engine (2 файла: StatEngine, StatMapConverter)
- :social-model (10 файлов) — зависит от :stat-model
- :social-engine (5 файлов) — зависит от :social-model, :event-model

**JSON-конфиги:**
- content/stats/corelib.json — 3 параметра, 3 ресурса, d20
- content/social/corelib.json — 5 действий (help/lie/steal/silent/witness)

**ДОЛГ (записать, не забыть):**
- candidateProvider в :slices-session = константа `listOf("bot_1","bot_2","bot_3")` в solo. Заменить на session.players в TD-35 (coop).
- InstanceRegistry — только для reputation (TD-80), НЕ для social-witness.
- race condition questStats↔flags между playerEngine и activityEngine. MVP — две транзакции, задокументировать.
- ReputationEngineAdapter leak — отдельный TD-22-reputation-adapter-leak (в AI_CONTEXT уже есть).

**Следующее:**
1. TD-126 — SocialAction кнопки в ActivityDetailScreen (help/lie/steal/silent/witness).
2. TD-127 — playtest corelib (финалы + соц-действия + квест-лог).
3. TD-128 — SocialEngine resolve integration test.

**ИДЕИ (не TD, не начинать):**
- TD-22-npc-social-memory: NPC помнит social-действия игрока между квестами.
  Требует флагов на PersistentInstance + NPC↔Player witness-канал. Огромная работа, отложено.

TD-4.6: Galaxy.systems: Map → systemIds: List. Отложено до TD-35.

TD-6c-follow-up:
- QuestEngine: QuestLoader реальный (сейчас заглушка).
- Save-логика (SaveRegistry, SaveGameService) — протестирована в TD-83.
- brokenRefs / validatePlayerRefs — не перенесены.

TD-20.0h.x: удалить stray content/assets/ио.png и луна.png.

TD-22.5 — Ship/Inventory slots hardening. Атомарные транзакции. Отложено.

TD-21.7: Dialogue flag storage. PlayerState.flags + SetFlag в PlayerDialogueActionApplier (сейчас no-op). ~2-3 ч.

TD-22 Ф2.4 — Market UI:
- MarketSlices (Channel+Mutex+coroutine, по образцу ActivitySlices) в :slices-session.
- Screen.Market(facilityId) + кнопка 🏪 в Screen.Facility при type=MARKET.
- MarketScreen.kt — табы МОДУЛИ / ТОВАРЫ.
- Оценка ~2.5 ч.

TD-22 Ф3 — экономика. После Ф2.4.

TD-22-quest-corelib — ✅ ЗАКРЫТО (v11.6). CHOICE в Activity, Choice.onComplete, Step.day, Step.sceneText, authorLines, ActiveActivity.questMode/questStats, PlayerState.flags, AuthorLineResolver (fallback chain), extractFlag (scans previous days for moral flags), CustomerLineResolver (extractContext + 3-key resolve), CompilerLineResolver (1 реплика, день 3-4, playerId.hashCode()), ROLL_QUEST_MODE (Random d20, save-friendly), corelib.json 5-day narrative, 3 голоса [author]/[customer]/[compiler], 3 финала с per-choice rewards, hide-future steps + debug list.

TD-22-roll-quest-mode — ✅ ЗАКРЫТО (v11.6). Random d20 + save-guard.

TD-22-customer — ✅ ЗАКРЫТО (v11.6). CustomerLineResolver, customerLines в Activity, [customer] рендер бирюзовый.

TD-22-compiler — ✅ ЗАКРЫТО (v11.6). CompilerLineResolver, compilerLines в Activity, [compiler] рендер фиолетовый.

TD-22-quest-endings — ✅ ЗАКРЫТО (v11.6). 3 финала: submit (+500cr/+15rep), refuse (+100cr/-5rep), desert (0/-10rep). Награды через Choice.onComplete.

TD-22-detail-hide-future — ✅ ЗАКРЫТО (v11.6). Будущие шаги скрыты (isDone || isCurrent).

🟠 Отложенные:
- TD-22-reputation-adapter-leak: ReputationEngineAdapter подписки без unsubscribe (утечка, 10 подписок за 10 загрузок системы).
- TD-22-cargo-playtest: проверить реальный бой → спавн лута → RMB-подбор → inventory.
- TD-22-detail-hide-future — перенести debug-список вниз к кнопкам (закрыто v11.6)
- TD-22-hud-actions — кнопки Отменить/Снять в HUD вместо Detail (косметика)

TD-22a: ✅ ЗАКРЫТО (v9.8). Scanner: scannerPercent = 0 + Σ vᵢ×0.5ⁱ, canScan в SystemSession, x/y hex coords в NPC blueprints.
TD-22-npc-modules: ✅ ЗАКРЫТО (v9.6). 9 NPC blueprint'ов с модулями.
TD-22b: ✅ ЗАКРЫТО (v9.3). Locator: interactionRadius = 0 + Σ vᵢ×0.5ⁱ, canInteract в SystemSession.
TD-22c — ✅ ЗАКРЫТО (v11.7, 4 фазы). LootDrop model (id, systemId, x, y, items, originShipId), spawn on kill (combat detection via lastAliveShipIds, BlueprintRegistry + LootRoller), pull loop (grabRadius + pullSpeed, EventBus LootPickedUpEvent → SessionSlices → playerEngine.addItem()), Canvas render (пульсирующий золотой кружок + debris.png), RMB pickup menu ("Подобрать" + "Инфо"). 4 commits, 260+ строк.

TD-22-engine-feel: ✅ ЗАКРЫТО (v10.2). ENGINE модули: speed/accel/turn, mk1/mk2/mk3 дают +10%/+5% за единицу. Ощутимая разница между тирами.

TD-22-engine-visual: ✅ ЗАКРЫТО (v11.0). Flame sprites по тиру движка, fade-in 0.06/кадр.
TD-22-hull-visual: ✅ ЗАКРЫТО (v11.1). 9 NPC blueprint'ов + HULL-слот, resolveShipSprite, hullTierOf, hullSizeMul.
TD-22-hull-slots: ✅ ЗАКРЫТО (v11.2). Hull system полная: HullBlueprint, HullRegistry, content/hulls/, ShipInstance.hullId, 5 hull, NPC blueprint'ов → hullId + modules, NPC heal on spawn, ShipFactory 12→7 слотов.
TD-22-slot-uninstall-return: обсуждается. При смене hull/удалении модуля возвращать в inventory (не сейчас).
TD-22-module-mass: ✅ ЗАКРЫТО (v11.3). Модули имеют mass (5/10/15 по тиру), hull имеет maxMass+allowOverload, ShipStatsRecomputer считает totalMass/massFactor, overloadMode в AppSettings (strict/hull/free), massFactor влияет на accel и turnRate в FlightEngine.
TD-22-mass-ui — ShipScreen: строка «Масса 65/100», красный при overload, disabled install в strict.
TD-22-mass-npc-provider — когда появится UI смены hull у NPC (проброс appSettings.overloadMode в SystemSpawner).
TD-22-legacy-module-hulls — удалить content/modules/hull_mk1.json, hull_mk2.json, hull_mk3.json (устаревшие с Фазы 1).
TD-22-fuel-thrust: fuel_tank → thrust multiplier.
TD-22-wear: износ модулей со временем.

TD-53: Turn counter (Turn N в HUD).

TD-53: Turn counter (Turn N в HUD).

TD-82: ✅ ЗАКРЫТО (v10.1). Autopilot = turn (dynamic: 16×/6×/3×/1× по dist) + sideGrip(0.9) + thrust по safeSpeed. Нет орбит, повороты видимы.

TD-85 (остаток): takeoff spawn fix применён, corner cases требуют playtest.

TD-86: ✅ ЗАКРЫТО (коммиты b638b25..1e74dc5). Temp fix снят (пираты в спавне), но геймплейно пираты в Sol никого не ловят — см. TD-86b.

TD-86b: Пираты в Sol никого не ловят. В playtest 5 пиратов, 0 catch, 0 Pursue. Причины-кандидаты: TRADER'ы escorted / далеко / уходят через jump point до контакта. Диагностика нужна перед правкой (логи: сколько TRADER в SCAN_RADIUS, сколько escorted). v9.2, 2026-10-13.

TD-22 Ф1.14-follow: warning «faction == null всегда false» в BetrayalRule — оставить до unify nullability.

🟠 Известные баги (не блокеры)
- Время идёт в свободном режиме (TD-37).
- HUD скрывается в MainMenu через if — костыль.
- Mission accept — часть legacy Mission системы, удаляется в TD-110 (unify missions into activities).
- Шрифт мерцает первые 3 секунды — Compose Desktop font fallback.
- Время не сохраняется в save. При перезапуске = 8000-01-01 (TD-59).
- Пираты в спавне (TD-86 permanent снят), но в Sol никого не ловят — см. TD-86b.

## v12.0 — Фаза 2 ЗАВЕРШЕНА (2026-10-17)

- **Статус:** Работающий прототип квеста corelib с 7 финалами и социальным движком.
- **Собрано:** OnCraft.exe (Compose Desktop, встроенная Java 17). Дистрибутив включает папку content.
- **Новые модули:** :stat-model, :stat-engine, :social-model, :social-engine.
- **Механики:**
  - STAT_ACTION (d20 + модификаторы, криты, фейлы).
  - Социальный движок (помощь, ложь, кража) с защитой от спама (1 раз в день).
  - Симуляция ботов (начисление статов в конце дня).
  - Выгорание: сон снижает burnout (Рано -15, Норма -10, Поздно -5), сгорание при >120.
  - 7 финалов (Вместе, Свой, Почти, Сгорел, С трещиной, Провал, Мёртвый движок).
  - Финал сохраняется в PlayerState.flags -> восстанавливается при повторном входе.
  - Жёсткая иерархия финалов: Сгорел > Свой > Вместе > С трещиной > Почти > Провал > Мёртвый.
  - Флаги caught_lying/caught_stealing влияют на доступные финалы.
- **UI:** Терминал в стиле КР2 (моноширинный шрифт, Typewriter-эффект, амбиентные события по phase).
- **Статус-панель:** День + алерты (стабильность <20, выгорание >75, энергия <20).
- **Соцдействия:** SocialWizardPanel с проверкой энергии.
- **Сон:** 4 варианта (Рано/Норма/Поздно/Без сна), каждый с уникальными эффектами.
- **Следующий шаг:** TD-124 (Слепой плейтест на живом человеке)
🔴 СЛЕДУЮЩЕЕ
Следующая сессия:
1. TD-126 (SocialAction кнопки в QuestActivityScreen) -> TD-127 (playtest corelib) -> TD-128 (SocialEngine resolve integration test).
2. SocialSessionAdapter в :slices-session — SocialAdapter + SocialApplier integration (закрывает TD-119).
2. TD-122 (QuestLogPanel + КР2-layout, ~4 часа).
3. TD-124 (playtest corelib, 30 мин).
4. TD-22-reputation-adapter-leak — fix unsubscribe.
5. TD-22-mass-ui — ShipScreen: масса, overload indicator, strict mode guard.
6. TD-22-fuel-thrust — fuel_tank → thrust multiplier.
7. TD-22-wear — износ модулей со временем.
8. TD-86b — диагностика: почему пираты в Sol не ловят TRADER.
9. TD-110 — unify missions into activities (5-8 ч, 3 фазы).

Техдолги:
- ActivityRegistry: индекс source → activities.
- TD-52-ext-linked, TD-52-ext-feedback, TD-52-polish.
- TD-21.6-f-cleanup, TD-21.6-f-unify.
- TD-76: Canvas-слои экрана системы. ~4-6 ч.

🟠 АПП-СПИСОК
P0 (сутки-полтора): TD-6b, TD-42, TD-38.
P1 (2-3 дня): TD-41, TD-43, TD-39, TD-46, TD-40.
P2 (3-5 дней): TD-44, TD-47, TD-48, TD-49.

🟠 АРХИТЕКТУРНЫЙ ДОЛГ
TD-6b: QuestCli refactor.
TD-7: safeSpeed. 4 часа.
TD-35: Co-op. 4.5–5.5 недель.
TD-36: UI Blueprint. 1-2 недели.
TD-8.4a-gui: GUI не задаёт oncraft.modules.dir.
TD-50: Blueprint Composition (Celestial + System).
TD-51: Facilities Blueprint.
TD-20.7: Living World.
TD-20.8f: Priority targets.
TD-20.9: NPC sprites + rotation + trail.
TD-20.10: Репутация при атаке мирных.
TD-6c-facade: RootSlicesFacade (30 ext). Удалять партиями по 5.
TD-6c-player-slice: PlayerSlices.load(content) → playerSource одним полем.
TD-6c-content-ui-cli: LoadableQuestSource в :ui-cli.
TD-6c-session-cache: MutableMap в data class SessionSlices.
TD-6c-layer-test: LayerRulesTest не проверяет .gradle.kts.
TD-6c-suspend-unify: FileFactionSource.load() и FileGalaxySource.load() — suspend. Остальные sync.
TD-21-dialogue-playerId: DialogueSession не хранит playerId.
TD-55: UX onboarding. Заблокирован TD-21.7.
TD-56: Planet markers (КР2-стиль).
TD-57: ЗАКРЫТО (объединено с TD-61).
TD-58: WorldClock unification. Отложено до коопа.
TD-59: Save gameTime. ~3-4 ч.
TD-60: PAUSED overlay vs CombatPhase. ~30 мин.
TD-76: Canvas-слои экрана системы (остаток TD-74 Шов 2).
TD-113: Action Registry (UI-agnostic command bus). Один Action — много драйверов (GUI/CLI/test/HTTP/AI/coop). 5 фаз, 4-5 дней. После TD-110.
TD-115: Session/Render cleanup (B0 prepareCombatTurn waste, B5 runBlocking, B6 returnTo validation). 2-3 ч. После TD-110.
 
🟡 ФИЗИКА / ГЕЙМПЛЕЙ
TD-9, TD-10, TD-17, TD-21.
Save: Save-1 (автосейв), Save-2 (ротация), Save-3 (content version), Save-4 (UI).

🟢 ФИЧИ
TD-22 (магазин Ф2.4), TD-23 (экономика), TD-24 (AI NPC, закрыт частично TD-78), TD-25 (типы систем), TD-26 (zoom), TD-28 (moon facilities).

🎨 ВИЗУАЛ
Сделано: планеты, игрок, звезда, облака на HABITABLE, луны, фон галактики, hex labels в ShipScreen.

🟠 ВИЗУАЛ-POLISH (отдельные TD)
TD-52-polish: ShipScreen visual. Hover-tooltip модулей, статы сверху, нижняя панель. ~1 день.
TD-22-Ф2.6: Market visual pass. ~1 день.

🟡 ИДЕИ
TD-37 (вся игра пошаговая). Кэш симуляции path. secondsPerTick.

TD-119 (social-engine) ✅ ЗАКРЫТО (7/7): model ✅, events ✅, engine core ✅, resolve glue ✅, witness resolver ✅, SocialAdapter ✅, integration test ✅. 44 теста, 5 main файлов social-engine.

5. ПОРЯДОК РАБОТ
Закрыто: TD-20.1 MVP, TD-audio, визуал, MainMenu, Settings, TasksScreen, shadow_over_jupiter.qmm, TD-6c, TD-21 MVP, TD-22 Ф1, TD-22 Ф2.1-Ф2.3, календарь, старт с паузы, live HUD time, авто-пауза, UX wave 1, TD-63 шаг 5, TD-64, TD-65 шаги 1-4, TD-73 шаги 1-4, TD-74 швы 1-3, TD-78..TD-83, git rescue 2026-10-12, TD-116 (social-model: 10 файлов, 24 теста), TD-117 (stat-model + stat-engine), TD-118 (Activity.statConfigId/socialConfigId/sleepOptions/bidSpec/maxSleepDebt, 2 новых типа), TD-119 (SocialSessionOrchestrator), TD-120 (LogEntry + QuestLogBuilder), TD-121 (QuestLogPanel), TD-122 (QuestLogPanel integrated).

До демо с друзьями: ✅ (можно показывать).

Следующее: TD-126 (SocialAction кнопки) → TD-127 (playtest corelib) → TD-128 (SocialEngine resolve integration test).

Критические зависимости:
- TD-4 → 20+ систем. ✅
- TD-8 → TD-22. ✅
- TD-19 → TD-20. ✅
- TD-23 → TD-24. TD-24 частично закрыт TD-78.
- TD-35 после боя.
- TD-36 до массового UI.
- LLM после ядра.
- TD-22 Ф2.4 → TD-22 Ф3.
- TD-86 permanent → playtest боя.

6. CO-OP DESIGN (TD-35, Фаза 10)
6.0 Что это за мир
Space Rangers 2 + друзья. Не ММО. Кооп-кампания. Solo-first.
Analogies: Divinity OS 2, Borderlands, Deep Rock Galactic, Valheim.

6.1 Мир — единый, хоста. Миссии — личные.
SHARED: NPC, станции, орбиты, события, фракции, экономика, stock/prices маркета.
PER-PLAYER: кредиты, инвентарь, корабль, квесты, NpcRelation, stats, флаги.

6.2 Миссии — личные. Divinity-style.
once_global УБРАН. repeatable, once_per_player.

6.3 Save — у каждого свой.
6.4 History log: Append-only + merge по timestamp+eventId.
6.5 Quest scope: QuestState.completedCount: Int.
6.6 LLM-роли: Нарратор / Директор / Бортовой. Только на хосте.
6.7 Anti-cheat — НЕТ.
6.8 Пауза, время, AFK
Время ОБЩЕЕ. Скорость — только хост.

Состояние	Поведение
AFK + «ход» нажат	Резолвим
AFK + автоподтверждение ON	AI-play
AFK + автоподтверждение OFF	Ждём
Хост AFK'нул	AI-play

6.9 Подзадачи TD-35
TD-35a scope, TD-35b save, TD-35e history, TD-35f WorldEvent, TD-35g AppContext, TD-35h sync, TD-35i UI. 4.5–5.5 недель.

6.10 Ключевые правила (11)
Мир — единый, хоста.
Персонажи — личные.
Миссии — личные.
Save — у каждого свой.
Совместное — только со старта.
LLM — только на хосте.
Никакого античита.
Время, скорость, пауза — общие.
Мир = хост. Экраны — у каждого.
Solo-first.
Planning: все «Готов». Force-continue — хост.

6.11 Что заложено (~50%)
playerId, PlayerState отдельно, NpcRelation, EventBus, SaveMigrator, suspend API, MultiplayerEngine каркас.

7. COMBAT DESIGN
Полный design doc: docs/TD-20-design.md.

7.0.1 Timer policy (правило до боевых TD)
Таймер — политика, не механика. Механика: «фаза планирования существует». Политика: «она длится N, auto-pause ON/OFF, require-all-ready ON/OFF». Механику — в код. Политику — в CombatConfig. Никогда System.currentTimeMillis(), только phaseStartTick и tick - phaseStart >= config.planningTimeTicks. planningTimeTicks = null → бесконечное планирование (для реалтайма).

7.0 Философия
Пошаговый, тактический, инженерный. Энергия, повреждения, кооп.

7.1 Референс: Space Rangers 2
Берём: пошаговый, автонаведение, инициатива, HP=грузоподъёмность.
Не берём: QWER, ручное наведение, real-time, 100+ кораблей.

7.2 Энергия: Реактор + модули
Реактор с ёмкостью N. Модуль потребляет M. Сломанный — не потребляет. Ползунок per-weapon. PowerProfile в JSON. Overdrive: overdriveTolerance, overdriveDecayCurve.
Щит: два слоя — HP-щит (модуль с HP) + reduction (SHIELD_SPECIAL, невидимый %).

7.3 Модульные повреждения + ремонт
Попадания в конкретную систему. 0 HP = не работает. Ремонт в бою — только модули. Ремонт в доке за кредиты. Auto-retarget per-weapon.
critSystemBias: 0.0 = корпус, 0.5+ = тактика.

7.4 Корпус и слоты
maxSlots, slots: [{type, index, x, y, locked, unlockCost?}].

7.5 Модули
Базовые: двигатель, бензобак, щит, радар, сканер.
Боевые: оружие ×N, реактор, регенератор, робот.
Специальные: захват, артефакты.

Масса (TD-22-module-mass ✅):
- Модули: mass (5/10/15 по тиру). Hull: maxMass + allowOverload.
- totalMass = hull.baseMass + Σ module.mass
- loadRatio = (totalMass - baseMass) / (maxMass - baseMass)
- massFactor: 1.0 - ratio*0.6 (≤1.0), 0.4/ratio^1.5 (перегруз)
- overloadMode: strict/hull/free (AppSettings)
- Влияет на effectiveMaxAccel и effectiveMaxTurnRate (не maxSpeed)

7.6 Структура боя — Plan/Resolution + Auto-pause
Формат: такт 3 сек, auto-pause после.
Цикл:
1. Planning (пауза). Все параллельно.
2. Все «Готов» → хост резолвит.
3. Resolution (3 сек).
4. Auto-pause → PLANNING.

Planning: Манёвр: клик → превью. Оружие: клик-клик. AI заполняет пустое.
Resolution: Орудия по инициативе. Same init → одновременно. Overkill не стреляет. RNG seeded (turnNumber, actorId, weaponId, targetId).
Kill credit: добившее. Same-init → пропорция.

7.7 Weapon targeting UI — клик-клик
7.8 Модули-визуал: image { custom, fallback }.
7.9 Кооп-пошаговый бой: 2-4 игрока. Роли emerge.
7.10 Формула: A + B = C.
7.11 Решённые вопросы
Вопрос	Решение
Такт	3 сек
Auto-pause	После такта
Manual pause	Любой игрок
Planning	Параллельный
Start	«Готов». Force-continue — хост
Auto-continue	Лобби, дефолт OFF
Инициатива	Только оружие
Same init	Одновременно
Kill credit	Добившее / пропорция
Overkill	Не стреляет
Auto-target tie	Distance → ID → RNG
Энергия	Per-weapon
PowerProfile	Early 1, late per-weapon
Overdrive	Параметры профиля
Перегрев	❌
Автонаведение	Per-weapon, off
Ремонт в бою	Модули (TD-20.1)
Сетевой контракт	§7.13
AI	Один AIPilot
RNG seed	(turnNumber, actorId, weaponId, targetId)
Инерция	TD-20.1
Щит	HP-щит + reduction (два слоя)
Затухание щитов	Σ v_i × 0.5^(i-1), по убыванию

7.12 MVP-scope vs Post-combat
Слой	MVP	TD-20.1+
Движение	Прямая	Инерция
Такт	3 сек + pause	+ auto-continue
Планирование	Параллельный	—
Энергия	Реактор + ползунки	PowerProfile
Щит	Модуль с HP + reduction	—
Модули	0 HP = off	—
Ремонт	Док	Регенератор, робот
Корпуса	Базовые	Большие
Артефакты	—	Поверх
Auto-retarget	Заглушка	Реализовано
Overdrive	Штраф	Эффекты
Коллизии	Нет	Есть
AiProfile	базовый	Расширенный

7.13 Сетевой контракт
Хост-авторитет. 2. Seed RNG. 3. Resolve-then-render. 4. Скорость — хост. 5. Planning без таймаута. 6. Auto-continue OFF. 7. Manual pause. 8. Force-continue — хост. 9. Отмена — Planning. 10. Kill credit.

7.14 AI Profile
Один AIPilot для NPC, автобоя, бортового, reacquire.

7.15 Порядок реализации TD-20
TD-20.0 ✅. 2. TD-20.0c.2 ✅. 3. TD-20.1 ✅. 4. TD-20.2. 5. TD-20.3. 6. TD-20.4. 7. TD-20.5 ✅. 8. TD-20.6.

MVP: ~4-5 недель.

8. UI BLUEPRINT (TD-36)
Решение
ScreenBlueprint — JSON. Один BlueprintRenderer.

Что blueprint'ить
Меню, списки, формы, диалоги. Обёртки Canvas — темы, шкурки.

Что НЕ blueprint'ить
Логика движка. Логика Canvas. Сам рендерер.

Scope v1
4 типа секций: header, stat, list, button. 80% / 20% хардкод.

Оценка
1-2 недели. Фаза 7.

9. MODDING PLATFORM (Фаза 5+)
Философия: платформа, не игра.

Готово (~75%): модульная архитектура, Data-driven, Blueprint/Quest/Dialogue, EventBus, save-миграции, blueprint-fallback, AI Profile, универсальные слоты, Asset Blueprint для celestial, market JSON, reputation rules.

Нужно: Мод-API, редакторы, документация, server tools, Steam Workshop.

Фишка blueprint'ов (4 слоя):
1. Ты делаешь контент быстро.
2. Игра не ломается без контента.
3. Мододелы делают вместо тебя.
4. Процедурка + LLM.

10. ПИРАТСТВО + ЦЕНООБРАЗОВАНИЕ
Пиратство = free marketing. Не DRM. Честная цена.

Сценарий	Цена
EA	$10-12
1.0	$18-22
Definitive	$25-30

Правило: цена = сигнал качества.

11. ТОН / СЕТТИНГ
Серый космос (Firefly, Expanse, KR2).

Что работает: у каждого своя правда, у фракции интересы, у выбора цена.
Что плохо: Starfield, Warhammer, морализаторство.

Усиление: названия баров, описания планет с лором, репутация с последствиями.

Управление (по UX КР2):
ПКМ + drag — панорама.
ЛКМ по пустому — waypoint.
ЛКМ по планете — летит, не садится.
Двойной ЛКМ по пустому — пауза вниз + waypoint.
Двойной ЛКМ по планете — автопилот + авто-посадка.
Двойной ЛКМ по кораблю — центрирование.
Колесо — zoom.
Space — пауза (план).
Enter — «Готов» (план).

Цель: мышечная память игрока КР2.

12. КЛЮЧЕВЫЕ ФАЙЛЫ
oncraft/
├── AI_CONTEXT.md
├── AGENTS.md
├── docs/
│   ├── TD-4-design.md, TD-15-design.md, TD-18-design.md
│   ├── TD-20-design.md
│   ├── TD-21-activities.md
│   ├── TD-22-design.md
│   ├── TD-50-blueprint-composition.md
│   ├── TD-63-design.md, TD-65-design.md, TD-73-main-split.md, TD-74-ui-architecture.md
│   ├── TD-78-npc-ai.md, TD-79-live-traffic.md
│   ├── TD-80-reputation.md, TD-80-reputation-design.md
│   ├── TD-81-npc-utility-ai.md, TD-81-landing-zone-fix.md, TD-81-landing-zone-debug.md
│   ├── TD-82-flight-physics.md, TD-83-persistence-design.md
│   ├── TD-85-npc-spawn-fix.md, TD-86-pirate-convergence.md
│   ├── PROJECT-STATE-REPORT.md, ROADMAP.md
│
├── :slices-core ← CoreSlices, WorldClock, AppConfig
├── :slices-content ← 15 FileXxxSource (включая FileItemSource, FileMarketSource),
│   QuestActions, ContentProvider
├── :slices-registry ← 10 registry (включая market: Map<facilityId, Market>) +
│   filterDuplicates + buildContentSnapshot
├── :slices-domain ← engines (mission, dialogue, galaxy, quest,
│   reputation, combat, multiplayer)
├── :slices-player ← PlayerStateFactory, SettingsStore,
│   PlayerDialogueActionApplier
├── :slices-session ← SystemSession, SystemSpawner, SessionCacheStore,
│   ModuleWeaponResolver, ActivitySlices, MarketSlices,
│   PlayerItemChecker, ShipFactory, ShipStatsRecomputer,
│   ReputationEngineAdapter
├── :slices-root ← RootSlices, RootSlicesFacade
├── :session-api ← FlightSession
│
├── :activity-model ← Activity, Step, Condition, Action, Choice, Reward
├── :activity-engine ← ActivityEngine, ActivityEventFactory, ItemChecker
│
├── :market-model ← Market, MarketTab, MarketOffer, MarketKind, MarketSource
├── :market-engine ← MarketEngine (stateless buy/sell), BuyResult, SellResult
│
├── :world-model ← PersistentInstance, InstanceState, NpcState,
│   NpcOverrides, FactionResolver, InstanceLocation
├── :world-engine ← InstanceRegistry (persistence через InstanceSaveSection)
│
├── :stat-model ← StatId, StatConfig, StatDelta, RollOutcome, etc.
├── :stat-engine ← StatEngine, StatMapConverter
│
├── :social-model ← SocialActionSpec, SocialConfig, SocialEffect, etc.
├── :social-engine ← SocialEngine, WitnessResolver, SocialAdapter, SocialApplier
│
├── :activity-model ← Activity, Step, Condition, Action, Choice, Reward, LogEntry, Voice, FinaleResult
├── :activity-engine ← ActivityEngine, ActivityEventFactory, ItemChecker,
│   AuthorLineResolver, CustomerLineResolver, CompilerLineResolver,
│   QuestLogBuilder, SceneLineResolver, FinaleResolver
│
├── :reputation-model ← ReputationContext, WitnessRef, ReputationDelta, ReputationRule
├── :reputation-engine ← ReputationEngine, ProjectileHitRule, ShipKilledRule,
│   TradeWitnessRule, TradeRule, BetrayalRule, WeaponFiredRule
│
├── :stat-model ← StatId, StatConfig, StatDelta, RollOutcome, etc.
├── :stat-engine ← StatEngine, StatMapConverter
│
├── :social-model ← SocialActionSpec, SocialConfig, SocialEffect, etc.
├── :social-engine ← SocialEngine, WitnessResolver, SocialAdapter, SocialApplier
│
├── :content-validator ← ContentSnapshot, ValidationIssue, ValidationReport,
│   Severity, FixHint, FixAction, validators,
│   ContentDeduplication
│
├── :core ← AssetRef, AppSettings, Result, errors, HexGeometry
├── :entity-model ← Slot, SlotType (12 типов), EntityType
├── :template-model ← ItemTemplate, ShipTemplate, CharacterTemplate
├── :item-model, :inventory-model, :ship-model
├── :quest-model, :formula, :parser-qm (legacy), :parser-qmm, :engine
├── :galaxy-model, :galaxy-engine, :space-model ← StarSystemResolver
├── :player-model, :player-engine, :mission-model, :mission-engine
├── :dialogue-model, :dialogue-engine
├── :blueprint-model ← ModuleBlueprint, ShipBlueprint, ItemRef
├── :blueprint-engine ← BlueprintSpawner, AssetRegistry
├── :combat-model ← Shot, WeaponResolver, AiProfile, AIPilot,
│   NpcBrain, NpcContext, Consideration, RoleWeights,
│   PursueConsideration, PatrolConsideration, TradeConsideration,
│   FleeConsideration, NpcNavigator, NpcAiMath
├── :combat-engine ← CombatEngine
├── :flight-engine, :system-state ← ShipInSpace (positionFloat)
├── :tick-model, :event-model (93+ события), :event-engine
├── :multiplayer-model, :multiplayer-engine
├── :save-model, :i18n, :ui-cli, :ui-desktop, :app
│
├── content/
│   ├── systems/.json (6)
│   ├── blueprints/.json (11)
│   ├── blueprints/defaults/.json (16)
│   ├── modules/.json (33)
│   ├── items/.json (12)
│   ├── markets/earth_market.json
│   ├── missions/.json (3, legacy)
│   ├── dialogues/.json (2)
│   ├── factions/.json (8)
│   ├── activities/.json (6)
│   ├── stats/corelib.json
│   ├── social/corelib.json
│   ├── quests/ (legacy .qm/.qmm)
│   ├── ai_profiles/ (6)
│   ├── templates/
│   └── assets/
│       ├── planets/surfaces/.png, facilities/.png
│       ├── backgrounds/galaxy.jpg
│       ├── audio/{ui,combat,planets,music}/
│       ├── planets/, moons/, ships/, stars/
│
├── i18n/.../messages_{en,ru}.properties
│
├── ui-desktop/
│   ├── SoundButton.kt, SettingsDialog.kt, MainMenu.kt,
│   ├── TasksScreen.kt, ActivityDetailScreen.kt, ShipScreen.kt
│   └── Main.kt (navigateTo, crossfade, screens, onInstall guards)
│
└── saves/settings.json, saves/player.json (в .gitignore)

13. КОМАНДЫ
GUI:
cd C:\Users\User\IdeaProjects\oncraft
.\gradlew.bat :ui-desktop:run

text

CLI:
.\gradlew.bat :app:installDist
chcp 65001
.\app\build\install\app\bin\app.bat

text

Быстрый цикл:
Код: :app:installDist.
JSON: :app:processResources :app:installDist.
clean — только после pull / build changes.

Ожидаемо (v11.9):
Loaded 1 markets
Loaded 17 templates
Loaded 8 factions
Loaded 11 blueprints
Loaded 33 modules (включая Cargo Grabber mk1/mk2/mk3: grabRadius + pullSpeed)
Loaded 5 hulls
Loaded 6 ai profiles
Loaded 19 asset defaults
Loaded 3 missions
Loaded 2 dialogues
Loaded 8 activities
Loaded 1 stat config (corelib)
Loaded 1 social config (corelib)

text

CLI debug (бой):
enter sol
combat.start <realShipId>
combat.ready
combat.resolve 5
combat.status

text

14. ФИЛОСОФИЯ + CORE LOOP + ПОЗИЦИОНИРОВАНИЕ
Core loop
Час 1: станция, контракт, простой бой, апгрейд.
Часов 5: 3-4 системы, репутация, серьёзный бой.
Часов 20: кооп, роли emerge.
Часов 100: большой корпус, пресеты.

Кор: летаешь → решаешь → дерёшься → растёшь.

Потенциал
50k–500k копий при удаче.
Ниша: KR2 + кооп-RPG + мододелы.

Что убьёт: не дойдёшь до релиза, бой скучный, кооп не заработает, контента не будет, tone не сработает.

Что сделает сильной: первый час цепляет, бой — то ради чего квесты, кооп в 2× лучше, моды через 2 недели, позиционирование конкретное.

Философия
Модульность всего.
Ядро прежде косметики.
Маленькие шаги. 1 TD = 1 коммит.
Проверка на диске.
КР2-дух.
Платформа, не игра.
12-18 месяцев до 1.0.
Играть каждые 2 недели.
Серый космос.
Пиратство — маркетинг.
Кооп — MMO-style. Player-owned saves.
Blueprint + fallback.
Конструктор, не framework.
Ядро — код. Обёртка — blueprint.
Слоты универсальные.
Миссии per-player.
Solo-first.
MVP прежде всего.
Sol — эталон.
Правило трёх.
Правило можно отменить (TD-5).
UI тестирует ТОЛЬКО пользователь.
Float-путь для интерполяции.
Stale state в pointerInput. rememberUpdatedState.
AssetRef — универсальный, живёт в :core.
Debug-визуализация — рисовать, убирать после теста.
Логи в hot path — редкие.
Знаешь, что хочешь.
Строишь не игру — способ делать игру.
Recon перед visual fix.
Структурные правки — руками в IDE, не промтом.
Один ход = 1 час игрового времени.
Прозрачность, не shrink.
Фоны по id в assets.
Звук — часть ядра, не косметика.
Настройки — в одном месте.
Звук: WAV для эффектов, MP3 для музыки.
Crossfade через navigateTo, не screen =.
Tasks в одном экране — три тега.
Тестовые квесты — в quests/test/.
saves/settings.json отдельно от player.json.
Stop-флаг и владение ресурсом — на поток.
Retaliation > targetStrategy.
Актор для async-event → suspend-mutation.
Detekt не нужен — свой LayerRulesTest.
returnTo: Screen в data class.
ActivityEngine — stateless.
Facade — партиями по 5, с датами.
Content — только на bootstrap.
Не копировать файлы — git mv.
Jackson: enum class, не sealed interface.
Java 17 strictfp — default.
Не считать бой на клиентах.
Мир физический — единый, хоста.
Маркет: stock/prices shared at host; credits/inventory per-player.
Один worktree = main.
Push после каждого TD.
Cherry-pick по одному, recon перед.
Конфликты — только IntelliJ.

Что хочет пользователь
Космический симулятор в стиле КР2. Полёт в системе. Живой мир. Мини-игры. Кооп. LLM — Director. Тон: серый космос. 20-30 систем. Платформа для мододелов. Цена: $15-20.

Позиционирование
«Космическая RPG, где ты и до 3 друзей живёте свои истории в общем мире. У каждого свой корабль, свой прогресс, своя память. Летите вместе, разлетаетесь — никто не теряет ничего.»

Слоган: Your story. Their world. Both real.

Не говорить: «открытый мир», «MMO», «реалистичная физика».
Говорить: «Space Rangers 2 spiritual successor», «co-op for 1-4», «grey cosmos», «player-owned saves», «modding from day 1».

15. КОМАНДА
Ты — техлид. Оркестрируешь AI.
Claude — архитектор.
GigaCode / flash — исполнитель. Часто ошибаются. Ты проверяешь.

Стиль:
Git после каждой фичи.
Backup в GitHub (Private repo).
Не рефакторить в момент фичи — писать TD.
saves/ — в .gitignore.

Цель: работающее ядро + платформа для модов.

Обновлять при значительных изменениях.
Скидывать первым сообщением в новой сессии.

16. ЧТО НЕ ЗАБЫТЬ ЗАВТРА
Следующая сессия:
1. TD-126 — SocialAction кнопки (help/lie/steal/silent/witness в ActivityDetailScreen).
2. TD-127 — playtest corelib (финалы + соц-действия + квест-лог).
3. TD-128 — SocialEngine resolve integration test.

Правило: при добавлении content-папки — прописать `-Doncraft.<X>.dir` в `ui-desktop/build.gradle.kts`, не только в AppConfig. Иначе `:ui-desktop:run` не найдёт файлы (cwd = ui-desktop, не корень).

КРИТИЧНЫЕ ПРАВИЛА (после git rescue 2026-10-12)
1. Один worktree = main. GigaCode worktree — ЗАПРЕЩЕНО. .gigacode_vsc/ в .gitignore.
2. Push после каждого TD. main ahead > 5 коммитов — красный флаг.
3. Cherry-pick — по одному. Recon (git show --stat, git merge-base) обязателен перед cherry-pick из отставшей ветки.
4. Конфликты — только IntelliJ. Никогда PowerShell (кириллица бьётся).
5. git add -A — проверять git status --short перед коммитом (untracked логи).
6. Never git gc при unreachable / свежем reflog.
7. Never delete branch пока содержимое не в main.
8. git worktree list — раз в неделю.

Привычки
- Push после каждого TD.
- git status --short перед коммитом.
- AI_CONTEXT обновлять раз в блок, не чаще.
- 1 UX-флоу = 1 заход.
- Race condition: для мутаций PlayerState читать playerEngine.current().
- LayerRulesTest — защита от регрессий слоёв.

Осторожно
- GigaCode Edit tool ломает большие .kt с кириллицей. Файлы >500 строк — править РУКАМИ в IDE.
- PowerShell `<` — redirection. В командах `git add <path>` — `<path>` = placeholder, не символ.
- Get-Content в cp866 искажает кириллицу. Реальную порчу ловить через ReadAllBytes (NUL-байты).
- Коммит-сообщения с кириллицей через PowerShell -m ломаются. Коммиты — на английском или через git commit -F file.txt.
- Pre-staged index ломает коммиты. Перед git commit — git status --short; если есть A из прошлой задачи — git reset HEAD . и staging заново.
- PlayerEngine.restore — под Mutex.
- Inventory.reduceInstance возвращает this при no-op. Callback'и должны проверять размер/содержимое.
- После правок sealed/enum/signature — gradlew test --rerun-tasks, не только compileKotlin.
- Kotlin daemon иногда падает с DirectoryNotEmptyException — fallback компилирует.
- Kotlin test names: `:` и `.` в backticks ЗАПРЕЩЕНЫ JVM bytecode. Использовать `_` или пробелы.
- readPlayerState() после мутаций PlayerState: если мутируешь через playerEngine.addX и потом restore(snapshot) — читай state заново.
- Маркет: амбивалентность транзакции — spendCredits + addItem двумя restore = окно потери. Фикс — одна составная операция одним restore.

Незакрытое
- TD-22-reputation-adapter-leak: ReputationEngineAdapter подписки без unsubscribe (утечка, 10 подписок за 10 загрузок системы).
- TD-22-cargo-playtest: проверить реальный бой → спавн лута → RMB-подбор → inventory.
- TD-86b — диагностика: почему пираты в Sol не ловят TRADER (логи SCAN_RADIUS, escorted count).
- experiment/td-81-transit — разобрать 13 файлов WIP.
- TD-22 Ф2.4 (Market UI) — статус под вопросом. TradeCompletedEvent публикуется, UI требует проверки.
- TD-85 corner cases — playtest.
- TD-76 — Canvas-слои (остаток TD-74 Шов 2).
- Dead code warning в BetrayalRule (faction == null всегда false) — оставить, TD на unify nullability.

17. СОСТОЯНИЕ НА 2026-10-17 (v11.9)
Модулей: 72 (было 66, +stat-model, +stat-engine, +social-model, +social-engine, +activity-model, +activity-engine).

Контент:
- 6 систем
- 33 модуля (включая Cargo Grabber mk1/mk2/mk3)
- 12 items
- 1 market
- 8 activities (6 test + corelib)
- 8 factions
- 6 ai profiles
- 11 blueprints
- 16 asset defaults
- 6 диалогов
- 1 stat config (content/stats/corelib.json)
- 1 social config (content/social/corelib.json)

Демо готово: играбельно. Бой работает. Репутация работает (witness system). Сохранения работают через UI save/load (MVP, single slot). Квест-лог (QuestLogPanel) интегрирован в ActivityDetailScreen.

Демо готово: играбельно. Бой работает. Репутация работает (witness system). Сохранения работают через UI save/load (MVP, single slot).

Открыто для демо: TD-86b (диагностика пиратов Sol), TD-22-detail-hide-future (скрыть будущие шаги).

Правила:
- Физика/game-feel — считать R = v/ω до правки. Steering-модель ≠ turn-модель — не путать.
- TD-82 (v3): turnBoost динамический (16/6/3/1 по dist), sideGrip=0.9.
- JSON — после каждого edit проверять Get-Content.
- 1 bug = 1 commit.
- Push origin main после каждого TD.

Привычки (для git):
- Git after each feature.
- Push origin main.
- git status --short перед коммитом.
- Commit message на английском (кириллица ломается).

Обновлять при значительных изменениях.
Скидывать первым сообщением в новой сессии.

Версия: 2026-10-17 v11.9 (TD-116..TD-125 ✅ — social-model, stat-model/engine, SocialSessionOrchestrator, LogEntry, QuestLogBuilder, QuestLogPanel integrated, STAT_ACTION engine, FinaleResult + FinaleResolver, finale UI).

GUI:
cd C:\Users\User\IdeaProjects\oncraft
.\gradlew.bat :ui-desktop:run

CLI:
.\gradlew.bat :app:installDist
chcp 65001
.\app\build\install\app\bin\app.bat
