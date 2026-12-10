# Opt-in temporal anti-aliasing (camera-only)

Дата: 2026-12-09. Статус: реализовано в `wgpu-renderer`. Документ фиксирует
математику jitter/reprojection, порядок графа, правила сброса истории, границы
и следующий шаг. Общий план — [RENDER-HIGH-END-PLAN.md](RENDER-HIGH-END-PLAN.md),
соседние post-проходы — [RENDER-POST.md](RENDER-POST.md).

## 1. Включение и API

```rust
let options = FrameOptions::default().with_taa();
renderer.render_with_pbr_options(&frame, &view, &pbr, options)?;
// TAA и FXAA вместе: TAA выполняется первой, FXAA читает её результат.
let both = FrameOptions::default().with_taa().with_fxaa();
```

- `FrameOptions.taa` по умолчанию `false`; `FrameOptions::default()` не
  добавляет узел, не пишет историю и оставляет байты прежними.
- Все существующие `render*` сигнатуры не меняются. TAA включается только
  через `render_*_options`.
- `taa_format_supported` принимает 8-битные LDR-форматы (`Rgba8Unorm(Srgb)`,
  `Bgra8Unorm(Srgb)`). Для остальных форматов (включая `Rgba16Float`)
  `TaaRenderer` не создаётся, opt-in игнорируется, `taa_pixels = 0`, паники нет.
- Диагностика: `WgpuRenderer::taa_supported`, `taa_pixels`, `taa_jitter`,
  `taa_history_size`, `taa_history_resets`; `FrameTimings::taa_pixels`.
  Узел `taa` попадает в `gpu_pass_ms`, когда доступны timestamp-маркеры.

## 2. Порядок графа

```text
sRGB: sky → scene → clouds → ships → [terrain] → shadow → pbr → [particles]
          → [taa] → [fxaa] → overlay

HDR:  sky → scene → clouds → ships → [terrain] → shadow → pbr → [particles]
          → ssao → ssao-blur → bloom → tonemap → [taa] → [fxaa] → overlay
```

- TAA стоит **после tonemap** в HDR-графе и **после последнего sRGB-писателя**
  (PBR/particles) в sRGB-графе, всегда до FXAA/overlay.
- При одновременном TAA+FXAA: `taa` пишет `taa-color` (ping-pong history), а
  `fxaa` читает `taa-color` и пишет `frame-color`. Без FXAA TAA пишет
  `frame-color` напрямую третьим color attachment. Overlay рисуется последним
  и не сглаживается.
- Дефолтные графы не содержат ни `taa`, ни `taa-color`; они строятся той же
  функцией, но с `taa = false`, поэтому набор узлов и пиксели прежние.

### Почему LDR после tonemap, а не HDR до bloom

Существующие `ssao-blur`, `bloom` и `tonemap` привязаны к единственной
текстуре `hdr-color`. TAA до bloom либо сэмплировала бы attachment, в который
пишет, либо требовала бы перепривязки всей post-цепочки к ping-pong HDR-цели
и полнокадрового HDR-copy. LDR-слот уже существует для FXAA, не меняет HDR
арифметику, а история получает ту же 8-битную кодировку, что видит дисплей.
Цена: антиалиасинг хайлайтов клампится в LDR.

## 3. Jitter

- Подвыборочный сдвиг — Halton `(2, 3)` по номеру TAA-кадра, очищается при
  сбросе истории: `jitter = (halton(i, 2) - 0.5, halton(i, 3) - 0.5)` пикселей.
- Jitter применяется ко всем 3D-матрицам кадра: scene/sky/clouds/bodies/ships
  (общий `SceneUniform`), PBR, terrain, vegetation, water, particles,
  atmosphere fog/sky. Overlay/HUD и CPU-видимые матрицы (`build_body_labels`,
  `build_overlay`, `view.current`) остаются точными и неджиттеренными.
- Клип-сдвиг: `J = translate(2*jx/width, -2*jy/height, 0)`, затем
  `view_proj' = J * view_proj`. Это добавляет `delta * w` к clip x/y, то есть
  ровно `delta` в NDC; `y` инвертирован, потому что jitter задан в
  framebuffer-координатах (вниз), а NDC растёт вверх. Глубина не меняется.
- Jitter не трогает LOD, frustum culling и CSM: они считаются по
  неджиттеренной `TerrainFrame`/камере, поэтому выбор чанков и теней стабилен.

## 4. Reprojection и resolve

Для каждого пикселя:

1. `depth = textureLoad(scene_depth, pixel)`.
2. Восстановление eye-relative точки:
   `rel = inverse(current_jittered_relative_view_proj) * (ndc, depth, 1)`.
3. Перенос в предыдущий кадр:
   `prev_world_relative = rel + (eye_current - eye_previous)`; это работает,
   потому что `rel = world - eye_current`, а предыдущая матрица ждёт
   `world - eye_previous`. Для `CameraFrame` берётся `frame.eye`
   (world/render-unit), а не `render_eye()` = 0, который нужен PBR/CSM.
