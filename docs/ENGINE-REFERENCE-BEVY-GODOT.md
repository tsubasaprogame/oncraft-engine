# Референс уровня движка: Bevy и Godot → OnCraft (Kotlin + Rust)

Дата: 2026-12-07. Статус: рабочий документ для планирования, не TD и не отчёт о статусе.

## 1. Зачем этот документ

Владелец хочет вывести OnCraft на уровень «настоящего движка», сохранив текущую
связку: **ядро на Kotlin/JVM, рендер на Rust/wgpu**. Референсы — Bevy 0.20.1
(Rust, ECS, MIT/Apache-2.0) и Godot 4.7.2 / 4.8 RC (C++, MIT, полный редактор).

Документ отвечает на три вопроса:

1. Что именно делает эти движки «движками», а не наборами библиотек.
2. Что из этого можно и нельзя перенести в архитектуру Kotlin + Rust.
3. В каком порядке строить, чтобы получить измеримый результат, а не бесконечный рефакторинг.

## 2. Где OnCraft сейчас

Сильные стороны, которые нельзя потерять:

- **Детерминированный домен.** `RootSlices.bootstrap` поднимает 7 слоёв; мир тикает
  без UI; RNG сидирован; события переводятся на тик; replay и save разделены.
- **Граница `FlightSession`.** UI не кастует сессию к `SystemSession`; домен не
  зависит от Compose и OpenGL.
- **Версионированный render-контракт.** `RENDER_SCHEMA_VERSION = 1`,
  `RenderSnapshot`/`RenderDelta`, команды, `CommandGate`, идемпотентность `commandId`.
- **Отдельный рендер-клиент.** `:render-bridge` + Rust/wgpu-клиент по loopback TCP
  (JSON Lines, лимит 8 MiB), Vulkan/DX12/GL, headless-замеры и GPU-пробники.
- **Сохранения и контент.** Секционный `GameSave` v1, replay-autosave v1,
  data-driven контент из JSON, валидаторы.

Чего не хватает до уровня Bevy/Godot (по существу, а не по галочкам):

| Область | OnCraft сейчас | Уровень движка |
|---|---|---|
| Композиция | Ручная сборка slices | Плагины с зависимостями и порядком |
| Кадр | `GameLoop` + рендер-цикл клиента | Расписания фаз и render graph |
| Ассеты | JSON + ручные загрузчики | Импорт, кэш, хэши, hot reload |
| Редактор | Нет | Инспектор, дерево сцены, ассеты, play-in-editor |
| Протокол | JSON Lines | Бинарный, сгенерированный из схемы |
| Инструменты | Логи и пробники | Профайлер, отладчик, golden frames |
| Платформы | Desktop JVM + native Rust | Упаковка, кросс-платформа, экспорт |
| Расширения | Правка кода | Плагины/моды с версионированным API |

## 3. Что определяет «уровень движка»

Не количество фич, а свойства:

1. **Композиция.** Новый проект, фича или платформа собираются из модулей без
   правки ядра. В Bevy всё — плагины, включая рендер и UI. В Godot всё — узлы,
   серверы и аддоны.
2. **Предсказуемый кадр.** Явные фазы: ввод → команды → симуляция → извлечение →
   рендер. Фиксированный шаг симуляции и интерполяция рендера.
3. **Данные отдельно от представления.** Домен не знает про GPU; рендер не знает
   правил. В Godot это серверы, в Bevy — render world и extraction.
4. **Конвейер ассетов.** Импорт, кэш, зависимости, хэши, горячая перезагрузка.
5. **Инструменты.** Без редактора, инспектора и профайлера движок остаётся
   фреймворком.
6. **Контракты.** Версии схем, API плагинов, форматов сохранений; миграции.
7. **Воспроизводимость.** Реплей, детерминизм, golden-тесты.
8. **Упаковка.** Один шаг сборки → запускаемый пакет на целевой платформе.

## 4. Bevy 0.20.1: что взять

