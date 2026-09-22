markdown
# OnCraft — AI Context (2026-09-22, v4.8)

> Скидывать первым сообщением в новой сессии.
> Обновлён: орбиты, луны, кооп v3, modding, UI-blueprint, TD-6a, Фаза A,
> TD-15 (полностью), TD-18 L1+L4, save v1, combat design, blueprint-fallback.

## TL;DR

- **Проект:** OnCraft — космическая RPG в духе Space Rangers 2 + LLM + кооп.
- **Путь:** `C:\Users\User\IdeaProjects\oncraft`
- **Стек:** Kotlin 2.1.20, JVM 17, Gradle 8.13, Jackson 2.18, JLine 3.29, Compose Desktop 1.7.3
- **Терминал:** PowerShell 5.1, UTF-8 через `chcp 65001`
- **Состояние:** 45+ модулей, 900+ тестов, играбельный CLI + GUI
- **Фазы:** 0 ✅, 1 ✅, 2 ✅, 3 ⚪ (Бой — следующий)
- **Закрыто:** TD-6a, Фаза A (7 багов), TD-15 (полностью), TD-27, TD-18 L1+L4, warning-fixes, save v1
- **Следующее:** TD-4 → TD-5 → TD-8 → TD-19 → TD-20 → TD-20.1
- **Ядро проекта:** модульность всего. Любой элемент — blueprint. Редактируемый UI. Собери что хочешь быстро. См. §2.0.
- **Фокус контента:** Sol + мини-полигон (3-4 системы). См. §2.1.
- **Позиционирование:** «Space Rangers 2 + кооп». Не MMO. Платформа, не игра.
- **Особенность:** GigaCode ошибается → проверять Get-Content.

---

## 1. ЧТО РАБОТАЕТ

**Ядро:** квесты (.qm/.qmm), формулы, i18n EN+RU, галактика (6 систем), NPC, blueprint'ы (11), миссии (4), диалоги (1), player state, save/load (v1), EventBus (18+ типов).

**Орбиты и луны:** детерминированы от tick, `positionAt(tick)` во всех рендерах, `MoonLocation` + `Planet.moons`, landing end-to-end, breadcrumb с луной (TD-2).

**Flight:** векторный автопилот, lead pursuit (TD-16 ✅), render interpolation, `canLand` + проверка дистанции (TD-1b), `safeSpeed`.

**GUI:** все экраны (Galaxy/System/Planet/Facility/Dialogue/Quest/Mission), HUD с кнопками скорости + Pause (TD-15.4, TD-27), Logic 30 Hz / Render 60 FPS (TD-15.3), auto-approach, session cache.

**CLI:** все команды, только ASCII (TD-1c), `land` с проверкой (TD-1b), `system` на планете/луне (TD-3). **QuestCli.kt: 1951 → 1480** (TD-6a).

**TickAccumulator (TD-15.5):**
- `:tick-model/TickAccumulator.kt` — чистая функция `step(gameSpeed): StepResult`.
- 10 юнит-тестов.
- В GUI: accumulator персистится в `rememberUpdatedState` при смене скорости.

**Content validation (TD-18):**
- `:content-validator` модуль — `ContentSnapshot`, `ValidationIssue`, `ValidationReport`, `Severity`, `FixHint`, `FixAction`, `ContentValidator`.
- Валидаторы: `MissionValidator`, `BlueprintValidator`, `FactionValidator`, `DuplicateIdValidator`.
- L1 Startup в `AppContext`: fail-safe, skip битого, warning в stderr.
- L4 Save: `PlayerState.brokenRefs` — пометка, не удаление.

**CLI vs GUI:**
- **CLI = отладка.** Мой инструмент. Не UX-продукт.
- **GUI = игра.** Всё UX — здесь.
- Общая логика в :app. Оба клиента через `ctx`.

---

## 2. КЛЮЧЕВЫЕ АРХИТЕКТУРНЫЕ РЕШЕНИЯ

### 2.0 Определение проекта

**Модульность всего. Редактируемый UI поверх. Собери что хочешь быстро.**

**Каждый элемент — blueprint:**
галактика, системы, планеты, луны, базы, корабли, корпуса, модули, оружие, артефакты, скиллы, персонажи, UI.

**Fallback chain:** `custom → standard → default[type] → crash`.

**Источник blueprint'а не важен:** руки / мод / AI — один формат, один пайплайн.

