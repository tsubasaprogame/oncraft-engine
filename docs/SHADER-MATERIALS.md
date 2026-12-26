# Кастомные шейдер-материалы (`oncraft.shader-material` v1)

Статус: **формат, CPU-валидация и первый runtime-срез реализованы**
(`native/src/shader_materials.rs`, `wgpu-renderer/src/shader_material.rs`,
`wgpu-renderer/src/model_scene.rs`). Native CLI принимает
`--shader-material <FILE>`: документ загружается и валидируется на старте,
в stdout печатается reflection (`usesFrame/usesShadow/materialBindings/...`).
`ModelMaterial` несёт опциональный `custom_shader: Arc<CustomShaderSpec>`
(валидированный WGSL + параметры + blend/cull + reflection). Для статических
draw `--model-scene` рендерер создаёт отдельный material bind group (group1
`b0..=9` + `b10` params uniform) и custom `RenderPipeline` из WGSL спека;
encode выбирает custom pipeline по draw.

Назначение через `oncraft.model-material-overrides` v1: в `patch` можно указать
`shaderMaterial` (путь к `oncraft.shader-material` JSON, relative to overrides
file) и опционально `shaderParameters` (до 4 `vec4`, переопределяют параметры
документа). При применении overrides шейдер загружается/валидируется и
сохраняется в `ModelMaterial.custom_shader`.

Прямой CLI bind: `--shader-material <FILE>` при наличии `--model-scene/--model`
валидирует документ и применяет его ко всем материалам загруженной сцены/именованных
моделей/attachments (static+dynamic model draw path).

Shadow: для opaque custom shader без shadow-bindings (`uses_shadow == false`)
создаётся depth-only pipeline из `vs_main` (frame_bgl b0-only + custom material
bind group); в shadow pass выбирается этот pipeline и b0-only frame uniform.
Иначе используется встроенный shadow pipeline + texture_bgl bind group
(fallback).

Ещё не подключено: per-material выбор через CLI (только через overrides),
skinned custom path покрыт main forward pass (opaque/blend) при `abi: skinned`;
shadow caster для skinned custom идёт через встроенный skinned shadow pipeline
(не из custom `vs_main`), velocity/depth-prepass для skinned custom не
подключены. Для model-scene custom: host-generated depth-only shadow из
`vs_main` включён когда `!uses_shadow && !alpha_blend`, иначе fallback на
встроенный shadow pipeline. Golden GPU кейсы не добавлялись (нужен
фиксированный адаптер).

Документ позволяет заменить встроенный PBR-шейдинг draw-а импортированной
модели пользовательским WGSL, переиспользуя общий ABI импортированной сцены,
чтобы не вводить новый vertex/instance layout и не тянуть `naga_oil`/`#include`.

## Формат

```json
{
  "format": "oncraft.shader-material",
  "version": 1,
  "name": "unlit-rim",
  "wgsl": "@group(0) @binding(0) var<uniform> frame: Frame; ...",
  "parameters": [[1.0, 0.2, 0.1, 1.0]],
  "blend": "opaque",
  "cull": "back"
}
```

| Поле | Обязательно | Значение |
|---|---|---|
| `format` | да | ровно `oncraft.shader-material` |
| `version` | да | ровно `1` |
| `name` | да | непустое имя, ≤ 128 печатных символов |
| `wgsl` | да | один WGSL-модуль с точками входа `vs_main` и `fs_main` |
| `parameters` | нет | до 4 строк `[f32; 4]`, только конечные числа; недостающие строки дополняются нулями |
| `blend` | нет | `opaque` (по умолчанию) или `alpha` |
| `cull` | нет | `back` (по умолчанию), `front` или `none` |

Неизвестные поля, другой `format`, другая версия схемы, лишние строки
`parameters` и невалидный WGSL отклоняются до создания GPU-объектов.
Rust-типы: `ShaderMaterialDocument`, `ShaderMaterialBlend`, `ShaderMaterialCull`,
`load_shader_material` / `parse_shader_material`.

