package org.oncraft.packaging

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path

/** Payload of one archive entry. Files are streamed; generated text is kept in memory. */
sealed interface EntryContent {
    fun openStream(): InputStream
    fun sizeBytes(): Long
}

class ByteContent(private val bytes: ByteArray) : EntryContent {
    override fun openStream(): InputStream = ByteArrayInputStream(bytes)

    override fun sizeBytes(): Long = bytes.size.toLong()
}

class FileContent(private val file: Path) : EntryContent {
    init {
        require(Files.isRegularFile(file)) { "Archive input is not a regular file: $file" }
    }

    override fun openStream(): InputStream = Files.newInputStream(file)

    override fun sizeBytes(): Long = Files.size(file)
}

/** A single file in the portable package, addressed by a forward-slash relative path. */
data class ArchiveEntry(val path: String, val content: EntryContent)
