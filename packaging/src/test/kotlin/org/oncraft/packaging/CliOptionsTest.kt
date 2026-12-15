package org.oncraft.packaging

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CliOptionsTest {
    @Test
    fun `parses value pairs for packaging and runtime CLI options`() {
        val options = parseOptions(
            arrayOf(
                "--output", "dist/game.zip",
                "--runtime-image", "build/runtime-image",
                "--version", "1.2.3",
            ),
        )

        assertEquals(
            mapOf(
                "output" to "dist/game.zip",
                "runtime-image" to "build/runtime-image",
                "version" to "1.2.3",
            ),
            options,
        )
        assertEquals("build/runtime-image", requireOption(options, "runtime-image"))
    }

    @Test
    fun `rejects malformed, duplicate and missing options`() {
        assertFailsWith<IllegalArgumentException> { parseOptions(arrayOf("output", "x")) }
        assertFailsWith<IllegalArgumentException> { parseOptions(arrayOf("--output")) }
        assertFailsWith<IllegalArgumentException> {
            parseOptions(arrayOf("--output", "a", "--output", "b"))
        }
        val error = assertFailsWith<IllegalArgumentException> {
            requireOption(emptyMap(), "runtime-image")
        }
        assertTrue(error.message!!.contains("--runtime-image"), error.message)
    }
}
