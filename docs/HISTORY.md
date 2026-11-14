# OnCraft — История проекта

Хронология изменений. **Не является планом** — планы в
[`ROADMAP.md`](ROADMAP.md), статусы в [`TD-REGISTRY.md`](TD-REGISTRY.md).

Читать, когда нужно понять «почему так сделано», а не «что делать дальше».

## Как устроен этот файл

Здесь не по коммиту на строку (их 999), а **по этапам**: каждый раздел —
связка «период → что появилось в архитектуре». Ранние этапы (сентябрь) даны
крупнее, поздние (октябрь) — детальнее, потому что свежие решения ещё влияют
на текущий код.

| Период | Коммитов | Суть |
|---|---:|---|
| 2026-09-17…09-22 | 151 | Зарождение ядра: модели, сейвы, ивенты, `:space-model`, `:content-validator` |
| 2026-09-23…09-30 | 146 | Combat MVP, UI-карта, slices-архитектура (TD-6c), Activity как единая система квестов |
| 2026-10-01…10-09 | 146 | Лоадаут корабля, первая TD-волна рефакторинга `Main.kt`, turn-based цикл (TD-63) |
| 2026-10-10…10-17 | 191 | Живой мир (TD-78/79/81), репутация (TD-80), персистентность (TD-83), Фаза 2 квестов |
| 2026-10-18…10-25 | 195 | Статы/социалка/финалы, INVENTORY, энергия модулей, TickScheduler, TD-230 реплей |
| 2026-10-26…11-09 | 144 | Визуал космоса (LOD, спрайты, 3D-каркасы), голограммы, SkSL. Долговечные модули и разрушение |
| 2026-11-01…11-09 | 126 | DX12-клиент рендера и звёздный каталог Hipparcos, тактическая лаборатория, B8-прототип UI, `ui-web`, детерминизм ядра |
| 2026-11-09…11-13 | 188 | Дельта-снапшоты рендера, TCP-транспорт коопа, слияние конфликтов Activity, распил `SystemSession` на сервисы, канон мира в `docs/WORLD-BIBLE.md` |
| **итого** | **1313** | Слияние всех веток в `main`, одна рабочая ветка |

**Всего:** 1313 коммитов, 2026-09-17 — 2026-11-13 (проверено `git rev-list --count HEAD`, 2026-11-13).

---

## 2026-11-13

| Что | Детали |
|---|---|
| **Дельта-снапшоты рендера** | `SnapshotDeltaBuilder` в `:render-api`: полный снапшот упирался в лимит строки 8 МиБ около 40 000 кораблей. Дельта несёт только мутабельные поля; паспорт корабля — нет. Включена флагом `deltaEnabled`, по умолчанию выключена |
| **Сетевой кооп** | Контракт в `:multiplayer-model`, TCP в `:multiplayer-engine`. Рукопожатие синхронное, доставка at-least-once, повтор гасится `MultiplayerInbox` |
| **Два сетевых канала (целевая архитектура)** | TCP — сервер ↔ тонкий клиент: лобби, приказы хода, результаты (потеря ломает состояние). UDP — между игроками в матче: позиции и ввод (потеря сглаживается). Реализован только TCP; UDP зарезервирован до офлайн-прототипа гонки или шутера |
| **Сеть → правила активности** | `RemoteActionApplier` переводит пять сетевых действий в вызовы `ActivitySlices`; дренаж в `GameLoop.loop()` до тиков, пачка до 1024 |
| **Слияние досок в коопе** | `ActivityMerge` сливает совместимое (`questStats` по максимуму, чат объединением) и сообщает о конфликте; локальная запись осталась авторитетной целиком |
| **Статус сессии для UI** | `CoopStatus` с `canAct` и `blockedReason`: решение «можно ли действовать» в одном месте |
| **Распил `SystemSession`** | 1617 → 1310 строк: `LootService`, `ModuleWearService`, `PilotSkills`, `NavigationSolver`, `CombatTurnCoordinator`, `HangarTransitionService` |
| **Детерминизм** | Сид мира читается из `-Doncraft.gameSeed`; `DeterminismGuardTest` не даёт вернуть `Random.Default`, `System.currentTimeMillis` и `UUID.randomUUID` в ядро |

---

## 2026-11-02

