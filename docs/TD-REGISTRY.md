# TD-REGISTRY — ЕДИНСТВЕННЫЙ источник статусов TD

**Дата ревизии:** 2026-11-02

## Правило (для человека и для агента)

> **Статус TD живёт ТОЛЬКО здесь.**
> `AI_CONTEXT.md`, `ROADMAP.md`, `AGENTS.md` и сами TD-документы **ссылаются** на реестр,
> но не перечисляют статусы — иначе они расходятся (владелец наблёл 35 расхождений).

Порядок работы:
1. Закрыл TD — обнови **одну строку** здесь + одну строку статуса в шапке самого TD.
2. Не пиши «закрыто/не начато» в других документах.
3. Сомневаешься в статусе — **проверь по коду**, а не по документу.

## Опорные факты (проверены 2026-11-02 по коду)

| Что | Значение | Как проверено |
|---|---|---|
| Всего тестов | **3658** | сумма `tests` по всем `TEST-*.xml` (507 файлов), failures=0, errors=0, skipped=0 |
| Коммитов | **1125** | `git rev-list --count HEAD` с 2026-09-17 |
| Gradle-модулей | **67** | `include(":…")` в `settings.gradle.kts` |
| `:combat-engine` | **8 тест-файлов** | `combat-engine/src/test` |
| corelib шагов | **33** | `content/activities/corelib.json` |
| UI-тестов | **18 файлов** `*UiTest.kt` | `ui-desktop/src/test` |
| `TickScheduler` | есть | `:tick-model` |
| `WorldPhase` | есть | `:session-api` |
| `MarketAccess` | есть | `market-engine` |
| DoT-эффекты | есть | 3 файла в `:system-state` |

> Счётчик тестов ведётся **только в этой таблице**. Другие документы пишут
> «см. TD-REGISTRY» и не дублируют число.



## Легенда

| Статус | Значение |
|---|---|
| **ЗАКРЫТ** | Фича в коде, работает, есть упоминания в CHANGELOG/ROADMAP |
| **ЧАСТИЧНО** | Часть шагов сделана — указано, какие именно |
| **НЕ НАЧАТ** | Кода нет, но фича в активном плане |
| **ФИЧА НА БУДУЩЕЕ** | Сознательно отложена (после релиза/анонса/кооп/мобайл) |
| **УСТАРЕЛ** | Описывает то, что уже переделано или удалено |

## Сводная таблица

