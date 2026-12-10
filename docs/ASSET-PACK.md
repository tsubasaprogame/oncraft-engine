# Cooked Asset Pack (OCPK v1)

Детерминированный контейнер для уже приготовленных (`cooked`) ассетов. Формат
не заменяет manifest, scene, save или render protocol: это транспорт для
байтов, которые Kotlin-пайплайн собрал заранее, а Rust-клиент читает без
повторного импорта.

- Kotlin writer/reader: `:asset-pipeline`, `org.oncraft.asset.pipeline`.
- Rust writer: `oncraft-render-pack` в `render-client-rs/crates/render-pack`.
- Rust reader: `oncraft-asset` в `render-client-rs/crates/oncraft-asset`.
- Rust runtime: `AssetId`, `AssetHandle`, `AssetStore`, `FileAssetPack` в том же
  крейте.
- Rust GPU residency: `oncraft-render-assets` в
  `render-client-rs/crates/render-assets` — leases, бюджет и retirement поверх
  `AssetStore`.
- Cross-language fixture: `render-client-rs/crates/oncraft-asset/tests/fixtures/`.
- Исходники fixture: `asset-pipeline/src/test/fixtures/asset-pack/`.

## 1. Инварианты

1. Все числа — little-endian.
2. Индекс строго отсортирован по `id` как по **беззнаковым UTF-8 байтам**.
   Пустой id и дубликаты запрещены.
3. Порядок записей и payload'ов детерминирован: один и тот же набор входов
   всегда даёт один и тот же файл независимо от порядка аргументов.
4. Payload не сжимается, не шифруется и не перекодируется.
5. Начало каждого payload-блоба выровнено на 64 байта.
6. `fileSize` в заголовке — точная длина файла. Хвостовых байтов нет.
7. Запись на диск атомарная: tmp-файл рядом, затем move с заменой.

## 2. Раскладка файла

```text
offset 0                      header (64 bytes)
offset 64                     index (indexSize bytes)
offset align64(64+indexSize)  payload 0 (64-byte aligned)
                              payload 1 (64-byte aligned)
                              ...
                              конец последнего payload = fileSize
```

Для пустого пака: `indexSize = 0`, `payloadOffset = fileSize = 64`.

### 2.1 Заголовок (64 байта)

| Offset | Size | Поле | Значение v1 |
|---:|---:|---|---|
| 0 | 4 | magic | ASCII `OCPK` |
| 4 | 2 | version | `1` |
| 6 | 2 | flags | `0`; другие значения отклоняются |
| 8 | 4 | entryCount | число записей индекса |
| 12 | 4 | headerSize | `64` |
| 16 | 8 | indexOffset | `64` |
| 24 | 8 | indexSize | точный размер индекса в байтах |
| 32 | 8 | payloadOffset | `align64(64 + indexSize)` |
| 40 | 8 | fileSize | точная длина файла |
| 48 | 16 | reserved | нули |

Читатель отклоняет неверную магию/версию/flags/headerSize, неканонический
`indexOffset`/`payloadOffset`, `fileSize`, не совпадающий с реальным размером,
и переполнения при вычислении границ.

### 2.2 Запись индекса

Каждая запись — 64-байтовый префикс, затем три строки без NUL-терминаторов.

| Offset в записи | Size | Поле |
|---:|---:|---|
| 0 | 8 | payloadOffset (абсолютный, 64-byte aligned) |
| 8 | 8 | payloadLength |
| 16 | 32 | SHA-256 payload (сырые байты) |
| 48 | 4 | metadataLength |
| 52 | 2 | idLength |
| 54 | 2 | sourceLength |
| 56 | 1 | kind: `1=TEXTURE`, `2=MODEL`, `3=AUDIO`, `4=RAW` |
| 57 | 1 | flags: `0` |
| 58 | 2 | reserved: `0` |
| 60 | 4 | reserved: `0` |
| 64 | idLength | id, UTF-8 |
| 64+idLength | sourceLength | sourcePath, UTF-8; `0` = отсутствует |
| ... | metadataLength | metadata, UTF-8; `0` = отсутствует |

