# GPU terrain: чанки, LOD и camera-relative метры

Дата: 2026-12-08. Статус: первый GPU-срез terrain, tiling splat-текстуры,
opt-in каскадные self-тени, opt-in PBR/IBL-освещение, плотный
детерминированный alpha-card слой растительности с near/far-полями,
distance LOD, тенями от травы в существующей CSM и opt-in
camera-centred плоскость воды с depth-aware преломлением, screen-space
отражением/преломлением цвета сцены, пеной, Fresnel-отражением неба и
graded nested-ring LOD реализованы в `wgpu-renderer`. Документ
фиксирует координатную схему, кэш и границы; общий план —
[RENDER-HIGH-END-PLAN.md](RENDER-HIGH-END-PLAN.md), единицы мира —
[WORLD-UNITS.md](WORLD-UNITS.md).

## 1. Координатная схема

CPU terrain (`client-core::terrain`) работает в метрах. Абсолютные `f32`
координаты на краю 16-км мира теряют точность, поэтому вершины хранятся
**chunk-local**, а каждый draw получает translation в camera-relative
пространстве:

```text
local_f32       = (vertex_world_f32 as f64 - chunk_origin_f64) as f32
translation_f32 = (chunk_origin_f64 - camera_origin_f64) as f32
render_position = local_f32 + translation_f32
```

- `chunk_origin` — `(min_x, min_y, min_z)` AABB чанка в мировых метрах.
- `camera_origin` — `[f64; 3]` из `TerrainFrame`.
- `TerrainFrame::view_proj` — camera-relative матрица, eye в начале координат.
- Translation обновляется каждый кадр, поэтому движение камеры **не
  инвалидирует** кэш мешей. Кэш зависит только от `(chunk_x, chunk_z, lod)`.

Проверка: камера на 15.9 км и вершина на 16 км дают относительные 100 м с
сантиметровой точностью; GPU-проба с двумя камерами, разнесёнными на 15.9 км,
даёт 0 изменённых пикселей при одинаковом относительном виде.

## 2. API

```rust
let textures = TerrainTextures::default(); // или from_png_bytes / from_rgba8
let frame = TerrainFrame::new(
    &terrain,
    [eye.x as f64, eye.y as f64, eye.z as f64],
    view_proj,                 // camera-relative
    LodCamera::new(eye),
)
.with_material(material)
.with_textures(&textures)      // без вызова — прежний colour-only путь
.with_light(light)             // тот же DirectionalLight, что у PBR
.with_shadows(CsmSettings::default()) // opt-in; без вызова теней нет
.with_atmosphere(AtmosphereSettings::default()) // opt-in; без вызова звёздное небо
.with_pbr_lighting(true)       // opt-in PBR-ветка; по умолчанию false
.with_vegetation(VegetationSettings {  // opt-in трава; по умолчанию None
    enabled: true,
    ..VegetationSettings::default()
})
.with_water(WaterSettings {            // opt-in вода; по умолчанию None
    enabled: true,
    ..WaterSettings::default()
})
.with_ibl_settings(IblSettings { enabled: true, ..IblSettings::default() })
.with_shadow_camera(TerrainShadowCamera {
    far: 8_000.0,              // near/far/forward каскадов
    ..TerrainShadowCamera::from_view_proj(view_proj)
})
.with_max_chunks(128);

renderer.render_with_terrain(&prepared, &view, &frame)?;
renderer.render_with_terrain_hdr(&prepared, &view, &frame, post)?;
renderer.render_with_pbr_and_terrain(&prepared, &view, &pbr, &frame)?;
renderer.render_with_pbr_and_terrain_hdr(&prepared, &view, &pbr, &frame, post)?;
```

- `TerrainMaterial`: четыре линейных splat-цвета (sand/grass/rock/snow),
  roughness, ambient multiplier, UV scale. Цвета остаются множителями и при
  текстурах.
- `TerrainTextures`: четыре RGBA8 sRGB albedo-слоя одного размера
  (sand/grass/rock/snow), CPU box-filter мип-цепь, стабильный `id`. Есть
  `from_rgba8`, `from_rgba8_hashed`, `from_png_bytes`, `from_png` и
  детерминированный процедурный `default()`.
- `TerrainFrame`: terrain, camera origin, view-proj, LOD-камера, свет,
  материал, optional `TerrainTextures`, `max_lod`, `max_chunks`, optional
  `TerrainFrustum`, optional `CsmSettings` теней, `TerrainShadowCamera`,
  optional `AtmosphereSettings`, optional `Ibl`, флаг `pbr_lighting`,
  optional `VegetationSettings` и optional `WaterSettings`.
  `with_textures`/`without_textures` переключают путь; `with_shadows` включает
  каскадные self-тени, `without_shadows` возвращает fallback без сэмплинга.
  `with_ibl`/`with_ibl_settings`/`without_ibl` повторяют API `PbrFrame`, а
  `with_pbr_lighting(bool)` выбирает PBR-ветку. `with_vegetation`/
  `without_vegetation` и `with_water`/`without_water` включают соответствующие
  opt-in pass'ы. Без флагов (по умолчанию) арифметика фрагмента побайтово
  прежняя, даже если `Ibl`, vegetation или water приложены.
- `TerrainShadowCamera { forward, aspect, near, far }` задаёт вход для
  `CsmFrame::compute`. `TerrainFrame::new` выводит `forward`/`aspect` из
  обратной camera-relative view-proj, а near/far берёт из
  `CAMERA_NEAR`/`CAMERA_FAR` client-core. Eye всегда `Vec3::ZERO`: позиции
  вершин camera-relative. Невалидные значения отключают тени, а не дают NaN.
- `CameraFrame` (`client-core::camera`) — opt-in общая camera-relative камера
  для PBR, terrain, неба, SSAO и post. Хранит `view_proj` (eye в начале
  координат), мировой `eye`, `forward`, near/far/aspect, размер вьюпорта,
  fov и диагностический `CameraFrameKind`; `from_look_at` строит матрицу и
  валидирует поля. `ViewDescription::with_camera_frame(frame)` включает её,
  `without_camera_frame` возвращает прежний `CameraView`-путь. При
  включённой рамке PBR-геометрия должна быть camera-relative
  (`CameraFrame::render_model`), а terrain-кадр обязан быть собран из той же
  рамки: `TerrainFrame::from_camera_frame(terrain, &frame)` (или
  `with_camera_frame`). Рендерер отвергает terrain-кадр с другой
  view-proj/eye, чтобы в одном кадре не оказалось двух камер. `None` по
  умолчанию сохраняет прежние пиксели космической сцены и terrain/PBR.
