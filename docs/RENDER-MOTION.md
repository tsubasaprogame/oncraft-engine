# Opt-in depth prepass and per-object motion vectors

Дата: 2026-12-09. Статус: реализовано в `wgpu-renderer`. Документ фиксирует
варианты prepass-пайплайнов, математику velocity, интеграцию с TAA, границы
покрытия и следующий шаг. Камера-only baseline и правила сброса истории —
[RENDER-TAA.md](RENDER-TAA.md), частицы — [RENDER-PARTICLES.md](RENDER-PARTICLES.md).

## 1. API

```rust
let prepass = FrameOptions::default().with_depth_prepass();
let motion = FrameOptions::default().with_taa().with_motion_vectors();
let both = FrameOptions::TAA
    .with_depth_prepass()
    .with_motion_vectors();
renderer.render_with_pbr_options(&frame, &view, &pbr, both)?;
```

- `FrameOptions.depth_prepass` и `FrameOptions.motion_vectors` по умолчанию
  `false`. `FrameOptions::default()` не добавляет узлов, не аллоцирует
  velocity-проход и оставляет байты кадра прежними.
- Диагностика: `WgpuRenderer::motion_vectors_pixels()`,
  `motion_vectors_target_size()`, `read_velocity_vectors()` (только
  offscreen/приёмка), `FrameTimings::motion_vectors_pixels`.
- Узлы `depth-prepass` и `velocity` попадают в `gpu_pass_ms`, когда доступны
  timestamp-маркеры.

## 2. Depth prepass

- Включается только `FrameOptions::depth_prepass`; существующие `render*`
  сигнатуры не меняются.
- Узел `depth-prepass` вставляется после `shadow` и перед `pbr`, читает и
  пишет общий `depth` (external), поэтому использует уже загруженную глубину
  неба/сцены/terrain. Узел отсутствует в дефолтном плане; при включённом
  флаге, но пустом `PbrFrame`, dispatch не открывает pass.
- PBR-пайплайн получает два дополнительных варианта цвета для sRGB и HDR:
  `depth_compare = Equal`, `depth_write_enabled = false`. Прежние варианты
  (`LessEqual`, запись глубины) остаются дефолтными.
- Отдельный depth-only пайплайн использует тот же `vs_main`, тот же instance
  layout и entry `fs_depth`. Цветовых attachment-ов нет; глубина пишется
  `LessEqual` после `Load`.
- Alpha-tested материалы: `Material::with_alpha_cutoff(c)` пакует порог в
  свободный `params.w` (`0` — прежний opaque-путь). И `fs_main`, и `fs_depth`
  делают `discard` по одному и тому же порогу, поэтому силуэты совпадают.
- GPU-skinned draws используют собственный depth-only пайплайн
  (`skinning.wgsl::fs_depth`, тот же `vs_main` и instance layout). Когда
  `depth_prepass` включён и skinned-контент присутствует, узел
  `depth-prepass` кодирует PBR depth, затем skinned depth в тот же
  `depth`-attachment; skinned цветовой проход переключается на
  `Equal`/no-write варианты. Порядок и альфа-тест совпадают с цветом.
- Прозрачные/additive draw не входят в prepass: PBR-пайплайн opaque, частицы
  в prepass не участвуют.
- Порядок сравнения depth `Equal` точен: оба прохода используют идентичные
  матрицы и вершинный шейдер, поэтому prepass не меняет цвет/глубину
  фиксированной PBR-сцены (проверено 0 отличий на 307 200 пикселях).

## 3. Motion vectors

### Что пишется

- Отдельный `velocity` узел идёт после `pbr` и до `taa`. Он рисует только
  PBR-инстансы (`PbrMesh::Cube`/`Sphere`), тестируя глубину `Equal` без записи:
  вектор пишет только тот фрагмент, который выиграл цветовой depth test.
- Цель — `Rgba16Float`:
  - `rg` — `prev_uv - cur_uv` в UV-единицах;
  - `b` — валидность (`1` — есть объектный вектор, `0` — нет);
  - `a` — резерв.
- Узел всегда очищает цель (`LoadOp::Clear`), даже если PBR-кадр пуст: TAA не
  должен читать устаревший вектор. При выключенном флаге узла нет вовсе.
- Счётчик `motion_vectors_pixels` = `width * height` для кадра с узлом.

### Математика