`metadata` — произвольная UTF-8 строка. Cooker пишет туда компактный JSON:
`importerId`, `importerVersion`, `sourceHash`, `dependencies`. Reader не
интерпретирует metadata и отдаёт её как строку.

Индекс не содержит padding'а между записями. Его конец должен совпасть с
`64 + indexSize` побайтово.

### 2.3 Payload и выравнивание

- Первый payload начинается ровно с `payloadOffset`.
- Каждый следующий — с `align64(конец предыдущего)`.
- Padding между блобами состоит из нулей; reader не требует читать его, но
  writer всегда пишет нули.
- Последний payload заканчивается ровно на `fileSize`; дополнительного
  padding'а после него нет.
- 64 байта достаточно для будущего `mmap` и прямых upload'ов, где нужен
  alignment начала диапазона. `bytes_per_row` для wgpu остаётся заботой
  вызывающего кода: `Queue::write_texture` сам упаковывает строки.

## 3. Валидация

Reader обязан отклонить:

- неверную магию, версию, flags, размер заголовка;
- нулевой/неверный `indexOffset`, неканонический `payloadOffset`;
- `fileSize`, не совпадающий с длиной буфера/файла;
- обрезанный заголовок, индекс или payload;
- запись индекса, выходящую за `indexSize`;
- пустой id, невалидный UTF-8, дубликат id, нарушение сортировки;
- неизвестный `kind`, ненулевые flags/reserved;
- `payloadOffset` не на 64-байтовой границе, не в канонической позиции,
  выход `offset+length` за `fileSize` или перекрытие с предыдущим blob'ом;
- несовпадение SHA-256 при чтении payload.

Заголовок и индекс проверяются при открытии. Payload и его хэш — лениво:
`AssetPackReader.payload(...)`, `AssetPack::payload(...)` или
`FileAssetPack::payload(...)` / `AssetStore::load(...)`. Полная проверка —
`verifyHashes()` / `verify_hashes()`.

## 4. Cook writers

### 4.1 Kotlin (`:asset-pipeline`)

```kotlin
val writer = AssetPackWriter(
    listOf(
        AssetPackInput(
            id = "textures/earth",
            kind = AssetPackKind.TEXTURE,
            bytes = pngBytes,
            sourcePath = "textures/earth.png",
            metadata = """{"importerId":"png"}""",
        ),
    ),
)
writer.write(Path.of("build/assets.ocpk"))
```

- `AssetPackWriter(entries).toByteArray()` — канонические байты.
- `AssetPackWriter(entries).write(path)` — атомарная запись, возвращает путь.
- `AssetPackReader.open(path)` — читает только заголовок/индекс, держит
  `FileChannel`; обязательно `use { }`/`close()`.
- `AssetPackReader.fromBytes(bytes)` — для тестов и встраивания.
- `entries`, `entry(id)`, `contains(id)`, `payload(id)`, `payload(entry)`,
  `verifyHashes()`.
- `AssetPackCooker.cook(manifestFile, cookedRoot, output)` — собирает пак из
  существующего `AssetManifest`, читая `artifactPath` относительно cooked root.
- `AssetPackDescription` / `AssetPackJson` — sidecar JSON с размерами, хэшами,
  kind, sourcePath, metadata и payloadOffset.
- `AssetPackCookCli` — offline CLI; Gradle-задача
  `:asset-pipeline:generateAssetPackFixtures` пересобирает committed fixtures.

Маппинг manifest → pack: `TEXTURE→TEXTURE`, `MODEL→MODEL`, `SOUND→AUDIO`,
`DATA→RAW`. `UNKNOWN` cooker отклоняет, чтобы не выпустить пак с неверным
типом.

`AssetIdRules` фиксирует runtime-правила стабильного id: непустая строка не
длиннее `0xFFFF` UTF-8 байт, сравнение — беззнаковые UTF-8 байты. Writer
использует те же правила, поэтому id из Kotlin и Rust сортируются одинаково.
Kotlin не дублирует runtime-registry: handles, refcount'ы и LRU живут только в
Rust-клиенте.