- `empty()` отключает draws, не меняя кадр; `without_frustum()` отключает
  CPU-куллинг для тестов/отладки.
- `clear_terrain_cache()` нужен только при смене heightmap/конфигурации, не при
  движении камеры. Кэш текстур живёт отдельно и зависит только от `id`.

## 3. Граф проходов

```text
sky → scene → clouds → ships → terrain → shadow → pbr → overlay
sky → scene → clouds → ships → terrain → shadow → pbr → ssao → ssao-blur → bloom → tonemap → overlay
```

- `terrain` пишет color и depth, поэтому последующие проходы видят рельеф в
  depth-буфере.
- Если у кадра включены self-тени, узел `terrain` сначала кодирует depth-only
  проходы в каждый активный каскад собственной shadow-карты, затем основной
  color-pass. Это внутренние проходы узла, отдельного узла графа нет. После
  terrain-кастеров в те же слои рисуются выбранные vegetation card instances,
  если растительность активна; второй shadow-карты/света нет.
- Если у кадра включена растительность и placement дал хотя бы один instance,
  внутри того же узла `terrain` после color-pass открывается второй pass с
  `LoadOp::Load` для color и depth. Пустой список не открывает pass и не меняет
  пиксели; отдельного узла графа и второго света/камеры нет.
- Если вода включена и кадр непустой, внутри того же узла `terrain` после
  terrain- и vegetation-pass открывается третий pass с `LoadOp::Load` для
  color и read-only depth attachment, depth test `LessEqual` и без записи
  depth. Перед ним в том же encoder копируется уже отрисованный цвет сцены в
  отдельную sample-текстуру (`copy_texture_to_texture`), поэтому вода не
  сэмплирует таргет, в который пишет. Вода использует отдельный pipeline и
  группы 0/1/2 (uniform, inverse view-projection + общая depth-текстура,
  resolved цвет + сэмплер), поэтому группы terrain 0/1/2/3 и vegetation не
  меняются. Пустая/выключенная вода не открывает pass; пустой terrain-кадр не
  рисует воду даже при `enabled = true`.
- Дефолтный граф без terrain не содержит узла `terrain`; старые методы
  рендерера не меняются.
- Пустой `TerrainFrame` выбирает terrain-вариант графа, но не открывает pass;
  пиксели идентичны кадру без terrain. Пустой кадр с включёнными тенями также
  не аллоцирует shadow-карту и не открывает shadow-pass.

## 4. LOD, куллинг и кэш

- Для каждого чанка: AABB-куллинг по шести плоскостям camera-relative
  view-proj, затем `Terrain::select_lod` с детерминированным гистерезисом.
- Кандидаты сортируются по расстоянию (ближние первыми), затем по `z`/`x`;
  бюджет `max_chunks` по умолчанию 128.
- GPU-меш кэшируется по `(chunk_x, chunk_z, lod)`. Смена LOD создаёт новый
  ключ и пересборку; движение камеры — нет.
- LRU-лимит 256 мешей; меши текущего кадра не вытесняются, превышение
  подчищается на следующем prepare.
- Текстурный массив кэшируется по `TerrainTextures::id`: один активный набор,
  повторная загрузка только при смене id. Кадры без текстур не уничтожают
  кэш — они сэмплируют белую `1×1×4` заглушку.
- Вершина: 48 байт, 16-byte alignment: position/normal `vec3`, uv `vec2`,
  splat `vec4`. Translation — отдельный instance-буфер `vec4`, 16 байт на
  draw.

## 5. Шейдер и ограничения

`terrain.wgsl` использует splat-цвета и один directional light. По умолчанию
(`pbr_lighting = 0`) это прежняя упрощённая модель: ambient и небольшой
roughness-зависимый specular. Group 0: binding 0 — прежний uniform, binding 1 —
`texture_2d_array<f32>` из четырёх albedo-слоёв, binding 2 — линейный
repeat-сэмплер с мип-фильтрацией. При `params.w = 1` каждый слой сэмплируется
по `uv * uv_scale`, умножается на свой tint, смешивается по splat-весам и
нормализуется по их сумме. При `params.w = 0` работает прежняя colour-only
формула. Opt-in detail normal maps добавляют в group 0 binding 3/4 (normal-
массив и сэмплер); без набора там плоская заглушка, см. 5.5. Выход линейный:
sRGB-цель кодирует его сама, HDR-путь пишет в `Rgba16Float` и идёт через ACES.

При `light_direction.w = 1` включается PBR-ветка (см. 5.3). Group 3 — IBL:
binding 0 — `IblUniform` (девять SH-строк и `params`), binding 1 —
prefiltered cubemap `Rgba16Float`, binding 2 — filtering sampler. Group 3
привязана всегда; без opt-in это `1×1×6` нулевой cubemap и нулевой uniform.
Layout групп 0/1/2 при этом не меняется, флаг PBR живёт в неиспользуемом `w`
поля `light_direction`.

## 5.1 Self-тени terrain

- Group 1 (layout неизменен между кадрами): binding 0 — uniform с четырьмя
  camera-relative light view-proj, splits, forward и
  `(texel_uv, bias, shadow_strength, cascade_count)`; binding 1 —
  `texture_depth_2d_array`; binding 2 — comparison sampler.
- Каскады считает существующий `CsmFrame::compute(Vec3::ZERO, forward, light,
  aspect, near, far, settings)`: practical splits, bounding sphere слайса и
  texel-snap не дублируются. Разрешение по умолчанию 2048², 4 слоя
  `Depth32Float`, аллокация ленивая — на первом непустом кадре с тенями.
- `shadow_terrain.wgsl` — depth-only pipeline на существующих terrain
  vertex/instance layouts; `cull_mode: None`, потому что heightfield
  односторонний. Acne снимают slope-scaled pipeline bias (constant 2,
  slope 2.0) и receiver compare bias `CsmFrame::depth_bias` в шейдере.
- В тот же проход после terrain-кастеров добавляется
  `shadow_vegetation.wgsl`: та же vegetation instance-буфер/vertex layout,
  тот же yaw/height/width и wind sway, что в color-шейдере. Fragment-stage
  сэмплирует карту травы существующим sampler и делает `discard` ниже
  `alpha_cutoff`; color target отсутствует, `cull_mode: None`. Pipeline и
  layout создаются вместе с shadow-картой, поэтому при выключенных тенях
  vegetation shadow-ресурсов нет. Группа 0 — неизменный vegetation
  uniform/card/sampler; группа 1 — per-cascade light uniform.
