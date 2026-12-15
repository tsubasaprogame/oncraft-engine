# План: закрытие пробелов публичного OnCraft для космической RPG

Дата: 2026-12-15. Статус: план, к реализации по этапам.
Базовая ветка: `bugfix/sweep` → `main`.

## 0. Что уже есть в ветке

- GLB/model-scene: `--model-scene` (raw `.glb/.gltf/OCPK`), GPU-скиннинг (128 костей,
  4 влияния), `--model-clip name|N|none`, переключение `[`/`]` с кроссфейдом, `Space`/`R`,
  `--attach <bone>=<file>`, `RenderSkinnedEntity` в JSON v1 и binary v2, `--material-overrides` v1,
  selection-edit/gizmo/nudge, `oncraft.scene-edit` v2, `--bake-scene`.
- Анимации Kotlin уже есть: `:animation-core` (`AnimationClip`, `AnimationBlender`,
  `AnimationStateMachine`, `AnimationPlayer`) и `:animation-format` (`SkeletonDocument`,
  `AnimationClipDocument`). Дублировать граф состояний в Rust не нужно.
- Рендер база: `render-import` уже печёт `ImportedPrimitive.lods` (meshopt), умеет
  `CameraProjection::Orthographic` (glTF-камеры); `OverlayRenderer` композитит изображения
  (`GpuOverlayImage`/`overlay_image.wgsl`); `ParticleRenderer` и `ParticleFrame` готовы.
- UI: `oncraft.ui-document` v1/v2 (окна с якорями, `label/button/separator/list/image/panel`,
  tooltips, кликабельные image-регионы, `ui-action`, `--ui-control`, 3D picking).
- Редактор: `:editor` (DEMO/SCENE/LIVE, дерево, reflection-инспектор, undo/redo/save, префабы,
  asset browser, preview через headless `oncraft-scene-preview --session`).
- Доставка: `dist.ps1` (native wgpu exe + ассеты), `:packaging:distZip` (race-demo), web HUD.
- Godot: `:godot-migrate` конвертирует `[input]` → `oncraft.input-map` v4 и инвентаризирует `.tscn`.

## 1. Правила и ограничения

- Детерминизм: никаких wall clock / `Random.Default` / порядка HashMap в игровых расчётах;
  эффекты — чистые функции от `(tick, id/seed)` без истории.
- JSON/контракт: только аддитивные поля schema v1 (`null` не сериализуется), паритет binary v2;
  save/replay-контракты не ломать.
- Лицензии: allow-list MIT/Apache-2.0/BSD/ISC/CC0/Zlib/BSL/Unlicense/0BSD/Unicode-3.0;
  GPL/LGPL/AGPL в ядро и поставляемые модули не добавлять без отдельного решения.
- Не трогать незакоммиченный WIP пользователя в `C:/Users/User/IdeaProjects/oncraft`
  (`rpg-demo/`, `docs/RPG.md`, `play-rpg.bat`, Scorpione RS и правки `RenderContract.kt`,
  `window.rs`, `input.rs` и др.).
- Каждый срез: узкие тесты, затем `cargo fmt --check`/`clippy` для затронутых крейтов и
  `./gradlew`-тесты затронутых модулей; перед релизом `cargo deny` и `checkLicense`.
- На GitHub — одна основная ветка `main` (в `oncraft` и `oncraft-engine`); временные ветки
  не публиковать, работу вести локальными коммитами/воркtree и fast-forward в `main`.

## 2. Этапы

Оценки — человеко-дни одного разработчика с AI-агентом; параллельные потоки можно вести
одновременно. Суммарно без Android-хоста: ~75–107 чел.-дн. (соло ~4–6 мес., с 2–3 агентами
~1.5–2.5 мес.).

### Этап 1. Быстрые победы и фундамент (≈10–14 дн., можно параллельно)

| # | Задача | Оценка | Зависимости |
|---|---|---|---|
| 1.1 | **Полные PBR-материалы скиннинга + `--material-overrides` для `--model`** | 2.5–3 дн. | — |
| 1.2 | **UI overlay: адаптив, scroll, вложенные окна** | 2–3 дн. | — |
| 1.3 | **InputRouter: действия мыши/клавиатуры из input-map в gameplay** | 3–4 дн. | 1.2 |
| 1.4 | **Ортографическая камера + 2D pan/zoom карты** | 2–3 дн. | — |
| 1.5 | **Self-contained runtime (jlink/jpackage) + lifecycle/touch-абстракция** | 5–7 дн. | решение по GPLv2+CE |