### 4.2 Rust writer (`oncraft-render-pack`)

`oncraft-render-pack` — отдельный крейт, чтобы не менять reader. Он зависит от
`oncraft-asset` только ради `AssetKind`, констант раскладки и SHA-256, поэтому
writer и reader не могут разойтись в формате или алгоритме хэша.

```rust
use oncraft_asset::AssetKind;
use oncraft_render_pack::{write, PackEntry};

let stats = write(
    std::path::Path::new("assets.ocpk"),
    [
        PackEntry::new("scene/imported.json", AssetKind::Model, scene_json)
            .with_metadata(r#"{"importerId":"gltf","importerVersion":1}"#),
        PackEntry::new("textures/3f2c...e1.rgba8", AssetKind::Texture, rgba8_bytes),
    ],
)?;
println!("{} {} {}", stats.sha256_hex(), stats.size, stats.entry_count);
```

- `build(entries)` / `build_with_limits(entries, limits)` возвращают
  канонические байты; `write(path, entries)` дополнительно пишет атомарно:
  соседний `.<name>.tmp`, затем rename с заменой, fallback `remove + rename`.
- `PackEntry` содержит `id`, `kind` (`AssetKind`), `bytes` и необязательные
  `sourcePath`/`metadata`. Пустые и дублирующиеся id, id/sourcePath длиннее
  `0xFFFF` байт и metadata длиннее `u32::MAX` отклоняются до записи.
- Записи сортируются по беззнаковым UTF-8 байтам id; порядок входа не влияет
  на байты файла. `PackStats` возвращает SHA-256 всего пака, размер и число
  записей.
- `PackLimits` умеет только ужесточать абсолютные лимиты reader'а; поднять
  `MAX_PACK_BYTES` выше 2 GiB нельзя. Это ограничение документировано в
  константе и в разделе 7.
- Крейт `#![forbid(unsafe_code)]`, не использует wall clock и случайные
  значения; tmp-имя не входит в содержимое пака.

glTF-путь (`oncraft-gltf-import --ocpk`) использует этот writer и пишет
`scene/imported.json` (`MODEL`) плюс `textures/<sha256>.<ext>` (`TEXTURE`).
С `--ktx2` PNG/JPEG/WebP кукинг'ятся в BC7 KTX2 (`basis-universal` UASTC → BC7)
до упаковки; имена остаются content-addressed, а metadata записи фиксирует
encoder/version/basis format/output format/VkFormat/mips. Подробности — в
[GLTF-IMPORT.md](GLTF-IMPORT.md) и [KTX2.md](KTX2.md).

## 5. Rust API (`oncraft-asset`)

### 5.1 Memory и file reader

```rust
let bytes = oncraft_asset::read_file(std::path::Path::new("assets.ocpk"))?;
let pack = oncraft_asset::AssetPack::parse(&bytes)?;

let entry = pack.entry("textures/earth").expect("entry");
let payload: &[u8] = pack.payload("textures/earth")?; // borrowed slice
assert_eq!(0, entry.payload_offset() % oncraft_asset::PAYLOAD_ALIGNMENT);
```

- `AssetPack::parse(&[u8])` валидирует заголовок и индекс.
- `entries()`, `entry(id)`, `payload(id)`, `payload_of(entry)`,
  `verify_hashes()`.
- `Entry` владеет id/source/metadata строками, поэтому индекс можно держать
  без ссылки на весь файл. `id()`/`asset_id()`, `kind`, `byte_length`,
  `sha256`, `sha256_hex`, `source_path`, `metadata`, `payload_offset`.
- `read_file(path)` — прочитать весь пак в память.
- Payload memory-reader'а возвращается заимствованным срезом входного буфера,
  без копирования и без загрузки остальных записей.

```rust
let pack = oncraft_asset::FileAssetPack::open(std::path::Path::new("assets.ocpk"))?;
let entry = pack.entry("data/noise").expect("entry");

// Позиционные чтения: заголовок/индекс уже в памяти, payload — нет.
let first = pack.read_at(entry.payload_offset(), 1024)?;
let rest = pack.read_at(entry.payload_offset() + 1024, entry.byte_length() - 1024)?;
// Целый payload читается и проверяется по SHA-256.
let payload: Vec<u8> = pack.payload("data/noise")?;
```