Версия: 0.20.1 (2026-10-28), 817 PR / 227 участников; ломающие изменения примерно
раз в квартал. Лицензия MIT/Apache-2.0, 50k+ звёзд. Это **code-first ECS-движок**:
`World` хранит сущности, компоненты и ресурсы; сущности — generational id;
компоненты — обычные структуры; запросы — типы с фильтрами `Changed/Added/With/Without`.
Системы выполняются планировщиком (`SingleThreaded`/`MultiThreaded`), порядок
задаётся сетами и `chain/before/after`; в 0.20 появились «слабые» варианты
(`before_weak`), которые упорядочивают только конфликтующие системы, и
`summary_tick` для ускорения change detection. Команды отложенные, `ApplyDeferred`
вставляется автоматически; есть два механизма событий: observers (немедленные) и
messages (буферизованные).

Композиция: `App` = `World` + расписания + `SubApp`; `Plugin::build(&mut App)`.
`PluginGroup` позволяет не форкать движок, а заменять части:
`DefaultPlugins.set(X).disable::<Y>().add_before::<Z>(W)`. `MinimalPlugins`
оставляет только task pool, frame count, time и schedule runner — это headless-режим.
Игровые фичи сами являются плагинами.

Рендер: главный мир и **render world** (`RenderApp`) разделены. Каждый кадр
`ExtractSchedule` копирует данные, затем идут фазы
`ExtractCommands → PrepareAssets → Queue → PhaseSort → Prepare → Render → Cleanup`.
**Node-based RenderGraph API в 0.20 больше нет**: `CameraRenderGraph` — это метка
расписания камеры, а рисование организовано render phases (queue → sort → batch →
draw) для каждого view. Render world retained с 0.16; UI retained, кроме
прозрачного UI (миграция не завершена). Pipelined rendering (рендер в отдельном
потоке) входит в `DefaultPlugins` вне wasm. wgpu 30: Vulkan/Metal/DX12/GL/WebGPU.
Стабильно: PBR, 2D, фазы, GPU-driven 3D. Экспериментально/opt-in: Solari path
tracer, DLSS, mesh shaders, WESL.

Ассеты: `AssetServer::load(path) -> Handle<T>`; handles refcounted, дедуп по пути;
`Assets<T>`, `AssetEvent`, `AssetChanged`; зависимости через
`VisitAssetDependencies`/`#[dependency]`. Hot reload — feature `file_watcher`
(desktop). `AssetMode::Processed` + `asset_processor` — build-пайплайн
source → processed с детерминированным импортом и сжатием (BCn/ASTC).

Сцены: `DynamicScene` **удалён**; вместо него BSN (`Scene`, `bsn!`, patching,
composition, caching). **Формат `.bsn` ещё не поставляется**, официального
hot reload сцен нет. Сохранение мира — `bevy_world_serialization`
(`DynamicWorld`, `.scn`/`.scn.ron`). Основа — reflection (`Reflect`,
`TypeRegistry`), на нём же BRP и редакторские инструменты.

UI/аудио/время: `bevy_ui` — flexbox + CSS grid, `Val` в px/%/vw/vh/em/rem;
`bevy_ui_widgets`/Feathers; старый `Interaction`/`Button` помечен deprecated в
пользу observers/picking. Аудио — rodio, небольшой API без микшера/DSP-графа.
Время — `Time<Real> → Time<Virtual> → Time<Fixed>`; фиксированный шаг по умолчанию
**64 Гц** (выбран, чтобы не биться с 60 Гц и быть точным во float), аккумулятор и
`overstep()`. Для тестов — `TimeUpdateStrategy`.

Детерминизм: ломается порядком конфликтующих систем, параллельным применением
команд, f32, переменным `max_delta`, переиспользованием entity id и порядком
HashMap. Есть ambiguity detection, `shuffle_seed` для property-тестов,
single-threaded executor и `FixedTimesteps`. Сеть — сторонние `bevy_replicon`
(server-authoritative) и `lightyear` (prediction/rollback, версии привязаны к Bevy).

Инструменты: **официального редактора в 0.20 нет**; `bevy_editor_prototypes`
архивирован. Есть `bevy_remote` (BRP: JSON-RPC over HTTP — query/get/mutate/watch/
schema), `bevy_dev_tools` (инспекция, diagnostics, system stepping),
`bevy-inspector-egui`. Компиляция ускоряется dynamic linking, lld/mold,
opt-level=1 для dev.

