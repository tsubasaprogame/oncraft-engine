# High-end рендер: PBR, тени, terrain, стриминг

Дата: 2026-12-07. Статус: план второй волны. Связанные документы:
[ENGINE-PROGRAM.md](ENGINE-PROGRAM.md), [ENGINE-REFERENCE-BEVY-GODOT.md](ENGINE-REFERENCE-BEVY-GODOT.md).

## 1. Цель

Довести Rust/wgpu-рендер до уровня, на котором он несёт:

- **Crysis-подобную сцену**: 16×16 км terrain, плотная растительность, PBR,
  каскадные тени, HDR/post, вода, LOD и стриминг.
- **FlatOut 2**: трасса, машины, обломки, частицы, быстрая подгрузка.
- **Morrowind**: большая карта, NPC, интерьеры, погода/время.
- **Battlefield**: 64 игрока, техника, разрушения, много динамики.
- **Space Rangers**: 2D-слой, спрайты, плотный UI.

## 2. Что уже будет после первой волны

- `render_graph` — узлы, ресурсы, зависимости, топопорядок.
- `sprite_batch` — 2D-слой.
- `engine-core` — плагины/фазы.
- `asset-pipeline` — импорт/кэш/watcher.
- `render-schema` — единая схема контракта (прототип).
- Существующие проходы: sky, bodies, ships, overlay; Earth/clouds; HUD.

Чего нет: PBR-материалов, теней, HDR/post, terrain, растительности, воды,
скелетной анимации, стриминга, GPU-culling, профайлера.

## 3. Архитектура рендера

```text
Kotlin domain
   │ render contract (binary v2)
   ▼
Rust client-core: extraction → render world
   │
   ▼
wgpu-renderer: RenderGraph
   ├─ shadow (CSM)        ├─ depth prepass
   ├─ opaque PBR          ├─ transparent
   ├─ water               ├─ vegetation
   ├─ particles/decals    ├─ 2D sprites/UI
   └─ post: SSAO → bloom → tonemap → TAA/FXAA
```

Правила:

- Домен не знает о GPU; render world — единственное место материалов/мешей.
- Проходы не зависят друг от друга напрямую: только через ресурсы графа.
- Качество — `ResolvedQualityProfile` (Low/Medium/High/Ultra), а не флаги по коду.
- Каждый проход имеет GPU-таймер и описание стоимости.
- Headless-режим обязателен: CI рендерит кадры без окна.

## 4. Материалы и свет

- PBR metallic/roughness: baseColor (sRGB), metallic, roughness, normal, AO,
  emissive; BC7/BC6H, KTX2.
- Аналитические источники: directional (солнце), point, spot; лимиты на сцену.
- IBL: irradiance + specular prefilter; сначала аналитический ambient, затем
  cubemap probes.
- Тени: 4 каскада CSM, PCF/PCSS, contact shadows; стабильные каскады при
  движении камеры.
- HDR: `Rgba16Float`, ACES tonemap, bloom, SSAO, FXAA/TAA; motion blur — опция.
- Прозрачность: OIT или сортировка; вода — отдельный проход.

## 5. Мир

- **Terrain**: heightmap + splat maps (4–8 слоёв), LOD-кольца, нормали из
  heightmap, displacement на близких LOD; 16×16 км.
- **Растительность**: instanced grass/trees, wind, imposter LOD; 50k–200k
  инстансов; GPU culling.
- **Вода**: planar reflection/refraction, normal map, foam, depth fade; реки/моря.
- **Небо**: layered sky + time-of-day; туман/volumetric fog.
- **Пропсы**: instancing, LOD, decals, destruction debris.
- **GPU culling**: vegetation использует opt-in compute compact + indirect.
  PBR cube/sphere-батчи (BOX/SPHERE/CAPSULE сущности) получили тот же
  opt-in путь (`PbrFrame::with_gpu_culling` + `frustum_culling`); шейдер
  повторяет CPU AABB-тест, shadow casters остаются на per-cascade CPU-пути,
  motion vectors временно требуют CPU-путь. По умолчанию CPU-путь байт-совместим.
- **Интерьеры**: portals и Hi-Z occlusion culling. Hi-Z реализован opt-in для
  vegetation GPU cull (`VegetationSettings::occlusion_culling`) и PBR
  cube/sphere-батчей (`PbrFrame::with_occlusion_culling`): previous-frame
  depth pyramid, консервативный max-тест, отдельные счётчики и depth bias.
  Opt-in `occlusion_reprojection` позволяет двигающейся камере использовать
  reprojected previous depth; без него — fallback на frustum-only при
  изменении камеры. Portals — отдельный следующий шаг.

## 6. Масштаб

- Frustum culling на CPU + GPU; Hi-Z occlusion — после базового LOD.
- GPU-driven indirect draw для инстансов; meshlets — только если измерения
  докажут пользу.
- Резидентность: textures/meshes streaming по бюджету VRAM; async upload.
- LOD: distance + screen-size; гистерезис; импостеры для дальних деревьев.
- Анимация: skeletal (до 4 влияний), morph targets; корутины/задачи — в ядре.

## 7. 2D-слой

- Sprite batch с атласом, Y-сортировкой, слоями, UI-панелями.
- Текст/UI — отдельный слой; Space Rangers-подобный плотный HUD.
- 2D и 3D в одном кадре: 2D поверх 3D, без отдельного окна.

## 8. Приёмочные сцены и бюджеты

| Сцена | Состав | Бюджет 1080p |
|---|---|---|
| Crysis-like | 16 км terrain, 100k vegetation, 500 props, 4 CSM, post | 60 FPS, p95 ≤ 20 мс, ≤ 10 ГБ VRAM |
| FlatOut-like | 8 км трасса, 12 машин, 2k обломков, частицы | 60 FPS, без фризов > 50 мс |
| Morrowind-like | 16 км, 500 NPC, интерьеры, погода | 60 FPS, ≤ 5 с загрузка |
| Battlefield-like | 64 игрока, 32 техники, 1k динамики | 60 FPS в бою |
| Space Rangers-like | 10k спрайтов, UI, текст | 60 FPS, 1 draw call на атлас |

Измерения: `tools/render_scenes/*.json` + Rust benchmark + отчёт с GPU/CPU
временем, памятью, количеством draw calls и пиковыми кадрами. Абсолютный FPS —
не CI-тест; CI проверяет операции, бюджеты и отсутствие регрессий.

## 9. Порядок работ

1. **Render graph + PBR baseline** (2–3 нед): материалы, directional light,
   HDR, tonemap, один тестовый меш/материал.
2. **CSM + SSAO + bloom** (2 нед): тени, post, quality presets.
3. **Terrain + vegetation + water** (3–4 нед): 16 км, LOD, импостеры, вода.
4. **Streaming + culling + LOD** (3 нед): residency, GPU culling, async upload.
5. **Animation + particles + decals** (3 нед): скелет, морфы, VFX.
6. **Sprite/UI слой** (2 нед): атлас, батчи, текст.
7. **Профайлер + golden frames** (2 нед): GPU-таймеры, отчёты, CI.

## 10. Не делать

- Свой RHI/транспайлер шейдеров; только WGSL + wgpu.
- Mesh shaders/RT как обязательную базу; только opt-in после измерений.
- Отдельный рендер под каждую игру; один общий рендер + quality tiers.
- PBR «на глаз» без цветового пайплайна: sRGB→linear один раз, HDR, ACES.
- Стриминг до работающего terrain/LOD: сначала бюджеты, потом residency.
- Обещать 60 FPS на «любой» сцене без фиксированного состава и замеров.
