# OnCraft — AI Context (2026-11-02, v17.0)
Скидывать первым сообщением в новой сессии.

Обновлено: 2026-11-02 (v17.0). С прошлой ревизии закрыты: TD-230 (лог команд + автосейв + реплей), TD-140 (questStats), TD-213/214 (чат), TD-22-Ф3a (рынок: тиры, репутация, корпуса), TD-109c (очередь залпа), полная переделка визуала космоса (LOD, куллинг, эффекты, спрайт-анимации), **отделение ядра от рендера** (§5.12 / ADR-002): `:render-api`, `:render-bridge`, `:render-lwjgl`, `GameLoop` в `:slices-session`, расширенный `FlightSession` без каст из UI, а также **модульный OpenAL backend**: `:audio-engine` + `:audio-openal`.
**3084 теста, 0 падений** (проверено суммой `TEST-*.xml`: 407 файлов, failures=0, errors=0, skipped=0).
Сессия `SessionSlices` реализует `AutoCloseable`. `ReputationEngineAdapter` создается один раз при старте игры (bootstrap) и закрывается через `session.close()`.

## TL;DR
Проект: OnCraft — космическая RPG в духе Space Rangers 2 + LLM + кооп.
Путь: C:\Users\User\IdeaProjects\oncraft
Стек: Kotlin 2.1.20, JVM 17, Gradle 8.13, Jackson 2.18, Compose Desktop 1.7.3, LWJGL 3 (OpenGL в `:render-lwjgl`, OpenAL в `:audio-openal`)
Терминал: PowerShell 5.1, UTF-8 через chcp 65001

Состояние: **63 Gradle-модуля, 3084 теста, 0 падений**. Демка играбельна: квест → награда → рынок → модуль → бой — проверено вживую.

## 0. ГРАНИЦА ЯДРО ↔ РЕНДЕР (2026-10-31)

Ядро не зависит от визуального клиента. Документы: `docs/adr/002-render-bridge-and-llm.md`, `docs/render-acceptance.md`, `docs/3D-ROADMAP.md` §5.12.

| Модуль | Роль | Состояние |
|---|---|---|
| `:render-api` | Версионированные DTO: `RenderSnapshot`, `RenderShip`, `RenderBody`, `RenderCommand`, `CommandAck`, `RenderJson` | ✅ |
| `:render-bridge` | Запускает живую систему через `GameLoop` **без Compose**, отдаёт снапшоты и принимает команды по loopback TCP | ✅ |
| `:render-lwjgl` | Отдельный процесс-клиент: GLFW-окно, OpenGL 3.3 core, VAO/VBO/EBO, интерполяция снапшотов | ✅ |
| `GameLoop` | `slices-session/.../GameLoop.kt` — тики без Compose; `runOnce()` тестируется без `delay` | ✅ |

- **Compose↔OpenGL interop запрещён.** GL принадлежит render-потоку, сетевой reader GL не трогает.
- TCP/JSON Lines — только loopback для двух процессов одной машины. Это **не** протокол сетевой игры.
- `:ui-desktop` больше не кастует сессию: `grep SystemSession` в `ui-desktop/src/main` — только комментарии.

## 0a. МОДУЛЬНЫЙ ЗВУК OPENAL (2026-10-31)

- `:audio-engine` — единый фасад `AudioEngine`, контракт `AudioBackend`, независимые `AudioStreamHandle`, позиционный звук и плейлисты. До установки backend безопасно работает `NoopAudioBackend`.
- `:audio-openal` — production-реализация на LWJGL OpenAL; подключается только точками входа `:ui-desktop` и `:render-lwjgl` через `OpenAlBootstrap.install()`.
- Один daemon-поток `oncraft-openal` владеет device/context и всеми AL-вызовами; UI и render thread отправляют команды в очередь. Общий пул — 32 источника.
- WAV, MP3, OGG и FLAC декодируются в PCM без JavaSound и `mp3spi`. Короткие эффекты кэшируются; музыка и независимые потоки читаются порциями. Плейлисты поддерживают `SEQUENTIAL`, seeded `SHUFFLE`, repeat и next/previous.
- Ошибка устройства или файла не роняет игру. Проверка: 3 теста `:audio-engine`, 30 тестов `:audio-openal`, компиляция обеих точек входа и opt-in `:audio-openal:openAlSmoke` (`OPENAL_SMOKE_OK`).
- Спецификация: `docs/superpowers/specs/2026-10-31-openal-audio-backend-design.md`.

Фаза 2 (квест corelib) полностью переписана: 5 дней, 31 шаг, 7 внутренних финалов, социальный движок, система выгорания/энергии. 
Legacy-квесты (mission-model, parser-qm, ui-cli) ПОЛНОСТЬЮ УДАЛЕНЫ (TD-110). Осталась только Activity-система.

## 1. ЧТО РАБОТАЕТ
Ядро: квесты (Activity/JSON), формулы, i18n EN+RU, галактика (6 систем), NPC, blueprint'ы, диалоги, player state, save/load, EventBus (100+ типов).

**АРХИТЕКТУРА КВЕСТОВ (v14.0)**
- `:activity-model` + `:activity-engine` — единый движок квестов (заменил legacy).
- `:stat-model` + `:stat-engine` — параметры, ресурсы, броски d20 (криты, фейлы).
- `:social-model` + `:social-engine` — социальные действия (помощь, ложь, кража, свидетель).
- **JSON-конфиги:** `content/activities/corelib.json` (сюжет), `content/stats/corelib.json` (статы/пороги), `content/social/corelib.json` (социалка).
- `Activity` ссылается на конфиги через `statConfigId` и `socialConfigId`.
- `ActiveActivity.questStats` хранит Map<String, Int> (статы, энергия, выгорание).
- `ActiveActivity.botStats` хранит Map<botId, Map<statId, Int>> (прогресс ботов).