| TD | Файл | Заявлено в документе | Фактический статус | Доказательство |
|---|---|---|---|---|
| **TD-4** | TD-4-design.md | «дизайн» | **ЗАКРЫТ** | `SystemMap` живёт в `:space-model`; галактика и systems грузятся (`FileGalaxySource`, `FileSystemMapSource`). Осталась модель `SystemMap` — дубля `Planet/Moon` в двух JSON больше нет |
| **TD-6b/6c** | TD-6-design.md, TD-6c-design.md | «design ready, реализация не начата» | **ЗАКРЫТ** | `AppContext` — **0 вхождений** в коде; `RootSlices` — 1 (data class). Slices-архитектура работает, 7 slice-модулей + `:session-api` |
| **TD-15** | TD-15-design.md | «дизайн» | **ЗАКРЫТ** | `object TickConfig` и `TickConfig.LOGIC_HZ` в `:tick-model`; логика отделена от Compose-эффекта |
| **TD-18** | TD-18-design.md | «дизайн» | **ЗАКРЫТ** | `ContentSnapshot` (1), `runValidators` (1), `:content-validator` с 44 тестами |
| **TD-20** | TD-20-design.md | 7 подшагов, 4–5 недель | **ЗАКРЫТ (2026-10-25)** | `resolveFire` + `Shot` + `CombatPlan` + `Phase` + `AIPilot` + энергия модулей (allocation) + износ + DoT. Фазовая машина `IDLE→PLANNING→RESOLVING` работает (TD-156). Осталось: TD-108a/b/c (effect-слой) и TD-109b (PIERCE/SPLASH) — отдельные TD |
| **TD-20.1** | TD-20.1-design.md | MVP стрельбы | **ЗАКРЫТ (MVP)** | `CombatEngine.resolveFire` + `Shot` + `ModuleWeaponResolver`. Оговорка: `fireRate`/`autoRetarget` не читаются, `weaponTargets` — заглушка |
| **TD-20.7** | TD-22-f3-economy-design.md | (файл назван TD-20.7, внутри — TD-22 Ф3 Economy) | **НЕ НАЧАТ** | Экономика: нет `MarketAccess`, нет `condition`, нет restock. **Имя файла не соответствует содержимому** |
| **TD-20.11** | TD-20.11-hud-ship-state.md | P0, «бой сломан» | **ЗАКРЫТ** | HUD получает HP через `resolvePlayerShip` из `SystemSession.state`, `playerShipRef` — 7 вхождений, используется правильно |
| **TD-21** | TD-21-activities-design.md | «MVP работает, UX-слой не сделан» | **ЗАКРЫТ** | `ActivityEngine`, `ActivitySlices`, `QuestActivityScreen.kt` — UX сделан. 59 тестов в `:activity-engine` |
| **TD-21-prompt** | TD-21-quests-as-activities.md | это **не TD**, а промт для GigaCode с маркерами `FILE_START`/`FILE_END` | **УСТАРЕЛ** | Артефакт генерации. Целевой файл `TD-21-activities-design.md` создан. Файл можно удалить |
| **TD-22** | TD-22-content-cleanup.md | OPEN, 2-3 ч | **УСТАРЕЛ** | Задачи про `content/missions/find_brother.json` и пересмотр mission — missions удалены в TD-110. `find_brother` встречается только в docs |
| **TD-50** | TD-50-blueprint-composition.md | «реализация не начата» | **НЕ НАЧАТ** | `BlueprintComposition` — 0 вхождений. Blueprint'ы плоские, композиции нет |
| **TD-63** | TD-63-design.md | «шаги 1-4 сделаны, шаг 5 не начат» | **ЗАКРЫТ** | `WorldPhase` — 57 вхождений, `startTurn()` в `slices-session/.../app/system/SystemSession.kt:486`, `tryAutoContinueTurn()` в `:617`. Шаг 5 (слияние боя) выполнен: `class CombatSession` — **0 вхождений**, `worldPhase` живёт в `SystemSession` |
| **TD-65** | TD-65-design.md | «design» | **ЧАСТИЧНО** | База есть (`WorldPhase`, приказы в PLANNING). Управление в космосе сделано (`input/`, KeyEventDispatcher). Не сделано: полный Sims/RTS-стиль приказов |
| **TD-73** | TD-73-main-split.md | «шаги 1-4 сделаны, 5-8 остались» | **ЗАКРЫТ** | Экраны вынесены в `loadout/`, `combat/`, `activity/`, `market/`, `storage/`. `Main.kt` — **1624 строки** (было 2388): остались навигация, HUD, `TasksList`, `System/Planet/Facility/Dialogue` |
| **TD-74** | TD-74-ui-architecture.md | «Шов 1 и 3 сделаны, Шов 2 частично» | **ЧАСТИЧНО** | `AssetResolver` есть (1). Швы: `nav/`, `state/` вынесены; `SystemMapView` в `systemmap/` |
| **TD-78** | TD-78-npc-ai.md | «done 95%, остался шаг 8 — PIRATE» | **ЗАКРЫТ** | `NpcBehavior`, `NpcState`, `PursueConsideration` с пиратской логикой, `decidePirate` — 118 вхождений концепта. 13 тестов NPC AI |
| **TD-79** | TD-79-live-traffic.md | «design (v1 — на ревью)» | **ЧАСТИЧНО** | Ангары + `busyUntilTick` есть (`NpcState`), вылет по таймеру реализован. `SystemSpawner` спавнит. ЛОD/агрегация — нет |
| **TD-80 (design)** | TD-80-reputation-design.md | «✅ Закрыт (все фазы реализованы)» | **ЗАКРЫТ** | `ReputationEngine` (4), `reputation` в `PlayerState:23`, `WitnessResolver` — 158 вхождений witness-системы |
| **TD-80 (v1)** | TD-80-reputation.md | «design (v1 — на ревью)» | **УСТАРЕЛ** | Заменён `TD-80-reputation-design.md` (389 строк против 79). Дубль, короткая версия устарела |
| **TD-81 (fix)** | TD-81-landing-zone-fix.md | «ИСПРАВЛЕНО» | **ЗАКРЫТ** | `LANDING_ZONE_RADIUS` в `NpcAiMath`; `FleeConsideration` больше не триггерит Landing на любом ангаре |
| **TD-81 (debug)** | TD-81-landing-zone-debug.md | инструкции по диагностике | **УСТАРЕЛ** | Историческая инструкция, проблема закрыта fix-документом |
| **TD-81 (utility AI)** | TD-81-npc-utility-ai.md | «design (v1 — на ревью)» | **ЗАКРЫТ** | `NpcBrain`, `Consideration`, `RoleWeights`, `StubConsiderations` — всё в `:combat-model`; `ReservationTest` и др. |
| **TD-82** | TD-82-flight-physics.md | исследование | **ЗАКРЫТ** | `autopilotTick` + `leadPositionFloat` — 38 вхождений; ведут итеративно, орбиты не наблюдаются |
| **TD-83** | TD-83-persistence-design.md | «✅ Completed (3e-1)» | **ЗАКРЫТ** | `InstanceRegistry` (2), `PersistentInstance` — 138 вхождений, persisted в save |
| **TD-85** | TD-85-npc-spawn-fix.md | «📋 Documented (not fixed)» | **НЕ НАЧАТ** | `takeoffPosition`/`spawnOffset` — 0 вхождений. Гипотеза «tick не совпадает» не адресована |
| **TD-86** | TD-86-pirate-convergence.md | «P0, reserve target» | **ЗАКРЫТ** | `reservedBy` + `reservationExpiresTick` в `NpcState.kt:47-60`, acquire/release в `NpcBehavior.kt:89-113`, `ReservationTest` |
| **TD-87** | TD-87-faction-wars.md | «P1» | **НЕ НАЧАТ** | `FactionWar` — 0 вхождений. `isHostile` есть, но в спавне не используется |
| **TD-88** | TD-88-tick-scheduler.md | «P1» | **✅ ЗАКРЫТ 2026-10-24** | `TickScheduler` + `ScheduledTask` + `CombatTickTask` + `RepairDroidTask` в `:tick-model` + `:combat-engine`. 93 теста, Stage B (scheduler вызывает onTick). 0 when-веток в SystemSession |
| **TD-230** | TD-230-command-log-and-autosave.md | «MVP-подготовка» | **✅ ГОТОВО 2026-10-22, ревизия 2026-10-23** | Фазы 1–5 + 3.5: `:replay-model` (лог команд, автосейв, реплей, триггеры), 14 точек лога в `SystemSession`, `ReplayDeterminismTest` — живой прогон = реплей. Ревизии: подключён `Main.kt`, DOCKED-триггер исправлен, гонка сейвов закрыта (§4.1–4.3) |
| **TD-140** | — | «questStats из statConfig» | **✅ ГОТОВО 2026-10-23** | `initialQuestStats` в `ActivitySlices` + `migrateQuestStats` при загрузке. Движок сам заполняет статы (`ActivityEngine(registry, statConfigs)`), слой-вызыватель больше не обязан помнить |
| **TD-213/214** | — | «задержка чата + фолбэк» | **✅ ГОТОВО 2026-10-23** | `AppSettings.botMessageDelayMs` (0..3000), расчёт фолбэка = печать + `botReactions.size × delay`. **Критический фикс:** установка `pendingChat` публикует `PlayerStateChangedEvent` — без него фолбэк был мёртв |
| **TD-211** | — | «UI-тесты» | **🔴 ПРИОРИТЕТНЫЙ ДОЛГ** | 0 UI-тестов. Два дефекта одного класса за сессию (TD-230 `systemId`, TD-214 `pendingChat`) пойманы только ревью. Нужны Compose UI-тесты + перевод состояния сессии на `StateFlow` |
| **TD-89** | TD-89-reactive-quests.md | «P2» | **НЕ НАЧАТ** | `QuestTemplate` — 0 вхождений |
| **TD-90** | TD-90-named-generic-npc.md | «🟢 после кампании» | **ФИЧА НА БУДУЩЕЕ** | `NpcSlot`/`namedNpc` — 0 вхождений |
| **TD-91** | TD-91-llm-voice.md | «🟢 после кампании» | **ФИЧА НА БУДУЩЕЕ** | `VoiceProvider` — 0 вхождений |
| **TD-92** | TD-92-gossip-memory-decay.md | «🟢 после кампании» | **ФИЧА НА БУДУЩЕЕ** | `MemoryNode`/`gossipMemory` — 0 вхождений |
| **TD-92b** | TD-92b-gossip-propagation.md | «🟢 после TD-92» | **ФИЧА НА БУДУЩЕЕ** | зависит от TD-92 |
| **TD-92c** | TD-92c-gossip-distortion.md | «🟢 после TD-92b» | **ФИЧА НА БУДУЩЕЕ** | зависит от TD-92b |
| **TD-93** | TD-93-captain-perks.md | «🟢 после кампании» | **ФИЧА НА БУДУЩЕЕ** | `CaptainPerk` — 0 вхождений |
| **TD-94** | TD-94-surface.md | «🟢 после кор-лупа» | **ФИЧА НА БУДУЩЕЕ** | `SurfaceScene` — 0 вхождений |
| **TD-95** | TD-95-transport.md | «🟢 после TD-90 + TD-94» | **ФИЧА НА БУДУЩЕЕ** | зависит от TD-90, TD-94 |
| **TD-22-Ф3a** | TD-22-f3-economy-design.md | «Не начат» | **✅ Ф3a ГОТОВО 2026-10-23** | `MarketAccess` в `:market-engine`: `minTier` таба и оффера проверяется на **покупке**; `BuyResult.NoShip` — явный отказ без корпуса. **Продажа не гейтится** — лут сбывается любым кораблём. 22 оффера с тирами, 2 ключа i18n. 14 тестов. `condition`/restock — внескоп |
| **TD-98** | TD-98-ui-editor.md | «🟡 после анонса» | **ФИЧА НА БУДУЩЕЕ** | `ObjectEditor` — 0 вхождений |
| **TD-99** | TD-99-trigger-editor.md | «🟡 после анонса» | **ФИЧА НА БУДУЩЕЕ** | `TriggerNode` — 0 вхождений |
| **TD-100** | TD-100-sharing.md | «🟡 после анонса» | **ФИЧА НА БУДУЩЕЕ** | `SessionPackage` — 0 вхождений |
| **TD-101** | TD-101-documentation.md | «🟡 после анонса» | **ФИЧА НА БУДУЩЕЕ** | содержит тормоз: docs/modding/ уже есть, но полная программа моддеров — нет |
| **TD-102** | TD-102-example-content.md | «🟡 после анонса» | **ФИЧА НА БУДУЩЕЕ** | `content/examples/` — проверять отдельно, в scope ревизии не входило |
| **TD-103** | TD-103-network.md | «🔴 отдельный проект» | **ФИЧА НА БУДУЩЕЕ** | `NetworkService`/`LobbyService` — 0 вхождений; `MultiplayerEngine` — заглушка |
| **TD-104** | TD-104-voice-sync.md | «🔴 после TD-91 + TD-103» | **ФИЧА НА БУДУЩЕЕ** | зависит от TD-91, TD-103 |
| **TD-105** | TD-105-mobile.md | «🟣 условно» | **ФИЧА НА БУДУЩЕЕ** | — |
| **TD-106** | TD-106-web-client.md | «🟣 условно» | **ФИЧА НА БУДУЩЕЕ** | — |
| **TD-107** | TD-107-steam-workshop.md | «🟣 после релиза в Steam» | **ФИЧА НА БУДУЩЕЕ** | — |
| **TD-108a** | TD-108a-combat-slots.md | «P0, до завершения MVP боя» | **НЕ НАЧАТ** | `EffectSpec`, `ActiveEffect`, `TargetMode`, `DamageDistributor` — 0 вхождений (TD-153) |
| **TD-108b** | TD-108b-combat-effects.md | «P2» | **ЧАСТИЧНО (2026-10-25)** | DoT реализован: `DamageOverTime` + `DamageOverTimeResolver` в `:system-state`, `DamageOverTimeTask` в `:combat-engine`, `WeaponSpec.applyEffect` в JSON. 27 тестов. **Осталось:** `EffectMode` FLAT/STACKING/REPLACE и `checkEffects`/BONUS — это TD-108c. В контенте пока ни один модуль не имеет `applyEffect` |
| **TD-108c** | TD-108c-effect-priority.md | «P3» | **НЕ НАЧАТ** | зависит от TD-108b |
| **TD-109b** | TD-109b-combat-targeting.md | «P2» | **НЕ НАЧАТ** | `PierceDistributor`/`SplashDistributor`/`ChainDistributor` — 0 вхождений |
| **TD-109c** | TD-109c-volley-timeline.md | «P1» | **✅ РЕАЛИЗОВАНО 2026-10-25** | Очередь залпа: `delayTicks = volleyIndex × (resolutionTicksTotal / n)`. Разнесено только воспроизведение (лучи + звук), урон мгновенный. 7 тестов `VolleyTimelineTest` |
| **TD-110** | TD-110-unify-missions-into-activities.md | «open» | **ЗАКРЫТ** | `:mission-model`, `:mission-engine`, `parser-qm`, `parser-qmm`, `ui-cli` удалены; `DialogueValidator.kt:182` явно скипает `StartMission` |
| **TD-113** | TD-113-action-registry.md | «open» | **НЕ НАЧАТ** | `class ActionRegistry` — 0, `interface GameAction` — 0. Есть только `QuestActionRegistry` (`activity`-система), это другая сущность |
| **TD-115** | TD-115-session-render-cleanup.md | «open, 2-3 ч» | **ЧАСТИЧНО** | `prepareCombatTurn` — 2 вхождения (B0 не убран). Остальные пункты (B5, B6) — уточнять отдельно |
| **TD-audio** | TD-audio-design.md + `superpowers/specs/2026-10-31-openal-audio-backend-design.md` | дизайн звука | **ЗАКРЫТ** | `:audio-engine` — публичный фасад и no-op fallback; `:audio-openal` — OpenAL для Compose/LWJGL, отдельный audio thread, 32 source, WAV/MP3/OGG/FLAC, независимые потоки и плейлисты. JavaSound/`mp3spi` удалены. 33 JVM-теста + `openAlSmoke` (`OPENAL_SMOKE_OK`) |