Что копировать концептуально:

- **Плагин как единица композиции** с override-семантикой (`set/disable/add_before`).
  В OnCraft — `EnginePlugin` + `PluginGroup`-подобный builder.
- **Явные расписания + ambiguity detection.** Не «tick всё подряд»; проверять,
  что новые системы не меняют порядок молча.
- **Main world / render world + extraction.** Домен отдаёт неизменяемый снимок,
  рендер строит свой мир. Retained-диффинг не делать сразу: Bevy шёл к нему годы.
- **Render phases, а не жёсткий список.** Очередь → сортировка → батчи → draw на
  view; граф проходов — уже наша реализация поверх этого.
- **Ассеты: handles, refcount, зависимости, processed-режим, hot reload.**
- **Reflection/type registry для редактора, save/load и remote-инспекции.**
  В Kotlin — KSP-дескрипторы, а не derive-магия.
- **Фиксированный шаг 64 Гц и `overstep`**, без влияния virtual-time clamp на
  симуляцию.
- **BRP-подобный JSON-RPC** (`query/get/mutate/watch/schema`) как контракт
  редактор ↔ рантайм.
- **Headless как first-class**: `MinimalPlugins`-аналог для CI, серверов и реплея.

Что **не** копировать:

- Полный ECS-переписывание домена. Иммутабельные данные + системы уже дают
  детерминизм и читаемость; ECS оправдан на десятках тысяч сущностей, но сломает
  сейвы и инварианты.
- Параллельный планировщик по умолчанию: для реплея порядок должен быть фиксирован.
- Query-DSL на типах: на JVM стирание типов и боксинг сделают его дорогим; нужны
  явные колонки/хэндлы или KSP-кодогенерация.
- Автоматические `ApplyDeferred`: неявные точки синхронизации — худший класс
  багов порядка.
- Compile-time плагины как единственный механизм: у Kotlin/JVM JAR/ServiceLoader.
- Ожидание, что редактор «появится сам»: у Bevy его до сих пор нет, а BSN/`.bsn`
  ещё в работе. Это прямое предупреждение для OnCraft.

## 5. Godot 4.7.2 / 4.8: что взять

Версия: 4.7.2 stable (2026-08-18); 4.8 — RC2 (2026-12-04), ещё не stable.
Лицензия MIT, 121k+ звёзд. Это **полный движок с редактором**, а не библиотека.

Модель объектов: `Object` — корень, зарегистрирован в `ClassDB`, без C++ RTTI,
ручное `memnew/memdelete`. `RefCounted` живёт через `Ref<T>` и умирает с последней
ссылкой; `Node` — ручное владение. Слабые ссылки — `ObjectID` + `ObjectDB`, не
сырые указатели. `Resource` — `RefCounted` с путём; `ResourceLoader` дедуплицирует
один ресурс на путь. `Node.owner` — не владение, а отметка «кто создал узел» для
сериализации сцены. Сигналы — именованные `Signal` + `Callable` с флагами
(`CONNECT_DEFERRED`); группы — строковые теги на `SceneTree`.

Сцена и цикл: `MainLoop` (`initialize/physics_process/process/finalize`) →
`SceneTree` (корневой `Viewport`, группы, пауза, смена сцены, `MultiplayerAPI`).
`_physics_process` идёт до фиксированного шага (по умолчанию 60 Гц),
`_process(delta)` — раз в отрисованный кадр с переменной дельтой. Обход —
pre-order по `process_priority`, затем по дереву; `_ready` — снизу вверх.
Пауза — `SceneTree.paused` + per-node `process_mode` (`PAUSABLE`, `WHEN_PAUSED`,
`ALWAYS`, `DISABLED`, `INHERIT`). Смена сцены откладывается до конца итерации.
**Это не ECS**: официальный FAQ говорит, что Godot использует наследование и
retained-объекты, а не компонентные массивы/архетипы.

