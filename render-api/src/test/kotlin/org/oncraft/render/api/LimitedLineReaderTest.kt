package org.oncraft.render.api

import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class LimitedLineReaderTest {
    @Test
    fun `reads empty CRLF Unicode and final line without newline`() {
        // Arrange
        val reader = reader("\nпривет\r\nlast")

        // Act
        val lines = listOf(reader.readLine(), reader.readLine(), reader.readLine(), reader.readLine())

        // Assert
        assertEquals(listOf("", "привет", "last", null), lines)
    }

    @Test
    fun `accepts exactly the configured character limit`() {
        // Arrange
        val reader = reader("a".repeat(65_536) + "\n")

        // Act
        val line = reader.readLine()

        // Assert
        assertEquals(65_536, line?.length)
    }

    @Test
    fun `rejects line above limit and handles immediate eof`() {
        // Arrange
        val oversized = reader("a".repeat(65_537) + "\n")
        val empty = reader("")

        // Act
        val error = assertFailsWith<LineTooLongException> { oversized.readLine() }

        // Assert
        assertEquals("Input line exceeds 65536 characters", error.message)
        assertNull(empty.readLine())
    }

    private fun reader(value: String, limit: Int = 65_536) =
        LimitedLineReader(ByteArrayInputStream(value.toByteArray(Charsets.UTF_8)), limit)
}