- В color-шейдере cascade выбирается по
  `dot(relative_position, forward)`, затем 3×3 comparison PCF. Затухает только
  direct+specular; ambient не затеняется. За последним split, вне UV или при
  `cascade_count = 0` visibility = 1.
- `CsmSettings::shadow_strength` (default `1.0`) масштабирует штраф direct
  light: `visibility = mix(1, sampled, strength)`. Значение `1.0` сохраняет
  прежнюю арифметику, меньшие значения дают видимую, но не «раздавливающую»
  тень и никогда не осветляют пиксель. Vegetation дополнительно ограничивает
  кастеров через `VegetationSettings::shadow_caster_distance`; caster-pass
  рисует nearest-first префикс того же instance-буфера, без второй карты или
  света.
- Без теней bind-ится fallback `1×1×1` depth array + comparison sampler и
  `cascade_count = 0`; pipeline layout не меняется, старая арифметика
  сохраняется. Полная shadow-карта в этом случае не создаётся.

Пока нет:

- текстурных PBR-каналов (AO/metalness/roughness) для terrain;
- SSAO-сэмплинга в шейдере (но post-SSAO затемняет terrain как часть HDR-кадра);
- GPU-куллинга, indirect draw, стриминга и асинхронной загрузки;
- screen-space отражений/преломления цвета сцены в самом terrain-шейдере
  (opt-in вода имеет их, см. 5.6), planar reflection, underwater-рендеринга и
  теней от воды;
- теней от растительности вне выбранных terrain-чанков/каскадов: карта пишет
  только текущий draw list;
- общей shadow-карты в *space* (без `CameraFrame`): корабли/объекты не
  отбрасывают тень на terrain. Для mixed custom-frame сцены она уже есть,
  см. 5.7; это не второй directional light.

## 5.2 Атмосфера и дистанционный туман

- Opt-in на terrain-кадре: `TerrainFrame::with_atmosphere(AtmosphereSettings)`,
  `without_atmosphere()` и поле `atmosphere: Option<AtmosphereSettings>`. Без
  вызова небо остаётся звёздным, а арифметика terrain-фрагмента — прежней.
- `AtmosphereSettings` (`Copy`) задаёт направление/цвет/интенсивность солнца,
  zenith/horizon/ground цвета, цвет и плотность тумана, высотное затухание,
  угловой радиус солнечного диска и интенсивность неба. `sanitized()`
  нормализует направление, отбрасывает NaN/∞ и зажимает диапазоны; `default()`
  — земной дневной профиль.
- `AtmosphereFrame` собирается из уже существующих `TerrainFrame::view_proj` и
  `camera_origin`: второй камеры нет. `atmosphere.wgsl` восстанавливает
  camera-relative луч из `inverse(view_proj)`, рисует градиент
  zenith → horizon → ground с полосой дымки, диск и ореол солнца с простыми
  Rayleigh/Mie-фазами. Текстур и звёзд нет; выход — линейная радиантность,
  поэтому sRGB-цель кодирует её сама, а HDR пишет `Rgba16Float` и идёт через
  ACES.
- Uniform атмосферы — 192 байта (mat4 + восемь vec4), 16-byte alignment.
  Небо биндит его в group 0, terrain — в новую group 2. Group 0/1 terrain и
  layout теней не меняются.
- Диспетчеризация: граф и порядок узлов прежние (`sky → …`), но узел `sky`
  выбирает atmosphere pipeline, когда в terrain-кадре включена атмосфера.
  Пустой terrain по-прежнему рисует небо и не открывает terrain pass.
- Туман в `terrain.wgsl`:
  `density(h) = exp(-falloff * max(h, 0))`,
  `optical = density * distance * 0.5 * (density(camera) + density(fragment))`,
  `fog = 1 - exp(-optical)`, затем `mix(terrain_color, fog_color, fog)`. При
  `params.w = 0` возвращается исходный цвет без вычислений тумана.
- Проверка: unit-тесты санитизации, uniform/layout и конечной математики;
  naga-валидация `atmosphere.wgsl`; NOOP-конструкция pipeline;
  `atmosphere_gpu_probe` (Vulkan, `--ignored`): небо отличается от звёздного,
  видны диск/ореол и градиент, sRGB/HDR без глобального пересвета, туман меняет
  195 895 пикселей terrain, пустой terrain рисует только небо, кадры без
  атмосферы после её включения побайтово прежние, camera-relative 16 км — 0
  изменённых пикселей.

## 5.3 Opt-in PBR/IBL-освещение

- `TerrainFrame::pbr_lighting` по умолчанию `false`. Включение:
  `with_pbr_lighting(true)`; IBL прикладывается `with_ibl(Ibl)` /
  `with_ibl_settings(IblSettings)` и убирается `without_ibl()`. Без флага
  `terrain.wgsl` выполняет прежние выражения, а group 3 указывает на нулевой
  fallback.
- `TerrainFrame::ibl` — тот же `Ibl`, что у `PbrFrame`. Отдельного baker-а нет:
  SH-проекция, GGX-prefilter cubemap, `sh_uniform_rows` и `IblUniform`
  переиспользуются из `ibl.rs`. GPU-загрузка (`IblGpu`, `sync_ibl_gpu`) общая с
  PBR; terrain кэширует bake по `IblSettings` и пересобирает только при смене
  sanitized-настроек. `terrain_ibl_uploads()`/`terrain_ibl_active()` — диагностика.
- PBR-ветка: Cook-Torrance GGX с Schlick Fresnel и Smith geometry, те же
  константы и sRGB/linear-конвенции, что в `pbr.wgsl`; metallic = 0, `f0 =
  0.04`, roughness из `TerrainMaterial`. Diffuse ambient при включённом IBL —
  SH9 irradiance, specular — `textureSampleLevel` по mip, выбранному
  roughness, умноженный на Karis `brdf_approx`. Без IBL ambient остаётся
  `albedo * light.ambient`.
- Direct light умножается на terrain shadow visibility (если self-тени
  включены); ambient/IBL не затеняются, как в PBR. Splat albedo, текстуры,
  slope/height-шейпинг старой ветки, атмосферный туман и HDR/sRGB-выход
  сохранены; PBR-ветка не применяет старый slope/height-множитель.
- Ограничения среза: нет металлов и AO-текстур terrain, нет общей
  shadow-карты с PBR; normal maps — opt-in срез 5.5, растительность и вода —
  отдельные opt-in-срезы.

## 5.4 Instanced vegetation