| Что | Детали |
|---|---|
| **Ядро отделено от рендера** | `:render-api` (версионированные DTO), `:render-bridge` (headless-ядро + TCP-мост), `:render-lwjgl` (внешний GL-клиент). ADR — `docs/adr/002-render-bridge-and-llm.md` |
| **`GameLoop` в `:slices-session`** | Тики больше не считает Compose: `runOnce()` без `delay`, тест — независимость числа тиков от FPS |
| **`FlightSession` без каст** | Интерфейс расширен (`playerShipId`, `instanceRegistry`, `setTransferNoticeSink`, `advanceTime`, `SessionConstants`); `grep SystemSession` в `ui-desktop/src/main` — только комментарии |
| **`advanceTime` вместо `tick(90)`** | Начисление часа за посадку/взлёт шло через `tick`, что прокручивало 90 боевых тиков. Теперь меняется только `GameTime` |
| **Приёмка моста** | TC-PERF-001 PASS (0,053 мс медиана). TC-PERF-002 закрыт: 30/100/250/1000 кораблей с VSync → ≈164 FPS, p95 ≈ 7,3 мс. TC-INT-001 — визуально — `docs/render-acceptance.md` |
| **Замеры без VSync** | `-Doncraft.render.vsync=false`: 1000 кораблей — 4456 FPS, 8000 — 513 FPS, 40 000 — 207 FPS. Первым ограничением становится размер JSON-сообщения (лимит 8 388 608 байт) |
| **Защита замера** | `RenderOptions.maxP95Ms` — стоп после двух секундных окон с p95 выше лимита; `LimitedLineReader` — лимит длины строки |
| **Финальный срез UI-развязки** | `world/LandingCoordinator.kt`, `combat/TurnResume.kt`, `UiGameLoopTest`, `GameLoopPhaseBoundaryTest` |

---

## 2026-10-31 — модульный OpenAL backend

| Что | Детали |
|---|---|
| **Единый аудио-контракт** | `:audio-engine` сохраняет фасад `AudioEngine` и добавляет `AudioBackend`, позиционный звук, независимые `AudioStreamHandle` и плейлисты. До установки реализации работает `NoopAudioBackend` |
| **OpenAL без привязки к UI** | `:audio-openal` подключается через `OpenAlBootstrap` только в `:ui-desktop` и `:render-lwjgl`. Один daemon-поток владеет device/context и AL-вызовами; общий пул — 32 источника |
| **Форматы и потоковое воспроизведение** | WAV, MP3, OGG и FLAC декодируются в PCM без JavaSound и `mp3spi`. Эффекты кэшируются, музыка и независимые потоки читаются порциями с round-robin планировщиком |
| **Музыка** | Основной канал поддерживает последовательные и seeded shuffle-плейлисты, repeat, next/previous; битый трек пропускается без остановки остальных источников |
| **Проверка** | 3 теста `:audio-engine` + 30 тестов `:audio-openal`, компиляция Compose/LWJGL входов. Opt-in `:audio-openal:openAlSmoke` дважды завершился с `OPENAL_SMOKE_OK` |

Спецификация и план: `docs/superpowers/specs/2026-10-31-openal-audio-backend-design.md`, `docs/superpowers/plans/2026-10-31-openal-audio-backend.md`.

---

## Документация: канон мира и чистка счётчиков

| Что | Детали |
|---|---|
| **`docs/WORLD-BIBLE.md`** | Единый канон мира вместо восьми разрозненных простыней. Шесть рас по одному шаблону: биология, общество, этика, язык, юмор, запреты, имена, локации, «что здесь нельзя», раскол → напарник → крючок. Плюс §7a «жёсткое и мягкое», §8 «Тень», §10 эталонный квест «Пыль» |
| **Канон для LLM** | §11 — бриф сценариста с запретом выдумывать имена, термины и детали мира вне библии |
| **Чистота текста** | §12 — правила против машинного стиля (тире, «не только… но и», тройные перечисления, выводы в конце раздела) |
| **Что не меняется** | §13 — правила и цена, хронология, тайны, обещания через флаги, имена. Расширять можно, отменять нельзя |
| **Индекс документации** | `docs/INDEX.md` получил WORLD-BIBLE в таблицу индекса и в порядок чтения

---

## 2026-10-26 — 2026-10-31: визуал космоса и голограммы

Последняя крупная волна до отделения рендера — всё про картинку, без изменения логики.

