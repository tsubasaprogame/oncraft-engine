# HDR post chain: SSAO и bloom

Дата: 2026-12-07. Статус: реализовано в `wgpu-renderer`. Документ фиксирует
метод, параметры и границы; общий план — [RENDER-HIGH-END-PLAN.md](RENDER-HIGH-END-PLAN.md).

## 1. Порядок проходов

```text
sky → scene → clouds → ships → shadow → pbr
    → ssao → ssao-blur → bloom → tonemap → overlay
```

- Всё до `tonemap` работает в линейном `Rgba16Float` (`hdr-color`).
- `overlay`/HUD рисуются после tonemap на финальной sRGB-цели и не тонизируются.
- Дефолтный sRGB-граф не содержит ни `ssao`, ни `bloom`; его пиксели не меняются.
- `enabled = false` у стадии пропускает её проходы, не перестраивая граф.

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

## 4. API

```rust
let post = HdrPostSettings {
    exposure: 1.0,
    ssao: SsaoSettings::default(),
    bloom: BloomSettings::default(),
};
renderer.render_with_pbr_hdr_post(&frame, &view, &pbr, post)?;
renderer.render_with_presentation_and_pbr_hdr_post(&frame, &view, &presentation, &pbr, post)?;
```

`render_with_pbr_hdr` и `render_with_presentation_and_pbr_hdr` используют
`HdrPostSettings::default()` (обе стадии включены). `enabled = false` у
`SsaoSettings`/`BloomSettings` отключает стадию.

## 5. Проверка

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

## 6. Ограничения и следующий шаг

- Нет TAA/FXAA, motion blur, DOF и цветокоррекции.
- Bloom и SSAO всегда full-frame; нет quality presets и half-res bloom под
  слабые GPU.
- SSAO не использует нормали из G-буфера, потому что G-буфера ещё нет.
- Следующий шаг: splat-текстуры terrain и проведение рельефа через общий
  PBR/CSM-путь; затем vegetation. GPU-срез terrain описан в
  [RENDER-TERRAIN.md](RENDER-TERRAIN.md).