## Закрыто (34 TD)

TD-4, TD-6b, TD-6c, TD-15, TD-18, TD-20.1 (MVP), TD-20.11, TD-21, TD-63, TD-78, TD-80-design,
TD-81-fix, TD-81-utility-ai, TD-82, TD-83, TD-86, TD-110, TD-audio
+ закрытые вне этой ревизии: TD-116..125, TD-142, TD-144, TD-145,
TD-219, TD-220a, TD-220b, TD-232, TD-233, TD-234.

## Частично

| TD | Что сделано | Что осталось |
|---|---|---|
| **TD-20** | `resolveFire`, `Shot`, `CombatPlan`, `CombatPhase`, `AIPilot`, `ModuleWeaponResolver` | 20.2 энергия, 20.3 повреждения модулей, 20.4 overdrive, 20.5 расширенный AI, 20.6 Plan/Resolution-цикл. **WorldPhase (SystemSession) работает; CombatState.tickRemaining/IDLE→PLANNING→RESOLVING — НЕ НАЧАТ (TD-156)** |
| **TD-65** | `WorldPhase`, приказы в PLANNING, `input/` | Полный Sims/RTS-стиль приказов |
| **TD-73** | `nav/`, `state/`, `dialogue/`, `input/` вынесены | Шаги 5-8: `Main.kt` всё ещё ~2200 строк |
| **TD-74** | `AssetResolver`, `nav/`, `state/`, `systemmap/` | Шов 2 (экран системы) полностью |
| **TD-79** | Ангары, `busyUntilTick`, вылет по таймеру, `SystemSpawner` | LOD/агрегация, materialize/dematerialize |
| **TD-115** | Часть code-smell | B0 `prepareCombatTurn` waste CPU (2 вхождения осталось) |

