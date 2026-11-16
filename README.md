# OnCraft — космическая RPG в духе Space Rangers 2

Модульный Kotlin/Gradle проект: галактическая песочница, квесты (Activity/JSON), полёт, симуляция мира.
**67 модулей**, 3747 тестов (0 падений), играбельный EXE. **v18.1** — сетевой кооп и распил `SystemSession`.

## Возможности

- **Галактика**: 6 систем, 14 маршрутов, топливо, прыжки, автопилот
- **Полёт в системе**: 2D-пространство, thrust/turn/autopilot, инерция, TimeScale
- **Спавн NPC**: детерминированный (seed), по зонам безопасности, LRU-кэш систем
- **Системная карта**: ASCII-рендер (игрок, звёзды, планеты, станции, jump points, NPC)
- **Квесты (Activity/JSON)**: 5 дней, 31 шаг, 7 финалов, d20 броски, социалка
- **Статы**: d20 rolls, crits (19-20), fails (1-2), thresholds, burnout (max 200)
- **Социалка**: help (+15), lie (+5 self, risk caught), steal (-10..+15, risk), silent, witness
- **Финалы**: 7 endings (burned, own, together, crack, almost, item, dead)
- **Author Lines**: [author], [customer], [compiler] — 3 голоса, fallback chain
- **Боты**: passive stat growth simulation per day
- **Миссии и диалоги** (JSON, data-driven)
- **Blueprints**: один JSON — целый корабль/персонаж (ship, pilot, inventory, loot, faction, behavior)
- **Планеты** с 7 типами заведений (космопорт, рынок, бар, верфь, больница, банк, правительство)
- **Солнечная система**: 8 планет, Церера и Плутон-Харон, Сатурн с кольцами; орбиты спутников не пересекаются с соседними планетными орбитами. Плутон и Харон обращаются вокруг общего барицентра, который лежит вне Плутона; планеты от Венеры до Сатурна разнесены дополнительно, карта 8400
- **Персонажи, корабли, предметы**: factory + resolver, override stats
- **Инвентарь**: immutable stacking
- **События** (EventBus): 100+ типов, авто-append в EventStore
- **Сохранение/загрузка**: атомарные записи, миграции v1→v2→v3→v4, fallback FAT32
- **i18n**: EN + RU полностью, 8 языков-заглушек (zh, es, de, fr, pt-BR, ja, ko, it)
- **Мультиплеер**: модель + engine (заглушка для offline)
- **Симуляция мира** ✅ (Фаза 2):
  - LOD-тиры: NEAR / MID / FAR / DORMANT с разными интервалами тиков
  - PersistentInstance + InstanceRegistry — NPC переживают enter/leave
  - NpcFlag (16 флагов) + NpcPriorityScorer — приоритет симуляции
  - NpcRelation — персональная репутация per-NPC, per-player
  - Fractional velocity accumulation (position при thrust < 1.0)