4. `prev_clip = previous_jittered_relative_view_proj * prev_world_relative`,
   `prev_uv` из NDC. Предыдущая матрица **джиттеренная**, поэтому история
   читается из фактического прошлого пикселя, а не из идеального.
5. Depth-reject: линейная глубина истории (`R32Float`) сравнивается с
   ожидаемой глубиной восстановленной точки (`near*far / (far - z*(far-near))`,
   DirectX `0..1`). Допуск `0.02 * expected + 0.05`; расхождение — disocclusion,
   пиксель остаётся текущим.
6. Neighborhood clamp: 3×3 min/max по текущему LDR-цвету (RGB).
7. Blend: `mix(current, clamped_history, 0.9)`. Множитель стабильный;
   первый/сброшенный кадр использует `history_weight = 0`.

История — два ping-pong LDR color target и два `R32Float` depth-history target.
Resolve пишет следующий history-color и linear-depth в один проход (два color
attachment), затем меняет индексы; CPU-readback, RNG и таймеры не используются.

## 5. Правила сброса истории

История очищается, когда:

- первый кадр TAA;
- resize (размер history и depth пересоздаётся), смена формата цели;
- `ViewDescription::history_reset = true` (явный сигнал смены сцены);
- смена floating origin (`render_origin`);
- camera cut: перемещение eye > 500 м, `dot(forward_prev, forward_cur) < 0.98`
  (~11°), изменение FOV > 0.02 rad, изменение near/far > 1 %;
- смена scene identity: появление/исчезновение custom frame, terrain, PBR,
  HDR или FXAA (биты `scene_key`).

Сброс не стирает текстуры CPU-ом: resolve-кадр просто получает
`history_weight = 0` и записывает текущий цвет в новый history target.

## 6. Проверка

- `cargo test -p oncraft-wgpu-renderer`: unit-тесты Halton, границ jitter,
  camera-relative матрицы, cut-детекции и layout'а uniform; graph-тест
  `taa_graph_runs_after_the_ldr_writer_and_before_fxaa_overlay`.
- NOOP: `noop_renderer_runs_taa_alone_and_before_fxaa` валидирует оба pipeline
  (2 и 3 color attachment), bind groups, depth/R32Float цели и resize.
- `taa_gpu_probe` (Vulkan, `--ignored`, serial, `RUST_MIN_STACK=33554432`):
  - disabled path побайтово равен `render_with_pbr`;
  - 16 статичных TAA-кадров: non-black 307 200 → 307 200, black 0 → 0,
    средняя luma 42.8 → 42.9 (не чёрное, не размыто);
  - движущаяся камера (12 кадров): high-contrast edge pixels 1063 → 953,
    снижение 10.3 % (порог пробы ≥ 5 %);
  - движущаяся camera-relative сцена (PBR+terrain, 12 кадров): 1578 → 1375,
    reprojection следует `frame.eye`, а не render origin;
  - camera cut: 25/307 200 stale-пикселей, Δluma 0.00; resize/rebase/
    `history_reset` увеличивают `taa_history_resets`;
  - 16 км camera-relative PBR+terrain: non-black 307 200, black 0; кадры на
    двух origins побайтово совпадают;
  - HDR: non-black 307 200 → 307 200, blown-out 13 → 5, black 0 → 0;
  - TAA+FXAA: оба счётчика `width*height`;
  - `gpu_pass_ms["taa"]` присутствует (пример: 0.017 ms);
  - отклонённый zero-size resize не ломает следующий кадр.

## 7. Ограничения (ghosting)

- **Per-object motion vectors — opt-in.** Их можно включить через
  `FrameOptions::motion_vectors`; PBR-инстансы и GPU-skinned draws пишут
  velocity в одну цель и один проход, и TAA читает
  `previous_uv = uv + velocity`. Это убирает след движущихся ships/props и
  анимированных скелетных мешей (model-only и palette-only движение).
  Без флага TAA остаётся camera-only, и движущиеся объекты оставляют след
  ровно настолько, насколько их экранное движение отличается от камерного.
  Terrain, vegetation, particles и space-проход `ships` пока не пишут
  velocity и всегда используют camera-only fallback. Детали —
  [RENDER-MOTION.md](RENDER-MOTION.md).
- Нет G-буфера/normal-канала, поэтому object-путь не различает disocclusion
  по нормали; depth-reject сравнивает текущую линейную глубину.
- История в LDR (после tonemap): хайлайты клампятся, HDR-диапазон не
  накапливается. SSAO/bloom остаются без temporal-стабилизации.
- Jitter — до 1 пикселя peak-to-peak; при очень высокочастотной геометрии
  сходимость занимает несколько кадров (`history_weight = 0.9`).
- Полукадровые/асинхронные варианты, motion blur и DFSR не реализованы.

## 8. Следующий шаг

Расширить velocity-канал на terrain/vegetation/particles и использовать
depth prepass для GPU culling/clustered lighting. Skinned-меши уже покрыты
обоими каналами. После этого TAA можно поднять в HDR-срез до bloom, если
перепривязать post-цепочку на ping-pong HDR-цель. Реализованный
prepass/velocity описан в [RENDER-MOTION.md](RENDER-MOTION.md).
