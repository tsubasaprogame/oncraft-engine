package org.oncraft.app.source

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.core.errors.Result
import java.nio.file.Path
import kotlin.io.path.writeText

/**
 * Загрузка каркасов моделей из контента.
 *
 * Главное здесь — **устойчивость к одному битому файлу**: остальные модели
 * должны загрузиться. Иначе опечатка в одном каркасе, добавленном моддером,
 * отнимает у игрока все остальные.
 */
class FileModelSourceTest {

    @Test
    fun `missing directory is empty result not an error`(@TempDir dir: Path) {
        val result = FileModelSource(dir.resolve("nope")).load()

        assertTrue(result is Result.Success)
        assertTrue((result as Result.Success).value.isEmpty())
    }

    @Test
    fun `valid model is loaded`(@TempDir dir: Path) {
        dir.resolve("ship.json").writeText(
            """
            {
              "id": "ship",
              "vertices": [{"x":0,"y":0,"z":0},{"x":1,"y":0,"z":0}],
              "edges": [{"start":0,"end":1}]
            }
            """.trimIndent(),
        )

        val result = FileModelSource(dir).load()

        val models = (result as Result.Success).value
        assertEquals(1, models.size)
        assertEquals("ship", models.first().id)
        assertEquals(2, models.first().vertices.size)
        assertEquals(1, models.first().edges.size)
    }

    @Test
    fun `broken file is skipped but others load`(@TempDir dir: Path) {
        dir.resolve("good.json").writeText("""{"id":"good","vertices":[],"edges":[]}""")
        dir.resolve("bad.json").writeText("{ this is not json")

        val result = FileModelSource(dir).load()

        val models = (result as Result.Success).value
        assertEquals(1, models.size, "only the good model must survive")
        assertEquals("good", models.first().id)
    }

    @Test
    fun `non json files are ignored`(@TempDir dir: Path) {
        dir.resolve("notes.txt").writeText("hello")
        dir.resolve("ship.json").writeText("""{"id":"ship"}""")

        val models = (FileModelSource(dir).load() as Result.Success).value

        assertEquals(1, models.size)
    }

    @Test
    fun `file path instead of directory is a failure`(@TempDir dir: Path) {
        val file = dir.resolve("not-a-dir")
        file.writeText("x")

        val result = FileModelSource(file).load()

        assertTrue(result is Result.Failure)
    }
}
