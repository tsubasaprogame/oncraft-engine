package org.oncraft.content.validator

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class AudioIdValidatorTest {
    @Test
    fun `existing audio id produces no issues`() {
        val refs = listOf(AudioIdValidator.AudioRef("activity:test", "music", "audio/music/theme.ogg"))

        val issues = AudioIdValidator.validate(refs, setOf("audio/music/theme.ogg"))

        assertTrue(issues.isEmpty())
    }

    @Test
    fun `missing audio id reports its content source`() {
        val refs = listOf(AudioIdValidator.AudioRef("activity:test", "music", "audio/music/missing.ogg"))

        val issue = AudioIdValidator.validate(refs, setOf("audio/music/theme.ogg")).single()

        assertEquals(Severity.ERROR, issue.severity)
        assertEquals("activity:test", issue.source)
        assertTrue(issue.message.contains("audio/music/missing.ogg"))
    }

    @Test
    fun `empty asset manifest warns instead of reporting every id as broken`() {
        val refs = listOf(AudioIdValidator.AudioRef("activity:test", "music", "audio/music/theme.ogg"))

        val issue = AudioIdValidator.validate(refs, emptySet()).single()

        assertEquals(Severity.WARNING, issue.severity)
    }

    @Test
    fun `content scan finds nested audio ids and checks actual files`(@TempDir temp: Path) {
        val content = temp.resolve("content")
        val assets = content.resolve("assets")
        content.resolve("activities").createDirectories()
        assets.resolve("audio/ui").createDirectories()
        Files.createFile(assets.resolve("audio/ui/click.wav"))
        content.resolve("activities/test.json").writeText(
            """
            {
              "click": "audio/ui/click.wav",
              "playlist": ["audio/music/missing.ogg"],
              "image": "images/ignored.png"
            }
            """.trimIndent(),
        )

        val issues = AudioIdValidator.validateContent(content, assets)

        assertEquals(1, issues.size)
        assertEquals(Severity.ERROR, issues.single().severity)
        assertEquals("audio/music/missing.ogg", issues.single().value)
        assertTrue(issues.single().source.contains("activities/test.json"))
    }
}
