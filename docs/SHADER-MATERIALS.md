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

Shadow и skinned:
- model-scene: для opaque custom shader без shadow-bindings (`uses_shadow == false`)
  создаётся host-generated depth-only pipeline из `vs_main` (frame_bgl b0-only +
  custom material bind group); в shadow pass выбирается этот pipeline и b0-only
  frame uniform. Иначе используется встроенный shadow pipeline + texture_bgl bind
  group (fallback).
- skinned (`abi: skinned`): main forward pass (opaque/alpha/additive) поддерживает
  `custom_shader`; group1 b10 — non-dynamic `array<vec4<f32>, 4>` из
  `CustomShaderSpec.parameters`, для custom draw создаётся отдельный material
  bind group. `blend: "alpha"` использует `ALPHA_BLENDING`, `blend: "additive"` —
  `SrcAlpha`/`One` с `Add`; оба режима считаются прозрачными: без записи depth,
  shadow caster, depth prepass и velocity. Когда активны shadow-ресурсы, custom
  skinned shader без `uses_shadow` и с `blend: "opaque"` получает host-generated
  depth-only shadow caster
  из `vs_main` с per-cascade frame uniform (`view_proj = csm.light_view_proj`) и
  bone palette; иначе caster идёт через встроенный skinned shadow pipeline.
  Для opaque custom skinned shader создаются host-generated depth-only
  prepass pipeline из `vs_main` и `Equal`/no-write варианты color pass.
  Если модуль объявляет опциональный `fs_depth`, host-generated depth-only
  shadow/prepass pipeline использует его как fragment stage с `targets: &[]`,
  позволяя отбрасывать фрагменты (alpha-test/foliage) и в depth-only проходах.
  По умолчанию velocity instances для custom skinned draw не эмитятся; при
  opt-in `"velocity": "standard"` (только `abi: "skinned"`, `blend: "opaque"`)
  хост переиспользует встроенный `skinning_velocity.wgsl` с current/previous
  palette и model, считая, что `vs_main` следует стандартному linear-blend
  skinning пути (`palette * model`); alpha-mask в velocity берётся из встроенного
  material uniform, а не из кастомного `fs_main`.

Ещё не подключено: per-material выбор через CLI (только через overrides). Golden
GPU пробы (`#[ignore]`, требуют реальный Vulkan-адаптер): custom skinned shader
(цвет из `parameters` + prepass/`Equal` color pass), alpha-blend golden, alpha back-to-front ordering (custom/custom и custom/standard), additive accumulation двух
custom skinned draw, отсутствие depth-write/velocity у alpha/additive custom skinned (front transparent не occludes back), `fs_depth` discard в prepass и opt-in `velocity: "standard"`
(записанные motion vectors при сдвиге модели) в `skinning_gpu_probe` и отдельной `skinning_depth_gpu_probe` (no-discard fs_depth сохраняет depth); тень от custom skinned и custom model-scene
shadow caster из `vs_main`, отсутствие caster у alpha/additive model-scene и additive skinned draw, opaque custom model-scene color (including fs_depth no-discard), additive accumulation и alpha back-to-front ordering model-scene draw (custom/custom и custom/standard) и исчезновение обеих теней при `fs_depth` discard в
`shared_shadow_gpu_probe`; других golden-кейсов для кастомных теней пока нет.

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
| `wgsl` | да | один WGSL-модуль с точками входа `vs_main` и `fs_main` (и опциональным `fs_depth`) |
| `parameters` | нет | до 4 строк `[f32; 4]`, только конечные числа; недостающие строки дополняются нулями |
| `blend` | нет | `opaque` (по умолчанию), `alpha` или `additive` (`SrcAlpha`/`One`, `Add`) |
| `cull` | нет | `back` (по умолчанию), `front` или `none` |
| `abi` | нет | `model` (по умолчанию) или `skinned` |
| `velocity` | нет | `none` (по умолчанию) или `standard`; `standard` требует `abi: "skinned"`, `blend: "opaque"` и отсутствие `fs_depth` |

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

Обязательны ровно один `@vertex fn vs_main` и один `@fragment fn fs_main` с
возвратом `@location(0) vec4<f32>`. Дополнительно разрешён один
`@fragment fn fs_depth` без возвращаемого значения (только `discard`): он
исполняется в host-generated depth-only shadow/prepass pipeline модели и
skinned-пути. Любая другая точка входа (compute, второй fragment, `fs_depth` с
выходом или не fragment stage) — ошибка (`UnexpectedEntryPoint` /
`DepthEntryPointHasOutput`). `fs_depth` (включая вызываемые им функции) может
ссылаться только на `@group(0) @binding(0)` frame и `@group(1) @binding(0..=10)`
(material textures/sampler/params); palette `@group(0) @binding(1)` и shadow
bindings `@group(0) @binding(2+)` в depth-only layout недоступны и отклоняются
валидатором (`DepthEntryPointUnsupportedBinding`).

