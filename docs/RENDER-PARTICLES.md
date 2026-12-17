# GPU particles: opt-in camera-relative billboards

Дата: 2026-12-08. Статус: реализовано в `wgpu-renderer`. Документ фиксирует
модель данных, блендинг, порядок графа и границы; общий план —
[RENDER-HIGH-END-PLAN.md](RENDER-HIGH-END-PLAN.md), единицы мира —
[WORLD-UNITS.md](WORLD-UNITS.md).

## 1. Модель данных

```rust
let frame = ParticleFrame::new()
    .with_emitter(
        ParticleEmitter::with_particles(capacity, particles)
            .with_texture(atlas, columns, rows), // optional
    );
renderer.render_with_pbr_particles_options(
    &prepared,
    &view,
    &pbr,
    &frame,
    FrameOptions::default().with_particles(),
)?;
```

- `ParticleFrame { emitters: Vec<ParticleEmitter> }`. Пустой кадр, нулевая
  `capacity`, нулевой список или все мёртвые/прозрачные частицы не открывают
  pass.
- `ParticleEmitter { capacity, particles, texture: Option<ParticleTexture>,
  texture_columns, texture_rows }`. `capacity` — жёсткий бюджет: частицы
  сверх него детерминированно отбрасываются.
- `Particle { position, velocity, age, lifetime, size, rotation, color, alpha,
  blend, softness, texture_index }`.
  - `position` — метры **относительно render origin камеры**, как вершины
    `TerrainFrame`; `velocity` рендерер не интегрирует.
  - `lifetime <= 0` — статичная частица; иначе `age < lifetime`.
  - `size` — диаметр billboard в метрах.
  - `color` — линейный RGB, `alpha` — линейная непрозрачность.
  - `blend`: `ParticleBlend::Alpha` (по умолчанию) или `Additive`.
  - `softness` — дистанция depth-fade в метрах; `0` выключает fade.
  - `texture_index` — row-major ячейка атласа.
- `ParticleTexture::from_rgba8(width, height, pixels)` — детерминированный
  RGBA8-атлас; `id` считается стабильным FNV-1a и кэширует загрузку.
  `ParticleTexture::soft_disc(size)` — встроенная процедурная заглушка, если
  у эмиттера нет текстуры.
- Никаких RNG, wall clock и CPU readback внутри рендерера: вся
  случайность/анимация приходит в данных вызывающего.

## 2. Пайплайн и блендинг

- Один статический quad из шести вершин плюс per-instance vertex buffer
  (64 байта: `position_size`, `color_alpha`, `params`, `atlas`).
- Vertex-шейдер разворачивает quad в clip-space по перспективному масштабу
  `1/tan(fov/2)` и aspect; поворот задаётся `rotation`.
- Два пайплайна на каждый формат цели: alpha (`SrcAlpha/OneMinusSrcAlpha`) и
  additive (`SrcAlpha/One`; альфа-канал `One/One`). sRGB и
  `Rgba16Float` HDR варианты создаются сразу.
- Depth test `LessEqual` против общего `Depth32Float`; depth **не
  записывается**. Attachment read-only (`depth_ops: None`), поэтому
  fragment-шейдер грузит ту же depth-текстуру через `textureLoad` для
  soft-fade (как opt-in вода).
- Fragment: sample атласа/диска, smoothstep по
  `(scene_linear_depth - particle_linear_depth) / softness`, линейный вывод.
  sRGB-цель кодирует один раз, HDR идёт через SSAO/bloom/tonemap.
- Alpha-батчи сортируются back-to-front по view depth; additive сохраняет
  порядок вызывающего. Группировка `(texture id, columns/rows, blend)` в
  порядке первого появления детерминирована.

## 3. Граф и wiring

```text
sky → scene → clouds → ships → [terrain] → shadow → pbr → [particles]
    → [ssao → ssao-blur → bloom → tonemap] → [fxaa] → overlay
```

- Узел `particles` добавляется только при `FrameOptions::particles = true` и
  непустом `ParticleFrame`; дефолтные планы и их пиксели не меняются.
- Узел читает scene color + depth, пишет только scene color, идёт после
  непрозрачной геометрии и до bloom/tonemap/FXAA.
- `FrameOptions { fxaa, particles }`, оба `false` по умолчанию; новые методы
  `render_with_particles*`, `render_with_pbr_particles*`,
  `render_with_pbr_hdr_particles*`,
  `render_with_pbr_and_terrain_particles*` и их `_options` варианты.
- `FrameTimings::particles_drawn` — число закодированных инстансов; узел
  попадает в `gpu_pass_ms` при наличии timestamp-маркеров.
- Диагностика: `WgpuRenderer::particles_drawn()`,
  `particle_texture_uploads()`.

## 4. Camera-relative

Позиции частиц — f32-метры относительно `ViewDescription`/`CameraFrame`.
Матрица кадра camera-relative (eye в нуле), поэтому 16 км rebase не меняет ни
данные частиц, ни их экранную позицию. При `custom_frame` FOV берётся из
рамки, иначе — `CAMERA_FOV_Y`; near/far — из кадра.

