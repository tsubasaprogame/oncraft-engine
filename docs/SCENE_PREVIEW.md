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
- В v1 PNG кодируется целиком после readback; persistent-режим переиспользует
  процесс и устройство, а inline-ответ передаёт PNG base64-строкой без
  временного файла (см. раздел 7). Protocol v2 передаёт top-down RGBA8 сырыми
  байтами без PNG/base64 и поддерживает camera-only дельту (см. раздел 8).

## 7. Persistent session protocol (v1, legacy fallback)

`oncraft-scene-preview --session` (alias `--serve`) keeps one process and one
wgpu device alive. It reads one JSON request per stdin line and writes exactly
one JSON response per stdout line. In session mode stdout is protocol-only:
notes, warnings and process diagnostics always go to stderr, prefixed with
`oncraft-scene-preview:`.

### Request

```json
{"version":1,"id":"preview-1",
 "scene":{"version":1,"id":"scene","entities":[]},
 "camera":{"position":[x,y,z],"target":[x,y,z],"fovY":60},
 "outputPath":"C:/temp/preview.png",
 "width":1280,"height":720}
```

- `scene` is an inline SceneDocument v1 object. `scenePath` may be used
  instead; exactly one of the two is required.
- `camera.position` and `camera.target` are metres. `fovY` is the vertical field
  of view in degrees (`0.1..180`); it is optional and defaults to `60`.
- `outputPath` selects the original file mode. The PNG is written through the
  same temporary sibling + rename path as the one-shot CLI.
- `inlinePng` (optional, default `false`) selects inline mode: the child encodes
  the PNG in memory and returns it as `pngBase64`, so no output file is created.
  Inline requests must not set `outputPath`.
- `width`/`height` are an optional extension to the required v1 fields. They
  default to `1280x720` and accept `1..16384`; inline requests are limited to
  `1..4096` per axis (see below).
- Unknown fields are ignored, matching SceneDocument parsing.

Both output modes are part of protocol version `1`. The field is additive: a
request without `inlinePng` behaves exactly as before, and a file-mode response
has the original shape.

### Response

File mode (unchanged):

```json
{"version":1,"id":"preview-1","ok":true,"outputPath":"C:/temp/preview.png",
 "width":1280,"height":720,"sha256":"<png bytes digest>"}
```

Inline mode:

```json
{"version":1,"id":"preview-1","ok":true,"inlinePng":true,
 "pngBase64":"<standard padded RFC 4648 base64>",
 "width":1280,"height":720,"sha256":"<png bytes digest>"}
```

Failure:

```json
{"version":1,"id":"preview-1","ok":false,
 "error":{"code":"SCENE_ERROR","message":"entity 'a' references missing parent 'b'"}}
```

`sha256` is the lowercase SHA-256 of the raw PNG bytes; in inline mode it is
computed before base64 encoding, so clients must decode first and then verify.
Inline responses omit `outputPath`; file-mode responses omit `inlinePng` and
`pngBase64`. The error `id` is the request id when it could be extracted,
otherwise `""`.

| `error.code` | Meaning |
|---|---|
| `INVALID_JSON` | the line is not a JSON object |
| `UNSUPPORTED_VERSION` | missing `version`, or a version other than `1` |
| `INVALID_REQUEST` | missing/conflicting scene fields, bad camera, size/path, `inlinePng` combined with `outputPath`, or an inline size above `4096` |
| `SCENE_ERROR` | scene unreadable, malformed or invalid SceneDocument |
| `RENDER_ERROR` | no adapter, render/readback failure, PNG encoding failure, or an encoded inline PNG above the byte limit |
| `OUTPUT_ERROR` | the PNG could not be written to `outputPath` |

### Inline mode limits

- Base64 uses the standard RFC 4648 alphabet with `=` padding. The preview
  crate contains a small self-contained encoder/decoder so no new dependency is
  added.
- The raw PNG may be at most **32 MiB** (`MAX_INLINE_PNG_BYTES`) before
  base64 encoding (about 44.7 MB of `pngBase64` text). A larger frame fails the
  request with `RENDER_ERROR` and must be retried with `outputPath`; the error
  message states the observed and allowed sizes.
