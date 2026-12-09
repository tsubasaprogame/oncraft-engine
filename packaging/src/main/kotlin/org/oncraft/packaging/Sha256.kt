package org.oncraft.packaging

import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

/**
 * Lowercase hexadecimal SHA-256 used by [PortableManifest].
 *
 * The implementation is deliberately locale-independent: `String.format("%02x")` is avoided so
 * the manifest is identical regardless of the default locale.
 */
object Sha256 {
    private const val BUFFER_SIZE = 64 * 1024

    private val HEX = "0123456789abcdef".toCharArray()

    fun of(bytes: ByteArray): String = of(bytes.inputStream())

    fun ofFile(path: Path): String = Files.newInputStream(path).use { of(it) }

    fun of(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read > 0) digest.update(buffer, 0, read)
        }
        val hash = digest.digest()
        return buildString(hash.size * 2) {
            for (byte in hash) {
                val value = byte.toInt() and 0xff
                append(HEX[value ushr 4])
                append(HEX[value and 0x0f])
            }
        }
    }
}