Серверы — ключевая граница. Слои: `scene/` → `servers/` → `drivers/platform/`,
плюс общие `core/` и `main/`; зависимости односторонние. Серверы — синглтоны,
инициализируемые на старте; сцена ссылается на их данные через **RID**-хэндлы,
а не указатели. `RenderingServerDefault` владеет `CommandQueueMT` и отдельным
`server_thread`: вызовы из других потоков кладутся в очередь, возвращающие
значения — через `push_and_ret`/`sync`/`flush`. В коде есть предупреждение, что
синхронизация из главного потока каждый кадр — это стоп-кадр. `PhysicsServer3D`
использует тот же `WrapMT`-паттерн; отдельный физический поток — opt-in
(`physics/3d/run_on_separate_thread`, по умолчанию false). `AudioServer` микширует
на потоке аудиодрайвера; `NavigationServer3D` имеет `process/physics_process/sync`
и асинхронный bake.

Рендер: три рендерера — **Forward+** (clustered forward, desktop, RenderingDevice),
**Mobile** (single-pass forward, subpass-friendly), **Compatibility** (OpenGL/GLES3,
без RenderingDevice). Драйверы Vulkan/D3D12/Metal; OpenGL только для Compatibility.
`RenderingDevice` — абстракция уровня WebGPU. Проходы: shadow maps, depth prepass,
opaque, transparent, SSAO/SSIL/SSR/SSS, TAA, tonemapping; reverse-Z. Есть явный
**`RenderingDeviceGraph`**: отслеживает использование ресурсов, вставляет барьеры,
обрабатывает subpass и кэширует framebuffer/render pass. Редактор рисуется тем же
рендерером и UI; 3D-viewport использует тот же стек, что игра. 4.8 — инкрементальные
фичи (contact shadows, multi-bounce AO, decals в Compatibility, ASTC 6×6, node
groups, .NET 10), а не смена бэкенда; встроенный game view по умолчанию.

Импорт ассетов: рядом с исходником лежит committed `<asset>.import`; импорт пишет
скрытые артефакты в `res://.godot/imported/<name>-<hash>.ctex` (+ `.md5`), которые
не коммитятся. Реимпорт — по изменению MD5 источника. `ResourceImporter` —
базовый класс, `EditorImportPlugin` — кастомные импортёры. Runtime обязан идти
через `ResourceLoader`; чтение импортированного через `FileAccess` ломается в
экспорте. Экспорт собирает артефакты в `.pck` (или `.zip`), patch-PCK поддерживает
дельта-кодирование для DLC/модов; шаблоны экспорта — движковые бинарники под
платформу/архитектуру, пресеты в `export_presets.cfg`, CLI `--export-release`.

Скрипты и расширения: GDScript и C# — модули; GDExtension — версионированный C ABI
(`gdextension_interface.h`, `extension_api.json`, `.gdextension` с `entry_symbol`,
`compatibility_minimum/maximum`, `reloadable`). `ClassDB` — хаб рефлексии:
методы, свойства, сигналы, константы, инстанцирование. Плагины редактора —
`@tool`-скрипты, наследующие `EditorPlugin`, конфиг `addons/<name>/plugin.cfg`.
Hot reload явный: `GDScript::reload(keep_state)` + `pending_reload_state` переносят
значения между soft-reload.

Редактор: полноценное приложение на Godot, зависит от `scene → servers → core`,
но не наоборот. Инспектор генерируется из `ClassDB` (`PropertyInfo`, usage/hints);
`EditorInspectorPlugin` добавляет кастомные виджеты. Удалённое дерево —
`EditorDebuggerTree` по протоколу отладчика; плагины отладчика дают breakpoints,
remote-инспекцию, профайлер, мониторы. Настройки проекта — `project.godot` +
`ProjectSettings`, UI генерируется из метаданных. 4.8 запускает игру в отдельном
процессе (встроенный game view), что даёт изоляцию падений и remote-редактирование.

Сеть: `MultiplayerAPI` на `SceneTree`; `SceneMultiplayer` по умолчанию.
Транспорты — `MultiplayerPeer`: ENet (UDP), WebSocket, WebRTC. Высокоуровнево —
`@rpc`/`rpc_config`, `MultiplayerSpawner`, `MultiplayerSynchronizer`; низкоуровнево —
`PacketPeer`/ENet. Authority по умолчанию — peer 1 (сервер); `set_multiplayer_authority`
не реплицируется автоматически. Web — WebSocket/WebRTC, без ENet.

