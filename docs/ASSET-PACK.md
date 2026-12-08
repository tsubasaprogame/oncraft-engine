# Cooked Asset Pack (OCPK v1)

Детерминированный контейнер для уже приготовленных (`cooked`) ассетов. Формат
не заменяет manifest, scene, save или render protocol: это транспорт для
байтов, которые Kotlin-пайплайн собрал заранее, а Rust-клиент читает без
повторного импорта.

- Kotlin writer/reader: `:asset-pipeline`, `org.oncraft.asset.pipeline`.
- Rust reader: `oncraft-asset` в `render-client-rs/crates/oncraft-asset`.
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
`AssetPackReader.payload(...)` / `AssetPack::payload(...)`. Полная проверка —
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
  `:asset-pipeline:generateAssetPackFixture` пересобирает committed fixture.

Маппинг manifest → pack: `TEXTURE→TEXTURE`, `MODEL→MODEL`, `SOUND→AUDIO`,
`DATA→RAW`. `UNKNOWN` cooker отклоняет, чтобы не выпустить пак с неверным
типом.

## 5. Rust API (`oncraft-asset`)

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
- `Entry` отдаёт `id`, `kind`, `byte_length`, `sha256`, `sha256_hex`,
  `source_path`, `metadata`, `payload_offset`.
- `read_file(path)` — единственная файловая операция; сам парсер работает с
  буфером.
- Крейт `#![forbid(unsafe_code)]`; SHA-256 реализован внутри, без crypto
  зависимостей.
- Payload возвращается заимствованным срезом входного буфера, без копирования
  и без загрузки остальных записей.

## 6. Fixture

`asset-pipeline/src/test/fixtures/asset-pack/` содержит manifest и cooked
файлы. `:asset-pipeline:generateAssetPackFixture` прогоняет их через Kotlin
writer и обновляет:

- `render-client-rs/crates/oncraft-asset/tests/fixtures/asset-pack-v1.ocpk`
- `.../asset-pack-v1.json`

Rust-тесты читают пак, сверяют `fileSha256`, каждую запись и payload'ы с
исходными cooked-файлами. `oncraft-wgpu-renderer/tests/asset_pack_upload.rs`
декодирует PNG из пака и загружает его в wgpu (реальный adapter, иначе NOOP).

## 7. Ограничения v1 и следующие шаги

Сейчас формат намеренно простой:

- нет сжатия (BC7/KTX2/BC6H появятся как отдельный importer и, возможно,
  новое значение kind/metadata, без изменения контейнера);
- нет handles/refcount и таблицы зависимостей во время выполнения;
- нет streaming/chunked чтения: writer собирает пак в один буфер, Kotlin reader
  возвращает `ByteArray` и ограничен `Int.MAX_VALUE` на payload;
- нет hot reload: watcher обновляет manifest и cooked-артефакты, но пак
  пересобирается отдельно;
- нет версионирования отдельных записей: при несовместимом изменении формата
  нужен `version = 2` и отдельная ветка reader'а, миграций v1 нет.

Следующий практический шаг — handles/refcount поверх reader'а и пересборка
пака по manifest в watcher'е, затем streaming по payloadOffset без чтения
всего файла. BC7/KTX2 должны остаться новым importer'ом и metadata, а не
изменением базовой раскладки OCPK v1.
