# TD-237 — GLB-анимация, материалы и UI+мышь: план трёх шагов

Дата: 2026-12-13. Статус: все три шага выполнены; оконная приёмка — ручная.

## Контекст

Публичная версия OnCraft должна стать полноценной космической RPG. Пользователь
выбрал приоритет и порядок: **1) анимация реальных GLB, 2) материалы/эффекты,
3) UI+мышь**, с проверяемым рабочим демо на импортированных ассетах после
каждого шага.

## Что уже есть (проверено по коду, 2026-12-13)

- Импорт glTF/GLB + meshopt (`render-import`), GPU skinning
  (`wgpu-renderer/skinning.rs`), CPU-оценка клипов (`native/model_animation.rs`):
  linear/step/cubic-spline channels для translation/rotation/scale, bind pose
  без клипов, до 4 влияний на вершину и 128 суставов.
- `AnimationPlayback`: startup-селектор клипа, `next_clip`/`previous_clip`/
  `toggle_pause`, публичные поля `speed`/`looping`; окно тикает `advance` каждый
  кадр и хранит playback для `--model-scene` (`model_playback`) и для
  именованных `--model` (`model_playbacks`).
- Клавиши: `[`/`]` — переключение клипов, Space — пауза, R — рестарт
  (только `--model-scene`); `[`/`]` для именованных моделей.
- `--attach <bone>=<file>` — привязка модели к кости, следует за позой.
- UI-документ v1: `label`/`button`/`list`/`image`/`panel` (вложенность),
  кликабельные `action`-области, data-биндинги `{{key}}`, до 8 окон;
  `--ui-document`/`--ui-screen`; рендерится и без selection
  (`ui_external = ui_document.is_some()`).
- `play-model.bat`: `-Clip`, `-Ui`, `-Screen`, `-Attach`, `-SmokeTest` —
  готовый путь запуска демо.
- Fixture `fixtures/model-scene/skinned-hero.glb` — один клип `wave`,
  генератор `write_demo_glb` помечен `#[ignore]`.

## Реальные пробелы (проверено)

1. Клипы переключаются только с клавиатуры; нет действий UI-документа
   (`handle_ui_click` не знает `anim-*` id), нет loop/speed-управления.
2. Состояние playback не доступно data-биндингам UI-документа
   (`ui_frame` отдаёт пустой `UiData` без selection).
3. Fixture с несколькими клипами отсутствует — переключение нечем показать.
4. Материалы — **уже реализованы**: `native/src/material_overrides.rs`
   (`--material-overrides`, v1 `oncraft.model-material-overrides`, патчи
   baseColor/metallic/roughness/emissive/alphaMode/alphaCutoff, per-material
   и per-object, headless-валидация, пример в `MODEL-SCENE-RUNTIME.md`).
   Пробел: нет флага `-Materials` в `play-model.bat` и нет demo-файла
   overrides. Это wiring-задача, не новая система.
5. Mouse-действия: кнопки мыши парсятся/резолвятся в `input_map.rs`;
   исполнение конкретных действий требует отдельной проверки. (Шаг 3.)

## Ограничения

- Детерминизм: клипы оцениваются от переданного `time`, wall clock запрещён.
- Render contract (`RenderSnapshot`/binary v1/v2) не меняется: UI-управление
  клипами — нативный клиентский путь; game-driven `SET_MODEL_CLIP` в
  контракте — отдельное решение Шага 2/позже, не смешивать.
- UI-документ остаётся v1 (без новых полей формата): используем только
  существующие виджеты и действия.
- Обратная совместимость: существующие клавиши `[`/`]`/Space/R и
  `--model-clip` не меняются; fixture `skinned-hero.glb` не меняется.
- Тесты не требуют GPU: headless-проверки через `load_model_scene` и
  `AnimationPlayback`; окно — только ручная приёмка.

## План

### Шаг 1 — GLB-анимация: кликабельное управление + демо (выполнено 2026-12-13)

1.1 ✅ Fixture с тремя клипами: `multi_clip_skinned_glb()` в
    `native/tests/support/mod.rs` (wave — translation, jump — translation
    multi-key, spin — rotation/quaternion), writer `#[ignore]` →
    `fixtures/model-scene/multi-clip-hero.glb` (3136 байт); тест
    `multi_clip_fixture_cycles_three_clips_with_rotation` проверяет загрузку,
    resolve по имени/индексу, циклическое переключение и rotation-сэмплинг.
    Рефакторинг `skinned_glb` через общие хелперы оставил `skinned-hero.glb`
    байт-идентичным (тест `cooked_json_and_raw_glb_describe_the_same_scene`
    зелёный).
1.2 ✅ `AnimationPlayback`: `toggle_loop()`, `cycle_speed()` (0.5/1/2) +
    юнит-тест `playback_toggles_loop_and_cycles_speed`.