- 1.1: `wgpu-renderer/src/skinning.rs` + shaders — 5 PBR-текстур/сэмплеров, `doubleSided`,
  `alphaMode=blend` (прозрачный пайплайн, back-to-front); `native/src/model_animation.rs`,
  `material_overrides.rs`, `cli.rs`, `window.rs` — патчи для static/skinned, `modelId` в
  `oncraft.model-material-overrides` v1. Тесты: `skinning_noop`, `skinned_glb`, `shader_validation`.
- 1.2: `native/src/ui.rs`, `wgpu-renderer/src/overlay.rs`, `ui_control.rs`, `window.rs`:
  `maxHeight`, `scrollable`, `collapsible`, `modal` в `oncraft.ui-document` v3 (v1/v2 читаются),
  clipping hit-регионов, z-order/фокус, `Esc` закрывает верхнее, колесо — scroll под курсором.
  Taffy не брать (даёт только flex/grid, остальное всё равно писать самим).
- 1.3: новый `native/src/input_router.rs`; убрать `match PointerButton/Key` из игровых путей,
  cursor-over-UI потребляет ввод; приоритет UI → gizmo → pick → HUD; ПКМ разделить на click
  (context menu) и drag (orbit); `select/context_menu` из `config/input-map.json`. Схема v4 уже
  есть; при необходимости v5 — `mouseWheel`.
- 1.4: `client-core/src/camera.rs` — `ProjectionKind::{Perspective, Orthographic}`, `Map2dCamera`
  (pan/zoom), `RenderCamera.projection/orthoHalfHeight` аддитивно; `is_ortho` в particle/SSAO
  шейдерах; тесты `ground_from_screen` round-trip.
- 1.5: `packaging/` + `dist.ps1`: `runtime/` рядом с `app/lib`, лаунчер ищет bundled `java.exe`,
  потом JDK; `jdeps` для минимальных модулей; B3: `window.rs` pause/resume/occluded/focus,
  touch-источники ввода. **Блокер:** OpenJDK — GPLv2+CE, нужно явное решение владельца
  (scoped-исключение для bundled runtime с NOTICE/исходниками или native-only пакет).

### Этап 2. Ядро RPG-возможностей (≈12–16 дн. + параллельные потоки)

| # | Задача | Оценка | Зависимости |
|---|---|---|---|
| 2.1 | **Поэкземплярная анимация + `:animation-core` state machine + анимированные attachments** | 3.5–4 дн. | 1.1 |
| 2.2 | **Детерминированные эмиттеры частиц из JSON/снапшота** | 2.5–3.5 дн. | — |
| 2.3 | **Клавиатурные HUD-действия, контексты, rebind мыши** | 2–3 дн. | 1.3 |
| 2.4 | **3D-объект в области UI (render-to-texture + overlay composite)** | 3–4 дн. | 2.1, 1.4 |
| 2.5 | **Runtime LOD `modelInstances` + безопасные кастомные WGSL-шейдеры** | 4–5 дн. | 1.1, 1.4 |
| 2.6 | **Godot: headless `.tscn` → glTF, ресурсы, маппинг в контент (поток B)** | 11–17 дн. | Godot у пользователя |
| 2.7 | **Упаковка/единый дистрибутив + Android-клиент (поток B)** | 3–4 + 12–18 дн. | 1.5 |

- 2.1: `RenderModelInstance` аддитивно (`clip`, `clipTime`, `nextClip`, `blendWeight`,
  `RenderBoneAttachment`), `animation-format` — `AnimationStateMachineDocument`; палитра костей
  на позу с кэшем по `(clip, quantized_time)`; `SkinnedDraw::id` стабилен для motion vectors.
- 2.2: `client-core/src/particles.rs` — пресет + stateless SplitMix64 от `(seed, tick)`;
  `RenderSnapshot.particleEmitters` (JSON v1/proto v2), документ `oncraft.particle-preset` v1;
  жёсткие лимиты `capacity`; `FrameOptions::PARTICLES` только при непустом кадре.
- 2.3: контексты меню/диалогов/рынка push/pop, `Tab`/цифры/`E`/`Enter`/`Esc`/`P` через action-id,
  per-action rebind и сохранение, ввод текста блокирует игровые действия.