- Opt-in: `TerrainFrame::with_vegetation(VegetationSettings)`, снять —
  `without_vegetation()`. Поле `vegetation: Option<VegetationSettings>` по
  умолчанию `None`; `enabled = false` внутри настроек тоже не открывает pass.
  `VegetationSettings::sanitized()` зажимает размеры/дистанции/цвета/плотности,
  меняет min/max местами, зажимает `leaf_detail` в `0..=1` и заменяет NaN на
  defaults.
- Placement детерминирован и состоит из двух источников:
  - **near field** — world-aligned сетка вокруг `camera_origin`. Размер ячейки
    выводится из `near_density` (instances/m²); ячейки за `near_radius`, вне
    мира и на склонах `normal.y < VEGETATION_MIN_NORMAL_Y` отбрасываются.
    Поэтому поворот камеры не пересоздаёт траву: каждая мировая ячейка всегда
    даёт тот же tuft. Low-frequency clump-маска (`GRASS_CLUMP_CELLS = 3`)
    прореживает пустые промежутки и добавляет меньший sibling в плотных пятнах,
    поэтому ожидаемая плотность близка к `near_density`, но шаг не выглядит
    равномерной решёткой.
  - **far field** — прежние `tufts_per_chunk` кандидатов на выбранный
    `TerrainDrawPlan`; вероятность приёма плавно падает от `near_density` к
    `far_density` за `density_falloff` метров. Дальние чанки остаются
    разреженными и не «прыгают».
- Near-field grid резидентен: `VegetationCellCache` хранит ячейки вокруг
  центра anchor-ячейки камеры. Пересборка происходит только при смене
  sanitized-настроек или переходе камеры в соседнюю near-ячейку; движение
  внутри ячейки переиспользует те же tuft'ы и не сэмплит heightmap заново.
  `clear_terrain_cache()` сбрасывает кэш при смене heightmap/конфигурации.
  Instance-позиции остаются world-anchored: `camera_origin` вычитается только
  при упаковке кадра.
- Stable hash `(chunk_x, chunk_z, lod, index)` и целочисленный cell hash
  (splitmix64, без RNG/wall clock). Тот же hash детерминированно выбирает
  card variant. Высота/нормаль берутся через
  `Terrain::sample_at`/`normal_at`, позиция переводится в camera-relative метры
  `f64`-вычитанием `camera_origin`. Принятые кандидаты сортируются по
  расстоянию (tie-break — стабильный ordinal) и только затем обрезаются
  бюджетом `max_instances`, поэтому бюджет nearest-first.
- Distance LOD — три полосы (`VegetationLodBand`): **near** (до
  `mid_distance`) рисует полный card с полной near-плотностью; **mid** плавно
  уменьшает height/width от 1.0 до `far_scale` и прореживает near-grid по
  `mid_density_scale`; **far** за `max_distance` пропускается (skip/billboard
  без второго draw call). Far field дополнительно использует
  `far_density`/`density_falloff`. GPU-куллинга и indirect draw нет.
- Геометрия: три скрещённых полных quads (12 вершин, 18 индексов), каждая
  карта покрывает весь `uv`. `VegetationCard::generate_variant(index)` растеризует
  четыре детерминированные RGBA8 карты 128×128: 9–17 сужающихся blades, разная
  высота/ширина/наклон и hue (balanced, tall dark, short dry, fine light),
  тёмно-зелёное основание, светлее кончик, прозрачный фон и прозрачные поля по
  краям. `VegetationCardAtlas::generate()` пакует их в atlas 256×256 (2×2), по
  одному варианту на квадрант; ряд 0 карты — основание (WebGPU top-left origin),
  поэтому корни стоят на земле. Mip-цепь alpha-aware: RGB нормализуется по
  alpha, alpha композитится как coverage, поэтому силуэт не исчезает на дальних
  mip. Текстура `Rgba8UnormSrgb`, линейный sampler с `ClampToEdge`; atlas
  сохраняет прежний `texture_2d<f32>` binding, layout не меняется.
- `vegetation.wgsl`: вариант выбирается из `transform.w`
  (`(variant + hue) / 4`), atlas uv сдвигается в нужный квадрант,
  `textureSample` и `discard` ниже `alpha_cutoff`. Hue берётся из карты,
  палитры `base_color`/`tip_color` и per-instance hue; высота/ширина уже
  различаются hash'ем, а статичный lean выводится из wind phase и не требует
  новых полей instance. Vertex sway по `elapsed_seconds` из `ViewDescription`,
  один directional light + ambient (gain 0.55, чтобы плотная трава не уходила
  в bloom threshold), туман с цветом из `AtmosphereSettings`. Card lighting
  detail (`leaf_detail`, `fog_params.z`) наклоняет нормаль по градиенту
  яркости карты, добавляет wrap diffuse и слабую двустороннюю
  translucency; `0` возвращает плоскую нормаль. Выход линейный в sRGB/HDR.
  `cull_mode: None`.
- Group 0: binding 0 — прежний `VegetationUniform` (208 байт), binding 1 —
  atlas травы, binding 2 — sampler. Instance layout не изменился: 32 байта,
  16-byte alignment — `position vec4` (xyz camera-relative, w phase) и
  `transform vec4` (yaw, height, width, packed variant+hue). Vertex layout:
  32 байта — position/normal `vec3`, uv `vec2`.
- Group 1: та же тройка, что у terrain self-теней (uniform с четырьмя
  camera-relative light view-proj, splits, forward, texel/bias/shadow
  strength/cascade count; `texture_depth_2d_array`; comparison sampler).
  Cascade выбирается по camera-relative view depth, 3×3 comparison PCF,
  затухает только direct light; ambient не затеняется. При `cascade_count = 0`
  биндится fallback и visibility = 1, поэтому пиксели без теней прежние.
- Caster: при включённых self-тенях `shadow_vegetation.wgsl` рисует
  nearest-first prefix выбранного instance-буфера в те же 4 слоя после
  terrain-кастеров, с тем же yaw/height/width, card variant, статичным lean,
  wind sway и near/far LOD.
  `shadow_caster_distance` ограничивает дистанцию кастеров; список уже
  отсортирован по расстоянию, поэтому shadow-pass делает один draw по
  префиксу. Fragment-stage сэмплирует atlas существующим sampler, делает
  `discard` ниже `alpha_cutoff` и не пишет цвет; `cull_mode: None`. Второй
  shadow-карты/света нет, а при выключенных тенях vegetation shadow
  pipeline/map не создаются.
- Diagnostics: `terrain_vegetation_instances()`,
  `terrain_vegetation_shadow_casters()`, `terrain_vegetation_cache_rebuilds()`,
  `terrain_vegetation_cache_cells()`, `terrain_vegetation_active()`.