Для каждого PBR-инстанса хранится предыдущая render-space модель
(`prev_cube_models`/`prev_sphere_models`, порядок загрузки внутри mesh-батча).
Вершинный шейдер `velocity.wgsl` считает:

```text
cur_clip  = current_jittered_view_proj  * current_model  * position
prev_clip = previous_jittered_view_proj * previous_model * position
uv(clip)  = vec2(ndc.x * 0.5 + 0.5, 0.5 - ndc.y * 0.5)
velocity  = uv(prev_clip) - uv(cur_clip)
```

Обе матрицы — те же jittered-матрицы, что использует TAA, поэтому
`uv + velocity` попадает ровно в пиксель, который был отрендерен в прошлом
кадре (включая прошлый jitter). При `w <= 0`, нефинитном результате или
alpha-test `discard` пишется `(0, 0, 0, 0)`.

Порядок draw внутри mesh-батча должен быть стабильным между кадрами: история
хранится по индексу инстанса, а не по пользовательскому id.

### Skinned-меши

`SkinnedDraw` несёт стабильный `id` (native-конвертер берёт
`RenderSkinnedEntity.id`). `SkinningRenderer` держит предыдущий кадр в
`BTreeMap<String, …>`: модель и полную bone palette для каждого id.

Шейдер `skinning_velocity.wgsl` деформирует вершину обеими позами:

```text
cur_local  = skin(current_palette,  position)
prev_local = skin(previous_palette, position)
cur_clip   = current_jittered_view_proj  * (current_model  * cur_local)
prev_clip  = previous_jittered_view_proj * (previous_model * prev_local)
velocity   = uv(prev_clip) - uv(cur_clip)
```

Поэтому корректно покрыты три случая: движение только модели, только палитры
(анимация скелета при неподвижном объекте) и их комбинация. Модели и
view-projection — camera-relative render-space, как у PBR; палитры содержат
только позу.

- Первое появление id, отсутствие id в прошлом кадре и смена mesh/длины
  палитры дают `previous = current`, то есть валидный нулевой object-vector.
- Дубликаты id в одном кадре разрешены: все вхождения текущего кадра берут
  одну и ту же запись прошлого кадра, а в кэш следующего кадра попадает
  последнее по порядку входа вхождение. Итерация кэша — по `BTreeMap`,
  поэтому диагностика детерминирована.
- Пустой skinned-кадр очищает историю, как PBR очищает `prev_*_models`.
- History buffer и velocity pipeline создаются только на первом непустом
  кадре с `motion_vectors`; при отсутствии skinned-контента новых ресурсов
  нет.

Skinned velocity пишется в тот же `velocity`-узел и ту же цель, что PBR. В
одном render pass сначала кодируются PBR-инстансы, затем skinned; PBR
пишет `prev_uv - cur_uv` в UV-единицах, skinned использует ту же формулу и
тот же `Equal` depth test. Новых full-screen целей нет. Skinned depth
prepass пишется в общий `depth` после PBR depth; цветовой skinned-проход
использует `Equal`/no-write.

### TAA

- `TaaFrameInput::motion_vectors` пишется в `TaaUniform.size.z`.
- Если `size.z > 0.5`, шейдер грузит velocity текущего пикселя. Валидный
  (`b > 0.5`) конечный вектор с разумной величиной даёт
  `previous_uv = uv + velocity`. Валидный нулевой вектор разрешён (объект не
  двигался на экране).
- Иначе используется прежний camera-only путь (inverse current matrix,
  `eye_delta`, previous matrix).
- Для object-пути depth-reject сравнивает сохранённую линейную глубину с
  текущей (движущаяся поверхность может менять глубину); при расхождении
  история не применяется. Для camera-пути — с ожидаемой предыдущей глубиной.
- NaN/Inf/слишком большой вектор (`|v| >= 1e6` UV) отбрасывается; это
  зеркалит `taa::sanitize_velocity`, покрытый unit-тестом.
- История velocity не хранится: цель пересоздаётся при resize, а сброс TAA
  (первый кадр, resize, camera cut, rebase, `history_reset`, смена
  scene identity) по-прежнему обнуляет temporal-историю. Бит `motion_vectors`
  входит в `scene_key`, поэтому переключение опции сбрасывает историю.

## 4. Граф