- Inline width/height may be at most **4096** per axis
  (`MAX_INLINE_DIMENSION`). Larger requests fail during parsing with
  `INVALID_REQUEST`, before any GPU work. File mode keeps the 16384 px limit.
- Limit enforcement is per request: an inline error does not change the cached
  scene, the device, or later requests.

Malformed input, unsupported versions, bad scenes and render failures all
produce an error response and keep the process alive. EOF exits `0`; a broken
stdout pipe also exits cleanly.

### What is reused and what is rebuilt

Reused for the lifetime of the process:

- the child process itself;
- the wgpu adapter, device, queue and compiled pipelines;
- offscreen colour/depth/HDR targets, shadow resources and the preview
  renderer allocations.

Camera-only requests (same scene payload) additionally reuse the parsed
`ValidatedScene` and `PreviewPlan`, so they do not re-validate JSON or rebuild
markers.

Rebuilt per request or scene change:

- the view/camera frame, terrain frame, PBR marker frame and post settings are
  rebuilt for every frame (same as the one-shot path);
- a changed scene payload re-parses the document and rebuilds the
  `PreviewPlan`, heightmap and preview terrain;
- a changed `width`/`height` calls `WgpuRenderer::resize`, which recreates the
  size-dependent targets but keeps the device and pipelines.

The frame time stays fixed at `0` and each request renders exactly one frame.
Two identical requests therefore produce the same pixels on the same adapter.

### Editor integration

`SessionScenePreviewRenderer` implements the existing `ScenePreviewRenderer`
boundary. It starts the process once (lazily, on the first SCENE request),
writes one request at a time, correlates responses by `id`, enforces the
configured timeout and verifies checksums before decoding. A timeout kills the
child so the next request can start a fresh one; `close()` terminates it.

The renderer prefers protocol v2 (section 8) and falls back to v1 PNG when the
child rejects v2 with `UNSUPPORTED_VERSION`. Within v1, requests use inline mode
by default: the editor sends `inlinePng: true`, decodes the base64 payload and
verifies SHA-256 in memory, so no temporary PNG exists. Frames wider/taller than
4096 px automatically use `outputPath` without touching the inline state. If
the child later rejects the inline request with `INVALID_REQUEST` (an even older
binary ignores `inlinePng` and then misses `outputPath`), the editor retries the
same frame once through the file contract. A successful retry proves the binary
predates inline mode; the renderer logs it once, exposes it as
`inlineUnsupportedReason`, and sends `outputPath` requests afterwards. If the
file retry fails too, the original inline error is returned and inline mode
stays enabled.

If the session cannot start (for example, an older binary without `--session`),
the renderer logs the reason once, exposes it as `sessionDegradedReason` and
falls back to the existing one-shot `ProcessScenePreviewRenderer`.

### Checks

```bash
cd render-client-rs
cargo test -p oncraft-scene-preview
cargo fmt --check
cargo clippy -p oncraft-scene-preview --all-targets --no-deps -- -D warnings
cd ..
./gradlew :editor:test
```

The GPU session tests render sequential v1 and v2 requests through one process
and skip with a message when no headless wgpu adapter is available. Kotlin
session tests use an in-memory transport, so they never spawn a process or
touch a GPU.

### Remaining limitations

- v1 still serializes a PNG per frame (now over the line protocol in inline
  mode); v2 avoids that with raw RGBA8, but neither has a shared GPU texture or
  surface yet.
- v1 inline mode adds base64 overhead (~4/3) and a 32 MiB / 4096 px ceiling;
  large v1 frames must use `outputPath`. v2 has its own 64 MiB raw-frame and
  4096 px ceiling (section 8).
- The server processes one request at a time and cannot abort a GPU frame that
  is already executing. v2 cancellation is revision-based: the server rejects
  cancelled/stale revisions before rendering and acknowledges the cancel, while
  the client consumes any in-flight frame to keep the stream aligned.
- Session mode keeps the one-shot camera/lighting/terrain subset; it does not
  add gameplay, physics, animation, asset formats or scene features.