- `FileAssetPack::open` читает только 64-байтовый заголовок и индекс.
- `read_at(offset, length)` отклоняет диапазон за `fileSize` и короткий файл;
  произвольные (не обязательно выровненные) диапазоны разрешены.
- `payload`/`payload_of` читают одну запись и проверяют SHA-256; `open` хэши не
  трогает.
- Оба reader'а работают с одним и тем же валидатором индекса и одинаковыми
  кодами ошибок.

### 5.2 Handles, refcount'ы и LRU

```rust
use oncraft_asset::{AssetId, AssetStore};

let mut store =
    AssetStore::open_file_with_budget(std::path::Path::new("assets.ocpk"), 8 * 1024 * 1024)?;
let id = AssetId::new("textures/earth")?;
let handle = store.load(&id)?;            // refcount 1, generation 1
let view = store.get(handle.clone())?;    // kind + &[u8]
let shared = store.acquire(handle.clone())?;
store.release(handle)?;
store.release(shared)?;                   // refcount 0, payload остаётся в LRU
let stats = store.stats();
```

- `AssetId` — стабильный логический id; `AssetHandle { id, generation }` —
  сильный handle. Поля доступны через `id()` и `generation()`.
- `load(id)` читает запись (или берёт закэшированные байты) и возвращает handle.
  Повторный `load` при живом refcount'е делит поколение и увеличивает refcount;
  `load` из нулевого refcount'а начинает новую эпоху и увеличивает поколение.
- `acquire`/`release` меняют refcount. На нуле handle'ы этой эпохи мертвы:
  `is_alive` = false, `get`/`acquire`/`release` возвращают `StaleHandle`.
- `get(handle)` отдаёт `AssetView` (`id`, `generation`, `kind`, `bytes`);
  `get_bytes` — только срез. View не продлевает refcount.
- `unload(id)` разрешён только при refcount 0, выбрасывает байты и меняет
  поколение. При живых handle'ах — `StoreError::InUse`.
- `reload(id)` перечитывает payload с проверкой SHA-256, меняет поколение и
  сбрасывает refcount; все прежние handle'ы становятся stale. Если чтение или
  хэш не удались, состояние store не меняется.
- LRU хранит payload-байты в пределах `byte_budget` (`DEFAULT_BYTE_BUDGET` =
  64 MiB). Вытесняются только idle-записи (refcount 0), самые старые по
  `last_used`; pinned-записи не вытесняются, поэтому resident-байты могут
  временно превышать бюджет. `set_byte_budget` сразу применяет новый лимит.
- `stats()` детерминирован: `entries`, `resident_bytes`, `handles`,
  `hits`, `misses`, `evictions`, `reloads`, `unloads`, `swaps`,
  `swap_failures`, `invalidated_handles`. `hits`/`misses` считают
  материализацию payload'а в `load`/`reload`.
- Крейт `#![forbid(unsafe_code)]`; внешних зависимостей нет. Store рассчитан
  на один поток (`&mut self` для владения), синхронизация — забота вызывающего
  кода.

### 5.3 Hot reload пака

```rust
use std::time::Duration;
use oncraft_asset::{AssetStore, PackWatcher, WatchOutcome};

let mut store = AssetStore::open_file_with_budget(path, 8 * 1024 * 1024)?;
let mut watcher = PackWatcher::new(path, Duration::from_millis(500));
watcher.prime()?;                        // store уже открыт с этого файла

match watcher.poll(&mut store)? {        // не более одного swap
    WatchOutcome::Unchanged => {}
    WatchOutcome::Swapped(report) => {
        // report.changed / report.removed — вход для GPU retirement.
        let _ = report;
    }
    WatchOutcome::Failed(error) => eprintln!("cook error: {error}"),
}
```

