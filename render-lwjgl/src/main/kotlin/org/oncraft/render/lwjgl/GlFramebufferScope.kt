package org.oncraft.render.lwjgl

import org.lwjgl.opengl.GL33C
import java.io.Closeable

/** Restores the caller's framebuffer after temporary off-screen GL work. */
internal class GlFramebufferScope(
    readBinding: () -> Int = { GL33C.glGetInteger(GL33C.GL_FRAMEBUFFER_BINDING) },
    private val bind: (Int) -> Unit = { GL33C.glBindFramebuffer(GL33C.GL_FRAMEBUFFER, it) },
) : Closeable {
    private val previous = readBinding()

    override fun close() = bind(previous)
}