**Граница:**
- **Ядро (код):** физика, логика боя, AI поведения, расчёты.
- **Обёртка (blueprint):** контент, UI, вид Canvas-экранов.

**Модель:** Minecraft / Skyrim / Factorio / RimWorld.

**CLI и GUI:**
- CLI — инструмент отладки. Минимум UX, максимум контроля.
- GUI — игровой клиент. Весь UX — здесь.
- Общая логика в :app. Оба клиента через `ctx`.
- TD-6b (рефакторинг QuestCli) — по мере необходимости.

### 2.1 Мини-полигон: Sol + 3-4 системы

**Sol — vertical slice.** Эталон всех механик.

**Мини-полигон (4 системы):**
- **Sol** — hub, обитаемая, стартовая.
- **Alpha Centauri** — конкурент Sol.
- **Sirius** — торговый узел.
- **Ironhold** — пиратская зона.

**Зачем не одна Sol:** топливо, экономика, квесты с перелётами, фракции, события, NPC между системами.

**Когда:** Sol параллельно TD-8/19/20, 3 остальные после TD-20 при TD-23.

### Ключевые решения

**Детерминизм:** орбиты от tick, seeded RNG, playerId в событиях.
**Result<T>:** `org.oncraft.core.errors.Result`, без исключений.
**Save:** Map<String, JsonNode>, unknown sections preserved, atomic write.
**Data-driven:** JSON везде.
**Два клиента:** CLI + GUI, общая логика в :app.
**CLI-хендлеры:** класс с `ctx: CliContext` + callbacks.
**i18n store:** runtime читает **ТОЛЬКО** `i18n/src/main/resources/i18n/messages_<locale>.properties`. `core/messages_*.properties` — **мёртвый store**.
**Tick rate:** LogicTick = 30 Hz, RenderFPS = 60. `TickConfig` — единственный источник правды.
**PausePolicy:** enum в `:tick-model` (ALWAYS / IN_GAME_ONLY / NEVER).
**Хост-авторитет:** в коопе мир, скорость игры, Resolution — на хосте.

### 2.x Blueprint taxonomy — три уровня

1. **Content blueprint** (`content.blueprint`) — ShipBlueprint, ModuleBlueprint, WeaponBlueprint, SystemBlueprint, PlanetBlueprint.
2. **Asset blueprint** (`asset.blueprint`) — AssetRef { custom, fallback }.
3. **UI blueprint** (`ui.blueprint`) — ScreenBlueprint. Fallback → hardcoded Compose.

**Fallback chain:** `custom (mod) → standard (base game) → default[type] → crash`.

**Blueprint — stateless. Save — stateful.**
- Blueprint = шаблон. Save ссылается на `id`.
- **Исключение:** миссии — stateful. Save wins.

**Blueprint — конструктор, не framework.**
Мододел кладёт JSON с `type + id + один стат` — остальное система берёт из `default[type]`.
**Проверка UX:** добавить корабль за 5 минут без документации.

**Template ≠ instance.**
`ShipBlueprint` (template) ≠ `Ship` (runtime).

**`:content-validator` — модуль валидации (TD-18).**
- `ContentSnapshot` — snapshot ids.
- `ValidationIssue` / `ValidationReport` / `Severity` / `FixHint` / `FixAction`.
- Валидаторы: `MissionValidator`, `BlueprintValidator`, `FactionValidator`, `DuplicateIdValidator`.
- Интеграция в `AppContext` (L1 startup): fail-safe, skip битого, warning в stderr.
- `PlayerState.brokenRefs: List<String>` (L4 save): битые ссылки помечаются, не удаляются.
- **Никогда не вайпать save. Всегда repair.**

---

## 3. ПРАВИЛА ПРОЕКТА

**Общие:**
- Только ASCII в CLI и properties.
- Плейсхолдеры {0}, не %s.
- НЕ @JsonCreator в data-классах.
- @get:JsonIgnore на computed getters.
- Иммутабельные состояния.
- Имена тестов — только буквы/цифры/подчёркивания.
- Не вызывать движки из Compose напрямую. Только через `ctx`.
- **1 баг = 1 коммит.**
- **Design note перед реализацией сложных TD.**

