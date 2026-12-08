package org.oncraft.asset.pipeline

import java.io.BufferedInputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat

/**
 * SHA-256 для контент-адресации ассетов.
 *
 * Хэш считается по сырым байтам файла: переименование или смена mtime не
 * меняют адрес артефакта, а любое изменение содержимого — меняет.
 */
object Sha256 {

    private const val BUFFER_SIZE = 64 * 1024

    /** Сырой 32-байтовый digest; нужен бинарным форматам, где hex не хранится. */
    fun digest(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(bytes)

    fun hash(bytes: ByteArray): String =
        HexFormat.of().formatHex(digest(bytes))

    fun hash(text: String): String =
        hash(text.toByteArray(StandardCharsets.UTF_8))

    fun hashFile(path: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        BufferedInputStream(Files.newInputStream(path), BUFFER_SIZE).use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) digest.update(buffer, 0, read)
            }
        }
        return HexFormat.of().formatHex(digest.digest())
    }
}