**МЕХАНИКИ КВЕСТА (corelib)**
- **Цикл дня:** Утро (действие) → Социалка (1 раз) → Сон → Ночной лор → Следующий день.
- **STAT_ACTION:** Бросок d20 + модификатор. Делится на криты (19-20), фейлы (1-2) и обычные.
- **NO_SLEEP:** Ролл Стабильности (`Action.threshold`, сейчас 25). Успех — 30 энергии, +25🔥. Провал — 60 энергии, 0🔥. **4-я ночь без сна подряд → burnout = 105 (сгорание).**
- **SET_RESOURCE / ADD_RESOURCE:** Прямое изменение ресурсов (энергия при сне, урон от кражи и т.д.). Потолок: `burnout` — 200, остальные — 100.
- **Выгорание (🔥):** Максимум 200. При >100 принудительный финал «Сгорел». Снижается сном.
- **Social Engine:** 3 бота (k0s, mur1, gr1m). Поддержка `help` (+15 цели), `lie` (+5 себе, риск caught_lying), `steal` (вилка -10..+15, риск caught_stealing), `silent`, `witness`.
- **Оплата соцде­йствия:** UI (`SocialWizardPanel`) блокирует кнопку по `energy` и `bid`; движок (`SocialSessionOrchestrator`) перепроверяет перед `resolve`.
- **Боты:** Симуляция пассивного роста статов каждый день (чтобы игрок не тащил их в одиночку).
- **Финалы (7 шт):** Сгорел (>100🔥), Свой (75..100🔥 + caught_lying < 2), Вместе, С трещиной, Почти, Провал по предмету, Мёртвый движок. Приоритет строго задан в `FinaleResolver`.
- **Обучение:** В `d0_prologue` добавлен `ConditionType.FLAG_NOT_SET` (флаг `tutorial_done`). Если флаг есть, `ActivityEngine.start()` пропускает обучение и стартует с `d1_morning`. Флаг хранится в `PlayerState.flags` (глобальный).
- **Архив n0de:** Кнопка переключения находится в колонке ДЕЙСТВИЯ. При активации заменяет текст сцены на `loreText`.
- **Терминал (UI):** Добавлен `VerticalScrollbar` с тёмной темой (`ScrollbarStyle`). Длинные тексты больше не обрезаются.
- **Финал (UI):** При завершении квеста `activeActivity` становится `null`, но UI проверяет `PlayerState.flags` на наличие `finale_*`. Если финал есть, экран `QuestActivityScreen` продолжает отрисовываться для показа титров.

**БОЕВОЙ ЦИКЛ — текущее состояние (2026-10-25)**
- **Фазы:** `SystemSession.worldPhase` (`PLANNING`/`RESOLVING`) — работают. `startTurn()` — `SystemSession.kt`; auto-pause при `worldTickRemaining == 0`; `pauseAfterTurn` для отложенной паузы.
- **Ход мира:** `TURN_TICKS` тиков в `RESOLVING`. Один тик = один тик хода.
- **Ход боя:** `CombatState.tickRemaining` + `resolutionTicksTotal` (= `combatTickSeconds × TickConfig.LOGIC_HZ` = 3.0 × 30 = **90 тиков**). Резолв идёт внутри `SystemSession.tick()`.
- **Resolve-then-render:** `resolveFire` считает весь такт синхронно на первом тике `RESOLVING`, потом 90 тиков проигрывается анимация. **НЕ ПЕРЕДЕЛЫВАТЬ** (TD-157).
- **Очередь залпа (TD-109c) — РАБОТАЕТ.** Все выстрелы хода = один пул, сортировка по `initiative` (убывание), `delayTicks = volleyIndex × (resolutionTicksTotal / n)`.
  - **Разнесено только воспроизведение** (лучи + звук), урон мгновенный.
  - Пример: 6 выстрелов, initiative 7..1 → тики 0,15,30,45,60,75 (500 мс).
  - Мёртвая цель → выстрел пропускается, тайминги остальных не сдвигаются.
  - Kill credit пишется в момент урона (`shooterId` = реальный стрелок).
- **Регенерация hull:** раз в `regenIntervalTicks` (= `resolutionTicksTotal`) — TD-161.
- **Оружие:** `ModuleWeaponResolver` + резолвер `moduleInstanceId` (TD-154, покрыто тестами).
- **Per-weapon targeting (SR2):** `CombatPlan.weaponTargets[slotIndex]` — **РАБОТАЕТ**, не заглушка. `resolveFire` берёт цель на каждое оружие, откат на `plan.target`.
- **Энергия модулей:** `allocation` 0..200%, форсаж >100% даёт износ. Выключенное/сломанное оружие не стреляет.
- **Не сделано:** effect-слой (TD-108a/b/c), PIERCE/SPLASH/CHAIN (TD-109b).

**ТЕРМИНАЛ КВЕСТА — UI (TD-164..TD-193)**
Все в `ui-desktop/.../QuestActivityScreen.kt` + `ActivitySlices` / `SocialSessionOrchestrator`.
- **Живой лог (`ChatLog`) — СТРУКТУРЫ, не строки (TD-200..TD-210).** Принимает `List<ChatMessage>`, никакого `substringBefore("]")`.
  - `ChatMessage(author, senderId, day, stepId, text, target)` + `ChatAuthor` (`PLAYER`/`BOT`/`SYSTEM`/`NARRATOR`) в `:activity-model`.
  - Создавать записи ТОЛЬКО через фабрики `Chat.player() / bot() / system() / narrator()` — формат нельзя «забыть».
  - `text` — ЧИСТЫЙ: без `[k0s]`, без `@player`, без кавычек. Всё это — поля структуры.
  - `NARRATOR` в чат **не идёт** (`belongsToTerminal = true`) — n0de/компилятор говорят в терминале.
  - **Выравнивание (Telegram):** `PLAYER` — слева, `BOT` — справа, `SYSTEM` — по центру.
  - **Стикеры:** текст в `[квадратных скобках]` от бота рисуется как стикер (по центру, без имени).
  - **Окно 40 сообщений**, обрезка по СООБЩЕНИЯМ (не по строкам). Старое уезжает вверх.
- **Поле ввода** — игрок может писать в лог (0 механики, антураж). `onSendChatMessage` → `Chat.player()` → `chatLog`.
- **Двухфазная фраза соцдействия (TD-169/203):** движок пишет `pendingChat` (`PendingChat(phrase: ChatMessage, botReactions: List<ChatMessage>)`), UI сначала **печатает** фразу в поле ввода (8 мс/симв), и только потом `flushPendingChat()` кладёт её в лог **вместе с реакциями ботов, строго после неё**.
  - `flushPendingChat(pending)` сверяет `pendingChat !== pending` — защита от двойной записи ПО ОБЪЕКТУ, не по тексту (TD-205: дедуп по тексту выбрасывал повторные фразы, игрок не видел своего пузыря).
  - Фолбэк в `Main.kt`: через 2600 мс, если `pendingChat` всё ещё тот же — пишем принудительно (если поле ввода не отрисовано).