**Инструменты:**
- НЕ использовать PowerShell для `.properties` (только IntelliJ / GigaCode edit / `.NET WriteAllText`).
- `Remove-Item build` + `clean build --rerun-tasks` при изменениях в resources.
- Закрыть GUI перед clean.
- **PowerShell .NET `File::ReadAllBytes` требует `Resolve-Path`.**
- **GigaCode галлюцинирует** — всегда `Get-Content` из диска.
- **НЕ трогать `core/src/main/resources/messages_*.properties`.**
- Не перезаписывать файлы целиком без запроса.
- Не долбить GigaCode 5+ итераций.

**Архитектурные инварианты:**
- Не хардкодить tick rate — `TickConfig.LOGIC_HZ`.
- **Не путать логику и визуал** — ускорение только визуальное.
- **Не выдумывать механики** — «ремонт энергией», «перегрев» не существуют.
- Не делать X/Y/Z распределение — реактор + ползунки.
- Не давать щиту энергию — щит это HP + % блок.
- Не делать blueprint фреймворком — это конструктор.
- Не доводить ScreenBlueprint до Turing-complete — 20% хардкод ок.
- **Не blueprint'ить логику Canvas-экранов** — только обёртку.
- Не хардкодить контент — только blueprint.
- **Ядро — код. Обёртка — blueprint.**
- Не делать unified save.
- Не удалять системы из content без валидации (TD-18).
- Blueprint stateless. Миссии stateful.

**Кооп-инварианты:**
- **Не считать бой на клиентах** — только хост.
- **Не делать автоматических таймаутов в коопе** — хост решает вручную.
- Мир физический — единый, хоста.
- **Миссии per-player. Никакой сшивки.** Divinity-style.

**Продуктовые:**
- Не продавать за $5. Не DRM. Не воевать с пиратами.
- Не обещать LLM как primary hook.
- Не ломать tone — «серый космос».
- Не начинать кооп до боя.
- Не гнать контент до ядра (30 систем до Sol-эталона).
- Solo-first. Solo полноценен. Кооп — опция.

---

## 4. ТЕХНИЧЕСКИЕ ДОЛГИ

### ✅ ЗАКРЫТО (сессии 2026-09-21 — 2026-09-22)

- TD-1b, TD-1c, TD-2, TD-3, TD-6a, TD-15.1–15.4b, TD-16, TD-27, TD-29, TD-30, TD-31.
- Warning-fixes: TimeScale `@ConsistentCopyVisibility`, FlightSession param `cmd` → `command`, Parameter dead null-check, Main null-check.
- FormulaTest: `|` → `_` в именах тестов.
- Save reset: format v1, миграции v1→v4 удалены (save ещё нет).

### 🟠 В РАБОТЕ

**TD-18: Content referential integrity (~75% готово).**
- **L1 Startup validation** ✅ — `:content-validator`, интеграция в AppContext.
- **L4 Save validation** ✅ — `PlayerState.brokenRefs`, never wipe.
- **18.5c DialogueValidator** ⏸ отложено (в контенте 1 диалог).
- **L2 Pre-generation** ⏸ Фаза F.
- **L3 Runtime fallback (ContentResolver)** ⏸ отложено.
- Работает: duplicate ids, mission→system/planet/facility, blueprint→faction, faction→faction.
- Осталось: 18.5c, L2, L3, интеграционные тесты.
Остаток: 3-4 часа. Риск: 🟢 низкий.

### 🔴 КРИТИЧНО ДО БОЯ

**TD-4: Дублирование grid vs galaxy.**
`content/systems/sol.json` + `app/src/main/resources/galaxy/milky_way.json`.
Одна система — два файла. Уже разъехались.
Оценка: 2-4 дня. Риск: 🔴 высокий. **СЛЕДУЮЩЕЕ.**

**TD-5: @JsonCreator в galaxy-model.**
Planet, StarSystem, Galaxy, Facility, Route.
1 день, 🔴.

**TD-8: Корабли как data-driven система.**
- `ShipBlueprint`: id, name, tier (позже), image { custom, fallback }, slots { type, index, position }, baseHp, baseMass, holdCapacity.
- `ModuleBlueprint`: type, tier, stats, slotCompatibility.
- `Loadout`: какие модули в каких слотах. Save = JSON.
- **Hangar:** у игрока много корпусов. `Player.activeShipId` в save.
- **Late-game = просто большие корпуса.**
- Единый asset-system.
3-4 дня, 🟡.