- 2.4: `wgpu-renderer/src/ui_viewport.rs` — пул offscreen `Rgba8Srgb + Depth32Float`, проход до
  overlay, текстура композитится через `OverlayRenderer.images` без CPU readback (ключ
  `viewport:<key>`, максимум 4 области ≤1024²); виджет `viewport` в ui-document v3.
- 2.5: LOD по `ImportedPrimitive.lods` с гистерезисом 10% (CPU-выбор по экранному радиусу);
  `naga = "=30.0.2"` из dev-зависимости в обычную — валидация пользовательского WGSL и запрет
  опасных биндингов, ABI `@group(0)` кадр + `@group(1)` текстуры/`vec4<f32>[4]` параметров;
  документ `oncraft.shader-material` v1. Вместо `naga_oil` достаточно своего шаблона.
- 2.6: не писать свой парсер `.tscn` — запускать Godot (MIT) `--headless --script` с
  `GLTFDocument` → `.glb` + manifest (узлы, свет, камеры, скрипты, коллизии); `.res/.tres` —
  экспортом зависимостей в glTF/PNG; маппинг GLB+manifest → `SceneDocument`/`ScenePrefab`/OCPK;
  коллайдеры box/sphere/capsule/convex; отчёт о потерях.
- 2.7: единый `distZip` по хостам (`-Pdist.host=rpg|race|fps`), опционально `jpackage`;
  Android-клиент: `oncraft-native` как cdylib (winit `android-activity`/GameActivity, wgpu
  Vulkan), `cargo-ndk`, Gradle-оболочка, touch-камера/пинч, suspend/resume поверхности,
  ассеты из APK; JVM-хост и Compose на Android не едут — только клиент/демо.

### Этап 3. Богатый UI и редактор (≈25–35 дн.)

| # | Задача | Оценка | Зависимости |
|---|---|---|---|
| 3.1 | **`oncraft-scene-preview --session` v2: интерактивный raw-RGBA поток** | 3–4 дн. | — |
| 3.2 | **egui-бэкенд для богатых `UiDocument`** | 5–7 дн. | 1.2, 1.3 |
| 3.3 | **Companion GPU play/edit-окно для импортированных сцен** | 3–5 дн. | 3.1, 1.3 |
| 3.4 | **Компоненты SceneDocument: свет, материалы, анимации, размещение** | 6–10 дн. | 3.3 |
| 3.5 | **Play/Stop сцены в редакторе (`--play-scene`, `oncraft.editor-play` v1)** | 8–12 дн. | 3.4 |
| 3.6 | **Godot: анализ GDScript через `gdtoolkit` (MIT) + документация** | 4–7 дн. | 2.6 |

- 3.1: session v2 аддитивно к v1: `sceneRevision`, raw RGBA вместо PNG/base64, camera-only
  дельта, `cancel` по revision; ограничить fps/размер; PNG v1 — fallback.
- 3.2: `native/src/ui_egui.rs` поверх уже встроенных egui 0.38/egui-wgpu/winit (обобщить
  `debug_ui/inline.rs`); `ui.rs` остаётся парсером; `screens[].renderer: "overlay"|"egui"`
  (по умолчанию overlay), виджеты `input/select/slider`, scroll, IME, фокус, tooltips,
  паритет `ui-control`. B8 HUD/selection-панели не переносить целиком.
- 3.3: без Compose↔wgpu interop — редактор запускает companion `oncraft-native --window
  --model-scene <asset> --export-scene <tmp>` с hot-reload обратно в дерево/инспектор.
- 3.4: `scene-model` — дескрипторы `light/material/animation/model` (v1 additive), команды
  `AddEntity/RemoveEntity`, `SceneEditSession`, инспектор; `oncraft.scene-edit` v3 (material
  patches, clip/time, light overrides, добавленные объекты) и учёт в `--bake-scene`; вынести
  edit/gizmo/material/animation из `native/window.rs` в `model_editor.rs`; точечные источники
  света в рендерере отдельным инкрементом.
- 3.5: текущий in-memory `SceneDocument` запускается в native-рантайме, pause/step/stop без
  мутации исходного документа; начинать с подмножества «статические сущности + свет + плеер»;
  физика/скрипты/AI в preview пока не входят.
- 3.6: GDScript-транспайлер считать нецелесообразным (динамика, NodeTree, огромный API,
  сигналы/await) — только AST-отчёт `gdtoolkit`: функции/сигналы/`class_name`/API-зависимости,
  оценка ручного порта, извлечение констант/`@export`, плюс честная документация.