- **ЕДИНАЯ МОДЕЛЬ соцдействий (TD-204):** `help` / `lie` / `steal` / `witness` / `silent` дают РОВНО одну реплику адресата. Поимка добавляет ВТОРОЕ сообщение — свидетеля (не заменяет ответ). Свидетель — не жертва и не сам игрок.
- **Порядок показа (TD-209/210):** список никогда не укорачивается (иначе мерцание). Пока бот «печатает» — его сообщение скрыто по индексу (`hiddenIndex`), индикатор занимает его место; после 1500 мс индикатор исчезает и пузырь появляется.
- **Ночная болтовня (TD-202):** `chatBotBanter(day)` — 40% шанс активности, из них 30% — ответ второго бота. Отдельно от `simulateBotActions` (там — только статы и споры, 12% / 25%).
- **Терминал = поток блоков (`TerminalStream`):** внутри дня блоки **накапливаются** (новые снизу, старые выше и приглушены alpha 0.55), при смене дня — уезжают (см. ниже).
- **Голоса:** `authorLines` (n0de), `compilerLines`, `ambientEvents`. Ключи **по шагу** (`{stepId}.{mode}`) с fallback на `d{day}.*` (`QuestLogBuilder.build(..., stepId)`). `withoutDuplicatesOf()` не даёт реплике повторить `sceneText`. **Голос анонима (`customerLines`) удалён** — не вписывался.
- **Единый курсор (TD-188/189/193):** у блока ОДНА переменная `cursor: Int` (0..text.length) и ОДИН `LaunchedEffect(entry.id, erasing)`:
  - печать: `cursor++` по 18 мс;
  - уход дня — три ПОСЛЕДОВАТЕЛЬНЫЕ фазы (раньше стирание и подъём шли одновременно и смешивались):
    1. **стирание** на месте — `cursor--`, `900 / len` мс на символ, зажато 6..16 мс;
    2. **пауза 180 мс** на пустом пузыре;
    3. **уход** — 16 шагов × 16 мс, вверх 120 dp + fade.
  - **Каскад** — `eraseDelayMs = index * 90` (блоки НАЧИНАЮТ по очереди).
  - Анимации блока: `enter` (въезд снизу, ease-out cubic 260 мс), `lift` (уезд вверх), `RiseWhenShifted` (всплытие соседей 300 мс `FastOutSlowInEasing` при смене раскладки — ключ `leavingCount + index`).
  - Уходящий блок получает `id = "leaving:<id>"` (TD-190) — иначе Compose переиспользует слот живого блока с `cursor = 0` и пузырь стоит пустым. Начальный `cursor` уходящего — полная длина текста (TD-191) — иначе первый кадр пустой.
- **Высота блока РЕЗЕРВИРУЕТСЯ** невидимым «призраком» полного текста — иначе `maxValue` уезжает во время печати и автоскролл не докручивает.
- **Не покрыто тестами:** весь `ui-desktop` (0 файлов), `CombatEngine.tick`, `ModuleWeaponResolver` — TD-146/TD-151.

**ТЕХДОЛГ — ЗАКРЫТО В ЭТОЙ СЕРИИ**
- **TD-194 (ЗАКРЫТ → вынесен в TD-213): анимации терминала — в опции.** План остаётся актуальным и теперь включает `ChatLog`: задержка 1500 мс на реплику бота тоже должна стать настройкой (TD-213).
- **TD-22-reputation-adapter-leak (ЗАКРЫТ):** Удален мертвый дубль `app/slices/session/ReputationEngineAdapter`. Рабочий `app/system/ReputationEngineAdapter` теперь реализует `AutoCloseable`, накапливает `unsubscribers` в `init` и отписывается в `close()`. Экземпляр живет в `SessionSlices`, который тоже стал `AutoCloseable` и вызывает `close()` адаптера.
- **INVENTORY шаг 0 (ЗАКРЫТ 2026-10-21):** `ModuleWeaponResolverTest` — 8 тестов. `instanceTemplateId` резолвер в бою.
- **INVENTORY шаг 2 (ЗАКРЫТ 2026-10-21):** `ShipLoadoutService` (install/uninstall/swap/move/unlock/removeHull), корпус=слот HULL, реактор=модуль.
- **CombatEngineResolveFireTest (ЗАКРЫТ 2026-10-21):** 9 тестов, WeaponFiredEvent дубль исправлен.
- **TD-219 (ЗАКРЫТ):** Обучение в JSON (SET_FLAG tutorial_done).
- **TD-220a (ЗАКРЫТ):** Удалена кнопка "Прочитать лог".
- **TD-220b (ЗАКРЫТ):** Empty State в ChatLog.
- **TD-232 (ЗАКРЫТ):** Переключатель СЦЕНА/АРХИВ → кнопка в ДЕЙСТВИЯ.
- **TD-233 (ЗАКРЫТ):** Фикс экрана финала после завершения квеста.
- **TD-234 (ЗАКРЫТ):** VerticalScrollbar в терминале.

**ТЕХДОЛГ — ОТКРЫТО**

