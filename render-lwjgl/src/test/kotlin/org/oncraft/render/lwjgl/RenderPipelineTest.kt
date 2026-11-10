package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RenderPipelineTest {
    private val gpu = RenderCapabilities(
        compute = true,
        indexedIndirect = true,
        depthPyramid = true,
        meshShaders = false,
    )

    @Test
    fun `auto selects by support and candidate count`() {
        assertEquals(PipelineMode.GPU, selectPipeline(PipelineMode.AUTO, 2000, gpu))
        assertEquals(PipelineMode.LEGACY, selectPipeline(PipelineMode.AUTO, 20, gpu))
        assertEquals(PipelineMode.LEGACY, selectPipeline(PipelineMode.LEGACY, 2000, gpu))
    }

    @Test
    fun `explicit gpu rejects unsupported backend`() {
        assertFailsWith<IllegalArgumentException> {
            selectPipeline(PipelineMode.GPU, 2000, RenderCapabilities())
        }
    }

    @Test
    fun `auto falls back when gpu driven is unsupported`() {
        val capabilities = RenderCapabilities(compute = true, indexedIndirect = true)

        assertEquals(PipelineMode.LEGACY, selectPipeline(PipelineMode.AUTO, 2000, capabilities))
    }

    @Test
    fun `gpu support requires every mandatory capability`() {
        val incomplete = listOf(
            RenderCapabilities(compute = true),
            RenderCapabilities(compute = true, indexedIndirect = true),
        )

        incomplete.forEach { capabilities ->
            assertFailsWith<IllegalArgumentException> {
                selectPipeline(PipelineMode.GPU, 2000, capabilities)
            }
        }
    }
}
