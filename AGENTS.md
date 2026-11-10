# OnCraft — руководство для разработчика и AI-агента

Этот файл описывает текущий код. Датированные TD, ADR, specs и plans в `docs/` — исторические документы; перед изменением архитектуры сверяйся с исходниками. Полная карта модулей — в [docs/MODULES.md](docs/MODULES.md), потоки и протоколы — в [ARCHITECTURE.md](ARCHITECTURE.md).

## 1. Архитектура

### Bootstrap

Точка входа — `RootSlices.bootstrap(args)`. Загрузка последовательная:

```text
AppConfig.fromArgs
  → CoreSlices.load
  → ContentSlices.load
  → RegistrySlices.load
  → DomainSlices.load
  → PlayerSlices.load
  → SessionSlices.load
  → RootSlices
```

| Слой | Ответственность |
|---|---|
| `:slices-core` | `AppConfig`, EventBus/EventStore, WorldClock, RNG, TickConfig |
| `:slices-content` | 16 файловых источников JSON-контента |
| `:slices-registry` | typed registries, карты контента, image manifest, валидаторы |
| `:slices-domain` | dialogue, galaxy, itemResolver, blueprintSpawner, multiplayerEngine |
| `:slices-player` | фабрики PlayerEngine и dialogue action applier, SettingsStore |
| `:slices-session` | SystemSession, ActivitySlices, GameLoop, runtime-сессия; реализует `AutoCloseable` |
| `:slices-root` | составной `RootSlices` и единый bootstrap |
| `:session-api` | `FlightSession` — граница между UI и сессией |

Правила:

- UI работает через `FlightSession`, не кастует сессию к `SystemSession`.
- Доменные модули не импортируют Compose или LWJGL.
- `SessionCacheStore` — изменяемый край кэша системных сессий; не размножать такое состояние по другим slice-объектам.
- `RootSlicesFacade`, `QuestEngine`, `QuestLoader`, legacy mission/QM API и `:ui-cli` удалены. Не возвращать их по старым документам.
- `:app` не является игровым CLI: он выполняет bootstrap, регистрирует save-секции и печатает диагностику.

### Runtime и рендер

- `GameLoop` находится в `:slices-session`; мир тикает без Compose.
- Основной UI — `:ui-desktop` (Compose Desktop).
- Внешний рендер разделён на `:render-api`, `:render-bridge`, `:render-lwjgl`. Мост и GL-клиент — отдельные процессы, соединение по loopback TCP, порт по умолчанию `4747`.
- `RenderSnapshot` и команды версионируются схемой `1`; доменные типы не проходят через render API.
- Сетевые команды применяются на границе прохода игрового цикла через `CommandGate`. Повтор `commandId` не должен применять команду повторно.
- Server pending queue ограничена 1024 командами. Переполнение сервера — `COMMAND_QUEUE_FULL`, eviction на клиенте — `COMMAND_QUEUE_OVERFLOW`; также используются `DISCONNECTED` и `INCOMPATIBLE_SCHEMA`.
- GL-вызовы выполняет только поток, владеющий контекстом. Compose↔OpenGL interop не добавлять.
- TCP-мост — локальный транспорт одного игрока, не реализация multiplayer.
- `ui-web/` — настраиваемый браузерный HUD и альтернативный клиент того же моста. `ui-web/server/runtime-server.mjs` только ретранслирует versioned render messages между loopback WebSocket и TCP; игровые правила в Node/React не дублировать.
- Live web HUD запускается через `play-web.bat`; `npm run dev` без `?runtime=live` остаётся демонстрационным режимом для разработки компоновки.
- Для render-модулей действуют quality gates LINE ≥ 80 %, BRANCH ≥ 75 %; GL-only классы `:render-lwjgl` исключены осознанно.

Запуск и команды описаны в [README.md](README.md), приёмка — в [docs/render-acceptance.md](docs/render-acceptance.md).

## 2. Ключевые API

### Состояние системы и корабля