## Не начато — важное (по приоритету для v15+)

| # | TD | Почему важно | Оценка |
|---|---|---|---|
| 1 | **TD-108a** | Блокирует весь effect-слой боя (`TD-153`). Без него нет аур/баффов — то есть WC3-героя | 3–4 ч на слоты + 2–3 нед. на реализацию |
| 2 | ~~**TD-20.6 / фазовая машина**~~ ✅ **ЗАКРЫТ 2026-10-21** | `startTurn` → `RESOLVING`, `prepareCombatTurn` → `CombatPhase.PLANNING/RESOLVING` | — |
| 3 | ~~**TD-88 TickScheduler**~~ ✅ **ЗАКРЫТ 2026-10-24** | Периодические задачи через scheduler (93 теста) | — |
| 3.5 | **TD-230 Лог команд + автосейв** | Без этого нет реплея, реконнекта и воспроизведения багов. Блокирует любой будущий TD по сети | ~1 нед |
| 4 | **TD-87 Faction Wars** | `isHostile` есть, но в спавне не используется — фракции «не воюют» | 3–4 дня |
| 5 | **TD-22 Ф3 (файл TD-22-f3-economy-design.md)** | Экономика не реагирует на мир. Нужна для замыкания core loop | 1–1.5 нед. |
| 6 | **TD-50 Blueprint Composition** | Blueprint'ы плоские — рост контента упрётся | 7–10 дней |
| 7 | **TD-85 NPC spawn** | «Documented (not fixed)» — визуальный баг остаётся | 2–3 ч |
| 8 | **TD-113 Action Registry** | UI-agnostic шина команд; нужна для кооп/скриптов/AI | 4–5 дней |
| 9 | TD-89 Reactive Quests | Дифференциатор проекта, но после боя/экономики | 2–3 TD |
| 10 | TD-108b/108c/109b | Зависят от TD-108a | — |

