# Scene Preview (headless renderer)

`oncraft-scene-preview` — отдельный headless-бинарник, который рисует
SceneDocument v1 в PNG для live viewport редактора. Он только читает сцену:
игровое состояние, протокол, editor shell и save/replay не меняются.

Код: `render-client-rs/crates/scene-preview`. Рендер идёт через существующий
`oncraft-wgpu-renderer` (`WgpuRenderer::new_headless`), без окна и без
`wgpu::Surface`.

## 1. CLI

```text
oncraft-scene-preview --scene <path|-> --out <png> --width <u32> --height <u32> \
  [--camera <x>,<y>,<z>,<yawDeg>,<pitchDeg>]
```

- `--scene -` читает JSON из stdin, иначе из указанного файла.
- `--camera` необязателен. Без него используется детерминированная overview-
  камера: она смотрит на `metadata.playerStartEntityId` (если сущность активна)
  или на центр маркеров, а дистанция зависит от разброса маркеров и размера
  terrain.
- Углы камеры в градусах. `yaw = 0` смотрит в `-Z`, `yaw = +90` — в `+X`;
  положительный `pitch` смотрит вверх. Допустимый `pitch` — `-90..=90`.
- `--width`/`--height` должны быть больше нуля. Верхний предел preview —
  16384 пикселя по каждой оси (больше — render error, а не usage error).
- При успехе создаётся RGBA8 PNG по пути `--out`, код выхода `0`. Каталог
  вывода создаётся при необходимости, файл пишется через временный sibling и
  rename; временный файл удаляется при ошибке.

## 2. Коды выхода

| Код | Значение |
|---|---|
| `0` | PNG записан |
| `2` | usage error: неизвестный/неполный флаг, `--width/--height = 0`, невалидный `--camera` |
| `3` | сцена не прочитана, не разобрана или не прошла валидацию SceneDocument |
| `4` | ошибка рендера, отсутствие wgpu-адаптера, readback, кодирование PNG или запись вывода |

Диагностика — одна или несколько строк в stderr с префиксом
`oncraft-scene-preview:`. Бинарник не паникует на malformed JSON: ошибки
парсинга/версии/структуры возвращают `3`.

## 3. Поддерживаемый subset SceneDocument v1

Парсер понимает camelCase-поля формата из [SCENE_FORMAT.md](SCENE_FORMAT.md),
игнорирует неизвестные поля и проверяет: версию, непустые id, дубли id,
наличие родителя, циклы, `metadata.playerStartEntityId`, конечность transform и
property-значений.

### Сущности и transform

- Плоский список `entities`; `parentId` задаёт иерархию, `order` на рендер не
  влияет.
- Мировые матрицы собираются от корня к листу (`T * R * S`, rotation в
  градусах XYZ). Дочерние transform-ы наследуют родительские.
- `active = false` не рисуется. Для неактивной не-root сущности в stderr
  выводится note.
- Контейнеры (сущности, у которых есть дети) не получают маркер.
- Для каждой активной не-root leaf-сущности без environment-компонента
  рисуется PBR-маркер: куб для обычной сущности, сфера для сущности с
  неизвестным компонентом. Цвет детерминированно выводится из id сущности и
  вида компонента; размер зависит от разброса сцены.
- Неизвестный компонент не подменяется игровым поведением: в stderr выводится
  note, сущность получает маркер.

### Lighting

| Поле | Куда попадает |
|---|---|
| `sunDirection` | `DirectionalLight` и `AtmosphereSettings` |
| `sunColor` | цвет направленного света и atmosphere |
| `sunIntensity` | интенсивность света и atmosphere |
| `sunDiskSize` | диск солнца в atmosphere |
| `cascadeCount` | `CsmSettings` terrain-теней (`1..=4`) |
| `shadowResolution` | `CsmSettings::resolution` |
| `shadowSplitLambda` | `CsmSettings::lambda` |
| `shadowDepthBias` | `CsmSettings::depth_bias` |
| `shadowStrength` | `CsmSettings::shadow_strength` |
| `exposure` | `HdrPostSettings::exposure` |

### Sky / atmosphere

| Поле | Куда попадает |
|---|---|
| `skyIntensity` | `AtmosphereSettings::sky_intensity` |
| `zenithColor` / `horizonColor` / `groundColor` | цвета atmosphere |
| `fogColor` / `fogDensity` / `fogHeightFalloff` | туман atmosphere и terrain |
| `sunDiskSize` | диск солнца |
| `starIntensity` / `seed` | не поддерживаются atmosphere-небом: в stderr note, звёзды пропускаются |

Если компонента `sky` нет, используется нейтральное Earth-like atmosphere,
чтобы получить валидный фон, а не звёздный космос.

### Terrain