**ТЕХДОЛГ**
- **TD-211 (открыт): `ChatLog`/`TerminalStream` не покрыты тестами вообще.** TD-200 добавил `ChatMessageTest` + `ChatSimulationTest` (13 тестов) — но они проверяют **модель**, не рендер. Три бага подряд (TD-206/207/208) были именно в UI: корутина захватывала локальное значение и не видела обновлений. `ui-desktop/src/test` — 0 файлов (см. TD-146). Без Compose UI Test любой рефакторинг лога и терминала — вслепую.
- **TD-212 (открыт): у ботов нет типа «стикер» в модели.** Стикер детектится эвристикой `text.startsWith("[") && text.endsWith("]")` в `BotBubble`. Если бот напишет `[важно] сделал` — отрендерится как стикер без имени. Нужно поле `ChatMessage.kind: ChatKind { TEXT, STICKER }`.
- **TD-213 (ЗАКРЫТ 2026-10-23):** задержка бота вынесена в `AppSettings.botMessageDelayMs` (0–3000 мс, шаг 100). Слайдер в `SettingsDialog`, параметр передаётся в `ChatLog` из `QuestActivityScreen`. Значение по умолчанию 1500 мс. 9 тестов в `AppSettingsTest` (`:core`).
- **TD-214 (ЗАКРЫТ 2026-10-23):** фолбэк `flushPendingChat` в `ActivityDetailHost` считает `text.length * 20 + botReactions.size × botMessageDelayMs + 500 мс`, а не фиксированные 2600 мс. При 3000 мс и 5 ботах фолбэк учитывает задержку каждой реплики, иначе сработал бы раньше очереди → сломал порядок.
- **TD-215 (открыт): `ActiveActivity.legacyBotActionsLog` — мёртвое поле.** Оставлено `@JsonProperty("botActionsLog", access = READ_ONLY)` для чтения старых сейвов, но нигде не читается. Сейвы игрок удаляет сам — поле можно убрать.
- **TD-216 (открыт): два представления для голосов.** `Chat.narrator()` возвращает `ChatMessage(NARRATOR)` с `belongsToTerminal = true`, но `QuestLogBuilder` пишет голоса через `LogEntry`/`Voice`. Ни одна часть кода пока не создаёт `ChatMessage(NARRATOR)`. Перед слиянием терминала и чата — решить, какое представление первично.
- **TD-217 (открыт): две константы окна лога.** `CHAT_LOG_LIMIT = 60` (обрезка при записи в движке) и `windowSize = 40` (обрезка при отображении). 20 сообщений хранятся, но никогда не видны. Свести в одну константу.
- **TD-218 (открыт): причины прошлых багов не зафиксированы в тестах.** TD-205 (дедуп по тексту выбрасывал повторные фразы), TD-207 (захват `windowed` в `LaunchedEffect(Unit)`), TD-209 (укорачивание списка → мерцание), TD-210 (индикатор под пузырём) — все четыре фикса проверены только руками. `ChatSimulationTest.flush guard prevents double write` моделирует логику, но не настоящий `flushPendingChat`.
- **Реестр всех TD — [`docs/TD-REGISTRY.md`](docs/TD-REGISTRY.md).** Ревизия 2026-10-18, 58 документов, статус каждого проверен по коду. Итог: ЗАКРЫТ — 18, ЧАСТИЧНО — 7, НЕ НАЧАТ — 11, ФИЧА НА БУДУЩЕЕ — 17, УСТАРЕЛ — 5. Главное там — раздел «Расхождения заявлено vs факт» (9 шт.). Перед любой работой по старому TD — сначала проверить его в реестре.
- **TD-161 (ИСПРАВЛЕН): регенерация hull применялась 90 раз за боевой ход.** `CombatEngine.tick()` лечил каждый тик, а боевой ход = `resolutionTicksTotal` = 90 тиков. С `repair_droid_mk3` (`repairRate = 5`) и `hull_mk3` (180 HP) — 450 HP за ход, корабль практически бессмертен. Фикс: параметр `regenIntervalTicks: Int?` в `CombatEngine.tick`; `SystemSession.kt:371` передаёт `cs.resolutionTicksTotal`. **TD-88 (TickScheduler) ЗАКРЫТ 2026-10-24:** `ScheduledTask` + `TickScheduler` + `CombatTickTask` + `RepairDroidTask`, 93 теста, Stage B.
- **Ключевые расхождения ревизии (документы занижают статус):** TD-63 «шаг 5 не начат» → **выполнен** (`class CombatSession` — 0 вхождений, `worldPhase` в `SystemSession`); TD-78 «PIRATE не сделан» → **сделан** (`PursueConsideration`); TD-79 «на ревью» → **ангары и таймер вылета работают**; TD-81-utility-ai «на ревью» → **`NpcBrain` + `RoleWeights` реализованы с тестами**; TD-110 «open» → **закрыт**.
- **Файл `docs/TD-22-f3-economy-design.md` (уже переименован из `TD-20.7-design.md`)** — внутри TD-22 Ф3 Economy, а не бой. `TD-6c-design.md` переименован из `TD-6с-design.md` (кириллическая «с» ломала поиск).
- **Устаревшие файлы уже удалены:** `TD-21-quests-as-activities.md` (промт), `TD-80-reputation.md` (дубль v1), `TD-81-landing-zone-debug.md` (историческая инструкция).
- **TD-153 (ОБНОВЛЕНО 2026-10-27): часть утверждений больше не верна.**
  `TD-20-design.md` и `TD-108a/b/c` + `TD-109b` описывают effect-слой, которого в коде нет
  (`EffectSpec`, `ActiveEffect`, `TargetMode`, `DamageDistributor` — 0 вхождений). Это верно.
  Но четыре претензии к `resolveFire` **исправлены или были неверны**:
  | Было в TD-153 | Факт сейчас |
  |---|---|
  | «всегда попадает (нет RNG)» | ✅ `HitRoll.hits` — детерминированный шанс по `WeaponSpec.accuracy` |
  | «нет overkill-проверки» | ✅ была всегда: `if (!target.ship.isAlive) continue` |
  | «нет авторетаргета» | ✅ `findRetarget`, флаг `WeaponSpec.autoRetarget` |
  | «`shieldAbsorbed = 0` хардкодом» | ✅ `DamagePipeline.apply` считает щит/броню/резист |

  **Остаётся открытым только effect-слой** (PIERCE/SPLASH/CHAIN/AURA) — он в бэклоге
  [`COMBAT-ROADMAP.md`](docs/COMBAT-ROADMAP.md) §7. Не начинать 20.2/20.3/20.6 при расхождении.
- **TD-141 (открыт): `burnout` в `cost.deltas` трактуется как расход.** Модель уже разделяет `cost` / `effects` / `risk` (`SocialActionSpec`). Проблема узкая: `burnout` лежит внутри `cost` с положительным значением (`content/social/corelib.json`: `lie` → +5, `steal` → +10). Валидация TD-139 (`SocialSessionOrchestrator.kt:95`, фильтр `amount < 0`) пропускает их случайно — `+N` не попадает под фильтр. Если добавят `burnout -N` в `cost` — валидация заблокирует действие при нулевом burnout. Фикс: перенести `burnout` из `cost` в `risk` (это последствие, а не цена) либо явно трактовать `amount > 0` в `cost` как начисление и не проверять.
- **TD-142 (закрыт): путь к контенту не зависит от cwd.** `ContentSlices` резолвит пути через `Paths.get(prop)` без нормализации, поэтому `../content/...` в `.cfg` резолвился от cwd, а не от расположения `.exe` — при запуске из чужого каталога контент не находился. Решение — два набора jvmArgs в `ui-desktop/build.gradle.kts`: `application.jvmArgs` — только для IDE (`gradlew :ui-desktop:run`, cwd = `ui-desktop/`, пути `../content/...`), отключаются через `isPackaging`; `nativeDistributions.jvmArgs` — для exe, пути `$APPDIR/../content/...` (`$APPDIR` = `OnCraft/app`, JPackage разворачивает в абсолютный путь). `isPackaging = gradle.startParameter.taskNames.any { it.contains("createDistributable"|"package*") }`; пустой `taskNames` (IDE) → `false` → IDE-пути добавляются. В Kotlin строка пишется как `\$APPDIR`, иначе Kotlin подставит пустую переменную. Проверено: exe запущен с cwd = `%TEMP%` — все 17 путей загрузились, saves пишутся в `OnCraft/saves/`.
  - **TD-142a (открыт):** `ContentSlices` всё ещё не нормализует пути — 16 вызовов `System.getProperty(...)`, ни одного `toAbsolutePath()` / `normalize()`. Работает только за счёт `$APPDIR` в `.cfg`. Если `$APPDIR` перестанет поддерживаться (обновление JPackage) — сломается. Правильно: резолвить от `System.getProperty("compose.application.resources.dir")` в `ContentSlices`, fallback → `user.dir`.