- `SystemState.findShip(id): ShipInSpace?`
- `ShipInSpace.shipId` — не `id`.
- `ShipInSpace.ship: ShipInstance`
- Для интерполяции использовать float-path (`positionFloat`, `positionAtFloat`), не округлять координаты заранее.
- `ShipInstance` хранит hull/shield/fuel, слоты, имя и `templateId`.
- `Slot` содержит `type`, `moduleId`, `locked`, `enabled`, `energyAllocation`; вычисляемое `isEmpty`.

### FlightSession

UI использует контракт `FlightSession`: карта и состояние системы, игровое время, `playerShip()`, команды корабля, автопилот, проверка посадки, `tick`, масштаб времени и `replaceState`. Не расширять UI прямым доступом к внутренностям `SystemSession`.

### Activity

Активная система заданий — Activity, а не legacy Quest/Mission:

- `Activity`: обязательные `id`, `kind`, `title`, `steps`, `source`.
- `kind`: `STORY`, `LORE`, `WORK`, `EVENT`; `source`: `DIALOGUE`, `STATION`, `PLANET`, `EVENT`.
- `Step` содержит condition/action/rewards, choices и переходы. Поле названия Activity — `title`, не `name`.
- `SET_FLAG` использует `key/value`, `ADD_REPUTATION` — `delta`, `WAIT` — `ticks`, `compilerLines` — массив строк.
- Глобальные флаги — `PlayerState.flags`; числовые и строковые параметры активности — `questStats` и `stringStats`.
- Состояние и обработка событий — `ActivityState` и `ActivitySlices`; диалоги запускают Activity через действия диалога.

Схема JSON и ограничения валидаторов — в [docs/QUESTS.md](docs/QUESTS.md) и [content/README.md](content/README.md). Примеры `.qm` и `mission_template.json` в `docs/modding/examples/` относятся к удалённой системе.

### Прочие границы

- `AssetRef` находится в `:core` (`org.oncraft.core.asset.AssetRef`).
- `ModuleWeaponResolver` собирает оружие из слотов через ModuleRegistry; выключенные, обесточенные и сломанные модули не дают рабочего оружия.
- Корпус — источник базового hull HP и занимает центральный `HULL`-слот; реактор — отдельный модуль.
- `GridNavigator` отвечает за навигацию внутри системы; `GalaxyEngine` — за маршруты и прыжки между системами.

## 3. Сохранения и детерминизм

- `SaveFormat.CURRENT_VERSION = 1`; production `SaveMigrator` создан с пустым списком миграций. Миграций старых версий сейчас нет.
- GameSave v1 содержит секции `player`, `galaxy`, `rng`, `multiplayer`, `instances`, `market`. Отдельной quest-секции нет: Activity входит в player state.
- При загрузке версия проверяется. Несовместимое изменение формата требует новой версии и миграции; не утверждать, что v1 мигрируется автоматически.
- Обычный save пишется через `<slot>.json.tmp`, затем `ATOMIC_MOVE + REPLACE_EXISTING`, с fallback на `REPLACE_EXISTING`. `player.json` не является именем слота.
- Replay-autosave — отдельный формат v1: `autosave.json`, `autosave.json.bak`, `commands.json`; вложенные system/player state хранятся как JSON-строки.
- Игровая логика использует seeded RNG и стабильный порядок итерации. Wall clock, `Random.Default`, `HashMap`-порядок и параллельные потоки нельзя вводить в детерминированные расчёты.
- Save и replay — разные контракты; не подменять один другим.

Подробности — в [docs/SAVE_FORMAT.md](docs/SAVE_FORMAT.md).

## 4. Сериализация и контент

- Jackson: поля data class помечать `@JsonProperty`, задавать безопасные defaults; рекомендуется `@JsonCreator`.
- `FAIL_ON_UNKNOWN_PROPERTIES = false` в ObjectMapper.
- Вычисляемые свойства, которые не должны сериализоваться, помечать `@get:JsonIgnore` или эквивалентной аннотацией.
- Для enum-полей JSON использовать `enum class`; sealed-иерархии требуют явной полиморфной настройки.
- Не hardcode'ить пути: использовать `AppConfig`/system properties и рабочий каталог проекта.
- Blueprint — шаблон без runtime-состояния; save — изменяемое состояние экземпляра.
- После изменения JSON проверять загрузку контента и соответствующие валидаторы. Не все ссылки `Step.imageId`/`locationId` проверяются автоматически.