## Фичи на будущее (сознательно отложены, не трогать)

TD-90 (Named/Generic NPC), TD-91 (LLM Voice), TD-92/92b/92c (Gossip), TD-93 (Captain Perks),
TD-94 (Surface), TD-95 (Transport), TD-98 (UI-редактор), TD-99 (Trigger Editor),
TD-100 (Sharing), TD-101 (Docs для моддеров), TD-102 (Example content),
TD-103 (Network), TD-104 (Voice Sync), TD-105 (Mobile), TD-106 (Web), TD-107 (Steam Workshop).

Итого — **17 TD** сознательно отложены.

### Бэклог производительности рендера

**Sprite Baking / Texture Atlas** — [`TD-BACKLOG-SPRITE-BAKING.md`](TD-BACKLOG-SPRITE-BAKING.md).

Запекание моделей кораблей в `ImageBitmap` + атлас. **Условие запуска:**
режим на 500+ одновременно видимых сущностей. Сейчас не нужен: куллинг
и LOD закрывают реальные сценарии (10–30 кораблей).

Важно: замеры показали, что стоимость кадра определяется **числом вызовов**
отрисовки, а не числом примитивов на объект — поэтому запекание без атласа
не поможет.

### Бэклог Living World (глубина NPC)

**Память, слухи, войны, реактивные миссии** — [`TD-BACKLOG-NPC-LIVING-WORLD.md`](TD-BACKLOG-NPC-LIVING-WORLD.md).