**TD-19: Data-driven оружие.**
`WeaponBlueprint`: damage, range, fireRate, energyCost (M), projectileSpeed, initiative (только оружие влияет), critSystemBias, autoRetarget (default false), overdriveEffect (заглушка).
1-2 дня, 🟢.

**TD-20: Combat engine (Фаза 3).**
См. §7 и `docs/combat-design-draft.md`.
Компоненты: TurnEngine, EnergySystem (реактор+ползунки), DamageSystem, AITargeting, AIPilot, CoopTurnManager.
**MVP-scope §7.12. Сетевой контракт §7.13 — заложить сразу.**
4 недели, 🔴.

**TD-20.1: Combat deep-repair + артефакты.**
Регенератор обшивки, робот-ремонтник, артефакты. Большие корпуса. Реальные overdrive-эффекты. Пресеты.
2-3 недели, 🟢.

### 🟠 АРХИТЕКТУРНЫЙ ДОЛГ

- **TD-6b:** дорефакторить QuestCli. После боя.
- **TD-7:** safeSpeed формула. 4 часа.
- **TD-35:** Co-op. 4.5–5.5 недель, 🟡. См. §6.
- **TD-36:** UI Blueprint. 1-2 недели.

### 🟡 ФИЗИКА / ГЕЙМПЛЕЙ

TD-9 (game_time save), TD-10 (WorldTick), TD-17 (canLand хрупко), TD-21 (player stats).

**Save (уточнения — не сейчас):**
- Save-1: автосейв — 2-3 ч.
- Save-2: ротация save (3 копии) — 1-2 ч.
- Save-3: content version в save — 2-3 ч.
- Save-4: Save UI — 4-6 ч.
- **Сделано:** формат v1, миграции удалены.
- **Принцип:** player save — священен. Никогда не вайпать. Broken-flag, не delete.

### 🟢 ФИЧИ (после боя)

TD-22 (магазин), TD-23 (экономика), TD-24 (AI NPC), TD-25 (типы систем), TD-26 (zoom), TD-28 (moon facilities).

### 🎨 ВИЗУАЛ

TD-32 (спрайты планет), TD-33 (спрайты кораблей), TD-34 (чёрная дыра).

### Открытые

- **TD-8.x:** идеал-класс — сущность или «самый большой корпус»? (§7.4 vs §14)
- **TD-20.x:** пресеты энергии, эффекты overdrive, лут после боя.
- **TD-21:** список навыков пилота.
- **TD-35:** двое в разных системах, один вступает в бой.
- **TD-36:** глубина blueprint'а обёрток Canvas.

---

## 5. ПОРЯДОК РАБОТ

### Фазы (порядок):
1. ~~**TD-15**~~ ✅, ~~**TD-18** (L1+L4)~~ ✅ — остаток TD-18 (18.5c, L2, L3) после TD-8.
2. **TD-4** (2-4 дня, 🔴): единая модель grid/galaxy. ← СЛЕДУЮЩЕЕ
3. **TD-5** (1 день): @JsonCreator.
4. **TD-8** (3-4 дня): blueprint-система + asset-fallback.
5. **TD-19** (1-2 дня) → **TD-20** (4 нед, 🔴) → **TD-20.1** (2-3 нед, 🟢).
6. **После боя** (4-6 нед): TD-6b, TD-36, TD-22. **Мини-полигон:** Sol + 3 системы.
7. **Живой мир** (4-6 нед): TD-23, TD-24, TD-21, TD-25, TD-26, TD-28.
8. **Контент** (месяцы): расширение до 20-30 систем.
9. **Кооп** (4.5–5.5 нед, 🟡): TD-35.
10. **Director + LLM** (8-10 нед).
11. **UI полный** (7-9 нед).
12. **Network + Platform** (2-3 мес).

**До играбельного боя: 6-8 недель.**
**До Steam-готов: 4-6 месяцев.**
**До 1.0: 12-18 месяцев.**

**Критические зависимости:**
1. TD-15 → TD-20. ✅
2. TD-18 → массовая генерация. ✅ L1+L4
3. TD-8 → TD-22.
4. TD-19 → TD-20.
5. TD-4 → 20+ систем.
6. TD-23 → TD-24.
7. TD-35 после боя.
8. TD-36 до массового UI.
9. LLM после ядра.
10. TD-20 → TD-20.1.
11. **Полигон (4 системы) → расширение (20-30).**

---

