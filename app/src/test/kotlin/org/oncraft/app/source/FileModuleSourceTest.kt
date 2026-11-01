package org.oncraft.app.source

import org.oncraft.core.errors.Result
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FileModuleSourceTest {

    private val tmpDirs = mutableListOf<Path>()

    @AfterTest
    fun cleanup() {
        tmpDirs.forEach { dir ->
            dir.toFile().deleteRecursively()
        }
    }

    private fun newTempDir(): Path {
        val d = createTempDirectory("module-test")
        tmpDirs.add(d)
        return d
    }

    @Test
    fun `missing directory returns empty success`() {
        val dir = newTempDir().resolve("does-not-exist")
        val result = FileModuleSource(dir).load()
        assertTrue(result is Result.Success)
        assertTrue((result as Result.Success).value.isEmpty())
    }

    @Test
    fun `empty directory returns empty success`() {
        val dir = newTempDir()
        val result = FileModuleSource(dir).load()
        assertTrue(result is Result.Success)
        assertTrue((result as Result.Success).value.isEmpty())
    }

    @Test
    fun `loads valid json module`() {
        val dir = newTempDir()
        dir.resolve("laser.json").writeText("""
            {
              "id": "laser_test",
              "name": "Laser",
              "type": "WEAPON",
              "weaponSpec": { "damage": 8, "range": 40 }
            }
        """.trimIndent())
        val result = FileModuleSource(dir).load()
        assertTrue(result is Result.Success)
        val modules = (result as Result.Success).value
        assertEquals(1, modules.size)
        assertEquals("laser_test", modules[0].id)
    }

    @Test
    fun `broken json skipped with warning`() {
        val dir = newTempDir()
        dir.resolve("bad.json").writeText("{ this is not json }")
        dir.resolve("good.json").writeText("""
            { "id": "ok", "name": "OK", "type": "SHIELD" }
        """.trimIndent())
        val result = FileModuleSource(dir).load()
        assertTrue(result is Result.Success)
        val modules = (result as Result.Success).value
        assertEquals(1, modules.size)
        assertEquals("ok", modules[0].id)
    }

    @Test
    fun `non-json files ignored`() {
        val dir = newTempDir()
        dir.resolve("readme.txt").writeText("not a module")
        dir.resolve("data.bin").writeText("binary")
        val result = FileModuleSource(dir).load()
        assertTrue(result is Result.Success)
        assertTrue((result as Result.Success).value.isEmpty())
    }

    @Test
    fun `non-directory path returns failure`() {
        val dir = newTempDir()
        val file = dir.resolve("not-a-dir.txt")
        file.writeText("hello")
        val result = FileModuleSource(file).load()
        assertTrue(result is Result.Failure)
    }
}
