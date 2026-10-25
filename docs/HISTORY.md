# OnCraft — История проекта

Хронология изменений. **Не является планом** — планы в
[`ROADMAP.md`](ROADMAP.md), статусы в [`TD-REGISTRY.md`](TD-REGISTRY.md).

Читать, когда нужно понять «почему так сделано», а не «что делать дальше».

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
