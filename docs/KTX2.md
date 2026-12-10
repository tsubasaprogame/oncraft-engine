# KTX2 в `oncraft-render-assets`

Документ описывает слой разбора и GPU-загрузки стандартных KTX2-текстур в
`render-client-rs/crates/render-assets`. Это asset-pipeline слой: он не
интегрирован в материалы рендерера и не содержит кодека. Блоки BC7/BC5/BC3 и
RGBA8 копируются в GPU как есть, без transcode'а и без runtime-компрессии.

- Парсер: `src/ktx2.rs` (`parse_ktx2`, `Ktx2Texture`, `Ktx2Format`, `Ktx2Error`).
- Декодирование/upload: `src/gpu.rs` (`decode_texture_payload`,
  `DecodedTexture`, `GpuAssetCache::upload_texture_payload`,
  `GpuAssetCache::acquire`).
- Инспекция: `oncraft-asset-gpu --textures`.
- Спецификация: <https://registry.khronos.org/KTX/specs/2.0/ktxspec.v2.html>.

## 1. Поддерживаемые форматы

`vkFormat` из заголовка отображается в `wgpu::TextureFormat` один-в-один.
Никаких догадок по DFD и никакого выбора «похожего» формата нет.

| VkFormat | Значение | `wgpu::TextureFormat` | Блок | sRGB |
|---|---:|---|---:|---|
| `VK_FORMAT_R8G8B8A8_UNORM` | 37 | `Rgba8Unorm` | 1×1, 4 B | нет |
| `VK_FORMAT_R8G8B8A8_SRGB` | 43 | `Rgba8UnormSrgb` | 1×1, 4 B | да |
| `VK_FORMAT_BC3_UNORM_BLOCK` | 137 | `Bc3RgbaUnorm` | 4×4, 16 B | нет |
| `VK_FORMAT_BC3_SRGB_BLOCK` | 138 | `Bc3RgbaUnormSrgb` | 4×4, 16 B | да |
| `VK_FORMAT_BC4_UNORM_BLOCK` | 139 | `Bc4RUnorm` | 4×4, 8 B | нет |
| `VK_FORMAT_BC5_UNORM_BLOCK` | 141 | `Bc5RgUnorm` | 4×4, 16 B | нет |
| `VK_FORMAT_BC6H_UFLOAT_BLOCK` | 143 | `Bc6hRgbUfloat` | 4×4, 16 B | нет |
| `VK_FORMAT_BC6H_SFLOAT_BLOCK` | 144 | `Bc6hRgbFloat` | 4×4, 16 B | нет |
| `VK_FORMAT_BC7_UNORM_BLOCK` | 145 | `Bc7RgbaUnorm` | 4×4, 16 B | нет |
| `VK_FORMAT_BC7_SRGB_BLOCK` | 146 | `Bc7RgbaUnormSrgb` | 4×4, 16 B | да |

Любой другой `vkFormat` (например BC1/BC2, ETC2, ASTC, `VK_FORMAT_UNDEFINED`)
возвращает `Ktx2Error::UnsupportedVkFormat`. BC1/BC2 намеренно не добавлены в
эту волну: формат должен появиться отдельным изменением вместе с тестами.

## 2. Что проверяет парсер

`parse_ktx2(&[u8])` работает только с байтами и не трогает GPU.

- 12-байтовый идентификатор `«KTX 20»\r\n\x1A\n`; KTX1 и мусор — `BadMagic`.
- 80-байтовый заголовок; короткий ввод — `Truncated`.
- `typeSize == 1` для всех поддерживаемых форматов.
- `pixelWidth != 0`; `pixelHeight` может быть 0 только у несжатого 1D и
  нормализуется в 1; `pixelDepth` обязан быть 0 (3D не поддерживается).
- `faceCount` — 1 или 6. Cubemap обязан быть квадратным. Cubemap-массив
  (`faceCount == 6 && layerCount > 1`) отклоняется.
