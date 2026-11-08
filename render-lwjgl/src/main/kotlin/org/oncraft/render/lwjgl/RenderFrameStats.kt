package org.oncraft.render.lwjgl

data class RenderFrameStats(
    val candidates: Int = 0,
    val drawnInstances: Int = 0,
    val drawnTriangles: Long = 0,
    val drawSubmissions: Int = 0,
)