## ABI

Кастомный шейдер обязан объявить ровно две точки входа и использовать только
разрешённые слоты привязок:

| Ресурс | Слот | Назначение |
|---|---|---|
| `@group(0) @binding(0)` | frame uniform | раскладка `ModelFrameUniform` из `model_scene.rs` (`view_proj`, камера, свет, CSM, `scene_translation`) |
| `@group(0) @binding(1)` | `texture_depth_2d_array` | CSM depth-массив |
| `@group(0) @binding(2)` | `sampler_comparison` | сэмплер CSM |
| `@group(1) @binding(0..=9)` | 5 пар texture/sampler | порядок `model_scene.wgsl`: base colour, normal, metallic-roughness, occlusion, emissive |
| `@group(1) @binding(10)` | `array<vec4<f32>, 4>` uniform | `parameters` документа, дополненные нулями |

Допустимые типы ресурсов — `uniform` и `texture`/`sampler` (`AddressSpace::Handle`);
storage-буферы, workgroup-память и дополнительные группы (`@group(2+)`) или
слоты за пределами таблицы отклоняются.

Вершинный вход — тот же `VsIn`, что в `model_scene.wgsl`:
`@location(0)` position, `@location(1)` normal, `@location(2)` uv,
`@location(4..=7)` model-матрица (4×`vec4`), `@location(8..=10)` normal-матрица
(3×`vec4`), `@location(11)` baseColor, `@location(12)` emissive+flags,
`@location(13)` params (metallic, roughness, alphaCutoff, blend),
`@location(14)` textureFlags, `@location(15)` materialParams.
Фрагмент возвращает `@location(0) vec4<f32>` в линейном HDR-пространстве
(тонмаппинг/пост-обработка остаются общими).

Ровно один `@vertex fn vs_main` и один `@fragment fn fs_main`. Любая другая
точка входа (compute, shadow/depth variant, дополнительный fragment) —
ошибка `UnexpectedEntryPoint`.

## Валидация

`validate_shader_source(source)` в `oncraft-wgpu-renderer::shader_material`
парсит WGSL и прогоняет `naga` IR-валидацию на CPU (без GPU-адаптера),
проверяет точки входа и слоты привязок и возвращает `ShaderMaterialReflection`:
`uses_frame`, `uses_shadow`, `uses_material_params`, `material_bindings`.
`naga = "=30.0.2"` — runtime-зависимость `oncraft-wgpu-renderer`, та же версия,
что уже зафиксирована в `Cargo.lock` для wgpu 30 (см. `docs/THIRD-PARTY.md`).

Ошибки:

- `ShaderMaterialError::Unsupported` — `format`/`version`;
- `ShaderMaterialError::Json` — JSON/неизвестные поля/enum;
- `ShaderMaterialError::Invalid` — имя, параметры, WGSL (с текстом ошибки naga);
- `ShaderMaterialError::Io` — чтение файла.

Валидация детерминирована, не требует времени/случайности/GPU и подходит для
CI и headless-экспорта.

## CLI

```bash
oncraft-native --shader-material path/to/material.shader.json
```

Печатает одну строку `shader-material: ...` с reflection и путём. Ошибка
валидации/IO завершает запуск с кодом 2.

## Ограничения

- Пока нет GPU-пути: формат проверяется и парсится, CLI только валидирует
  документ; рендер-пайплайн для кастомного материала и выбор материала для
  draw ещё не подключены.
- Нет `#include`, импорта других модулей и `naga_oil`; модуль один и
  самодостаточный.
- Нет собственного vertex/instance layout и собственных uniform-блоков: только
  перечисленный ABI.
- `blend`/`cull` фиксируются в документе; alpha-mask cutoff и двусторонний
  foliage-режим кастомный шейдер реализует сам через `params`/`materialParams`.
- Depth-only/shadow-проход для кастомного материала должен будет
  генерироваться хостом из `vs_main` (отдельная точка входа запрещена).
