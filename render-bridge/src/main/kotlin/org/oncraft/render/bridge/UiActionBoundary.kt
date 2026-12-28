package org.oncraft.render.bridge

import org.oncraft.core.errors.Result
import org.oncraft.render.api.RenderCommand

/** Handles generic UI-document actions forwarded by the native client. */
fun interface UiActionBoundary {
    suspend fun dispatch(command: RenderCommand): Result<*>

    suspend fun dispatch(command: RenderCommand, tick: Long): Result<*> = dispatch(command)
}
