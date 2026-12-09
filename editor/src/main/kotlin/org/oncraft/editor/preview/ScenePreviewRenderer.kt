package org.oncraft.editor.preview

import androidx.compose.ui.graphics.ImageBitmap
import org.oncraft.core.errors.Result
import org.oncraft.scene.model.SceneDocument

/** Machine-readable failure class produced by a [ScenePreviewRenderer]. */
enum class PreviewErrorKind {
    BINARY_MISSING,
    TIMEOUT,
    CANCELLED,
    USAGE,
    SCENE,
    RENDER_IO,
    PROCESS,
    ENCODE,
    DECODE,
    INVALID_REQUEST,
}

/** A preview failure with a stable [kind] and a human-readable message. */
class PreviewException(
    val kind: PreviewErrorKind,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Decoded preview image plus its pixel dimensions. */
data class PreviewImage(
    val bitmap: ImageBitmap,
    val width: Int = bitmap.width,
    val height: Int = bitmap.height,
)

/**
 * Boundary between the editor viewport and a scene preview producer.
 *
 * Implementations must be safe to call from a background IO dispatcher and must
 * not touch the Compose thread. [render] is intentionally blocking: the caller
 * owns the coroutine that moves it off the UI thread.
 */
interface ScenePreviewRenderer {
    fun render(
        document: SceneDocument,
        camera: PreviewCamera,
        width: Int,
        height: Int,
    ): Result<PreviewImage>

    /**
     * Best-effort cancellation of a render that is currently in flight.
     *
     * A cancelled render returns [Result.Failure] with
     * [PreviewErrorKind.CANCELLED]. Renderers that cannot cancel do nothing.
     */
    fun cancelActive() = Unit
}
