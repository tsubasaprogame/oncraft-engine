package org.oncraft.asset.pipeline

import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Ошибка импорта: битый исходник, отсутствующий importer или запись вне cooked root. */
class AssetImportException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * Запрос на импорт одного исходника.
 *
 * [sourceHash] уже посчитан кэшем: importer не должен пересчитывать хэш,
 * потому что имя артефакта обязано совпадать с адресом в манифесте.
 */
data class ImportRequest(
    val assetId: String,
    val source: Path,
    val sourceHash: String,
    val cookedDir: Path,
)

/**
 * Результат работы importer'а.
 *
 * @param path абсолютный путь cooked-артефакта
 * @param written `true`, если файл был создан или заменён этим вызовом
 */
data class ImportedArtifact(
    val path: Path,
    val type: AssetType,
    val width: Int? = null,
    val height: Int? = null,
    val sizeBytes: Long = 0,
    val written: Boolean = false,
)

/**
 * Импортёр одного семейства исходников. Importer идемпотентен: при одинаковом
 * [ImportRequest.sourceHash] он обязан вернуть тот же путь артефакта.
 */
interface AssetImporter {
    /** Стабильный id importer'а, попадает в манифест. */
    val id: String

    /** Версия importer'а; менять при изменении формата cooked-артефакта. */
    val version: Int

    /** Поддерживает ли importer этот исходник (обычно по расширению). */
    fun supports(source: Path): Boolean

    fun import(request: ImportRequest): ImportedArtifact
}

/** Перемещение с заменой; atomic move — если файловая система его умеет. */
internal fun moveReplacing(source: Path, target: Path) {
    try {
        Files.move(
            source,
            target,
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING,
        )
    } catch (_: AtomicMoveNotSupportedException) {
        Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
    }
}

/** Путь в манифесте всегда относительный и с прямыми слэшами. */
internal fun Path.toManifestPath(): String = toString().replace('\\', '/')