Экспорт: Windows/macOS/Linux/Android/iOS/visionOS/Web/dedicated server; feature tags;
Web — WebGL2, поэтому только Compatibility (Forward+/Mobile требуют WebGPU, которого
в браузерах нет). Консоли не в дереве: W4 Games продаёт middleware-порты; Foundation
получила технологию портирования с планом rollout в 2027.

Что копировать концептуально:

- **Трёхслойную границу** `scene → servers → drivers/platform` с односторонними
  зависимостями. У нас: Kotlin-сцена/домен → контракт сервера → Rust-платформа/рендер.
- **RID-подобные generational handles** для GPU/физики/аудио вместо указателей и
  JVM-объектов на границе.
- **`CommandQueueMT`-подобный буфер кадра** с явными `sync/flush`; тик Kotlin и
  present Rust развязаны, стоимость синхронизации видна.
- **Render graph с tracking ресурсов и кэшем проходов**; не тащить свой HAL поверх
  wgpu — wgpu уже даёт барьеры/бэкенды.
- **Импорт как content-hash пайплайн**: sidecar-метаданные, кэш, CLI, extension point.
- **ClassDB-подобные метаданные** для инспектора, сериализации и биндингов; в Kotlin —
  KSP-дескрипторы, горячий путь остаётся типизированным.
- **Редактор как клиент**: отдельный процесс игры, remote tree/debugger, пресеты как
  данные, паки с дельтами.
- **Фиксированный physics tick + process modes + сигналы/группы** как authoring glue,
  но не как модель симуляции.

Что **не** копировать:

- Дерево сцен как основную модель мира: для космоса с тысячами сущностей и реплеем
  это лишняя иерархия; дерево — только редактор/UI.
- Гигантские `RenderingServer`/`PhysicsServer` с сотнями виртуальных методов:
  граница JNI/FFI должна быть узкой.
- Сырые указатели, глобальные `ObjectID`-таблицы и ручное `memdelete` через границу.
- Свой RHI/транспайлер шейдеров (GLSL → SPIR-V/MSL/HLSL): WGSL + варианты пайплайнов
  проще и безопаснее.
- Монолитный C++-рантайм и C++ ABI расширений: Kotlin/JVM даёт JAR/ServiceLoader и
  версионированный API без нативного ABI.
- GDScript как язык геймдизайна: контент data-driven, логика — Kotlin.
- Полный редактор «как в Godot» сразу: сначала инспектор и live preview, потом
  графы/таймлайны.

**Главный вывод:** копировать **границы** Godot (scene/server/driver, handles,
явные команды, metadata-driven tooling, content-addressed import), а не его
C++-модель объектов, монолитные серверы, свой RHI и три рендерера.

## 6. Сравнение по осям

| Ось | Bevy | Godot | OnCraft (цель) |
|---|---|---|---|
| Модель мира | ECS (таблицы/спарсеты) | Дерево узлов + серверы, не ECS | Домен + системы, дерево только в редакторе |
| Композиция | Плагины (Rust), PluginGroup | Узлы, аддоны, GDExtension, ClassDB | Kotlin `EnginePlugin` + data-моды |
| Рендер | Main/render world + render phases | RenderingDevice + RenderingDeviceGraph, 3 рендерера | Rust render world + graph проходов |
| Ассеты | AssetServer, processed mode, hot reload | `.import` + `.godot/imported` + `.pck` | Импорт + кэш + hot reload |
| Редактор | Официального нет (0.20) | Полный, ClassDB-инспектор, remote debug | Compose-редактор + Rust viewport |
| Детерминизм | Не гарантирован по умолчанию | Слабо формализован | Сильная сторона, сохранить |
| Язык логики | Rust | GDScript/C#/C++/GDExtension | Kotlin |
| Платформы | Rust-native, web/mobile | Desktop/mobile/web/XR; консоли через W4 | Desktop-first, далее по плану |
| Зрелость | Быстро меняется, нет редактора | Зрелый, полный тулинг | Домен зрелый, инструменты — нет |