| Поле | Куда попадает |
|---|---|
| `worldSizeMeters` | `TerrainConfig::world_size_meters` |
| `chunksX` / `chunksZ` | `TerrainConfig::chunks_x/chunks_z` |
| `heightScaleMeters` | `TerrainConfig::height_scale` |
| `maxLodLevels` | `TerrainConfig::max_lod_levels` |
| `baseSegments` | `TerrainConfig::base_segments` |
| `lodHysteresis` | `TerrainConfig::lod_hysteresis` |
| `skirtDepthMeters` | `TerrainConfig::skirt_depth_meters` |
| `lodScreenErrorPixels` | принимается, но preview использует штатные LOD-дистанции движка |

SceneDocument v1 не содержит heightmap-сэмплов. Поэтому для объявленного
terrain строится детерминированный многочастотный preview-рельеф в диапазоне
`0..~0.145 * heightScaleMeters`; это честно помеченная preview-геометрия, а не
игровой ландшафт. Terrain-сущность с ненулевым translation не сдвигает
preview-мир: выводится note.

Splat-полей в SceneDocument v1 нет; используется нейтральная preview-палитра
`TerrainMaterial`, а не сценарные цвета. Если terrain не объявлен, рисуется
нейтральная плоская земля.

### Water

| Поле | Куда попадает |
|---|---|
| `enabled` | `WaterSettings::enabled`; явный `false` отключает воду |
| `waterLevel` | абсолютный `WaterSettings::water_level`; без него берётся Y-transform сущности |
| `waveAmplitude` / `waveFrequency` | параметры волн |
| `opacity` | прозрачность воды |
| transform scale | масштаб preview-плоскости |

Радиус плотной части воды — `0.15 * worldSize * scale`, внешний —
`0.5 * worldSize * scale` (clamp по лимитам рендерера). При отсутствии terrain
берётся нейтральный размер 4096 м.

### Vegetation

Компонент `vegetation` пока не представлен: в stderr выводится note, компонент
пропускается. Это лучше, чем молча рисовать не соответствующие сцене кусты.

## 4. Путь рендера

1. JSON → `SceneDocument` → `ValidatedScene` (мир-матрицы, проверки).
2. `PreviewPlan` — environment-настройки, маркеры, overview-цель.
3. `CameraFrame::from_look_at` (FOV 60°, near 0.5 м, far 50 км) и
   `ViewDescription::with_camera_frame`.
4. `TerrainFrame::from_camera_frame` + `AtmosphereSettings` + `WaterSettings` +
   `CsmSettings`; `PbrFrame` с маркерами.
5. `WgpuRenderer::new_headless` (Auto → Vulkan → D3D12 → GL), один кадр
   `render_with_pbr_and_terrain_hdr`.
6. `read_offscreen_rgba`; строки уже идут сверху вниз, дополнительный flip не
   нужен. Пиксели кодируются PNG через workspace-зависимость `png`.

Время кадра фиксировано (`elapsed_seconds = 0`), поэтому два запуска с одной
камерой дают одинаковые пиксели на одном адаптере.

## 5. Проверки

```bash
cd render-client-rs
cargo test -p oncraft-scene-preview
cargo fmt -p oncraft-scene-preview -- --check
cargo clippy -p oncraft-scene-preview --all-targets --no-deps -- -D warnings
```

GPU-тесты используют реальный `editor/src/main/resources/scenes/verdant-basin.scene.json`
и пропускаются с сообщением, если headless wgpu-адаптер недоступен. Проверяются:

- размеры PNG и декодирование;
- доля не-чёрных пикселей;
- побайтовая детерминированность двух прогонов с одной камерой;
- `--scene -` (stdin) для сцены только с lighting/sky;
- пустая сцена пишет валидный PNG;
- изменение пикселей от PBR-маркера сущности;
- коды `2`/`3` для usage, malformed JSON, future version и структурных ошибок.

## 6. Ограничения

- Это editor preview, а не игра: нет gameplay, физики, AI, анимации,
  скриптов, аудио, навигации и сетевого протокола.
- Рендерится ровно один кадр в момент времени `0`; camera-only, без ввода и
  интерактивности.
- Нет импорта моделей/текстур сцены, prefab-ов и asset-ссылок: маркеры —
  процедурные PBR-примитивы.
- Нет heightmap, splat-слоёв, vegetation, звёздного неба и воды с
  screen-space reflections за пределами штатных настроек рендерера.
- Неизвестные компоненты и неподдерживаемые поля честно логируются, но не
  эмулируются.
- PNG пишется целиком после readback; для live viewport нужен отдельный
  протокол/общая текстура, а не запуск процесса на каждый кадр.

## 7. Следующий шаг

Real-time preview protocol между редактором и render-клиентом (или embedding
`WgpuRenderer` в editor process) с обменом camera/SceneDocument-дельт и общим
GPU-таргетом. Текущий бинарник остаётся эталоном одного кадра для скриншотов,
acceptance-тестов и отладки композиции.
