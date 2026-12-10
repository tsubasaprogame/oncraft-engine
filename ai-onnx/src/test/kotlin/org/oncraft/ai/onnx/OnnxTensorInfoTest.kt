package org.oncraft.ai.onnx

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class OnnxTensorInfoTest {

    @Test
    fun `metadata keeps names types and dynamic shapes`() {
        val info = OnnxTensorInfo("X", TensorType.FLOAT, listOf(-1L, 3L))

        assertEquals("X", info.name)
        assertEquals(TensorType.FLOAT, info.type)
        assertEquals(listOf(-1L, 3L), info.shape)
        assertEquals(2, info.rank)
        assertTrue(info.dynamic)
        assertTrue(info.isDynamic(0))
        assertTrue(!info.isDynamic(1))
    }

    @Test
    fun `scalar metadata has rank zero`() {
        val info = OnnxTensorInfo("scalar", TensorType.INT64, emptyList())

        assertEquals(0, info.rank)
        assertTrue(!info.dynamic)
    }

    @Test
    fun `invalid metadata is rejected`() {
        assertFailsWith<IllegalArgumentException> {
            OnnxTensorInfo(" ", TensorType.FLOAT, listOf(1L))
        }
        assertFailsWith<IllegalArgumentException> {
            OnnxTensorInfo("X", TensorType.FLOAT, listOf(-2L))
        }
        assertFailsWith<IllegalArgumentException> {
            OnnxTensorInfo("X", TensorType.FLOAT, List(9) { 1L })
        }
    }

    @Test
    fun `metadata shape is defensive`() {
        val shape = mutableListOf(1L, 3L)
        val info = OnnxTensorInfo("X", TensorType.FLOAT, shape)

        shape[0] = 9L

        assertEquals(listOf(1L, 3L), info.shape)
        assertFailsWith<UnsupportedOperationException> {
            (info.shape as MutableList<Long>)[0] = 9L
        }
    }

    @Test
    fun `error codes are stable`() {
        assertEquals(
            listOf(
                "MODEL_NOT_FOUND",
                "INVALID_MODEL",
                "SESSION",
                "INVALID_INPUT",
                "MISSING_INPUT",
                "UNKNOWN_INPUT",
                "INVALID_OUTPUT",
                "CLOSED",
                "NATIVE",
            ),
            OnnxErrorCode.values().map { it.name },
        )
        val exception = OnnxException(OnnxErrorCode.CLOSED, "closed")
        assertEquals("CLOSED", exception.stableCode)
    }
}