Условие запуска — **все три**: Playable Slice собран, проведён playtest
с главной жалобой «мир статичный», LOD мира работает.

Сейчас не делается: инфраструктура NPC готова на ~70% (Utility AI, репутация,
тиры, ангары), а **глубина без замкнутой петли** — украшение пустой сцены.

Вне бэклога — только **LOD мира** (`LodManager`): это не глубина, а замкнутость.

### Бэклог UGC — пользовательский контент (Фаза 2.0, после релиза)

**Лобби, хэш-сумма контента, докачка модов, валидация** — [`TD-BACKLOG-UGC.md`](TD-BACKLOG-UGC.md).

Игрок заходит в лобби, видит друга, игра автоматически докачивает
недостающие карты/моды (JSON + assets) с хоста и запускает их.

Архитектура уже поддерживает: контент целиком из JSON, `runValidators()`
при загрузке, реестры как точки подмены. Это **не новый движок**, а транспорт
и валидация поверх data-driven подхода.

Условие запуска: **после релиза 1.0** и после работающего коопа.

**Безопасность — обязательна:** [`TD-SECURITY-SANDBOX.md`](TD-SECURITY-SANDBOX.md)
фиксирует лимиты, запрет скриптовых тегов, `ModApi` и SHA-256 сверку.
Без этого слоя UGC — это раздача прав на исполнение кода под видом модов.

### TD-235 — Эфир и оклик (NPC↔NPC, игрок↔NPC)

**Реплики в космосе на базе существующего `ChatMessage`** — [`TD-235-npc-comm.md`](TD-235-npc-comm.md).

NPC молчат: `NpcBrain` принимает решения, но игрок видит только следствия
(корабль взорвался). Эфир делает причины и реакции видимыми.

**MVP — 1–1.5 недели**, из которых 2–3 дня — контент (40–60 реплик).
80% инфраструктуры есть: `ChatMessage`, `ChatLog`, `PendingChat`, `EventBus`,
`PlayerDialogueActionApplier`, `reservation`.

**Три блокера:** TD-216 (два представления голосов) — закрыть до фазы D;
детерминизм выбора шаблона (seeded, иначе реплей TD-230 разойдётся);
контент, а не код.

### Бэклог LLM-GM — Dungeon Master с книгой правил

**Загрузка книг правил, генерация `TextPattern`, кэш + seed** — [`TD-BACKLOG-LLM-GM.md`](TD-BACKLOG-LLM-GM.md).

Игрок загружает свою книгу правил, игра генерирует детерминированные квесты.

Главный риск — **детерминизм**: LLM недетерминирован по природе, поэтому
ответы кэшируются по `(rulesetId, seed, questStepId)`, а реплей читает
из кэша. Без этого (TD-230) мир нельзя воспроизвести.

Условие запуска — **все три**: релиз 1.0 выпущен, `TextNode`-квесты работают,
кооп работает.

### Content Health — не отдельная задача, а часть валидатора

**Не бэклог** — это расширение уже запланированного валидатора.
**Где живёт:** `ACTIVITY-ROADMAP` Фаза 4a п.7/п.10 (валидация `imageId`)
+ Фаза 6 п.8 (граф-достижимость). Дублирующей задачи **нет**.

**Что запланировано в роадмапе:** валидатор **падает при сборке контента**
(`imageId` есть, файла нет → `ОШИБКА ВАЛИДАТОРА`). Этого достаточно для
своего контента в репозитории.

**Чего в роадмапе нет** (и это единственный уникальный кусок):
валидатор ловит ошибку **на сборке**, но не в **рантайме». Если контент
подменён позже — моды (UGC), внешние пакеты, ручная правка `saves/` —
игра стартует с ошибкой в stderr, а игрок видит заглушки без объяснения.

**Что случилось за сессию (три случая молчаливого проглатывания):**

| Что | Симптом для игрока |
|---|---|
| Битый `manifest.json` картинок | картинки не грузятся, экран в заглушках |
| `MissingKotlinParameterException` в jump point | система без прыжков, невидимо |
| Ошибка в одном `activity/*.json` | квест просто не появился в списке |

**Когда нужно:** только вместе с **UGC-платформой** (TD-BACKLOG-UGC) —
когда контент перестаёт быть частью репозитория и приходит извне.
До UGC валидатор на сборке закрывает потребность полностью.

