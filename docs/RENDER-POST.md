# HDR post chain: SSAO, bloom и opt-in FXAA

Дата: 2026-12-08. Статус: реализовано в `wgpu-renderer`. Документ фиксирует
метод, параметры и границы; общий план — [RENDER-HIGH-END-PLAN.md](RENDER-HIGH-END-PLAN.md).

## 1. Порядок проходов

```text
sRGB: sky → scene → clouds → ships → [terrain] → pbr → [fxaa] → overlay
HDR:  sky → scene → clouds → ships → [terrain] → pbr
          → ssao → ssao-blur → bloom → tonemap → [fxaa] → overlay
```

- Всё до `tonemap` работает в линейном `Rgba16Float` (`hdr-color`).
- `fxaa` — opt-in узел на финальном LDR/tonemapped изображении. Он стоит
  после `tonemap` в HDR-графе и после последнего 3D-прохода в sRGB-графе,
  всегда до `overlay`.
- `overlay`/HUD рисуются после FXAA на финальной sRGB-цели: текст и
  city-background не сглаживаются и не тонизируются.
- Дефолтный sRGB-граф не содержит ни `ssao`, ни `bloom`, ни `fxaa`; его
  пиксели не меняются.
- `enabled = false` у стадии пропускает её проходы, не перестраивая граф.
  `FrameOptions::default()` не добавляет `fxaa` в план вообще: при
  выключенном FXAA лишний pass не кодируется.

## 2. SSAO

- Полуразрешение (`ceil(width/2)`, `ceil(height/2)`), `R8Unorm`.
- Восстановление view-space позиций из `Depth32Float` по `inverse(projection)`;
  нормаль — из соседних восстановленных позиций (right/up).
- Детерминированный hemisphere-kernel из 24 точек; поворот на 4×4 noise-текстурой.
- Range-check по view-space z, depth bias, intensity и power.
- Раздельный 5-tap Gaussian blur (horizontal, vertical), затем multiply-composite
  в `hdr-color` (`dst * src`).
- Параметры по умолчанию: radius `0.6`, bias `0.02`, intensity `1.0`, power `1.5`.
- Bias адаптивный: `max(bias, max(0, view_depth - 50) * 0.004)`. Ближняя
  геометрия сохраняет полный AO, а на километровых расстояниях bias растёт
  вместе с ошибкой восстановления глубины.
- SSAO использует `terrain.view_proj`, если в кадре есть terrain: depth-буфер
  рельефа записан именно этой проекцией. Без terrain берётся проекция сцены.
- Небо не темнеет: при depth `1.0` AO равен `1.0`; проверено GPU-пробой
  (0 изменённых пикселей на пустом кадре).

Ограничение: AO умножается на **весь** HDR-цвет, а не только на ambient/IBL.
Отделить ambient без дополнительного radiance-буфера нельзя, поэтому прямые
блики и emissive тоже затеняются. Нормаль из depth не учитывает normal maps и
тонкие двусторонние поверхности. Для плоского terrain `ssao_flat_probe`
требует 0 пикселей с разницей >6 и среднюю разницу <1.0; текущий результат —
0 и 0.269.

## 3. Bloom

- Порог с soft knee, 5 mip-уровней `Rgba16Float`; mip 0 — половина кадра,
  каждый следующий в 2 раза меньше (до 1×1).
- Threshold → downsample 4-tap box → upsample 9-tap tent с additive blending →
  additive composite в `hdr-color`.
- Параметры по умолчанию: threshold `1.0`, soft_knee `0.5`, intensity `0.12`.
- Пустой небесный кадр не меняется: значения неба ниже порога; проверено пробой
  (0 изменённых пикселей).

## 4. FXAA (opt-in)

- Включение — только на кадр: `FrameOptions { fxaa: true }` или
  `FrameOptions::default().with_fxaa()`. Дефолт `false`; все существующие
  `render*` методы передают `FrameOptions::default()` и сохраняют прежние
  подписи, графы и пиксели.
- Новые методы: `render_with_options`, `render_with_pbr_options`,
  `render_with_terrain_options`, `render_with_pbr_and_terrain_options`,
  `render_with_pbr_hdr_options`, `render_with_terrain_hdr_options`,
  `render_with_pbr_and_terrain_hdr_options`; HUD-варианты —
  `render_with_presentation_options`,
  `render_with_presentation_and_pbr_options`,
  `render_with_presentation_and_pbr_and_skinned_options`,
  `render_with_presentation_and_pbr_and_skinned_and_overlay_options` и
  `render_with_presentation_and_pbr_hdr_options`. Оконный native-клиент
  включает FXAA по умолчанию; `--no-fxaa` возвращает путь без сглаживания.
- `fxaa` — отдельный узел графа с одним fullscreen triangle. Он читает
  `ldr-color` (offscreen текстура формата кадра) и пишет `frame-color`.
  В sRGB-варианте 3D-проходы пишут `ldr-color` напрямую; в HDR-варианте туда
  пишет `tonemap`. Поэтому pass никогда не сэмплирует attachment, в который
  пишет, и не требует `COPY_SRC` у surface.
- FXAA работает **только по LDR/tonemapped изображению** и не читает
  `hdr-color`: HDR-буферы, SSAO, bloom и их арифметика не меняются.