| Что | Детали |
|---|---|
| **3D-каркасы `Wire3D`** | `Vertex3D`/`Edge`/`Face`/`WireModel`, `rotateY`, `project`, `buildFrame`, backface culling + painter's по `avgZ` |
| **Голограммы модулей** | `HologramIcon`: заливка граней, три прохода свечения, flat shading от `normal` |
| **Тир — геометрия** | `wireModel(type, tier)`: Mk1 — один ствол, Mk2 — два, Mk3 — три + рёбра |
| **SkSL-шейдер** | `HologramShader` через `RuntimeEffect` + `nativeCanvas`; две причины «плоского квадрата» — premultiplied alpha и двойное смещение `u_origin` |
| **Корабль из слотов** | `shipWithModules`, мост `ShipModelBridge.modulesOf(ship, durabilityOf)` — сломанный модуль не даёт геометрии |
| **Обломки** | `theme/Debris.kt` — направление как хеш от `(tick, shipId, slotIndex)`, лимит `MAX_TRACKED_DEBRIS = 32` |
| **Псевдо-3D в полёте** | `bankDegrees` / `pitchDegrees` по разнице курса, `SplitSquash` — сжатие половин спрайта |
| **LOD и куллинг** | `ShipLod` (FULL/SPRITE/DOT) с гистерезисом, `LodConfig`, F3-оверлей `RenderStats` |
| **Спрайт-анимация** | `SpriteSheet`, взрыв 64 кадра, `ExplosionRenderer`, `LaserRenderer` с `BlendMode.Plus` |
| **Стенды** | `runDeformationSandbox`, `runModelEditor` — отдельные `JavaExec`-задачи |

**Урок этапа:** пиксельные тесты анимированного контента флаки — мерцание меняет `alpha` каждый кадр. Математику проверяем чистыми числами (`Wire3DTest`), до канваса — только «не падает и что-то рисует».

---

## 2026-10-10 — 2026-10-17: живой мир, репутация, Фаза 2 квестов

Самый плотный этап по замыслу: NPC перестали быть декорацией.

| Что | Детали |
|---|---|
| **TD-78 NPC AI** | Живой мир вне боя: NPC с состоянием в `PersistentInstance`, переживают enter/leave |
| **TD-81 Utility AI** | `NpcContext`, `Consideration`, `NpcBrain`, `RoleWeights`; Tier Trade/Flee/Pursue/Patrol/Idle |
| **TD-79/79a/79b** | Ангары, цикл Land/Takeoff, движущиеся цели, `WaitAt` следит за орбитой |
| **TD-80 репутация** | `factionOpinions`, witness-система (3e-1..3e-4), порог враждебности в одном месте |
| **TD-82 полёт** | Autopilot v3: dynamic turn rate + `sideGrip(0.9)`, без орбит |
| **TD-83 персистентность** | `InstanceRegistry` переживает save/load; `InstanceSaveSection` |
| **TD-86 сближение пиратов** | Reservation целеи — три пирата больше не летят в один корабль |
| **TD-22 quest-corelib** | CHOICE + `Choice.onComplete`, `sceneText`, `AuthorLineResolver`, 3 голоса (author/customer/compiler) |
| **TD-22 модули** | Система Халлов (`HullBlueprint`), масса модулей, engine-feel (accel/turn), 33 модуля с массой |
| **TD-22c лут** | `LootDrop`, grabRadius/pullSpeed, подбор через EventBus, обломки на карте |
| **TD-22a/b** | Сканер (`scannerPercent`), локатор (`interactionRadius`), ScanOverlay + RMB-меню |
| **UI: 3 колонки** | Терминал квеста в стиле КР2, ambient events, дебриф |

**Фаза 2 квестов** (2026-10-17): 7 финалов протестированы, stat-engine, social-engine,
`FinaleResolver` с строгим приоритетом.

---

## 2026-10-01 — 2026-10-09: лоадаут корабля и turn-based

| Что | Детали |
|---|---|
| **TD-52 ShipScreen** | Ф1: read-only → Ф2: install/uninstall/swap/move/unlock, hex-сетка слотов |
| **TD-52 DnD** | Drag-and-drop слот→слот и слот→инвентарь, ghost overlay, hit-test |
| **TD-21.6** | Hub-диалог через overlay, turn-in flow, `PlayerStateChangedEvent` для live UI |
| **TD-6c финал** | `RootSlicesFacade` удалён (30 ext → 0), ~50 call site мигрированы |
| **TD-73/74** | Разбиение `Main.kt`: `SystemViewState`, `NavigationState`, `QuestDialogueState`, `AppShellState`, `MapInputController`, `SpriteDrawing` |
| **TD-63 turn-based** | `WorldPhase`, `startTurn`, `CombatSession` влит в `SystemSession`, unified Turn/Space |
| **TD-65 управление** | ЛКМ — только waypoint, радиальное RMB-меню, camera centering (C/H/X/Z/F) |
| **TD-15** | `TickConfig` 30Гц/60FPS, `TickAccumulator`, разделение логики и рендера |

