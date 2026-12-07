package org.oncraft.asset.pipeline

import java.awt.image.BufferedImage
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import javax.imageio.ImageIO
import kotlin.io.path.createDirectories

/**
 * Импорт PNG: проверка через ImageIO и копирование без перекодирования.
 *
 * Артефакт называется `<sha256>.png` и лежит прямо в cooked root. Это делает
 * путь детерминированным: одинаковое содержимое всегда даёт один и тот же
 * файл, а разные версии исходника не перезаписывают друг друга.
 *
 * Изображение не масштабируется и не сжимается — это задача следующих
 * importer'ов (BC7/BC6H, атласы). Сейчас важно только валидировать файл и
 * получить стабильный cooked-артефакт.
 */
class PngImporter(
    override val version: Int = CURRENT_VERSION,
) : AssetImporter {

    override val id: String = IMPORTER_ID

    override fun supports(source: Path): Boolean =
        source.fileName?.toString()?.endsWith(".png", ignoreCase = true) == true

    override fun import(request: ImportRequest): ImportedArtifact {
        val image = readPng(request.source)

        val cookedDir = request.cookedDir.toAbsolutePath().normalize()
        cookedDir.createDirectories()
        val target = cookedDir.resolve("${request.sourceHash}.png").normalize()
        if (!target.startsWith(cookedDir)) {
            throw AssetImportException("PNG importer produced a path outside cooked dir: $target")
        }

        // Кэш не вызывает importer при попадании, поэтому вызов importer'а —
        // это всегда явная пересборка. Пишем атомарно: при смене версии
        // importer'а старый артефакт с тем же хэшем должен быть заменён.
        val tmp = Files.createTempFile(cookedDir, ".png-", ".tmp")
        try {
            Files.copy(request.source, tmp, StandardCopyOption.REPLACE_EXISTING)
            moveReplacing(tmp, target)
        } finally {
            Files.deleteIfExists(tmp)
        }

        return ImportedArtifact(
            path = target,
            type = AssetType.TEXTURE,
            width = image.width,
            height = image.height,
            sizeBytes = Files.size(target),
            written = true,
        )
    }

    private fun readPng(source: Path): BufferedImage {
        val input = try {
            ImageIO.createImageInputStream(source.toFile())
        } catch (e: IOException) {
            throw AssetImportException("Cannot open PNG '$source': ${e.message}", e)
        } ?: throw AssetImportException("Cannot open PNG '$source': no image input stream")

        input.use { stream ->
            val readers = ImageIO.getImageReaders(stream)
            if (!readers.hasNext()) {
                throw AssetImportException("Corrupt or unsupported PNG '$source': no ImageIO reader")
            }
            val reader = readers.next()
            try {
                if (!reader.formatName.equals("png", ignoreCase = true)) {
                    throw AssetImportException(
                        "Not a PNG '$source': detected '${reader.formatName}'",
                    )
                }
                reader.input = stream
                return reader.read(0)
                    ?: throw AssetImportException("Corrupt or unsupported PNG '$source': empty image")
            } catch (e: IOException) {
                throw AssetImportException("Corrupt PNG '$source': ${e.message}", e)
            } finally {
                reader.dispose()
            }
        }
    }

    companion object {
        const val IMPORTER_ID: String = "png"

        /** Bump при изменении формата cooked-артефакта. */
        const val CURRENT_VERSION: Int = 1
    }
}