### Этап 4. Отдельный проект / вне этого плана

- Android-хост для RPG/FPS/race: 30–60+ дн. или переработка архитектуры (JVM/Jolt JNI сейчас
  только Windows x64, loopback-TCP к JVM-хосту, Compose Desktop). До этого Android — только
  клиент/демо.
- Полная конвертация GDScript — не планируется (см. 3.6).

## 3. Работа с агентами и потоком

- Планирование уже выполнено тремя агентами (рендер/анимации/камера, UI/редактор,
  доставка/Godot/WIP-аудит); результаты сведены в этот документ.
- Реализация: на каждый срез — отдельный агент/исполнитель, маленькие коммиты, узкие тесты;
  тяжёлые архитектурные срезы (1.1, 2.1, 2.4, 3.4) — `oncraft-max`/`oncraft-heavy`,
  механические (1.2, 2.3, 3.1, документация) — `oncraft-low`/`general`, поток Godot/доставки —
  `general`. Временные ветки/workspace не публиковать на GitHub; результат сводится в
  `bugfix/sweep` → fast-forward `main`.
- Порядок запуска: параллельно 1.1, 1.2, 1.4 и аудит 1.5 (после решения по лицензии);
  1.3 после 1.2; далее поток A (2.1 → 2.4 → 2.5, 2.2 параллельно) и поток B
  (2.6 Godot, 2.7 доставка/Android); этап 3 — после 1.2/1.3.

## 4. Координация с WIP в основном checkout

- В основном checkout незакоммичены `:rpg-demo` (`docs/RPG.md`, `play-rpg.bat`, HUD/команды
  `rpgHud`/`SET_RPG_INPUT`, ViewModel), Scorpione RS и правки контракта/нативных файлов.
- Пересечения с `bugfix/sweep`: `scripts/Start-OnCraftNative.ps1`, `docs/RUNNING-RACE.md`,
  `client-core/src/presentation.rs`, `native/src/input.rs`, `native/src/window.rs`.
- После коммита WIP пользователя: перенести семантику фикса `0736d9a4` (reset-latch до отправки,
  `clear_held()` на потере фокуса) на `RpgKeyState` + тест; проверить совместность правок
  `Start-OnCraftNative.ps1` (`-Rpg` и фиксы кавычек/`netRender*`) и `window.rs`/`input.rs`.
- В `window.rs`/`overlay.rs` уже есть ветвление race/rpg и фильтр полного кадра при смене
  `rpgHud`; новые поля контракта и binary v2 не должны его ломать; при работе с HUD сохранять
  race/rpg/space fallback-логику. `rpgHud`/RPG-команды в binary v2 пока не входят.
- Файлы, грязные в основном checkout (`README.md`, `docs/INDEX.md`, `docs/MODULES.md`,
  `docs/RUNNING-NATIVE.md`, `docs/RUNNING-RACE.md`, `RenderContract.kt`, `window.rs`, …),
  без необходимости не редактировать в `bugfix/sweep`, чтобы не усложнять будущий merge.
  Этот план — отдельный файл `docs/PLAN-RPG-GAPS.md`, `docs/INDEX.md` намеренно не тронут.

## 5. Открытые решения владельца

1. **OpenJDK GPLv2+CE** для bundled runtime: разрешить scoped-исключение (с NOTICE и
   исходниками) или делать native-only дистрибутив (тогда JVM-хосты RPG/race/fps недоступны).
2. **UI**: подтвердить гибрид — retained-overlay для B8 HUD + egui-бэкенд для сложных экранов
   (инвентарь, крафт, ввод).
3. **Android**: начинать с клиента/демо (12–18 дн.) или отложить до переработки симуляции.
4. **Godot**: требуется установленный Godot у пользователя для экспорта сцен (не бандлим);
   GDScript — только анализ/ручной порт.

## 6. Проверка по этапам

```bash
# Базовые после любого среза
cargo fmt --all --check
cargo test -p oncraft-protocol -p oncraft-client-core -p oncraft-render-import
cargo test -p oncraft-wgpu-renderer --lib
cargo test -p oncraft-native --lib
./gradlew :render-api:test :animation-core:test :animation-format:test :input-actions:test :scene-model:test :editor:test :godot-migrate:test

# Перед релизом/добавлением зависимостей
cargo deny --manifest-path render-client-rs/Cargo.toml check licenses advisories bans sources
./gradlew checkLicense --no-parallel
```