Пока нет: GPU-куллинга/indirect draw и асинхронной подкачки за пределами
near-field cell cache, анимации времени суток/погоды, объёмного тумана и общей
shadow-карты с PBR (появилась только для custom-frame mixed сцен, см. 5.7).

## 5.5 Opt-in detail normal maps

- `TerrainFrame::normal_maps` по умолчанию `None`; включение —
  `with_normal_maps(&TerrainNormalMaps)`, снятие — `without_normal_maps()`.
  `TerrainNormalMaps` не входит в `TerrainTextures`: albedo-only вызовы
  компилируются и рендерятся без изменений, а detail-нормали работают и с
  colour-only splat-путём.
- CPU: четыре RGBA8 `Rgba8Unorm`-слоя (sand/grass/rock/snow), кодирование
  `0.5 + 0.5 * n`, alpha 255. `default()` строит height-noise и берёт
  wrapped central differences; мипы декодируют, усредняют и renormalize,
  поэтому не «сплющиваются» как среднее байтов. `flat()` даёт `1×1`
  `(128,128,255,255)`. PNG-пути повторяют `TerrainTextures` и требуют
  одинаковых размеров четырёх слоёв.
- GPU: group 0 binding 3/4 — normal-массив и сэмплер. Без набора биндится
  плоская `1×1×4` заглушка, так что layout и pipeline не зависят от опции.
  Кэш отдельный по `TerrainNormalMaps::id`; `terrain_normal_map_uploads()`,
  `terrain_normal_map_id()` и `terrain_normal_maps_bound()` — диагностика.
- Shader: normal-слои сэмплируются по тому же `uv * uv_scale`, что albedo,
  безусловно (derivative uniformity), декодируются поканально, смешиваются
  по splat-весам и нормализуются. Tangent frame строится из
  `dpdx/dpdy(relative_position)` и `dpdx/dpdy(uv)`, затем Gram-Schmidt
  относительно geometric normal; вырожденные UV/касательные дают стабильный
  fallback-frame. Итоговая нормаль нормализуется и при NaN/∞/нулевой длине
  остаётся geometric normal. Новых vertex-атрибутов нет: вершина остаётся
  48 байт, camera-relative chunk/instance схема не меняется.
- Perturbed normal используется в упрощённой ветке (`n_dot_l`, Blinn
  specular) и в PBR-ветке (`n_dot_v/h`, GGX/Smith/Fresnel, SH9 irradiance,
  `reflect` для prefiltered IBL). Slope/height shaping упрощённой ветки
  по-прежнему считается от geometric normal; splat albedo, туман, self-тени,
  HDR/sRGB-выход и прочая арифметика не изменены.
- Ограничения: нет vertex tangents, normal-map parallax/height blend,
  roughness/metalness/AO-карт и анизотропной фильтрации; derivative-based
  tangent ломается на UV-швах; detail-нормали не участвуют в shadow pass.

## 5.6 Opt-in вода

- Включение: `TerrainFrame::with_water(WaterSettings { enabled: true, .. })`,
  снятие — `without_water()`. Поле `water: Option<WaterSettings>` по умолчанию
  `None`; `WaterSettings::default()` безопасно выключен. `sanitized()` зажимает
  уровень/радиус/сетку/цвета/opacity/волны/Fresnel/specular/туман, а также
  `outer_radius` (не меньше `radius`), `lod_rings`, `refraction_depth`/
  `refraction_strength`, `foam_thickness`/`foam_strength`/`foam_color`,
  `fresnel_base`/`fresnel_power`/`reflection_strength` и
  `scene_reflection_strength`/`scene_refraction_strength`, и заменяет NaN/∞ на
  defaults. `radius = 0`, `grid_quads = 0`, `opacity = 0` или `enabled = false`
  не открывают pass; `foam_thickness = 0` или `foam_strength = 0` выключают
  только пену.
- `WaterFrame::from_terrain` собирается из существующего `TerrainFrame`:
  тот же camera-relative `view_proj`, `camera_origin`, `DirectionalLight` и
  опциональная `AtmosphereSettings` (zenith/horizon/fog цвета). Второй камеры
  и второго света нет. `TerrainFrame::water_frame()` возвращает `None`, когда
  вода отсутствует/выключена.
- Геометрия — camera-centred graded nested-ring сетка `(grid_quads + 1)²`
  вершин и `grid_quads² × 6` индексов (`Uint32`), по умолчанию 128×128:
  16 641 вершина, 98 304 индекса, `radius = 2 048` м (плотное кольцо),
  `outer_radius = 16 384` м и `lod_rings = 4`. Доля параметра на кольцо
  убывает вдвое, поэтому ячейки растут геометрически, а топология и счётчики
  не меняются. Мировые `x/z` и фаза волны считаются в `f64`; в `f32`
  округляется только малая camera-relative разность. Волна — сумма трёх
  детерминированных sine/Gerstner-like компонент с аналитическими
  производными; нормаль `normalize(-dh/dx, 1, -dh/dz)`, при вырожденном
  градиенте — `+Y`. Волны привязаны к мировым координатам, поэтому остаются на
  месте при движении камеры. Alpha плавно гаснет в последней трети
  `outer_radius`, поэтому плоскость не обрывается видимой границей.
- Вершина 32 байта, 16-byte alignment: position/normal `vec3`, uv `vec2`
  (locations 0/1/2). Индексный буфер статичен для `grid_quads` и
  перезаливается только при смене размера; вершины пересобираются каждый кадр,
  потому что волны анимированы, а сетка следует за камерой.
- `water.wgsl` — отдельный pipeline и три bind group. Group 0: `WaterUniform`
  (304 байта, mat4 + пятнадцать vec4) с камерой, светом, deep/shallow/foam/
  sky/fog цветами, opacity/Fresnel/specular, параметрами волн, тумана,
  depth-response и SSR-весами. Group 1 не изменилась: `WaterDepthUniform`
  (64 байта — camera-relative `inverse(view_proj)`), общая depth-текстура
  сцены `Depth32Float` и non-filtering sampler. Group 2 — resolved цвет сцены
  и линейный clamp-сэмплер. Без copyable источника биндится `1×1` чёрная
  заглушка, а флаг SSR в uniform равен `0`. Group 1 создаётся лениво в
  `prepare`; при resize depth-таргета renderer вызывает
  `invalidate_water_depth_binding()`, и следующий кадр биндит новое view.
  Terrain group 0/1/2/3 и vegetation groups не меняются.