## 7. Целевая архитектура OnCraft

### 7.1. Слои

```text
engine-editor (Compose)         engine-runtime (Kotlin)
        │                               │
        └──────────┬────────────────────┘
                   ▼
         engine-core (Kotlin)
   App/Plugin · Schedule · World · Commands · Events
   Assets metadata · Save/Replay · Time/RNG
                   │  render contract (schema → Kotlin/Rust)
                   ▼
        render-server (Rust/wgpu)
   Extraction · Render world · Render graph · GPU resources
   Asset streaming · Viewport · Profiler hooks
```

Правила:

- **Домен — единственный источник правил.** Рендер и редактор не меняют
  состояние напрямую; только команды через `CommandGate`/`CommandBuffer`.
- **Контракт — единственная граница.** Никаких доменных типов в рендере;
  DTO генерируются из одной схемы.
- **Редактор — клиент.** Он видит тот же контракт, что и игра; поэтому
  play-in-editor не требует второй реализации.

### 7.2. Ядро: App, Plugin, Schedule

```kotlin
interface EnginePlugin {
    val id: String
    val dependencies: Set<String> get() = emptySet()
    fun install(ctx: EngineContext)
}

class EngineContext {
    fun addSystem(phase: Phase, order: Int = 0, system: (World) -> Unit)
    fun addCommandHandler(kind: String, handler: CommandHandler)
    fun addAssetType(type: AssetType)
    fun addEditorPanel(panel: EditorPanel)
}
```

- Фазы: `Startup`, `Input`, `Commands`, `Simulation`, `PostSimulation`,
  `Extraction`, `Shutdown`. Внутри — стабильный порядок, без параллелизма,
  влияющего на результат.
- `World` — не ECS: типизированные хранилища + запросы по ключам. ECS-механики
  (change detection, архетипы) добавляются точечно, если профилирование
  докажет необходимость.
- Команды — отложенные, с `commandId`, идемпотентностью и журналом для replay.
- Время — фиксированный шаг; `advanceTime` только для игрового времени;
  wall clock запрещён в симуляции.

### 7.3. Контракт рендера v2

- **Одна схема** (IDL) → генерация Kotlin и Rust. Кандидаты: FlatBuffers
  (zero-copy, есть Kotlin/Rust), Cap'n Proto, Protobuf. JSON остаётся
  отладочным форматом.
- **Бинарный framing** поверх TCP/stdio/shared memory; версия схемы и
  capabilities handshake.
- `Snapshot` (полный) + `Delta` (по `baseSequence`), команды и ACK.
- Лимиты сообщений, backpressure, дедупликация, reconnect generation.
- Отдельный канал ассетов: запросы/стриминг/инвалидация, не в кадровом
  сообщении.
- Метрики кадра и GPU-пассов в контракте, а не в логах.

### 7.4. Ассеты

```text
source assets → importer (Kotlin CLI) → cooked pack (hash, LOD, BC/KTX2)
      ▲                                        │
      └──── watcher / editor ──── hot reload ◄─┘
```

- Манифест: id, тип, зависимости, хэш, версия импортёра.
- Импорт детерминирован; артефакты кэшируются по хэшу.
- Рантайм (Rust) грузит cooked-формат и стримит по требованию.
- Редактор меняет исходник → импорт → инвалидация → рендер обновляет ресурс.
- Моды: тот же пайплайн + подпись/хэш + песочница данных.

### 7.5. Рендер

- Rust: extraction из snapshot в render world, render graph с ресурсами и
  зависимостями, пулы ресурсов, residency, GPU timings.
- Проходы: sky → opaque → transparent → particles → UI → post; качество
  через `ResolvedQualityProfile`, а не флаги по всему коду.
- wgpu backends: DX12/Vulkan first-class, GL downlevel; capability-репорт.
- Headless-режим для CI и серверов; golden frames.
- UI игры: текущий B8 HUD в Rust; UI редактора — Compose, не дублировать.

### 7.6. Редактор

