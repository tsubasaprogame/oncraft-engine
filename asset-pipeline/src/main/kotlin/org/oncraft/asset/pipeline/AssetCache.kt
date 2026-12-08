package org.oncraft.asset.pipeline

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories

/** Что произошло с одним ассетом. */
enum class ImportStatus {
    /** Исходник импортирован, cooked-артефакт создан или переиспользован. */
    IMPORTED,

    /** Хэш и версия importer'а совпали, артефакт не перезаписывался. */
    CACHE_HIT,
}

/** Успешный результат импорта одного ассета. */
data class ImportOutcome(
    val entry: AssetEntry,
    val status: ImportStatus,
    val artifactFile: Path,
    val artifactWritten: Boolean = false,
) {
    val cacheHit: Boolean get() = status == ImportStatus.CACHE_HIT
}

/** Ошибка импорта, не прерывающая batch. */
data class ImportFailure(
    val sourcePath: String,
    val message: String,
)

/** Результат пакетного импорта: успехи, ошибки и удалённые записи. */
data class ImportBatch(
    val outcomes: List<ImportOutcome> = emptyList(),
    val failures: List<ImportFailure> = emptyList(),
    val removedIds: List<String> = emptyList(),
) {
    val isEmpty: Boolean
        get() = outcomes.isEmpty() && failures.isEmpty() && removedIds.isEmpty()
}

/**
 * Кэш контент-хэшированного импорта.
 *
 * Правило попадания: запись в манифесте существует, `importerId` и
 * `importerVersion` совпадают, SHA-256 исходника совпадает, а cooked-артефакт
 * физически есть на диске. В этом случае importer не вызывается и файл не
 * перезаписывается.
 *
 * Импорт детерминирован: путь артефакта задаёт importer по хэшу, записи
 * манифеста пишутся отсортированными по id, а неизменённый манифест не
 * перезаписывается.
 */