1.3 ✅ `window.rs`: `handle_animation_ui_action` маршрутизирует
    `anim-next`/`anim-prev`/`anim-pause`/`anim-restart`/`anim-loop`/
    `anim-speed` из `handle_ui_click` (target по умолчанию — `--model-scene`,
    payload — id именованной модели).
1.4 ✅ `insert_animation_bindings`: `{{anim-clip}}`, `{{anim-status}}`,
    `{{anim-count}}`, `{{anim-pause-label}}`, `{{anim-looping}}`,
    `{{anim-speed}}` в `ui_frame`.
1.5 ✅ `fixtures/ui/animation-demo.json` + тест сборки
    `animation_demo_fixture_builds_with_playback_bindings` (валидность
    документа и все шесть действий кликабельны).
1.6 ✅ Демо-запуск задокументирован в `play-model.bat`; headless-приёмка
    `--model-scene multi-clip-hero.glb --presentation --model-clip spin`
    печатает `clips=3` и выбирает clip 2. Оконный прогон — ручная приёмка.

### Шаг 2 — Материалы (wiring, система уже есть) — выполнено

1. ✅ `-Materials <file>` в `play-model.bat` → `--material-overrides`
   (не применяется вместе с `-Bake`, который конфликтует по CLI).
2. ✅ Demo-файл `fixtures/model-scene/animation-demo.materials.json`:
   голубой металлический оттенок `skin-mat` на `multi-clip-hero.glb`.
3. ✅ Приёмка: headless `play-model.bat … -Materials … -SmokeTest` печатает
   `material-overrides: path=… materials=1 objects=0 draw_materials=N`;
   оконный прогон — ручная приёмка.

### Шаг 3 — UI+мышь: HUD-документ и исполняемые mouse-действия (выполнено 2026-12-13)

**Аудит mouse-действий (закрытие пробела №5, проверено по коду):**

- `input_map.rs` парсит и резолвит `mouseButton`-биндинги; тесты есть.
- Исполняется через resolver в `window.rs` только `select` (LMB):
  `handle_ui_click` → `action("select").was_pressed` → gizmo press → scene
  pick → `handle_click(Left)`.
- `context_menu` (RMB) резолвится, но **не потребляется** через карту: в space
  режиме контекстное меню открывает `actions_for_click` (`input.rs`),
  независимый от карты. Известный пробел; в Шаге 3 **не исправляется** —
  это рефакторинг space-режима, не демо-работа (правило: не смешивать
  независимые изменения). Задокументирован здесь и в MODEL-SCENE-RUNTIME.md.
- RMB-orbit / MMB-pan / колесо-zoom — жёстко зашитые camera-жесты
  (`ModelSceneCamera`); карта их не заменяет.

**Реализация (демо-путь `play-model.bat` + импортированные ассеты):**

3.1 ✅ Camera-действия UI-документа в `handle_ui_click`: `cam-frame`
    (новый хелпер `frame_model_scene` кадрирует всю сцену по bounds, работает
    без selection), `cam-reset` (`model_orbit.reset()`, паритет с Home),
    `cam-focus` (`focus_selected_draw()`, паритет с F).
3.2 ✅ Биндинги состояния `insert_scene_bindings`: `scene-source`,
    `scene-draws`, `scene-meshes`, `scene-vertices`, `scene-triangles`,
    `scene-radius`, `scene-models`, `camera-distance` (live из
    `ModelSceneCamera.distance`); существуют только при `--model-scene`,
    вне него ключи резолвятся в пустую строку.
3.3 ✅ Демо-документ `fixtures/ui/game-hud-demo.json` (screen `hud`): панель
    Scene (статистика), Camera (Frame/Reset/Focus), Playback (переиспользует
    `anim-*` действия и биндинги), подсказки клавиш.
3.4 ✅ Тест `game_hud_demo_fixture_builds_with_scene_bindings` в `ui.rs`:
    валидность документа, рендер биндингов, все девять кликабельных действий
    (`cam-frame/reset/focus` + шесть `anim-*`).
3.5 ✅ Пример запуска в `play-model.bat`; раздел «Scene HUD and camera
    actions» в `MODEL-SCENE-RUNTIME.md` с аудит-примечанием про
    `context_menu`/жесты камеры.

**Ограничения Шага 3:**

- UI-документ остаётся v1: только существующие виджеты/действия.
- Render contract не меняется; wall clock в биндингах запрещён.
- Существующие клавиши F/Home/`[`/`]`/Space/R не меняются — `cam-*`
  действия дублируют их, а не заменяют.
- Фикстуры GLB не меняются.

## Проверки

- `cargo test -p oncraft-native` (включая новые тесты; ignored-writer —
  отдельный прогон для генерации fixture).
- `cargo test -p render-import`, `cargo fmt --check`.
- Ручная приёмка: `play-model.bat … -Ui … -Clip jump` в окне.
- Явно сообщать, что проверено, а что нет.