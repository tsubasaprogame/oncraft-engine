# GPU terrain: чанки, LOD и camera-relative метры

Дата: 2026-12-08. Статус: первый GPU-срез terrain, tiling splat-текстуры,
opt-in каскадные self-тени, opt-in PBR/IBL-освещение, opt-in detail normal
maps и первый детерминированный instanced-слой растительности реализованы в
`wgpu-renderer`. Документ фиксирует координатную схему, кэш и границы; общий
план — [RENDER-HIGH-END-PLAN.md](RENDER-HIGH-END-PLAN.md), единицы мира —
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
let normals = TerrainNormalMaps::default(); // opt-in detail normals
let frame = TerrainFrame::new(
    &terrain,
    [eye.x as f64, eye.y as f64, eye.z as f64],
    view_proj,                 // camera-relative
    LodCamera::new(eye),
)
.with_material(material)
.with_textures(&textures)      // без вызова — прежний colour-only путь
.with_normal_maps(&normals)    // opt-in; без вызова — geometric normal
.with_light(light)             // тот же DirectionalLight, что у PBR
.with_shadows(CsmSettings::default()) // opt-in; без вызова теней нет
.with_atmosphere(AtmosphereSettings::default()) // opt-in; без вызова звёздное небо
.with_pbr_lighting(true)       // opt-in PBR-ветка; по умолчанию false
.with_vegetation(VegetationSettings {  // opt-in трава; по умолчанию None
    enabled: true,
    ..VegetationSettings::default()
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
- `TerrainNormalMaps`: отдельный opt-in набор из четырёх RGBA8 tangent-space
  normal-слоёв того же порядка, с мип-цепью, `from_rgba8`,
  `from_rgba8_hashed`, `from_png_bytes`, `from_png`, детерминированным
  `default()` из height-noise и полностью плоским `flat()`. Кодирование
  `0.5 + 0.5 * n`, alpha 255; упаковка `Rgba8Unorm` (не sRGB). По умолчанию
  `TerrainFrame::normal_maps = None`, поэтому обычный terrain не меняется.
- `TerrainFrame`: terrain, camera origin, view-proj, LOD-камера, свет,
  материал, optional `TerrainTextures`, optional `TerrainNormalMaps`,
  `max_lod`, `max_chunks`, optional `TerrainFrustum`, optional `CsmSettings`
  теней, `TerrainShadowCamera`, optional `AtmosphereSettings`, optional `Ibl`,
  флаг `pbr_lighting` и optional `VegetationSettings`.
  `with_textures`/`without_textures` переключают albedo-путь;
  `with_normal_maps`/`without_normal_maps` — detail-нормали. `with_shadows`
  включает каскадные self-тени, `without_shadows` возвращает fallback без
  сэмплинга. `with_ibl`/`with_ibl_settings`/`without_ibl` повторяют API
  `PbrFrame`, а `with_pbr_lighting(bool)` выбирает PBR-ветку. Без флага (по
  умолчанию) арифметика фрагмента побайтово прежняя, даже если `Ibl` приложен.
- `TerrainShadowCamera { forward, aspect, near, far }` задаёт вход для
  `CsmFrame::compute`. `TerrainFrame::new` выводит `forward`/`aspect` из
  обратной camera-relative view-proj, а near/far берёт из
  `CAMERA_NEAR`/`CAMERA_FAR` client-core. Eye всегда `Vec3::ZERO`: позиции
  вершин camera-relative. Невалидные значения отключают тени, а не дают NaN.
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
  color-pass. Это внутренние проходы узла, отдельного узла графа нет.
- Если у кадра включена растительность и placement дал хотя бы один instance,
  внутри того же узла `terrain` после color-pass открывается второй pass с
  `LoadOp::Load` для color и depth. Пустой список не открывает pass и не меняет
  пиксели; отдельного узла графа и второго света/камеры нет.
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
  кэш — они сэмплируют белую `1×1×4` заглушку. Normal-массив кэшируется
  независимо по `TerrainNormalMaps::id`; при смене одного id второй массив
  не перезагружается, а bind group пересобирается. Кадры без нормалей
  биндят плоскую `1×1×4` заглушку `(128,128,255,255)`.
- Вершина: 48 байт, 16-byte alignment: position/normal `vec3`, uv `vec2`,
  splat `vec4`. Translation — отдельный instance-буфер `vec4`, 16 байт на
  draw.

## 5. Шейдер и ограничения

`terrain.wgsl` использует splat-цвета и один directional light. По умолчанию
(`pbr_lighting = 0`) это прежняя упрощённая модель: ambient и небольшой
roughness-зависимый specular. Group 0: binding 0 — прежний uniform, binding 1 —
`texture_2d_array<f32>` из четырёх albedo-слоёв, binding 2 — линейный
repeat-сэмплер с мип-фильтрацией, binding 3 — `texture_2d_array<f32>` из
четырёх tangent-space normal-слоёв, binding 4 — тот же линейный сэмплер.
Bindings 0–2 сохраняют порядок и смысл; group 1/2/3 не меняются. При
`params.w = 1` каждый albedo-слой сэмплируется по `uv * uv_scale`,
умножается на свой tint, смешивается по splat-весам и нормализуется по их
сумме. При `params.w = 0` работает прежняя colour-only формула. Detail-нормали
включаются отдельным флагом в неиспользуемом `w` поля `ambient`
(`ambient.w = 1`): те же четыре слоя сэмплируются по тому же UV, декодируются
`0.5 + 0.5 * n`, смешиваются по весам и через tangent frame из
screen-space производных (`dpdx`/`dpdy` camera-relative позиции и UV)
поворачивают geometric normal. При `ambient.w = 0` normal-текстура не влияет
на результат и geometric normal используется точно. Выход линейный: sRGB-цель
кодирует его сама, HDR-путь пишет в `Rgba16Float` и идёт через ACES.

При `light_direction.w = 1` включается PBR-ветка (см. 5.3). Group 3 — IBL:
binding 0 — `IblUniform` (девять SH-строк и `params`), binding 1 —
prefiltered cubemap `Rgba16Float`, binding 2 — filtering sampler. Group 3
привязана всегда; без opt-in это `1×1×6` нулевой cubemap и нулевой uniform.
Layout групп 0/1/2 при этом не меняется, флаг PBR живёт в неиспользуемом `w`
поля `light_direction`.

## 5.1 Self-тени terrain

- Group 1 (layout неизменен между кадрами): binding 0 — uniform с четырьмя
  camera-relative light view-proj, splits, forward и
  `(texel_uv, bias, reserved, cascade_count)`; binding 1 —
  `texture_depth_2d_array`; binding 2 — comparison sampler.
- Каскады считает существующий `CsmFrame::compute(Vec3::ZERO, forward, light,
  aspect, near, far, settings)`: practical splits, bounding sphere слайса и
  texel-snap не дублируются. Разрешение по умолчанию 2048², 4 слоя
  `Depth32Float`, аллокация ленивая — на первом непустом кадре с тенями.
- `shadow_terrain.wgsl` — depth-only pipeline на существующих terrain
  vertex/instance layouts; `cull_mode: None`, потому что heightfield
  односторонний. Acne снимают slope-scaled pipeline bias (constant 2,
  slope 2.0) и receiver compare bias `CsmFrame::depth_bias` в шейдере.
- В color-шейдере cascade выбирается по
  `dot(relative_position, forward)`, затем 3×3 comparison PCF. Затухает только
  direct+specular; ambient не затеняется. За последним split, вне UV или при
  `cascade_count = 0` visibility = 1.
- Без теней bind-ится fallback `1×1×1` depth array + comparison sampler и
  `cascade_count = 0`; pipeline layout не меняется, старая арифметика
  сохраняется. Полная shadow-карта в этом случае не создаётся.

Пока нет:

- текстурных PBR-каналов (AO/metalness/roughness) для terrain;
- SSAO-сэмплинга в шейдере (но post-SSAO затемняет terrain как часть HDR-кадра);
- GPU-куллинга, indirect draw, стриминга и асинхронной загрузки;
- растительности в shadow-карте terrain (сама трава рисуется, но тени не
  отбрасывает) и воды;
- теней от объектов вне выбранных terrain-чанков: карта пишет только текущий
  draw list. Для каскада дальнего плана это осознанное ограничение среза;
- общей shadow-карты с PBR CSM: корабли/объекты не отбрасывают тень на terrain
  и наоборот. Это унификация следующего среза, не второй directional light.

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
  Небо биндит его в group 0, terrain — в новую group 2. Group 1 terrain и
  layout теней не меняются; group 0 дополнена normal bindings 3/4 только в
  opt-in срезе 5.5.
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
- Ограничения среза: нет металлов и AO-текстур terrain, нет общей shadow-карты
  с PBR; растительность и вода — отдельные opt-in-срезы. Detail normal maps
  добавлены отдельным срезом 5.5 и не меняют PBR-арифметику при выключенном
  флаге.

## 5.4 Instanced vegetation

- Opt-in: `TerrainFrame::with_vegetation(VegetationSettings)`, снять —
  `without_vegetation()`. Поле `vegetation: Option<VegetationSettings>` по
  умолчанию `None`; `enabled = false` внутри настроек тоже не открывает pass.
  `VegetationSettings::sanitized()` зажимает размеры/дистанции/цвета, меняет
  min/max местами и заменяет NaN на defaults.
- Placement детерминирован: для каждого `TerrainDrawPlan` (тот же выбранный
  chunk/LOD-список, что у terrain) генерируются `tufts_per_chunk` кандидатов из
  stable hash `(chunk_x, chunk_z, lod, index)` (splitmix64, без RNG/wall clock).
  Высота и нормаль берутся через `Terrain::sample_at`/`normal_at`; точки вне
  мира и склоны с `normal.y < VEGETATION_MIN_NORMAL_Y` отбрасываются. Позиция
  переводится в camera-relative метры `f64`-вычитанием `camera_origin`, затем
  обрезается бюджетом `max_instances` (ближние чанки идут первыми).
- Геометрия: процедурный tuft из трёх скрещённых сужающихся quads (12 вершин,
  18 индексов), без текстур. Градиент основания→кончика задан в `uv.y`,
  экземпляр несёт yaw, height, width, colour variation и wind phase.
- Instance layout: 32 байта, 16-byte alignment — `position vec4` (xyz
  camera-relative, w phase) и `transform vec4` (yaw, height, width, variation).
  Vertex layout: 32 байта — position/normal `vec3`, uv `vec2`.
- `vegetation.wgsl`: vertex sway по `elapsed_seconds` из `ViewDescription`  (uniform пишется из `WgpuRenderer`, время не хранится в настройках), один
  directional light + ambient, туман с цветом из `AtmosphereSettings` (когда
  атмосфера включена), линейный выход в sRGB/HDR. Нет normal maps, CSM/IBL
  sampling, alpha-текстур и GPU-куллинга; `cull_mode: None`.
- Diagnostics: `terrain_vegetation_instances()`, `terrain_vegetation_active()`.

Пока нет: воды, теней от растительности, LOD/стриминга травы, анимации времени
суток/погоды, объёмного тумана и общей shadow-карты с PBR.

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

## 6. Проверка

- `cargo test -p oncraft-wgpu-renderer`: unit-тесты (216 в lib) и
  интеграционные, включая layout'ы, LOD-план, бюджет, frustum, camera-relative
  математику, мип-цепи и id-кэш текстур, normal-map генерацию/мипы/PNG/
  flat-fallback/валидацию и domain-separated hash, group-0 bindings 0–4,
  uniform/group-1 layout теней, `CsmFrame`-интеграцию, group-3 IBL layout,
  упаковку `IblUniform`/fallback, детерминированный vegetation
  placement/бюджет/склоны/дистанции, layout instance/vertex, naga-валидацию
  `terrain.wgsl`/`vegetation.wgsl` и NOOP-конструирование
  terrain/normal/vegetation/PBR/IBL pipeline.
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
  - HDR с тенями: 307 169 / 307 200 непустых, 0 пересвеченных;
  - camera-relative 16 км с тенями — 0 изменённых пикселей;
  - движение камеры с тенями переиспользует кэш-меш (0 новых сборок);
  - дефолтный кадр после shadowed terrain/HDR побайтово идентичен baseline.
- `terrain_gpu_probe::terrain_vegetation...` (Vulkan, `--ignored`):
  - трава меняет 3 293 / 307 200 пикселей относительно terrain без неё
    (1 591 instance в сцене);
  - HDR-кадр 307 200 / 307 200 непустых, 0 пересвеченных;
  - пустая vegetation (тот же кадр с `empty()`) — 0 изменённых пикселей;
  - дефолтный sRGB space path после vegetation-кадров побайтово baseline;
  - camera-relative пара на 16 км (terrain-only) — 0 изменённых пикселей;
    world-anchored трава в двух разных точках мира намеренно разная, а
    camera-relative упаковка instance проверяется unit-тестом.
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
  - detail normal maps меняют 58 593 / 307 200 пикселей упрощённой ветки и
    25 367 / 307 200 PBR-ветки относительно terrain без них;
  - sRGB и HDR с текстурами + нормалями: 307 200 / 307 200 непустых,
    0 пересвеченных;
  - пустой кадр с normal maps — 0 изменённых пикселей;
  - camera-relative 16 км с normal maps — 0 изменённых пикселей;
  - дефолтный terrain без нормалей после них побайтово прежний, дефолтный
    sRGB space path — baseline; повторный id не перезагружает массив;
  - texture/shadow/atmosphere/IBL/PBR/post probes проходят без изменений
    (те же 195 895, 2 409, 0 изменённых на 16 км и т.д.).

## 7. Следующий шаг

Terrain уже пишет и сэмплит собственные CSM-тени, умеет opt-in PBR/IBL через
общий `Ibl`, рисует детерминированную траву на том же chunk/LOD-потоке и
поддерживает opt-in tangent-space detail normal maps без изменения
48-байтовой вершины. Следующий срез — **vegetation shadows/LOD**: писать
выбранные tuft-instance в terrain self-shadow карту (тот же CSM, без второго
света) и ввести distance/LOD-бюджет для травы; затем — вода. Общую
shadow-карту с PBR и металличность terrain в этот срез не вводить.
