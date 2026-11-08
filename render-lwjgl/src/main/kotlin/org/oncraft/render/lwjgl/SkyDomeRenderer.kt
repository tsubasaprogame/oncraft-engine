package org.oncraft.render.lwjgl

import org.joml.Matrix4f
import org.joml.Vector3f
import org.lwjgl.opengl.GL33C.*
import org.lwjgl.stb.STBImage.*
import org.lwjgl.system.MemoryUtil
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.file.Path
import kotlin.math.min

/** Direction-based sky with optional depth-map displacement from camera translation. */
class SkyDomeRenderer private constructor(
    background: DecodedImage?,
    nebula0: DecodedImage?,
    nebula1: DecodedImage?,
    nebula2: DecodedImage?,
    galaxy: DecodedImage?,
    private val profileStore: SkyProfileStore,
    repeatNebulaS: Boolean = false,
) : Closeable {
    internal var vao = 0; private set
    internal var texture = 0; private set
    internal var nebulaTexture0 = 0; private set
    internal var nebulaTexture1 = 0; private set
    internal var nebulaTexture2 = 0; private set
    internal var galaxyTexture = 0; private set
    internal var program = 0; private set
    private var closed = false
    private val locations = mutableMapOf<String, Int>()
    private val rotationView = Matrix4f()
    private val inverse = Matrix4f()
    private val cameraInverse = Matrix4f()
    private val cameraForward = Vector3f()
    private val cameraPosition = Vector3f()
    private val matrix = MemoryUtil.memAllocFloat(16)

    init {
        val previousProgram = glGetInteger(GL_CURRENT_PROGRAM)
        try {
            if (background != null) texture = uploadTexture(background, repeatS = true)
            if (nebula0 != null) nebulaTexture0 = uploadTexture(nebula0, repeatS = repeatNebulaS)
            if (nebula1 != null) nebulaTexture1 = uploadTexture(nebula1, repeatS = repeatNebulaS)
            if (nebula2 != null) nebulaTexture2 = uploadTexture(nebula2, repeatS = repeatNebulaS)
            if (galaxy != null) galaxyTexture = uploadTexture(galaxy, repeatS = false)
            program = createProgram()
            glUseProgram(program)
            glUniform1i(uniform("uTexture"), 0)
            glUniform1i(uniform("uNebula0"), 1)
            glUniform1i(uniform("uNebula1"), 2)
            glUniform1i(uniform("uNebula2"), 3)
            glUniform1i(uniform("uGalaxyTexture"), 4)
            glUniform2f(
                uniform("uNebulaEnabled"),
                if (nebulaTexture0 == 0) 0f else 1f,
                if (nebulaTexture1 == 0) 0f else 1f,
            )
            glUseProgram(previousProgram)
            vao = glGenVertexArrays()
        } catch (failure: Throwable) { close(); throw failure }
    }

    fun draw(view: Matrix4f, projection: Matrix4f, options: SkyOptions, tick: Long = 0L) {
        if (closed || !options.skyEnabled) return
        val profile = profileStore.current()
        val missingBackground = options.mode != SkyMode.PROCEDURAL && texture == 0
        val missingLayer = options.mode == SkyMode.LAYERED &&
            (nebulaTexture0 == 0 || nebulaTexture1 == 0 || nebulaTexture2 == 0 ||
                (profile.layeredSky.galaxy.enabled && galaxyTexture == 0))
        if (missingBackground || missingLayer) return
        val previousProgram = glGetInteger(GL_CURRENT_PROGRAM)
        cameraInverse.set(view).invert()
        cameraPosition.set(cameraInverse.m30(), cameraInverse.m31(), cameraInverse.m32())
        rotationView.set(view).setTranslation(0f, 0f, 0f)
        inverse.set(projection).mul(rotationView).invert()
        cameraForward.set(viewForward(view))
        glUseProgram(program); matrix.clear()
        glUniformMatrix4fv(uniform("uInverseViewProjection"), false, inverse.get(matrix))
        glUniform1f(uniform("uBrightness"), options.brightness)
        glUniform1f(uniform("uSaturation"), options.saturation)
        glUniform1f(uniform("uTimeSeconds"), tick / 30f * profile.animationSpeed)
        glUniform1i(uniform("uMode"), when (options.mode) {
            SkyMode.PROCEDURAL -> 1
            SkyMode.LAYERED -> 2
            SkyMode.TEXTURE -> 0
        })
        glUniform1i(uniform("uQuality"), if (options.quality == SkyQuality.LITE) 1 else 0)
        glUniform3f(uniform("uViewForward"), cameraForward.x, cameraForward.y, cameraForward.z)
        glUniform3f(uniform("uCameraPosition"), cameraPosition.x, cameraPosition.y, cameraPosition.z)
        if (options.mode != SkyMode.TEXTURE) uploadProfile(profile, options.quality, options.mode)
        glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, texture)
        glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, nebulaTexture0)
        glActiveTexture(GL_TEXTURE2); glBindTexture(GL_TEXTURE_2D, nebulaTexture1)
        glActiveTexture(GL_TEXTURE3); glBindTexture(GL_TEXTURE_2D, nebulaTexture2)
        glActiveTexture(GL_TEXTURE4); glBindTexture(GL_TEXTURE_2D, galaxyTexture)
        glDisable(GL_DEPTH_TEST); glDepthMask(false)
        glBindVertexArray(vao); glDrawArrays(GL_TRIANGLES, 0, 3); glBindVertexArray(0)
        glDepthMask(true); glEnable(GL_DEPTH_TEST)
        for (unit in 4 downTo 0) {
            glActiveTexture(GL_TEXTURE0 + unit); glBindTexture(GL_TEXTURE_2D, 0)
        }
        glUseProgram(previousProgram)
    }

    private fun uploadProfile(profile: SkyProfile, quality: SkyQuality, mode: SkyMode) {
        glUniform1f(uniform("uSkySeed"), profile.seed.toFloat())
        glUniform1f(uniform("uNebulaIntensity"), profile.nebulaIntensity)
        glUniform1f(uniform("uStarIntensity"), profile.starIntensity)
        glUniform1f(uniform("uParallaxStrength"), profile.parallaxStrength)
        val palette = profile.palette
        intArrayOf(
            palette.void, palette.shadow, palette.mid, palette.core,
            palette.accent, palette.starWarm, palette.starCool,
        ).forEachIndexed { index, color ->
            glUniform3f(uniform("uPalette[$index]"), color.red(), color.green(), color.blue())
        }

        val nebulaCount = min(profile.nebulaLayers.size, if (quality == SkyQuality.LITE) 2 else MAX_NEBULA_LAYERS)
        glUniform1i(uniform("uNebulaCount"), nebulaCount)
        for (index in 0 until MAX_NEBULA_LAYERS) {
            val layer = profile.nebulaLayers.getOrNull(index)
            glUniform4f(uniform("uNebulaA[$index]"),
                layer?.depth ?: 1f, layer?.parallax ?: 0f, layer?.scale ?: 1f, layer?.density ?: 0f)
            glUniform4f(uniform("uNebulaB[$index]"),
                layer?.opacity ?: 0f, layer?.warp ?: 0f, layer?.detail?.toFloat() ?: 1f,
                layer?.rotationDegreesPerSecond ?: 0f)
            glUniform4f(uniform("uNebulaC[$index]"),
                layer?.driftPerSecond?.component(0) ?: 0f,
                layer?.driftPerSecond?.component(1) ?: 0f,
                layer?.driftPerSecond?.component(2) ?: 0f,
                layer?.evolutionSpeed ?: 0f)
            glUniform4f(uniform("uNebulaD[$index]"),
                layer?.colorWeights?.component(0) ?: 0f,
                layer?.colorWeights?.component(1) ?: 0f,
                layer?.colorWeights?.component(2) ?: 0f,
                if (layer?.enabled == true) 1f else 0f)

            val layered = profile.layeredSky.layers.getOrNull(index)
            glUniform4f(uniform("uLayeredA[$index]"), layered?.depth ?: 1f, layered?.opacity ?: 0f,
                layered?.rotationDegreesPerSecond ?: 0f, if (layered?.enabled == true) 1f else 0f)
            glUniform4f(uniform("uLayeredB[$index]"), layered?.driftPerSecond?.component(0) ?: 0f,
                layered?.driftPerSecond?.component(1) ?: 0f, layered?.driftPerSecond?.component(2) ?: 0f,
                if (layered?.blend == LayeredBlend.ADDITIVE) 1f else 0f)
        }
        glUniform1iv(uniform("uLayeredOrder"), layeredCompositionOrder(profile.layeredSky).toIntArray())

        val stars = if (mode == SkyMode.LAYERED) profile.layeredSky.stars else profile.starLayers
        glUniform1i(uniform("uStarCount"), min(stars.size, MAX_STAR_LAYERS))
        for (index in 0 until MAX_STAR_LAYERS) {
            val layer = stars.getOrNull(index)
            glUniform4f(uniform("uStarA[$index]"),
                layer?.density ?: 0f, layer?.size ?: 1f, layer?.brightness ?: 0f, layer?.depth ?: 1f)
            glUniform4f(uniform("uStarB[$index]"),
                layer?.parallax ?: 0f, layer?.rotationDegreesPerSecond ?: 0f,
                layer?.seedOffset?.toFloat() ?: 0f, if (layer?.enabled == true) 1f else 0f)
            glUniform4f(uniform("uStarC[$index]"),
                layer?.driftPerSecond?.component(0) ?: 0f,
                layer?.driftPerSecond?.component(1) ?: 0f,
                layer?.driftPerSecond?.component(2) ?: 0f, 0f)
        }

        if (mode == SkyMode.LAYERED) {
            val galaxy = profile.layeredSky.galaxy
            glUniform4f(uniform("uGalaxyA"), galaxy.center.component(0), galaxy.center.component(1),
                galaxy.center.component(2), if (galaxy.enabled) 1f else 0f)
            glUniform4f(uniform("uGalaxyB"), galaxy.depth, 0f, galaxy.angularSizeDegrees, galaxy.tiltDegrees)
            glUniform4f(uniform("uGalaxyC"), galaxy.rollDegrees, 0f, 0f, galaxy.opacity)
            glUniform4f(uniform("uGalaxyD"), 0f, 0f, galaxy.rotationDegreesPerSecond, 0f)
            glUniform4f(uniform("uGalaxyE"), galaxy.driftPerSecond.component(0),
                galaxy.driftPerSecond.component(1), galaxy.driftPerSecond.component(2), 0f)
        } else {
            val galaxy = profile.galaxy
            glUniform4f(uniform("uGalaxyA"), galaxy.center[0], galaxy.center[1], galaxy.center[2],
                if (galaxy.enabled) 1f else 0f)
            glUniform4f(uniform("uGalaxyB"), galaxy.depth, galaxy.parallax,
                galaxy.angularSizeDegrees, galaxy.tiltDegrees)
            glUniform4f(uniform("uGalaxyC"), galaxy.rollDegrees, galaxy.arms.toFloat(), galaxy.twist, galaxy.core)
            glUniform4f(uniform("uGalaxyD"), galaxy.disk, galaxy.dust,
                galaxy.rotationDegreesPerSecond, galaxy.seedOffset.toFloat())
            glUniform4f(uniform("uGalaxyE"), galaxy.driftPerSecond[0], galaxy.driftPerSecond[1], galaxy.driftPerSecond[2], 0f)
        }
    }

    private fun List<Float>.component(index: Int): Float = getOrElse(index) { 0f }
    private fun Int.red() = ((this shr 16) and 0xFF) / 255f
    private fun Int.green() = ((this shr 8) and 0xFF) / 255f
    private fun Int.blue() = (this and 0xFF) / 255f

    override fun close() {
        if (closed) return
        closed = true
        if (vao != 0) glDeleteVertexArrays(vao)
        if (texture != 0) glDeleteTextures(texture)
        if (nebulaTexture0 != 0) glDeleteTextures(nebulaTexture0)
        if (nebulaTexture1 != 0) glDeleteTextures(nebulaTexture1)
        if (nebulaTexture2 != 0) glDeleteTextures(nebulaTexture2)
        if (galaxyTexture != 0) glDeleteTextures(galaxyTexture)
        if (program != 0) glDeleteProgram(program)
        vao = 0; texture = 0; nebulaTexture0 = 0; nebulaTexture1 = 0
        nebulaTexture2 = 0; galaxyTexture = 0; program = 0
        MemoryUtil.memFree(matrix)
    }

    private fun uniform(name: String): Int = locations.getOrPut(name) {
        glGetUniformLocation(program, name).also { check(it >= 0) { "Missing sky shader uniform: $name" } }
    }

    private fun createProgram(): Int {
        val vertex = compile(GL_VERTEX_SHADER, "/render/sky.vert")
        val fragment = try { compile(GL_FRAGMENT_SHADER, "/render/sky.frag") }
        catch (failure: Throwable) { glDeleteShader(vertex); throw failure }
        val linked = glCreateProgram()
        try {
            glAttachShader(linked, vertex); glAttachShader(linked, fragment); glLinkProgram(linked)
            check(glGetProgrami(linked, GL_LINK_STATUS) != GL_FALSE) { glGetProgramInfoLog(linked) }
            return linked
        } catch (failure: Throwable) { glDeleteProgram(linked); throw failure }
        finally { glDeleteShader(vertex); glDeleteShader(fragment) }
    }

    private fun compile(type: Int, path: String): Int {
        val source = requireNotNull(javaClass.getResource(path)) { "Missing shader $path" }.readText()
        val shader = glCreateShader(type)
        glShaderSource(shader, source); glCompileShader(shader)
        if (glGetShaderi(shader, GL_COMPILE_STATUS) == GL_FALSE) {
            val log = glGetShaderInfoLog(shader); glDeleteShader(shader); error("$path: $log")
        }
        return shader
    }

    private data class DecodedImage(val pixels: ByteBuffer, val width: Int, val height: Int)

    companion object {
        internal fun viewForward(view: Matrix4f): Vector3f = Vector3f(
            -view.m02(), -view.m12(), -view.m22(),
        ).normalize()

        fun fromResources(options: SkyOptions = SkyOptions()): SkyDomeRenderer {
            val store = SkyProfileStore(
                SkyProfileLoader.default(), options.profilePath?.let(Path::of), options.watchProfile,
            )
            if (options.mode == SkyMode.PROCEDURAL) return SkyDomeRenderer(null, null, null, null, null, store)
            if (options.mode == SkyMode.LAYERED) {
                val images = listOf(
                    decode("/render/layered/far-haze.png"),
                    decode("/render/layered/main-emission.png"),
                    decode("/render/layered/dust.png"),
                    decode("/render/layered/near-filaments.png"),
                    decode("/render/layered/galaxy.png"),
                )
                return try {
                    SkyDomeRenderer(images[0], images[1], images[2], images[3], images[4], store, repeatNebulaS = true)
                } finally {
                    images.forEach { it?.let { image -> stbi_image_free(image.pixels) } }
                }
            }
            val background = decode("/render/space-panorama.png")
            val nebula0 = decode("/render/nebula-cyan.png")
            val nebula1 = decode("/render/nebula-violet.png")
            return try { SkyDomeRenderer(background, nebula0, nebula1, null, null, store) }
            finally { listOf(background, nebula0, nebula1).forEach { it?.let { image -> stbi_image_free(image.pixels) } } }
        }

        internal fun forTesting(
            pixels: ByteBuffer?,
            nebula0: ByteBuffer? = null,
            nebula1: ByteBuffer? = null,
            nebula2: ByteBuffer? = null,
            galaxy: ByteBuffer? = null,
            profile: SkyProfile = SkyProfileLoader.default(),
        ) = SkyDomeRenderer(
            testImage(pixels), testImage(nebula0), testImage(nebula1), testImage(nebula2), testImage(galaxy),
            SkyProfileStore(profile), repeatNebulaS = true,
        )

        private fun testImage(pixels: ByteBuffer?) = pixels?.let { DecodedImage(it, 2, 2) }

        private fun decode(path: String): DecodedImage? {
            val bytes = SkyDomeRenderer::class.java.getResourceAsStream(path)?.use { it.readBytes() }
            if (bytes == null) {
                System.err.println("Sky texture is unavailable: $path")
                return null
            }
            val input = MemoryUtil.memAlloc(bytes.size); input.put(bytes).flip()
            val width = MemoryUtil.memAllocInt(1); val height = MemoryUtil.memAllocInt(1); val channels = MemoryUtil.memAllocInt(1)
            val decoded = try {
                val pixels = stbi_load_from_memory(input, width, height, channels, 4)
                if (pixels == null) null else DecodedImage(pixels, width.get(0), height.get(0))
            } finally {
                MemoryUtil.memFree(input); MemoryUtil.memFree(width); MemoryUtil.memFree(height); MemoryUtil.memFree(channels)
            }
            if (decoded == null) System.err.println("Sky texture is unreadable: $path: ${stbi_failure_reason()}")
            return decoded
        }

        private fun uploadTexture(image: DecodedImage, repeatS: Boolean): Int {
            val id = glGenTextures(); glBindTexture(GL_TEXTURE_2D, id)
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, image.width, image.height, 0, GL_RGBA, GL_UNSIGNED_BYTE, image.pixels)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, if (repeatS) GL_REPEAT else GL_CLAMP_TO_EDGE)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
            glGenerateMipmap(GL_TEXTURE_2D); glBindTexture(GL_TEXTURE_2D, 0)
            return id
        }
    }
}