### Skinned ABI (`abi: skinned`)

Тот же документ и те же entry points, но другая группа 0:

| Ресурс | Слот | Назначение |
|---|---|---|
| `@group(0) @binding(0)` | frame uniform | `FrameUniforms` из `skinning.wgsl` (416 байт, совпадает с `PbrFrameUniform`: `view_proj`, камера, свет, `light_view_proj[4]`, `cascade_splits`, `shadow_params`) |
| `@group(0) @binding(1)` | `var<storage, read> array<mat4x4<f32>>` | bone palette; read-only storage разрешён валидатором только для этого слота |
| `@group(0) @binding(2)` | `texture_depth_2d_array` | shared CSM depth (только при shadow-bindings; включает shadow-aware layout) |
| `@group(0) @binding(3)` | `sampler_comparison` | CSM sampler |
| `@group(1) @binding(0..=9)` | 5 пар texture/sampler | порядок `skinning.wgsl`: base colour, normal, metallic-roughness, occlusion, emissive |
| `@group(1) @binding(10)` | `array<vec4<f32>, 4>` uniform | `parameters` документа, дополненные нулями |

Вершинный вход skinned — layout `skinning.wgsl`: `@location(0..=4)` position,
normal, uv, `joint_indices: vec4<u32>`, `weights: vec4<f32>`; `@location(5..=8)`
model-матрица; `@location(9..=11)` normal-матрица; `@location(12..=15)` material
lanes (`skin` offset в `.w` слота 15).

## Валидация

`validate_shader_source(source)` в `oncraft-wgpu-renderer::shader_material`
парсит WGSL и прогоняет `naga` IR-валидацию на CPU (без GPU-адаптера),
проверяет точки входа и слоты привязок и возвращает `ShaderMaterialReflection`:
`uses_frame`, `uses_shadow`, `uses_material_params`, `material_bindings`,
`has_depth_entry`.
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

- GPU-путь реализован для model-scene и skinned custom draw; прямой CLI bind
  `--shader-material` применяет один документ ко всем материалам, per-material
  выбор — только через `oncraft.model-material-overrides`.
- Нет `#include`, импорта других модулей и `naga_oil`; модуль один и
  самодостаточный.
- Нет собственного vertex/instance layout и собственных uniform-блоков: только
  перечисленный ABI.
- `blend`/`cull` фиксируются в документе; alpha-mask cutoff и двусторонний
  foliage-режим кастомный шейдер реализует сам через `params`/`materialParams`.
  Помимо `opaque`/`alpha` доступен `additive`; additive, как и alpha, не пишет
  depth и не участвует в shadow caster, depth prepass и velocity.
- Depth-only/shadow-проход генерируется хостом из `vs_main` и опционального
  `fs_depth`; для model-scene и skinned shadow caster включается при
  `!uses_shadow && blend == Opaque` (alpha/additive прозрачные). Skinned
  depth-prepass тоже использует `vs_main`
  + `fs_depth`, если он объявлен. `fs_depth` не должен возвращать значение и
  может читать только доступные fragment stage ресурсы: `material_params` и
  текстуры/сэмплеры group1, frame uniform; palette binding доступен только
  vertex stage, а shadow bindings в depth-only layout отсутствуют. Velocity для
  custom skinned по умолчанию отключён; opt-in `velocity: "standard"` использует
  встроенный velocity pipeline и требует, чтобы вершинный путь `vs_main`
  совпадал со стандартным skinning-преобразованием, иначе motion vectors будут
  неверными. Комбинация `velocity: "standard"` + `fs_depth` отклоняется: на реальном GPU depth-prepass с custom `fs_depth` даёт несовместимый depth для velocity Equal-pass.
  Для transparent blend (`alpha`/`additive`) depth-prepass не запускается, поэтому `fs_depth` отклоняется валидацией (иначе discard был бы молча проигнорирован; подтверждено real-GPU probe: skinned alpha front-cull `fs_depth discard` давал 32765 non-black px, opaque front-cull `fs_depth discard` — 0).

- Локальный `ShaderMaterialRegistry` (native) хранит prevalidated specs по
  bounded ID (`[A-Za-z0-9_-]`, 1..64); unknown ID / ABI mismatch → fallback
  (None), без загрузки файлов и без компиляции WGSL на snapshot. Registry
  подключён к model-instance draw selection в `render_loop` (snapshot
  `shaderMaterialId` → local resolve в `ModelInstanceDraw.custom_shader`); фактическое
  применение override в model_scene render path и network snapshot/render wire
  ingest ещё не подключены.

- Для model-scene custom `fs_depth` сейчас подтверждён только shadow-caster путь;
  main depth-prepass model-scene не исполняет `fs_depth` (real-GPU probe: opaque
  model-scene `fs_depth discard` дал 307200 non-black px). Нужна отдельная проводка
  depth-prepass как у skinned.
