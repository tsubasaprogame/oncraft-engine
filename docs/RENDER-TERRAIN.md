# GPU terrain: чанки, LOD и camera-relative метры

Дата: 2026-12-07. Статус: первый GPU-срез terrain реализован в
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
let frame = TerrainFrame::new(
    &terrain,
    [eye.x as f64, eye.y as f64, eye.z as f64],
    view_proj,                 // camera-relative
    LodCamera::new(eye),
)
.with_material(material)
.with_light(light)             // тот же DirectionalLight, что у PBR
.with_max_chunks(128);

renderer.render_with_terrain(&prepared, &view, &frame)?;
renderer.render_with_terrain_hdr(&prepared, &view, &frame, post)?;
renderer.render_with_pbr_and_terrain(&prepared, &view, &pbr, &frame)?;
renderer.render_with_pbr_and_terrain_hdr(&prepared, &view, &pbr, &frame, post)?;
```

- `TerrainMaterial`: четыре линейных splat-цвета (sand/grass/rock/snow),
  roughness, ambient multiplier, UV scale.
- `TerrainFrame`: terrain, camera origin, view-proj, LOD-камера, свет,
  материал, `max_lod`, `max_chunks`, optional `TerrainFrustum`.
- `empty()` отключает draws, не меняя кадр; `without_frustum()` отключает
  CPU-куллинг для тестов/отладки.
- `clear_terrain_cache()` нужен только при смене heightmap/конфигурации, не при
  движении камеры.

## 3. Граф проходов

```text
sky → scene → clouds → ships → terrain → shadow → pbr → overlay
sky → scene → clouds → ships → terrain → shadow → pbr → ssao → ssao-blur → bloom → tonemap → overlay
```

- `terrain` пишет color и depth, поэтому последующие проходы видят рельеф в
  depth-буфере.
- Дефолтный граф без terrain не содержит узла `terrain`; старые методы
  рендерера не меняются.
- Пустой `TerrainFrame` выбирает terrain-вариант графа, но не открывает pass;
  пиксели идентичны кадру без terrain.

## 4. LOD, куллинг и кэш

- Для каждого чанка: AABB-куллинг по шести плоскостям camera-relative
  view-proj, затем `Terrain::select_lod` с детерминированным гистерезисом.
- Кандидаты сортируются по расстоянию (ближние первыми), затем по `z`/`x`;
  бюджет `max_chunks` по умолчанию 128.
- GPU-меш кэшируется по `(chunk_x, chunk_z, lod)`. Смена LOD создаёт новый
  ключ и пересборку; движение камеры — нет.
- LRU-лимит 256 мешей; меши текущего кадра не вытесняются, превышение
  подчищается на следующем prepare.
- Вершина: 48 байт, 16-byte alignment: position/normal `vec3`, uv `vec2`,
  splat `vec4`. Translation — отдельный instance-буфер `vec4`, 16 байт на
  draw.

## 5. Шейдер и ограничения

`terrain.wgsl` использует splat-цвета, один directional light, ambient и
небольшой roughness-зависимый specular. Выход линейный: sRGB-цель кодирует его
сама, HDR-путь пишет в `Rgba16Float` и идёт через ACES.

Пока нет:

- splat/base-color текстур и normal maps;
- CSM-теней и IBL для terrain (terrain не пишет в shadow map и не сэмплит IBL);
- SSAO-сэмплинга в шейдере (но post-SSAO затемняет terrain как часть HDR-кадра);
- GPU-куллинга, indirect draw, стриминга и асинхронной загрузки;
- растительности и воды.

## 6. Проверка

- `cargo test -p oncraft-wgpu-renderer`: 175 unit-тестов и все интеграционные,
  включая layout'ы, LOD-план, бюджет, frustum и camera-relative математику.
- `terrain_gpu_probe` (Vulkan, `--ignored`):
  - terrain меняет 195 895 / 307 200 пикселей;
  - пустой terrain — 0 изменённых пикселей;
  - HDR: 307 200 / 307 200 непустых, 0 пересвеченных;
  - камеры на 0 и 15.9 км при одинаковом относительном виде — 0 отличий;
  - движение камеры на 40 м переиспользует кэш-меш (0 новых сборок) и меняет
    75 144 пикселя через instance translation;
  - дефолтный sRGB-путь после terrain/HDR побайтово идентичен.

## 7. Следующий шаг

Добавить material bind group с четырьмя splat-текстурами и splat-маской,
затем провести terrain через общий PBR/CSM-путь, чтобы он принимал тени и IBL.
После этого — vegetation instancing на том же chunk/LOD-потоке.