**Связь:** `LESSONS.md` §2 «механика есть, применения нет».

### Примитивы квестов — чего не хватает для КР2-уровня

**Разбор 34 квестов КР2** — [`QUEST-PRIMITIVES-ANALYSIS.md`](QUEST-PRIMITIVES-ANALYSIS.md)
(2026-10-26, проверено по коду).

Главное: 34 «текстовых квеста» КР2 — это ~11 настоящих + ~23 мини-игры.
Мини-игры — **отдельные движки**, не Activity. Не догонять.

**Пять примитивов до 11 из 11 настоящих квестов (~6 дней):**

| # | Примитив | Дней |
|---|---|---|
| 1 | `Choice.condition` — условные варианты | 1 |
| 2 | `Step.transitions` — условный переход без выбора | 1 |
| 3 | `RandomChance` с модификатором от `questStats` | 0.5 |
| 4 | `Deadline` / `TickAbove` — провал по времени | 1 |
| 5 | `INPUT` — ввод числа/строки + UI | 2–3 |

**`StatAbove` и `RandomChance` уже есть** — но только в `FinaleCondition`
(для финалов). На уровне шагов и выборов их нет: это разные контексты.

## Устарело / удалено

| TD | Причина |
|---|---|
| **TD-21-quests-as-activities.md** | Не TD, а **промт** для GigaCode с маркерами `FILE_START`/`FILE_END`. Целевой файл `TD-21-activities-design.md` создан. Файл можно удалить |
| **TD-22-content-cleanup.md** | Все задачи про `content/missions/*` — missions удалены в TD-110. `find_brother` встречается только в docs |
| **TD-80-reputation.md** | Короткая v1 (79 строк) заменена `TD-80-reputation-design.md` (389 строк). Дубль |
| **TD-81-landing-zone-debug.md** | Историческая инструкция; проблема закрыта `TD-81-landing-zone-fix.md` |
| **TD-6c-design.md** | Имя файла с кириллической «с»; внутри — TD-6b + TD-6, оба закрыты. Путаница в именах |

## Расхождения «заявлено vs факт» — самое ценное