class AssetCache(
    sourceRoot: Path,
    cookedRoot: Path,
    private val importers: List<AssetImporter> = listOf(PngImporter()),
    manifestFile: Path = cookedRoot.resolve(MANIFEST_FILE_NAME),
) {
    val sourceRoot: Path = sourceRoot.toAbsolutePath().normalize()
    val cookedRoot: Path = cookedRoot.toAbsolutePath().normalize()
    val manifestFile: Path = manifestFile.toAbsolutePath().normalize()

    @Volatile
    private var state: AssetManifest = loadManifest()

    /** Текущий манифест. Возвращается иммутабельный снимок. */
    val manifest: AssetManifest
        get() = state

    /**
     * Импортировать один исходник.
     *
     * @param id явный id ассета; по умолчанию — относительный путь исходника
     * @throws AssetImportException если исходник вне source root, для него нет
     *   importer'а или importer не смог прочитать файл
     */
    @Synchronized
    fun importAsset(source: Path, id: String? = null): ImportOutcome {
        val outcome = importOne(source, id)
        persistManifestIfChanged()
        return outcome
    }

    /** Импортировать все поддерживаемые файлы source root в стабильном порядке. */
    @Synchronized
    fun importAll(): ImportBatch {
        val outcomes = mutableListOf<ImportOutcome>()
        val failures = mutableListOf<ImportFailure>()

        for (source in discoverSources()) {
            try {
                outcomes += importOne(source, null)
            } catch (e: AssetImportException) {
                failures += ImportFailure(relativeSource(source), e.message ?: "import failed")
            } catch (e: RuntimeException) {
                failures += ImportFailure(relativeSource(source), e.message ?: e.toString())
            }
        }

        persistManifestIfChanged()
        return ImportBatch(outcomes = outcomes, failures = failures)
    }

    /**
     * Инкрементально обработать пути от [AssetWatcher].
     *
     * Существующие поддерживаемые файлы импортируются, удалённые — убираются
     * из манифеста (cooked-артефакт остаётся до будущей сборки мусора).
     */
    @Synchronized
    fun importSources(sources: Iterable<Path>): ImportBatch {
        val outcomes = mutableListOf<ImportOutcome>()
        val failures = mutableListOf<ImportFailure>()
        val removed = mutableListOf<String>()

        for (raw in sources) {
            val source = raw.toAbsolutePath().normalize()
            if (!source.startsWith(sourceRoot)) {
                failures += ImportFailure(raw.toString(), "source is outside source root: $source")
                continue
            }
            if (!Files.isRegularFile(source)) {
                removed += removeSourceLocked(source)
                continue
            }
            if (importers.none { it.supports(source) }) continue

            try {
                outcomes += importOne(source, null)
            } catch (e: AssetImportException) {
                failures += ImportFailure(relativeSource(source), e.message ?: "import failed")
            } catch (e: RuntimeException) {
                failures += ImportFailure(relativeSource(source), e.message ?: e.toString())
            }
        }

        persistManifestIfChanged()
        return ImportBatch(outcomes = outcomes, failures = failures, removedIds = removed)
    }

    /**
     * Удалить из манифеста запись (или поддерево) для исходника.
     *
     * @return удалённые id
     */
    @Synchronized
    fun removeSource(source: Path): List<String> {
        val removed = removeSourceLocked(source.toAbsolutePath().normalize())
        if (removed.isNotEmpty()) persistManifestIfChanged()
        return removed
    }

    private fun importOne(source: Path, requestedId: String?): ImportOutcome {
        val absoluteSource = source.toAbsolutePath().normalize()
        if (!absoluteSource.startsWith(sourceRoot)) {
            throw AssetImportException("Asset source is outside source root: $absoluteSource")
        }
        if (!Files.isRegularFile(absoluteSource)) {
            throw AssetImportException("Asset source is not a file: $absoluteSource")
        }

        val importer = importers.firstOrNull { it.supports(absoluteSource) }
            ?: throw AssetImportException(
                "No importer registered for '${absoluteSource.fileName}' " +
                    "(known importers: ${importers.joinToString { it.id }.ifEmpty { "none" }})",
            )

        val relativeSource = relativeSource(absoluteSource)
        val assetId = requestedId?.takeIf { it.isNotBlank() } ?: relativeSource
        val sourceHash = Sha256.hashFile(absoluteSource)
        val previous = state.find(assetId)

        val cachedArtifact = cachedArtifact(previous, importer, sourceHash)
        if (cachedArtifact != null && previous != null) {
            return ImportOutcome(
                entry = previous,
                status = ImportStatus.CACHE_HIT,
                artifactFile = cachedArtifact,
            )
        }

        val artifact = importer.import(
            ImportRequest(
                assetId = assetId,
                source = absoluteSource,
                sourceHash = sourceHash,
                cookedDir = cookedRoot,
            ),
        )
        val artifactFile = artifact.path.toAbsolutePath().normalize()
        if (!artifactFile.startsWith(cookedRoot)) {
            throw AssetImportException(
                "Importer '${importer.id}' wrote outside cooked root: $artifactFile",
            )
        }

        val entry = AssetEntry(
            id = assetId,
            type = artifact.type,
            sourcePath = relativeSource,
            importerId = importer.id,
            importerVersion = importer.version,
            sourceHash = sourceHash,
            artifactPath = cookedRoot.relativize(artifactFile).toManifestPath(),
            dependencies = previous?.dependencies ?: emptyList(),
        )
        state = state.upsert(entry)
        return ImportOutcome(
            entry = entry,
            status = ImportStatus.IMPORTED,
            artifactFile = artifactFile,
            artifactWritten = artifact.written,
        )
    }

    private fun cachedArtifact(
        entry: AssetEntry?,
        importer: AssetImporter,
        sourceHash: String,
    ): Path? {
        if (entry == null) return null
        if (entry.importerId != importer.id) return null
        if (entry.importerVersion != importer.version) return null
        if (entry.sourceHash != sourceHash) return null

        val candidate = cookedRoot.resolve(entry.artifactPath).normalize()
        if (!candidate.startsWith(cookedRoot)) return null
        return candidate.takeIf { Files.isRegularFile(it) }
    }

    private fun discoverSources(): List<Path> {
        if (!Files.isDirectory(sourceRoot)) return emptyList()
        return Files.walk(sourceRoot).use { stream ->
            stream
                .filter { Files.isRegularFile(it) }
                .filter { file -> importers.any { it.supports(file) } }
                .map { it.toAbsolutePath().normalize() }
                .sorted(compareBy { relativeSource(it) })
                .toList()
        }
    }

    private fun removeSourceLocked(absoluteSource: Path): List<String> {
        if (!absoluteSource.startsWith(sourceRoot)) return emptyList()
        val relative = relativeSource(absoluteSource)
        val prefix = "$relative/"
        val matches = state.assets.filter {
            it.sourcePath == relative || it.sourcePath.startsWith(prefix)
        }
        if (matches.isEmpty()) return emptyList()
        matches.forEach { state = state.remove(it.id) }
        return matches.map { it.id }
    }

    private fun persistManifestIfChanged() {
        manifestFile.parent?.createDirectories()
        AssetJson.writeIfChanged(manifestFile, state)
    }

    private fun relativeSource(source: Path): String =
        sourceRoot.relativize(source.toAbsolutePath().normalize()).toManifestPath()

    private fun loadManifest(): AssetManifest = AssetJson.readOrEmpty(manifestFile)

    companion object {
        const val MANIFEST_FILE_NAME: String = "manifest.json"
    }
}