## 6. CO-OP DESIGN (TD-35, Фаза 9)

### 6.0 Что это за мир

> **Space Rangers 2 + друзья.**

Не ММО. **Кооп-кампания для друзей.** Каждый — свой корабль, прогресс, история.
**Analogies:** Divinity OS 2, Borderlands, Deep Rock Galactic, Valheim.

**Solo-first.** Solo полноценен. Кооп — опция.

### 6.1 Мир — единый, хоста. Миссии — личные.

**Мир (SHARED):** NPC, станции, орбиты, события, фракции, экономика. Blueprint'ы — у хоста.
Системы без игроков не симулируются (lazy).

**Персонажи (PER-PLAYER):** кредиты, инвентарь, корабль, квесты, NpcRelation, stats.

**Мир — две части:**
- **Физический** (SHARED): орбиты, станции, экономика, NPC-местоположение.
- **Сюжетный** (PER-PLAYER): состояния квестов, квестовые NPC, диалоговые флаги.

**У каждого игрока свой экран. Время общее.**

### 6.2 Миссии — личные. Мир — общий. Divinity-style.

A прошёл квест → у A NPC «спасён». B ещё ищет → у B NPC «пропал».
**Оба видят свои версии.** Никакой сшивки.

**`once_global` — УБРАН.** Остаётся:
- `repeatable` — сколько угодно.
- `once_per_player` — один раз на игрока.

**Совместное прохождение — только со старта.**
- Оба на шаге 0 → проходят вместе.
- Разные шаги → каждый свою версию.
- **Откат/отмена:** A может откатить Q на шаг 0. Прогресс — цена.

### 6.3 Миссии вместе — только со старта
Оба в сцене + оба взяли Q **одновременно с шага 0** → синхронно.
Инвентарь у каждого свой.

### 6.4 Save — у каждого свой
Не для античита — для независимости. Хост вылетел → B продолжает solo.

```json
{
  "playerId": "player_a",
  "personal": { "credits", "quests", "stats", "npcRelations", "inventory", "brokenRefs" },
  "worldSnapshot": { "currentSystemId", "factions", "worldEvents" },
  "history": [ ... append-only events ... ]
}
```

### 6.5 History log — per-player + merge
Append-only + merge по timestamp+eventId.

### 6.6 Quest scope
- `repeatable`, `once_per_player`.
- **`QuestState` хранит counter, не булев флаг.**
- `completedCount: Int` — сколько раз пройдено.
- Проверка «проходил» = `completedCount >= 1`.
- **Одна цифра вместо массива прохождений** — проще save.

### 6.7 LLM-роли
Нарратор / Директор / Бортовой. Только на хосте.

### 6.8 Anti-cheat — НЕТ
Друзья, не ММО.

### 6.9 Пауза, время, управление
Время ОБЩЕЕ. Скорость игры — только хост. Пауза — любой игрок.

**AFK:**

| Состояние | Поведение |
|---|---|
| AFK + ход нажат | Резолвим как есть. |
| AFK + автоподтверждение ON | Авто-резолв, AI-play. |
| AFK + автоподтверждение OFF + ход не нажат | Ждём. |
| Хост принудительно AFK'нул | AI-play до возврата. |

Никаких автоматических таймаутов. Хост решает вручную.

### 6.10 Подзадачи TD-35
- TD-35a: scope на квестах — 1 день
- TD-35b: Player-owned save — 2-3 дня
- TD-35e: History log + merge — 3-5 дней
- TD-35f: WorldEvent vs PlayerEvent — 2 дня
- TD-35g: AppContext → interface — 1 неделя
- TD-35h: Sync + Solo/Co-op transition — 1-2 недели
- TD-35i: UI (lobby, HUD, shared pause) — 3-5 дней

Итого: 4.5–5.5 недель. Риск 🟡.

### 6.11 Ключевые правила
1. Мир — единый, хоста.
2. Персонажи — личные.
3. Миссии — личные. Никакой сшивки.
4. Save — у каждого свой.
5. Совместное прохождение — только со старта.
6. LLM — только на хосте.
7. Никакого античита.
8. Время, скорость, пауза — общие. Скорость = хост. Пауза = любой.
9. Мир = хост. Экраны = у каждого свои.
10. Solo-first.

### 6.12 Что заложено (~60%)
playerId в events, PlayerState отдельно, NpcRelation личные, EventBus, SaveMigrator, suspend API, MultiplayerEngine каркас, **`brokenRefs` (TD-18 L4)**.