- `levelCount`: 0 допустим только для несжатых форматов и означает базовый
  уровень; число уровней не может превышать
  `floor(log2(max(width, height))) + 1`.
- Level index целиком укладывается в файл; каждый `byteOffset`/`byteLength`/
  `uncompressedByteLength` проверяется по границам.
- `byteLength` каждого уровня равен точному размеру изображения:
  `width × height × 4 × layers × faces` для RGBA8 и
  `ceil(w/4) × ceil(h/4) × block_bytes × layers × faces` для BC.
- `uncompressedByteLength == byteLength` при `supercompressionScheme == 0`.
- `byteOffset` выровнен на `lcm(texel_block_size, 4)`; для поддерживаемых
  форматов это 4, 8 или 16 байт.
- Секции (заголовок+index, DFD, KVD, уровни) не перекрываются.
- DFD: `dfdByteLength > 0`, `dfdTotalSize == dfdByteLength`, границы внутри
  файла. Содержимое DFD не используется для выбора формата — источник истины
  `vkFormat`.
- KVD: границы и корректная структура `keyAndValueByteLength`/padding.
  `KTXorientation` (например `"rd"`) сохраняется в
  `Ktx2Texture::orientation`; uploader его не применяет и строки не
  переворачивает.
- SGD обязан быть пустым: supercompression не поддерживается.

Ошибки стабильны (`Ktx2Error` — `Debug + Clone + PartialEq + Eq`, реализует
`Display`/`Error`), текст пригоден для логов и CLI.

### 2.1 Supercompression и universal-текстуры

`supercompressionScheme != 0` (BasisLZ, Zstandard, ZLIB) отклоняется как
`UnsupportedSupercompression`. Это осознанно: для BasisLZ/UASTC нужен
transcoder, для zstd/zlib — декодер. Слой не поставляет ни того, ни другого.
`vkFormat == 0` (`VK_FORMAT_UNDEFINED`) также отклоняется.

## 3. GPU upload

`GpuAssetCache::acquire` определяет KTX2 по магии payload'а. Тот же путь
доступен напрямую: `GpuAssetCache::upload_texture_payload(&bytes)` возвращает
`GpuTexture` без residency-учёта (используется CLI и тестами).

`DecodedTexture` теперь формат-нейтрален:

```rust
pub struct DecodedTexture<'a> {
    pub width: u32,
    pub height: u32,
    pub layers: u32,
    pub faces: u32,
    pub format: TextureFormat,
    pub mips: Vec<TextureMip<'a>>,
}
```

- `format` для KTX2 берётся из `vkFormat`; PNG-путь по-прежнему использует
  `GpuAssetCache::texture_format` (`Rgba8UnormSrgb` по умолчанию).
- `mips` — уровни от базового к маленькому; KTX2-ветка заимствует level data,
  PNG-ветка владеет буфером.
- `depth_or_array_layers = layers * faces`; view: `Cube` при `faces == 6`,
  `D2Array` при `layers > 1`, иначе `D2`.
- Для каждого уровня и каждого образа вызывается `Queue::write_texture` с
  `bytes_per_row` = питч строки (для BC — ряд 4×4-блоков) и
  `rows_per_image` = число строк/рядов блоков. Никакого выравнивания до 256 не
  требуется, потому что это `write_texture`, а не `copy_buffer_to_texture`.