## 8. Persistent session protocol v2 (raw RGBA8)

Protocol v2 is additive on the same `--session` process and stdin/stdout
stream. A client opts in per request with `"version": 2`; v1 requests and
responses keep their exact shape (section 7). Both versions can be mixed on
one process, and an old binary rejects a v2 request with
`UNSUPPORTED_VERSION` (response `version: 1`) without breaking its stream, so
clients can downgrade permanently to v1.

### v2 render request

One JSON object per stdin line:

```json
{"version":2,"id":"preview-7",
 "sceneRevision":3,"revision":17,
 "scene":{"version":1,"id":"scene","entities":[]},
 "camera":{"position":[x,y,z],"target":[x,y,z],"fovY":60},
 "width":1280,"height":720}
```

- `version` must be `2`. `id` is a non-empty correlation id.
- `sceneRevision` (required) identifies the scene content. It is chosen by the
  client and must increase whenever the scene changes; identical scene JSON
  should reuse the same revision.
- `revision` (optional, defaults to `sceneRevision`) orders requests for
  cancellation and stale-frame dropping.
- `scene` or `scenePath` is optional. When present, the server parses/validates
  the scene and caches its `PreviewPlan` for `sceneRevision`. When omitted, the
  request is a **camera-only delta**: the server reuses the cached plan for the
  matching `sceneRevision` and only rebuilds camera/frame state. A camera-only
  request against an unknown revision fails with `INVALID_REQUEST`:
  `camera-only request references unknown sceneRevision N; include scene or scenePath`.
- `camera` is required in the same format as v1. `width`/`height` are optional
  like v1 and default to `1280x720`. They must be `1..4096`
  (`MAX_SESSION_DIMENSION`) and the resulting `width * height * 4` payload must
  not exceed **64 MiB** (`MAX_RAW_FRAME_BYTES`, exactly 4096x4096x4).
