# Cooked Asset Pack (OCPK v1)

Детерминированный контейнер для уже приготовленных (`cooked`) ассетов. Формат
не заменяет manifest, scene, save или render protocol: это транспорт для
байтов, которые Kotlin-пайплайн собрал заранее, а Rust-клиент читает без
повторного импорта.

- Kotlin writer/reader: `:asset-pipeline`, `org.oncraft.asset.pipeline`.
- Rust reader: `oncraft-asset` в `render-client-rs/crates/oncraft-asset`.
- Rust runtime: `AssetId`, `AssetHandle`, `AssetStore`, `FileAssetPack` в том же
  крейте.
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

## 4. Kotlin API (`:asset-pipeline`)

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
  `hits`, `misses`, `evictions`, `reloads`, `unloads`. `hits`/`misses` считают
  материализацию payload'а в `load`/`reload`.
- Крейт `#![forbid(unsafe_code)]`; внешних зависимостей нет. Store рассчитан
  на один поток (`&mut self` для владения), синхронизация — забота вызывающего
  кода.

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

## 7. Ограничения и следующие шаги

- Нет сжатия: BC7/KTX2/BC6H должны появиться отдельным importer'ом и, возможно,
  новым значением kind/metadata, без изменения контейнера.
- Нет hot reload: `AssetStore::reload` перечитывает текущий источник и
  инвалидирует handles, но watcher не подменяет открытый пак и не пересобирает
  OCPK. Пересборка пака по manifest в watcher'е — отдельный шаг.
- Нет GPU residency: store отдаёт байты, загрузка в текстуры/буферы остаётся у
  renderer'а. `asset_pack_upload.rs` — smoke-тест этого перехода, а не
  frame-graph.
- Нет weak-handle'ов и потокобезопасного registry: модель сильная, один поток
  владеет `&mut AssetStore`; `is_alive` — явная проверка.
- Нет версионирования отдельных записей: при несовместимом изменении формата
  нужен `version = 2` и отдельная ветка reader'а, миграций v1 нет.
- Kotlin reader по-прежнему возвращает `ByteArray` и ограничен `Int.MAX_VALUE`
  на payload; streaming — только в Rust-клиенте.

Следующие практические шаги: hot reload пака с инвалидацией handles без
перезапуска store, GPU residency-слой поверх `AssetStore`, затем KTX2/BC7 как
новый importer и metadata.