- Формат: `fxaa_format_supported` принимает `Rgba8Unorm(Srgb)` и
  `Bgra8Unorm(Srgb)`. Для остальных форматов (включая `Rgba16Float`)
  `FxaaRenderer` не создаётся, `WgpuRenderer::fxaa_supported()` возвращает
  `false`, opt-in игнорируется, `fxaa_pixels = 0`; паники нет.
- Shader-вариант — компактный FXAA 3.11-style quality preset: 5-tap luma
  cross с early-out, 8-соседние luma-градиенты, directional 4-tap resolve и
  clamp по локальному luma-диапазону (`rgbA`/`rgbB`). Luma для детекции
  считается после перцептивного `1/2.2`-кодирования, потому что sRGB-сэмплер
  возвращает линейные значения; смешивание остаётся линейным, а финальная
  sRGB-цель кодирует один раз.
- `FxaaTarget` повторяет размер и формат кадра, пересоздаётся при resize,
  `FxaaRenderer` перепривязывает bind group. Нулевой размер отклоняется
  существующим `RenderError::ZeroSize`; `prepare` дополнительно зажимает
  texel size в `max(1)`.
- Счётчик: `FrameTimings::fxaa_pixels` и `WgpuRenderer::fxaa_pixels()`
  содержат `width * height`, если pass закодирован, иначе `0`. Графовый узел
  `fxaa` попадает в `gpu_pass_ms`, когда доступны timestamp-маркеры.

## 5. API почтовой цепочки

```rust
let post = HdrPostSettings {
    exposure: 1.0,
    ssao: SsaoSettings::default(),
    bloom: BloomSettings::default(),
};
renderer.render_with_pbr_hdr_post(&frame, &view, &pbr, post)?;
renderer.render_with_presentation_and_pbr_hdr_post(&frame, &view, &presentation, &pbr, post)?;

// Opt-in FXAA on the final LDR image (sRGB or HDR frame).
let options = FrameOptions::default().with_fxaa();
renderer.render_with_pbr_options(&frame, &view, &pbr, options)?;
renderer.render_with_pbr_hdr_options(&frame, &view, &pbr, post, options)?;
```

`render_with_pbr_hdr` и `render_with_presentation_and_pbr_hdr` используют
`HdrPostSettings::default()` (обе стадии включены). `enabled = false` у
`SsaoSettings`/`BloomSettings` отключает стадию.

## 6. Проверка

- `cargo test -p oncraft-wgpu-renderer`: 183 unit-теста и все интеграционные,
  включая проверки layout'ов, kernel/noise, mip-размеров и graph order.
- `ssao_flat_probe` (Vulkan, `--ignored`): плоский terrain не самозатеняется,
  0 пикселей с разницей >6, средняя абсолютная разница 0.269.
- `post_gpu_probe` (Vulkan, `--ignored`):
  - SSAO меняет 13 144 пикселя сцены и уменьшает суммарную яркость;
  - bloom меняет 39 446 пикселей, из них 27 527 — вне силуэта куба;
  - пустое небо: 0 изменений от SSAO и 0 от bloom;
  - кадр: 307 200/307 200 непустых, 0 пересвеченных;
  - дефолтный sRGB-путь после HDR-кадров побайтово идентичен.
- Ранее добавленные пробы PBR/CSM/IBL/HDR проходят.
- `fxaa_gpu_probe` (Vulkan, `--ignored`, 640×480): выключенный путь побайтово
  равен существующему `render_with_pbr`; включение меняет 2 398 пикселей
  сцены, high-contrast edge-пиксели (порог суммы luma-разниц right/down > 90)
  падают 1 049 → 888, то есть на 15.3 % (документированный минимум в пробе —
  5 %). HDR: 1 940 изменённых пикселей, non-black 307 200/307 200,
  blown-out 13 → 13, black 0 → 0. 16 км camera-relative PBR+terrain:
  4 842 изменённых пикселя, non-black 307 200/307 200, black 0; изображения
  на двух origins с одинаковым относительным видом побайтово совпадают.
  `gpu_pass_ms["fxaa"]` присутствует (пример на debug-хосте: 0.014 ms).

## 7. Ограничения и следующий шаг

- Нет motion vectors, motion blur, DOF и цветокоррекции. FXAA — только
  LDR-срез; HDR остаётся без spatial antialiasing. Opt-in camera-only TAA
  описан в [RENDER-TAA.md](RENDER-TAA.md): он работает по LDR-срезу после
  tonemap, а per-object motion vectors ещё не реализованы.
- FXAA full-frame, без quality presets и без depth/normal-aware edge
  detection: тонкие субпиксельные детали и шрифт HUD (он рисуется после
  FXAA) не участвуют.
- Bloom и SSAO всегда full-frame; нет quality presets и half-res bloom под
  слабые GPU.
- SSAO не использует нормали из G-буфера, потому что G-буфера ещё нет.
- Следующий шаг: TAA с motion vectors и depth prepass (см.
  [RENDER-TAA.md](RENDER-TAA.md)); camera-only TAA уже реализован. Velocity-
  канал нужен для PBR/terrain/vegetation, чтобы убрать ghosting движущихся
  объектов; FXAA остаётся fallback для адаптеров без истории.
