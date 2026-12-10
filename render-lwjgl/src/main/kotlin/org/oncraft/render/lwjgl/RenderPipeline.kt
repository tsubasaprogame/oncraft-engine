package org.oncraft.render.lwjgl

enum class PipelineMode { AUTO, GPU, LEGACY }

data class RenderCapabilities(
    val compute: Boolean = false,
    val indexedIndirect: Boolean = false,
    val depthPyramid: Boolean = false,
    val meshShaders: Boolean = false,
) {
    fun gpuDriven(): Boolean = compute && indexedIndirect && depthPyramid
}

fun selectPipeline(
    requested: PipelineMode,
    candidates: Int,
    capabilities: RenderCapabilities,
): PipelineMode = when {
    requested == PipelineMode.LEGACY -> PipelineMode.LEGACY
    requested == PipelineMode.AUTO && candidates < 256 -> PipelineMode.LEGACY
    !capabilities.gpuDriven() && requested == PipelineMode.GPU ->
        throw IllegalArgumentException("GPU-driven requires compute, indirect and depth pyramid")
    !capabilities.gpuDriven() -> PipelineMode.LEGACY
    else -> PipelineMode.GPU
}