---

## 2026-09-23 — 2026-09-30: combat MVP и slices

| Что | Детали |
|---|---|
| **TD-20.0a** | `:combat-model` (CombatState, CombatPhase, CombatPlan) + `:combat-engine` |
| **TD-20.0c/d** | Камера с follow/zoom, float-рендер (плавность на 30x), `RenderState`/`CameraState` |
| **TD-4** | `:space-model` единый: StarSystem/Planet/Moon, `:grid-model` удалён |
| **TD-18** | `:content-validator`: referential integrity, 4 уровня проверки |
| **TD-6c** | **Slices-архитектура**: `:slices-core/content/registry/domain/player/session/root`, `RootSlices.bootstrap` |
| **TD-21** | `:activity-model` + `:activity-engine`: Activity/Step/Condition/Action/Choice, `ActivitySlices` (Channel+Mutex) |
| **События** | 100+ типов `GameEvent`, `InMemoryEventBus` с ring-buffer 1000 |

---

## 2026-09-17 — 2026-09-22: зарождение ядра

Первый коммит: **2026-09-17** — «OnCraft v0.1.0 (7 days) — playable tactical combat + GUI + audio + MainMenu».

| Что | Детали |
|---|---|
| **Модули** | `:entity-model`, `:template-model`, `:item-model`, `:inventory-model`, `:character-model`, `:ship-model` |
| **Слои** | `:core` (AssetRef, Result), `:event-model`/`:event-engine`, `:tick-model`, `:i18n` (10 языков) |
| **Сейвы** | Миграции v1→v2→v3, атомарная запись, checkpoint после рисковых операций |
| **Квесты (legacy)** | `:quest-model` + parser `.qm` — позже удалены в TD-110 |
| **CLI** | Полный игровой цикл: полёт, посадка, facility, взлёт, квест |
| **GUI** | Compose Desktop: GalaxyMap → SystemMap → Planet → Facility → Dialogue |

---

## 2026-10-25

| Что | Детали |
|---|---|
| **DoT-эффекты** | `DamageOverTime` на `ShipInSpace.effects`, конвейер `DamagePipeline`, не стакается по типу |
| **Посадка в любую точку** | `nearestLandingPoint` ведёт к ближайшей точке зоны, а не в центр |
| **Гиперпрыжок NPC** | `NpcGoal.JumpTo` наконец обрабатывается; прилёт со стороны исходной системы |
| **Репутация с затуханием** | −10 за убийство, +1/час с планкой −80, пороги −100 (вражда) и −80 (рынок) |
| **Материализация прибывших** | Корень: `alive()` не пропускал `FLED` — ни один перелёт не продвигался |
| **Плотность NPC** | `NPC_PER_HANGAR` 2 → 6 (≈50 на систему), конфигурируется через `-Doncraft.npcPerHangar` |
| **Зоны гиперпрыжка** | `JumpZoneGeometry` — направление из `galaxyCoordinates` |
| **UI: тема и магазин** | `OnCraftTheme`, `ScanlineOverlay`, 3D-голограммы на `Wire3D`, фиолетовые кнопки |
| **LOD и куллинг** | `LodConfig`, гистерезис, F3-оверлей, `RenderStats` |
| **Спрайт-листы** | `SpriteSheet`, взрыв 64 кадра, Split-Sprite Squash для крена |
| **Побег NPC — три дефекта** | (1) нет угрозы, но flee = 0.9 → вечная паника; (2) пираты убегали от пиратов (нет фильтра фракции); (3) `NpcBrainLog` включён по умолчанию — тысячи строк в секунду |
| **GUI-лог прыжков** | `TransferNotice`: `raider_mk2 → sirius` / `исчез (за границей)` — молчаливый `despawn` больше не молчит |
| **ACTIVITY Фаза 3: финалы как данные** | `FinaleCondition` (13 типов), `FinaleRule`, `finaleRules` в JSON, `DataDrivenFinaleResolver` с откатом на старый путь. 8-й финал = JSON |
| **NPC не садились — двойное движение** | Ветка дрейфа двигала `coordinates` И ставила `velocity`; `flightEngine.tick()` двигал второй раз |
| **TD-235 записан** | Эфир (NPC↔NPC) и оклик (игрок↔NPC): дизайн готов, MVP 1–1.5 недели |
| **Посадка NPC — две причины** | (1) дрейф двигал `coordinates` И `velocity` — корабль проезжал двойное расстояние; (2) координаты читались из устаревшей переменной. Порог завершения 75 → `× 2.0 = 100` |
| **TD-235 записан** | Эфир и оклик NPC: реплики на базе `ChatMessage` + `MessageType`. Владелец: это часть активного мира, приоритет после Playable Slice |