---

## 7. COMBAT DESIGN (TD-19/TD-20/TD-20.1)

Полный draft: `docs/combat-design-draft.md`.

### 7.0 Философия
**Пошаговый, тактический, инженерный.**
**Три слова:** энергия, повреждения, кооп.

**Кривая сложности:**
- Ранняя: 1-2 модуля → КР2.
- Середина: 3-5 модулей → выбор.
- Лейт: 6-10+ → микроменеджмент, пресеты.

### 7.1 Референс: Space Rangers 2
**Берём:** пошаговый, автонаведение, инициатива, HP=грузоподъёмность, скорость от массы.
**Не берём:** QWER, ручное наведение, real-time, 100+ кораблей.

### 7.2 Энергия: Реактор + модули
- **Реактор** — модуль с ёмкостью N.
- **Каждый модуль** потребляет M.
- **Ползунок на каждый модуль:** overdrive / норма / off.
- **Если M_total > N:** дебаф равномерно `(M_total − N) / M_total`.
- **Overdrive** — заглушки в MVP.

**Щит:** модуль с HP, блокирует X%. HP=0 → не работает.

**Убрано:** X/Y/Z распределение.

### 7.3 Модульные повреждения + ремонт
- Попадания бьют **в конкретную систему**.
- **Модуль на 0 HP = не работает.**
- Ремонт в бою — только через модули (регенератор, робот).
- Цель умерла → авто-retarget по умолчанию НЕТ.

### 7.4 Корпус и слоты
- Корпус определяет N слотов.
- Late-game = большие корпуса.
- **Открытый вопрос:** идеал-класс (§14).

### 7.5 Модули
**Базовые:** двигатель, бензобак, щит, радар, сканер.
**Боевые:** оружие ×6, реактор, регенератор обшивки, робот-ремонтник.
**Специальные:** захват, артефакты.

### 7.6 Plan/Resolution + Авто/Тактика

**Авто:** корабли маневрируют, идёт real-time визуально.
**Тактика:** пауза, распределение энергии, назначение целей.

**Раунд:**
- **Planning:** параллельно, цели меняются свободно.
- **Resolution:** по кнопке хоста, мгновенно, resolved events.

**Инициатива** — только от оружия.

### 7.7 Weapon targeting UI
1. Клик на орудие → зелёное.
2. Клик на врага → наведено.
3. Кнопка «Начать ход» → выстрелы по инициативе.

**Автонаведение** — галочка per-weapon (default off).

### 7.8 Asset-system
Единый паттерн: корабли, модули, планеты, UI.
Fallback: custom → standard → default[type] → crash.

### 7.9 Кооп-пошаговый бой
2-4 игрока, каждый — свой корабль.

### 7.10 Формула
**A + B = C.** Энергия + повреждения = естественная роль.

### 7.11 Решённые вопросы
- Скорость Resolution: визуальный множитель, в коопе только хост.
- Отмена: часть Planning.
- AFK: §6.9.
- Перегрев: нет.
- Автонаведение: галочка per-weapon.
- Сетевой контракт: §7.13.

### 7.12 MVP-scope

| Слой | TD-20 (MVP) | TD-20.1 |
|---|---|---|
| Энергия | Реактор + ползунки | — |
| Щит | HP + блок X% | — |
| Модули | Попадание, 0 HP = off | — |
| Ремонт | В доке | Регенератор, робот |
| Корпуса | Базовые | Большие |
| Артефакты | — | Поверх модулей |
| Автонаведение | Галочка | — |
| Overdrive | Механизм+заглушки | Реальные эффекты |
| Пресеты | — | Лейт-гейм |

### 7.13 Сетевой контракт боя
1. Хост-авторитет.
2. Seeded RNG: `(turnNumber, actorId, weaponId)`.
3. Resolve-then-render.
4. Скорость игры — только хост.
5. Planning без таймаута.
6. Отмена — только Planning.

---

## 8. UI BLUEPRINT (TD-36)

**ScreenBlueprint** — JSON-описание экрана. Один `BlueprintRenderer` в Compose.

**Что blueprint'ить:** меню, списки, формы, диалоги, PlanetScreen, FacilityScreen, MissionScreen, QuestListScreen, **обёртки Canvas-экранов** (темы, шкурки).

