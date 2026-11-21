package org.oncraft.render.lwjgl

import org.joml.Matrix4f
import org.joml.Vector3f
import org.lwjgl.opengl.GL33C
import org.lwjgl.system.MemoryStack
import java.io.Closeable

internal fun shouldAttemptModelLoad(modelId: String): Boolean = modelId.isNotBlank()

/** GL-thread owner of imported model meshes and their textures. */
class TexturedModelRenderer : Closeable {
    private val program = GlShaderProgram("render/model.vert", "render/model.frag")
    private val models = mutableMapOf<String, LoadedModel?>()
    var lastDrawStats = RenderFrameStats()
        private set
    private var closed = false

    fun draw(
        modelId: String,
        transform: MeshTransform,
        viewProjection: Matrix4f,
        lightDirection: Vector3f,
    ): Boolean {
        lastDrawStats = RenderFrameStats()
        if (closed || !shouldAttemptModelLoad(modelId)) return false
        val model = models.getOrPut(modelId) { loadModel(modelId) } ?: return false
        lastDrawStats = RenderFrameStats(drawnInstances = 1)
        program.use()
        program.setMatrix(program.uniform("uModel"), transform.model)
        program.setMatrix(program.uniform("uNormalMatrix"), transform.normal)
        program.setMatrix(program.uniform("uViewProjection"), viewProjection)
        program.setVector(program.uniform("uLightDirection"), lightDirection)
        program.setVector(program.uniform("uNightWarm"), Vector3f(1.0f, 0.55f, 0.20f))
        GL33C.glUniform1i(program.uniform("uBaseColor"), 0)
        GL33C.glUniform1i(program.uniform("uNight"), 1)
        model.primitives.forEach { primitive ->
            primitive.baseColor?.bind(0)
            model.night?.bind(1)
            GL33C.glUniform1i(program.uniform("uHasBaseColor"), if (primitive.baseColor != null) 1 else 0)
            GL33C.glUniform1i(program.uniform("uHasNight"), if (model.night != null) 1 else 0)
            val factor = primitive.material.baseColorFactor
            GL33C.glUniform4f(program.uniform("uBaseColorFactor"), factor[0], factor[1], factor[2], factor[3])
            GL33C.glUniform1f(program.uniform("uAlphaCutoff"), primitive.material.alphaCutoff)
            val alphaMode = when (primitive.material.alphaMode) {
                "MASK" -> 1
                "BLEND" -> 2
                else -> 0
            }
            GL33C.glUniform1i(program.uniform("uAlphaMode"), alphaMode)
            if (alphaMode == 2) {
                GL33C.glEnable(GL33C.GL_BLEND)
                GL33C.glBlendFunc(GL33C.GL_SRC_ALPHA, GL33C.GL_ONE_MINUS_SRC_ALPHA)
                GL33C.glDepthMask(false)
            }
            primitive.mesh.draw()
            lastDrawStats = lastDrawStats.copy(
                drawnTriangles = lastDrawStats.drawnTriangles + primitive.mesh.triangleCount,
                drawSubmissions = lastDrawStats.drawSubmissions + 1,
            )
            if (alphaMode == 2) {
                GL33C.glDepthMask(true)
                GL33C.glDisable(GL33C.GL_BLEND)
            }
        }
        GL33C.glBindVertexArray(0)
        return true
    }

    override fun close() {
        if (closed) return
        closed = true
        models.values.filterNotNull().forEach(LoadedModel::close)
        models.clear()
        program.close()
    }

    private fun loadModel(modelId: String): LoadedModel? = try {
        val data = ModelAssetLoader.load(modelId)
        val night = try {
            StbTexture.fromResource("models/$modelId/night.png")
        } catch (_: Throwable) {
            System.err.println("Night lights disabled for $modelId: night texture unavailable")
            null
        }
        try {
            LoadedModel(data.primitives.map { primitive ->
                LoadedPrimitive(
                    GpuPrimitive(primitive),
                    primitive.material,
                    primitive.material.baseColorTexture?.let { StbTexture.fromResource("models/$modelId/$it") },
                )
            }, night)
        } catch (failure: Throwable) {
            night?.close()
            throw failure
        }
    } catch (failure: Throwable) {
        System.err.println("Model $modelId unavailable: ${failure.message}")
        null
    }

    private class LoadedModel(val primitives: List<LoadedPrimitive>, val night: StbTexture?) : Closeable {
        override fun close() {
            primitives.forEach { it.close() }
            night?.close()
        }
    }

    private class LoadedPrimitive(
        val mesh: GpuPrimitive,
        val material: MaterialData,
        val baseColor: StbTexture?,
    ) : Closeable {
        override fun close() {
            baseColor?.close()
            mesh.close()
        }
    }

    private class GpuPrimitive(data: PrimitiveData) : Closeable {
        private val vao = GL33C.glGenVertexArrays()
        private val vbo = GL33C.glGenBuffers()
        private val ebo = GL33C.glGenBuffers()
        private val indexCount = data.indices.size
        val triangleCount: Int = indexCount / 3
        private var closed = false

        init {
            GL33C.glBindVertexArray(vao)
            val vertices = NativeGeometryBuffers.floats(data.vertices)
            val indices = NativeGeometryBuffers.ints(data.indices)
            try {
                GL33C.glBindBuffer(GL33C.GL_ARRAY_BUFFER, vbo)
                GL33C.glBufferData(GL33C.GL_ARRAY_BUFFER, vertices, GL33C.GL_STATIC_DRAW)
                GL33C.glBindBuffer(GL33C.GL_ELEMENT_ARRAY_BUFFER, ebo)
                GL33C.glBufferData(GL33C.GL_ELEMENT_ARRAY_BUFFER, indices, GL33C.GL_STATIC_DRAW)
            } finally {
                org.lwjgl.system.MemoryUtil.memFree(vertices)
                org.lwjgl.system.MemoryUtil.memFree(indices)
            }
            GL33C.glVertexAttribPointer(0, 3, GL33C.GL_FLOAT, false, 32, 0)
            GL33C.glEnableVertexAttribArray(0)
            GL33C.glVertexAttribPointer(1, 3, GL33C.GL_FLOAT, false, 32, 12)
            GL33C.glEnableVertexAttribArray(1)
            GL33C.glVertexAttribPointer(2, 2, GL33C.GL_FLOAT, false, 32, 24)
            GL33C.glEnableVertexAttribArray(2)
            GL33C.glBindVertexArray(0)
        }

        fun draw() {
            GL33C.glBindVertexArray(vao)
            GL33C.glDrawElements(GL33C.GL_TRIANGLES, indexCount, GL33C.GL_UNSIGNED_INT, 0)
        }

        override fun close() {
            if (closed) return
            closed = true
            GL33C.glDeleteBuffers(vbo)
            GL33C.glDeleteBuffers(ebo)
            GL33C.glDeleteVertexArrays(vao)
        }
    }
}
