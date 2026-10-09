OnCraft — AI Context (2026-10-07, v8.18)
Скидывать первым сообщением в новой сессии.
Обновлён: TD-63 шаг 5 ЗАКРЫТО (слияние боя). TD-64 ЗАКРЫТО. TD-65 шаги 1-4 СДЕЛАНЫ. TD-74 Шов 1-3 СДЕЛАНЫ (UI-архитектура). Масштабный рефакторинг UI: Main.kt 2253→1835, SystemMapView 1723→1160, создано 20+ модулей. Следующее: TD-54 (NPC AI) → TD-65 панель пушек → TD-20.7a.

TL;DR
Проект: OnCraft — космическая RPG в духе Space Rangers 2 + LLM + кооп.

Путь: C:\Users\User\IdeaProjects\oncraft

Стек: Kotlin 2.1.20, JVM 17, Gradle 8.13, Jackson 2.18, JLine 3.29, Compose Desktop 1.7.3

Терминал: PowerShell 5.1, UTF-8 через chcp 65001

Состояние: 61 модуль, 93+ события. Демка играбельна. TD-22 Ф1 закрыт полностью (33 модуля, 12 items, 8 типов эффектов, hex labels, debug ship). TD-22 Ф2.1-Ф2.3: :market-model, :market-engine, FileMarketSource, RegistrySlices.market. UI магазина — pending (Ф2.4).

Фазы: 0 ✅, 1 ✅, 2 ✅, 3 ✅ (бой работает), 4 ✅ (Activities E2E), TD-22 Ф2.4 ✅, i18n табов ✅, cleanup dead code ✅.

Закрыто: TD-6a, TD-15, TD-18 (100%), TD-4 (95%), TD-27, TD-8 (95%), TD-19, TD-20.0a/b/c.1/d/e/g/h, TD-6c (AppContext → 7 slices), TD-21 MVP, TD-21.1, TD-21.6-d, TD-21.6-e, TD-52 полностью, TD-21.6-f, TD-21.2, reward-fix + ship-dupes + compile-break-fix, TD-22 Ф1 (модули/items/effects/race-fix), TD-22 Ф2.1-Ф2.3 (market infra), календарь, старт с паузы, live HUD time, UX wave 1.

Отменено: TD-5 (@JsonCreator — правило было неверным).

Следующее: TD-22 Ф2.4 (Market UI) → TD-22 Ф3 (экономика) → Cleanup → EVENT playtest.

Три слоя: алгоритм (код) / профиль (data) / контент (data). См. §2.0.

Ядро проекта: модульность всего. Любой элемент — blueprint. Собери что хочешь быстро.

Позиционирование: «Space Rangers 2 + кооп». Не MMO. Платформа, не игра.

Особенность: flash-модель ошибается → проверять Get-Content. UI тестирует ТОЛЬКО пользователь. GigaCode Edit tool ломает большие .kt с кириллицей — файлы >500 строк править руками в IDE.

mp3spi ломает WAV — обход через фильтр SPI (AudioEngine.loadStream).

1. ЧТО РАБОТАЕТ
   Ядро: квесты (.qm/.qmm), формулы, i18n EN+RU, галактика (6 систем), NPC, blueprint'ы (11), миссии (4), диалоги, player state, save/load (format v1), EventBus (18+ типов).

Орбиты и луны: детерминированы от tick, positionAt(tick), positionAtFloat(tick), landing end-to-end, breadcrumb с луной.

Flight: векторный автопилот, lead pursuit (Float), render interpolation, canLand + проверка дистанции, safeSpeed.

Tick/FPS (TD-15 ✅):

TickConfig (30 Hz logic / 60 FPS render).

TickAccumulator — чистая функция step(gameSpeed).

PausePolicy enum в :tick-model.

HUD: кнопки скорости + Pause/Resume.

Content validation (TD-18 100% ✅):

Модуль :content-validator.

ContentSnapshot, ValidationIssue, ValidationReport, Severity, FixHint, FixAction.

Валидаторы: MissionValidator, BlueprintValidator, FactionValidator, DuplicateIdValidator, DialogueValidator.

Интеграция в :slices-registry (buildContentSnapshot + runValidators): fail-safe, skip битого, ERROR-only + top-20 warnings в stderr.

PlayerState.brokenRefs — save не вайпается, только помечается.

ContentDeduplication.kt — public filterDuplicates в :content-validator.

Единая модель (TD-4 95% ✅):

Модуль :space-model — единая модель системы.

StarSystem, Planet, Moon, CelestialBody, Orbit, GridNavigator, JumpPoint, StationLocation, AsteroidField, Facility, PlanetType, GalaxyCoordinates.

:grid-model удалён.

6 систем пересобраны (единый JSON): Sol, Alpha Centauri, Sirius, Tau Ceti, Ironhold, Blackwater.

Корабли и модули (TD-8, TD-19, TD-22 Ф1):

Slot + SlotType в :entity-model.

SlotType расширен до 12 типов (TD-22 Ф1.1): WEAPON, SHIELD, ENGINE, REACTOR, CARGO, SPECIAL, HULL, SHIELD_SPECIAL, FUEL, SCANNER, LOCATOR, UTILITY.

ShipBlueprint: maxSlots, slots, baseMass, holdCapacity, image.

ShipInstance: slots, installedModules, slotAt(index), takeDamage (with reduction).

ModuleBlueprint: id, name, type, tier, hp, energyCost, stats, image, basePrice (TD-22 Ф1.2), weaponSpec.

WeaponSpec: damage, range, fireRate, projectileSpeed, initiative, critSystemBias, autoRetarget, overdriveEffect.

ModuleRegistry + FileModuleSource (content/modules/).

PlayerState.Active: ships, activeShipId, legacy ship, computed activeShip.

33 модуля в content/modules/ (TD-22 Ф1: 8 типов × 3 уровня + laser/missile/shield).

TD-22 Ф1 — эффекты модулей (v8.12):

Shield reduction — ShipInstance.takeDamage слой reduction перед HP-щитом.

Формула: afterReduction = (amount * (100 - reductionPct) / 100).coerceAtLeast(1).

reductionPct = stats["damageReduction"].

⚠️ ЗАТУХАНИЕ щитов: Σ v_i × 0.5^(i-1), v_i отсортированы по убыванию. Пример: mk3+mk2+mk1 = 15+10·0.5+5·0.25 = 21.25%.