- **Живой мир — в бэклоге.** Память, слухи, Faction Wars и реактивные миссии отложены до сборки Playable Slice — условие запуска в [docs/TD-BACKLOG-NPC-LIVING-WORLD.md](docs/TD-BACKLOG-NPC-LIVING-WORLD.md). Инфраструктура (~70%) есть: Utility AI, репутация, тиры, ангары. Не хватает не движка, а глубины — она бессмысленна без замкнутой петли. Вне бэклога только LodManager (замкнутость мира).
- **NPC AI — своё состояние влияет на решение (2026-10-25).** `NpcContext.hp` / `maxHp` / `hpFraction` и `skills` заполняются в `NpcBehavior` из `self.ship.ship` и `EntityBlueprint.pilot.skills`. Пороги — в `NpcStateThresholds`. Раненый (<30% HP) убегает ×2.5 и преследует ×0.25; бедный торгует ×1.5, богатый ×0.6; опытный пилот патрулирует и преследует активнее. Потолок TRADE 0.45 — чтобы бедность не отменяла бегство. `NpcEconomy.tick()` двигает кредиты детерминированно (seed = `instanceId + objectId + tick`). Кэш навыков — `SystemSession.pilotSkillsFor` (без него был бы O(n²) из-за `BlueprintRegistry.all()`). `NpcSpawnedEvent` публикуется в `SystemSpawner.populateHangars`.
- **TD-144 (закрыт): `:blueprint-engine` тесты не компилировались.** `BlueprintSpawner` получил обязательный `hullRegistry: HullRegistry` (`BlueprintSpawner.kt:26`), тесты его не передавали. Фикс: `BlueprintSpawner(templates, ModuleRegistry(), HullRegistry())` в `BlueprintSpawnerTest.kt:48` и `BlueprintSlotsIntegrationTest.kt:107` + импорт. Проверено: `:blueprint-engine:test` — все зелёные.
- **TD-145 (закрыт): `:content-validator` тесты ссылались на удалённое.** Два слоя: (а) `missionIds` нет в `ContentSnapshot.kt` с TD-110 — убран из 4 тестов; (б) `missing_mission_in_start_mission_action_is_error_with_skip` и `multiple_issues_accumulate` ждали валидацию `DialogueAction.StartMission`, но `DialogueValidator.kt:182` содержит `is StartMission -> {}` — legacy-действие намеренно не валидируется. Ожидания обновлены (1 → 0 ошибок, 3 → 2). Правильно было обновить тесты, **не** возвращать валидацию.
- **Полный `./gradlew test` работает (2026-10-18):** 1308 тестов, 40 модулей, 0 падений. После правки data-класса — всегда `--rerun-tasks`, иначе инкрементальная сборка даёт ложные `NoSuchMethodError` из устаревших jar.
- **TD-146 (открыт): валидация TD-139 и оплата соцдействий без тестов.** `ui-desktop/src/test` — 0 файлов, `SocialWizardPanel` не покрыт. Ветка `insufficient` в `SocialSessionOrchestrator` не проверяется ни одним тестом.
- **TD-147 (открыт): мёртвые ссылки в документации.** `CHANGELOG.md:17` упоминает `TeamDebriefPanel`, файл удалён.
- **TD-148 (исследовать): неясна судьба `ActivityDetailScreen.kt`.** Файл жив, `Main.kt` ссылается на него 1 раз, но квесты рендерит `QuestActivityScreen`. Определить: подключать или удалять.
- **TD-149 (открыт): 43 `TODO`/`FIXME`** в `:activity-engine` / `:slices-session` / `:ui-desktop`. Требуется инвентаризация — часть может быть мёртвыми комментариями.
- **TD-150 — ✅ ЗАКРЫТ 2026-10-21.** Двойная публикация `WeaponFiredEvent` устранена: событие публикуется один раз в цикле применения, до урона, с корректными `weaponId`/`slotIndex`. Закреплено `CombatEngineResolveFireTest`.
- **TD-151 — ✅ ЗАКРЫТ 2026-10-21.** Тест-якорь написан: `CombatEngineResolveFireTest` (9 тестов) + `WeaponTargetsTest` (9). `:combat-engine` больше не модуль без тестов.
- **TD-152 (решение): `:combat-model` не делить.** Из 1 994 строк только 374 — бой; 1 366 — NPC AI (TD-78/81), 275 — общее (`AiProfile` грузится контентом через `:slices-content`/`:slices-registry`). `CombatState` используется в 56 местах трёх модулей (`:session-api`, `:slices-session`, `:ui-desktop`) — это сквозная инфраструктура сессии. Карта: [`docs/COMBAT-ROADMAP.md`](docs/COMBAT-ROADMAP.md).
- **TD-154 — ✅ ЗАКРЫТ 2026-10-21.** `ModuleWeaponResolver` видит `moduleInstanceId`, приёмка — `ModuleWeaponResolverTest` (8 тестов).
- **TD-155 (частично):** `energyCost` **уже читается** (система энергии модулей, 2026-10-21). Остаются поля-призраки: `fireRate`, `projectileSpeed`, `autoRetarget`, `critSystemBias`.
- **TD-156 — ✅ ЗАКРЫТ 2026-10-21.** Фазовая машина работает: `startTurn` → `worldPhase = RESOLVING`, `prepareCombatTurn` → `CombatPhase.PLANNING/RESOLVING`.
- **TD-157 (решение — НЕ ПЕРЕДЕЛЫВАТЬ): Resolve-then-render.** Логика боя считается мгновенно и целиком в `resolveFire`, а 3-секундная анимация — отдельная воспроизводимая «плёнка» (`lastShots`), не связанная с глобальным `SystemState.tick`. Источник: `TD-20-design.md` §20.6 и §20.13 (п. 3). Следствия: (а) `Shot.fromX/fromY/toX/toY` — для воспроизведения, не для расчёта; (б) `fireRate` — это больше элементов в `List<Shot>`, а не больше вызовов за тик; (в) per-tick стрельба (20.2) — разбиение уже посчитанного списка по окнам, не другая архитектура. **Чего НЕ делать:** не заменять `resolveFire` на инкрементальный расчёт по тикам и не выносить урон в `SystemState.tick` — это ломает seeded RNG (`turnNumber, actorId, weaponId, targetId`) и реплеи (`TD-6-design.md` §7.4). Подробнее: `docs/COMBAT-ROADMAP.md` §11.
- **TD-158 — ✅ ЗАКРЫТ 2026-10-21.** `ShipStatsRecomputer` пишет результаты **и в поля**, и в `stats`-мапу (`damageReduction`). Двух источников больше нет.
- **TD-159 — ✅ ЗАКРЫТ 2026-10-21.** `StatModifier` + `StatOp` (`ADD`/`PERCENT`/`OVERRIDE`) в `:stat-model`; диминишинг вынесен в `ShipStatsCalculator.sumWithDiminishing`.
- **TD-160 (открыт): два общих документа-плана по инвентарю/бою.** Созданы `docs/COMBAT-ROADMAP.md` (аудит боя) и `docs/INVENTORY-ROADMAP.md` (план от слотов к WC3-герою). `INVENTORY-ROADMAP.md` идёт РАНЬШЕ боя — боевые параметры приходят из модулей.