| TD | Заявлено | Факт | Критичность |
|---|---|---|---|
| **TD-63** | «шаг 5 не начат» | **Шаг 5 выполнен**: `class CombatSession` в коде нет, `worldPhase` в `SystemSession` | ⚠️ Документ занижает |
| **TD-78** | «done 95%, шаг 8 PIRATE не сделан» | **Пираты реализованы**: `PursueConsideration`, `decidePirate`-концепт — 118 вхождений | ⚠️ Документ занижает |
| **TD-79** | «design (v1 — на ревью)» | **Реализовано**: ангары, `busyUntilTick`, вылет по таймеру | ⚠️ Документ занижает |
| **TD-80-reputation.md** | «design (v1 — на ревью)» | **Закрыт** другой версией + `ReputationEngine` в коде | ⚠️ Документ занижает |
| **TD-81-utility-ai** | «design (v1 — на ревью)» | **Реализовано**: `NpcBrain`, `Consideration`, `RoleWeights` + тесты | ⚠️ Документ занижает |
| **TD-21** | «UX-слой не сделан» | **UX сделан**: `QuestActivityScreen.kt`, `ActivityDetailScreen.kt` | ⚠️ Документ занижает |
| **TD-110** | «Статус: open» | **Закрыт**: модули удалены, `StartMission` скипается валидатором | ⚠️ Документ занижает |
| **TD-22-f3-economy-design.md** | Имя файла — «TD-20.7 combat» | **Содержимое — TD-22 Ф3 Economy**. Совсем другой TD | 🔴 Имя файла врёт |
| **TD-219** | Обучение в JSON | **ЗАКРЫТ**: FLAG_NOT_SET в ConditionType, condition в d0_prologue, playerFlags в ActivitySlices.acceptLocked. SET_FLAG → PlayerState.flags через applyActions. Пропуск d0_prologue работает через start(). Тексты d0_prologue и d0_rules переписаны под новый UI. | ✅ |
| **TD-220a** | Удалена кнопка "Прочитать лог" из действий | **ЗАКРЫТ**: кнопка удалена из колонки ДЕЙСТВИЯ (QuestActivityScreen.kt:440-452) | ✅ Код в коммите |
| **TD-220b** | Добавлен Empty State в ChatLog | **ЗАКРЫТ**: ChatLog показывает подсказку при пустом логе (QuestActivityScreen.kt:1149-1162). Исправлен звук первого сообщения игрока. | ✅ Код в коммите |
| **TD-225** | Универсальный терминал (MessageType) | **ФИЧА НА БУДУЩЕЕ**: ChatLog рендерит только CHAT; COMBAT/SYSTEM/NARRATIVE — в будущем через `when(msg.type)` | — |
| **TD-226** | UI Themes (Шкурки) | **ФИЧА НА БУДУЩЕЕ**: цвета и шрифты захардкожены в Compose, `UiTheme` + `CompositionLocal` не реализованы | — |
| **TD-227** | Сетевой чат игроков | **ФИЧА НА БУДУЩЕЕ**: нет WebSocket-чата, `ChatLog` не подписан на сетевые события | — |
| **TD-228** | Бортовой компьютер (LLM) | **ФИЧА НА БУДУЩЕЕ**: нет панели «Связь с ИИ», LLM-интеграция в Фазе 6 | — |
| **TD-PHYS** | Своя физика столкновений (`:physics`) | **НЕ НАЧАТ**: столкновений нет, `AsteroidField` без логики. План — `docs/3D-ROADMAP.md` §5.12 Фаза 2, ADR — `docs/adr/001-custom-physics.md` | — |
| **TD-MODULE-DMG** | Правило «урон → прочность модуля» + `ModuleDestroyedEvent` | **НЕ НАЧАТ**: `moduleDamage` = 0 совпадений; модуль ломается только от форсажа. Задачи 0.4–0.6 плана | — |
| **TD-BRIDGE** | Мост «ядро → внешний рендер» + канал LLM | **ЧАСТИЧНО**: первый срез реализован и принят — `RenderSnapshot` в `:render-api`, `:render-bridge`, TCP-команды, `:render-lwjgl`; TC-PERF-001 PASS, TC-PERF-002 закрыт (30/100/250/1000 кораблей), TC-INT-001 PASS визуально. Остаются `LlmBackend` (канал B) и перенос остального Compose UI. ADR — `docs/adr/002-render-bridge-and-llm.md` | `docs/render-acceptance.md` |
| **TD-232** | Переключатель СЦЕНА/АРХИВ | **ЗАКРЫТ**: переключатель перенесён из вкладки над терминалом в кнопку в колонке ДЕЙСТВИЯ ("Прочитать архив n0de"). | ✅ Код в коммите |
| **TD-233** | Фикс экрана финала | **ЗАКРЫТ**: UI выкидывал на экран деталей после завершения квеста. Исправлено чтением restoredFinaleType из PlayerState.flags перед сменой экрана. | ✅ Код в коммите |
| **TD-234** | VerticalScrollbar в терминале | **ЗАКРЫТ**: добавлен видимый скроллбар с тёмной темой (ScrollbarStyle), исправлено обрезание длинных текстов. | ✅ Код в коммите |
| **TD-73** | «in progress, шаги 5-8 остались» | Частично верно, но `Main.kt` ~2200 строк — прогресс меньше заявленного | 🔴 Документ завышает |
| **AGENTS.md** | QuestEngine stub/QuestLoader в :slices-domain | **Удалён (TD-110)**: QuestEngine НЕ СУЩЕСТВУЕТ, QuestLoader не существует | 🔴 AGENTS.md врёт |
| **AGENTS.md** | RootSlicesFacade — API-слой для UI | **Удалён (TD-110 cleanup)**: RootSlicesFacade НЕ СУЩЕСТВУЕТ, API через RootSlices напрямую | 🔴 AGENTS.md врёт |
| **AGENTS.md** | ShipScreen — read-only ship info (TD-52 Фаза 1) | **689 строк полного лоадаута**: install/uninstall/swap/move/unlock/removeHull | 🔴 AGENTS.md занижает |

## Что делать дальше (5 пунктов для текущей фазы)

1. **Инвентарь → шаг 1** по `docs/INVENTORY-ROADMAP.md`: шаг 0 ✅ (ModuleWeaponResolverTest, 8 тестов), шаг 2 ✅ (ShipLoadoutService). Шаг 1 — 2–2.5 дня (миграция Recomputer + 33 JSON, сейвы НЕ нужны, версия 1).
2. **Фазовая машина боя (TD-156 / TD-20.6).** `tickRemaining` есть, переходов нет.
   Это дешёвый шаг (3–5 дней) и он разблокирует всё, что связано с `RESOLVING`.
3. **TD-108a** (effect-слоты) — только после шага 1 инвентаря. Иначе баффы
   будут вешать модификаторы в третий слой статов.
4. ~~**TD-88 TickScheduler**~~ ✅ **ЗАКРЫТ** — 93 теста, Stage B.
5. **Экономика (TD-22 Ф3) — переименовать файл `TD-22-f3-economy-design.md`** в
   `TD-22-f3-economy-design.md`, чтобы не искать бой там, где его нет.

**Не сейчас:** TD-113 (Action Registry) — полезно, но не блокирует; TD-50 (Composition) —
после контента; всё из «Фичи на будущее» — не трогать.