Engine — +speed (mk1/2/3 = +1/+2/+4).

Fuel tank — +maxFuel (+10/+20/+40).

Hull — +maxHullHp (+50/+100/+180) + +cargo (=hull, правило «100 hull = 100 тонн»).

Repair droid — repairRate (2/3/5 hull/ход) в CombatEngine.tick.

Scanner — scannerPercent (6/11/16%), механика ещё не реализована (TD-22a).

Locator — visibilityRadius (+200/+300/+400), механика не реализована (TD-22b).

Cargo grabber — grabRadius (30/60/120), механика не реализована (TD-22c).

TD-22 Ф1 — ShipStatsRecomputer (:slices-session):

Чистая функция: ship + newSlots + modules + baseTemplate → newShip.

Вызывается из 5 callbacks в Main.kt (onInstall/onUninstall/onSwap/onMoveModule/onUnlock).

Base values из ShipTemplate (starter_ship), не из ship (иначе двойной счёт).

cargoCapacity = newMaxHull (правило «hull = масса»).

hullHp / shieldHp НЕ лечим — только coerceAtMost к новому max.

stats["damageReduction"] убирается, если 0.

TD-22 Ф1 — Items loader (:slices-content):

FileItemSource — читает content/items/*.json (directory scan).

Items грузятся в тот же TemplateRegistry (не отдельный ItemRegistry).

Loaded 17 templates (5 starter + 12 items).

TD-22 Ф1 — Hex labels в ShipScreen:

В каждом занятом гексе — текстовый label (LAS1, SHD2, ENG1, ABL1, HUL1, FUEL1, SCN1, LOC1, DRN1).

Аббревиатуры из templateId: shield_special→ABL, shield→SHD, laser→LAS, missile→MSL, engine→ENG, fuel→FUEL, hull→HUL, scanner→SCN, locator→LOC, repair→DRN, cargo→GRB.

Tier из _mkN суффикса.

Белый bold text через rememberTextMeasurer + drawText в Canvas.

Заменить на PNG-иконки позже.

TD-22 Ф1 — Debug стартовый корабль (временно):

createStarterShip даёт все 12 слотов unlocked + все заняты mk1/mk2 модулями.

Убрать перед релизом — вернуть locked ring2.

Итог: Hull 100/150, Shield 50/140, Fuel 20/30, Трюм 150, Speed 9.

TD-22 Ф1.14 — Race-fix (баг потери модуля):

PlayerEngine.restore под restoreMutex (Mutex).

onInstall guards: targetSlot должен быть пустым и совместимым; rollback если reduceInstance no-op.

Баг: двойной клик по inventory item терял shield_mk1 (Mutex + guards закрыли).

TD-22 Ф2.1-Ф2.3 — Market infra (v8.12):

:market-model (новый модуль): Market, MarketTab, MarketOffer, MarketKind (MODULE/ITEM), MarketSource.

:market-engine (новый модуль): MarketEngine stateless — buy/sell, BuyResult/SellResult sealed.

KDoc на английском (кириллица ломается).

sellMultiplier = 0.5f (в Market).

Атомарность: один copy → Slices делает один restore.

FileMarketSource в :slices-content — читает content/markets/*.json (directory scan, fail-safe).

ContentSlices.marketSource + marketSource = FileMarketSource(marketsDir).

RegistrySlices.market: Map<facilityId, Market> — наполняется через filterDuplicates + associateBy(facilityId).

jvmArgs: -Doncraft.markets.dir=../content/markets.

Loaded 1 markets (earth_market.json).

UI магазина — pending (Ф2.4).

Asset-fallback (TD-8.1):

AssetRef — в :core (org.oncraft.core.asset.AssetRef).

AssetRegistry (:blueprint-engine): resolve + resolvePath.

content/blueprints/defaults/*.json — 16 файлов.

Asset Blueprint для celestial (TD-20.0h):

image: AssetRef? на Planet, Moon, StarSystem, AsteroidField.

Fallback chain: custom → standard → default[type] → null (drawCircle).

Ключи в defaults: planet:HABITABLE, ..., planet, moon, star, asteroid.

Phobos/Deimos — свои image.custom в sol.json.

Плавность и Float-путь (TD-20.0d.6/d.7/g):

Float-путь везде: positionAtFloat, positionOfMoonFloat, ShipInSpace.positionFloat.

CameraState.resolveCenter(Pair<Float,Float>?), worldToScreenFloat.

RenderState.interpolateShipFloat, interpolateCelestial, currentAlpha().

FlightEngine.autopilotTick: Float-цель, deadzone 2.0, overshoot, maxTurnRate PI/16.

Combat (TD-20.0a + TD-20.0b-debug):

:combat-model: CombatState, CombatPhase, CombatPlan.

:combat-engine: CombatEngine.

CLI debug-команды: combat.start/waypoint/ready/resolve/status/end.

Slices architecture (TD-6c, v8.0):

7 slices: :slices-core, :slices-content, :slices-registry, :slices-domain, :slices-player, :slices-session, :slices-root.

:session-api — тонкий модуль контрактов.

RootSlices.bootstrap(args) — единственная точка входа.

RootSlicesFacade — временный API-слой, удалять партиями по 5 свойств.

AppContext.kt (874 строки) — УДАЛЁН.

LayerRulesTest (в :core/test) — 5 тестов.

Регрессия TD-6c закрыта: ContentValidator + filterDuplicates возвращены.

Activities (TD-21, v8.1-v8.11):

:activity-model, :activity-engine, :slices-content (FileActivitySource), :slices-registry (ActivityRegistry), :slices-session (ActivitySlices).

6 activity JSON: smoke_test_1, bounty_pirate, delivery_run, patrol_sol, planet_mars_survey (PLANET), avenger_contract (EVENT).

TasksScreen + ActivityDetailScreen.

6 condition-types: TALK_TO, KILL, VISIT, WAIT, DELIVER, CHOICE.

Sources: STATION ✅, DIALOGUE ✅, PLANET ✅, EVENT ✅ (matcher fix v8.11).

HUD tracking (TD-21.1): ◉ prefix, toggle, sorted by startedAtTick.

Turn-in flow (TD-21.6): Activity.returnToGiver/turnInDialogueId/turnInFacilityId; readyToTurnIn.

Hub-диалоги (TD-21.6-e): Facility.hubDialogueId/hubNpcId; DialogueAction.StartActivity/CompleteActivity; auto-open.

Inline hub-диалог (TD-21.6-f): DialogueHost + overlay в Main.kt, без delay(700).

EVENT matcher fix (v8.11): shooterId == playerId + eventFactionId.

TD-52 ShipScreen (v8.8):

Screen.Ship + кнопка 🛸 в HUD.

ShipScreen.kt — hex-canvas + inventory panel + click-select + unlock + DnD.

HexGeometry.kt в :core — flat-top axial.

Slot.size, locked, unlockCost, moduleInstanceId.

Ф3 (unlock): 6 unlocked + 6 locked ring2 (cost 3000) — временно заменено на debug ship (v8.12).

Ф2d (DnD): drag inventory↔slot.

Double-click auto-install.

Hex labels (TD-22 Ф1): текстовые подписи модулей в гексах.

Events (v8.0: +73 события, всего ~91):

Activity (6), UI (5), Movement (9), Combat (10), Market (5), Ship (5), Inventory (1), Dialogue (4), NPC (3), World (5).

Публикуются: SystemJumpedEvent, PlanetLanded/TookOffEvent, FacilityEntered/LeftEvent, ShipKilledEvent, DialogueCompletedEvent, Activity*Event, SystemJumpedEvent (UI).

Combat AI (TD-20.5 + TD-20.8):

AiProfile в :combat-model — id, aggression, targetStrategy, lowHpBehavior, evasionWeight, focusFireWeight, distanceWeight, retreatHpThreshold.

AiProfileRegistry + FileAiProfileSource — 6 профилей.

Faction.aiProfile → профиль.

FactionRegistry.isHostile(a, b).

AIPilot.fillPlan — aggression, lead pursuit, retaliation.

CombatState.lastAttackers.

Per-ship speed: FlightEngine.effectiveMaxSpeed(ship).

Транзит NPC: InTransit в InstanceRegistry.

GUI UX (TD-20.0c.1):

SystemMapView: камера следует за игроком.

Zoom 0.3x..30x, pointScale 0.5x..30x.

ПКМ+drag панорама. ЛКМ click waypoint. Double-ЛКМ автопосадка.

pointerInput через rememberUpdatedState.

Визуал (TD-20.0e.2 + 20.0h):

Спрайты планет/лун/звёзд через assetRegistry.resolvePath.

Облака на HABITABLE.

Спрайт корабля игрока: ships/player.png, поворот по velocity.

Фон: backgrounds/galaxy.jpg, параллакс 0.6.

Combat GUI (c.2.1-c.2.13):

HUD overlay: badge фазы, Start Combat, READY, STOP, Auto-continue.

Space-abort: AWT KeyListener.

Target: клик по врагу (hit-test radius 25).

Waypoint: клик по пустому; двойной по планете/луне.

Path preview: симуляция автопилота 1200 тиков.

HP bar цели: маленький Box.

Auto-continue: глобальный чекбокс.

Стрельба TD-20.1 (MVP):

WeaponResolver + ModuleWeaponResolver.

CombatEngine.resolveFire — на первом тике RESOLVING.

Сортировка по initiative desc, shooterId.

1 боевой ход = 1 час игрового времени.

Анимации: landing/takeoff progress, прозрачность без shrink. Take-off: LaunchedEffect(Unit) с 33 мс тиком.

Игровое время: GameTime.SECONDS_PER_HOUR = 3600L. HUD: ⏱ + кнопка +1h.

Фоны (c.3.1): content/assets/planets/surfaces/<id>.png, facilities/<id>.png. ContentScale.Crop.

CLI = отладка. GUI = игра.

Аудио (TD-audio, v6.0):

:audio-engine, AudioEngine (object).

Эффекты WAV через Clip, пул 6 клипов.

Музыка MP3 через mp3spi + SourceDataLine.

WAV-обход: loadStream пропускает mp3spi-провайдеры для .wav.

5 категорий громкости: master/musicSpace/musicPlanet/ui/combat.

Категории путей: audio/ui/, audio/combat/, audio/music/, audio/planets/.

Stop-флаг per-thread. Освобождение musicLine через identity-check в finally.

applyVolumesLive().

Settings (v6.0): AppSettings в :core, SettingsStore в :slices-player, saves/settings.json отдельно от player.json. Язык из appSettings.language при старте.

MainMenu (v5.9): фон галактики с ken-burns. Кнопки: New Game / Continue / Settings / Exit.

Crossfade переходов (v5.9): navigateTo(target) в Main.kt, двухфазный fade.

SoundButton (v5.9): звук клика + hover scale 1.04.

Визуал (v5.9): glow планет/звёзд, trail корабля, damage popups, explosion при смерти, landing/takeoff анимации, фоны планет/facility.

TasksScreen (v5.9 → v8.0): Сюжет / История / Работа / AVAILABLE. Mission.lore: Boolean.

Hit-test celestial (v6.0): радиус от radius. Приоритет луна → планета. Ambient fallback.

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

3. ПРАВИЛА ПРОЕКТА
   Сериализация:

@JsonCreator + @JsonProperty рекомендованы. Для private constructor — обязательны.

Сетевая совместимость: новое поле → default value; удаление → migration; новое enum → только в конец; Nullable — явный ?; FAIL_ON_UNKNOWN_PROPERTIES = false.

@get:JsonIgnore на computed getters.

Общие:

Только ASCII в CLI и properties.

Плейсхолдеры {0}.

Иммутабельные состояния.

Имена тестов — буквы/цифры/подчёркивания.

1 баг = 1 коммит. Design note перед сложным TD. Recon перед сложным шагом.

Аудио: WAV для эффектов (16-bit PCM 44100 stereo), MP3 для музыки (320kbps). mp3spi-фильтр SPI.

UI: SoundButton вместо Button. navigateTo вместо screen=. i18n ключи.

Структурные правки — руками в IDE. GigaCode ломает {} при удалении блоков.

Recon перед visual fix. Смотреть RenderState и capturePrev/markTick.

Инструменты:

Git / Properties:

messages_en.properties и messages_ru.properties — CRLF в git-блobe. В рабочем дереве могут отображаться как CR-only из-за core.autocrlf. НЕ доверять метрикам lf/cr из рабочего дерева — сравнивать с git-блobом (git cat-file -p).

Правки в этих файлах — ТОЛЬКО руками в IntelliJ, не через PowerShell/GigaCode. PowerShell WriteAllText нормализует CRLF → CR, весь файл попадает в diff. Проверено дважды: EN приклеил комментарий к строке (diff +1 вместо −3); RU схлопнулся с 80458 до 40051 байт.

messages_ru.properties: escaped-unicode (\uXXXX), не живая кириллица.

GigaCode может сохранять файлы в LF, репозиторий в CRLF. Фантомный diff всего файла → git add --renormalize или .gitattributes.

AI_CONTEXT.md — CRLF, при ручной правке не менять.

Integrity baseline (v8.14): Main.kt NUL=0 / non-ASCII 2905 cp. GameTime.kt NUL=0 / 205 cp / 415 b. SystemMapView.kt NUL=0 / 1882 cp / 3801 b. PlayerHud.kt NUL=0 / 74 cp / 153 b.

НЕ использовать PowerShell для .properties / JSON / .kt / .md.

Быстрый цикл: :app:installDist (код), :app:processResources :app:installDist (JSON). clean + --rerun-tasks только после pull. :app:run НЕ работает для CLI. :ui-desktop:run из корня.

GigaCode / flash галлюцинируют — всегда проверять.

НЕ трогать messages_*.properties.

В KDoc НЕ использовать /*.

Логи в hot path — редкие счётчики (раз в 100ms).

Архитектурные инварианты:

Не хардкодить tick rate.

Не путать логику и визуал.

Не выдумывать механики.

Не blueprint'ить логику Canvas.

Ядро — код. Обёртка — blueprint.

Float-путь для интерполяции — обязательно.

AssetRef — универсальный, живёт в :core.

Blueprint stateless. Миссии stateful.

Кооп-инварианты:

Не считать бой на клиентах. Не делать автоматических таймаутов.

Мир физический — единый, хоста. Миссии per-player.

Planning: все жмут «Готов».

Продуктовые: Не $5. Не DRM. Не ломать tone. Не начинать кооп до боя. Solo-first.

4. ТЕХНИЧЕСКИЕ ДОЛГИ
   ✅ ЗАКРЫТО
   TD-1b, TD-1c, TD-2, TD-3, TD-6a, TD-15, TD-16, TD-18, TD-27, TD-29, TD-30, TD-31, save reset v1, TD-4.1–4.5, 4.7, 4.8, TD-8.1–8.4c, TD-8.6, TD-8.8, TD-19, TD-20.0a, TD-20.0b-debug, TD-20.0c.1, TD-20.0c.1b, TD-20.0c.1c, TD-20.0c.2 (+A/B), c.2.1–c.2.13, TD-20.1 (MVP), TD-8.4a-gui, c.3.1–c.3.3, TD-20.0h, TD-4.7c-lite, TD-audio, c.6.1–c.6.3, c.7.1–c.7.2, c.8.1–c.8.7, c.9.1–c.9.7, c.10.1, c.11.1, shadow_over_jupiter.qmm, TD-6c (AppContext → 7 slices), TD-21 MVP, TD-21.1, TD-21.6-d, TD-21.6-e, TD-21.6-f, TD-21.2 (PLANET+EVENT), TD-52 полностью.

v6.0: music race fix, language jump fix, audio volumes split, hit-test by radius + moon priority, ambient fallback.

v6.1: TD-20.5, TD-20.8, player faction + NPE fix, живой бой NPC vs NPC.

v7.0 (2026-09-29): TD-6c, TD-21 MVP, +73 события, миграция 3 missions → Activities, Fix navigation, Fix save persistence, LayerRulesTest.

v8.0 (2026-09-30): ContentValidator regression return, ShipKilledEvent + DialogueCompletedEvent, barkeeper_greeting.json, 6 condition-types.

v8.2 (2026-10-01): TD-21.6-e (hub-диалоги + auto-open).

v8.3-v8.8 (2026-10-02/03): TD-52 Ф1-Ф2d-ext + double-click.

v8.9 (2026-10-03): TD-21.2 Sources PLANET + EVENT.

v8.10 (2026-10-03): TD-52-ext-fix.

v8.11 (2026-10-03): EVENT matcher fix (shooterId + eventFactionId). Audit-pass.

v8.12 (2026-10-04):

TD-22 Ф1 полностью: SlotType +6 типов, ModuleBlueprint.basePrice, ShipInstance.takeDamage reduction, CombatEngine.repair_droid, ShipStatsRecomputer, recompute в 5 callbacks, starter_ship ring2, 33 модуля, 12 items, FileItemSource, ContentSlices/ShipFactory, debug ship, hex labels, shield_mk1 stats fix.

TD-22 Ф1.14 race-fix: PlayerEngine.restore под Mutex; onInstall targetSlot guard + reduceInstance rollback.

TD-22 Ф2.1-Ф2.3: :market-model, :market-engine, FileMarketSource, RegistrySlices.market, jvmArgs oncraft.markets.dir. Loaded 1 markets.

❌ ОТМЕНЕНО
TD-5 — правило про @JsonCreator было неверным.

🟠 В РАБОТЕ / ОСТАТКИ
TD-4.6: Galaxy.systems: Map → systemIds: List. Отложено до TD-35.

TD-6c-follow-up:

QuestEngine: QuestLoader реальный (сейчас заглушка).

Save-логика (SaveRegistry, SaveGameService) не тестирована после рефакторинга.

brokenRefs / validatePlayerRefs — не перенесены.

TD-20.0h.x: удалить stray content/assets/ио.png и луна.png.

TD-22.5 — Ship/Inventory slots hardening. Атомарные транзакции (move/install/uninstall/swap одним restore), единый ShipInventoryService вместо 5 callbacks, версионирование state, undo stack. Отложено до стабилизации магазина.

TD-21.7: Dialogue flag storage. PlayerState.flags + SetFlag в
PlayerDialogueActionApplier (сейчас no-op). Разблокирует tutorial_intro
guard и условные диалоги. ~2-3 ч.

TD-22 Ф2.4 — Market UI.

Ф2.4a: MarketSlices (Channel+Mutex+coroutine, по образцу ActivitySlices) в :slices-session.

Ф2.4b: Screen.Market(facilityId) + кнопка 🏪 в Screen.Facility при type=MARKET.

Ф2.4c: MarketScreen.kt — табы МОДУЛИ (сетка гексов, переиспользовать hex labels) / ТОВАРЫ (2 колонки BUY/SELL).

Оценка ~2.5 ч.

TD-22 Ф3 — экономика. После Ф2.4. Динамика цен, demandFactor, скидки от репутации, shared stock на хосте (кооп).

TD-22a/b/c — модули без механики. Scanner (видеть модули NPC), Locator (радиус обзора), Cargo grabber (подбор предметов).

TD-53: Turn counter (Turn N в HUD). Отдельный счётчик ходов в SystemSession, инкремент при skip-hour/jump/take-off/combat resolution. ~2 ч.

TD-54: NPC AI для не-боя. Спавнер создаёт NPC без приказов — стоят. Нужен NpcBehavior (patrol/trade/hunt/explore/escort), заполняющий targetCoordinates. Без этого мир не живой вне боя. Часть 20.7c. ~неделя.

🟠 Известные баги (не блокеры)
Время идёт в свободном режиме (TD-37).

HUD скрывается в MainMenu через if — костыль.

500 кредитов из tutorial_intro — награда за диалог.

Mission accept может не срабатывать из TaskMission screen.

Шрифт мерцает первые 3 секунды — Compose Desktop font fallback.

contractMissions фильтр не работает.

Tutorial_intro запускается из любого facility.

HP игрока в HUD не обновляется в бою (TD-20.11) — PlayerHud читает из player snapshot, а CombatEngine меняет SystemState.

content/templates/ — документационные шаблоны для мододелов (kind в верхнем регистре NPC/SHIP). Не грузятся в рантайм.

Planet hit-test: вне боя const 8.0, радиус не учитывается. Край планеты не кликается (TD-57).



NPC не двигаются без боя — нет AI (TD-54).

Время не сохраняется в save. При перезапуске = 8000-01-01 (TD-59).

🔴 СЛЕДУЮЩЕЕ
Следующая сессия:

TD-22 Ф2.4 — Market UI. 2.5 ч. Приоритет.

TD-22 Ф3 — экономика. 2-3 ч.

TD-21.2 EVENT playtest: убить пирата → проверить avenger_contract. 15 мин.

Cleanup — MissionScreen, :parser-qm, content/missions. 1 ч.

Техдолги:

ActivityRegistry: индекс source → activities.

TD-52-ext-linked, TD-52-ext-feedback, TD-52-polish.

TD-52-ext-fix-inventory: panelHighlighted не обновляется при drag из inventory.

TD-21.6-f-cleanup, TD-21.6-f-unify.

Gradle daemon: DirectoryNotEmptyException.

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

TD-50: Blueprint Composition (Celestial + System). Оценка L1-L3.

TD-51: Facilities Blueprint (не написан).

TD-20.7: Living World.

TD-20.8f: Priority targets.

TD-20.9: NPC sprites + rotation + trail.

TD-20.10: Репутация при атаке мирных.

TD-6c-facade: RootSlicesFacade (30 ext). Удалять партиями по 5.

TD-6c-player-slice: PlayerSlices.load(content) → playerSource одним полем.

TD-6c-content-ui-cli: LoadableQuestSource в :ui-cli.

TD-6c-session-cache: MutableMap в data class SessionSlices.

TD-6c-layer-test: LayerRulesTest не проверяет .gradle.kts.

TD-6c-suspend-unify: FileFactionSource.load() и FileGalaxySource.load() — suspend. Остальные 11 — sync.

TD-21-dialogue-playerId: DialogueSession не хранит playerId.

TD-55: UX onboarding. Игра стартует без объяснения. Нет тултипов, легенды управления, feedback при прибытии. Заблокирован TD-21.7. Нужно: tutorial_intro авто-запуск, подсказка управления (ЛКМ/ПКМ/колесо/двойной клик), сообщение "Arrived: <target>". ~1-2 дня.

TD-56: Planet markers (КР2-стиль). Сейчас клик по большому радиусу планеты = waypoint. Надо: маркер-флаг на орбите, клик по маркеру. Одиночный = waypoint, двойной = посадка. ~3-4 ч.

TD-57: ЗАКРЫТО v8.15. Pure function resolveCelestialHit() в :space-model/hit, screen-space, 7 unit-тестов. Single-click = waypoint, double = посадка. Слился в TD-57, см. TD-61.

TD-58: WorldClock unification. WorldClock мёртв, SystemSession держит свой time: GameTime. В бою пауза = CombatPhase.PLANNING, вне боя — UI-флаг paused. Удалить SystemState.paused (орфан). ~4-6 ч. Отложено до коопа.

TD-59: Save gameTime. SystemSession.time не персистится. При перезапуске = 8000-01-01 00:00. Нужен WorldSaveSection. ~3-4 ч. После 20.7a.

TD-60: PAUSED overlay vs CombatPhase. Overlay читает UI-флаг paused, а в бою пауза = CombatPhase.PLANNING. Надпись пропадает/остаётся не там. ~30 мин.

TD-63: Turn-based everywhere (variant A). Единый цикл PLANNING→RESOLVING→PLANNING. Design: docs/TD-63-design.md. Шаги 1-4 СДЕЛАНЫ (5ade6de): WorldPhase, startTurn, tryAutoContinueTurn, отложенная пауза, кнопка Turn. Шаг 5 СДЕЛАН (59a2328): CombatSession слит в SystemSession, ранний return убран, единый repeat(n). ОСТАЛОСЬ: шаг 2 (TD-54 NPC AI, ~нед) — без него пошаговость в мёртвом мире: ходы идут, NPC стоят.

TD-64: UI cleanup for TD-63. СДЕЛАНО (c85c92a): убраны Pause, скорость 0.5x-5.0x, +1h. Одна кнопка Ход/Прервать. ОСТАТОК: неиспользуемые i18n-ключи ui.pause / ui.resume / ui.time_speed не удалены (риск задеть переиспользуемые).

TD-65: Управление в космосе (Sims/RTS-стиль). Design: docs/TD-65-design.md. Шаг 1 СДЕЛАН (06da428): центрирование камеры, клавиши C/H/X/Z/F, кнопки «Центр» в HUD. Шаг 2 СДЕЛАН (c85c92a, он же TD-64). Шаг 3 СДЕЛАН (ccddb7f): hover-тултипы, 200мс, переворот у краёв. Шаг 4 ЧАСТЬ 1 СДЕЛАНА (e262417, доработано 7b7ade2): RMB-меню, удержание 250мс / порог панорамы 8px, подсветка пунктов, позиционирование у краёв, действия привязаны к реальным методам. ОСТАЛОСЬ: часть 2 (панель пушек §3), TD-20.5 (приоритеты автономных пушек).

TD-66: ЗАКРЫТО (7b7ade2). clearAutopilot добавлен в :session-api (FlightSession), SystemSession.clearAutopilot помечен override. RMB «Отмена waypoint» работает честно. Побочно закрыт TD-72: сектор «Атаковать» больше не запускает бой — только ставит target.

TD-67: ЗАКРЫТО (d359ef1). Station добавлена в CelestialHit: ветка в sealed interface, 3 новых теста (CelestialHitTest 10/10), заполнение celestials в SystemMapView, ветка в HoverTooltip и RmbMenuItems («Лететь» + «Инфо»). Компилятор поймал третий when в Main.kt.onWorldClick, не найденный recon'ом — ветка добавлена по паттерну Planet/Moon.



TD-69: ПЕРЕИМЕНОВАН в TD-77. Требования §2.5 (поведение врага, роль и репутация NPC) учтены в объединённом TD-77 вместе с TD-68, TD-71 и стыковкой.



TD-70: ЗАКРЫТО (c92ff67). Удалён мёртвый CombatSession.kt (301 строка) — после слияния TD-63 класс никем не вызывался. Убраны мёртвый импорт в SystemSession.kt и KDoc в FlightSession.kt. Тесты SystemSessionCombatTest 16/16 PASSED.

TD-75: ЗАКРЫТО (6baeefb). Удалены неиспользуемые i18n-ключи ui.pause / ui.resume / ui.time_speed.

TD-77: Данные для тултипов + стыковка со станцией (объединяет TD-68, TD-69, TD-71 и стыковку).

Модели не имеют полей, которых требует §2.5:
  Planet: нет faction (бывший TD-71);
  StationLocation: нет name/type/faction (только stationId/coordinates/radius/orbit);
  Enemy: нет role/reputation (бывший TD-69);
  HP/щит читаются живые каждый кадр вместо снапшота по фазе (бывший TD-68).

Плюс FlightSession не имеет API dock() — стыковка не реализована.
Решить разом: расширить модели + добавить API. Затем RMB-сектор «Стыковаться»,
экран станции, меню (торговля/ремонт).

«Инфо» у станции сейчас = центрирование камеры — ВРЕМЕННАЯ заглушка, заменить на info screen.
~2-3 дня.

TD-72: ЗАКРЫТО (7b7ade2). Сектор переименован «Атаковать авто» → «Атаковать», авто-старт боя убран. Теперь только combatSetTarget(shipId), бой начинается отдельно — как в §1.

TD-73: Разбиение Main.kt (God Object). Design: docs/TD-73-main-split.md. Шаги 1-4 СДЕЛАНЫ: модели Screen/AppState/TasksData/PlanetUiState/GalaxyLoadState (faf4227), MissionRouting (1cd1734), DialogueHost (c07ede9), сигналы ввода + KeyEventDispatcher (9adbd2f). Main.kt 2253→1835. ОСТАЛОСЬ: шаг 7 (tick loop) и шаг 8 (роутинг экранов) — см. TD-74.

TD-74: UI-архитектура (ассеты, экран системы, состояние). Design: docs/TD-74-ui-architecture.md. Шов 1 СДЕЛАН (01093c8, d491ee5): AssetResolver — единая точка спрайтов, гибрид AssetRef+fallback по типу, поддержка анимации resolveFrames; убран хардкод из 5 UI-файлов; исправлены сломанные пути ship.json/npc.json. Шов 3 СДЕЛАН (4ce1664, 127f28f, 1979974, 815cd67): 32 поля состояния в 4 класса — SystemViewState, NavigationState, QuestDialogueState, AppShellState. Шов 2 СДЕЛАН ЧАСТИЧНО (e848d5f, 3602290, 919defb, 3cb2e38, 5d7f9b3, c88ac3d, 45be263): SystemMapView 1723→1160, вынесены спрайты/RMB-пункты/тултипы/HUD-оверлеи/CombatOverlay/координаты/MapInputController/статические слои. ОСТАЛОСЬ: Canvas — планеты/луны/корабли/эффекты (~600 строк, зависят от ~15 локальных переменных).

TD-75: Мёртвые i18n-ключи. После TD-64 не используются: ui.pause, ui.resume, ui.time_speed. Удалить или проверить переиспользование. ~30 мин.

TD-76: Canvas-слои экрана системы. Остаток TD-74 Шов 2: планеты, луны, корабли, траектории, эффекты урона (~600 строк) в SystemMapView. Требует сначала вынести ~15 переменных состояния в класс, потом разбить на DrawScope-слои. ~4-6 ч.

🟡 ФИЗИКА / ГЕЙМПЛЕЙ
TD-9, TD-10, TD-17, TD-21.

Save: Save-1 (автосейв), Save-2 (ротация), Save-3 (content version), Save-4 (UI).

🟢 ФИЧИ
TD-22 (магазин), TD-23 (экономика), TD-24 (AI NPC), TD-25 (типы систем), TD-26 (zoom), TD-28 (moon facilities).

🎨 ВИЗУАЛ
Сделано: планеты, игрок, звезда, облака на HABITABLE, луны, фон галактики, hex labels в ShipScreen.

🟠 ВИЗУАЛ-POLISH (отдельные TD)
TD-52-polish: ShipScreen visual. Hover-tooltip модулей (данные из
ModuleBlueprint), статы сверху (hull/shield/fuel/speed), нижняя панель.
Опц.: PNG-иконки в гексах. ~1 день.
TD-22-Ф2.6: Market visual pass. Крупные тайлы, hover-tooltip с лором,
нижняя панель credits/дата, PNG-иконки вместо abbr. ~1 день.

🟡 ИДЕИ
TD-37 (вся игра пошаговая). Кэш симуляции path. secondsPerTick.

Skip-hour/jump/take-off должны двигать мир на час (ход). Хак через tick(3600) не работает — в бою no-op, вне боя 3600 итераций блокируют UI. Правильный путь: AggregateTicker (20.7b) с fast-forward без пошаговой симуляции.

5. ПОРЯДОК РАБОТ
   Закрыто: TD-20.1 MVP, TD-audio, визуал, MainMenu, Settings, TasksScreen, shadow_over_jupiter.qmm, TD-6c, TD-21 MVP, TD-22 Ф1, TD-22 Ф2.1-Ф2.3, календарь 8000-01-01, старт с паузы, live HUD time, авто-пауза, UX wave 1.

До демо с друзьями: ✅ (можно показывать).

Следующее: TD-56 (маркеры планет, 3-4 ч) → TD-21.7 (flag storage, 2-3 ч) → 20.7a (LOD skeleton).

Критические зависимости:

TD-4 → 20+ систем. ✅

TD-8 → TD-22. ✅

TD-19 → TD-20. ✅

TD-23 → TD-24.

TD-35 после боя.

TD-36 до массового UI.

LLM после ядра.

TD-22 Ф2.4 → TD-22 Ф3.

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
   Полный design doc: docs/TD-20-design.md (240+ строк).

7.0 Философия
Пошаговый, тактический, инженерный. Энергия, повреждения, кооп.

7.1 Референс: Space Rangers 2
Берём: пошаговый, автонаведение, инициатива, HP=грузоподъёмность.
Не берём: QWER, ручное наведение, real-time, 100+ кораблей.

7.2 Энергия: Реактор + модули
Реактор с ёмкостью N. Модуль потребляет M. Сломанный — не потребляет. Ползунок per-weapon. PowerProfile в JSON. Overdrive: overdriveTolerance, overdriveDecayCurve.

Щит: два слоя — HP-щит (модуль с HP, полоска) + reduction (SHIELD_SPECIAL, невидимый %).

7.3 Модульные повреждения + ремонт
Попадания в конкретную систему. 0 HP = не работает. Ремонт в бою — только модули. Ремонт в доке за кредиты. Auto-retarget per-weapon.

critSystemBias: 0.0 = корпус, 0.5+ = тактика.

7.4 Корпус и слоты
maxSlots, slots: [{type, index, x, y, locked, unlockCost?}].

7.5 Модули
Базовые: двигатель, бензобак, щит, радар, сканер.
Боевые: оружие ×N, реактор, регенератор, робот.
Специальные: захват, артефакты.

7.6 Структура боя — Plan/Resolution + Auto-pause
Формат: такт 3 сек, auto-pause после.

Цикл:

Planning (пауза). Все параллельно.

Все «Готов» → хост резолвит.

Resolution (3 сек).

Auto-pause → PLANNING.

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

Готово (~70%): модульная архитектура, Data-driven, Blueprint/Quest/Dialogue, EventBus, save-миграции, blueprint-fallback, AI Profile, универсальные слоты, Asset Blueprint для celestial, market JSON.

Нужно: Мод-API, редакторы, документация, server tools, Steam Workshop.

Фишка blueprint'ов (4 слоя):

Ты делаешь контент быстро.

Игра не ломается без контента.

Мододелы делают вместо тебя.

Процедурка + LLM.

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
    │ ├── TD-4-design.md, TD-15-design.md, TD-18-design.md
    │ ├── TD-20-design.md
    │ ├── TD-21-activities-.md
    │ ├── TD-22-design.md (создать)
    │ └── TD-50-blueprint-composition.md
    │
    ├── :slices-core ← CoreSlices, WorldClock, AppConfig
    ├── :slices-content ← 15 FileXxxSource (включая FileItemSource, FileMarketSource),
    │ QuestActions, ContentProvider
    ├── :slices-registry ← 10 registry (включая market: Map<facilityId, Market>) +
    │ filterDuplicates + buildContentSnapshot
    ├── :slices-domain ← engines (mission, dialogue, galaxy, quest,
    │ reputation, combat, multiplayer)
    ├── :slices-player ← PlayerStateFactory, SettingsStore,
    │ PlayerDialogueActionApplier
    ├── :slices-session ← SystemSession, SystemSpawner,
    │ ModuleWeaponResolver, ActivitySlices,
    │ PlayerItemChecker, ShipFactory, ShipStatsRecomputer
    ├── :slices-root ← RootSlices, RootSlicesFacade
    ├── :session-api ← FlightSession
    │
    ├── :activity-model ← Activity, Step, Condition, Action, Choice, Reward
    ├── :activity-engine ← ActivityEngine, ActivityEventFactory, ItemChecker
    │
    ├── :market-model ← Market, MarketTab, MarketOffer, MarketKind, MarketSource
    ├── :market-engine ← MarketEngine (stateless buy/sell), BuyResult, SellResult
    │
    ├── :content-validator ← ContentSnapshot, ValidationIssue, ValidationReport,
    │ Severity, FixHint, FixAction, validators,
    │ ContentDeduplication
    │
    ├── :core ← AssetRef, AppSettings, Result, errors, HexGeometry
    ├── :entity-model ← Slot, SlotType (12 типов), EntityType
    ├── :template-model ← ItemTemplate, ShipTemplate, CharacterTemplate
    ├── :item-model, :inventory-model
    ├── :quest-model, :formula, :parser-qm (legacy), :parser-qmm, :engine
    ├── :galaxy-model, :galaxy-engine, :space-model ← StarSystemResolver
    ├── :player-model, :player-engine, :mission-model, :mission-engine
    ├── :dialogue-model, :dialogue-engine
    ├── :blueprint-model ← ModuleBlueprint, ShipBlueprint, ItemRef
    ├── :blueprint-engine ← BlueprintSpawner, AssetRegistry
    ├── :combat-model ← Shot, WeaponResolver, AiProfile, AIPilot
    ├── :combat-engine ← CombatEngine
    ├── :flight-engine, :system-state ← ShipInSpace (positionFloat)
    ├── :tick-model, :event-model (93+ события), :event-engine
    ├── :multiplayer-model, :multiplayer-engine
    ├── :save-model, :i18n, :ui-cli, :ui-desktop, :app
    │
    ├── content/
    │ ├── systems/.json (6)
    │ ├── blueprints/.json (11)
    │ ├── blueprints/defaults/.json (16)
    │ ├── modules/.json (33: engine/fuel_tank/hull/scanner/laser/missile/
    │ │ shield/shield_special/locator/repair_droid/cargo_grabber)
    │ ├── items/.json (12: food, water, medicine, ore, electronics,
    │ │ machine_parts, fuel_cells, luxury_goods,
    │ │ artifacts, contraband, alien_tech, rare_metals)
    │ ├── markets/earth_market.json (33 modules + 8 goods)
    │ ├── missions/.json (3, legacy)
    │ ├── dialogues/.json (2+)
    │ ├── factions/.json (8)
    │ ├── activities/.json (6)
    │ ├── quests/ (legacy .qm/.qmm)
    │ ├── ai_profiles/ (6)
    │ ├── templates/ (документационные шаблоны для мододелов)
    │ └── assets/
    │ ├── planets/surfaces/.png, facilities/.png
    │ ├── backgrounds/galaxy.jpg
    │ ├── audio/{ui,combat,planets,music}/
    │ ├── planets/, moons/, ships/, stars/
    │
    ├── i18n/.../messages_{en,ru}.properties
    │
    ├── ui-desktop/
    │ ├── SoundButton.kt, SettingsDialog.kt, MainMenu.kt,
    │ ├── TasksScreen.kt, ActivityDetailScreen.kt, ShipScreen.kt
    │ └── Main.kt (navigateTo, crossfade, screens, onInstall guards)
    │
    └── saves/settings.json, saves/player.json (в .gitignore)

13. КОМАНДЫ
    GUI:

powershell
cd C:\Users\User\IdeaProjects\oncraft
.\gradlew.bat :ui-desktop:run
CLI:

powershell
.\gradlew.bat :app:installDist
chcp 65001
.\app\build\install\app\bin\app.bat
Быстрый цикл:

Код: :app:installDist.

JSON: :app:processResources :app:installDist.

clean — только после pull / build changes.

Ожидаемо (v8.12):

text
Loaded 1 markets
Loaded 17 templates
Loaded 8 factions
Loaded 11 blueprints
Loaded 33 modules
Loaded 6 ai profiles
Loaded 16 asset defaults
Loaded 3 missions
Loaded 3 dialogues
Loaded 6 activities
CLI debug (бой):

text
> enter sol
> combat.start <realShipId>
> combat.ready
> combat.resolve 5
> combat.status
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
Версия: 2026-10-04 v8.12 (TD-22 Ф1 закрыт полностью, TD-22 Ф2.1-Ф2.3 market infra, race-fix PlayerEngine/onInstall, hex labels, 33 модуля + 12 items).

16. ЧТО НЕ ЗАБЫТЬ ЗАВТРА
    Следующая сессия: TD-22 Ф2.4 (MarketSlices + MarketScreen) → TD-22 Ф3 (экономика) → Cleanup.

Привычки:

Push после каждого TD.

git status перед коммитом.

Не коммитить AI_CONTEXT чаще чем раз в блок.

1 UX-флоу = 1 заход.

Race condition: для мутаций PlayerState читать playerEngine.current().

LayerRulesTest — защита от регрессий слоёв.

Проверка git status --short перед каждой большой правкой.

Коммит-сообщения с кириллицей через PowerShell -m ломаются (Ф2.1 → ╨д2.1). Коммиты — на английском или через git commit -F file.txt (UTF-8).

Pre-staged index ломает коммиты. Перед git commit — git status --short; если есть A (staged из прошлой задачи) — git reset HEAD . и staging заново.

GigaCode Edit tool ломает большие .kt с кириллицей. 3 инцидента в TD-22: ContentSlices.kt (правка не записалась), PlayerEngine.kt (правка не записалась), Main.kt (1110 NUL-байтов). Правило: файлы >500 строк с кириллицей — править РУКАМИ в IDE. GigaCode — recon + маленькие файлы (<200 строк) + новый контент.

Get-Content в PowerShell cp866 искажает кириллицу для отображения. Для проверки кодировки использовать read_file GigaCode или IntelliJ. Реальную порчу ловить через ReadAllBytes (NUL-байты).

PlayerEngine.restore — под Mutex. Concurrent restore без сериализации даёт потерю изменений (урок TD-22 Ф1.14).

Inventory.reduceInstance возвращает this при no-op. Callback'и должны проверять, что размер/содержимое изменилось, иначе молча теряют item.

После правок sealed/enum/signature — gradlew test --rerun-tasks, не только compileKotlin. Gradle-кэш маскирует break в compileTestKotlin.

Осторожно:

Kotlin daemon иногда падает с DirectoryNotEmptyException — fallback компилирует.

readPlayerState() после мутаций PlayerState: если мутируешь через playerEngine.addX и потом restore(snapshot) — читай state заново.

Маркет: амбивалентность транзакции — spendCredits + addItem двумя restore = окно потери. Фикс — одна составная операция одним restore.

TD-52 оставшиеся фазы:

~~Ф2d (drag-and-drop)~~ — закрыто v8.6.

~~Ф2d-hover~~ — закрыто v8.7.

~~Ф3 (unlock)~~ — закрыто v8.5.

TD-22 оставшиеся фазы:

~~Ф1~~ — закрыто v8.12.

~~Ф2.1-Ф2.3~~ — закрыто v8.12.

Ф2.4 — pending (MarketSlices + MarketScreen).

Ф3 — pending (экономика).

17.14 Activity UX — Skyrim-style
Source: NPC / планета / триггер / доска. STATION ✅, DIALOGUE ✅, PLANET ✅, EVENT ✅.

HUD: tracked activities с прогрессом.

Отмена: abandon ✅.

Tracking: ActiveActivity.tracked.

Приоритет: tracked первыми, потом startedAtTick.

Вдохновение: Skyrim (журнал + HUD-компас).

Отличие: можно отменить, track несколько.

17.15 Состояние на 2026-10-04 (v8.12)
Модулей: 61 (было 59, добавлены :market-model и :market-engine).

Контент:

6 систем

33 модуля (8 типов × 3 уровня + базовые)

12 items

1 market (earth_market)

6 activities

8 factions

6 ai profiles

11 blueprints

16 asset defaults

6 диалогов (2 базовых + 4 hub)

Демо готово: играбельно, Ф1 закрыт, market UI — pending.