**UI КВЕСТА (Compose Desktop)**
- Терминальный стиль КР2 (тёмный фон, моноширинный шрифт, `TypewriterText`).
- `QuestActivityScreen` — 3 колонки: Лог/Сцена (сверху), Действия/Социалка/Статы (снизу).
- `QuestLogPanel` — отображение `[author]`, `[customer]`, `[compiler]`, `[system]`.
- `SocialWizardPanel` — 3-шаговый мастер (Выбор бота → Действие → Подтверждение).
- `StatusPanel` — показывает алерты (низкая стабильность, высокое выгорание).
- Защита от мультикликов (`isProcessing` в Compose).
- Доступ к квестам через HUD (кнопка «Задания») без привязки к станции.

**ДИСТРИБУЦИЯ**
- `./gradlew :ui-desktop:createDistributable` собирает автономный `.exe`.
- Пути к контенту: `../content` (работает и в IDE, и в собранном `.exe`).
- Папка `content` копируется рядом с `.exe`. Сейвы в `saves/`.

## 2. КЛЮЧЕВЫЕ АРХИТЕКТУРНЫЕ РЕШЕНИЯ
2.0 Три слоя: алгоритм (код) / профиль (data) / контент (data).
Ядро проекта: модульность всего. Любой элемент — blueprint.

2.1 Мини-полигон: Sol — эталон. 

2.x Clean-up (TD-110): 
Удалены `:quest-model`, `:parser-qm`, `:parser-qmm`, `:mission-model`, `:mission-engine`, `:ui-cli`. 
Весь UI переведён на Activity-систему. `TasksScreen` переписан inline.

2.y :stat-engine & :social-engine
`StatEngine` — stateless, чистые функции (броски, дельты, агрегация).
`SocialApplier` — pure function (применяет SocialResult к Map).
`SocialSessionOrchestrator` — связывает SocialAdapter, Applier и PlayerEngine (атомарно обновляет флаги и ActiveActivity).
`choice.onComplete` — единственное место, где применяются действия кнопок.

2.z JSON-конфиги
`content/stats/corelib.json` — параметры, ресурсы, броски.
`content/social/corelib.json` — действия, эффекты, риски.
`content/activities/corelib.json` — сюжет, шаги, ночной лор.

## 3. ПРАВИЛА ПРОЕКТА
Сериализация:
- @JsonCreator + @JsonProperty рекомендованы. Для private constructor — обязательны.
- Сетевая совместимость: новое поле → default value; удаление → migration.
- @get:JsonIgnore на computed getters.

Общие:
- Только ASCII в CLI и properties.
- Иммутабельные состояния.
- 1 баг = 1 коммит. Recon перед сложным шагом.

UI:
- SoundButton вместо Button. 
- `choice.onComplete` в JSON — это единственный источник действий для кнопки (НЕ `step.onComplete`).
- Все статы должны быть защищены от ухода в минус: `.coerceAtLeast(0)`.
- Выгорание ограничено сверху (сейчас 200), чтобы кап не съедал дельты.
- Мультиклики блокируются через `isProcessing` в Compose.
- Принудительный финал по выгоранию (>100) перехватывается синхронно в `Main.kt`.

Инструменты:
- НЕ использовать PowerShell для .properties / JSON / .kt / .md.
- Быстрый цикл: `:app:processResources :app:installDist` (JSON), `:ui-desktop:run` (код).
- GigaCode / flash галлюцинируют — всегда проверять сигнатуры.

Архитектурные инварианты:
- Не путать логику и визуал.
- Не blueprint'ить логику Canvas.
- Ядро — код. Обёртка — blueprint.
- PlayerState.flags — только глобальные флаги. Локальные (social_used_day_N) живут в questStats.
- FinaleResolver — чистый, не зависит от UI.
- Атомарность: если меняешь ActiveActivity и PlayerState — делай это в одном `updateActive`.

## 4. ТЕХНИЧЕСКИЕ ДОЛГИ
✅ ЗАКРЫТО
TD-1...TD-83, TD-86 (NpcState.reservedBy + reservationExpiresTick + PursueConsideration.findLoneTrader + NpcBehavior.acquire/release — verified),
TD-110 (legacy quests unify), TD-116 (social-model), TD-117 (stat-model), 
TD-118 (Activity fields), TD-119 (social-engine), TD-120 (stat-engine), TD-121 (FinaleResolver), 
TD-122 (UI QuestLog/Row), TD-123 (UI Stats/Sleep), TD-124 (Playtest), TD-125 (Lore/Replay/HUD),
TD-21 (QuestEngine — НЕ НАЙДЕН, мёртвый код удалён),
TD-21.1..21.6 (закрыты в контексте legacy quests, vestiges не найдены),
TD-52 (ShipScreen.kt 689 строк — install/uninstall/swap/move/unlock, НЕ read-only),
TD-6b (QuestCli — удалён TD-110),
TD-6c-facade (RootSlicesFacade — НЕ НАЙДЕН, удалён),
TD-6c-layer-test (LayerRulesTest проверяет .gradle.kts — td-6c-slices-gradle-dep test exists),
TD-6c-suspend-unify (3 suspend loader: Player/Faction/Galaxy + 2 network — уменьшено),
TD-21-dialogue-playerId (DialogueSession.playerId = "local_player" по умолчанию),
TD-22-detail-hide-future (ActivityDetailScreen.kt:173 `if (!isDone && !isCurrent) return@forEachIndexed`),
TD-22-quest-endings (FinaleResolver.kt — 7 endings с strict priority),
TD-22 Ф2.4 (Market UI: MarketScreen + MarketSlices + MarketEngine + TradeCompletedEvent),
TD-76 (Canvas-слои — SystemMapView разбит на 8 файлов).

