package org.oncraft.ai.onnx

import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OnnxConfigTest {

    @Test
    fun `defaults are cpu friendly and serialized`() {
        val config = OnnxConfig()

        assertNull(config.modelPath)
        assertEquals(1, config.intraOpThreads)
        assertEquals(1, config.interOpThreads)
        assertEquals(OnnxOptimizationLevel.BASIC, config.optimizationLevel)
        assertEquals(OnnxExecutionMode.SEQUENTIAL, config.executionMode)
        assertTrue(config.memoryPattern)
    }

    @Test
    fun `path configuration is kept as supplied`() {
        val path = Path.of("models", "identity.onnx")
        val config = OnnxConfig(modelPath = path, intraOpThreads = 2, interOpThreads = 3)

        assertEquals(path, config.modelPath)
        assertEquals(2, config.intraOpThreads)
        assertEquals(3, config.interOpThreads)
    }

    @Test
    fun `blank model path is rejected`() {
        assertFailsWith<IllegalArgumentException> {
            OnnxConfig(modelPath = Path.of(""))
        }
    }

    @Test
    fun `thread counts must be positive`() {
        assertFailsWith<IllegalArgumentException> { OnnxConfig(intraOpThreads = 0) }
        assertFailsWith<IllegalArgumentException> { OnnxConfig(intraOpThreads = -1) }
        assertFailsWith<IllegalArgumentException> { OnnxConfig(interOpThreads = 0) }
        assertFailsWith<IllegalArgumentException> { OnnxConfig(interOpThreads = -1) }
    }

    @Test
    fun `optimization and execution enums expose the onnx levels`() {
        assertEquals(
            listOf("NONE", "BASIC", "EXTENDED", "ALL"),
            OnnxOptimizationLevel.values().map { it.name },
        )
        assertEquals(
            listOf("SEQUENTIAL", "PARALLEL"),
            OnnxExecutionMode.values().map { it.name },
        )
    }
}
