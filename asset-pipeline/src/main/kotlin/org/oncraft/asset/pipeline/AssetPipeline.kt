package org.oncraft.asset.pipeline

import java.nio.file.Path

/**
 * Фасад пайплайна: кэш + рекурсивный watcher + инкрементальный импорт.
 *
 * [importAll] вызывается на старте, [hotReload] — из игрового цикла или
 * редактора: он не блокируется и возвращает только реально обработанные
 * изменения. Importer'ы передаются снаружи, чтобы редактор мог добавить свои
 * типы, не меняя кэш.
 */
class AssetPipeline(
    val sourceRoot: Path,
    val cookedRoot: Path,
    importers: List<AssetImporter> = listOf(PngImporter()),
    watch: Boolean = true,
    manifestFile: Path = cookedRoot.resolve(AssetCache.MANIFEST_FILE_NAME),
) : AutoCloseable {

    val cache: AssetCache = AssetCache(
        sourceRoot = sourceRoot,
        cookedRoot = cookedRoot,
        importers = importers,
        manifestFile = manifestFile,
    )

    private val watcher: AssetWatcher? =
        if (watch) AssetWatcher(sourceRoot) else null

    /** Полный импорт source root; повторный вызов на неизменённых файлах — cache hit. */
    fun importAll(): ImportBatch = cache.importAll()

    /** Пути, накопленные watcher'ом, без импорта. */
    fun pollChanges(): List<Path> = watcher?.poll() ?: emptyList()

    /**
     * Забрать изменения и импортировать их. Ничего не делает при пустом poll,
     * поэтому вызов раз в кадр дешёвый.
     */
    fun hotReload(): ImportBatch {
        val changes = pollChanges()
        if (changes.isEmpty()) return ImportBatch()
        return cache.importSources(changes)
    }

    override fun close() {
        watcher?.close()
    }
}
