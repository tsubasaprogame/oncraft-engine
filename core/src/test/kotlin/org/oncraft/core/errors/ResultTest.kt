package org.oncraft.core.errors

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ResultTest {

    @Test
    fun `Success returns value`() {
        val result: Result<String> = Result.Success("ok")
        assertTrue(result.isSuccess())
        assertFalse(result.isFailure())
        assertEquals("ok", result.getOrNull())
        assertEquals("ok", result.getOrThrow())
    }

    @Test
    fun `Failure returns error and null for getOrNull`() {
        val error = OnCraftError.ValidationError("bad")
        val result: Result<String> = Result.Failure(error)
        assertFalse(result.isSuccess())
        assertTrue(result.isFailure())
        assertNull(result.getOrNull())
    }

    @Test
    fun `Failure getOrThrow throws OnCraftError`() {
        val error = OnCraftError.EngineError("boom")
        val result: Result<String> = Result.Failure(error)
        assertThrows(OnCraftError.EngineError::class.java) {
            result.getOrThrow()
        }
    }
}
