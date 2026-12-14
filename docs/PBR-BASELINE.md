# PBR baseline: материалы и направленный свет

Дата: 2026-12-07. Статус: реализовано в `wgpu-renderer`, ветка
`agent/pbr-baseline`. Документ фиксирует границы baseline и точный
следующий шаг; он не заменяет [RENDER-HIGH-END-PLAN.md](RENDER-HIGH-END-PLAN.md).

## Что сделано

> Позже добавлены HDR/CSM/IBL, CPU frustum culling и opt-in GPU-driven culling
> для cube/sphere-батчей (`PbrFrame::with_gpu_culling`, `pbr_culling.wgsl`,
> `WgpuRenderer::pbr_gpu_culling_stats`). Раздел «Ограничения baseline» ниже
> описывает исходный срез и не перечисляет эти более поздние возможности.

> 14.12.2026: материалы импортированных model-scene сцен расширили baseline
> (см. [MODEL-SCENE-RUNTIME.md](MODEL-SCENE-RUNTIME.md)): все пять PBR-слотов
> текстур glTF, normal mapping на производных (`dpdx`/`dpdy`) без vertex
> tangents, normal scale, occlusion strength, двусторонний рендеринг и alpha
> blend. Процедурный PBR baseline-пайплайн не изменился; skinned-путь
> импортированных сцен по-прежнему использует только факторы плюс alpha-mask
> cutoff и предупреждает о неподдерживаемых возможностях.

- `wgpu-renderer/src/pbr.rs`:
  - `Material` — линейный baseColor RGBA, metallic, roughness, emissive;
    безопасные defaults. `Material::from_srgb` декодирует sRGB один раз на
    CPU, `Material::srgb_encoded` оставляет декодирование шейдеру.
  - `MaterialUniform` и `PbrFrameUniform` — `repr(C, align(16))`, `Pod`,
    `Zeroable`; размеры 48 и 128 байт, тесты проверяют offsets.
  - `DirectionalLight` — направление к свету, линейный цвет, интенсивность,
    ambient. Один свет на кадр.
  - `PbrDraw`, `PbrMesh::{Cube, Sphere}`, `cube_mesh()`, `sphere_mesh()`.
  - `PbrFrame` — свет и список draw-ов; пустой кадр ничего не рисует.
- `wgpu-renderer/src/shaders/pbr.wgsl`:
  - Cook-Torrance GGX, Schlick Fresnel, Smith geometry;
  - sRGB→linear для помеченного материала, линейный выход;
  - один directional light + ambient, emissive;
  - naga-валидация через `tests/shader_validation.rs`.
- `renderer.rs`:
  - пайплайн с depth test/write, `cull_mode = Back`, `blend = None`;
  - vertex format переиспользует `scene::Vertex` (position/normal/uv);
    per-instance блок содержит model, normal matrix и material;
  - узел графа `pbr` между `ships` и `overlay`; pass открывается только при
    непустом `PbrFrame`;
  - старые `render`/`render_with_presentation` не изменились и PBR не
    включают. Новые точки входа: `render_with_pbr`,
    `render_with_presentation_and_pbr`.
- `tests/pbr_gpu_probe.rs` — `#[ignore]`, Vulkan-only: куб с направленным
  светом, сравнение с пустым кадром; пустой `PbrFrame` обязан совпасть
  пиксель-в-пиксель.

## Проверено

- `cargo test -p oncraft-wgpu-renderer` — все не-ignored тесты зелёные,
  включая NOOP-пайплайн и валидацию WGSL.
- GPU-проба на Vulkan: куб меняет 9524 пикселя из 640×480, пустой PBR-кадр
  не меняет ни одного пикселя.
- `cargo fmt --all -- --check`.

## Ограничения baseline

- Нет теней, CSM, IBL, normal/roughness-текстур, AO, bloom, SSAO, TAA.
- Нет HDR: выход линейный, но `Rgba8UnormSrgb` клиппит значения > 1. Яркий
  directional light и emissive уже сейчас могут выбивать светлые участки.
- Только opaque: alpha не смешивается и не сортируется.
- Один directional light; нет точечных/прожекторных источников.
- PBR рисуется после облаков и кораблей, а не в строго «opaque before
  transparent» порядке. Для baseline это сохранение текущего вида; порядок
  нужно пересмотреть вместе с HDR/прозрачностью.
- Нет LOD, culling, GPU-driven draw и quality presets.

## Точный следующий шаг: HDR + ACES tonemap

1. Добавить offscreen `Rgba16Float` target (RENDER_ATTACHMENT |
   TEXTURE_BINDING) и external-ресурс `hdr-color` в граф.
2. Ввести отдельный HDR-режим кадра (по аналогии с необязательным
   `PbrFrame`): существующие проходы sky/scene/clouds/ships/pbr пишут в
   `hdr-color`, `frame-color` остаётся swapchain-целью. Без HDR-режима
   текущий sRGB-путь не трогать.
3. Добавить узел `tonemap`: fullscreen-треугольник читает `hdr-color`,
   применяет ACES (Narkowicz или fitted ACES) и пишет в `frame-color` без
   depth. Overlay остаётся после tonemap, чтобы HUD не тонировался.
4. Проверить: пустой HDR-кадр после tonemap совпадает с текущим sRGB-кадром
   в пределах допуска; куб не клиппит; `cargo test` и GPU-проба зелёные.
5. Только после этого включать HDR по умолчанию и переходить к CSM: shadow
   map, light view-projection в `PbrFrameUniform`, PCF. CSM зависит от HDR
   только тем, что оба меняют общий frame uniform/граф, поэтому порядок
   HDR → CSM фиксирован.

## Следующие ограничения, которые нельзя забыть

- `MaterialUniform` и `PbrFrameUniform` — публичный контракт с WGSL; при
  добавлении полей обновлять тесты размеров/offsets и шейдер одновременно.
- Instance stride `PBR_INSTANCE_BYTES = 160` и locations 3..12 заняты;
  новые per-instance поля добавлять новыми locations, не менять старые.
- PBR-пайплайн должен оставаться NOOP-совместимым: тесты `renderer_noop`
  создают его на CPU-only бэкенде.