**Тесты:** 2135 (два падения в `QuestMonteCarloTest` — баланс генератора, не резолвер).

---

## 2026-10-24

| Что | Детали |
|---|---|
| **TD-88 TickScheduler** | `ScheduledTask` + `TickScheduler` + `CombatTickTask` + `RepairDroidTask`, 93 теста, Stage B |
| **LOD мира** | `LodManager`, `NpcDescriptor`, `WorldAggregateTicker` вместо NOOP |

---

## 2026-10-23

| Что | Детали |
|---|---|
| **TD-230** | Лог команд + автосейв + реплей. Новый модуль `:replay-model`. Детерминизм: `sortedBy` вместо порядка `Map` |
| **TD-140, TD-213/214** | `questStats` при accept, задержка чата, фолбэк `pendingChat` |
| **TD-22 Ф3a** | `MarketAccess`: гейт `minTier` в домене, 22 оффера с тирами |
| **Найдено ревью** | Два дефекта класса «домен меняется — UI не знает» (`systemId`, `pendingChat`) |

---

## 2026-10-21

| Что | Детали |
|---|---|
| **INVENTORY шаги 0, 2** | `ModuleWeaponResolverTest`, `ShipLoadoutService` |
| **Боевые тесты** | `CombatEngineResolveFireTest` (9), фикс дубля `WeaponFiredEvent` |
| **Энергия модулей** | `Slot.energyAllocation`, износ при форсаже, HUD-панель |
| **Корпус — слот в центре** | `SlotType.HULL`, снятие только в доке |
| **TD-219..234** | `questStats`, UI чата, навигация |

---

## 2026-10-20

**v14.1: Ревизия документов** — ROADMAP/AI_CONTEXT/GALAXY обновлены по коду.

---

## 2026-10-19

**TD-164..TD-218:** ChatMessage UI — живой терминал с пузырями, печатной машинкой,
night banter, фолбэк `flushPendingChat`.

---

## 2026-10-18 — v14.0: Фаза 2 завершена

| TD | Что |
|---|---|
| TD-110 | Legacy quests полностью удалены (`quest-model`, `parser-qm`, `mission-*`, `ui-cli`) |
| TD-116 | `social-model` + `social-engine` (help, lie, steal, silent, witness) |
| TD-117 | `stat-model` + `stat-engine` (d20 rolls, crits, fails, thresholds) |
| TD-118 | Activity fields extended (`statConfigId`, `socialConfigId`, `botStats`) |
| TD-119 | `SocialEngine`, `SocialApplier`, `SocialSessionOrchestrator` |
| TD-120 | `StatEngine` |
| TD-121 | `FinaleResolver` (7 финалов, strict priority) |
| TD-122 | UI QuestLog (терминал КР2, 3 колонки) |
| TD-123 | UI Stats/Sleep (StatusPanel, burnout alerts) |
| TD-124 | Playtest (corelib end-to-end) |
| TD-125 | Lore/Replay/HUD |
| — | EXE собран, `*.zip` в `.gitignore` |
| — | Ревизия техдолга: полный `./gradlew test` — 1308 тестов |

---

## Решения, принятые в v14.0

| Вопрос | Решение |
|---|---|
| Legacy квесты | Удалены полностью (TD-110). Осталась Activity-система |
| Статы | d20: crits 19–20, fails 1–2, thresholds в stat-config |
| Социалка | help +15, lie +5 (риск), steal −10..+15 (риск), silent, witness |
| Выгорание | max 200, forced finale >100, sleep stability rolls |
| Финалы | 7 endings, strict priority |
| Author Lines | 3 голоса: [author], [customer], [compiler], с fallback |
| Боты | passive stat growth per day, `botStats` в `ActiveActivity` |
| UI | терминал КР2: 3 колонки, `SocialWizardPanel`, `StatusPanel` |
| EXE | `:ui-desktop:createDistributable`, `content/` рядом с .exe |

---

## Изменения v14.0 (архив)

v14.0 — последняя крупная ревизия перед переходом на Activity-систему.
Legacy-квесты (quest-model, parser-qm, mission-engine) удалены, всё
переведено на `Activity` + `PlayerState.flags` + `questStats`.