- PNG/output fields are rejected: a v2 render with `inlinePng: true` or
  `outputPath` returns `INVALID_REQUEST` ("use protocol version 1 for PNG or
  outputPath").
- Unknown fields are ignored, matching SceneDocument/v1 parsing.

### v2 response framing

A successful v2 frame is a single JSON header line followed immediately by
exactly `byteLength` raw bytes:

```text
{"version":2,"id":"preview-7","ok":true,"format":"rawRgba8",
 "sceneRevision":3,"requestRevision":17,"cameraOnly":false,
 "width":1280,"height":720,"byteLength":3686400,"sha256":"<rgba digest>"}\n
<byteLength bytes of top-down, row-major, tightly packed RGBA8, no newline>
```

- The payload is 4 bytes per pixel (R, G, B, A in sRGB-encoded display order,
  straight alpha), rows top-to-bottom with no row padding. There is no
  trailing newline or delimiter after the payload; the next response starts
  with the next JSON line.
- `sha256` is the lowercase SHA-256 of the raw RGBA8 payload bytes.
- `cameraOnly` is `true` when the request omitted `scene`/`scenePath` and the
  cached `PreviewPlan` was reused.
- Failure, cancellation and stale-revision responses are normal JSON lines
  with `"version": 2` and `ok: false` (no binary payload).

| `error.code` | Meaning |
|---|---|
| `INVALID_JSON` | the line is not a JSON object |
| `UNSUPPORTED_VERSION` | missing `version`, or a version other than `1`/`2` (response `version: 1` for unsupported/missing version) |
| `INVALID_REQUEST` | missing/conflicting/referenced scene revision, bad camera, size/raw-byte limit, or `inlinePng`/`outputPath` on v2 |
| `SCENE_ERROR` | scene unreadable, malformed or invalid SceneDocument |
| `RENDER_ERROR` | no adapter, render/readback failure, wrong backend byte count, or backend-returned raw frame above the session byte limit |
| `CANCELLED` | request revision was cancelled or is older than the highest accepted v2 revision |

### Cancel and stale revisions

```json
{"version":2,"type":"cancel","revision":17}
```

- `type` defaults to `render`; `type: "cancel"` requires `revision` (the alias
  `sceneRevision` is also accepted, and `id` is optional).
- The server tracks the highest cancelled revision (`cancelled_through`),
  answers with a JSON acknowledgement line and keeps the session alive:

```json
{"version":2,"type":"cancelAck","revision":17,"ok":true,"id":"optional"}
```

- Any later v2 render whose `revision` is `<= cancelled_through`, or is lower
  than the highest accepted v2 revision (stale), fails with `CANCELLED` before
  any GPU work. Newer revisions continue normally.
- The client must skip `cancelAck` lines and non-matching ids while awaiting a
  frame; if a stale v2 success header is skipped, its `byteLength` payload must
  be consumed to keep the stream aligned.
- Cancellation is cooperative at request boundaries: the single-threaded loop
  completes a frame already being rendered, then reads the cancel line and
  enforces `cancelled_through` for subsequent requests.

### v2 limits and determinism

- Width/height are capped at **4096** per axis and raw payloads at **64 MiB**;
  requests above either limit fail during parsing with `INVALID_REQUEST`
  before GPU work.
- v2 frames are throttled to **60 fps** (`MAX_SESSION_FPS`): if the previous v2
  frame finished less than `1/60 s` ago, the session sleeps the remainder
  before rendering the next one (v1 requests are not throttled).
- Rendering remains synchronous and frame time is fixed at `0`; identical
  scene JSON, camera and dimensions produce identical raw bytes and `sha256`
  on the same adapter, independent of `sceneRevision`/`revision` bookkeeping.
- Malformed input, unsupported versions, bad scenes, cancelled revisions and
  render failures produce an error line and keep the process alive. EOF exits
  `0`; a broken stdout pipe also exits cleanly (including mid raw payload).

### Editor integration (v2-first)

`SessionScenePreviewRenderer` sends v2 first and negotiates transparently:

- `SessionScenePreviewRenderer` serializes the `SceneDocument`, derives a
  monotonic `sceneRevision` whenever the canonical scene JSON changes, records
  the `sceneRevision` cached by the child after a successful frame, and omits
  `scene` on subsequent same-revision camera updates (camera-only delta). A
  restarted child clears the cache and receives the scene again.
- `PreviewController` assigns a monotonic request revision per request,
  forwards it through the revision-aware
  `ScenePreviewRenderer.render(..., revision)`, coalesces debounced requests
  through a conflated channel, cancels active work on new requests/clear/close,
  and discards late results by revision.
- A raw frame is validated before decoding: version `2`, format `rawRgba8`,
  requested vs reported width/height, `byteLength == width * height * 4`, the
  64 MiB bound, matching `sceneRevision`/`requestRevision`, and SHA-256 of the
  payload. Decoding uses Skia `RGBA_8888` directly into a Compose
  `ImageBitmap` (`PreviewImageDecoder.decodeRgba`) with no PNG/base64 step.
  Transport framing errors (invalid header length, truncated payload, EOF or
  timeout) reset/kill the session so the next request starts clean.
- `cancelActive()` writes `{"version":2,"type":"cancel","revision":N}` once
  for the active v2 revision without taking the render lock. Its
  `cancelAck`/late frame is consumed to keep the stream framed; the result maps
  to `PreviewErrorKind.CANCELLED`. If the agent child rejects v2 with
  `UNSUPPORTED_VERSION`, the renderer permanently switches to the v1 path on
  the same process (inline PNG over the line protocol, then legacy
  `outputPath` fallback for older binaries) and exposes `v2FallbackReason` and
  `sessionProtocolVersion`. Dimensions above 4096 or above the 64 MiB raw
  frame limit use v1/outputPath directly without attempting v2.
- Interactive camera orbit/zoom and viewport resize flow through
  `PreviewController`; camera-only updates reuse the process and cached scene
  plan, while scene edits advance the revision, cancel stale work and are
  coalesced so only the latest edit is rendered.
- If the session cannot start (for example, an older binary without `--session`),
  the renderer logs the reason once, exposes it as `sessionDegradedReason` and
  falls back to the existing one-shot `ProcessScenePreviewRenderer`.