## 5. Data-driven эмиттеры (`particleEmitters`)

- Аддитивное поле `RenderSnapshot.particleEmitters` (JSON v1 и binary v2):
  `RenderParticleEmitter { id, presetId, seed, ageSeconds, position, rotation,
  attachId?, attachBone?, scale?, tint? }`.
- Пресеты — JSON-документы `oncraft.particle-preset` v1 (`capacity`,
  `lifetime`, `rate`, `speed`, `direction`, `spread`, `sizeCurve`, `colorStart`,
  `colorEnd`, `blend`, `softness`, `spin`, `atlas`). В `oncraft-client-core`
  (`ParticlePreset::parse`, `ParticlePresetLibrary`) нет IO; native читает их
  через `--particle-presets <PATH>` (каталог `*.json` в стабильном порядке
  или OCPK с `.json`-записями), отклоняя дубликаты id, и собирает
  `ParticleFrame` функцией `render_loop::particle_frame_for(...)`.
- Оценка stateless и детерминирована от `(seed, ageSeconds, tick)`:
  SplitMix64-поток, кольцевой буфер слотов/циклов, без wall clock и
  накопленного состояния. `ParticleLod::{High, Medium, Low}` и общий
  `ParticleBudget` (жёсткий максимум 4096 частиц/кадр) уменьшают capacity, не
  меняя поток для оставшихся частиц.
- `attachId` + `attachBone` привязывают эмиттер к записи snapshot:
  `modelInstances` (с именем кости скиннинга), `entities` и
  `skinnedEntities` (без кости), узлу/кости `--model-scene` (`"model-scene"`,
  `"scene"` или имя узла) либо `--attach` (`attach:N`). Локальные `position` и
  `rotation` эмиттера применяются после трансформа цели; неразрешимый эмиттер
  пропускается.
- При `custom_frame` из позиций частиц дополнительно вычитается `frame.eye`,
  чтобы совпасть с camera-relative `view_proj`.
- В native `--particle-presets` требует `--window` и несовместим с
  `--bake-scene`; при загрузке печатается
  `particle-presets: path=... presets=... ids=...`. Узел `particles`
  включается только при непустом результате; без эмиттеров/пресетов кадр
  остаётся байт-в-байт прежним.

## 6. Проверка

- `cargo test -p oncraft-wgpu-renderer --lib`: unit-тесты модели данных,
  soft-disc, атласа, zero-capacity/dead-фильтра, детерминированной упаковки,
  сортировки alpha, camera-relative и санитизации.
- `cargo test -p oncraft-client-core --lib particles`: парсер пресетов,
  SplitMix64, детерминизм от `(seed, lifetime, tick)`, LOD/budget и
  camera-relative координаты.
- `cargo test -p oncraft-native --lib particle`: загрузка пресетов из каталога
  и OCPK (включая ошибки и дубликаты) и `particle_frame_for` (origin/eye,
  `attachId`/`attachBone` для entity/model instance/model scene/attachment,
  LOD и пропуск неизвестных пресетов).
- `cargo test -p oncraft-protocol -p oncraft-wgpu-renderer`: round-trip
  `particleEmitters` в JSON v1 и binary v2, а также `particles`-узел
  рендерера.
- `cargo test -p oncraft-wgpu-renderer --test shader_validation`:
  `particles.wgsl` парсится и валидируется naga.
- `particles_gpu_probe` (Vulkan, `--ignored`, serial):
  - дефолтные `FrameOptions` и непустые частицы — 0 отличий от reference;
    пустой кадр/zero capacity/zero particles — 0 отличий и `particles_drawn
    = 0`;
  - additive и alpha меняют ~61k пикселей внутри emitter area и 0 вне неё,
    non-black не падает, blown-out не растёт;
  - soft-fade (`softness = 25`) меняет ~41k пикселей и снижает среднюю luma
    внутри области;
  - HDR: non-black сохраняется, blown-out вне emitter area не растёт;
  - 16 км: 0 отличий при смене только render origin для additive и alpha;
  - `gpu_pass_ms["particles"]` присутствует (пример: 0.008 ms);
  - отклонённый zero-size resize не ломает следующий кадр.

## 7. Ограничения и следующий шаг

- Рендерер не симулирует частицы постоянно и не хранит состояние между
  кадрами: stateless-спавн по пресетам живёт в `client-core`, а рендерер
  только рисует переданный кадр. Нет гравитации, коллизий, ribbon/trail,
  decals и collision response.
- Нет GPU culling/indirect draw и отдельного compute-эмиттера; все инстансы
  упаковываются на CPU каждый кадр.
- Один depth-fade sample на фрагмент; нет per-particle distorsion, lit
  particles, shadows и sorting по эмиттерам между собой.
- Нет half-res particle buffer и MSAA; прозрачность зависит от порядка
  вызывающего для additive и от depth-сортировки для alpha.
- Следующий шаг: GPU culling/indirect draw для больших эмиттеров и
  decals/trails как отдельные инстансные срезы, переиспользующие этот
  instance layout и depth-fade.
