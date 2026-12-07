# GPU terrain: чанки, LOD и camera-relative метры

Дата: 2026-12-08. Статус: первый GPU-срез terrain, tiling splat-текстуры и
opt-in каскадные self-тени реализованы в `wgpu-renderer`. Документ фиксирует
координатную схему, кэш и границы; общий план —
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
  `TerrainFrustum`, optional `CsmSettings` теней, `TerrainShadowCamera` и
  optional `AtmosphereSettings`.
  `with_textures`/`without_textures` переключают путь; `with_shadows` включает
  каскадные self-тени, `without_shadows` возвращает fallback без сэмплинга.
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

`terrain.wgsl` использует splat-цвета, один directional light, ambient и
небольшой roughness-зависимый specular. Group 0: binding 0 — прежний uniform,
binding 1 — `texture_2d_array<f32>` из четырёх albedo-слоёв, binding 2 —
линейный repeat-сэмплер с мип-фильтрацией. При `params.w = 1` каждый слой
сэмплируется по `uv * uv_scale`, умножается на свой tint, смешивается по splat
весам и нормализуется по их сумме. При `params.w = 0` работает прежняя
colour-only формула. Выход линейный: sRGB-цель кодирует его сама, HDR-путь
пишет в `Rgba16Float` и идёт через ACES.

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

- normal maps и PBR-каналов (roughness/AO/metalness) для terrain;
- IBL для terrain и перехода на общую PBR-формулу;
- SSAO-сэмплинга в шейдере (но post-SSAO затемняет terrain как часть HDR-кадра);
- GPU-куллинга, indirect draw, стриминга и асинхронной загрузки;
- растительности и воды;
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

Пока нет: IBL/PBR-освещения terrain, normal maps, растительности, воды,
анимации времени суток/погоды, объёмного тумана и общей shadow-карты с PBR.

## 6. Проверка

- `cargo test -p oncraft-wgpu-renderer`: unit-тесты (188 в lib) и
  интеграционные, включая layout'ы, LOD-план, бюджет, frustum, camera-relative
  математику, мип-цепи и id-кэш текстур, uniform/group-1 layout теней,
  `CsmFrame`-интеграцию и NOOP-конструирование shadow pipeline.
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

## 7. Следующий шаг

Terrain уже пишет и сэмплит собственные CSM-тени, но освещение остаётся
упрощённым. Следующий срез — провести terrain через общий PBR/IBL-путь:
сэмплировать существующий IBL (SH + prefiltered cubemap) и переиспользовать
PBR-освещение вместо отдельной модели. После этого — normal maps (нужен tangent
basis в вершинном формате) и только затем vegetation instancing на том же
chunk/LOD-потоке.
