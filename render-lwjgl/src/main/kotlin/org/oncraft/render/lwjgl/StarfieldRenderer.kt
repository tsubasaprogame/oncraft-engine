package org.oncraft.render.lwjgl
import org.joml.Matrix4f
import org.joml.Vector3f
import org.lwjgl.opengl.GL33C.*
import org.lwjgl.system.MemoryUtil
import java.io.Closeable
import kotlin.math.sqrt
class StarfieldRenderer(private val catalog: StarCatalog) : Closeable {
    internal var vao = 0; private set
    internal var vbo = 0; private set
    internal var program = 0; private set
    private val base = FloatArray(catalog.stars.size * 8)
    private val upload = if (catalog.stars.isEmpty()) null else MemoryUtil.memAllocFloat(catalog.stars.size * 7)
    private val matrix = MemoryUtil.memAllocFloat(16)
    private val scratch = Vector3f()
    private var closed = false
    private var viewProjectionLocation = -1
    private var glowLocation = -1
    init {
        try {
            prepareBase()
            program = createProgram(); viewProjectionLocation = uniform("uViewProjection"); glowLocation = uniform("uGlow")
            vao = glGenVertexArrays(); vbo = glGenBuffers()
            glBindVertexArray(vao); glBindBuffer(GL_ARRAY_BUFFER, vbo)
            if (upload != null) glBufferData(GL_ARRAY_BUFFER, (catalog.stars.size * 28).toLong(), GL_DYNAMIC_DRAW)
            attribute(0, 3, 0L); attribute(1, 3, 12L); attribute(2, 1, 24L)
            glBindVertexArray(0); glBindBuffer(GL_ARRAY_BUFFER, 0)
        } catch (failure: Throwable) { close(); throw failure }
    }
    private fun prepareBase() {
        catalog.stars.forEachIndexed { index, star ->
            val offset = index * 8
            val direction = StarCoordinates.direction(star.raDegrees, star.decDegrees)
            base[offset] = direction.x; base[offset + 1] = direction.y; base[offset + 2] = direction.z
            base[offset + 3] = StarCoordinates.renderDistance(star.parallaxMas)
            val color = star.colorIndex
            when {
                color != null && color <= 0.0 -> color(offset, 0.70f, 0.82f, 1.0f)
                color == null || color <= 0.65 -> color(offset, 1.0f, 0.96f, 0.90f)
                color <= 1.2 -> color(offset, 1.0f, 0.82f, 0.55f)
                else -> color(offset, 1.0f, 0.55f, 0.35f)
            }
            base[offset + 7] = (8.0 / (star.magnitude + 2.0)).toFloat().coerceIn(1.2f, 5.0f)
        }
        require(base.all { it.isFinite() }) { "Non-finite derived star vertex" }
    }
    private fun color(offset: Int, red: Float, green: Float, blue: Float) {
        base[offset + 4] = red; base[offset + 5] = green; base[offset + 6] = blue
    }
    fun draw(cameraPosition: Vector3f, viewProjection: Matrix4f, options: StarfieldOptions) {
        if (closed || catalog.stars.isEmpty() || !options.starsEnabled) return
        val vertices = upload!!; vertices.clear()
        catalog.stars.indices.forEach { index ->
            val offset = index * 8; scratch.set(base[offset], base[offset + 1], base[offset + 2])
            StarCoordinates.apparentPosition(
                scratch, base[offset + 3], cameraPosition, options.parallaxGain, scratch,
            )
            val red = base[offset + 4]; val green = base[offset + 5]; val blue = base[offset + 6]
            val luminance = 0.2126f * red + 0.7152f * green + 0.0722f * blue
            vertices.put(scratch.x).put(scratch.y).put(scratch.z)
                .put(luminance + (red - luminance) * options.saturation)
                .put(luminance + (green - luminance) * options.saturation)
                .put(luminance + (blue - luminance) * options.saturation)
                .put((base[offset + 7] * sqrt(options.brightness)).coerceIn(0f, 8f))
        }
        vertices.flip()
        glBindBuffer(GL_ARRAY_BUFFER, vbo); glBufferSubData(GL_ARRAY_BUFFER, 0L, vertices); glBindBuffer(GL_ARRAY_BUFFER, 0)
        glUseProgram(program); matrix.clear()
        glUniformMatrix4fv(viewProjectionLocation, false, viewProjection.get(matrix))
        glUniform1f(glowLocation, options.glow); glEnable(GL_PROGRAM_POINT_SIZE); glEnable(GL_DEPTH_TEST)
        glDepthMask(false); glEnable(GL_BLEND); glBlendFunc(GL_ONE, GL_ONE)
        glBindVertexArray(vao); glDrawArrays(GL_POINTS, 0, catalog.stars.size); glBindVertexArray(0)
        glDisable(GL_BLEND); glDepthMask(true); glUseProgram(0)
    }
    override fun close() {
        if (closed) return
        closed = true
        if (vao != 0) glDeleteVertexArrays(vao); if (vbo != 0) glDeleteBuffers(vbo); if (program != 0) glDeleteProgram(program)
        vao = 0; vbo = 0; program = 0
        upload?.let(MemoryUtil::memFree); MemoryUtil.memFree(matrix)
    }
    private fun attribute(index: Int, size: Int, offset: Long) {
        glVertexAttribPointer(index, size, GL_FLOAT, false, 28, offset); glEnableVertexAttribArray(index)
    }
    private fun uniform(name: String): Int {
        val location = glGetUniformLocation(program, name)
        check(location >= 0) { "Missing star shader uniform: $name" }
        return location
    }
    private fun createProgram(): Int {
        val vertex = compile(GL_VERTEX_SHADER, "/render/star.vert")
        val fragment = try {
            compile(GL_FRAGMENT_SHADER, "/render/star.frag")
        } catch (failure: Throwable) { glDeleteShader(vertex); throw failure }
        val linked = glCreateProgram()
        try {
            glAttachShader(linked, vertex); glAttachShader(linked, fragment); glLinkProgram(linked)
            check(glGetProgrami(linked, GL_LINK_STATUS) != GL_FALSE) {
                "/render/star.vert + /render/star.frag: ${glGetProgramInfoLog(linked)}"
            }
            return linked
        } catch (failure: Throwable) { glDeleteProgram(linked); throw failure }
        finally { glDeleteShader(vertex); glDeleteShader(fragment) }
    }
    private fun compile(type: Int, path: String): Int {
        val source = requireNotNull(javaClass.getResource(path)) { "Missing shader $path" }.readText()
        val shader = glCreateShader(type)
        glShaderSource(shader, source); glCompileShader(shader)
        val log = glGetShaderInfoLog(shader)
        check(glGetShaderi(shader, GL_COMPILE_STATUS) != GL_FALSE) {
            glDeleteShader(shader)
            "$path: $log"
        }
        return shader
    }
}