- Compose Desktop: проект, дерево, инспектор, ассеты, консоль, профайлер.
- Viewport: Rust-рендер. Два варианта, выбирать по измерениям:
  1. отдельное окно/процесс (стабильность, проще);
  2. in-process cdylib через JNI/Panama + shared texture (отзывчивость,
     сложнее; падение рендера роняет редактор).
- Play-in-editor: запуск runtime с текущим снапшотом; остановка и возврат.
- Undo/redo — команды редактора, не домена.
- Инспектор редактирует данные, а не код; расширяется плагинами.

### 7.7. Плагины и моды

- Kotlin SPI: `EnginePlugin` + версионированный API; ServiceLoader/JAR.
- Для недоверенных модов — только данные (JSON/пакеты), без кода; лимиты,
  запрет скриптовых тегов, SHA-256.
- Версия API и контента проверяется на старте; несовместимость — явная
  ошибка, не тихое поведение.

### 7.8. Платформы и упаковка

- Desktop-first: JVM (jlink) или GraalVM native-image + Rust-бинарник.
- Один шаг: `engine build --target windows` → пакет с контентом, рендером,
  лаунчером.
- Консоли/мобильные/web — отдельные решения; не обещать до прототипа.
- JVM — осознанное ограничение: сильная итерация и редактор, слабее
  консольный экспорт.

### 7.9. Тестирование и воспроизводимость

- Headless-прогон симуляции по seed; replay = тот же результат.
- Golden frames (PNG + хэш) для рендера; допуски по пикселям.
- Совместимость схемы: старый клиент/новый сервер и наоборот.
- Fuzz протокола и парсеров контента.
- Бюджеты: тик, кадр, память, загрузка; CI падает при регрессе.
- Сохранения: миграции в том же коммите, что формат.

## 8. Дорожная карта

| Этап | Результат | Оценка | Критерий готовности |
|---|---|---|---|
| 0. Фундамент | Схема v2, бинарный протокол, headless CI | 2–3 нед | Kotlin↔Rust round-trip, delta, лимиты, golden smoke |
| 1. Композиция | `EnginePlugin`, фазы, `World`, команды | 2–3 нед | Плагин добавляет систему и команду без правки ядра |
| 2. Ассеты | Импорт, кэш, манифест, hot reload | 3–4 нед | Замена текстуры на лету < 1 с |
| 3. Render graph | Граф проходов, quality presets, GPU timings | 3–4 нед | Новый проход добавляется без правки ядра |
| 4. Редактор | Дерево/инспектор/ассеты/viewport/play | 4–6 нед | Сцена создаётся и запускается из редактора |
| 5. Плагины/моды | SPI, пакеты, версии, песочница | 2–3 нед | Внешний плагин добавляет панель и систему |
| 6. Упаковка | Сборка, лаунчер, crash report | 2–3 нед | Чистая машина запускает пакет |
| 7. Полировка | Профайлер, отладчик, docs, примеры | постоянно | Новый разработчик проходит туториал |

Порядок неслучаен: без схемы и композиции редактор превратится в набор
хардкодов; без ассетов hot reload невозможен; без render graph новый эффект
требует правки рендера.

## 9. Что не делать

- Не переписывать домен на ECS «как Bevy».
- Не строить дерево сцен как модель мира «как Godot».
- Не делать редактор на JSON-протоколе и ручных DTO.
- Не добавлять второй рендер-клиент вместо развития одного.
- Не обещать консоли/мобильные/web до работающего desktop-пайплайна.
- Не смешивать UI редактора и игровой HUD в одном слое.

## 10. Ближайшие три шага

1. **Схема v2 + бинарный протокол.** Один IDL, генерация Kotlin/Rust,
   delta и ACK, тест совместимости. Это фундамент всего остального.
2. **`EnginePlugin` + фазы.** Вынести текущую сборку slices в плагины;
   зафиксировать порядок фаз и детерминизм тестом.
3. **Импорт одного типа ассета + hot reload.** Начать с текстур/моделей,
   связать с редактором и рендером; измерить задержку.

После этого — render graph и редактор. Только после работающего редактора
имеет смысл обсуждать «уровень Godot/Bevy» по инструментам.

## 11. Уточнения после проверки фактов