**Что НЕ blueprint'ить:** логика движка, логика Canvas-экранов, сам рендерер.

**Scope v1:** 4 типа секций (header, stat, list, button). Paths только `$obj.field`. 80% экранов blueprint, 20% хардкод.

Оценка: 1-2 недели. **Когда:** Фаза 6.

---

## 9. MODDING PLATFORM (Фаза 5+)

**Философия:** платформа, не игра. Analogies: Minecraft, Skyrim, Factorio.

**Что готово (~60%):** модульная архитектура, Data-driven, Blueprint/Quest/Dialogue, EventBus, save-миграции, blueprint-fallback.

**Что нужно:**
1. Мод-API (Kotlin Script + JSON).
2. Редакторы.
3. Документация.
4. Server tools.
5. Steam Workshop.

**Фишка blueprint'ов (4 слоя):**
1. Контент быстро.
2. Игра не ломается без контента.
3. Мододелы делают вместо тебя.
4. LLM/генерация — тот же язык.

---

## 10. ПИРАТСТВО + ЦЕНООБРАЗОВАНИЕ

**Философия:** пиратство = free marketing.
Не DRM. Честная цена. Free demo (2-3 системы). Steam Workshop.
**Ключ:** пират = потенциальный покупатель.

| Сценарий | Цена |
|---|---|
| Early Access | $10-12 |
| 1.0 | $18-22 |
| Definitive | $25-30 |

**$5 — ошибка.** Steam 30%, tax ~20%.

---

## 11. ТОН / СЕТТИНГ

**Серый космос** (Firefly, Expanse, KR2). Не оптимистичный, не grimdark.

**Что работает:** у каждого NPC своя правда, у каждой фракции интересы, мир не судит.
**Что плохо:** Starfield (скучно), Warhammer (утомляет), морализаторство.

---

## 12. КЛЮЧЕВЫЕ ФАЙЛЫ

```
oncraft/
├── AI_CONTEXT.md
├── docs/
│   ├── TD-15-design.md
│   ├── TD-18-design.md
│   └── combat-design-draft.md
│
├── :core, :entity-model, :template-model, :item-model, :inventory-model
├── :quest-model, :formula, :parser-qm, :parser-qmm, :engine
├── :galaxy-model, :galaxy-engine
├── :player-model, :player-engine
├── :mission-model, :mission-engine
├── :dialogue-model, :dialogue-engine
├── :blueprint-model, :blueprint-engine
├── :grid-model, :system-state, :tick-model, :flight-engine
├── :event-model, :event-engine
├── :multiplayer-model, :multiplayer-engine (заглушка)
├── :faction-model
├── :content-validator         ← НОВОЕ (TD-18)
├── :save-model, :i18n, :ui-cli, :ui-desktop, :app
│
├── app/src/main/kotlin/org/oncraft/app/
│   ├── Main.kt, AppContext.kt (600+ строк)
│   ├── source/  ← File*Source
│   └── system/SystemSession.kt, SystemSpawner.kt
│
├── ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/
│   ├── Main.kt (700+), SystemMapView, GalaxyMapView
│   ├── PlanetScreen, FacilityScreen, DialogueScreen
│   ├── QuestListScreen, QuestScreen, MissionScreen
│   └── PlayerHud.kt
│
├── ui-cli/src/main/kotlin/org/oncraft/ui/cli/
│   ├── QuestCli.kt (1480)
│   ├── CliContext.kt, FlightSession.kt
│   ├── command/, handler/, render/
│
├── tick-model/src/main/kotlin/org/oncraft/tick/model/
│   ├── GameTime, TimeScale, TickConfig, PausePolicy
│   └── TickAccumulator.kt      ← TD-15.5
│
├── content-validator/src/main/kotlin/org/oncraft/content/validator/
│   ├── ContentSnapshot, ValidationIssue, ValidationReport
│   ├── Severity, FixHint, FixAction, ContentValidator
│   ├── MissionValidator, BlueprintValidator, FactionValidator
│   └── DuplicateIdValidator
│
├── i18n/src/main/resources/i18n/   ← РЕАЛЬНЫЙ runtime store
│
├── content/
│   ├── systems/*.json (6)
│   ├── blueprints/*.json (11)
│   ├── blueprints/defaults/   ← default[type]
│   ├── missions/*.json (4)
│   ├── dialogues/*.json (1)
│   └── factions/*.json (7)
│
├── app/src/main/resources/galaxy/milky_way.json
└── quests/
```

