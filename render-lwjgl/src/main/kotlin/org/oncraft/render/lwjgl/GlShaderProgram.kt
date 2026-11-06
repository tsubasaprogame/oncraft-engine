package org.oncraft.render.lwjgl

import org.joml.Matrix3f
import org.joml.Matrix4f
import org.joml.Vector3f
import org.lwjgl.opengl.GL33C
import org.lwjgl.system.MemoryStack
import java.io.Closeable

internal fun renderResourceText(path: String): String =
    requireNotNull(Thread.currentThread().contextClassLoader.getResourceAsStream(path)) {
        "Missing render resource: $path"
    }.bufferedReader().use { it.readText() }

class GlShaderProgram(vertexPath: String, fragmentPath: String) : Closeable {
    val id: Int = GL33C.glCreateProgram()
    private var closed = false

    init {
        val vertex = compile(GL33C.GL_VERTEX_SHADER, renderResourceText(vertexPath))
        val fragment = try {
            compile(GL33C.GL_FRAGMENT_SHADER, renderResourceText(fragmentPath))
        } catch (failure: Throwable) {
            GL33C.glDeleteShader(vertex)
            GL33C.glDeleteProgram(id)
            throw failure
        }
        try {
            GL33C.glAttachShader(id, vertex)
            GL33C.glAttachShader(id, fragment)
            GL33C.glLinkProgram(id)
            check(GL33C.glGetProgrami(id, GL33C.GL_LINK_STATUS) != GL33C.GL_FALSE) {
                "Unable to link $vertexPath / $fragmentPath: ${GL33C.glGetProgramInfoLog(id)}"
            }
        } finally {
            GL33C.glDeleteShader(vertex)
            GL33C.glDeleteShader(fragment)
            if (GL33C.glGetProgrami(id, GL33C.GL_LINK_STATUS) == GL33C.GL_FALSE) {
                GL33C.glDeleteProgram(id)
            }
        }
    }

    fun use() = GL33C.glUseProgram(id)

    fun uniform(name: String): Int {
        val location = GL33C.glGetUniformLocation(id, name)
        check(location >= 0) { "Missing shader uniform: $name" }
        return location
    }

    fun setMatrix(location: Int, matrix: Matrix4f) = MemoryStack.stackPush().use { stack ->
        GL33C.glUniformMatrix4fv(location, false, matrix.get(stack.mallocFloat(16)))
    }

    fun setMatrix(location: Int, matrix: Matrix3f) = MemoryStack.stackPush().use { stack ->
        GL33C.glUniformMatrix3fv(location, false, matrix.get(stack.mallocFloat(9)))
    }

    fun setVector(location: Int, vector: Vector3f) =
        GL33C.glUniform3f(location, vector.x, vector.y, vector.z)

    override fun close() {
        if (closed) return
        closed = true
        GL33C.glDeleteProgram(id)
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GL33C.glCreateShader(type)
        GL33C.glShaderSource(shader, source)
        GL33C.glCompileShader(shader)
        check(GL33C.glGetShaderi(shader, GL33C.GL_COMPILE_STATUS) != GL33C.GL_FALSE) {
            GL33C.glDeleteShader(shader)
            "Unable to compile render shader: ${GL33C.glGetShaderInfoLog(shader)}"
        }
        return shader
    }
}