- Resolve перед water-pass: renderer копирует уже отрисованный цвет
  (offscreen sRGB или HDR `Rgba16Float`) в отдельную
  `TEXTURE_BINDING | COPY_DST` текстуру через
  `copy_texture_to_texture`. Это сырые тексели, без sRGB decode/re-encode;
  вода сэмплирует копию и никогда не сэмплирует таргет, в который пишет.
  Источник должен иметь `COPY_SRC`: offscreen/HDR цели его имеют, surface
  запрашивает при поддержке capability. Без `COPY_SRC` SSR выключается и
  остаётся прежнее sky/sun-отражение. Второй камеры, света и planar-прохода нет.
- Fragment сэмплирует depth под фрагментом воды (normal-driven смещение UV),
  восстанавливает camera-relative позицию сцены через inverse view-projection
  и считает вертикальную толщу воды
  `thickness = surface_y - scene_y` (метры, clamp ≥ 0). Depth `1.0` и
  вырожденная/нефинитная реконструкция дают deep-fallback, а все компоненты
  проходят `finite_or`, поэтому NaN в цвет не попадает.
- `thickness` управляет:
  - shallow tint: тонкая вода смешивается к `shallow_color`, толстая — к
    deep/angle-цвету через `water_depth_fade` (smoothstep до
    `refraction_depth`);
  - alpha: `opacity * (1 - refraction_strength * (1 - depth_fade))` — у берега
    вода прозрачнее, в глубине непрозрачна;
  - пеной: `water_foam_amount` даёт band `1 - smoothstep(0.5·T, T, thickness)`,
    промодулированный детерминированным `water_foam_noise(world_xz, time)`
    (две sine-октавы, без RNG/wall clock). Пена подмешивает `foam_color` и
    поднимает alpha до `foam * 0.9`.
- SSR/refraction цвета сцены: UV сдвигается нормалью волны
  (`WATER_REFRACTION_UV_SCALE = 0.012`,
  `WATER_REFLECTION_UV_SCALE = 0.050` с усилением на grazing-углах).
  - Refraction: resolved цвет подмешивается в body с весом
    `scene_refraction_strength * (1 - depth_fade)`, то есть только в тонкой
    воде; глубина остаётся deep-цветом. UV ограничивается guard'ом
    `0.001..0.999`.
  - Reflection: resolved цвет в той же точке, но только если UV в экране и
    sampled depth не background (`< 0.999999`); иначе используется прежний
    `reflect(-view, normal)` → zenith/horizon + солнечный glow. Итог
    смешивается с телом через Schlick `F0 + (1-F0)(1-N·V)^power` и
    `fresnel_strength`.
  - Оба сэмпла проверяют finite/bounds на CPU-mirror (`water_distorted_screen_uv`,
    `water_depth_sample_valid`) и GPU-аналогах, поэтому мусор за экраном не
    попадает в цвет.
- Pass использует `ALPHA_BLENDING`, read-only depth attachment
  (`depth_ops: None`, без записи depth), `depth_compare = LessEqual`, поэтому
  вода корректно перекрывается terrain и vegetation через общий depth buffer,
  но не перекрывает более позднюю непрозрачную геометрию. Чтение той же
  depth-текстуры в шейдере опирается на `READ_ONLY_DEPTH_STENCIL` (Vulkan);
  копии depth нет. Resolve-копия идёт в том же encoder до открытия water-pass.
  Прозрачность сортируется одним draw call'ом; вода рисуется после
  terrain/vegetation в узле `terrain`, до shadow/PBR/overlay.
- Diagnostics: `terrain_water_active()`, `terrain_water_vertices()`,
  `terrain_water_indices()`, `terrain_water_grid_quads()`,
  `terrain_water_scene_resolve_active()`,
  `terrain_water_scene_resolve_size()`, `water_lod_ring_count()`,
  `water_lod_ring_radii()`.
- Ограничения среза: нет planar-отражений, ray-marched SSR (один
  normal-distorted sample, а не трассировка луча по depth), underwater-
  рендеринга и теней от воды; нет water GPU-куллинга/indirect draw и
  стриминга. Один слой воды на кадр. Surface-таргет без `COPY_SRC` остаётся на
  sky-отражении. Волны и пена привязаны к мировым координатам, поэтому при
  двух разных камерах на 16 км законно имеют разную фазу — camera-relative
  точность проверяется на плоской воде с выключенной пеной
  (`wave_amplitude = 0`, `foam_strength = 0`).

## 5.7 Общая CSM для PBR, terrain и vegetation

- Включается автоматически, когда `ViewDescription.custom_frame` задан, а
  `TerrainFrame` построен из той же рамки (`TerrainFrame::from_camera_frame`) и
  не пуст, и у PBR-кадра не выключены тени. Space-путь без custom frame и
  custom-frame кадр без terrain сохраняют прежние отдельные карты.
- `CsmFrame::compute` вызывается один раз из `CameraFrame`: eye
  `Vec3::ZERO`, `forward`/`aspect`/`near`/`far` берутся у рамки. Кадр
  camera-relative, поэтому `TerrainShadowCamera::far` override в shared-режиме
  не применяется — линза общая.
- Используется одна 4-слойная `Depth32Float` карта, один comparison sampler и
  один набор матриц. Это уже существующая карта PBR: terrain второй карты не
  аллоцирует (`terrain_shadow_map_allocations` не растёт). В каждый слой в
  одном pass пишутся кастеры в порядке **PBR cube/sphere → terrain chunks →
  vegetation cards**; terrain/vegetation depth pipelines остаются прежними, но
  их pipeline layout использует bind-group layout PBR shadow-pass.
- PBR, terrain и vegetation в color-pass'ах биндят одну карту и один сэмплер:
  PBR — group 0 bindings 1/2, terrain/vegetation — group 1 bindings 1/2.
  Layout'ы групп 0–3 terrain, vegetation и PBR не меняются; меняется только
  содержимое group 1 (та же `TerrainShadowUniform`, те же `CsmFrame`-матрицы).
  PBR props получают тени от terrain/vegetation, terrain/grass — от props.
- Shared caster-pass кодируется внутри узла `terrain` до terrain color-pass;
  узел `shadow` в этом режиме не открывает pass. Порядок графа не меняется.
  Пустой terrain/vegetation не открывает дополнительных pass'ов.
- Diagnostics: `shared_shadow_active()`, `shared_shadow_map_allocated()`,
  `shared_shadow_map_allocations()` (ровно `1`), `shared_shadow_cascade_count()`,
  `shared_shadow_casters()` / `_pbr_casters()` / `_terrain_casters()` /
  `_vegetation_casters()`; `SHARED_CASTER_ORDER` фиксирует порядок.