---

## 13. КОМАНДЫ

**GUI:**
```powershell
cd C:\Users\User\IdeaProjects\oncraft
Get-Process java -ErrorAction SilentlyContinue | Stop-Process -Force
Remove-Item -Recurse -Force .\ui-desktop\build -ErrorAction SilentlyContinue
.\gradlew.bat clean build :ui-desktop:build --rerun-tasks
.\gradlew.bat :ui-desktop:run
```

**CLI:**
```powershell
cd C:\Users\User\IdeaProjects\oncraft
Remove-Item -Recurse -Force .\app\build -ErrorAction SilentlyContinue
.\gradlew.bat clean build :app:installDist --rerun-tasks
chcp 65001
.\app\build\install\app\bin\app.bat
```

---

## 14. ФИЛОСОФИЯ + ПОЗИЦИОНИРОВАНИЕ

### Философия

- **Модульность всего.** Любой элемент = blueprint.
- **Ядро прежде косметики.**
- **Маленькие шаги.** Один TD = один коммит.
- **Проверка на диске.** GigaCode врёт.
- **КР2-дух.** Оболочка + мини-игры.
- **Платформа, не игра.**
- **12-18 месяцев до 1.0.**
- **Играть каждые 2 недели.**
- **Серый космос.**
- **Пиратство — маркетинг.**
- **Кооп — MMO-style.** Player-owned saves.
- **Blueprint + fallback.** Игра не ломается без контента.
- **Конструктор, не framework.**
- **Ядро — код. Обёртка — blueprint.**
- **Миссии per-player.** Divinity-style. Никакой сшивки.
- **Solo-first.**
- **MVP прежде всего.**
- **Sol — эталон, полигон — 4 системы.**
- **Save — священен.** Никогда не вайпать.

### Что хочет пользователь

- Космический симулятор в стиле КР2.
- Полёт в системе — не телепорт.
- Живой мир — NPC с целями, экономика.
- Мини-игры как в КР2.
- Кооп — solo и вместе. Прогресс не теряется.
- LLM — Director (Фаза 10).
- Тон: серый космос.
- 20-30 систем — **после Sol-эталона**.
- Идеал-класс корабль — цель за 50-100 часов. *(Открытый вопрос — §7.4)*
- Learn-by-doing.
- Модульная архитектура.
- Data-driven.
- Платформа для мододелов.
- MMO-style кооп в инди-обёртке.
- Цена: $15-20.
- Пиратство — не проблема.

### Позиционирование

> **«Космическая RPG, где ты и до 3 друзей живёте свои истории в общем мире. У каждого свой корабль, свой прогресс, своя память. Летите вместе, разлетаетесь — никто не теряет ничего.»**

**Слоган:** *Your story. Their world. Both real.*

**Не говорить:** «открытый мир», «infinite content», «MMO», «реалистичная физика».
**Говорить:** «Space Rangers 2 spiritual successor», «co-op for 1-4 players», «grey cosmos», «player-owned saves», «modding from day 1».

---

## 15. КОМАНДА

**Ты** — один человек. Техлид. Оркестрируешь AI.
**Claude** — архитектор. Даёт промты.
**GigaCode** — исполнитель в IDE. Часто ошибается. Ты **проверяешь**.

**Стиль:**
- Проверяешь каждую гипотезу (Get-Content).
- Отказываешься от «идеала» — «приемлемо» работает.
- Держишь архитектуру в голове.
- Не сорвёшься на контент.
- Дисциплина в приоритетах.
- Не выдумываешь механики — берёшь из AI_CONTEXT.

**Цель:** работающее ядро + платформа для модов.

---

*Обновлять при значительных изменениях.*
*Скидывать первым сообщением в новой сессии.*
*Версия: 2026-09-22 v4.8.*
Проверка + коммит
powershell
cd C:\Users\User\IdeaProjects\oncraft
(Get-Content AI_CONTEXT.md).Count
Select-String -Path AI_CONTEXT.md -Pattern 'content-validator|completedCount|TD-18 L1|v4.8'
git add AI_CONTEXT.md
git commit -m "docs: AI_CONTEXT v4.8 (TD-15+TD-18 L1+L4 closed, save v1, counter походов, content-validator)"
git log --oneline -3
git status