## 5. UI, аудио и тесты

### UI

- Новые компоновки и визуальные решения сначала собираем в автономном HTML-макете, показываем владельцу и только после подтверждения переносим в живой UI с тестами. **Основной и единственный эталон UI — `ui-web/prototypes/city-command-center-v8.html` (B8).** Все визуальные правки сначала выполняются в нём; параллельные новые макеты не создаём. Остальные макеты, временные копии в `.superpowers/brainstorm/` и живые клиенты не являются источником визуальной истины. Правило зафиксировано в `docs/TD-B8-UI-REFERENCE.md`.
- Макет содержит только демонстрационное UI-состояние и не дублирует игровые правила. При переносе данные берутся из `FlightSession`/versioned render contract; неизвестные значения показываем честно, не подставляем макетные числа в live-режим.
- Навигация идёт через `navigateTo(...)`; для кликов используется `SoundButton`.
- Изменения доменного состояния, видимые Compose, должны публиковать соответствующее событие или проходить через observable UI-state. Обычный `var` сам не вызывает recomposition.
- Не вызывать `playerEngine.updateActive` рекурсивно внутри его лямбды: повторный захват mutex приведёт к deadlock.
- В `ui-desktop/src/test` есть JVM и headless Compose UI-тесты, включая навигацию и взаимодействия. Утверждение «у UI нет тестов» устарело.
- Canvas-элементы не всегда видны semantics; в UI-тестах использовать существующие test hosts, `contentDescription`, координатные жесты и `waitForIdle()`.

### Аудио

- `AudioEngine` — публичный фасад; домен не импортирует OpenAL.
- `OpenAlBootstrap.install()` вызывается в entry points `:ui-desktop` и `:render-lwjgl`; `NoopAudioBackend` безопасен при отсутствии устройства.
- Один daemon-поток владеет OpenAL device/context. Пул содержит 32 source; музыка и независимые потоки не вытесняются короткими эффектами.
- Поддерживаются WAV, MP3, OGG и FLAC. Исходные файлы не перекодировать, JavaSound/`mp3spi` не возвращать.
- Нативная opt-in проверка — `:audio-openal:openAlSmoke`.

### Проверки

- После критического сбоя `dxgmms2.sys` 09.11.2026 DX12 renderer и его GPU-приёмку запускать только в Windows Sandbox с `<VGpu>Disable</VGpu>` и `--adapter warp`. На хосте разрешены компиляция и статические/CPU-проверки, но не создание D3D12 device. Не включать компоненты Windows и не перезагружать машину без отдельного явного подтверждения владельца.

Запускать узкие проверки затронутых модулей, затем необходимые интеграционные:

```bash
./gradlew :slices-session:test :ui-desktop:test
./gradlew :render-api:check :render-bridge:check :render-lwjgl:check
./gradlew :audio-engine:test :audio-openal:test
```

Для UI — `./gradlew :ui-desktop:run`. Для внешнего рендера сначала `:render-bridge:run`, затем `:render-lwjgl:run` в другом терминале. После ручной приёмки остановить оба процесса.

`clean` и `--rerun-tasks` использовать только при необходимости. Не копировать старые количества тестов или «0 failures» в документацию без свежего прогона.

## 6. Правила изменений

1. Сначала прочитать текущий код и ближайшие тесты, затем датированный design-документ.
2. Не менять домен ради удобства отрисовки: расширять `FlightSession` или версионированный render contract.
3. Сохранять детерминизм, обратную совместимость JSON и существующие save-проверки.
4. Для сложного рефакторинга сначала записать ограничения и план; не смешивать независимые изменения.
5. Не возвращать удалённые модули и API из исторических документов.
6. Перед завершением проверить diff, ссылки/запуск и тесты, относящиеся к изменению. Явно сообщать, что проверено, а что нет.