Проверка по официальным источникам меняет три исходных предположения:

1. **Bevy — не ориентир по редактору.** В 0.20 официального редактора нет,
   `bevy_editor_prototypes` архивирован, BSN заменил `DynamicScene`, но формат
   `.bsn` ещё не поставляется. Значит, по инструментам ориентир — Godot, а не
   Bevy. Это усиливает решение строить редактор ранним этапом.
2. **Node-based RenderGraph у Bevy больше нет.** Рендер организован render
   phases; «render graph» — наша собственная конструкция поверх wgpu, а не копия
   Bevy. Из Bevy берём extraction, retained-подход и phases, но не API графа.
3. **Godot подтверждает нашу границу, но с конкретными механизмами.** Нужны не
   «серверы вообще», а RID-хэндлы, `CommandQueueMT` с явными `sync/flush`,
   content-addressed импорт, ClassDB-метаданные и редактор как отдельный клиент.
   Это ровно те места, где JVM + Rust дают выигрыш, если граница узкая.

Дополнительно:

- **Фиксированный шаг.** Bevy выбрал 64 Гц, чтобы не биться с 60 Гц; у OnCraft
  логика 30 Гц. Менять шаг ради «как у Bevy» не нужно: важнее фиксированность,
  сид и отсутствие wall clock. Рендер интерполируется на частоте дисплея.
- **Сцены.** Не копировать BSN/`.bsn` и не ждать его. У OnCraft уже есть
  data-driven JSON и save v1; для редактора нужен отдельный формат сцены,
  версионированный и не равный формату сейва.
- **Платформы.** Даже зрелый Godot отдаёт консоли через W4. Для JVM-ядра
  реалистичен desktop-first; консоли/мобильные — отдельное решение, а не
  «допишем позже».

## 12. Источники

Bevy 0.20.1:

- релиз: https://github.com/bevyengine/bevy/releases/tag/v0.20.1
- заметки 0.20: https://bevy.org/news/bevy-0-20/
- миграция 0.19 → 0.20: https://bevy.org/learn/migration-guides/0-19-to-0-20/
- ECS: https://docs.rs/bevy_ecs/0.20.1/bevy_ecs/
- плагины: https://docs.rs/bevy_app/0.20.1/bevy_app/trait.Plugin.html
- render phases: https://docs.rs/bevy_render/0.20.1/bevy_render/render_phase/
- ассеты и processor: https://docs.rs/bevy_asset/0.20.1/bevy_asset/
- сцены/BSN: https://docs.rs/bevy_scene/0.20.1/bevy_scene/
- remote/BRP: https://docs.rs/bevy_remote/0.20.1/bevy_remote/
- fixed time: https://docs.rs/bevy_time/0.20.1/bevy_time/struct.Fixed.html

Godot 4.7.2 / 4.8:

- релиз 4.7.2: https://github.com/godotengine/godot/releases/tag/4.7.2-stable
- 4.8 RC2: https://godotengine.org/article/release-candidate-godot-4-8-rc-2/
- архитектурная диаграмма: https://docs.godotengine.org/en/stable/engine_details/architecture/godot_architecture_diagram.html
- Object/ClassDB: https://docs.godotengine.org/en/stable/engine_details/architecture/object_class.html
- серверы и RID: https://godotengine.org/article/why-does-godot-use-servers-and-rids
- внутренний рендер: https://docs.godotengine.org/en/stable/engine_details/architecture/internal_rendering_architecture.html
- рендереры: https://docs.godotengine.org/en/stable/tutorials/rendering/renderers.html
- импорт: https://docs.godotengine.org/en/stable/tutorials/assets_pipeline/import_process.html
- PCK/ZIP: https://docs.godotengine.org/en/stable/tutorials/export/exporting_pcks.html
- GDExtension: https://docs.godotengine.org/en/stable/engine_details/engine_api/gdextension/what_is_gdextension.html
- плагины редактора: https://docs.godotengine.org/en/stable/tutorials/plugins/editor/making_plugins.html
- multiplayer: https://docs.godotengine.org/en/stable/tutorials/networking/high_level_multiplayer.html
- консоли: https://godotengine.org/consoles/