🟠 В РАБОТЕ / ОСТАТКИ (перепроверено 2026-10-21)
- TD-22-cargo-playtest: LootDrop.kt (21 строка, data class) + cargo_grabber_mk{1,2,3}.json + ShipStatsRecomputer.kt (фильтр cargo_grabber*). Проверить end-to-end: бой → спавн LootDrop → RMB-подбор → inventory.
- TD-86b: TD-86 reservation convergence fix — ПОЛНОСТЬЮ РЕАЛИЗОВАН (NpcState.reservedBy + reservationExpiresTick + PursueConsideration.findLoneTrader + NpcBehavior.acquire/release). Осталась диагностика: пираты в Sol/TRADER — проверить, что reservation работает для Sol-системы.
- TD-6c-session-cache: SessionCacheStore (40 строк) — mutableMapOf<String, SystemSession> ВНУТРИ. Помечен как "mutable edge" — это архитектурное решение, не баг.
- TD-22-Ф3b (Барахолка): MarketEngine — stock=null (infinite), НЕТ б/у и динамического ценообразования. TODO TD-23.
- TD-22.5 (Ship/Inventory hardening): ЧАСТИЧНО РЕАЛИЗОВАН. MarketSlices — mutex + atomic restore. PlayerEngine — restoreMutex. Но PlayerEngine.addCredits/spendCredits — НЕ атомарные с inventory.

🟡 УСТАРЕВШИЕ TD (закрыты/удалены, перепроверено 2026-10-18)
- TD-21 (QuestEngine stub): QuestEngine НЕ НАЙДЕН в кодовой базе. Удалён при TD-110.
- TD-21.1..21.6: Vestiges НЕ НАЙДЕНЫ. DomainSlices не содержит QuestEngine.
- TD-52 (read-only): ShipScreen.kt 689 строк — полноценный install/uninstall/swap/move/unlock.
- TD-6c-facade: RootSlicesFacade НЕ НАЙДЕН. Удалён полностью.
- TD-6c-suspend-unify: 3 suspend loader (Player/Faction/Galaxy) + 2 network. Уменьшено с 13.
- TD-6c-layer-test: LayerRulesTest проверяет .gradle.kts (test `slices must not depend on ui modules in gradle`).
- TD-8.4a-gui: ui-desktop/build.gradle.kts:54 задаёт `-Doncraft.modules.dir=../content/modules`.
- TD-6b (QuestCli): Удалён TD-110.
- TD-21-dialogue-playerId: DialogueSession.data class имеет `playerId: String = "local_player"`.
- TD-61 (canLand): SystemSession.canLand() использует формулу radius*0.52 + 2f — дублирует логику SystemMapView. Низкий приоритет.
- TD-22-detail-hide-future: Реализован в ActivityDetailScreen.kt:173.
- TD-22-quest-endings: FinaleResolver.kt — 7 endings с priority.
- TD-22-roll-quest-mode: d20 реализован в stat-engine (StatEngine).
- TD-22-compiler-customer: corelib.json — проверить наличие Compiler/Customer реплик.
- TD-22-Ф3b: MarketEngine — НЕТ dynamic pricing / used goods.
- TD-22.5: Частично (MarketSlices mutex + PlayerEngine restoreMutex).

## 5. ПОРЯДОК РАБОТ (СЛЕДУЮЩИЕ ШАГИ)
1. Расширение контента corelib (второй квест, новые реплики, новые ночные лоры).
2. TD-22-cargo-playtest — end-to-end: бой → LootDrop spawn → RMB pickup → inventory.
3. TD-86b — диагностика Sol/TRADER reservation.
4. TD-22-Ф3b — dynamic pricing / used goods (TD-23).
5. Кооп (TD-35) — после стабилизации соло-контента.

## 5.1 РЕЗУЛЬТАТЫ РЕВИЗИИ TD (2026-10-18, перепроверка)
Полная проверка кодовой базы против всех TD:
- ✅ TD-86: NpcState.reservedBy + reservationExpiresTick + PursueConsideration.findLoneTrader + NpcBehavior.acquire/release — ПОЛНОСТЬЮ РЕАЛИЗОВАНО.
- ✅ TD-52: ShipScreen.kt 689 строк — install/uninstall/swap/move/unlock.
- ✅ TD-21: QuestEngine НЕ НАЙДЕН (удалён).
- ✅ TD-6c-facade: RootSlicesFacade НЕ НАЙДЕН (удалён).
- ✅ TD-6c-layer-test: проверяет .gradle.kts.
- ✅ TD-21-dialogue-playerId: DialogueSession.playerId = "local_player".
- ✅ TD-22-detail-hide-future: ActivityDetailScreen.kt:173.
- ✅ TD-22-quest-endings: FinaleResolver.kt — 7 endings.
- ✅ TD-22 Ф2.4: MarketScreen + MarketSlices + MarketEngine + TradeCompletedEvent.
- ✅ TD-76: 8 вынесенных файлов из SystemMapView.
- ✅ TD-22-cargo-playtest: LootDrop.kt + cargo_grabber_mk{1,2,3} + ShipStatsRecomputer.
- ✅ TD-22-reputation-adapter-leak: удален мёртвый дубль, рабочий адаптер AutoCloseable, SessionSlices AutoCloseable.
- 🟠 TD-6c-session-cache: mutableMapOf ВНУТРИ SessionCacheStore — архитектурный mutable edge.
- 🟠 TD-22-Ф3b: НЕТ dynamic pricing / used goods в MarketEngine.
- 🟠 TD-22.5: Частично (MarketSlices mutex + PlayerEngine restoreMutex, но addCredits/spendCredits ≠ атомарны с inventory).
- 🟡 TD-61: canLand формула — низкий приоритет, не критично.

## 6. CO-OP DESIGN (TD-35, Фаза 10)
Мир — единый, хоста. Миссии — личные.
Save — у каждого свой. 
LLM — только на хосте.
Solo-first. Боты в solo симулируются через `botStats` (замена живым игрокам).

## 7. COMBAT DESIGN
Без изменений (См. старую версию / docs/TD-20-design.md).

## 8. UI BLUEPRINT (TD-36)
В будущем — вынос UI в JSON. Пока UI хардкодится в Compose (`ui-desktop`).

## 9. MODDING PLATFORM (Фаза 5+)
Готово (~80%): модульная архитектура, Data-driven, Blueprint, EventBus, универсальные слоты.
Добавлено: JSON для stat/social/activity конфигов (мододелы могут делать квесты без кода).