- `swap_file(path)` сначала открывает новый файл отдельным handle'ом и
  валидирует его: заголовок/индекс всегда, payload-хэши — по
  `SwapValidation` (`Hashes` по умолчанию, `Index` — только заголовок/индекс).
  Только после успешной проверки источник подменяется, а старый `File`
  закрывается. Частично записанный файл не может стать активным паком.
- Успешный swap сравнивает старые и новые записи по id и возвращает
  `SwapReport { added, changed, removed, unchanged, invalidated_handles,
  hashes_verified }`. `payload_offset` в сравнении не участвует: переупаковка
  без изменения байтов не инвалидирует handle.
- `changed` — изменился payload (SHA-256 или длина), `kind`, `sourcePath` или
  `metadata`. Такие записи получают следующее поколение, их resident-байты
  удаляются из LRU, refcount сбрасывается в 0. `removed` очищаются и получают
  следующее поколение; их слот остаётся tombstone'ом, чтобы повторное
  добавление того же id не переиспользовало старую эпоху. `added` появляются с
  поколением 0 и получают 1 при первом `load` (или следующее поколение
  tombstone'а, если id уже встречался).
- `unchanged` сохраняют поколение, refcount и закэшированные байты: живые
  handle'ы остаются валидными, повторный `load` — cache hit.
- **Политика in-use handle'ов:** после успешного swap'а все handle'ы
  `changed`/`removed` записей stale, даже если у записи был refcount > 0.
  `get`/`acquire`/`release` возвращают `StaleHandle`, `is_alive` — `false`.
  `stats().handles` сразу уменьшается, а `invalidated_handles` накопительно
  считает, сколько живых владений было отозвано. Вызывающий код обязан
  прекратить использовать старые handle'ы и заново вызвать `load`; GPU-буферов
  в этом слое нет, поэтому отзывать пока нечего.
- Ошибка открытия/валидации/IO возвращает `SwapError` (внутри — `PackError`)
  и увеличивает только `swap_failures`; активный пак, слоты, refcount'ы и
  resident-байты остаются прежними.
- `reload_from_file(path)` — псевдоним `swap_file`. `swap_file_with_validation`
  задаёт режим проверки на один вызов. `source_path()` возвращает путь
  активного файлового источника; после swap это новый путь. Swap разрешён и
  для memory-store, после него store становится файловым.
- `reload(id)` (одна запись) не менялся: он перечитывает payload текущего
  источника, проверяет SHA-256 и инвалидирует только эту запись.

### 5.4 Watcher

- `PackWatcher::new(path, interval)` — caller-driven: `poll(&mut store)`
  вызывается вручную из игрового цикла или инструмента; фонового потока и
  sleep нет. `interval` хранится как подсказка вызывающему, `poll` его не
  соблюдает.
- `prime()` запоминает текущий fingerprint без swap'а — нужен, когда store уже
  открыт с этого файла. Без `prime` первый `poll` считает файл заменой.
- Fingerprint: длина, `modified` и по умолчанию SHA-256 всего файла.
  Content-hash ловит замену с теми же size/timestamp (например, копирование
  с сохранением времени), но читает пак на каждом poll'е;
  `with_content_hash(false)` оставляет только metadata.
- `poll` выполняет не более одного `swap_file`. `Unchanged` — fingerprint
  совпал; `Swapped(report)` — успех; `Failed(error)` — кандидат битый, старый
  пак сохранён. Ошибка чтения metadata (файл удалён) — `Err(PackError::Io)`.
- Fingerprint неудачного кандидата запоминается: один битый файл даёт один
  `Failed`, а не попытку swap'а на каждом poll'е. После изменения файла будет
  новая попытка.
- Watcher не проверяет, что path совпадает с `store.source_path()`; после swap
  источником становится именно этот path.

### 5.5 GPU residency (`oncraft-render-assets`)

Крейт `oncraft-render-assets` (`render-client-rs/crates/render-assets`) стоит
между `AssetStore` и wgpu и не меняет OCPK. `GpuAssetCache::new(&device, &queue,
budget)` создаёт кэш; `acquire(&store, &handle)` проверяет handle по store и
возвращает `Resident<GpuAsset>`; на miss payload загружается в GPU:

- `TEXTURE` — RGBA8 PNG либо KTX2 (RGBA8/BC7/BC5/BC3/BC4/BC6H) → `wgpu::Texture`
  с форматом, mip'ами, слоями и гранями из payload'а. PNG по-прежнему идёт в
  `Rgba8UnormSrgb` mip 0; KTX2-путь описан в [KTX2.md](KTX2.md). В бюджет идут
  фактические байты уровней;
- `MODEL` — вершинный буфер (`VERTEX | COPY_DST`), `RAW`/`AUDIO` —
  storage-буфер (`STORAGE | COPY_DST`); размер выравнивается до
  `COPY_BUFFER_ALIGNMENT`.

Повторный `acquire` того же `(AssetId, Generation)` — cache hit: GPU-ресурс
делится через `Arc`, lease увеличивается. `release` уменьшает lease; на нуле
idle-ресурс становится кандидатом на вытеснение. Вытесняются только idle-записи,
самые старые по `last_used`, при равенстве — меньший id; порядок задаёт
`BTreeMap`, wall clock и hash-порядок не участвуют. `set_budget`/`sweep`
применяют лимит сразу; pinned-ресурсы могут временно превышать бюджет.

`retire(&SwapReport)` удаляет только `added`/`changed`/`removed` id и возвращает
`Retirement { retired, dropped_resources, dropped_bytes, dropped_leases,
invalidated_handles }`; `unchanged` остаются жить. Удалённые поколения
запоминаются, поэтому `acquire` старого handle отклоняется как
`StaleGeneration`. `stats()` даёт `entries`, `resident_bytes`, `budget`,
`uploads`, `cache_hits`, `evictions`, `retirements`, `leases`. Переполнение
байтового учёта — ошибка, а битый PNG возвращает `GpuResidencyError`, не
паникуя. Слой пока не подключён к основному frame graph рендерера.

### 5.6 Caller-driven hot reload residency

`ResidencyWatcher` связывает `PackWatcher` и `GpuAssetCache` без фонового
потока: вызывающий код сам зовёт `poll(&mut cache, &mut store)`.

```rust
use oncraft_render_assets::{GpuAssetCache, ResidencyPollOutcome, ResidencyWatcher};

let mut watcher = ResidencyWatcher::new(PackWatcher::new(path, interval));
watcher.prime()?;
let result = watcher.poll(&mut cache, &mut store)?;
if let Some(swap) = result.outcome.swap() {
    // swap.report + swap.retirement, result.cache
} else if let Some(error) = result.outcome.error() {
    eprintln!("candidate rejected: {error}");
}
```

- `Unchanged` не делает upload/retirement; residency-статистика не меняется.
- `Swapped` вызывает `retire(&SwapReport)`: затронутые ресурсы удаляются,
  `unchanged` остаются resident; результат содержит `SwapReport` и
  `Retirement` плюс снимок `ResidencyStats` после обработки. Живой lease
  затронутого ресурса отзывается (`dropped_leases`), а физический drop
  ресурса произойдёт после того, как вызывающий код отпустит свой `Resident`.
- `Failed(SwapError)` сохраняет активный пак и все GPU-ресурсы; ошибка
  watcher'а возвращается как есть. `Err(PackError)` (файл нельзя прочитать)
  также считается неудачным poll'ом и не трогает residency.
- `ResidencyWatchStats` детерминированно накапливает `polls`, `swaps`,
  `unchanged_polls`, `failed_polls`, `retired_resources`, `retired_bytes`,
  `retired_leases`, `invalidated_handles`, `last_report`, `last_retirement` и
  `last_cache_stats`. `process_outcome` позволяет подставить синтетический
  `WatchOutcome` (fake poll source) и получить те же счётчики.
- `GpuAssetCache::poll_watcher(&mut store, &mut watcher)` — тот же один poll
  без накопительной статистики watcher'а.
- Инструмент `oncraft-asset-gpu` в `oncraft-render-assets` открывает пак и
  печатает индекс (`kind`/размер/SHA-256), `--load <id>...` грузит ресурсы
  через `GpuAssetCache`, `--watch`/`--poll N` выполняет ровно N ручных
  poll'ов и печатает swap/retirement. Режим по умолчанию — `--once`; daemon'а,
  sleep и фоновых потоков нет. Инструмент не является интеграцией с
  рендерером.

## 6. Fixture

`asset-pipeline/src/test/fixtures/asset-pack/` содержит manifest и cooked
файлы. `:asset-pipeline:generateAssetPackFixtures` прогоняет их через Kotlin
writer и обновляет:

- `render-client-rs/crates/oncraft-asset/tests/fixtures/asset-pack-v1.ocpk`
- `.../asset-pack-v1.json`

Второй fixture (`manifest-large.json`) добавляет 12 KiB `data/noise.bin` и
пишется тем же writer'ом:

- `.../asset-pack-large-v1.ocpk`
- `.../asset-pack-large-v1.json`

Он нужен для streaming/LRU-тестов: payload заметно больше пака с четырьмя
мелкими записями. Обе задачи можно запустить отдельно
(`generateAssetPackFixture`, `generateAssetPackLargeFixture`).

Rust-тесты читают паки, сверяют `fileSha256`, каждую запись и payload'ы с
исходными cooked-файлами. `oncraft-wgpu-renderer/tests/asset_pack_upload.rs`
декодирует PNG из пака и загружает его в wgpu (реальный adapter, иначе NOOP).
`oncraft-render-assets/tests/gpu_residency.rs` прогоняет тот же fixture через
residency-слой: texture и buffer, cache hit, release и retirement.

## 7. Ограничения и следующие шаги

- Rust writer собирает пак одним `Vec<u8>` и ограничен 2 GiB
  (`MAX_PACK_BYTES`). Kotlin writer ограничен `Int.MAX_VALUE` по той же
  причине; streaming-writer'а и версии `2` пока нет.
- Cook-time сжатие текстур есть только для BC7: `oncraft-gltf-import --ktx2`
  кодирует RGBA8 в BC7 KTX2 через permissive `basis-universal` (UASTC → BC7).
  Готовые KTX2 (RGBA8/BC7/BC5/BC3/BC4/BC6H) читаются runtime'ом как есть
  (`docs/KTX2.md`); runtime-энкодера, transcoder'а и
  supercompression-декодера в репозитории по-прежнему нет. BasisLZ/Zstd/ZLIB
  KTX2 и ETC1S/UASTC-контейнеры отклоняются.
- Hot reload есть только на уровне байтов и поколений: `swap_file` заново
  открывает и валидирует весь пак, а diff считается по индексу. Байтового
  инкрементального обновления и mmap нет. При `SwapValidation::Hashes` новый
  пак читается полностью ещё до подмены.
- Watcher caller-driven и hash/metadata-based; ОС-нотификаций и фонового
  потока нет. `interval` не спит, его использует вызывающий код.
- GPU residency реализован отдельным крейтом `oncraft-render-assets`
  (leases, бюджет, LRU и retirement по `SwapReport`). `ResidencyWatcher`
  связывает его с caller-driven `PackWatcher`, но основной frame graph
  рендерера ещё не подписан на него: live-путь продолжает загружать ресурсы
  напрямую. Инструмент `oncraft-asset-gpu` — только инспекция, не интеграция.
- Нет weak-handle'ов и потокобезопасного registry: модель сильная, один поток
  владеет `&mut AssetStore`; `is_alive` — явная проверка. Новый пак,
  установленный другим потоком, вне модели.
- Нет версионирования отдельных записей: при несовместимом изменении формата
  нужен `version = 2` и отдельная ветка reader'а, миграций v1 нет.
- Kotlin reader по-прежнему возвращает `ByteArray` и ограничен `Int.MAX_VALUE`
  на payload; streaming — только в Rust-клиенте.

Следующие практические шаги: подключить `ResidencyWatcher` к live-пути
рендерера (вызов poll из игрового цикла и обновление bind group/vertex
buffers), затем подключить `GpuTexture` к material cache и добавить
BC1/BC2/ASTC/ETC2 только вместе с runtime-поддержкой.
