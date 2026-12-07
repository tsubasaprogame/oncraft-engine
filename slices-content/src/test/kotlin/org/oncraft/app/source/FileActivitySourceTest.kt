package org.oncraft.app.source

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.activity.model.Activity
import org.oncraft.core.errors.Result
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createFile
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FileActivitySourceTest {

    @Test
    fun `empty directory returns empty list`(@TempDir dir: Path) {
        val source = FileActivitySource(dir)
        val result = source.load()
        assertTrue(result is Result.Success)
        assertTrue((result as Result.Success).value.isEmpty())
    }

    @Test
    fun `missing directory returns empty list`(@TempDir dir: Path) {
        val missing = dir.resolve("nonexistent")
        val source = FileActivitySource(missing)
        val result = source.load()
        assertTrue(result is Result.Success)
        assertTrue((result as Result.Success).value.isEmpty())
    }

    @Test
    fun `loads one activity json`(@TempDir dir: Path) {
        val json = """
            {
              "id": "bounty_pirate_1",
              "kind": "WORK",
              "title": "Bounty",
              "steps": [
                {
                  "id": "s1",
                  "condition": {
                    "type": "KILL",
                    "factionId": "pirates",
                    "count": 3
                  }
                }
              ],
              "reward": { "credits": 500 },
              "source": "STATION",
              "repeatable": true
            }
        """.trimIndent()
        dir.resolve("bounty_pirate_1.json").writeText(json)

        val source = FileActivitySource(dir)
        val result = source.load()
        assertTrue(result is Result.Success)
        val activities = (result as Result.Success).value
        assertEquals(1, activities.size)
        assertEquals("bounty_pirate_1", activities[0].id)
        assertEquals(3, activities[0].steps[0].condition.count)
    }

    @Test
    fun `broken json skips file, does not crash`(@TempDir dir: Path) {
        dir.resolve("good.json").writeText("""
            {
              "id": "good",
              "kind": "WORK",
              "title": "Good",
              "steps": [{"id":"s1","condition":{"type":"WAIT","ticks":0}}],
              "source": "STATION"
            }
        """.trimIndent())
        dir.resolve("bad.json").writeText("{ this is not json")

        val source = FileActivitySource(dir)
        val result = source.load()
        assertTrue(result is Result.Success)
        val activities = (result as Result.Success).value
        assertEquals(1, activities.size)
        assertEquals("good", activities[0].id)
    }
}