## 12. КЛЮЧЕВЫЕ ФАЙЛЫ
oncraft/
├── AI_CONTEXT.md
├── content/
│   ├── activities/corelib.json       ← Сюжет (31 шаг, 5 дней)
│   ├── stats/corelib.json            ← Параметры, ресурсы, пороги
│   ├── social/corelib.json           ← Социальные действия
│   ├── systems/, blueprints/, modules/, items/, hulls/, etc.
│
├── :activity-model
│   ├── Activity, Step, Choice, StepPhase
│   ├── LogEntry, FinaleResult, SleepOption, BidSpec
│   └── StatAction, SetResourceAction, AddResourceAction, NoSleepAction
├── :activity-engine
│   ├── ActivityEngine (partition choice.onComplete, applyQuestActions)
│   ├── FinaleResolver (7 финалов)
│   └── QuestLogBuilder
│
├── :stat-model, :stat-engine (StatEngine, StatMapConverter)
├── :social-model, :social-engine (SocialEngine, WitnessResolver, SocialAdapter, SocialApplier)
│
├── :slices-session
│   └── SocialSessionOrchestrator (атомарное обновление флагов и статов)
│
├── ui-desktop/
│   ├── QuestActivityScreen.kt        ← 3-колоночный терминал
│   ├── SocialWizardPanel.kt          ← 3-шаговый мастер
│   ├── StatusPanel.kt                ← Алерты
│   └── Main.kt (HUD Задания, Replay, Finale перехват)

## 13. КОМАНДЫ
GUI (IDE):

cd C:\Users\User\IdeaProjects\oncraft
.\gradlew.bat :ui-desktop:run

cd C:\Users\User\IdeaProjects\oncraft
Remove-Item "C:\Users\User\IdeaProjects\oncraft\saves\player.json" -ErrorAction SilentlyContinue
Remove-Item "C:\Users\User\IdeaProjects\oncraft\saves\meta.json" -ErrorAction SilentlyContinue
.\gradlew.bat :ui-desktop:run

cd C:\Users\User\IdeaProjects\oncraft\ui-desktop\build\compose\binaries\main\app\OnCraft
Remove-Item ".\saves\player.json" -ErrorAction SilentlyContinue
Remove-Item ".\saves\meta.json" -ErrorAction SilentlyContinue
.\OnCraft.exe

cd C:\Users\User\IdeaProjects\oncraft
.\gradlew.bat :ui-desktop:runDeformationSandbox

Сборка EXE:
.\gradlew.bat :ui-desktop:createDistributable
(скопировать content/ рядом с .exe)

Сброс сейва перед тестом:
Remove-Item "saves\player.json"
Remove-Item "saves\meta.json"

## 14. ФИЛОСОФИЯ
Модульность всего. 
Маленькие шаги. 
КР2-дух (текст > цифры, выбор > прокачка).
Соло-игрок — в центре. Социалка — это ресурс.
UI тестирует ТОЛЬКО пользователь.
JSON — данные, код — правила.
Push после каждого TD. 

## 15. КОМАНДА
Ты — техлид. Claude — архитектор. GigaCode — исполнитель.

## 16. СДЕЛАНО 2026-10-21 (сводка)

**Контент/модель корабля:**
- Корпус — единственный источник статов; `baseShieldHp`, HULL-слот в центре у всех 5 корпусов
- Легаси «Hull Plating» (`content/modules/hull_mk*.json`) удалено — оно давало 250 HP вместо 200
- Реактор — обычный модуль (`reactor_mk1..3`), на рынке, слот у всех корпусов
- Баланс энергии: мк1/2/3 = 1/2/3; реактор 15/25/40; шаг 10%, дробный бюджет (8.9/15)
- Все 9 NPC-кораблей собраны по образцу игрока (`NpcLoadoutBalanceTest`)

**Энергия модулей:** `Slot.enabled` + `energyAllocation` (0..200%), три состояния
(недокорм/норма/форсаж), износ только >100%, выключенное не стреляет.
UI: `ModuleEnergyPanel`, цвета гексов, клик — панель, двойной — снять.

**Бой (SR2-модель):** нет кнопки «в бой». Панель оружия внизу, гексы из
`ModuleWeaponResolver` (любое число), мультивыбор, клик по врагу — цель,
бейджи у цели с учётом дальности, `weaponTargets[slotIndex]` — своя цель у каждого оружия.
Режимы мыши `MapTool` (NONE/WEAPON/SCAN) — эксклюзивный перехват ЛКМ.

**Архитектура:** `Main.kt` 2388 → ~1760 строк; вынесены `loadout/`, `combat/`,
`activity/`, `market/`, `storage/`.

**Тесты:** 1308 → 1610.

## 17. СДЕЛАНО 2026-10-22 (TD-230: реплей)

**Зачем:** MVP — solo, но без лога команд и автосейва будущая сеть — фантазия,
а воспроизведение багов невозможно.

**Новый модуль `:replay-model`** (зависит только от `:core`, моделей и Jackson):
- `CommandLog` + `CommandKind` + `LoggedCommand` — append-only лог,
  сортировка строго `(tick, sequence)`, потолок 200k с счётчиком `dropped`;
- `AutoSave` + `AutoSaveService` — атомарная запись (`.tmp` + `ATOMIC_MOVE`),
  резерв `.bak`, версионность формата;
- `SessionSnapshotter` — `capture`/`restore` состояния;
- `ReplayEngine` + `CommandExecutor` — прогон без знания о сессии;
- `AutoSaveTrigger` + `AutoSaveCoordinator` — события + страховка 18k тиков.

**В сессии:** 14 точек мутации пишут в лог; `SessionCommandExecutor`
диспетчеризует по `CommandKind` (исчерпывающий `when` без `else`);
`SystemSession.replayCommands()` — точка входа.

**Детерминизм:** `EventFactory.at(tick)` вместо wall clock, монотонный ID
вместо UUID. `ReplayDeterminismTest`: живой прогон ≡ реплей (4 теста).

**Осталось для сети:** `playerShipRef` — один, `Screen` глобальный.
Помечено в TD-230 §7, не рефакторилось.

Обновлять при значительных изменениях.

## 18. СДЕЛАНО 2026-10-23 (TD-213/214: задержка чата)

**TD-213:** `AppSettings.botMessageDelayMs` (0–3000 мс, шаг 100) — задержка
реплик бота в `ChatLog` больше не жёстко 1500 мс. Слайдер в `SettingsDialog`,
параметр передаётся из `QuestActivityScreen` → `ChatLog`.

**TD-214:** `ActivityDetailHost` считает фолбэк `flushPendingChat` как
`text.length * 20 + botReactions.size × botMessageDelayMs + 500 мс`,
а не фиксированные 2600 мс. При высоких настройках задержки (3000 мс)
и множественных бот-реакциях фолбэк не срабатывает раньше очереди.
Скидывать первым сообщением в новой сессии.

Версия: 2026-10-23 v15.4 (закрыты TD-213/214 — настраиваемая задержка бота, учтён botReactions в фолбэке, 9 тестов AppSettings; TD-22-Ф3a — рынок: minTier, minReputation, MarketKind.HULL)