- Ограничения: одна линза `CameraFrame` для всех каскадов (per-frame
  `TerrainShadowCamera` не учитывается); vegetation casters по-прежнему
  ограничены `shadow_caster_distance`; space-сцена без custom frame остаётся
  на раздельных картах.

## 6. Проверка

- `cargo test -p oncraft-wgpu-renderer`: unit-тесты (255 в lib) и
  интеграционные, включая layout'ы, LOD-план, бюджет, frustum, camera-relative
  математику, мип-цепи и id-кэш текстур, normal-map генерацию/мипы/PNG/
  flat-fallback/валидацию и domain-separated hash, group-0 bindings 0–4,
  uniform/group-1 layout теней,
  `CsmFrame`-интеграцию, group-3 IBL layout, упаковку `IblUniform`/fallback,
  детерминированный vegetation placement/бюджет/склоны/дистанции, near/far
  концентрацию и density falloff, distance LOD, детерминизм четырёх card
  variants и atlas 2×2, их alpha coverage/mips и отсутствие краёв-квадратов,
  packed variant+hue bounds, clump spacing, альфа-карту травы и её mip-цепь,
  layout instance/vertex, переиспользование этих layout'ов vegetation
  shadow-caster'ом, alpha-cutoff entry `shadow_vegetation.wgsl`,
  camera-relative cascade selection, naga-валидацию `vegetation.wgsl`/
  `shadow_vegetation.wgsl`/`water.wgsl` и NOOP-конструирование terrain/
  vegetation/water/PBR/IBL/shadow pipeline, санитизацию воды, счётчики
  сетки/индексов, конечность волн/нормалей, детерминизм, f64-упаковку
  camera-relative, layout `WaterVertex`/`WaterUniform`/`WaterDepthUniform`,
  group-1 depth bind layout (uniform + `texture_depth_2d` + non-filtering
  sampler), group-2 resolve layout (filterable colour + linear sampler),
  resolve texture descriptor (`COPY_DST | TEXTURE_BINDING`), толщину/
  `water_depth_fade`/`water_foam_amount`, детерминированный
  `water_foam_noise`, LOD ring counts/radii и screen-space UV/depth guards
  (`water_distorted_screen_uv`, `water_depth_sample_valid`).
- `terrain_gpu_probe` (Vulkan, `--ignored`):
  - terrain меняет 195 895 / 307 200 пикселей;
  - текстуры меняют те же 195 895 пикселей относительно untextured terrain,
    кадр 307 200 / 307 200 непустых, 0 пересвеченных;
  - белая текстура через textured-ветку даёт 0 отличий от untextured;
  - пустой terrain (в том числе с текстурным материалом) — 0 изменённых
    пикселей;
  - HDR: 307 200 / 307 200 непустых, 0 пересвеченных; с текстурами также
    307 200 / 307 200 непустых, 0 пересвеченных;
  - камеры на 0 и 15.9 км при одинаковом относительном виде — 0 отличий;
  - движение камеры на 40 м переиспользует кэш-меш (0 новых сборок) и меняет
    75 144 пикселя через instance translation;
  - дефолтный sRGB-путь после terrain/HDR побайтово идентичен.
- `terrain_gpu_probe::terrain_self_shadows...` (Vulkan, `--ignored`):
  - ridge под скользящим солнцем: self-тени меняют 2 409 / 307 200 пикселей,
    все 2 409 темнее (средняя яркость 80.34 → 70.17);
  - пустой terrain с включёнными тенями — 0 отличий от baseline;
  - HDR с тенями: 305 651 / 307 200 непустых, 0 пересвеченных;
  - camera-relative 16 км с тенями — 0 изменённых пикселей;
  - движение камеры с тенями переиспользует кэш-меш (0 новых сборок);
  - дефолтный кадр после shadowed terrain/HDR побайтово идентичен baseline.
- `terrain_gpu_probe::terrain_vegetation...` (Vulkan, `--ignored`):
  - камера в ~2 м над terrain: трава меняет 150 034 / 307 200 пикселей
    относительно terrain без неё (32 248 instances в сцене);
  - HDR-кадр 307 200 / 307 200 непустых, 0 пересвеченных;
  - пустая vegetation (тот же кадр с `empty()`) — 0 изменённых пикселей;
  - дефолтный sRGB space path после vegetation-кадров побайтово baseline;
  - camera-relative пара на 16 км (terrain-only) — 0 изменённых пикселей;
    world-anchored трава в двух разных точках мира намеренно разная, а
    camera-relative упаковка instance проверяется unit-тестом.
- `terrain_gpu_probe::terrain_vegetation_lod...` (Vulkan, `--ignored`):
  - near-field cache: 1 rebuild, 39 224 резидентных ячейки, 32 248 instances;
  - сдвиг камеры на 0.28 м внутри ячейки не пересобирает кэш, ячейки те же;
  - переход в соседнюю ячейку увеличивает счётчик rebuild;
  - отключение mid-полосы (`mid_distance = 0.5`, `mid_density_scale = 0`)
    оставляет 1 194 instance и меняет 149 970 / 307 200 пикселей;
  - пустая vegetation — 0 отличий от terrain-only; HDR 307 200 / 307 200
    непустых, 0 пересвеченных; дефолтный sRGB path побайтово baseline.
- `terrain_gpu_probe::terrain_vegetation_variants...` (Vulkan, `--ignored`):
  - камера ~1.2 м, atlas coverage по вариантам
    `[0.304, 0.318, 0.264, 0.324]`, coefficient of variation `0.0779` (тонкие
    blades, а не квадратные плитки); 32 251 instance, histogram
    `[7946, 8123, 8032, 8150]`, hue span `1.000`;
  - трава меняет 158 870 / 307 200 пикселей, все изменённые пиксели
    green-dominant (`1.000`), hue std `7.293`;
  - HDR 307 200 / 307 200 непустых, 0 пересвеченных; пустая vegetation — 0
    отличий от baseline; camera-relative 16 км — 0; дефолтный sRGB path
    побайтово baseline.
- `terrain_gpu_probe::terrain_vegetation_shadows...` (Vulkan, `--ignored`):
  - плоский 4-км ground, низкая камера ~2.5 м, высокие плотные cards под
    скользящим солнцем: 41 225 instances, из них 25 431 кастер в пределах
    `shadow_caster_distance`; включение self-теней с `shadow_strength = 0.3`
    меняет 178 409 / 307 200 пикселей относительно того же vegetation-кадра без
    теней, все 178 409 темнее (средняя яркость 126.24 → 111.09, падение 12.0 %);
  - пустая vegetation (`max_instances = 0`) — 0 отличий от shadowed
    terrain-only кадра;
  - HDR: 302 804 / 307 200 непустых, 0 пересвеченных;
  - camera-relative 16 км (terrain-only, тени включены) — 0 изменённых
    пикселей;
  - дефолтный sRGB space path после vegetation-shadow кадров побайтово baseline.
