package org.oncraft.asset.pipeline

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class Sha256Test {

    @Test
    fun `known vector matches SHA-256`() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Sha256.hash("abc"),
        )
    }

    @Test
    fun `file hash ignores name and mtime but reacts to content`(@TempDir dir: Path) {
        val first = dir.resolve("first.bin")
        val second = dir.resolve("second.bin")
        Files.write(first, byteArrayOf(1, 2, 3))
        Files.write(second, byteArrayOf(1, 2, 3))
        Files.setLastModifiedTime(first, FileTime.fromMillis(1_000))
        Files.setLastModifiedTime(second, FileTime.fromMillis(2_000))

        assertEquals(Sha256.hashFile(first), Sha256.hashFile(second))

        Files.write(second, byteArrayOf(1, 2, 4))
        assertNotEquals(Sha256.hashFile(first), Sha256.hashFile(second))
    }

    @Test
    fun `hash is lowercase hex of fixed length`() {
        val hash = Sha256.hash("oncraft")

        assertEquals(64, hash.length)
        assertEquals(hash.lowercase(), hash)
    }
}
