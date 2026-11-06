package org.oncraft.render.lwjgl

import org.joml.Matrix4f
import org.joml.Vector3f
import org.lwjgl.opengl.GL33C
import org.lwjgl.system.MemoryStack
import java.io.Closeable
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Native Procedural Terrains cloud shell: baked 3D noise + cubemap weather + low-res raymarch. */
class VolumetricCloudRenderer : Closeable {
    private val noise = CloudNoiseVolumes()
    private val weather = CubeWeatherField(256)
    private val cloudProgram = GlShaderProgram("render/cloud.vert", "render/cloud.frag")
    private val compositeProgram = GlShaderProgram("render/fullscreen.vert", "render/cloud-composite.frag")
    private val shell = CloudShell()
    private val lowFramebuffer = GL33C.glGenFramebuffers()
    private var lowTexture = 0
    private var baseWidth = 1
    private var baseHeight = 1
    private var lowWidth = 0
    private var lowHeight = 0
    private var closed = false

    fun resize(width: Int, height: Int) {
        baseWidth = width.coerceAtLeast(1)
        baseHeight = height.coerceAtLeast(1)
    }

    fun draw(
        cameraPosition: Vector3f,
        view: Matrix4f,
        projection: Matrix4f,
        planetTransform: MeshTransform,
        lightDirection: Vector3f,
        tick: Long,
        quality: CloudQuality = CloudQuality.BALANCED,
    ) {
        if (closed) return
        ensureTarget(quality)
        val time = tick / 30f
        weather.update(time * 0.0021f, noise.blitter)
        val viewProjection = Matrix4f(projection).mul(view)
        val inverseModel = Matrix4f(planetTransform.model).invert()
        val cameraLocal = inverseModel.transformPosition(Vector3f(cameraPosition))
        val sunLocal = inverseModel.transformDirection(Vector3f(lightDirection)).negate().normalize()
        CloudGlState().use {
            GL33C.glBindFramebuffer(GL33C.GL_FRAMEBUFFER, lowFramebuffer)
            GL33C.glViewport(0, 0, lowWidth, lowHeight)
            GL33C.glClearColor(0f, 0f, 0f, 0f)
            GL33C.glClear(GL33C.GL_COLOR_BUFFER_BIT)
            GL33C.glDisable(GL33C.GL_DEPTH_TEST)
            GL33C.glDepthMask(false)
            GL33C.glEnable(GL33C.GL_CULL_FACE)
            GL33C.glCullFace(GL33C.GL_BACK)
            GL33C.glEnable(GL33C.GL_BLEND)
            GL33C.glBlendFunc(GL33C.GL_SRC_ALPHA, GL33C.GL_ONE_MINUS_SRC_ALPHA)
            cloudProgram.use()
            cloudProgram.setMatrix(cloudProgram.uniform("uModel"), planetTransform.model)
            cloudProgram.setMatrix(cloudProgram.uniform("uViewProjection"), viewProjection)
            noise.bind(0, 1)
            weather.bind(2, 3)
            GL33C.glUniform1i(cloudProgram.uniform("uCloudNoise"), 0)
            GL33C.glUniform1i(cloudProgram.uniform("uCloudErosion"), 1)
            GL33C.glUniform1i(cloudProgram.uniform("uWeatherMap"), 2)
            GL33C.glUniform1i(cloudProgram.uniform("uWeatherMapNext"), 3)
            GL33C.glUniform3f(cloudProgram.uniform("uCameraLocal"), cameraLocal.x, cameraLocal.y, cameraLocal.z)
            GL33C.glUniform3f(cloudProgram.uniform("uSunDir"), sunLocal.x, sunLocal.y, sunLocal.z)
            GL33C.glUniform1f(cloudProgram.uniform("uWeatherBlend"), weather.blend)
            GL33C.glUniform1f(cloudProgram.uniform("uCloudSteps"), quality.steps.toFloat())
            GL33C.glUniform1f(cloudProgram.uniform("uCloudTop"), 1.033f)
            GL33C.glUniform1f(cloudProgram.uniform("uCloudBottom"), 1.008f)
            GL33C.glUniform1f(cloudProgram.uniform("uGroundRadius"), 1f)
            val rotation = time * 0.0035f
            GL33C.glUniform2f(cloudProgram.uniform("uCloudRotCS"), cos(rotation), sin(rotation))
            GL33C.glUniform3f(cloudProgram.uniform("uCloudWind"),
                time * 0.004f, time * 0.0012f, time * -0.0024f)
            setSourceUniforms()
            shell.draw()
            GL33C.glDepthMask(true)

            GL33C.glBindFramebuffer(GL33C.GL_FRAMEBUFFER, 0)
            GL33C.glViewport(0, 0, baseWidth, baseHeight)
            GL33C.glDisable(GL33C.GL_CULL_FACE)
            GL33C.glDisable(GL33C.GL_DEPTH_TEST)
            GL33C.glEnable(GL33C.GL_BLEND)
            GL33C.glBlendFunc(GL33C.GL_ONE, GL33C.GL_ONE_MINUS_SRC_ALPHA)
            compositeProgram.use()
            GL33C.glActiveTexture(GL33C.GL_TEXTURE0)
            GL33C.glBindTexture(GL33C.GL_TEXTURE_2D, lowTexture)
            GL33C.glUniform1i(compositeProgram.uniform("uCloud"), 0)
            GL33C.glUniform2f(compositeProgram.uniform("uLowTexel"), 1f / lowWidth, 1f / lowHeight)
            noise.blitter.draw()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        if (lowTexture != 0) GL33C.glDeleteTextures(lowTexture)
        GL33C.glDeleteFramebuffers(lowFramebuffer)
        shell.close()
        compositeProgram.close()
        cloudProgram.close()
        weather.close()
        noise.close()
    }

    private fun setSourceUniforms() {
        val thickness = 0.025f
        val billow = sqrt(thickness * 0.009f)
        val shape = 1f / (billow * 1.6f)
        GL33C.glUniform1f(cloudProgram.uniform("uCloudShapeFreq"), shape)
        GL33C.glUniform1f(cloudProgram.uniform("uCloudDetailFreq"), shape * 4.1f)
        GL33C.glUniform1f(cloudProgram.uniform("uCloudCellFreq"), 0.33f / (thickness * 1.6f))
        GL33C.glUniform1f(cloudProgram.uniform("uCloudShear"), 0.25f * thickness * 2.2f)
        GL33C.glUniform1f(cloudProgram.uniform("uCloudCoverage"), 0.42f)
        GL33C.glUniform1f(cloudProgram.uniform("uCloudSoftness"), 0.24f)
        GL33C.glUniform1f(cloudProgram.uniform("uCloudDensity"), 0.75f)
        GL33C.glUniform1f(cloudProgram.uniform("uCloudDetail"), 0.7f)
        GL33C.glUniform1f(cloudProgram.uniform("uCloudTowering"), 0.55f)
        GL33C.glUniform1f(cloudProgram.uniform("uCloudSilver"), 1f)
        GL33C.glUniform1f(cloudProgram.uniform("uCloudNoiseType"), 0f)
        GL33C.glUniform1f(cloudProgram.uniform("uExposure"), 1f)
        GL33C.glUniform3f(cloudProgram.uniform("uCloudVariationOffset"), 0f, 0f, 0f)
        GL33C.glUniform3f(cloudProgram.uniform("uCloudColor"), 1f, 1f, 1f)
        GL33C.glUniform3f(cloudProgram.uniform("uCloudSkyTint"), 0.78f, 0.84f, 0.95f)
        GL33C.glUniform3f(cloudProgram.uniform("uSunLight"), 6f, 5.64f, 4.92f)
        GL33C.glUniform3f(cloudProgram.uniform("uSkyTop"), 0.22f, 0.28f, 0.37f)
        GL33C.glUniform3f(cloudProgram.uniform("uSkyBottom"), 0.16f, 0.19f, 0.26f)
    }

    private fun ensureTarget(quality: CloudQuality) {
        val width = (baseWidth * quality.framebufferScale).toInt().coerceAtLeast(1)
        val height = (baseHeight * quality.framebufferScale).toInt().coerceAtLeast(1)
        if (width == lowWidth && height == lowHeight) return
        GlFramebufferScope().use {
            if (lowTexture != 0) GL33C.glDeleteTextures(lowTexture)
            lowWidth = width
            lowHeight = height
            lowTexture = GL33C.glGenTextures()
            GL33C.glBindTexture(GL33C.GL_TEXTURE_2D, lowTexture)
            GL33C.glTexImage2D(GL33C.GL_TEXTURE_2D, 0, GL33C.GL_RGBA8, width, height, 0,
                GL33C.GL_RGBA, GL33C.GL_UNSIGNED_BYTE, null as java.nio.ByteBuffer?)
            GL33C.glTexParameteri(GL33C.GL_TEXTURE_2D, GL33C.GL_TEXTURE_MIN_FILTER, GL33C.GL_LINEAR)
            GL33C.glTexParameteri(GL33C.GL_TEXTURE_2D, GL33C.GL_TEXTURE_MAG_FILTER, GL33C.GL_LINEAR)
            GL33C.glTexParameteri(GL33C.GL_TEXTURE_2D, GL33C.GL_TEXTURE_WRAP_S, GL33C.GL_CLAMP_TO_EDGE)
            GL33C.glTexParameteri(GL33C.GL_TEXTURE_2D, GL33C.GL_TEXTURE_WRAP_T, GL33C.GL_CLAMP_TO_EDGE)
            GL33C.glBindFramebuffer(GL33C.GL_FRAMEBUFFER, lowFramebuffer)
            GL33C.glFramebufferTexture2D(GL33C.GL_FRAMEBUFFER, GL33C.GL_COLOR_ATTACHMENT0,
                GL33C.GL_TEXTURE_2D, lowTexture, 0)
            check(GL33C.glCheckFramebufferStatus(GL33C.GL_FRAMEBUFFER) == GL33C.GL_FRAMEBUFFER_COMPLETE) {
                "Incomplete low-resolution cloud framebuffer"
            }
        }
    }

    private class CloudShell : Closeable {
        private val vao = GL33C.glGenVertexArrays()
        private val vbo = GL33C.glGenBuffers()
        private val ebo = GL33C.glGenBuffers()
        private val indexCount: Int
        private var closed = false

        init {
            val mesh = Mesh.sphere(64, 48)
            indexCount = mesh.indices.size
            GL33C.glBindVertexArray(vao)
            NativeGeometryBuffers.cloudShell().use { buffers ->
                GL33C.glBindBuffer(GL33C.GL_ARRAY_BUFFER, vbo)
                GL33C.glBufferData(GL33C.GL_ARRAY_BUFFER, buffers.vertices, GL33C.GL_STATIC_DRAW)
                GL33C.glBindBuffer(GL33C.GL_ELEMENT_ARRAY_BUFFER, ebo)
                GL33C.glBufferData(GL33C.GL_ELEMENT_ARRAY_BUFFER, buffers.indices, GL33C.GL_STATIC_DRAW)
            }
            GL33C.glVertexAttribPointer(0, 3, GL33C.GL_FLOAT, false, 24, 0)
            GL33C.glEnableVertexAttribArray(0)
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