- В residency учитывается сумма длин уровней (фактические байты payload'а).

`GpuTexture` отдаёт наружу `format`, `mip_levels`, `layers`, `faces`,
`is_compressed()` и `image_layers()`.

### 3.1 Feature gating BC

BC-форматы требуют `wgpu::Features::TEXTURE_COMPRESSION_BC` на устройстве.
Если фичи нет, возвращается
`GpuResidencyError::TextureCompressionUnavailable { format }` до создания
текстуры; паники и молчаливого fallback'а нет. Проверка доступна заранее:
`GpuAssetCache::supports_compressed_textures()`. BC в RGBA в этой волне не
транскодируется.

RGBA8 KTX2 не требует texture-compression фич.

### 3.2 Ограничение mip-хвоста BC

`wgpu::Queue::write_texture` принимает только регион, кратный размеру блока.
Поэтому BC-текстура с mip'ом меньше 4×4 (например `8×8 → 4×4 → 2×2`)
разбирается как валидный KTX2, но не загружается:
`GpuResidencyError::UnsupportedMipAlignment { level, width, height, block }`.
Это ограничение WebGPU/wgpu, а не KTX2. Практические варианты:

- останавливать BC-mip-цепочку на 4×4;
- хранить такие текстуры как RGBA8 KTX2/PNG;
- позже добавить padding-копию блока (отдельная волна).

## 4. OCPK и определение формата

Контейнер OCPK не меняется. KTX2 — это просто payload записи с
`kind = TEXTURE`:

- `AssetKind::Texture` + первые 12 байт payload'а равны KTX2 identifier →
  KTX2-путь;
- иначе payload уходит в существующий PNG-декодер;
- SHA-256, поколения, lease'ы, бюджет и retirement работают как раньше.

Рекомендуемая metadata (пишет cooker, reader её не интерпретирует):

```json
{"importerId":"ktx2","importerVersion":1,"vkFormat":145,"supercompression":0}
```

`vkFormat`/`supercompression` в metadata нужны только инструментам: runtime
читает заголовок KTX2. `sourcePath` может указывать на исходный `.ktx2` или
`.png`.

## 5. CLI

```text
oncraft-asset-gpu assets.ocpk --textures
oncraft-asset-gpu assets.ocpk --load textures/ui_panel_ktx2
```

`--textures` проходит по всем `TEXTURE`-записям, определяет KTX2 по магии и
печатает формат, размер, число mip'ов, слои/грани и `compressed`. `--load`
после загрузки печатает `format`, `mips`, `layers`, `faces` у текстуры.
Инструмент не является интеграцией с рендерером.

## 6. Тесты

- `src/ktx2.rs`: синтетические фикстуры (RGBA8 с несколькими mip'ами и
  нечётными размерами, BC7/BC5 dummy-блоки, одиночный cubemap, array),
  orientation, bad magic/truncation, unsupported format/supercompression,
  `typeSize`, `levelCount` (включая 0), 3D/cubemap-array/non-square, границы
  DFD/level index, неверные длины, перекрытие и выравнивание уровней.
- `src/gpu.rs`: dispatch PNG/KTX2 по магии, питч строк RGBA8 и BC7.
- `tests/ktx2_upload.rs`: NOOP upload RGBA8 с mip'ами и нечётными размерами,
  sRGB/array/cubemap, BC без `TEXTURE_COMPRESSION_BC` (ошибка), BC с фичей
  (BC7/BC5/BC3), отказ на mip меньше блока, OCPK-пак с KTX2 payload через
  `acquire`, real-adapter probe (RGBA8 + BC7 при наличии фичи, иначе skip).

## 7. Ограничения и следующие шаги

- Нет encoder'а, transcoder'а и supercompression-декодера.
- Только 2D, 2D-массив и одиночный cubemap; нет 3D и cubemap-массивов.
- BC-цепочка mip'ов должна состоять из кратных 4×4 уровней (см. 3.2).
- Нет интеграции с материалами рендерера: `GpuTexture` пока не подключён к
  bind group/material cache основного frame graph. Следующий шаг — взять
  `format/mip_levels/layers` из `GpuTexture` и создать sampler/bind group в
  material-слое.
- Basis Universal (KTX2 с `VK_FORMAT_UNDEFINED` + supercompression) потребует
  внешнего transcoder'а; тогда `Ktx2Format` расширяется явным списком
  transcode-таргетов, без изменения контейнера.
- При необходимости можно добавить BC1/BC2 и ASTC/ETC2 отдельными маппингами и
  тестами; сейчас неизвестный формат честно падает.