- `terrain_gpu_probe::terrain_pbr_ibl...` (Vulkan, `--ignored`):
  - PBR-ветка меняет все 195 895 пикселей terrain относительно упрощённой;
  - PBR+IBL меняет те же 195 895 пикселей относительно PBR без IBL и
    относительно упрощённой ветки;
  - PBR+IBL с self-тенями: тени меняют 446 / 307 200 пикселей, все 446 темнее;
  - sRGB и HDR: 307 200 / 307 200 непустых, 0 пересвеченных;
  - bake загружается один раз на стабильные настройки (проверяется в NOOP);
  - пустой terrain с IBL — 0 отличий от baseline;
  - дефолтная terrain-ветка после IBL побайтово равна упрощённой, дефолтный
    sRGB space path — baseline;
  - texture/shadow/atmosphere/IBL/PBR/post probes проходят без изменений
    (те же 195 895, 2 409, 0 изменённых на 16 км и т.д.).
- `terrain_gpu_probe::terrain_normal_maps...` (Vulkan, `--ignored`):
  - detail-нормали меняют 58 593 / 307 200 пикселей упрощённой ветки и
    25 367 / 307 200 PBR-ветки;
  - texture+normal HDR: 307 200 / 307 200 непустых, 0 пересвеченных;
  - пустой кадр с normal maps — 0 отличий от baseline;
  - camera-relative 16 км с normal maps — 0 изменённых пикселей;
  - дефолтный terrain после normal-map кадров побайтово прежний, дефолтный
    sRGB space path — baseline.
- `camera_frame_gpu_probe::custom_camera_frame...` (Vulkan, `--ignored`):
  PBR-геометрия переводится в camera-relative через
  `CameraFrame::render_model`; камеры на 0 и 15.9 км при одинаковом
  относительном виде дают 0 изменённых пикселей с включёнными PBR и
  terrain self-тенями; HDR-кадр читаем; после custom-frame кадров дефолтный
  sRGB space path побайтово равен исходному.
- `shared_shadow_gpu_probe::shared_csm...` (Vulkan, `--ignored`):
  одна карта (`shared_shadow_map_allocations() == 1`,
  `terrain_shadow_map_allocations() == 0`); кастеры `[pbr, terrain,
  vegetation]` = 2 / 24 / 18 334; включение shared CSM меняет 12 965 / 307 200
  пикселей, средняя яркость 101.13 → 99.10; HDR 306 426 / 307 200 непустых,
  7 пересвеченных; camera-relative пара на 16 км — 0 изменённых пикселей;
  дефолтный sRGB space path после shared-кадров побайтово baseline.
- `acceptance_scenes::four_game...` переводит смешанные FlatOut/Morrowind/
  Battlefield на `CameraFrame` + `TerrainFrame::from_camera_frame` +
  `CameraFrame::render_model` для props; shared casters, например Battlefield,
  `[72, 56, 0]` (высокая камера вне `shadow_caster_distance` травы — трава
  получает тени, но не кастует), обе сцены остаются читаемыми и дефолтный
  space path побайтово не меняется.
- `terrain_gpu_probe::terrain_water...` (Vulkan, `--ignored`):
  - сетка 128×128: 16 641 вершина, 98 304 индекса;
  - вода меняет 65 321 / 307 200 пикселей относительно terrain-only (graded
    LOD расширяет плоскость за старый радиус, SSR добавляет цвет сцены);
  - depth-aware преломление/пена/SSR меняют 41 624 / 307 200 пикселей
    относительно той же плоскости с constant-opacity откликом
    (`refraction_strength = 0`, `foam_strength = 0`);
  - плоскость ниже рельефа (`water_level = 10`, `radius = outer_radius = 1 024`)
    — 0 изменённых пикселей благодаря общему depth buffer;
  - плоскость выше рельефа (`water_level = 200`, тот же радиус) меняет
    194 295 пикселей;
  - HDR: 307 200 / 307 200 непустых, 0 пересвеченных;
  - выключенная вода — 0 отличий, пустой terrain с водой — baseline;
  - camera-relative 16 км на плоской воде с выключенной пеной
    (`wave_amplitude = 0`, `foam_strength = 0`) — 0 изменённых пикселей;
  - дефолтный sRGB space path после water-кадров побайтово baseline.
- `terrain_gpu_probe::terrain_water_ssr...` (Vulkan, `--ignored`):
  - resolved scene colour активен, размер `[640, 480]`; SSR/refraction меняют
    41 948 / 307 200 пикселей относительно той же воды с нулевыми SSR-весами;
  - graded LOD (`outer_radius = 16 384`, 4 кольца) меняет 63 079 / 307 200
    пикселей относительно `radius = outer_radius = 512`, при тех же
    16 641/98 304/128;
  - вода ниже terrain (`outer = 1 024`) — 0, выше — 194 295;
  - HDR SSR: 307 200 / 307 200 непустых, 0 пересвеченных; disabled — 0;
    пустой кадр — baseline; 16 км — 0; финальный sRGB space path — baseline.

## 7. Следующий шаг

Terrain уже пишет и сэмплит собственные CSM-тени, умеет opt-in PBR/IBL через
общий `Ibl`, рисует плотную детерминированную траву с near-field cell cache,
near/mid/far LOD и настраиваемой силой теней, поддерживает opt-in detail normal
maps без изменения 48-байтной вершины, пишет выбранные vegetation cards в ту же
terrain CSM и добавляет opt-in camera-centred воду с depth-aware преломлением,
shoreline-пеной, Schlick-Fresnel отражением неба, screen-space отражением/
преломлением цвета сцены из resolve-копии и graded nested-ring LOD до
`outer_radius` с дистанционным alpha-fade.

Следующий срез — **ray-marched SSR вдоль восстановленной depth-позиции** вместо
одного normal-distorted сэмпла и/или **water GPU-куллинг/indirect draw и
стриминг колец** вместо CPU-пересборки всей сетки. `COPY_SRC`-fallback для
surface-таргетов и отсутствие planar/underwater/water-теней остаются
задокументированными ограничениями. Общая shadow-карта реализована только для
custom-frame mixed сцен (5.7); распространять её на space-путь без `CameraFrame`
и вводить металличность terrain в этот срез не нужно.