- **Репутация** ✅ (Фаза 2):
  - ReputationEngine — чистая логика (event + context → deltas)
  - QuestCompletedRule → faction rep (+20 за квест)
  - 5 уровней: ALLIED / FRIENDLY / NEUTRAL / UNFRIENDLY / HOSTILE
  - 4 механики: убеждение, угроза, подарок, долг
  - Процедурные фракции из JSON (content/factions/*.json — DLC-friendly)
  - Bartering: скидка при покупке + надбавка при продаже

## Быстрый старт

**Требования:** JDK 17+, Gradle 8.13+

**Windows (PowerShell):**
```powershell
cd C:\Users\User\IdeaProjects\oncraft
Remove-Item -Recurse -Force .\app\build -ErrorAction SilentlyContinue
.\gradlew.bat clean build :app:installDist --rerun-tasks
chcp 65001
.\app\build\install\app\bin\app.bat

./gradlew clean build :app:installDist --rerun-tasks
./app/build/install/app/bin/app

> help
> map
> goto ironhold
> enter ironhold
> system                      # карта + Contacts
> autopilot 400 500
> tick 20
> land ironhold_prime
> visit 1
> leave
> takeoff
> start example.qm
> choose 1
> status
> exit

## Структура проекта

### Внешний рендер (v17.0)

Ядро отделено от рендера: 3D-клиент живёт отдельным процессом.

```powershell
# Терминал 1 — ядро + мост (headless, без Compose)
.\gradlew.bat :render-bridge:run --console=plain

# Терминал 2 — окно LWJGL
.\gradlew.bat :render-lwjgl:run --console=plain
```

Порт и система настраиваются: `-Doncraft.render.port=4748 -Doncraft.systemId=<systemId>`.
Замер кадров — `-Doncraft.render.benchmark=true` (пишет `render-lwjgl/build/reports/render/frame.txt`).
Приёмка и цифры — `docs/render-acceptance.md`, решение — `docs/adr/002-render-bridge-and-llm.md`.
Нативный импорт GLB, Земля с объёмными облаками и ночными огнями — `docs/render-earth-import.md`.
Происхождение и лицензии ресурсов рендера — `docs/ASSET-LICENSES.md`.

### Rust + wgpu native client

Клиент на Rust рисует ту же сцену через wgpu (DX12/Vulkan/GL) в 3D:
перспективная камера, корабли с мешем и вращением по курсу, планеты/луны/
станции сферами с Lambert-освещением, jump points кольцами. Земля
(`model_id = "habitable"`) использует импортированный OCM1-меш и две
текстуры — дневную basecolor и ночные огни городов. Облака
перенесены с LWJGL-эталона и работают профилями: у Земли тонкий земной
слой, у `model_id = "gas_giant"` — толстый полосчатый с широтными ветрами
и большим пятном (до четырёх планет с облаками за кадр, ближайшие к
камере). Вблизи облака объёмные, а когда диск планеты на экране меньше
~140 px, рисуется та же погодная карта 2D-слоем — мелкий диск не рябит;
в зоне 90..140 px слои смешиваются. Текстуры планет создаются с полной
мип-цепью и анизотропной фильтрацией, чтобы не «пикселить» при движении.
В центре системы светит звезда из `starClass`: эмиссивное ядро с лимбовым
потемнением и аддитивным ореолом. Круги орбит планет центрированы на
звезде, круги лун — на своей планете; линии только читают глубину, поэтому
прячутся за телами и не перекрывают их.
HUD собран по
B8-компоновке: верхняя строка, корпус/щит, активности, карточка цели, док
оружия и нижняя панель. Запуск живой сцены в один клик — из корня
репозитория:

```bat
run-rust-client.bat
```

Лаунчер поднимает `:render-bridge:run` с посадкой у Земли и боевым стендом,
ждёт порт `4747`, пересобирает release-окно и после закрытия останавливает
мост, который стартовал сам. Аргументы клиента передаются дальше, например
`run-rust-client.bat --no-audio`. По умолчанию окно идёт через GL: после
сбоя `dxgmms2.sys` D3D12 на хосте запрещён.

Проверить все пайплайны и шейдеры без Kotlin-моста можно встроенной сценой:

```bat
render-client-rs\target\release\oncraft-native.exe --window --backend gl --demo --connect-seconds 6 --no-audio
```

Управление в окне: ЛКМ по кораблю — выбор, ЛКМ по врагу — старт боя или
назначение цели; `A` — зарядить всё оружие, `1`–`4` — переключить слот;
`Space` — ход; `L` — посадка и её подтверждение; на планете `1` — станция,
`T` — взлёт; `Esc` — закрыть диалог или станцию; колесо мыши — зум;
ПКМ + движение мышью — вращение камеры вокруг корабля.

> После сбоя драйвера `dxgmms2.sys` создавать D3D12 device на хосте нельзя.
> DX12-приёмка Rust-клиента выполняется только в Windows Sandbox с
> `<VGpu>Disable</VGpu>` и WARP:
> `powershell -File sandbox/launch-rust-sandbox.ps1`. Результаты —
> `sandbox/results/rust-dx12-warp.txt`; подробности — `docs/render-backends.md`.

### Браузерный HUD

Настраиваемый web-интерфейс из `ui-web/` работает как альтернативный клиент того же `render-bridge`: Kotlin-ядро остаётся источником состояния и обрабатывает команды схемы `render-api v1`.

```bat
play-web.bat
```

Лаунчер собирает HUD, запускает ядро и открывает `http://127.0.0.1:4780`. Требуются JDK 17+ и Node.js LTS; LWJGL для этого варианта не запускается. Нажатие Enter в окне лаунчера останавливает запущенные им процессы. Подробности, ручной запуск и ограничения — `ui-web/README.md`.

Web HUD и LWJGL не являются двумя одновременными multiplayer-клиентами: это альтернативные интерфейсы одного локального игрока.

### Модульный звук OpenAL

`:audio-engine` предоставляет единый `AudioEngine` для Compose и LWJGL, а `:audio-openal` подключается только в их точках входа через `OpenAlBootstrap.install()`. Поддерживаются короткие эффекты, циклы, позиционный звук, несколько независимых потоков и музыкальные плейлисты с repeat/shuffle. WAV, MP3, OGG и FLAC декодируются во время воспроизведения без JavaSound; ошибка аудиоустройства оставляет безопасный no-op backend.

```powershell
# JVM-тесты аудио (аудиоустройство не требуется)
.\gradlew.bat --no-daemon :audio-engine:test :audio-openal:test

# Opt-in проверка реального OpenAL device/context
.\gradlew.bat --no-daemon :audio-openal:openAlSmoke
```

Спецификация — `docs/superpowers/specs/2026-10-31-openal-audio-backend-design.md`.

### Ядро
| Модуль | Назначение |
|--------|------------|
| :core | Result<T>, OnCraftError, JsonUtil |
| :i18n | Локализация (EN, RU + 8 заглушек) |

### Модели данных
| Модуль | Назначение |
|--------|------------|
| :entity-model | Базовые сущности, Coordinates |
| :template-model | Шаблоны (Ship, Character, Item) |
| :item-model, :inventory-model | Предметы, инвентарь |
| :character-model, :ship-model | Персонажи, корабли |
| :activity-model | Квесты (Activity, Step, Choice, Condition) ✅ |
| :activity-engine | Движок квестов (ActivityEngine, FinaleResolver) ✅ |
| :stat-model | Параметры, ресурсы, пороги ✅ TD-117 |
| :stat-engine | d20 броски, криты, фейлы ✅ TD-120 |
| :social-model | Социальные действия ✅ TD-116 |
| :social-engine | Социальный движок ✅ TD-119 |
| :galaxy-model | Галактика, системы, планеты |
| :player-model | Состояние игрока |
| :dialogue-model | Диалоги |
| :blueprint-model | Blueprint'ы (JSON-сущности) |
| :grid-model, :system-state, :tick-model | Пространство, состояние системы, время |

### Движки
| Модуль | Назначение |
|--------|------------|
| :formula | Язык формул |
| :galaxy-engine | GalaxyEngine (travel, land, takeoff) |
| :player-engine | PlayerEngine |
| :flight-engine | FlightEngine (thrust, autopilot, tick) |
| :blueprint-engine | BlueprintSpawner, LootRoller |
| :dialogue-engine | Логика диалогов |
| :event-model, :event-engine | EventBus, EventStore |
| :multiplayer-model, :multiplayer-engine | Мультиплеер (stub) |
| :world-model, :world-engine | LOD-тиры, persistent instances, NPC priority |
| :reputation-model, :reputation-engine | Репутация (faction + personal) |

### Сохранение, UI, приложение
| Модуль | Назначение |
|--------|------------|
| :save-model | GameSaveService, миграции, атомарные записи |
| :ui-desktop | Compose Desktop UI ✅ |
| :app | Main.kt, FileSource'ы, сборка движков |
| slices-core | EventBus, WorldClock, RNG, TickConfig ✅ |
| slices-content | 14 FileXxxSource (JSON loading) ✅ |
| slices-registry | Index/registry layer, content validation ✅ |
| slices-domain | Game engines (dialogue, galaxy, reputation) ✅ |
| slices-player | Player factories, settings ✅ |
| slices-session | Runtime session, flight, combat, activities ✅ |
| slices-root | Root facade ✅ |
| session-api | Interface for UI (FlightSession) ✅ |

**LEGACY (удалено TD-110):** :quest-model, :parser-qm, :parser-qmm, :mission-model, :mission-engine, :ui-cli
Архитектура
Проект строго модулярен. Каждый модуль зависит только от нижестоящих.

Ключевые правила:

api(project(...)) — для библиотечных модулей

implementation(project(...)) — для прикладных (:ui-cli, :app)

Иммутабельные состояния (каждое изменение — новый state)

Result<T> вместо throw

Data-driven: контент в JSON (content/, quests/, galaxy/)

Сохранения
Формат: JSON, посекционный (player, quest, galaxy, rng, multiplayer)

Миграции: v1 → v2 → v3 → v4, применяются автоматически при загрузке

Атомарные записи: writeString(tmp) → move(ATOMIC_MOVE)

Fallback для FAT32: copy + delete

Зависимости
Библиотека	Версия
Kotlin	2.1.20
Gradle	8.13
Jackson	2.18.2
JLine	3.29.0
JUnit 5	5.11.4
Kotlin Coroutines	1.10.1
SLF4J	2.0.16
Тесты
powershell
.\gradlew.bat test                          # все
.\gradlew.bat :blueprint-engine:test --rerun-tasks
.\gradlew.bat :flight-engine:test --rerun-tasks
Документация
AI_CONTEXT.md — контекст для AI-ассистента (самый актуальный)

ARCHITECTURE.md — архитектура и потоки данных

docs/QUESTS.md — создание квестов

docs/GALAXY.md — создание галактики

docs/CLI.md — справочник команд

docs/SAVE_FORMAT.md — формат сохранений

## Статус

**Фаза 2 (Stat/Social/Finales) — завершена ✅ (v14.0)**

Работает:
- Activity-квесты (JSON): 5 дней, 31 шаг, 7 финалов, d20 броски, социалка
- Статы: d20 rolls, crits (19-20), fails (1-2), thresholds, burnout (max 200)
- Социалка: help, lie, steal, silent, witness — 3 бота (k0s, mur1, gr1m)
- Author Lines: [author], [customer], [compiler] — 3 голоса, fallback chain
- Галактика: 6 систем, 14 маршрутов, топливо, прыжки, автопилот
- Полёт: 2D-пространство, thrust/turn/autopilot, инерция, TimeScale
- Спавн NPC: детерминированный (seed), по зонам
- Системная карта: ASCII 50×20
- Blueprint'ы (11): ship + pilot + inventory + loot + faction
- Save/load + миграции v1→v4, атомарные записи
- i18n: EN + RU + 8 заглушек
- EventBus (100+ типов)
- LOD-тиры: NEAR/MID/FAR/DORMANT, persistent NPC
- Репутация: QuestCompletedRule → faction rep
- Compose Desktop UI: терминальный стиль КР2, 3 колонки, SocialWizardPanel
- EXE собран: `./gradlew :ui-desktop:createDistributable`

Дальше: расширение контента corelib, TD-22-reputation-adapter-leak, ShipScreen mass UI.

Лицензия
Уточняется.