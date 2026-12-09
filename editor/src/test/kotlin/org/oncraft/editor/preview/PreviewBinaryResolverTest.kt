package org.oncraft.editor.preview

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.io.TempDir

class PreviewBinaryResolverTest {

    @TempDir
    lateinit var temp: Path

    private fun file(relative: String): Path =
        writeBinary(temp.resolve(relative))

    @Test
    fun `explicit path wins even when it does not exist`() {
        val missing = temp.resolve("missing/oncraft-scene-preview.exe")
        assertEquals(
            missing,
            PreviewBinaryResolver.resolve(
                explicit = missing,
                property = file("property.exe").toString(),
                environment = file("environment.exe").toString(),
                workingDirectory = temp,
            ),
        )
    }

    @Test
    fun `property wins over environment`() {
        val property = file("property.exe")
        val environment = file("environment.exe")
        assertEquals(
            property,
            PreviewBinaryResolver.resolve(
                explicit = null,
                property = property.toString(),
                environment = environment.toString(),
                workingDirectory = temp,
            ),
        )
        assertEquals(
            environment,
            PreviewBinaryResolver.resolve(
                explicit = null,
                property = null,
                environment = environment.toString(),
                workingDirectory = temp,
            ),
        )
    }

    @Test
    fun `release candidate is preferred over debug`() {
        val release = file(PreviewBinaryResolver.RELEASE_CANDIDATE)
        file(PreviewBinaryResolver.DEBUG_CANDIDATE)

        assertEquals(
            release,
            PreviewBinaryResolver.resolve(
                explicit = null,
                property = null,
                environment = null,
                workingDirectory = temp,
            ),
        )
    }

    @Test
    fun `debug candidate is used when release is absent`() {
        val debug = file(PreviewBinaryResolver.DEBUG_CANDIDATE)
        assertEquals(
            debug,
            PreviewBinaryResolver.resolve(
                explicit = null,
                property = null,
                environment = null,
                workingDirectory = temp,
            ),
        )
    }

    @Test
    fun `missing binary resolves to null and describes the search`() {
        assertNull(
            PreviewBinaryResolver.resolve(
                explicit = null,
                property = " ",
                environment = null,
                workingDirectory = temp,
            ),
        )
        val description = PreviewBinaryResolver.describe(
            explicit = null,
            property = null,
            environment = null,
            workingDirectory = temp,
        )
        assertEquals(true, description.contains("release:"))
        assertEquals(true, description.contains("debug:"))
    }

    @Test
    fun `configured path must be a regular file`() {
        assertNull(
            PreviewBinaryResolver.resolve(
                explicit = null,
                property = temp.resolve("no-such-binary.exe").toString(),
                environment = null,
                workingDirectory = temp,
            ),
        )
    }

    @Test
    fun `files created for the test really exist`() {
        val created = file("sanity.exe")
        assertEquals(true, Files.isRegularFile(created))
    }
}