```text
sRGB: sky → scene → clouds → ships → [terrain] → shadow → [depth-prepass]
      → pbr → [skinned] → [velocity] → [particles] → [taa] → [fxaa] → overlay

HDR:  ... → shadow → [depth-prepass] → pbr → [skinned] → [velocity]
      → [particles] → ssao → ssao-blur → bloom → tonemap → [taa] → [fxaa]
      → overlay
```

Квадратные скобки — opt-in. `depth-prepass` пишет PBR, затем skinned depth в
общий attachment. `velocity` читает `depth`, пишет `velocity`; в одном pass
сначала PBR, затем skinned. `taa` читает `velocity` только когда узел
присутствует. Дефолтные графы строятся той же функцией с обоими флагами
`false`, поэтому состав узлов прежний.

## 5. Проверка

- `cargo test -p oncraft-wgpu-renderer --lib`: layout'ы `VelocityInstance`,
  `SkinnedVelocityInstance`, alpha-cutoff в `params.w`, sanitizer
  NaN/zero/предела, история skinned motion (first frame, model-only,
  palette-only, duplicate/missing id, sorted cache).
- `cargo test -p oncraft-wgpu-renderer --test shader_validation`:
  `velocity.wgsl`, `skinning_velocity.wgsl` и `fs_depth` валидируются naga.
- NOOP: `skinning_noop` проверяет depth/velocity encode counters и отсутствие
  работы/ресурсов на пустом skinned-кадре; `pbr`, `taa` и FXAA-пути
  продолжают строиться на NOOP-адаптере.
- `motion_gpu_probe` (Vulkan, `--ignored`, serial,
  `RUST_MIN_STACK=33554432`):
  - дефолтные опции побайтово равны `render_with_pbr`;
  - depth prepass: 0 отличий цвета на 307 200 пикселях;
  - движущийся striped-ship: camera-only TAA против motion-vector TAA —
    stale-пиксели в области корабля 176 → 150, средняя luma-ошибка
    3.868 → 3.201 (17.3 %); GPU-вектор в центре куба совпадает с CPU-дельтой
    проекции в пределах 0.002 UV;
  - статичная сцена с валидным нулевым velocity стабильна;
  - пустой PBR-кадр (все векторы невалидны) даёт побайтово тот же результат,
    что camera-only TAA;
  - 16 км camera-relative rebase: кадры на двух origin совпадают;
  - HDR non-black/blown-out сохраняются;
  - `gpu_pass_ms` содержит `depth-prepass` и `velocity`;
  - resize пересоздаёт velocity-цель.
- `skinned_renderer_gpu_probe` (Vulkan, `--ignored`, `--nocapture`):
  - анимированный BAR: первый кадр даёт валидный нулевой object-vector,
    движение модели — ненулевые skinned velocity пиксели;
  - depth prepass активен (`skinned_depth_prepass_active`);
  - skinned velocity записан в общий target (`skinned_velocity_draw_count`).

## 6. Ограничения покрытия

- **PBR-инстансы и GPU-skinned draws** — писатели velocity. Движущиеся
  корабли в space-проходе (`ships`) и тела/облака остаются на camera-only
  репроекции и могут оставлять след ровно настолько, насколько их экранное
  движение отличается от камерного.
- **Terrain/vegetation** не пишут velocity: они статичны в render space, и
  camera-only путь для них точен. При движущейся листве/воде (wind/water
  animation) след остаётся ограничен neighborhood clamp.
- **Particles** — camera-only (документировано в RENDER-PARTICLES.md): их
  billboard-движение не попадает в velocity-канал.
- PBR-история хранится по индексу mesh-батча; skinned-история — по
  стабильному `SkinnedDraw::id`. Для PBR перестановка draw между кадрами даст
  неверный вектор; для skinned перестановка безопасна, но дубликаты id
  делят одну запись (см. выше).
- Camera-relative rebase меняет модель/палитру в render-space. TAA сбрасывает
  историю на rebase (floating-origin change), как и раньше; velocity-история
  отдельно origin не корректирует.
- Prepass покрывает PBR и skinned. Terrain/vegetation prepass не включён:
  их depth уже пишется своими проходами, а цветовые пайплайны остаются
  `LessEqual`.

## 7. Следующий шаг

Распространить velocity на terrain/vegetation/particles (instance id или
motion-канал в их uniform-ах) и использовать depth prepass для GPU culling /
clustered или deferred lighting. Ближайший независимый шаг — GPU culling:
prepass depth уже даёт иерархию окклюзии без изменения дефолтного кадра.
