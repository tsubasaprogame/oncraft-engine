# `:asset-pipeline`

Content-hash импорт cooked-ассетов, кэш, watcher, PNG importer и
детерминированный пак `OCPK` v1.

Модуль не знает о gameplay, scene, save/replay или render protocol. Он
работает с байтами и manifest'ом; рендер и редактор подключают его как
библиотеку.

## Состав

| Компонент | Назначение |
|---|---|
| `AssetManifest`, `AssetJson` | канонический `manifest.json`: id, type, sourcePath, importer, sourceHash, artifactPath, dependencies |
| `AssetCache` | импорт по source hash, cache hit, upsert/remove записей, атомарная запись manifest |
| `AssetWatcher` | рекурсивный polling изменений source root |
| `AssetPipeline` | фасад: `importAll()`, `pollChanges()`, `hotReload()`, `close()` |
| `PngImporter` | проверка PNG через ImageIO и копирование в `<sha256>.png` без перекодирования |
| `Sha256` | SHA-256 файла/байтов для контент-адресации |
| `AssetIdRules` | стабильные id: непустая UTF-8 строка ≤ `0xFFFF` байт, порядок — беззнаковые байты |
| `AssetPackWriter` | сборка `OCPK` v1 из явного списка байтов |
| `AssetPackReader` | валидация заголовка/индекса и ленивое чтение payload'ов |
| `AssetPackCooker` | manifest + cooked root → пак |
| `AssetPackCookCli` | offline CLI для сборки пака и sidecar JSON |

## Обычный импорт

```kotlin
AssetPipeline(sourceRoot, cookedRoot).use { pipeline ->
    val batch = pipeline.importAll()
    // ... игровой цикл или редактор ...
    val changes = pipeline.hotReload()
}
```

Кэш попадает только при совпадении `importerId`, `importerVersion`,
`sourceHash` и наличии cooked-файла. Изменённый source получает новый
content-addressed artifact; старый остаётся до будущей сборки мусора.
Manifest пишется только при изменении и всегда в отсортированном виде.

## Пак `OCPK` v1

Полная спецификация — [../docs/ASSET-PACK.md](../docs/ASSET-PACK.md).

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

AssetPackReader.open(Path.of("build/assets.ocpk")).use { pack ->
    val entry = pack.entry("textures/earth")
    val bytes = pack.payload("textures/earth")
}
```

Свойства:

- magic `OCPK`, `version = 1`, little-endian;
- индекс строго отсортирован по id (беззнаковые UTF-8 байты);
- payload'ы без сжатия, начало каждого выровнено на 64 байта;
- SHA-256 на каждую запись, проверяется лениво при чтении;
- дубликаты id, битая магия/версия, обрезанные заголовок/индекс/payload,
  выход offset/length за файл и несовпадение хэша отклоняются;
- запись атомарная: tmp-файл рядом + move с заменой.

`AssetIdRules` — единственные правила логического id для writer'а: непустая
строка не длиннее `0xFFFF` UTF-8 байт, сортировка по беззнаковым байтам. Те же
ограничения использует Rust `AssetId`; Kotlin не дублирует runtime-registry.

`AssetPackReader` при открытии читает только заголовок и индекс. Payload
читается из `FileChannel` по `payloadOffset`, поэтому остальные записи не
загружаются. `AssetPackReader.fromBytes` использует тот же парсер для тестов и
встраивания.

## Cooker и CLI

```kotlin
val result = AssetPackCooker.cook(
    manifestFile = Path.of("build/cooked/manifest.json"),
    cookedRoot = Path.of("build/cooked"),
    output = Path.of("build/assets.ocpk"),
)
```

CLI:

```text
AssetPackCookCli --manifest <manifest.json> --source <cooked-dir> \
  --output <pack.ocpk> [--json <description.json>]
```

Маппинг типов manifest: `TEXTURE→TEXTURE`, `MODEL→MODEL`, `SOUND→AUDIO`,
`DATA→RAW`. `UNKNOWN` отклоняется. Cooker не запускает importer'ы и не ходит в
сеть: ожидается уже прогретый cooked root.

Sidecar JSON (`AssetPackDescription`) содержит `format`, `version`, `fileSize`,
`fileSha256` и записи с kind, длиной, SHA-256, sourcePath, metadata и
payloadOffset. Это удобно для ревью и для Rust-тестов.

## Cross-language fixture

Исходники: `asset-pipeline/src/test/fixtures/asset-pack/`.

Пересобрать оба пака Kotlin-writer'ом:

```powershell
.\gradlew.bat :asset-pipeline:generateAssetPackFixtures
```

Задачи обновляют:

- `render-client-rs/crates/oncraft-asset/tests/fixtures/asset-pack-v1.ocpk`
- `.../asset-pack-v1.json`
- `.../asset-pack-large-v1.ocpk` (второй manifest с 12 KiB `data/noise.bin`)
- `.../asset-pack-large-v1.json`

Отдельные задачи: `:asset-pipeline:generateAssetPackFixture` и
`:asset-pipeline:generateAssetPackLargeFixture`.

Rust-крейт `oncraft-asset` читает те же файлы, проверяет хэши и отдаёт
payload'ы заимствованными срезами либо позиционными чтениями
`FileAssetPack::read_at`. Registry-тесты проверяют handles/refcount'ы,
поколения, reload/unload, LRU и статистику; отдельный wgpu-тест в
`oncraft-wgpu-renderer/tests/asset_pack_upload.rs` загружает PNG из пака в
текстуру.

## Проверки

```powershell
.\gradlew.bat :asset-pipeline:test
cd render-client-rs
cargo test -p oncraft-asset
cargo test -p oncraft-wgpu-renderer --test asset_pack_upload
cargo fmt --all -- --check
cargo clippy -p oncraft-asset --all-targets -- -D warnings
```

GPU-тест сначала пробует реальный adapter (Vulkan/D3D12/Metal/GL), а при его
отсутствии использует wgpu NOOP, поэтому не требует GPU для базовой проверки
API. Если adapter'а нет вообще, тест печатает skip и завершается успешно.
